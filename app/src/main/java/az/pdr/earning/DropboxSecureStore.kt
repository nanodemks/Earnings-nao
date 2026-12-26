package az.pdr.earning

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore store for Dropbox OAuth tokens, sync password,
 * custom App Key, and temporary PKCE/OAuth state values. No secrets are stored in plaintext.
 */
object DropboxSecureStore {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "earning_dropbox_secure_key"
    private const val SECURE_PREFS = "dropbox_secure_store"
    private const val META_PREFS = "dropbox_sync_meta"

    private const val S_APP_KEY = "app_key"
    private const val S_ACCESS_TOKEN = "access_token"
    private const val S_REFRESH_TOKEN = "refresh_token"
    private const val S_SYNC_PASSWORD = "sync_password"
    private const val S_PKCE_VERIFIER = "pkce_verifier"
    private const val S_OAUTH_STATE = "oauth_state"

    private const val M_ENABLED = "enabled"
    private const val M_TOKEN_EXPIRES_AT = "token_expires_at"
    private const val M_LAST_REV = "last_synced_rev"
    private const val M_LOCAL_DIRTY = "local_dirty"
    private const val M_LAST_CHECK_AT = "last_check_at"
    private const val M_LAST_UPLOAD_AT = "last_upload_at"
    private const val M_LAST_REMOTE_DEVICE = "last_remote_device"
    private const val M_LAST_REMOTE_MOD = "last_remote_mod"
    private const val M_LAST_ERROR = "last_error"
    private const val M_DEFERRED = "deferred"
    private const val M_DEFERRED_REV = "deferred_rev"

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun putSecret(context: Context, name: String, value: String) {
        val prefs = context.applicationContext.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)
        if (value.isEmpty()) {
            prefs.edit().remove("${name}_iv").remove("${name}_ct").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        prefs.edit()
            .putString("${name}_iv", enc.encodeToString(cipher.iv))
            .putString("${name}_ct", enc.encodeToString(ct))
            .apply()
    }

