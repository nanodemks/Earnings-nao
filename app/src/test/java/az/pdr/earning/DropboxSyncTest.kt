package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64

class DropboxSyncTest {
    private val sampleJson = """{"items":[
        {"type":"work","date":"2026-05-01","mins":60,"rate":15},
        {"type":"work","date":"2026-05-02","note":"عن بعد: صيانة","amount":40},
        {"type":"adv","date":"2026-05-02","amount":10}],
        "currency":"DH","rate":15,"carry":0,"archive":[]}"""

    @Test
    fun decideSync_allStates() {
        // Remote missing -> upload
        assertEquals(SyncDecision.NEED_UPLOAD, DropboxLogic.decideSync(null, null, false))
        assertEquals(SyncDecision.NEED_UPLOAD, DropboxLogic.decideSync("rev1", null, false))
        assertEquals(SyncDecision.NEED_UPLOAD, DropboxLogic.decideSync("rev1", "", true))

        // First sync while remote already exists -> conflict (explicit user decision)
        assertEquals(SyncDecision.CONFLICT, DropboxLogic.decideSync(null, "rev1", false))
        assertEquals(SyncDecision.CONFLICT, DropboxLogic.decideSync("", "rev1", true))

        // Same rev
        assertEquals(SyncDecision.UP_TO_DATE, DropboxLogic.decideSync("rev1", "rev1", false))
        assertEquals(SyncDecision.NEED_UPLOAD, DropboxLogic.decideSync("rev1", "rev1", true))

        // Changed rev
        assertEquals(SyncDecision.NEED_DOWNLOAD, DropboxLogic.decideSync("rev1", "rev2", false))
        assertEquals(SyncDecision.CONFLICT, DropboxLogic.decideSync("rev1", "rev2", true))
    }

