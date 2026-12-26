package az.pdr.earning

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DropboxConflictData(
    val isConflict: Boolean,
    val remoteRev: String,
    val remoteServerModifiedMs: Long,
    val rawRemoteEncrypted: String,
    val remotePlainJson: String,
    val remoteSnapshot: Snapshot,
    val remoteSummary: SyncSnapshotSummary,
    val localSummary: SyncSnapshotSummary
)

data class DropboxUiState(
    val status: DropboxSyncStatus = DropboxSyncStatus.NOT_LINKED,
    val isConnected: Boolean = false,
    val hasPassword: Boolean = false,
    val enabled: Boolean = true,
    val effectiveAppKey: String = "",
    val usingBuildKey: Boolean = false,
    val lastCheckAtMs: Long = 0L,
    val lastUploadAtMs: Long = 0L,
    val lastRemoteDevice: String = "",
    val lastRemoteModMs: Long = 0L,
    val lastSyncedRev: String = "",
    val lastError: String = "",
    val localDirty: Boolean = false,
    val deferred: Boolean = false,
    val busy: Boolean = false,
    val pendingReview: DropboxConflictData? = null,
    val needsPasswordRetry: Boolean = false,
    val message: String = ""
)

object DropboxSyncManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var uploadDebounceJob: Job? = null
    private var pendingEncryptedPayload: String? = null
    private var pendingRemoteRev: String? = null
    private var pendingRemoteModMs: Long = 0L
    private var lastAttemptedCheckMs: Long = 0L

    private val _uiState = MutableStateFlow(DropboxUiState())
    val uiState: StateFlow<DropboxUiState> = _uiState.asStateFlow()

    fun deviceName(): String {
        val m = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            model.startsWith(m, ignoreCase = true) -> model
            m.isNotEmpty() && model.isNotEmpty() -> "$m $model"
            else -> model.ifEmpty { m.ifEmpty { "هاتف أندرويد" } }
        }
    }

    fun refreshState(context: Context, statusOverride: DropboxSyncStatus? = null, busy: Boolean = _uiState.value.busy) {
        val app = context.applicationContext
        val connected = DropboxSecureStore.isConnected(app)
        val hasPw = DropboxSecureStore.hasSyncPassword(app)
        val enabled = DropboxSecureStore.isEnabled(app)
        val dirty = DropboxSecureStore.isLocalDirty(app)
        val err = DropboxSecureStore.lastError(app)
        val review = _uiState.value.pendingReview
        val needsPw = _uiState.value.needsPasswordRetry

        val computedStatus = statusOverride ?: when {
            !connected -> DropboxSyncStatus.NOT_LINKED
            !hasPw -> DropboxSyncStatus.NEEDS_PASSWORD
            needsPw -> DropboxSyncStatus.PASSWORD_MISMATCH
            review != null && review.isConflict -> DropboxSyncStatus.CONFLICT
            review != null -> DropboxSyncStatus.REMOTE_UPDATE
            err.isNotBlank() -> DropboxSyncStatus.ERROR
            dirty -> DropboxSyncStatus.PENDING_UPLOAD
            else -> DropboxSyncStatus.SYNCED
        }

        _uiState.value = _uiState.value.copy(
            status = computedStatus,
            isConnected = connected,
            hasPassword = hasPw,
            enabled = enabled,
            effectiveAppKey = DropboxSecureStore.effectiveAppKey(app),
            usingBuildKey = DropboxSecureStore.isUsingBuildAppKey(app),
            lastCheckAtMs = DropboxSecureStore.lastCheckAtMs(app),
            lastUploadAtMs = DropboxSecureStore.lastUploadAtMs(app),
            lastRemoteDevice = DropboxSecureStore.lastRemoteDevice(app),
            lastRemoteModMs = DropboxSecureStore.lastRemoteModMs(app),
            lastSyncedRev = DropboxSecureStore.lastSyncedRev(app).orEmpty(),
            lastError = err,
            localDirty = dirty,
            deferred = DropboxSecureStore.isDeferred(app),
            busy = busy
        )
    }

    fun saveCustomAppKey(context: Context, key: String): Boolean {
        val clean = DropboxLogic.sanitizeAppKey(key)
        if (clean.isNotEmpty() && !DropboxLogic.isValidAppKey(clean)) return false
        DropboxSecureStore.saveCustomAppKey(context, clean)
        refreshState(context)
        return true
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        DropboxSecureStore.setEnabled(context, enabled)
        if (!enabled) uploadDebounceJob?.cancel()
        refreshState(context)
    }

    fun updateSyncPassword(context: Context, password: String) {
        val app = context.applicationContext
        val clean = password.trim()
        if (clean.length < 4) return
        DropboxSecureStore.saveSyncPassword(app, clean)
        DropboxSecureStore.setLastError(app, "")
        _uiState.value = _uiState.value.copy(needsPasswordRetry = false, message = "حُفظت كلمة سر المزامنة بأمان")
        refreshState(app)
        if (DropboxSecureStore.isConnected(app)) {
            scope.launch { checkAndSync(app, force = true) }
        }
    }

    fun clearMessage() {
        _uiState.value = _uiState.value.copy(message = "")
    }

    fun startOAuth(context: Context): Result<Unit> {
        val appKey = DropboxSecureStore.effectiveAppKey(context)
        if (!DropboxLogic.isValidAppKey(appKey)) {
            return Result.failure(IllegalArgumentException("أدخل مفتاح تطبيق Dropbox صالح أولاً"))
        }
        val pkce = DropboxLogic.generatePkce()
        val state = DropboxLogic.generateState()
        DropboxSecureStore.saveOAuthSession(context, pkce.codeVerifier, state)
        val url = DropboxLogic.buildAuthorizeUrl(appKey, pkce.codeChallenge, state)
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun handleOAuthRedirect(context: Context, uri: Uri?): Boolean {
        if (uri == null) return false
        if (!uri.scheme.equals(DropboxLogic.REDIRECT_SCHEME, ignoreCase = true) ||
            !uri.host.equals(DropboxLogic.REDIRECT_HOST, ignoreCase = true)
        ) {
            return false
        }
        val app = context.applicationContext
        val expectedState = DropboxSecureStore.readOAuthState(app)
        val verifier = DropboxSecureStore.readPkceVerifier(app)
        val appKey = DropboxSecureStore.effectiveAppKey(app)
        DropboxSecureStore.clearOAuthSession(app)

        val codeRes = DropboxLogic.parseOAuthCallback(uri.toString(), expectedState)
        if (codeRes.isFailure) {
            val msg = codeRes.exceptionOrNull()?.message ?: "تعذر إكمال الربط"
            DropboxSecureStore.setLastError(app, msg)
            _uiState.value = _uiState.value.copy(message = msg)
            refreshState(app)
            return true
        }
        val code = codeRes.getOrThrow()
        if (verifier.isBlank() || !DropboxLogic.isValidAppKey(appKey)) {
            val msg = "انتهت جلسة الربط، أعد المحاولة"
            DropboxSecureStore.setLastError(app, msg)
            _uiState.value = _uiState.value.copy(message = msg)
            refreshState(app)
            return true
        }

        _uiState.value = _uiState.value.copy(busy = true, status = DropboxSyncStatus.CHECKING, message = "جارٍ إكمال الربط…")
        scope.launch {
            val tokenRes = DropboxClient.exchangeCodeForTokens(appKey, code, verifier)
            tokenRes.onSuccess { tr ->
                DropboxSecureStore.saveTokens(app, tr.accessToken, tr.refreshToken, tr.expiresInSec)
                DropboxSecureStore.setLastError(app, "")
                DropboxSecureStore.setDeferred(app, false)
                _uiState.value = _uiState.value.copy(message = "تم ربط حساب Dropbox بنجاح")
                refreshState(app, busy = false)
                if (DropboxSecureStore.hasSyncPassword(app)) {
                    checkAndSync(app, force = true)
                }
            }.onFailure { err ->
                val msg = err.message ?: "تعذر إكمال الربط مع Dropbox"
                DropboxSecureStore.setLastError(app, msg)
                _uiState.value = _uiState.value.copy(message = msg)
                refreshState(app, busy = false)
            }
        }
        return true
    }

    fun disconnect(context: Context) {
        val app = context.applicationContext
        uploadDebounceJob?.cancel()
        pendingEncryptedPayload = null
        pendingRemoteRev = null
        pendingRemoteModMs = 0L
        DropboxSecureStore.clearTokensAndSession(app)
        _uiState.value = _uiState.value.copy(
            pendingReview = null,
            needsPasswordRetry = false,
            message = "فُصل حساب Dropbox (بياناتك المحلية محفوظة بالكامل)"
        )
        refreshState(app, busy = false)
    }

    fun deferReview(context: Context) {
        val rev = _uiState.value.pendingReview?.remoteRev.orEmpty()
        if (rev.isNotBlank()) DropboxSecureStore.setDeferredForRev(context, rev)
        else DropboxSecureStore.setDeferred(context, true)
        refreshState(context)
    }

    fun openReview(context: Context? = null) {
        if (context != null) {
            DropboxSecureStore.setDeferred(context, false)
            refreshState(context)
        } else {
            _uiState.value = _uiState.value.copy(deferred = false)
        }
    }

    fun markLocalDirtyAndScheduleUpload(context: Context) {
        val app = context.applicationContext
        if (!DropboxSecureStore.isConnected(app)) return
        DropboxSecureStore.setLocalDirty(app, true)
        refreshState(app)
        if (!DropboxSecureStore.isEnabled(app) || !DropboxSecureStore.hasSyncPassword(app)) return
        if (_uiState.value.pendingReview != null || _uiState.value.needsPasswordRetry) return

        uploadDebounceJob?.cancel()
        uploadDebounceJob = scope.launch {
            delay(DropboxLogic.AUTO_UPLOAD_DEBOUNCE_MS)
            if (isOnline(app) && DropboxSecureStore.isEnabled(app) && _uiState.value.pendingReview == null) {
                checkAndSync(app, force = true)
            }
        }
    }

    fun checkOnAppOpen(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        refreshState(app)
        if (!DropboxSecureStore.isConnected(app) || !DropboxSecureStore.isEnabled(app)) return
        if (!DropboxSecureStore.hasSyncPassword(app)) return
        if (!isOnline(app)) return

        val now = System.currentTimeMillis()
        if (!force) {
            val last = maxOf(DropboxSecureStore.lastCheckAtMs(app), lastAttemptedCheckMs)
            if (last > 0L && (now - last) < DropboxLogic.CHECK_THROTTLE_MS) return
        }
        lastAttemptedCheckMs = now
        scope.launch { checkAndSync(app, force = force) }
    }

    fun syncNow(context: Context) {
        val app = context.applicationContext
        if (!isOnline(app)) {
            _uiState.value = _uiState.value.copy(message = "لا يوجد اتصال بالإنترنت حالياً")
            return
        }
        DropboxSecureStore.setDeferred(app, false)
        scope.launch { checkAndSync(app, force = true) }
    }

    suspend fun retryDecryptWithPassword(context: Context, password: String): String? {
        val app = context.applicationContext
        val raw = pendingEncryptedPayload ?: return "لا يوجد ملف سحابي بانتظار فك التشفير"
        val rev = pendingRemoteRev.orEmpty()
        val modMs = pendingRemoteModMs
        val clean = password.trim()
        if (clean.isEmpty()) return "أدخل كلمة السر"

        val plain = withContext(Dispatchers.Default) {
            runCatching { Backup.decrypt(raw, clean) }.getOrNull()
        } ?: return "كلمة السر غير صحيحة لهذا الملف السحابي"
        val snap = withContext(Dispatchers.Default) {
            runCatching { Backup.parse(plain) }.getOrNull()
        } ?: return "تعذرت قراءة محتوى الملف بعد فك التشفير"

        DropboxSecureStore.saveSyncPassword(app, clean)
        DropboxSecureStore.setLastError(app, "")
        pendingEncryptedPayload = null
        pendingRemoteRev = null
        pendingRemoteModMs = 0L

        withContext(Dispatchers.IO) {
            val localSnap = EarningRepository.get(app).loadSnapshot()
            val localSummary = localSnap?.let {
                SyncSnapshotSummary.fromSnapshot(it, deviceName(), System.currentTimeMillis())
            } ?: SyncSnapshotSummary(deviceName(), System.currentTimeMillis(), 0, 0, 0, 0L, "DH")
            val meta = DropboxLogic.extractMeta(plain)
            val remoteSummary = SyncSnapshotSummary.fromSnapshot(
                snap,
                meta?.deviceName ?: "هاتف آخر",
                meta?.savedAtMs?.takeIf { it > 0L } ?: modMs
            )
            DropboxSecureStore.setLastRemoteInfo(app, remoteSummary.deviceName, remoteSummary.savedAtMs)
            val lastRev = DropboxSecureStore.lastSyncedRev(app)
            val dirty = DropboxSecureStore.isLocalDirty(app)
            val decision = DropboxLogic.decideSync(lastRev, rev, dirty)
            val isConflict = decision == SyncDecision.CONFLICT
            DropboxSecureStore.setDeferred(app, false)
            _uiState.value = _uiState.value.copy(
                needsPasswordRetry = false,
                pendingReview = DropboxConflictData(
                    isConflict = isConflict,
                    remoteRev = rev,
                    remoteServerModifiedMs = modMs,
                    rawRemoteEncrypted = raw,
                    remotePlainJson = plain,
                    remoteSnapshot = snap,
                    remoteSummary = remoteSummary,
                    localSummary = localSummary
                ),
                message = "تم فتح الملف السحابي بنجاح"
            )
            refreshState(app, busy = false)
        }
        return null
    }

    fun requestManualDownload(context: Context) {
        val app = context.applicationContext
        if (!isOnline(app)) {
            _uiState.value = _uiState.value.copy(message = "لا يوجد اتصال بالإنترنت")
            return
        }
        scope.launch {
            syncMutex.withLock {
                refreshState(app, statusOverride = DropboxSyncStatus.CHECKING, busy = true)
                downloadForReviewLocked(app, isConflict = false)
            }
        }
    }

    fun requestForceUpload(context: Context) {
        val app = context.applicationContext
        if (!isOnline(app)) {
            _uiState.value = _uiState.value.copy(message = "لا يوجد اتصال بالإنترنت")
            return
        }
        scope.launch {
            syncMutex.withLock {
                refreshState(app, statusOverride = DropboxSyncStatus.UPLOADING, busy = true)
                val token = ensureAccessToken(app)
                if (token == null) {
                    refreshState(app, busy = false)
                    return@withLock
                }
                // Save existing cloud copy as safety backup first when present
                val existing = downloadWithRefresh(app, token)
                if (existing is DropboxDownloadResult.Success) {
                    BackupManager.saveRawSafetyBackup(app, existing.rawContent, "dbx-cloud")
                }
                performUploadLocked(app, expectedRev = null, forceOverwrite = true)
            }
        }
    }

    fun resolveKeepLocal(context: Context) {
        val app = context.applicationContext
        val review = _uiState.value.pendingReview ?: return
        scope.launch {
            syncMutex.withLock {
                refreshState(app, statusOverride = DropboxSyncStatus.UPLOADING, busy = true)
                // Always keep non-chosen cloud copy as a local safety backup
                BackupManager.saveRawSafetyBackup(app, review.rawRemoteEncrypted, "dbx-cloud")
                val ok = performUploadLocked(app, expectedRev = review.remoteRev, forceOverwrite = false)
                if (ok) {
                    DropboxSecureStore.setDeferred(app, false)
                    _uiState.value = _uiState.value.copy(
                        pendingReview = null,
                        message = "اعتُمدت نسخة هذا الهاتف وحُفظت نسخة أمان من السحابة"
                    )
                }
                refreshState(app, busy = false)
            }
        }
    }

    fun resolveKeepCloud(context: Context, onApplied: () -> Unit = {}) {
        val app = context.applicationContext
        val review = _uiState.value.pendingReview ?: return
        scope.launch {
            syncMutex.withLock {
                refreshState(app, statusOverride = DropboxSyncStatus.CHECKING, busy = true)
                val repo = EarningRepository.get(app)
                val currentLocal = repo.loadSnapshot()
                if (currentLocal != null && BackupSafety.hasMeaningfulData(currentLocal)) {
                    runCatching { BackupManager.saveLocalBackup(app, currentLocal, BackupKind.SAFETY) }
                }
                val applied = runCatching {
                    repo.replaceAll(review.remoteSnapshot, review.remotePlainJson)
                    WidgetConfig.parseFromBackupJson(review.remotePlainJson)?.let { cfg ->
                        WidgetPrefs(app).saveConfig(cfg)
                    }
                    WidgetUpdater.syncFromRoomBlocking(app)
                }
                applied.onSuccess {
                    DropboxSecureStore.setLastSyncedRev(app, review.remoteRev)
                    DropboxSecureStore.setLocalDirty(app, false)
                    DropboxSecureStore.setDeferred(app, false)
                    DropboxSecureStore.setLastError(app, "")
                    DropboxSecureStore.setLastRemoteInfo(app, review.remoteSummary.deviceName, review.remoteSummary.savedAtMs)
                    DropboxSecureStore.setLastCheckAtMs(app, System.currentTimeMillis())
                    _uiState.value = _uiState.value.copy(
                        pendingReview = null,
                        message = "استُعيدت النسخة السحابية وحُفظت نسخة أمان من الهاتف"
                    )
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        AppPrefs(app).applyFromSettings(repo.readSettings())
                        onApplied()
                    }
                }.onFailure { err ->
                    val msg = "تعذرت استعادة النسخة السحابية: ${err.message ?: ""}"
                    DropboxSecureStore.setLastError(app, msg)
                    _uiState.value = _uiState.value.copy(message = msg)
                }
                refreshState(app, busy = false)
            }
        }
    }

    private suspend fun checkAndSync(app: Context, force: Boolean) {
        if (!DropboxSecureStore.isConnected(app) || !DropboxSecureStore.hasSyncPassword(app)) {
            refreshState(app, busy = false)
            return
        }
        syncMutex.withLock {
            if (!force && !DropboxSecureStore.isEnabled(app)) return@withLock
            refreshState(app, statusOverride = DropboxSyncStatus.CHECKING, busy = true)
            val token = ensureAccessToken(app)
            if (token == null) {
                refreshState(app, busy = false)
                return@withLock
            }

            var metaRes = DropboxClient.getMetadata(token)
            if (metaRes is DropboxMetadataResult.Unauthorized) {
                val refreshed = refreshTokenNow(app)
                if (refreshed == null) {
                    refreshState(app, busy = false)
                    return@withLock
                }
                metaRes = DropboxClient.getMetadata(refreshed)
            }

            val remoteRev: String? = when (metaRes) {
                is DropboxMetadataResult.Found -> metaRes.rev
                DropboxMetadataResult.NotFound -> null
                DropboxMetadataResult.Unauthorized -> {
                    DropboxSecureStore.setLastError(app, "انتهت صلاحية الربط مع Dropbox — أعد الربط")
                    refreshState(app, busy = false)
                    return@withLock
                }
                is DropboxMetadataResult.Error -> {
                    DropboxSecureStore.setLastError(app, metaRes.message)
                    refreshState(app, busy = false)
                    return@withLock
                }
            }

            DropboxSecureStore.setLastCheckAtMs(app, System.currentTimeMillis())
            val lastRev = DropboxSecureStore.lastSyncedRev(app)
            val dirty = DropboxSecureStore.isLocalDirty(app)
            val decision = DropboxLogic.decideSync(lastRev, remoteRev, dirty)

            when (decision) {
                SyncDecision.UP_TO_DATE -> {
                    DropboxSecureStore.setLastError(app, "")
                    _uiState.value = _uiState.value.copy(pendingReview = null, needsPasswordRetry = false)
                    refreshState(app, busy = false)
                }
                SyncDecision.NEED_UPLOAD -> {
                    refreshState(app, statusOverride = DropboxSyncStatus.UPLOADING, busy = true)
                    performUploadLocked(app, expectedRev = remoteRev, forceOverwrite = false)
                    refreshState(app, busy = false)
                }
                SyncDecision.NEED_DOWNLOAD -> {
                    downloadForReviewLocked(app, isConflict = false)
                }
                SyncDecision.CONFLICT -> {
                    downloadForReviewLocked(app, isConflict = true)
                }
            }
        }
    }

    private suspend fun performUploadLocked(app: Context, expectedRev: String?, forceOverwrite: Boolean): Boolean {
        val pw = DropboxSecureStore.readSyncPassword(app)
        if (pw.isNullOrBlank()) {
            refreshState(app, statusOverride = DropboxSyncStatus.NEEDS_PASSWORD, busy = false)
            return false
        }
        val snap = EarningRepository.get(app).loadSnapshot()
        if (snap == null || !BackupSafety.hasMeaningfulData(snap)) {
            if (!forceOverwrite) {
                DropboxSecureStore.setLocalDirty(app, false)
                return false
            }
        }
        val activeSnap = snap ?: run {
            DropboxSecureStore.setLastError(app, "لا توجد بيانات محلية للرفع")
            return false
        }
        val nowMs = System.currentTimeMillis()
        val dev = deviceName()
        val plain = DropboxLogic.injectMetaAndExport(activeSnap, WidgetPrefs(app).loadConfig(), dev, nowMs)
        val encrypted = Backup.encrypt(plain, pw)

        var token = ensureAccessToken(app) ?: return false
        var upRes = DropboxClient.uploadFile(token, encrypted, expectedRev, forceOverwrite)
        if (upRes is DropboxUploadResult.Unauthorized) {
            token = refreshTokenNow(app) ?: return false
            upRes = DropboxClient.uploadFile(token, encrypted, expectedRev, forceOverwrite)
        }

        return when (upRes) {
            is DropboxUploadResult.Success -> {
                DropboxSecureStore.setLastSyncedRev(app, upRes.rev)
                DropboxSecureStore.setLocalDirty(app, false)
                DropboxSecureStore.setLastUploadAtMs(app, nowMs)
                DropboxSecureStore.setLastCheckAtMs(app, nowMs)
                DropboxSecureStore.setLastRemoteInfo(app, dev, nowMs)
                DropboxSecureStore.setLastError(app, "")
                true
            }
            DropboxUploadResult.Conflict -> {
                downloadForReviewLocked(app, isConflict = true)
                false
            }
            DropboxUploadResult.Unauthorized -> {
                DropboxSecureStore.setLastError(app, "انتهت صلاحية الربط — أعد تسجيل الدخول إلى Dropbox")
                false
            }
            is DropboxUploadResult.Error -> {
                DropboxSecureStore.setLastError(app, upRes.message)
                false
            }
        }
    }

    private suspend fun downloadWithRefresh(app: Context, initialToken: String): DropboxDownloadResult {
        var res = DropboxClient.downloadFile(initialToken)
        if (res is DropboxDownloadResult.Unauthorized) {
            val refreshed = refreshTokenNow(app) ?: return res
            res = DropboxClient.downloadFile(refreshed)
        }
        return res
    }

    private suspend fun downloadForReviewLocked(app: Context, isConflict: Boolean) {
        val token = ensureAccessToken(app)
        if (token == null) {
            refreshState(app, busy = false)
            return
        }
        val dl = downloadWithRefresh(app, token)
        when (dl) {
            DropboxDownloadResult.NotFound -> {
                DropboxSecureStore.setLastError(app, "")
                _uiState.value = _uiState.value.copy(
                    pendingReview = null,
                    message = "لا توجد نسخة على Dropbox بعد"
                )
                refreshState(app, busy = false)
            }
            DropboxDownloadResult.Unauthorized -> {
                DropboxSecureStore.setLastError(app, "انتهت صلاحية الربط مع Dropbox — أعد الربط")
                refreshState(app, busy = false)
            }
            is DropboxDownloadResult.Error -> {
                DropboxSecureStore.setLastError(app, dl.message)
                refreshState(app, busy = false)
            }
            is DropboxDownloadResult.Success -> {
                val pw = DropboxSecureStore.readSyncPassword(app).orEmpty()
                val encrypted = runCatching { Backup.isEncrypted(dl.rawContent) }.getOrDefault(false)
                val plain = if (encrypted) {
                    runCatching { Backup.decrypt(dl.rawContent, pw) }.getOrNull()
                } else {
                    dl.rawContent
                }
                if (plain == null) {
                    pendingEncryptedPayload = dl.rawContent
                    pendingRemoteRev = dl.rev
                    pendingRemoteModMs = dl.serverModifiedMs
                    DropboxSecureStore.setLastError(app, "كلمة سر المزامنة لا تطابق الملف السحابي")
                    _uiState.value = _uiState.value.copy(needsPasswordRetry = true)
                    refreshState(app, busy = false)
                    return
                }
                val remoteSnap = runCatching { Backup.parse(plain) }.getOrNull()
                if (remoteSnap == null) {
                    DropboxSecureStore.setLastError(app, "الملف السحابي غير صالح أو تالف")
                    refreshState(app, busy = false)
                    return
                }
                val localSnap = EarningRepository.get(app).loadSnapshot()
                val localSummary = localSnap?.let {
                    SyncSnapshotSummary.fromSnapshot(it, deviceName(), System.currentTimeMillis())
                } ?: SyncSnapshotSummary(deviceName(), System.currentTimeMillis(), 0, 0, 0, 0L, remoteSnap.currency)
                val meta = DropboxLogic.extractMeta(plain)
                val remoteSummary = SyncSnapshotSummary.fromSnapshot(
                    remoteSnap,
                    meta?.deviceName ?: "هاتف آخر",
                    meta?.savedAtMs?.takeIf { it > 0L } ?: dl.serverModifiedMs
                )
                DropboxSecureStore.setLastRemoteInfo(app, remoteSummary.deviceName, remoteSummary.savedAtMs)
                DropboxSecureStore.setLastError(app, "")
                val deferredRev = DropboxSecureStore.deferredRev(app)
                if (DropboxSecureStore.isDeferred(app) && deferredRev.isNotBlank() && deferredRev != dl.rev) {
                    DropboxSecureStore.setDeferred(app, false)
                }
                _uiState.value = _uiState.value.copy(
                    needsPasswordRetry = false,
                    pendingReview = DropboxConflictData(
                        isConflict = isConflict,
                        remoteRev = dl.rev,
                        remoteServerModifiedMs = dl.serverModifiedMs,
                        rawRemoteEncrypted = dl.rawContent,
                        remotePlainJson = plain,
                        remoteSnapshot = remoteSnap,
                        remoteSummary = remoteSummary,
                        localSummary = localSummary
                    )
                )
                refreshState(app, busy = false)
            }
        }
    }

    private fun ensureAccessToken(app: Context): String? {
        val access = DropboxSecureStore.readAccessToken(app)
        val expiresAt = DropboxSecureStore.tokenExpiresAtMs(app)
        if (!access.isNullOrBlank() && System.currentTimeMillis() < expiresAt) return access
        return refreshTokenNow(app)
    }

    private fun refreshTokenNow(app: Context): String? {
        val refresh = DropboxSecureStore.readRefreshToken(app)
        val appKey = DropboxSecureStore.effectiveAppKey(app)
        if (refresh.isNullOrBlank() || !DropboxLogic.isValidAppKey(appKey)) {
            DropboxSecureStore.setLastError(app, "أعد ربط حساب Dropbox")
            return null
        }
        val res = DropboxClient.refreshAccessToken(appKey, refresh)
        return res.onSuccess { tr ->
            DropboxSecureStore.saveTokens(app, tr.accessToken, tr.refreshToken, tr.expiresInSec)
        }.onFailure { err ->
            DropboxSecureStore.setLastError(app, err.message ?: "تعذر تجديد صلاحية Dropbox")
        }.getOrNull()?.accessToken
    }

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
