package az.pdr.earning

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

data class PkcePair(
    val codeVerifier: String,
    val codeChallenge: String
)

enum class SyncDecision {
    UP_TO_DATE,
    NEED_UPLOAD,
    NEED_DOWNLOAD,
    CONFLICT
}

enum class DropboxSyncStatus(val label: String) {
    NOT_LINKED("غير مرتبط"),
    NEEDS_PASSWORD("بانتظار كلمة السر"),
    SYNCED("متزامن"),
    CHECKING("جارٍ الفحص…"),
    UPLOADING("جارٍ الرفع…"),
    PENDING_UPLOAD("بانتظار الرفع"),
    REMOTE_UPDATE("نسخة أحدث متاحة"),
    CONFLICT("تعارض يحتاج قرارك"),
    PASSWORD_MISMATCH("كلمة السر غير مطابقة"),
    ERROR("تعذرت المزامنة")
}

data class SyncDeviceMeta(
    val deviceName: String,
    val savedAtMs: Long,
    val syncVersion: Int = 1
)

data class SyncSnapshotSummary(
    val deviceName: String,
    val savedAtMs: Long,
    val recordsCount: Int,
    val jobsCount: Int,
    val paymentsCount: Int,
    val dueCents: Long,
    val currency: String
) {
    companion object {
        fun fromSnapshot(snapshot: Snapshot, deviceName: String, savedAtMs: Long): SyncSnapshotSummary {
            val s = Backup.summarize(snapshot)
            return SyncSnapshotSummary(
                deviceName = deviceName.ifBlank { "هذا الهاتف" },
                savedAtMs = savedAtMs,
                recordsCount = snapshot.records.count { it.deletedAt == 0L },
                jobsCount = snapshot.jobs.count { it.deletedAt == 0L },
                paymentsCount = snapshot.payments.size,
                dueCents = s.due,
                currency = s.currency.ifBlank { "DH" }
            )
        }
    }
}

object DropboxLogic {
    const val SYNC_PATH = "/earning-android-sync.enc.json"
    const val REDIRECT_SCHEME = "earning-dbx"
    const val REDIRECT_HOST = "oauth"
    const val REDIRECT_URI = "$REDIRECT_SCHEME://$REDIRECT_HOST"

    const val AUTH_URL = "https://www.dropbox.com/oauth2/authorize"
    const val TOKEN_URL = "https://api.dropboxapi.com/oauth2/token"
    const val METADATA_URL = "https://api.dropboxapi.com/2/files/get_metadata"
    const val UPLOAD_URL = "https://content.dropboxapi.com/2/files/upload"
    const val DOWNLOAD_URL = "https://content.dropboxapi.com/2/files/download"

    val ALLOWED_HOSTS = setOf("api.dropboxapi.com", "content.dropboxapi.com")

    const val AUTO_UPLOAD_DEBOUNCE_MS = 15_000L
    const val CHECK_THROTTLE_MS = 60_000L
    const val MAX_RESPONSE_BYTES = 20 * 1024 * 1024

    private const val META_KEY = "dbxSyncMeta"
    private val appKeyRegex = Regex("^[A-Za-z0-9]{8,64}$")
    private val stampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    fun sanitizeAppKey(raw: String): String = raw.trim()

    fun isValidAppKey(raw: String): Boolean = appKeyRegex.matches(raw.trim())

