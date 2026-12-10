package dev.wattz.plexui.ui.player

import android.content.Context
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView

@OptIn(UnstableApi::class)
internal class TvPlayerView(context: Context) : FrameLayout(context) {
    private val video = SurfaceView(context)
    private val content = AspectRatioFrameLayout(context)
    private val subtitles = SubtitleView(context)
    private var playback: PlaybackSession? = null
    private var lastRatio: Float = Float.NaN
    private var lastCues: List<Cue>? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        content.addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        content.addView(subtitles, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        subtitles.setUserDefaultStyle()
        subtitles.setUserDefaultTextSize()
        video.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                val surface = holder.surface
                playback?.control { bindSurface(surface) }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                val surface = holder.surface
                playback?.control { unbindSurface(surface) }
            }
        })
    }

    fun show(session: PlaybackSession?, size: VideoSize, cues: List<Cue>) {
        if (playback !== session) {
            detach()
            playback = session
            if (session != null) {
                val surface = video.holder.surface
                if (surface.isValid) session.control { bindSurface(surface) }
            }
        }
        val ratio = if (size.height == 0) 0f else size.width * size.pixelWidthHeightRatio / size.height
        if (lastRatio != ratio) {
            lastRatio = ratio
            content.setAspectRatio(ratio)
        }
        if (lastCues !== cues) {
            lastCues = cues
            subtitles.setCues(cues)
        }
    }

    fun detach() {
        val surface = video.holder.surface
        playback?.control { unbindSurface(surface) }
        playback = null
        lastRatio = Float.NaN
        lastCues = null
    }
}
