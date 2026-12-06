package app.tiviate.data.backup

import android.content.Context
import app.tiviate.vpn.PiaVpn
import org.json.JSONObject

/**
 * Tiviate Mod: what the mod keeps outside the app's settings store, in the backup's "mod" part: the PIA login,
 * server and auto-connect. Restoring it on another box sets that box up the same.
 * (The backup is a private file: like the playlist logins in it, the PIA password is in plain text.)
 */
object ModBackup {
    fun export(context: Context): JSONObject {
        val vpn = PiaVpn.prefs(context)
        return JSONObject()
            .put("vpn", JSONObject().put("user", vpn.user).put("pass", vpn.pass).put("region", vpn.region).put("auto", vpn.autoConnect))
    }

    fun import(context: Context, mod: JSONObject?) {
        mod ?: return
        mod.optJSONObject("vpn")?.let { v ->
            val p = PiaVpn.prefs(context)
            p.user = v.optString("user")
            p.pass = v.optString("pass")
            p.region = v.optString("region", PiaVpn.AUTO).ifBlank { PiaVpn.AUTO }
            p.autoConnect = v.optBoolean("auto")
            p.forgetToken()
        }
    }
}
