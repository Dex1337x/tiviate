package app.vivate.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Vivate Desktop: a saved WireGuard VPN (Surfshark, Proton, Mullvad, Windscribe, IVPN, AirVPN, any server). */
data class VpnProfile(val id: String, val name: String, val provider: String, val config: String, val user: String = "", val pass: String = "")

/** Vivate: an OpenVPN profile (.ovpn) rather than WireGuard. */
val VpnProfile.openvpn: Boolean get() = Vpn.isOvpn(config)

/**
 * The VPN on the PC, through the official WireGuard tools: on Windows the WireGuard app (wireguard.com/install),
 * on Linux wg-quick (the wireguard-tools package). A PC can't send one app through a VPN the way Android does, so
 * the whole computer uses it while it is on. Windows and Linux ask for the administrator password to connect.
 */
object Vpn {
    /** Owner (14 Dec 2026): off on PC until it's reworked; it could leave the whole PC without internet. */
    const val ENABLED = false

    /** The tunnel's name in Windows / Linux (15 letters at most). */
    private const val TUNNEL = "vivate"
    private val windows = System.getProperty("os.name").lowercase().contains("win")

    val providers = listOf("Surfshark", "Proton VPN", "Mullvad", "Windscribe", "IVPN", "AirVPN", "Other WireGuard")

    private fun wireguardExe(): File? = listOf(
        System.getenv("ProgramFiles")?.let { File(it, "WireGuard\\wireguard.exe") },
        File("C:\\Program Files\\WireGuard\\wireguard.exe"),
    ).firstOrNull { it != null && it.isFile }

