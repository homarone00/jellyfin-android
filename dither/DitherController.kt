package org.jellyfin.mobile.player.ui

import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.ui.PlayerView
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.VideoRangeType
import androidx.media3.ui.R as Media3R

/**
 * Switches the player between the stock SurfaceView and [DitherVideoView] (jellyfin-android "dither" fork):
 * the dithering view is used only when the server reports the selected video stream as 10-bit (or more) SDR.
 * HDR and 8-bit content keep the stock path untouched.
 */
class DitherController(
    private val playerView: () -> PlayerView?,
    private val videoStream: () -> MediaStream?,
) : Player.Listener {

    private var player: Player? = null
    private var ditherView: DitherVideoView? = null
    private var ditherSurface: android.view.Surface? = null
    private var active = false

    fun setPlayer(newPlayer: Player?) {
        if (newPlayer === player) {
            evaluate()
            return
        }
        player?.removeListener(this)
        deactivate()
        player = newPlayer
        newPlayer?.addListener(this)
        evaluate()
    }

    override fun onTracksChanged(tracks: Tracks) = evaluate()

    override fun onRenderedFirstFrame() = evaluate()

    private fun wanted(): Boolean {
        val stream = videoStream() ?: return false
        val bitDepth = stream.bitDepth ?: return false
        val range = stream.videoRangeType
        return bitDepth >= 10 && (range == null || range == VideoRangeType.SDR)
    }

    private fun evaluate() {
        val p = player ?: return
        val want = wanted()
        when {
            want && !active -> activate(p)
            !want && active -> deactivate()
        }
    }

    private fun activate(p: Player) {
        val pv = playerView() ?: return
        val frame = pv.findViewById<ViewGroup>(Media3R.id.exo_content_frame) ?: return
        var view = ditherView
        if (view == null || view.parent !== frame) {
            (view?.parent as? ViewGroup)?.removeView(view)
            ditherSurface = null
            view = DitherVideoView(pv.context).apply {
                onDecoderSurface = { surface ->
                    ditherSurface = surface
                    if (active) player?.setVideoSurface(surface)
                }
            }
            frame.addView(view, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            ditherView = view
        }
        active = true
        pv.videoSurfaceView?.visibility = View.GONE
        view.visibility = View.VISIBLE
        ditherSurface?.let { p.setVideoSurface(it) }
    }

    private fun deactivate() {
        if (!active) return
        active = false
        ditherSurface = null // the GL surface is destroyed when hidden; a new one is reported when shown again
        val pv = playerView()
        val stock = pv?.videoSurfaceView
        ditherView?.visibility = View.GONE
        stock?.visibility = View.VISIBLE
        when (stock) {
            is SurfaceView -> player?.setVideoSurfaceView(stock)
            else -> player?.clearVideoSurface()
        }
    }
}
