package az.pdr.earning

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure Kotlin PIN hashing & lockout helper (PBKDF2-SHA256 + random salt + constant-time compare).
 * Format: p2$<len>$<saltBase64>$<hashBase64>
 */
object PinCrypto {
    const val DEFAULT_ITERATIONS = 210_000
    private val random = SecureRandom()

    fun isValidPin(pin: String): Boolean =
        (pin.length == 4 || pin.length == 6) && pin.all { it in '0'..'9' }

    fun hash(pin: String, iterations: Int = DEFAULT_ITERATIONS): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val derived = derive(pin, salt, iterations)
        val enc = Base64.getEncoder()
        return "p2$${pin.length}$${enc.encodeToString(salt)}$${enc.encodeToString(derived)}"
    }

    fun verify(pin: String, stored: String, iterations: Int = DEFAULT_ITERATIONS): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "p2") return false
        val expectedLen = parts[1].toIntOrNull() ?: return false
        if (pin.length != expectedLen || !pin.all { it in '0'..'9' }) return false
        val dec = Base64.getDecoder()
        val salt = runCatching { dec.decode(parts[2]) }.getOrNull() ?: return false
        val expectedHash = runCatching { dec.decode(parts[3]) }.getOrNull() ?: return false
        val actualHash = derive(pin, salt, iterations)
        return MessageDigest.isEqual(actualHash, expectedHash)
    }

    fun pinLength(stored: String?): Int {
        if (stored.isNullOrBlank()) return 4
        val parts = stored.split('$')
        return parts.getOrNull(1)?.toIntOrNull()?.takeIf { it == 4 || it == 6 } ?: 4
    }

    fun computeLockoutSeconds(failCount: Int): Int {
        if (failCount <= 0 || failCount % 5 != 0) return 0
        return minOf(30 * (failCount / 5), 600)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }
}

class SecurityPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("security_prefs", Context.MODE_PRIVATE)

    var pinHash by mutableStateOf(prefs.getString("pin_hash", "").orEmpty())
        private set

    var biometricEnabled by mutableStateOf(prefs.getBoolean("bio_enabled", false))
        private set

    var lockAfterSeconds by mutableIntStateOf(
        prefs.getInt("lock_after_sec", 60).takeIf { it in listOf(0, 30, 60, 300) } ?: 60
    )
        private set

    var hideRecents by mutableStateOf(prefs.getBoolean("hide_recents", false))
        private set

    var pinFailCount by mutableIntStateOf(prefs.getInt("pin_fail_count", 0))
        private set

    var pinLockUntilMs by mutableLongStateOf(prefs.getLong("pin_lock_until_ms", 0L))
        private set

    val hasPin: Boolean
        get() = pinHash.isNotEmpty()

    val pinLength: Int
        get() = PinCrypto.pinLength(pinHash)

    fun savePinHash(hash: String) {
        pinHash = hash
        pinFailCount = 0
        pinLockUntilMs = 0L
        prefs.edit()
            .putString("pin_hash", hash)
            .putInt("pin_fail_count", 0)
            .putLong("pin_lock_until_ms", 0L)
            .apply()
    }

    fun removePin() {
        pinHash = ""
        biometricEnabled = false
        pinFailCount = 0
        pinLockUntilMs = 0L
        prefs.edit()
            .remove("pin_hash")
            .putBoolean("bio_enabled", false)
            .putInt("pin_fail_count", 0)
            .putLong("pin_lock_until_ms", 0L)
            .apply()
    }

    fun updateBiometricEnabled(enabled: Boolean) {
        biometricEnabled = enabled
        prefs.edit().putBoolean("bio_enabled", enabled).apply()
    }

    fun updateLockAfterSeconds(seconds: Int) {
        val safe = if (seconds in listOf(0, 30, 60, 300)) seconds else 60
        lockAfterSeconds = safe
        prefs.edit().putInt("lock_after_sec", safe).apply()
    }

    fun updateHideRecents(hide: Boolean) {
        hideRecents = hide
        prefs.edit().putBoolean("hide_recents", hide).apply()
    }

    fun recordPinFailure(nowMs: Long = System.currentTimeMillis()): Int {
        val next = pinFailCount + 1
        pinFailCount = next
        val waitSec = PinCrypto.computeLockoutSeconds(next)
        val until = if (waitSec > 0) nowMs + waitSec * 1000L else pinLockUntilMs
        pinLockUntilMs = until
        prefs.edit()
            .putInt("pin_fail_count", next)
            .putLong("pin_lock_until_ms", until)
            .apply()
        return waitSec
    }

    fun resetPinFailures() {
        pinFailCount = 0
        pinLockUntilMs = 0L
        prefs.edit()
            .putInt("pin_fail_count", 0)
            .putLong("pin_lock_until_ms", 0L)
            .apply()
    }
}

object BiometricHelper {
    fun canAuthenticate(context: Context): Boolean {
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        context: Context,
        title: String = "فتح earning",
        subtitle: String = "تحقق بالبصمة للمتابعة",
        negativeText: String = "استخدام الرمز",
        onSuccess: () -> Unit,
        onFailure: (String?) -> Unit
    ): CancellationSignal {
        val signal = CancellationSignal()
        val prompt = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .setNegativeButton(negativeText, context.mainExecutor) { _, _ ->
                onFailure(null)
            }
            .build()

        prompt.authenticate(
            signal,
            context.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    val userCancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    onFailure(if (userCancelled) null else errString?.toString())
                }

                override fun onAuthenticationFailed() {
                    // System shows inline feedback; keep listening
                }
            }
        )
        return signal
    }
}