    private fun onPath(cmd: String) = System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, cmd).canExecute() } ||
        listOf("/usr/bin", "/usr/sbin", "/bin", "/sbin").any { File(it, cmd).canExecute() }

    /** What is missing on this PC to connect, or null when it can. */
    fun missing(): String? = when {
        windows && wireguardExe() == null -> "Install WireGuard for Windows first (wireguard.com/install), then Connect."
        !windows && !onPath("wg-quick") -> "Install wireguard-tools first (e.g. sudo apt install wireguard-tools), then Connect."
        !windows && !onPath("pkexec") -> "Vivate needs pkexec (polkit) to ask for the administrator password."
        else -> null
    }

    fun isOvpn(text: String) = text.contains("<ca>") || text.lineSequence().any { it.trim().startsWith("remote ") }

    /** Why [text] isn't a usable WireGuard (.conf) or OpenVPN (.ovpn) config, or null. */
    fun check(text: String): String? = when {
        text.isBlank() -> "The file is empty."
        isOvpn(text) -> if (text.lineSequence().any { it.trim().startsWith("remote ") }) null else "That OpenVPN file has no server (remote) in it."
        !text.contains("[Interface]") || !text.contains("[Peer]") || !text.contains("PrivateKey") -> "That isn't a WireGuard (.conf) or OpenVPN (.ovpn) file."
        else -> null
    }

    private fun openvpnExe(): File? = listOf(
        System.getenv("ProgramFiles")?.let { File(it, "OpenVPN\\bin\\openvpn.exe") },
        File("C:\\Program Files\\OpenVPN\\bin\\openvpn.exe"),
    ).firstOrNull { it != null && it.isFile }

    /** OpenVPN: the profile, and the login (when it asks for one) in a file only this user can read. */
    private fun writeOvpn(p: VpnProfile): File {
        val dir = File(Store.dir, "vpn").apply { mkdirs() }
        fun private(f: File) = runCatching { f.setReadable(false, false); f.setReadable(true, true); f.setWritable(false, false); f.setWritable(true, true) }
        val auth = File(dir, "$TUNNEL-auth.txt")
        var text = p.config.trim() + "\n"
        if (text.lineSequence().any { it.trim().startsWith("auth-user-pass") } && p.user.isNotBlank()) {
            auth.writeText(p.user + "\n" + p.pass + "\n"); private(auth)
            text = text.lineSequence().joinToString("\n") { if (it.trim().startsWith("auth-user-pass")) "auth-user-pass \"${auth.absolutePath.replace("\\", "/")}\"" else it }
        }
        return File(dir, "$TUNNEL.ovpn").apply { writeText(text); private(this) }
    }

    private suspend fun connectOpenVpn(p: VpnProfile): String? = withContext(Dispatchers.IO) {
        val conf = writeOvpn(p)
        val pid = File(File(Store.dir, "vpn"), "$TUNNEL.pid")
        if (windows) {
            val exe = openvpnExe()?.absolutePath ?: return@withContext "Install OpenVPN for Windows first (openvpn.net/community-downloads), then Connect."
            // Elevated, in the background; Disconnect stops it.
            val script = "Start-Process '$exe' -ArgumentList '--config','\"${conf.absolutePath}\"','--writepid','\"${pid.absolutePath}\"' -Verb RunAs -WindowStyle Hidden"
            val (code, out) = run("powershell", "-NoProfile", "-Command", script)
            if (code != 0) "OpenVPN didn't start: ${out.ifBlank { "cancelled?" }}" else null
        } else {
            if (!onPath("openvpn")) return@withContext "Install OpenVPN first (e.g. sudo apt install openvpn), then Connect."
            val (code, out) = run("pkexec", "openvpn", "--config", conf.absolutePath, "--daemon", "vivate-openvpn", "--writepid", pid.absolutePath)
            if (code != 0) "OpenVPN: ${out.lines().lastOrNull { it.isNotBlank() } ?: "failed"}" else null
        }
    }

    private fun stopOpenVpn() {
        val pid = File(File(Store.dir, "vpn"), "$TUNNEL.pid").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: return
        if (windows) run("powershell", "-NoProfile", "-Command", "Start-Process taskkill -ArgumentList '/PID','$pid','/F' -Verb RunAs -WindowStyle Hidden -Wait")
        else run("pkexec", "kill", pid.toString())
    }

    /** The config in a file only this user can read (it holds the private key). */
    private fun writeConf(p: VpnProfile): File {
        val dir = File(Store.dir, "vpn").apply { mkdirs() }
        val f = File(dir, "$TUNNEL.conf")
        f.writeText(p.config.trim() + "\n")
        runCatching { f.setReadable(false, false); f.setReadable(true, true); f.setWritable(false, false); f.setWritable(true, true) }
        return f
    }

    private fun run(vararg cmd: String): Pair<Int, String> {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        if (!proc.waitFor(120, TimeUnit.SECONDS)) { proc.destroy(); return -1 to "timed out" }
        return proc.exitValue() to out.trim()
    }

    /** Connects [p] (replacing any Vivate tunnel); an error message, or null when it is up. */
    suspend fun connect(p: VpnProfile): String? = withContext(Dispatchers.IO) {
        check(p.config)?.let { return@withContext it }
        // Whichever kind was on before goes down first.
        runCatching { stopOpenVpn() }
        if (p.openvpn) return@withContext connectOpenVpn(p)
        missing()?.let { return@withContext it }
        runCatching {
            val conf = writeConf(p)
            if (windows) {
                val exe = wireguardExe()!!.absolutePath
                // Elevated (Windows asks once per connect): replace the tunnel service, then start it.
                val script = "\$w='$exe'; Start-Process \$w -ArgumentList '/uninstalltunnelservice','$TUNNEL' -Verb RunAs -Wait -WindowStyle Hidden -ErrorAction SilentlyContinue; " +
                    "Start-Process \$w -ArgumentList '/installtunnelservice','\"${conf.absolutePath}\"' -Verb RunAs -Wait -WindowStyle Hidden"
                val (code, out) = run("powershell", "-NoProfile", "-Command", script)
                if (code != 0) return@runCatching "WireGuard didn't start: ${out.ifBlank { "cancelled?" }}"
            } else {
                run("pkexec", "wg-quick", "down", conf.absolutePath)
                val (code, out) = run("pkexec", "wg-quick", "up", conf.absolutePath)
                if (code != 0) return@runCatching "wg-quick: ${out.lines().lastOrNull { it.isNotBlank() } ?: "failed"}"
            }
            null
        }.getOrElse { it.message ?: "Couldn't connect" }
    }

    suspend fun disconnect(): String? = withContext(Dispatchers.IO) {
        runCatching { stopOpenVpn() }
        runCatching {
            if (windows) {
                val exe = wireguardExe()?.absolutePath ?: return@runCatching null
                run("powershell", "-NoProfile", "-Command", "Start-Process '$exe' -ArgumentList '/uninstalltunnelservice','$TUNNEL' -Verb RunAs -Wait -WindowStyle Hidden")
            } else {
                run("pkexec", "wg-quick", "down", File(File(Store.dir, "vpn"), "$TUNNEL.conf").absolutePath)
            }
            null
        }.getOrElse { it.message }
    }

    /** Whether the Vivate tunnel is up right now. */
    suspend fun isUp(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val pid = File(File(Store.dir, "vpn"), "$TUNNEL.pid").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
            val ovpn = pid != null && ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
            ovpn || if (windows) run("sc", "query", "WireGuardTunnel\$$TUNNEL").second.contains("RUNNING")
            else File("/sys/class/net/$TUNNEL").exists()
        }.getOrDefault(false)
    }
}
