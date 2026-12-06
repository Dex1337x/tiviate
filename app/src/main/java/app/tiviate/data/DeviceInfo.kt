package app.tiviate.data

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StatFs
import android.view.WindowManager

/** Vivate: the box's specs for Settings → About. */
object DeviceInfo {
    fun rows(context: Context): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        out += "Device" to "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        out += "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else Build.HARDWARE
        out += "Processor" to "$soc · ${Runtime.getRuntime().availableProcessors()} cores · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}"
        runCatching {
            val m = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m)
            out += "Memory" to "${gb(m.availMem)} free of ${gb(m.totalMem)}"
        }
        runCatching {
            val st = StatFs(context.filesDir.absolutePath)
            out += "Storage" to "${gb(st.availableBytes)} free of ${gb(st.totalBytes)}"
        }
        runCatching {
            @Suppress("DEPRECATION")
            val d = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
            val mode = d.mode
            val rates = d.supportedModes.map { Math.round(it.refreshRate) }.distinct().sorted().joinToString("/")
            out += "Screen" to "${mode.physicalWidth}×${mode.physicalHeight} at ${Math.round(mode.refreshRate)} Hz (supports $rates Hz)"
        }
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            val kind = when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                else -> "Mobile"
            }
            val speed = caps?.linkDownstreamBandwidthKbps?.takeIf { it > 0 }?.let { " · ~${it / 1000} Mbps" }.orEmpty()
            out += "Network" to kind + speed
        }
        runCatching {
            val names = mapOf("video/avc" to "H.264", "video/hevc" to "HEVC", "video/x-vnd.on2.vp9" to "VP9", "video/av01" to "AV1", "video/mpeg2" to "MPEG-2")
            val hw = HashSet<String>()
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (info.isEncoder) continue
                val software = if (Build.VERSION.SDK_INT >= 29) info.isSoftwareOnly else info.name.startsWith("OMX.google.") || info.name.startsWith("c2.android.")
                if (software) continue
                for (t in info.supportedTypes) names[t.lowercase()]?.let { hw += it }
            }
            out += "Hardware video" to names.values.filter { it in hw }.joinToString(", ").ifEmpty { "none found" }
        }
        return out
    }

    private fun gb(bytes: Long) = String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1_073_741_824.0)
}
