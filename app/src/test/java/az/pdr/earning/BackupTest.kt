package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupTest {
    private val sample = """{"items":[
        {"type":"work","date":"2026-01-01","mins":25,"rate":10},
        {"type":"work","date":"2026-01-01","mins":25,"rate":10},
        {"type":"work","date":"2026-01-02","note":"عن بعد: إصلاح","amount":30},
        {"type":"adv","date":"2026-01-02","amount":5.5}],
        "carry":2,"archive":[{"paidAt":"2025-12-31","due":100,"received":90,"items":[]}]}"""

    @Test
    fun totals() {
        val s = Backup.read(sample)
        assertEquals(3833L, s.current.work)
        assertEquals(3483L, s.due)
        assertEquals(2, s.current.days)
        assertEquals(9000L, s.payments.single().received)
    }

    @Test
    fun encrypted() {
        val salt = ByteArray(16) { 1 }
        val iv = ByteArray(12) { 2 }
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec("سر123456".toCharArray(), salt, 100000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val b64 = Base64.getEncoder()
        val data = b64.encodeToString(cipher.doFinal(sample.toByteArray()))
        val file = """{"enc":1,"iter":100000,"salt":"${b64.encodeToString(salt)}","iv":"${b64.encodeToString(iv)}","data":"$data"}"""
        assertTrue(Backup.isEncrypted(file))
        assertEquals(sample, Backup.decrypt(file, "سر123456"))
    }
}
