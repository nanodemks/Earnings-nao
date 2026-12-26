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
 * Protects the optional auto-backup password inside Android Keystore (AES-256-GCM).
 * Plaintext password is never stored on disk.
 */
object BackupCryptoStore {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "earning_auto_backup_pw_key"
    private const val PREFS_NAME = "backup_crypto_store"
    private const val KEY_CIPHER = "pw_cipher"
    private const val KEY_IV = "pw_iv"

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

    fun savePassword(context: Context, password: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encBytes = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        val b64 = Base64.getEncoder()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_IV, b64.encodeToString(cipher.iv))
            .putString(KEY_CIPHER, b64.encodeToString(encBytes))
            .apply()
    }

    fun readPassword(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ivStr = prefs.getString(KEY_IV, null) ?: return null
        val ctStr = prefs.getString(KEY_CIPHER, null) ?: return null
        return runCatching {
            val dec = Base64.getDecoder()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, dec.decode(ivStr)))
            String(cipher.doFinal(dec.decode(ctStr)), Charsets.UTF_8)
        }.onFailure {
            ErrorLog.record(context, "BackupCryptoRead", it)
        }.getOrNull()
    }

    fun hasPassword(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_CIPHER, null).isNullOrBlank() &&
            !prefs.getString(KEY_IV, null).isNullOrBlank()
    }

    fun clearPassword(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_IV)
            .remove(KEY_CIPHER)
            .apply()
    }
}
