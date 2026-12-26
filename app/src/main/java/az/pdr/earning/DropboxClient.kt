package az.pdr.earning

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class DropboxTokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSec: Long
)

sealed class DropboxMetadataResult {
    data class Found(val rev: String, val serverModifiedMs: Long, val sizeBytes: Long) : DropboxMetadataResult()
    data object NotFound : DropboxMetadataResult()
    data object Unauthorized : DropboxMetadataResult()
    data class Error(val message: String) : DropboxMetadataResult()
}

sealed class DropboxDownloadResult {
    data class Success(val rawContent: String, val rev: String, val serverModifiedMs: Long) : DropboxDownloadResult()
    data object NotFound : DropboxDownloadResult()
    data object Unauthorized : DropboxDownloadResult()
    data class Error(val message: String) : DropboxDownloadResult()
}

sealed class DropboxUploadResult {
    data class Success(val rev: String, val serverModifiedMs: Long) : DropboxUploadResult()
    data object Conflict : DropboxUploadResult()
    data object Unauthorized : DropboxUploadResult()
    data class Error(val message: String) : DropboxUploadResult()
}

/**
 * Lightweight zero-dependency HTTPS client for Dropbox API v2.
 */
object DropboxClient {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 25_000

    private fun openHttpsPost(urlStr: String): HttpURLConnection {
        val url = URL(urlStr)
        require(url.protocol.equals("https", ignoreCase = true)) { "HTTPS required" }
        require(url.host.lowercase() in DropboxLogic.ALLOWED_HOSTS) { "Host not allowed" }
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            useCaches = false
            instanceFollowRedirects = false
        }
    }

    private fun readBounded(stream: InputStream?, maxBytes: Int = DropboxLogic.MAX_RESPONSE_BYTES): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { s ->
            while (true) {
                val n = s.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) error("حجم الملف السحابي أكبر من الحد المسموح")
                out.write(buf, 0, n)
            }
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun formBody(pairs: List<Pair<String, String>>): ByteArray =
        pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }.toByteArray(StandardCharsets.UTF_8)

    fun exchangeCodeForTokens(appKey: String, code: String, codeVerifier: String): Result<DropboxTokenResponse> =
        runCatching {
            val conn = openHttpsPost(DropboxLogic.TOKEN_URL).apply {
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            try {
                conn.outputStream.use {
                    it.write(
                        formBody(
                            listOf(
                                "grant_type" to "authorization_code",
                                "code" to code,
                                "client_id" to appKey.trim(),
                                "code_verifier" to codeVerifier,
                                "redirect_uri" to DropboxLogic.REDIRECT_URI
                            )
                        )
                    )
                }
                val codeHttp = conn.responseCode
                val body = readBounded(if (codeHttp in 200..299) conn.inputStream else conn.errorStream, 256 * 1024)
                if (codeHttp !in 200..299) {
                    val msg = runCatching { JSONObject(body).optString("error_description") }.getOrNull().orEmpty()
                    error(msg.ifBlank { "تعذر إكمال الربط مع Dropbox ($codeHttp)" })
                }
                val json = JSONObject(body)
                val access = json.getString("access_token")
                val refresh = json.optString("refresh_token").takeIf { it.isNotBlank() }
                val exp = json.optLong("expires_in", 14_400L)
                DropboxTokenResponse(access, refresh, exp)
            } finally {
                conn.disconnect()
            }
        }

    fun refreshAccessToken(appKey: String, refreshToken: String): Result<DropboxTokenResponse> =
        runCatching {
            val conn = openHttpsPost(DropboxLogic.TOKEN_URL).apply {
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            try {
                conn.outputStream.use {
                    it.write(
                        formBody(
                            listOf(
                                "grant_type" to "refresh_token",
                                "refresh_token" to refreshToken,
                                "client_id" to appKey.trim()
                            )
                        )
                    )
                }
                val codeHttp = conn.responseCode
                val body = readBounded(if (codeHttp in 200..299) conn.inputStream else conn.errorStream, 256 * 1024)
                if (codeHttp !in 200..299) {
                    error("انتهت صلاحية ربط Dropbox ($codeHttp) — أعد الربط")
                }
                val json = JSONObject(body)
                val access = json.getString("access_token")
                val exp = json.optLong("expires_in", 14_400L)
                DropboxTokenResponse(access, refreshToken, exp)
            } finally {
                conn.disconnect()
            }
        }

    fun getMetadata(accessToken: String, path: String = DropboxLogic.SYNC_PATH): DropboxMetadataResult =
        runCatching {
            val conn = openHttpsPost(DropboxLogic.METADATA_URL).apply {
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                val arg = JSONObject().put("path", path).put("include_deleted", false).toString()
                conn.outputStream.use { it.write(arg.toByteArray(StandardCharsets.UTF_8)) }
                val http = conn.responseCode
                val body = readBounded(if (http in 200..299) conn.inputStream else conn.errorStream, 256 * 1024)
                when {
                    http in 200..299 -> {
                        val json = JSONObject(body)
                        DropboxMetadataResult.Found(
                            rev = json.getString("rev"),
                            serverModifiedMs = DropboxLogic.parseServerModifiedMs(json.optString("server_modified")),
                            sizeBytes = json.optLong("size", 0L)
                        )
                    }
                    http == 401 -> DropboxMetadataResult.Unauthorized
                    DropboxLogic.isPathNotFoundError(http, body) -> DropboxMetadataResult.NotFound
                    else -> DropboxMetadataResult.Error("تعذر فحص Dropbox ($http)")
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { DropboxMetadataResult.Error(it.message ?: "لا يوجد اتصال بالإنترنت") }

    fun downloadFile(accessToken: String, path: String = DropboxLogic.SYNC_PATH): DropboxDownloadResult =
        runCatching {
            val conn = openHttpsPost(DropboxLogic.DOWNLOAD_URL).apply {
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Dropbox-API-Arg", DropboxLogic.escapeHeaderJson(JSONObject().put("path", path).toString()))
                doOutput = false
            }
            try {
                val http = conn.responseCode
                when {
                    http in 200..299 -> {
                        val metaHeader = conn.getHeaderField("Dropbox-API-Result").orEmpty()
                        val meta = runCatching { JSONObject(metaHeader) }.getOrNull()
                        val rev = meta?.optString("rev").orEmpty()
                        val modMs = DropboxLogic.parseServerModifiedMs(meta?.optString("server_modified"))
                        val raw = readBounded(conn.inputStream)
                        DropboxDownloadResult.Success(raw, rev, modMs)
                    }
                    http == 401 -> DropboxDownloadResult.Unauthorized
                    else -> {
                        val body = readBounded(conn.errorStream, 256 * 1024)
                        if (DropboxLogic.isPathNotFoundError(http, body)) DropboxDownloadResult.NotFound
                        else DropboxDownloadResult.Error("تعذر تحميل النسخة السحابية ($http)")
                    }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { DropboxDownloadResult.Error(it.message ?: "لا يوجد اتصال بالإنترنت") }

    fun uploadFile(
        accessToken: String,
        content: String,
        expectedRev: String?,
        forceOverwrite: Boolean = false,
        path: String = DropboxLogic.SYNC_PATH
    ): DropboxUploadResult =
        runCatching {
            val argHeader = DropboxLogic.buildUploadArgHeader(path, expectedRev, forceOverwrite)
            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            val conn = openHttpsPost(DropboxLogic.UPLOAD_URL).apply {
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", "application/octet-stream")
                setRequestProperty("Dropbox-API-Arg", argHeader)
                setFixedLengthStreamingMode(bytes.size)
            }
            try {
                conn.outputStream.use { it.write(bytes) }
                val http = conn.responseCode
                val body = readBounded(if (http in 200..299) conn.inputStream else conn.errorStream, 256 * 1024)
                when {
                    http in 200..299 -> {
                        val json = JSONObject(body)
                        DropboxUploadResult.Success(
                            rev = json.getString("rev"),
                            serverModifiedMs = DropboxLogic.parseServerModifiedMs(json.optString("server_modified"))
                        )
                    }
                    http == 401 -> DropboxUploadResult.Unauthorized
                    DropboxLogic.isConflictError(http, body) -> DropboxUploadResult.Conflict
                    else -> DropboxUploadResult.Error("تعذر رفع النسخة السحابية ($http)")
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { DropboxUploadResult.Error(it.message ?: "لا يوجد اتصال بالإنترنت") }
}
