package app.tiviate

import app.tiviate.data.init
import android.app.Application
import app.tiviate.ui.images.buildImageLoader
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class TiviateApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        app.tiviate.data.sync.HttpClients.defaultUserAgent =
            "Vivate/${BuildConfig.VERSION_NAME} (Linux; Android ${android.os.Build.VERSION.RELEASE}) ExoPlayerLib/1.11.1"
        app.tiviate.data.Logs.keepCrashes(this)
        app.tiviate.data.EventLog.init(this)
        graph = AppGraph(this)
        // Vivate: leftovers from last time (a downloaded update already installed, a film's P2P download, a live
        // rewind buffer) are deleted at each start, so they never pile up.
        graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            listOf("updates", "p2p", "live").forEach { runCatching { java.io.File(cacheDir, it).deleteRecursively() } }
        }
        // Owner (0.7.7): useful features on by default, also for earlier installs, once.
        graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { graph.settings.turnOnNewDefaults() }
        // Problems Tiviate notices go to the developer when the viewer turned automatic reports on (Settings → About).
        app.tiviate.data.EventLog.onProblem = { note ->
            graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                if (graph.settings.settings.first().autoCrashReports) app.tiviate.data.Reports.sendProblem(this@TiviateApp, graph.http, note)
            }
        }
        // "Logos folder": its pictures are read at start and whenever another folder is picked.
        graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            graph.settings.settings.map { it.logoFolder }.distinctUntilChanged().collect { app.tiviate.ui.components.LocalLogos.index(this@TiviateApp, it) }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        app.tiviate.ui.components.LogoUrls.init(this)
        return buildImageLoader(this, graph.http)
    }
}