    @Test
    fun pkceAndAuthorizeUrl() {
        val pkce = DropboxLogic.generatePkce(SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) })
        assertTrue(pkce.codeVerifier.length >= 43)
        assertEquals(DropboxLogic.sha256Base64Url(pkce.codeVerifier), pkce.codeChallenge)
        assertFalse(pkce.codeChallenge.contains('='))
        assertFalse(pkce.codeChallenge.contains('+'))
        assertFalse(pkce.codeChallenge.contains('/'))

        val state = DropboxLogic.generateState()
        assertTrue(state.length >= 24)
        val url = DropboxLogic.buildAuthorizeUrl("abc12345xyz", pkce.codeChallenge, state)
        assertTrue(url.startsWith("https://www.dropbox.com/oauth2/authorize?"))
        assertTrue(url.contains("client_id=abc12345xyz"))
        assertTrue(url.contains("token_access_type=offline"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("redirect_uri=earning-dbx%3A%2F%2Foauth"))
        assertTrue(url.contains("state="))
    }

    @Test
    fun appKeyValidation() {
        assertTrue(DropboxLogic.isValidAppKey("abc123DEF456ghi"))
        assertFalse(DropboxLogic.isValidAppKey("short"))
        assertFalse(DropboxLogic.isValidAppKey("bad key with spaces"))
        assertFalse(DropboxLogic.isValidAppKey("bad/key?x=1"))
        assertEquals("myValidKey123", DropboxLogic.sanitizeAppKey("  myValidKey123 \n"))
    }

    @Test
    fun parseOAuthCallback_validation() {
        val ok = DropboxLogic.parseOAuthCallback(
            "earning-dbx://oauth?code=AUTH_CODE_99&state=STATE_OK",
            "STATE_OK"
        )
        assertTrue(ok.isSuccess)
        assertEquals("AUTH_CODE_99", ok.getOrThrow())

        // State mismatch must fail
        val badState = DropboxLogic.parseOAuthCallback(
            "earning-dbx://oauth?code=AUTH_CODE_99&state=WRONG",
            "STATE_OK"
        )
        assertTrue(badState.isFailure)

        // Error param must fail
        val errParam = DropboxLogic.parseOAuthCallback(
            "earning-dbx://oauth?error=access_denied&error_description=User+cancelled&state=STATE_OK",
            "STATE_OK"
        )
        assertTrue(errParam.isFailure)
        assertEquals("User cancelled", errParam.exceptionOrNull()?.message)

        // Wrong scheme/host must fail
        assertTrue(
            DropboxLogic.parseOAuthCallback("https://evil.example/oauth?code=1&state=STATE_OK", "STATE_OK").isFailure
        )
        assertTrue(
            DropboxLogic.parseOAuthCallback("earning-dbx://wrong?code=1&state=STATE_OK", "STATE_OK").isFailure
        )

        // Missing code must fail
        assertTrue(
            DropboxLogic.parseOAuthCallback("earning-dbx://oauth?state=STATE_OK", "STATE_OK").isFailure
        )
    }

    @Test
    fun uploadArgHeaderAndErrorDetection() {
        val addHeader = DropboxLogic.buildUploadArgHeader(DropboxLogic.SYNC_PATH, expectedRev = null, forceOverwrite = false)
        assertTrue(addHeader.contains("\"mode\":\"add\""))
        assertTrue(addHeader.contains("\"autorename\":false"))
        assertTrue(addHeader.contains("\"strict_conflict\":true"))

        val updateHeader = DropboxLogic.buildUploadArgHeader(DropboxLogic.SYNC_PATH, expectedRev = "015e9c3a", forceOverwrite = false)
        assertTrue(updateHeader.contains("\".tag\":\"update\""))
        assertTrue(updateHeader.contains("\"update\":\"015e9c3a\""))

        val overwriteHeader = DropboxLogic.buildUploadArgHeader(DropboxLogic.SYNC_PATH, expectedRev = null, forceOverwrite = true)
        assertTrue(overwriteHeader.contains("\"mode\":\"overwrite\""))
        assertTrue(overwriteHeader.contains("\"strict_conflict\":false"))

        val escaped = DropboxLogic.escapeHeaderJson("""{"path":"/ملف.json"}""")
        assertTrue(escaped.all { it.code < 0x80 })
        assertTrue(escaped.contains("\\u0645"))

        assertTrue(DropboxLogic.isPathNotFoundError(409, """{"error_summary":"path/not_found/.."}"""))
        assertFalse(DropboxLogic.isPathNotFoundError(404, """{"error_summary":"path/not_found/.."}"""))
        assertTrue(DropboxLogic.isConflictError(409, """{"error_summary":"path/conflict/file/.."}"""))
        assertFalse(DropboxLogic.isConflictError(409, """{"error_summary":"path/not_found/.."}"""))
    }

    @Test
    fun encryptedMetaRoundtrip() {
        val snap = Backup.parse(sampleJson)
        val ts = 1_760_000_000_000L
        val plain = DropboxLogic.injectMetaAndExport(snap, null, "Pixel 9", ts)
        val encrypted = Backup.encrypt(plain, "SyncPass#2026")
        assertTrue(Backup.isEncrypted(encrypted))

        val decrypted = Backup.decrypt(encrypted, "SyncPass#2026")
        val meta = DropboxLogic.extractMeta(decrypted)
        assertNotNull(meta)
        assertEquals("Pixel 9", meta!!.deviceName)
        assertEquals(ts, meta.savedAtMs)

        val reparsed = Backup.parse(decrypted)
        assertEquals(snap.records.size, reparsed.records.size)
        assertEquals(Backup.summarize(snap).due, Backup.summarize(reparsed).due)

        assertNull(DropboxLogic.extractMeta(sampleJson))
        // Wrong password throws
        val wrong = runCatching { Backup.decrypt(encrypted, "WrongPass") }
        assertTrue(wrong.isFailure)
    }

    @Test
    fun formatRelativeTimeAndServerModified() {
        val now = 1_760_000_000_000L
        assertEquals("لم يحدث بعد", DropboxLogic.formatRelativeTime(0L, now))
        assertEquals("الآن", DropboxLogic.formatRelativeTime(now - 10_000L, now))
        assertEquals("قبل 5 د", DropboxLogic.formatRelativeTime(now - 5 * 60_000L, now))
        assertEquals("قبل 3 س", DropboxLogic.formatRelativeTime(now - 3 * 3600_000L, now))
        assertEquals("أمس", DropboxLogic.formatRelativeTime(now - 26 * 3600_000L, now))
        assertEquals("قبل 4 أيام", DropboxLogic.formatRelativeTime(now - 4 * 86_400_000L, now))

        assertTrue(DropboxLogic.parseServerModifiedMs("2026-05-01T12:30:00Z") > 0L)
        assertEquals(0L, DropboxLogic.parseServerModifiedMs("invalid"))
        assertEquals(0L, DropboxLogic.parseServerModifiedMs(null))
    }

    @Test
    fun sha256Base64Url_knownValue() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, DropboxLogic.sha256Base64Url(verifier))
        assertTrue(Base64.getUrlDecoder().decode(expectedChallenge).size == 32)
    }
}