    private fun getSecret(context: Context, name: String): String? {
        val prefs = context.applicationContext.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)
        val ivStr = prefs.getString("${name}_iv", null) ?: return null
        val ctStr = prefs.getString("${name}_ct", null) ?: return null
        return runCatching {
            val dec = Base64.getDecoder()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, dec.decode(ivStr)))
            String(cipher.doFinal(dec.decode(ctStr)), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun meta(context: Context) =
        context.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)

    fun saveCustomAppKey(context: Context, appKey: String) =
        putSecret(context, S_APP_KEY, DropboxLogic.sanitizeAppKey(appKey))

    fun readCustomAppKey(context: Context): String = getSecret(context, S_APP_KEY).orEmpty()

    fun buildAppKey(): String = BuildConfig.DROPBOX_APP_KEY.trim()

    fun effectiveAppKey(context: Context): String {
        val custom = readCustomAppKey(context).trim()
        return if (custom.isNotEmpty()) custom else buildAppKey()
    }

    fun isUsingBuildAppKey(context: Context): Boolean =
        readCustomAppKey(context).isBlank() && buildAppKey().isNotEmpty()

    fun saveTokens(context: Context, accessToken: String, refreshToken: String?, expiresInSec: Long) {
        putSecret(context, S_ACCESS_TOKEN, accessToken)
        if (!refreshToken.isNullOrBlank()) {
            putSecret(context, S_REFRESH_TOKEN, refreshToken)
        }
        val expiresAt = System.currentTimeMillis() + (expiresInSec.coerceAtLeast(300L) - 120L) * 1000L
        meta(context).edit()
            .putLong(M_TOKEN_EXPIRES_AT, expiresAt)
            .putBoolean(M_ENABLED, true)
            .apply()
    }

    fun readAccessToken(context: Context): String? = getSecret(context, S_ACCESS_TOKEN)
    fun readRefreshToken(context: Context): String? = getSecret(context, S_REFRESH_TOKEN)
    fun tokenExpiresAtMs(context: Context): Long = meta(context).getLong(M_TOKEN_EXPIRES_AT, 0L)
    fun isConnected(context: Context): Boolean =
        !readRefreshToken(context).isNullOrBlank() || !readAccessToken(context).isNullOrBlank()

    fun saveSyncPassword(context: Context, password: String) = putSecret(context, S_SYNC_PASSWORD, password)
    fun readSyncPassword(context: Context): String? = getSecret(context, S_SYNC_PASSWORD)
    fun hasSyncPassword(context: Context): Boolean = !readSyncPassword(context).isNullOrBlank()

    fun saveOAuthSession(context: Context, codeVerifier: String, state: String) {
        putSecret(context, S_PKCE_VERIFIER, codeVerifier)
        putSecret(context, S_OAUTH_STATE, state)
    }

    fun readPkceVerifier(context: Context): String = getSecret(context, S_PKCE_VERIFIER).orEmpty()
    fun readOAuthState(context: Context): String = getSecret(context, S_OAUTH_STATE).orEmpty()
    fun clearOAuthSession(context: Context) {
        putSecret(context, S_PKCE_VERIFIER, "")
        putSecret(context, S_OAUTH_STATE, "")
    }

    fun isEnabled(context: Context): Boolean = meta(context).getBoolean(M_ENABLED, true)
    fun setEnabled(context: Context, enabled: Boolean) = meta(context).edit().putBoolean(M_ENABLED, enabled).apply()

    fun lastSyncedRev(context: Context): String? =
        meta(context).getString(M_LAST_REV, null)?.takeIf { it.isNotBlank() }

    fun setLastSyncedRev(context: Context, rev: String?) {
        meta(context).edit().putString(M_LAST_REV, rev.orEmpty()).apply()
    }

    fun isLocalDirty(context: Context): Boolean = meta(context).getBoolean(M_LOCAL_DIRTY, false)
    fun setLocalDirty(context: Context, dirty: Boolean) = meta(context).edit().putBoolean(M_LOCAL_DIRTY, dirty).apply()

    fun lastCheckAtMs(context: Context): Long = meta(context).getLong(M_LAST_CHECK_AT, 0L)
    fun setLastCheckAtMs(context: Context, ms: Long) = meta(context).edit().putLong(M_LAST_CHECK_AT, ms).apply()

    fun lastUploadAtMs(context: Context): Long = meta(context).getLong(M_LAST_UPLOAD_AT, 0L)
    fun setLastUploadAtMs(context: Context, ms: Long) = meta(context).edit().putLong(M_LAST_UPLOAD_AT, ms).apply()

    fun lastRemoteDevice(context: Context): String = meta(context).getString(M_LAST_REMOTE_DEVICE, "").orEmpty()
    fun lastRemoteModMs(context: Context): Long = meta(context).getLong(M_LAST_REMOTE_MOD, 0L)
    fun setLastRemoteInfo(context: Context, device: String, modMs: Long) {
        meta(context).edit()
            .putString(M_LAST_REMOTE_DEVICE, device)
            .putLong(M_LAST_REMOTE_MOD, modMs)
            .apply()
    }

    fun lastError(context: Context): String = meta(context).getString(M_LAST_ERROR, "").orEmpty()
    fun setLastError(context: Context, err: String) = meta(context).edit().putString(M_LAST_ERROR, err).apply()

    fun isDeferred(context: Context): Boolean = meta(context).getBoolean(M_DEFERRED, false)
    fun deferredRev(context: Context): String = meta(context).getString(M_DEFERRED_REV, "").orEmpty()
    fun setDeferred(context: Context, deferred: Boolean) {
        val edit = meta(context).edit().putBoolean(M_DEFERRED, deferred)
        if (!deferred) edit.remove(M_DEFERRED_REV)
        edit.apply()
    }
    fun setDeferredForRev(context: Context, rev: String) {
        meta(context).edit()
            .putBoolean(M_DEFERRED, true)
            .putString(M_DEFERRED_REV, rev)
            .apply()
    }

    fun clearTokensAndSession(context: Context) {
        putSecret(context, S_ACCESS_TOKEN, "")
        putSecret(context, S_REFRESH_TOKEN, "")
        clearOAuthSession(context)
        meta(context).edit()
            .remove(M_TOKEN_EXPIRES_AT)
            .remove(M_LAST_REV)
            .remove(M_LAST_CHECK_AT)
            .remove(M_LAST_UPLOAD_AT)
            .remove(M_LAST_REMOTE_DEVICE)
            .remove(M_LAST_REMOTE_MOD)
            .remove(M_LAST_ERROR)
            .remove(M_DEFERRED)
            .remove(M_DEFERRED_REV)
            .putBoolean(M_LOCAL_DIRTY, false)
            .apply()
    }
}
