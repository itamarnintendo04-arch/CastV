package com.castv.app

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.castv.app.cast.ChromecastManager
import com.castv.app.control.CastController
import com.castv.app.media.MediaLibrary
import com.castv.app.server.CastServer
import com.castv.app.server.TrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class CastVApp : Application(), ImageLoaderFactory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}

/** Simple manual dependency graph – one instance per process. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val trust = TrustStore(app)
    val library = MediaLibrary(app)
    val server = CastServer(app, trust, library)
    val chromecast = ChromecastManager(app)
    val controller = CastController(app, server, chromecast, library, scope)
}

val Context.graph: AppGraph get() = (applicationContext as CastVApp).graph
