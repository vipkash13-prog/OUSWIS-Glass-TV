package dev.koolest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * Films and episodes play here, full screen, with no "Open with" choice (after OUSWIS TV's VodPlayerActivity):
 * ▶ forward and ◀ back (held, the steps grow), the bar filling from left to right; OK pauses; ▼ opens the sound and
 * subtitles menu (TrackChoice: Arabic sound if the file has it, else the original with Arabic subtitles, and the
 * viewer's pick becomes the default); Back leaves, and the home screen still has its focus on the same poster.
 */
class PlayerActivity : Activity() {
    companion object {
        /** [qualities]: a channel's copies (label to address), offered in the ▼ menu when there are several. */
        /** [channels]: a network's channels (name to address) Up and Down go through, [channelAt] the one playing, [base] the title before its name. */
        fun intent(c: Context, url: String, title: String, live: Boolean = false, qualities: List<Pair<String, String>> = emptyList(),
                   channels: List<Pair<String, String>> = emptyList(), channelAt: Int = -1, base: String = ""): Intent =
            Intent(c, PlayerActivity::class.java).putExtra("url", url).putExtra("title", title).putExtra("live", live)
                .putStringArrayListExtra("qualityLabels", ArrayList(qualities.map { it.first }))
                .putStringArrayListExtra("qualityUrls", ArrayList(qualities.map { it.second }))
                .putStringArrayListExtra("channelLabels", ArrayList(channels.map { it.first }))
                .putStringArrayListExtra("channelUrls", ArrayList(channels.map { it.second }))
                .putExtra("channelAt", channelAt).putExtra("base", base)
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var bar: Bar
    private lateinit var menu: TrackMenu
    private var player: ExoPlayer? = null
    private var url = ""
    private var title = ""
    private var live = false // a channel: no seeking, the bar says live
    private var error = ""
    private var failedOnce = false
    private var tracksApplied = false
    private var cues: List<Cue> = emptyList()
    private var seekTarget = -1L
    private var started = false // the first picture: until then the bar stays, with the name and "loading"
    private var qualityLabels: List<String> = emptyList()
    private var qualityUrls: List<String> = emptyList()
    private var channelLabels: List<String> = emptyList()
    private var channelUrls: List<String> = emptyList()
    private var channelAt = -1
    private var base = ""

    private val bold: Typeface by lazy { try { resources.getFont(R.font.vazirmatn_bold) } catch (e: Exception) { Typeface.DEFAULT_BOLD } }
    private val regular: Typeface by lazy { try { resources.getFont(R.font.vazirmatn_medium) } catch (e: Exception) { Typeface.DEFAULT } }

    // The app's language (Arabic unless another is picked), as the home screen.
    override fun attachBaseContext(base: Context) = super.attachBaseContext(localized(base))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        overridePendingTransition(0, 0)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 5894
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        url = intent.getStringExtra("url").orEmpty()
        title = intent.getStringExtra("title").orEmpty()
        live = intent.getBooleanExtra("live", false)
        qualityLabels = intent.getStringArrayListExtra("qualityLabels").orEmpty()
        qualityUrls = intent.getStringArrayListExtra("qualityUrls").orEmpty()
        if (qualityLabels.size != qualityUrls.size || qualityUrls.size < 2) { qualityLabels = emptyList(); qualityUrls = emptyList() }
        channelLabels = intent.getStringArrayListExtra("channelLabels").orEmpty()
        channelUrls = intent.getStringArrayListExtra("channelUrls").orEmpty()
        channelAt = intent.getIntExtra("channelAt", -1)
        base = intent.getStringExtra("base").orEmpty()
        if (channelLabels.size != channelUrls.size || channelUrls.size < 2 || channelAt !in channelUrls.indices) { channelLabels = emptyList(); channelUrls = emptyList() }
        // A match's channel: its network's channels for Up and Down, worked out here off the main thread
        val chName = intent.getStringExtra("channelName").orEmpty()
        val url0 = intent.getStringExtra("liveUrl0").orEmpty()
        if (chName.isNotEmpty() && url0.endsWith("/0.ts")) Thread {
            try {
                val siblings = LiveTv.familyChannels(LiveTv.family(chName)).takeIf { it.size > 1 }.orEmpty()
                val at = siblings.indexOfFirst { LiveTv.aliasKey(it.name) == LiveTv.aliasKey(chName) }
                if (at < 0) return@Thread
                val arabic = java.util.Locale.getDefault().language == "ar"
                val labels = siblings.map { if (arabic) LiveTv.shortArabic(it.name) else LiveMatch.shown(it.name) }
                val urls = siblings.map { url0.removeSuffix("0.ts") + it.id + ".ts" }
                main.post { if (!isFinishing && channelUrls.isEmpty()) { channelLabels = labels; channelUrls = urls; channelAt = at; bar.invalidate() } }
            } catch (e: Throwable) { }
        }.apply { isDaemon = true }.start()
        root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        bar = Bar(this)
        root.addView(bar, FrameLayout.LayoutParams(-1, -1))
        menu = TrackMenu(this).apply { visibility = View.GONE }
        root.addView(menu, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        log("open \"$title\"${if (live) " live" else ""}")
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    private fun log(what: String) = android.util.Log.i("OUSWIS-PLAYER", what)

    override fun onStart() {
        super.onStart()
        if (url.isEmpty()) return finish()
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000).setUserAgent("OUSWIS-Glass-TV/1.0")
        val p = ExoPlayer.Builder(applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(applicationContext, http)))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, 2_000, 4_000).build())
            .build()
        player = p
        p.setVideoSurfaceView(surface)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { error = ""; main.removeCallbacks(nextCopy); log("ready, ${p.duration / 1000} s"); if (!started) { started = true; bar.show(false) } }
                // A live channel never ends by itself: when its stream stops (a panel restarting it, at midnight
                // say), it's opened again; only a film or an episode closes the player at its end.
                if (state == Player.STATE_ENDED) { if (live) { log("live ended: reconnecting"); main.postDelayed({ open(0) }, 1000) } else finish() }
                bar.invalidate()
            }
            override fun onIsPlayingChanged(playing: Boolean) { log(if (playing) "playing" else "paused"); bar.invalidate() }
            override fun onTracksChanged(tracks: Tracks) {
                if (!tracksApplied && !tracks.groups.isEmpty()) {
                    tracksApplied = true
                    log("tracks: " + try { TrackChoice.applyDefaults(this@PlayerActivity, p, tracks) } catch (e: RuntimeException) { "failed $e" })
                }
                if (menu.visibility == View.VISIBLE) menu.refresh()
            }
            override fun onCues(group: CueGroup) { cues = group.cues; bar.invalidate() }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width <= 0 || size.height <= 0 || root.width <= 0) return
                val ratio = size.width * size.pixelWidthHeightRatio / size.height
                val w: Int
                val h: Int
                if (root.width / root.height.toFloat() > ratio) { h = root.height; w = (h * ratio).toInt() } else { w = root.width; h = (w / ratio).toInt() }
                surface.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
            }
            override fun onPlayerError(e: PlaybackException) {
                log("error ${e.errorCodeName}")
                // a channel with other copies: the next one at once (a copy that fails rarely comes back)
                if (live && !started && nextCopyIndex() >= 0) { main.removeCallbacks(nextCopy); main.post(nextCopy); return }
                if (!failedOnce) { // one more try from where it was
                    failedOnce = true
                    val at = p.currentPosition.coerceAtLeast(0)
                    main.postDelayed({ open(at) }, 1500)
                    return
                }
                error = getString(R.string.player_failed) + " (" + e.errorCodeName.removePrefix("ERROR_CODE_") + ")"
                bar.show(true)
            }
        })
        open(0)
        bar.show(false)
    }

    private fun open(at: Long) {
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(url), at)
        p.prepare()
        p.playWhenReady = true
        // a channel with other copies: if this one shows no picture within 8 seconds, the next one by itself
        main.removeCallbacks(nextCopy)
        if (live && !started && nextCopyIndex() >= 0) main.postDelayed(nextCopy, 8_000)
    }

    /** Up and Down on a match: the network's next or previous channel, its name on the bar. */
    private fun switchChannel(step: Int) {
        channelAt = (channelAt + step + channelUrls.size) % channelUrls.size
        url = channelUrls[channelAt]
        title = if (base.isEmpty()) channelLabels[channelAt] else base + " · " + channelLabels[channelAt]
        qualityLabels = emptyList(); qualityUrls = emptyList() // (that channel's own copies aren't known here)
        main.removeCallbacks(nextCopy)
        started = false; failedOnce = false; error = ""; tracksApplied = false
        log("channel: ${channelLabels[channelAt]} (${channelAt + 1}/${channelUrls.size})")
        open(0)
        bar.show(false)
    }

    private fun nextCopyIndex(): Int = qualityUrls.indexOf(url).let { i -> if (i >= 0 && i + 1 < qualityUrls.size) i + 1 else -1 }

    private val nextCopy = Runnable {
        val i = nextCopyIndex()
        if (i < 0 || started) return@Runnable
        url = qualityUrls[i]
        failedOnce = false
        log("next copy: ${qualityLabels.getOrNull(i).orEmpty()} (${i + 1}/${qualityUrls.size})")
        open(0)
    }

    override fun onStop() {
        main.removeCallbacksAndMessages(null)
        player?.let { try { it.release() } catch (e: Exception) { } }
        player = null
        super.onStop()
    }

    // ----- the remote -----

    private val applySeek = Runnable {
        player?.let { if (seekTarget >= 0) { it.seekTo(seekTarget); log("seek to ${seekTarget / 1000} s") } }
        seekTarget = -1
        bar.invalidate()
    }

    private fun step(direction: Int, repeat: Int) {
        val p = player ?: return
        if (live) return bar.show(false)
        val dur = p.duration.takeIf { it > 0 } ?: 0L
        val base = if (seekTarget >= 0) seekTarget else p.currentPosition
        val size = if (repeat < 4) 10_000L else if (repeat < 12) 30_000L else 60_000L
        var to = (base + direction * size).coerceAtLeast(0)
        if (dur > 0) to = to.coerceAtMost((dur - 2_000).coerceAtLeast(0))
        seekTarget = to
        main.removeCallbacks(applySeek)
        main.postDelayed(applySeek, if (repeat > 0) 350L else 150L)
        bar.show(false)
    }

    override fun onKeyDown(keyCode: Int, e: KeyEvent): Boolean {
        android.util.Log.i("OUSWIS-KEY", "player down $keyCode ${KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")}")
        if (menu.visibility == View.VISIBLE) return menu.key(keyCode, e) || super.onKeyDown(keyCode, e)
        val p = player
        // A match: Up and Down go through its network's channels (1 → 2 → 3), named on the bar; the sound and subtitles
        // then open with the Menu or Captions key, or OK held.
        if (channelUrls.isNotEmpty()) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (e.repeatCount == 0) switchChannel(if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_UP) 1 else -1)
                return true
            }
            KeyEvent.KEYCODE_MENU -> { if (e.repeatCount == 0) menu.open(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (e.repeatCount == 1) { p?.playWhenReady = true; menu.open(); return true } else if (e.repeatCount > 1) return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> {
                if (e.repeatCount == 0) menu.open()
                return true
            }
            // The bar fills from left to right: Right is forward, Left is back (on the screen, in any language).
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { step(1, e.repeatCount); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { step(-1, e.repeatCount); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (e.repeatCount == 0 && p != null) {
                    if (error.isNotEmpty()) { error = ""; failedOnce = false; open(p.currentPosition.coerceAtLeast(0)) }
                    else p.playWhenReady = !p.playWhenReady
                    bar.show(false)
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { p?.playWhenReady = false; bar.show(false); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { p?.playWhenReady = true; bar.show(false); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_INFO -> { bar.show(false); return true }
        }
        return super.onKeyDown(keyCode, e)
    }

    @Deprecated("Back: the menu first, then the player")
    override fun onBackPressed() {
        if (menu.visibility == View.VISIBLE) { menu.visibility = View.GONE; bar.show(false); return }
        log("back: leaving")
        finish()
    }

    // ----- drawing helpers, on a 1920 × 1080 design scaled to the screen -----

    private fun text(color: Int, size: Float, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = size; typeface = face }
    private fun fit(s: String, p: TextPaint, w: Float) = TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString()
    private fun right(c: Canvas, s: String, x: Float, y: Float, p: Paint) = c.drawText(s, x - p.measureText(s), y, p)
    private fun center(c: Canvas, s: String, x: Float, y: Float, p: Paint) = c.drawText(s, x - p.measureText(s) / 2, y, p)

    private fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }

    /** Name, time and progress at the bottom (filling from left to right), and the keys. Shown for 4 s after a key, and while paused. */
    private inner class Bar(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fade = Paint()
        private val name = text(0xFFFFFFFF.toInt(), 34f, bold)
        private val time = text(0xFFFFFFFF.toInt(), 24f, regular)
        private val hint = text(0xB3FFFFFF.toInt(), 20f, regular)
        private val big = text(0xFFFFFFFF.toInt(), 30f, bold)
        private val cueText = text(0xFFFFFFFF.toInt(), 44f, bold)
        private val cueBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
        private val r = RectF()
        private var until = 0L
        private var k = 1f
        private val tick = object : Runnable {
            override fun run() { invalidate(); if (visibleNow()) main.postDelayed(this, 500) }
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            k = w / 1920f
            fade.shader = LinearGradient(0f, h * 0.62f, 0f, h.toFloat(), 0x00000000, 0xE6000000.toInt(), Shader.TileMode.CLAMP)
        }

        fun show(stay: Boolean) {
            until = if (stay) Long.MAX_VALUE else SystemClock.uptimeMillis() + 4000
            main.removeCallbacks(tick)
            main.post(tick)
            invalidate()
        }

        private fun visibleNow(): Boolean {
            val paused = player?.playWhenReady == false
            return !started || paused || error.isNotEmpty() || seekTarget >= 0 || SystemClock.uptimeMillis() < until
        }

        private fun drawCues(c: Canvas, barUp: Boolean) {
            if (cues.isEmpty()) return
            val lines = ArrayList<String>()
            for (q in cues) {
                val b = q.bitmap
                if (b != null) {
                    val w = (if (q.size == Cue.DIMEN_UNSET) 0.5f else q.size) * 1920
                    val h = if (q.bitmapHeight == Cue.DIMEN_UNSET) w * b.height / b.width.coerceAtLeast(1) else q.bitmapHeight * 1080
                    var x = (if (q.position == Cue.DIMEN_UNSET) 0.5f else q.position) * 1920
                    var y = (if (q.line == Cue.DIMEN_UNSET || q.lineType != Cue.LINE_TYPE_FRACTION) 0.85f else q.line) * 1080
                    if (q.positionAnchor == Cue.ANCHOR_TYPE_MIDDLE) x -= w / 2 else if (q.positionAnchor == Cue.ANCHOR_TYPE_END) x -= w
                    if (q.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE) y -= h / 2 else if (q.lineAnchor == Cue.ANCHOR_TYPE_END) y -= h
                    r.set(x, y, x + w, y + h)
                    c.drawBitmap(b, null, r, null)
                } else q.text?.toString()?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { lines += it }
            }
            val lh = 58f
            var y = (if (barUp) 830f else 1010f) - (lines.size - 1) * lh
            for (l in lines) {
                val t = fit(l, cueText, 1700f)
                val tw = cueText.measureText(t)
                r.set(960 - tw / 2 - 16, y - 44, 960 + tw / 2 + 16, y + 14)
                c.drawRoundRect(r, 8f, 8f, cueBack)
                center(c, t, 960f, y, cueText)
                y += lh
            }
        }

        override fun onDraw(c: Canvas) {
            val pl = player
            val buffering = pl?.playbackState == Player.STATE_BUFFERING || (!started && error.isEmpty())
            val up = visibleNow()
            c.save(); c.scale(k, k); drawCues(c, up); c.restore()
            if (!up) {
                if (buffering) { c.save(); c.scale(k, k); center(c, getString(R.string.dash_loading), 960f, 560f, big); c.restore() }
                return
            }
            c.drawRect(0f, height * 0.62f, width.toFloat(), height.toFloat(), fade)
            c.save(); c.scale(k, k)
            if (error.isNotEmpty()) center(c, error + " · " + getString(R.string.player_retry), 960f, 540f, big)
            else if (buffering) center(c, getString(R.string.dash_loading), 960f, 560f, big)
            val dur = pl?.duration?.takeIf { it > 0 } ?: 0L
            val pos = if (seekTarget >= 0) seekTarget else pl?.currentPosition ?: 0L
            right(c, fit(title, name, 1200f), 1848f, 880f, name)
            val paused = pl?.playWhenReady == false
            if (paused) c.drawText("❚❚ " + getString(R.string.player_paused), 72f, 880f, time)
            val f = if (live) 1f else if (dur > 0) (pos / dur.toFloat()).coerceIn(0f, 1f) else 0f
            p.color = 0x40FFFFFF; r.set(72f, 925f, 1848f, 933f); c.drawRoundRect(r, 4f, 4f, p)
            p.color = GlassArt.VIOLET; r.set(72f, 925f, 72f + 1776 * f, 933f); c.drawRoundRect(r, 4f, 4f, p)
            p.color = 0xFFFFFFFF.toInt(); c.drawCircle(72 + 1776 * f, 929f, 11f, p)
            if (live) c.drawText("● " + getString(R.string.match_live), 72f, 975f, time)
            else {
                c.drawText(clock(pos), 72f, 975f, time)
                if (dur > 0) right(c, clock(dur), 1848f, 975f, time)
            }
            center(c, getString(if (channelUrls.isNotEmpty()) R.string.player_hint_channels else if (live) R.string.player_hint_live else R.string.player_hint), 960f, 1040f, hint)
            c.restore()
        }
    }

    /** ▼: the sound, then the subtitles ("no subtitles" and Arabic first), ✓ on what plays, a white frame on the line in focus. */
    private inner class TrackMenu(c: Context) : View(c) {
        private val PL = 1236f; private val PR = 1864f; private val TOP = 50f; private val BOTTOM = 1030f
        private val AREA_TOP = 150f; private val AREA_BOTTOM = 956f; private val ROW = 84f; private val HEAD = 60f; private val NOTE = 58f; private val GAP = 26f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val head = text(0xFFFFFFFF.toInt(), 38f, bold)
        private val section = text(0xFFC4B5FD.toInt(), 30f, bold)
        private val item = text(0xFFFFFFFF.toInt(), 30f, regular)
        private val itemOn = text(0xFFFFFFFF.toInt(), 30f, bold)
        private val check = text(0xFFC4B5FD.toInt(), 32f, bold)
        private val note = text(0xB3FFFFFF.toInt(), 25f, regular)
        private val hint = text(0xB3FFFFFF.toInt(), 21f, regular)
        private val r = RectF()
        private var audio: List<TrackChoice.Option> = emptyList()
        private var subs: List<TrackChoice.Option> = emptyList()
        private var sel = 0
        private var scroll = 0f
        private var k = 1f

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { k = w / 1920f }

        fun open() {
            refresh()
            sel = qn() + audio.indexOfFirst { it.selected }.coerceAtLeast(0)
            scroll = 0f
            visibility = View.VISIBLE
            log("menu: " + (if (qn() > 0) "${qn()} qualities, " else "") + "${audio.size} sound, ${subs.size} subtitles")
            invalidate()
        }

        fun refresh() {
            val t = player?.currentTracks
            audio = TrackChoice.options(t, C.TRACK_TYPE_AUDIO)
            val all = TrackChoice.options(t, C.TRACK_TYPE_TEXT)
            subs = all.filter { it.lang == "ar" } + all.filter { it.lang != "ar" } // Arabic first
            if (sel >= count()) sel = (count() - 1).coerceAtLeast(0)
            invalidate()
        }

        private fun qn() = qualityUrls.size // the quality lines come first (a channel with several copies)
        private fun count() = qn() + audio.size + 1 + subs.size
        private fun textOff() = subs.none { it.selected }

        fun key(keyCode: Int, e: KeyEvent): Boolean {
            val pl = player
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> { visibility = View.GONE; bar.show(false) }
                KeyEvent.KEYCODE_DPAD_UP -> { if (sel > 0) sel--; invalidate() }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (sel < count() - 1) sel++; invalidate() }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (e.repeatCount > 0 || pl == null) return true
                    if (sel < qn()) {
                        if (qualityUrls[sel] != url) {
                            url = qualityUrls[sel]
                            tracksApplied = false; failedOnce = false; error = ""
                            log("picked quality ${qualityLabels[sel]}")
                            open(0)
                        }
                        invalidate()
                        return true
                    }
                    val t = sel - qn()
                    when {
                        t < audio.size -> TrackChoice.pick(context, pl, C.TRACK_TYPE_AUDIO, audio[t])
                        t == audio.size -> TrackChoice.pick(context, pl, C.TRACK_TYPE_TEXT, null)
                        else -> TrackChoice.pick(context, pl, C.TRACK_TYPE_TEXT, subs[t - audio.size - 1])
                    }
                    log("picked " + when {
                        t < audio.size -> "sound ${audio[t].lang}"
                        t == audio.size -> "no subtitles"
                        else -> "subtitles ${subs[t - audio.size - 1].lang}"
                    })
                    main.postDelayed({ refresh() }, 400)
                }
                KeyEvent.KEYCODE_BACK -> return false // onBackPressed closes the menu
            }
            return true
        }

        // The list: kind 0 section title, 1 line (focusable, with its index), 2 note.
        private inner class Row(val kind: Int, val y: Float, val h: Float, val index: Int, val text: String, val on: Boolean)

        private fun build(): Pair<List<Row>, Float> {
            val rows = ArrayList<Row>()
            var y = 0f
            var n = 0
            fun add(kind: Int, h: Float, index: Int, t: String, on: Boolean = false) { rows += Row(kind, y, h, index, t, on); y += h }
            if (qn() > 0) {
                add(0, HEAD, -1, getString(R.string.player_quality))
                qualityLabels.forEachIndexed { i, l -> add(1, ROW, n++, l, qualityUrls[i] == url) }
                y += GAP
            }
            add(0, HEAD, -1, getString(R.string.player_sound))
            audio.forEach { add(1, ROW, n++, it.label, it.selected) }
            if (audio.size <= 1) add(2, NOTE, -1, getString(if (audio.isEmpty()) R.string.player_no_sound else R.string.player_one_sound))
            y += GAP
            add(0, HEAD, -1, getString(R.string.player_subtitles))
            add(1, ROW, n++, getString(R.string.player_no_subtitles), textOff())
            subs.forEach { add(1, ROW, n++, it.label, it.selected) }
            if (subs.isEmpty()) add(2, NOTE, -1, getString(R.string.player_no_subtitle_tracks))
            return rows to y
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(0x66000000)
            c.save(); c.scale(k, k)
            r.set(PL, TOP, PR, BOTTOM)
            p.style = Paint.Style.FILL; p.color = 0xF2121A3A.toInt(); c.drawRoundRect(r, 28f, 28f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = 0x26FFFFFF; c.drawRoundRect(r, 28f, 28f, p)
            right(c, getString(R.string.player_menu), PR - 40, 116f, head)
            val (rows, total) = build()
            val view = AREA_BOTTOM - AREA_TOP
            rows.forEachIndexed { i, e ->
                if (e.kind != 1 || e.index != sel) return@forEachIndexed
                var top = e.y - 6
                if (i > 0 && rows[i - 1].kind == 0) top = rows[i - 1].y
                if (top < scroll) scroll = top
                if (e.y + e.h + 6 > scroll + view) scroll = e.y + e.h + 6 - view
            }
            scroll = scroll.coerceIn(0f, (total - view).coerceAtLeast(0f))
            c.save(); c.clipRect(PL, AREA_TOP, PR, AREA_BOTTOM)
            for (e in rows) {
                val y = AREA_TOP + e.y - scroll
                if (y + e.h < AREA_TOP || y > AREA_BOTTOM) continue
                when (e.kind) {
                    0 -> right(c, e.text, PR - 40, y + e.h - 18, section)
                    2 -> right(c, e.text, PR - 48, y + e.h / 2 + 9, note)
                    else -> {
                        r.set(PL + 28, y + 4, PR - 28, y + e.h - 4)
                        if (e.index == sel) {
                            p.style = Paint.Style.FILL; p.color = 0x1FFFFFFF; c.drawRoundRect(r, 18f, 18f, p)
                            p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(r, 18f, 18f, p)
                        }
                        val tp = if (e.on) itemOn else item
                        right(c, fit(e.text, tp, r.width() - 110), r.right - 26, r.centerY() + 11, tp)
                        if (e.on) center(c, "✓", r.left + 40, r.centerY() + 12, check)
                    }
                }
            }
            c.restore()
            center(c, getString(R.string.player_menu_hint), (PL + PR) / 2, 1002f, hint)
            c.restore()
        }
    }
}
