package az.pdr.earning

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TileAction(val key: String) {
    NONE(""),
    CLOCK_IN("in"),
    CLOCK_OUT("out");

    companion object {
        fun fromKey(key: String?): TileAction =
            entries.firstOrNull { it.key == key } ?: NONE
    }
}

data class TileUiState(
    val active: Boolean,
    val label: String,
    val subtitle: String,
    val contentDescription: String
)

object WorkTileLogic {
    const val TILE_ARM_TIMEOUT_MS = 4_000L

    fun isArmedFor(
        target: TileAction,
        armedAction: TileAction,
        armedAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (target == TileAction.NONE || armedAction != target || armedAtMs <= 0L) return false
        return (nowMs - armedAtMs) in 0L..TILE_ARM_TIMEOUT_MS
    }

    fun targetAction(shift: Shift?): TileAction =
        if (shift == null) TileAction.CLOCK_IN else TileAction.CLOCK_OUT

    fun computeUiState(
        shift: Shift?,
        armedAction: TileAction,
        armedAtMs: Long,
        nowMs: Long
    ): TileUiState {
        val target = targetAction(shift)
        val armed = isArmedFor(target, armedAction, armedAtMs, nowMs)
        return when {
            shift == null && armed -> TileUiState(
                active = true,
                label = "تأكيد الدخول؟",
                subtitle = "اضغط مجدداً خلال 4 ث",
                contentDescription = "تأكيد تسجيل دخول العمل، اضغط مجدداً خلال 4 ثوانٍ"
            )
            shift == null -> TileUiState(
                active = false,
                label = "دخول العمل",
                subtitle = "اضغط للبدء",
                contentDescription = "دخول العمل، اضغط مرتين للتأكيد"
            )
            armed -> TileUiState(
                active = true,
                label = "تأكيد الخروج؟",
                subtitle = "اضغط لإنهاء الوردية",
                contentDescription = "تأكيد تسجيل خروج العمل، اضغط مجدداً خلال 4 ثوانٍ"
            )
            shift.breakAt > 0L -> TileUiState(
                active = true,
                label = "استراحة",
                subtitle = "${WidgetLogic.formatNetDuration(shift, nowMs)} · ${shift.start}",
                contentDescription = "استراحة جارية، صافي العمل ${WidgetLogic.formatNetDuration(shift, nowMs)}"
            )
            else -> TileUiState(
                active = true,
                label = "العمل جارٍ",
                subtitle = "${WidgetLogic.formatNetDuration(shift, nowMs)} · ${shift.start}",
                contentDescription = "الوردية جارية منذ ${shift.start}، صافي ${WidgetLogic.formatNetDuration(shift, nowMs)}"
            )
        }
    }
}

class WorkTileService : TileService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val revertRunnable = Runnable {
        val wp = WidgetPrefs(this)
        val nowMs = System.currentTimeMillis()
        val action = TileAction.fromKey(wp.tileArmedAction())
        val armedAt = wp.tileArmedAtMs()
        if (action != TileAction.NONE && !WorkTileLogic.isArmedFor(action, action, armedAt, nowMs)) {
            wp.clearTileArmed()
            renderTile(wp.loadCache().toShiftOrNull(), TileAction.NONE, 0L, nowMs)
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        val wp = WidgetPrefs(this)
        val nowMs = System.currentTimeMillis()
        val rawAction = TileAction.fromKey(wp.tileArmedAction())
        val rawAt = wp.tileArmedAtMs()
        val validAction = if (WorkTileLogic.isArmedFor(rawAction, rawAction, rawAt, nowMs)) rawAction else {
            if (rawAction != TileAction.NONE || rawAt != 0L) wp.clearTileArmed()
            TileAction.NONE
        }
        val validAt = if (validAction != TileAction.NONE) rawAt else 0L
        renderTile(wp.loadCache().toShiftOrNull(), validAction, validAt, nowMs)

        if (validAction != TileAction.NONE) {
            scheduleRevert(WorkTileLogic.TILE_ARM_TIMEOUT_MS - (nowMs - validAt).coerceAtLeast(0L) + 120L)
        }

        serviceScope.launch {
            val shift = runCatching { EarningRepository.get(applicationContext).readActiveShift() }.getOrNull()
            withContext(Dispatchers.Main) {
                val curNow = System.currentTimeMillis()
                val curAction = TileAction.fromKey(wp.tileArmedAction())
                val curAt = wp.tileArmedAtMs()
                val target = WorkTileLogic.targetAction(shift)
                val armed = WorkTileLogic.isArmedFor(target, curAction, curAt, curNow)
                renderTile(shift, if (armed) curAction else TileAction.NONE, if (armed) curAt else 0L, curNow)
            }
        }
    }

