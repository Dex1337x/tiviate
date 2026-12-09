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
            // Vivate: the addons (with their saved manifests and any configured links), P2P, and the players per kind.
            // Vivate: the saved WireGuard VPNs (Surfshark, Proton…) and which VPN is in use.
            .put("vpnProfiles", app.tiviate.vpn.VpnProfiles.export(context))
            .put("addons", app.tiviate.data.addons.Addons.export(context))
            .put("players", JSONObject().apply {
                val e = context.getSharedPreferences("player_engine_memory", Context.MODE_PRIVATE)
                e.all.filterKeys { it.startsWith("player_for_") || it.startsWith("vlc_hw_") || it.startsWith("engine_enabled_") }.forEach { (k, v) -> put(k, v) }
            })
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
            // Vivate: a new setup may ask for the VPN permission again (see AppRoot).
            context.getSharedPreferences("vivate_prompts", Context.MODE_PRIVATE).edit().remove("vpn_permission_refused").apply()
        }
        mod.optJSONObject("vpnProfiles")?.let { app.tiviate.vpn.VpnProfiles.import(context, it) }
        mod.optJSONObject("addons")?.let { app.tiviate.data.addons.Addons.import(context, it) }
        mod.optJSONObject("players")?.let { pl ->
            val e = context.getSharedPreferences("player_engine_memory", Context.MODE_PRIVATE).edit()
            pl.keys().forEach { k -> when (val v = pl.get(k)) { is Boolean -> e.putBoolean(k, v); is String -> e.putString(k, v) } }
            e.apply()
        }
    }
}