    fun generatePkce(random: SecureRandom = SecureRandom()): PkcePair {
        val bytes = ByteArray(48).also(random::nextBytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val challenge = sha256Base64Url(verifier)
        return PkcePair(codeVerifier = verifier, codeChallenge = challenge)
    }

    fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun buildAuthorizeUrl(appKey: String, codeChallenge: String, state: String): String {
        fun enc(v: String) = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
        return "$AUTH_URL" +
            "?client_id=${enc(appKey.trim())}" +
            "&response_type=code" +
            "&token_access_type=offline" +
            "&code_challenge=${enc(codeChallenge)}" +
            "&code_challenge_method=S256" +
            "&redirect_uri=${enc(REDIRECT_URI)}" +
            "&state=${enc(state)}"
    }

    fun parseOAuthCallback(uriString: String, expectedState: String): Result<String> {
        val uri = runCatching { URI(uriString) }.getOrElse {
            return Result.failure(IllegalArgumentException("رابط العودة غير صالح"))
        }
        if (!uri.scheme.equals(REDIRECT_SCHEME, ignoreCase = true) ||
            !uri.host.equals(REDIRECT_HOST, ignoreCase = true)
        ) {
            return Result.failure(IllegalArgumentException("مسار العودة غير متوقع"))
        }
        val params = parseQuery(uri.rawQuery.orEmpty())
        val err = params["error"]
        if (!err.isNullOrBlank()) {
            val desc = params["error_description"].orEmpty().ifBlank { err }
            return Result.failure(IllegalStateException(desc))
        }
        val state = params["state"].orEmpty()
        if (expectedState.isBlank() || state.isBlank() ||
            !MessageDigest.isEqual(
                state.toByteArray(StandardCharsets.UTF_8),
                expectedState.toByteArray(StandardCharsets.UTF_8)
            )
        ) {
            return Result.failure(SecurityException("فشل التحقق الأمني من جلسة الربط، حاول مجدداً"))
        }
        val code = params["code"].orEmpty().trim()
        if (code.isBlank()) {
            return Result.failure(IllegalStateException("لم يتم استلام رمز التفويض من Dropbox"))
        }
        return Result.success(code)
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        rawQuery.split('&').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = runCatching { URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8.name()) }.getOrDefault("")
                val v = runCatching { URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8.name()) }.getOrDefault("")
                if (k.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    /**
     * Pure revision-based sync decision (never auto-merges).
     */
    fun decideSync(
        lastSyncedRev: String?,
        remoteRev: String?,
        localDirty: Boolean
    ): SyncDecision {
        val last = lastSyncedRev?.trim().orEmpty()
        val remote = remoteRev?.trim().orEmpty()

        if (remote.isEmpty()) {
            // Remote file does not exist yet (or was deleted on Dropbox)
            return SyncDecision.NEED_UPLOAD
        }
        if (last.isEmpty()) {
            // First sync on this device while a remote file already exists -> ask user explicitly
            return SyncDecision.CONFLICT
        }
        return if (remote == last) {
            if (localDirty) SyncDecision.NEED_UPLOAD else SyncDecision.UP_TO_DATE
        } else {
            if (localDirty) SyncDecision.CONFLICT else SyncDecision.NEED_DOWNLOAD
        }
    }

    fun injectMetaAndExport(
        snapshot: Snapshot,
        widgetConfig: WidgetConfig?,
        deviceName: String,
        savedAtMs: Long
    ): String {
        val base = Backup.export(snapshot, widgetConfig)
        val root = JSONObject(base)
        root.put(
            META_KEY,
            JSONObject().apply {
                put("device", deviceName.ifBlank { "Android" }.take(64))
                put("savedAt", savedAtMs)
                put("v", 1)
            }
        )
        return root.toString()
    }

    fun extractMeta(plainJson: String): SyncDeviceMeta? {
        val root = runCatching { JSONObject(plainJson.removePrefix("\uFEFF")) }.getOrNull() ?: return null
        val meta = root.optJSONObject(META_KEY) ?: return null
        val device = meta.optString("device", "").trim()
        val savedAt = meta.optLong("savedAt", 0L)
        if (device.isEmpty() && savedAt <= 0L) return null
        return SyncDeviceMeta(
            deviceName = device.ifEmpty { "هاتف آخر" },
            savedAtMs = savedAt,
            syncVersion = meta.optInt("v", 1)
        )
    }

    /**
     * Dropbox HTTP headers require ASCII-safe JSON with \uXXXX escaping for non-ASCII chars.
     */
    fun escapeHeaderJson(json: String): String = buildString(json.length) {
        for (ch in json) {
            if (ch.code < 0x80) append(ch)
            else append(String.format(Locale.US, "\\u%04x", ch.code))
        }
    }

    fun buildUploadArgHeader(path: String, expectedRev: String?, forceOverwrite: Boolean = false): String {
        val obj = JSONObject().apply {
            put("path", path)
            when {
                forceOverwrite -> put("mode", "overwrite")
                !expectedRev.isNullOrBlank() -> put(
                    "mode",
                    JSONObject().put(".tag", "update").put("update", expectedRev.trim())
                )
                else -> put("mode", "add")
            }
            put("autorename", false)
            put("mute", true)
            put("strict_conflict", !forceOverwrite)
        }
        return escapeHeaderJson(obj.toString())
    }

    fun isPathNotFoundError(httpCode: Int, errorBody: String): Boolean {
        if (httpCode != 409) return false
        return errorBody.contains("not_found", ignoreCase = true)
    }

    fun isConflictError(httpCode: Int, errorBody: String): Boolean {
        if (httpCode != 409) return false
        return errorBody.contains("conflict", ignoreCase = true) ||
            errorBody.contains("incorrect_offset", ignoreCase = true)
    }

    fun parseServerModifiedMs(isoString: String?): Long {
        if (isoString.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(isoString.trim()).toEpochMilli() }.getOrDefault(0L)
    }

    fun formatRelativeTime(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (ms <= 0L) return "لم يحدث بعد"
        val diffMs = (nowMs - ms).coerceAtLeast(0L)
        val mins = diffMs / 60_000L
        val hours = mins / 60L
        val days = hours / 24L
        return when {
            mins < 1L -> "الآن"
            mins < 60L -> "قبل $mins د"
            hours < 24L -> "قبل $hours س"
            days == 1L -> "أمس"
            days == 2L -> "قبل يومين"
            days < 7L -> "قبل $days أيام"
            else -> LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(stampFmt)
        }
    }
}