    override fun onStopListening() {
        mainHandler.removeCallbacks(revertRunnable)
        super.onStopListening()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(revertRunnable)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isSecure) {
            unlockAndRun { handleTap() }
        } else {
            handleTap()
        }
    }

    private fun handleTap() {
        val app = applicationContext
        val wp = WidgetPrefs(app)
        serviceScope.launch {
            try {
                tileMutex.lock()
                try {
                    val repo = EarningRepository.get(app)
                    val shift = repo.readActiveShift()
                    val settings = repo.readSettings()
                    val nowMs = System.currentTimeMillis()
                    val target = WorkTileLogic.targetAction(shift)
                    val armedAction = TileAction.fromKey(wp.tileArmedAction())
                    val armedAt = wp.tileArmedAtMs()

                    if (!WorkTileLogic.isArmedFor(target, armedAction, armedAt, nowMs)) {
                        wp.setTileArmed(target.key, nowMs)
                        withContext(Dispatchers.Main) {
                            scheduleRevert(WorkTileLogic.TILE_ARM_TIMEOUT_MS + 120L)
                            renderTile(shift, target, nowMs, nowMs)
                        }
                        return@launch
                    }

                    wp.clearTileArmed()
                    withContext(Dispatchers.Main) { mainHandler.removeCallbacks(revertRunnable) }

                    val nextShift: Shift?
                    if (target == TileAction.CLOCK_IN) {
                        nextShift = WidgetLogic.newShift(nowMs)
                        repo.saveActiveShift(nextShift)
                    } else {
                        if (shift != null) {
                            val record = WidgetLogic.computeCheckoutRecord(shift, nowMs, settings.defaultRate)
                            if (record.mins >= 1.0) {
                                repo.putRecord(record)
                                DropboxSyncManager.markLocalDirtyAndScheduleUpload(app)
                            }
                            repo.saveActiveShift(null)
                        }
                        nextShift = null
                    }

                    WidgetUpdater.syncFromRoomBlocking(app)
                    withContext(Dispatchers.Main) {
                        renderTile(nextShift, TileAction.NONE, 0L, System.currentTimeMillis())
                    }
                } finally {
                    tileMutex.unlock()
                }
            } catch (e: Exception) {
                ErrorLog.record(app, "qs_tile_click", e)
            }
        }
    }

    private fun scheduleRevert(delayMs: Long) {
        mainHandler.removeCallbacks(revertRunnable)
        mainHandler.postDelayed(revertRunnable, delayMs.coerceAtLeast(250L))
    }

    private fun renderTile(shift: Shift?, armedAction: TileAction, armedAtMs: Long, nowMs: Long) {
        val tile = qsTile ?: return
        val ui = WorkTileLogic.computeUiState(shift, armedAction, armedAtMs, nowMs)
        tile.state = if (ui.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = ui.label
        tile.subtitle = ui.subtitle
        tile.contentDescription = ui.contentDescription
        tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shift)
        runCatching { tile.updateTile() }
    }

    companion object {
        private val tileMutex = kotlinx.coroutines.sync.Mutex()

        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, WorkTileService::class.java)
                )
            }
        }

        fun requestAddTile(
            context: Context,
            onResult: (Int) -> Unit
        ) {
            val sbm = context.getSystemService(StatusBarManager::class.java)
            if (sbm == null) {
                onResult(StatusBarManager.TILE_ADD_REQUEST_ERROR_NOT_CURRENT_USER)
                return
            }
            val component = ComponentName(context, WorkTileService::class.java)
            val icon = Icon.createWithResource(context, R.drawable.ic_notif_shift)
            val label = context.getString(R.string.tile_work_label)
            runCatching {
                sbm.requestAddTileService(
                    component,
                    label,
                    icon,
                    context.mainExecutor
                ) { result -> onResult(result) }
            }.onFailure {
                onResult(StatusBarManager.TILE_ADD_REQUEST_ERROR_BAD_COMPONENT)
            }
        }
    }
}
