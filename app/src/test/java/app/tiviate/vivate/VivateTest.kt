package app.tiviate.vivate

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.tiviate.data.FuzzyTitle
import app.tiviate.data.backup.BackupCrypto
import app.tiviate.player.PlayerKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Vivate's own parts: backup passwords, the web panel's key, player kinds and fuzzy search. */
@RunWith(AndroidJUnit4::class)
class VivateTest {

    @Test fun lockedBackupComesBackWithTheRightPassword() {
        val json = """{"app":"Vivate","format":1,"tables":{"playlist":[]}}"""
        val locked = BackupCrypto.lock(json, "hunter2")
        assertTrue(BackupCrypto.isLocked(locked))
        assertFalse(BackupCrypto.isLocked(json))
        assertFalse("the logins must not be readable", locked.contains("tables"))
        assertEquals(json, BackupCrypto.unlock(locked, "hunter2"))
    }

    @Test fun lockedBackupRefusesAWrongPassword() {
        val locked = BackupCrypto.lock("{}", "right")
        try { BackupCrypto.unlock(locked, "wrong"); fail("opened with the wrong password") } catch (_: BackupCrypto.WrongPassword) { }
    }

    /** RFC 7914's PBKDF2-HMAC-SHA256 vector: the same key the web panel's WebCrypto makes. */
    @Test fun pbkdf2MatchesTheStandard() {
        val key = BackupCrypto.pbkdf2("passwd", "salt".toByteArray(), 1)
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", key.joinToString("") { "%02x".format(it) })
    }

    @Test fun playerKindsFollowTheKey() {
        assertEquals(PlayerKinds.LIVE, PlayerKinds.of(null))
        assertEquals(PlayerKinds.LIVE, PlayerKinds.of("1:abc"))
        assertEquals(PlayerKinds.VOD, PlayerKinds.of("vod:movie:12"))
        assertEquals(PlayerKinds.VOD, PlayerKinds.of("vod:episode:3"))
        assertEquals(PlayerKinds.ADDON, PlayerKinds.of("vod:addon:movie:tt0111161"))
    }

    @Test fun fuzzySearchForgivesATypo() {
        val q = FuzzyTitle.Query("wrod nocnej ciszy")
        assertTrue(FuzzyTitle.score(q, "Wróg nocnej ciszy") > FuzzyTitle.score(q, "Zupełnie inny film"))
    }
}
