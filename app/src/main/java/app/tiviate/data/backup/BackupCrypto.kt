package app.tiviate.data.backup

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Vivate: a backup file locked with a password (AES-GCM, key from PBKDF2-SHA256). The locked file is still a
 * "Vivate" backup, so every place that takes one recognises it and asks for the password before restoring.
 * The web panel (docs/panel) unlocks it the same way in the browser.
 */
object BackupCrypto {
    private const val ITERATIONS = 150_000

    fun isLocked(json: String): Boolean = runCatching { JSONObject(json).optBoolean("locked") }.getOrDefault(false)

    fun lock(json: String, password: String): String {
        val r = SecureRandom()
        val salt = ByteArray(16).also { r.nextBytes(it) }
        val iv = ByteArray(12).also { r.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(pbkdf2(password, salt, ITERATIONS), "AES"), GCMParameterSpec(128, iv))
        return JSONObject().put("app", "Vivate").put("format", Backup.FORMAT).put("locked", true)
            .put("salt", b64(salt)).put("iv", b64(iv)).put("data", b64(c.doFinal(json.toByteArray()))).toString()
    }

    /** The backup inside [json]; throws [WrongPassword] when [password] doesn't open it. */
    fun unlock(json: String, password: String): String {
        val o = JSONObject(json)
        val key = pbkdf2(password, unb64(o.getString("salt")), ITERATIONS)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(o.getString("iv"))))
        return runCatching { String(c.doFinal(unb64(o.getString("data")))) }.getOrElse { throw WrongPassword() }
    }

    class WrongPassword : Exception("Wrong password")

    /** PBKDF2-HMAC-SHA256 written out (the system's own needs Android 8); 32 bytes. */
    fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.toByteArray(), "HmacSHA256"))
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(iterations - 1) { u = mac.doFinal(u); for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte() }
        return out
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.DEFAULT)
}
