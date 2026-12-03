package app.wallet

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils

/** Observable player state for Compose. Updated on the main thread. */
class PlayerState {
    var position by mutableDoubleStateOf(0.0)
    var duration by mutableDoubleStateOf(0.0)
    var paused by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var ended by mutableStateOf(false)
    /** Recent mpv warnings/errors, newest last. */
    val log = mutableStateListOf<String>()
}

/**
 * libmpv surface. Based on mpv-android-lib's BaseMPVView, with the options
 * NuvioMobile and mpv-android use on phones.
 */
class MpvView(context: Context, private val state: PlayerState) : BaseMPVView(context, null) {

    private val main = Handler(Looper.getMainLooper())

    override fun initOptions() {
        mpv.command("apply-profile", "fast")
        mpv.setOptionString("vo", "gpu")
        mpv.setOptionString("gpu-context", "android")
        mpv.setOptionString("opengl-es", "yes")
        mpv.setOptionString("hwdec", "auto")
        mpv.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
        mpv.setOptionString("ao", "audiotrack,opensles")
        mpv.setOptionString("ytdl", "no")
        // HTTPS streams (Premiumize) need a CA bundle; Utils.copyAssets() puts one here.
        mpv.setOptionString("tls-verify", "yes")
        mpv.setOptionString("tls-ca-file", "${context.filesDir.path}/cacert.pem")
        mpv.setOptionString("demuxer-max-bytes", "${64 * 1024 * 1024}")
        mpv.setOptionString("demuxer-max-back-bytes", "${32 * 1024 * 1024}")
        mpv.setOptionString("cache", "yes")
        mpv.setOptionString("keep-open", "yes")
        mpv.setOptionString("save-position-on-quit", "no")
        mpv.setOptionString("msg-level", "all=warn")
    }

    override fun postInitOptions() {
        mpv.setPropertyBoolean("pause", false)
    }

    override fun observeProperties() {
        mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("eof-reached", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.addObserver(observer)
        mpv.addLogObserver(logObserver)
    }

    private val observer = object : MPV.EventObserver {
        override fun eventProperty(property: String) {}
        override fun eventProperty(property: String, value: Long) {}
        override fun eventProperty(property: String, value: String) {}
        override fun eventProperty(property: String, value: MPVNode) {}

        override fun eventProperty(property: String, value: Boolean) {
            main.post {
                when (property) {
                    "pause" -> state.paused = value
                    "paused-for-cache" -> state.buffering = value
                    "eof-reached" -> state.ended = value
                }
            }
        }

        override fun eventProperty(property: String, value: Double) {
            main.post {
                when (property) {
                    "time-pos" -> { state.position = value; if (value > 0) state.buffering = false }
                    "duration" -> state.duration = value
                }
            }
        }

        override fun event(eventId: Int, data: MPVNode) {
            if (eventId == MPV.mpvEvent.MPV_EVENT_FILE_LOADED) main.post { state.buffering = false }
        }
    }

    private val logObserver = object : MPV.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            if (level > MPV.mpvLogLevel.MPV_LOG_LEVEL_WARN) return
            main.post {
                state.log.add("[$prefix] ${text.trim()}")
                while (state.log.size > 8) state.log.removeAt(0)
            }
        }
    }

    fun togglePause() {
        mpv.setPropertyBoolean("pause", !(mpv.getPropertyBoolean("pause") ?: false))
    }

    fun seekBy(seconds: Int) {
        mpv.command("seek", seconds.toString(), "relative")
    }

    fun release() {
        runCatching { mpv.removeObserver(observer) }
        runCatching { mpv.removeLogObserver(logObserver) }
        runCatching { destroy() }
    }
}

/** Compose wrapper. [onReady] receives the view so the screen can control it. */
@Composable
fun MpvPlayer(url: String, state: PlayerState, modifier: Modifier = Modifier, onReady: (MpvView) -> Unit) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            Utils.copyAssets(ctx) // installs cacert.pem + fonts.conf into filesDir
            MpvView(ctx, state).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                keepScreenOn = true
                initialize(ctx.filesDir.path, ctx.cacheDir.path)
                playFile(url)
                onReady(this)
            }
        },
        onRelease = { it.release() },
    )
}
