package dev.koolest

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.TransitionDrawable
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.text.format.Formatter
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

/** Light/dark from the launcher's theme setting; shared with the Gallery screensaver. */
internal fun prefersDark(prefs: SharedPreferences) = when (prefs.getString("theme", "dark")) {
    "dark" -> true
    "auto" -> Calendar.getInstance().get(Calendar.HOUR_OF_DAY) !in 7..18
    else -> false
}

/**
 * [base] in the language picked in settings ("lang": "ar", "en", "fr", "fa", or "" to follow the TV); Arabic until
 * one is picked, whatever the TV's language. Shared with the Gallery screensaver and the player. The default
 * locale follows too: dates (TextClock, the screensaver's) and %d use it.
 */
internal fun appLanguage(base: Context) = base.getSharedPreferences("home", Context.MODE_PRIVATE).getString("lang", "ar").orEmpty()

internal fun localized(base: Context): Context {
    val lang = appLanguage(base)
    // Following the TV: the app's own configuration, which is the TV's language, or the one Android 13+ sets for
    // this app alone (Settings > Apps > Language); Resources.getSystem() ignored the latter.
    val locale = if (lang.isEmpty()) base.resources.configuration.locales[0] else Locale.forLanguageTag(lang)
    Locale.setDefault(locale)
    if (lang.isEmpty()) return base
    return base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(locale) })
}

/**
 * An HDMI device's mark: the drawable, the tile colour it sits on (null: a plain tile), the mark's colour on it,
 * and whether it's a wordmark (fit by width).
 */
internal class DeviceLogo(val res: Int, val colour: Int? = null, val wordmark: Boolean = false, val ink: Int = Color.WHITE)

/**
 * The mark for an HDMI device, from the name it gives over CEC ("PlayStation 5", "NintendoSwitch", "SHIELD";
 * CEC names are at most 14 characters, so spaces are ignored). Most specific names first, so "Wii U" isn't a
 * Wii, "Xbox" isn't a set-top box and "Steam Deck" isn't Steam. A port with no named device ("HDMI 2") or a
 * device we don't know gets the HDMI mark. Logos: Simple Icons (CC0); generic marks: Material icons.
 */
internal fun deviceLogo(name: String): DeviceLogo {
    val n = name.lowercase().replace(" ", "")
    fun has(vararg keys: String) = keys.any { it in n }
    val ps = 0xFF0070D1.toInt() // PlayStation's brighter blue: the brand hex is too dark on dark cards
    val nintendo = 0xFFE60012.toInt()
    val steam = 0xFF171A21.toInt()
    return when {
        // Each in its own generation's colours: the white PS5, PlayStation blue for the PS4, the PS3's piano black.
        has("playstation5", "ps5") -> DeviceLogo(R.drawable.logo_dev_playstation5, 0xFFF4F4F6.toInt(), ink = 0xFF101014.toInt())
        has("playstation4", "ps4") -> DeviceLogo(R.drawable.logo_dev_playstation4, 0xFF003791.toInt())
        has("playstation3", "ps3") -> DeviceLogo(R.drawable.logo_dev_playstation3, 0xFF0B0B0D.toInt(), ink = 0xFFE4E4E8.toInt())
        has("vita") -> DeviceLogo(R.drawable.logo_dev_playstationvita, ps, wordmark = true)
        has("psp") -> DeviceLogo(R.drawable.logo_dev_playstationportable, ps, wordmark = true)
        has("playstation") -> DeviceLogo(R.drawable.logo_playstation, ps)
        has("xbox") -> DeviceLogo(R.drawable.logo_dev_xbox, 0xFF107C10.toInt())
        has("switch") -> DeviceLogo(R.drawable.logo_dev_nintendoswitch, nintendo)
        has("wiiu") -> DeviceLogo(R.drawable.logo_dev_wiiu, 0xFF009AC7.toInt(), wordmark = true)
        has("wii") -> DeviceLogo(R.drawable.logo_dev_wii, 0xFFF4F4F6.toInt(), wordmark = true, ink = 0xFF8A8A90.toInt())
        has("gamecube") -> DeviceLogo(R.drawable.logo_dev_nintendogamecube, 0xFF6A5FBB.toInt())
        has("3ds") -> DeviceLogo(R.drawable.logo_dev_nintendo3ds, nintendo)
        has("nintendo") -> DeviceLogo(R.drawable.logo_dev_nintendo, nintendo, wordmark = true)
        has("steamdeck") -> DeviceLogo(R.drawable.logo_dev_steamdeck, steam)
        has("steam") -> DeviceLogo(R.drawable.logo_dev_steam, steam)
        has("sega", "dreamcast", "genesis", "megadrive") -> DeviceLogo(R.drawable.logo_dev_sega, 0xFF0089CF.toInt())
        has("appletv") -> DeviceLogo(R.drawable.logo_dev_appletv, 0xFF000000.toInt())
        has("roku") -> DeviceLogo(R.drawable.logo_dev_roku, 0xFF8A3FD1.toInt(), wordmark = true)
        has("firetv", "amazon") -> DeviceLogo(R.drawable.logo_dev_amazonfiretv, 0xFFFF9900.toInt(), wordmark = true)
        has("chromecast", "googletv") -> DeviceLogo(R.drawable.logo_dev_chromecast, 0xFFF4F4F6.toInt(), ink = 0xFF3C4043.toInt())
        has("shield", "nvidia") -> DeviceLogo(R.drawable.logo_dev_nvidia, 0xFF76B900.toInt())
        has("sonos") -> DeviceLogo(R.drawable.logo_dev_sonos, 0xFF000000.toInt(), wordmark = true)
        has("soundbar", "speaker", "audio", "receiver", "avr", "bose", "denon", "yamaha", "onkyo", "marantz") ->
            DeviceLogo(R.drawable.logo_dev_speaker)
        has("bluray", "blu-ray", "bdp", "dvd", "disc") -> DeviceLogo(R.drawable.logo_dev_disc)
        has("cable", "settop", "stb", "tivo", "satellite", "dish", "directv", "xfinity", "box") -> DeviceLogo(R.drawable.logo_dev_settopbox)
        has("pc", "computer", "windows", "mac", "laptop") -> DeviceLogo(R.drawable.logo_dev_computer)
        else -> DeviceLogo(R.drawable.logo_dev_hdmi)
    }
}

/** "1.10" > "1.9" > "1.2.1" > "1.2": compared number by number, missing parts count as 0. */
internal fun newerVersion(a: String, b: String): Boolean {
    val x = a.split('.').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}

/** "external" covers every attached volume (USB drives too) from Android 10; before that only the main one. */
internal val PHOTOS: Uri by lazy { // lazy: unit tests load this file without Android
    if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
}

/** Photo ids in a "folder:<bucket id>:<name>" choice. */
internal fun folderPhotos(cr: ContentResolver, choice: String): List<Long> =
    cr.query(PHOTOS, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.BUCKET_ID} = ?", arrayOf(choice.split(':')[1]), null)
        ?.use { c -> List(c.count) { c.moveToNext(); c.getLong(0) } } ?: emptyList()

/**
 * Continue watching order: the apps you use most first (ties: the app with the newest show first), each with its
 * newest [perApp] shows, so one app with ten shows can't bury the rest.
 */
internal fun <T> byAppUse(items: List<Pair<Long, T>>, perApp: Int, uses: (String?) -> Int, app: (T) -> String?): List<T> =
    items.sortedByDescending { it.first }.groupBy { app(it.second) }.entries
        .sortedByDescending { uses(it.key) } // stable: equal use keeps newest-show order
        .flatMap { (_, shows) -> shows.take(perApp).map { it.second } }

/**
 * An app's home rows (#19). With two or more [channels] (names, in the app's order) each channel that's [on] gets
 * its own row, keyed "<row>/<channel>", and [row] itself stays empty; otherwise everything goes in [row].
 * [items] are (channel name, item).
 */
internal fun <T> channelRows(row: String, channels: List<String>, items: List<Pair<String, T>>, on: (String) -> Boolean): Map<String, List<T>> =
    if (channels.size < 2) mapOf(row to items.map { it.second })
    else mapOf(row to emptyList<T>()) + channels.filter(on).associate { ch -> "$row/$ch" to items.filter { it.first == ch }.map { it.second } }

/**
 * Whether a channel row shows: your choice in Koolest when you made one, else the TV's. A TV that shows none of an
 * app's channels isn't choosing (Google TV doesn't use channels), so then they all show.
 */
internal fun channelOn(key: String, tvShows: Boolean, tvShowsAny: Boolean, chosenOn: Set<String>, chosenOff: Set<String>) =
    key in chosenOn || key !in chosenOff && (tvShows || !tvShowsAny)

/** A season or episode as an app wrote it, kept only if it reads as one ("5", "12", "1A"): some apps store their own data there. */
internal fun displayNumber(s: String?) = s?.trim()?.takeIf { it.length in 1..6 && it.any(Char::isDigit) }

/** Last-watched times should be milliseconds; some apps write seconds, which would sort them as watched in 1970. */
internal fun engagementMillis(t: Long) = if (t in 1 until 100_000_000_000L) t * 1000 else t

/** Layout lock PIN, stored as "salt:sha256". Keeps it out of plain sight in a prefs backup; not real security. */
internal fun hashPin(pin: String, salt: String = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }) =
    salt + ":" + MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }

internal fun pinMatches(stored: String, pin: String) = hashPin(pin, stored.substringBefore(':')) == stored

/** Allowed to start an activity from the background because the Home button service is bound. */
class Updated : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        HomeOverride.revive(c) // the update unbound it
        UpdateFile.file(c).delete() // installed: the downloaded copy isn't needed any more
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

class MainActivity : Activity() {

    /** [banner] is the app's TV banner (16:9), what Android TV apps ship for exactly this kind of tile. */
    private class App(val pkg: String, val label: String, val launch: Intent, val icon: Drawable, val banner: Drawable? = null)
    private class Prog(val title: String, val sub: String, val progress: Int, val image: String?, val intent: String?, val pkg: String?, val plot: String = "")

    private val prefs by lazy { getSharedPreferences("home", MODE_PRIVATE) }
    private val io = Executors.newSingleThreadExecutor()
    // Posters get their own threads: one slow image server must not hold up the rest (or the row data).
    private val posterIo = Executors.newFixedThreadPool(3)
    private val loading = HashMap<String, MutableList<ImageView>>() // posters on their way, and every card waiting for each (UI thread)
    // A theme or language change rebuilds the screen while work is still loading: its results are dropped here
    // rather than run on the old screen, where they'd touch dead views or a pool that onDestroy shut down.
    private val ui = object : Handler(Looper.getMainLooper()) {
        override fun dispatchMessage(msg: android.os.Message) {
            if (!isDestroyed) super.dispatchMessage(msg)
        }
    }
    private val posters = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // Kept across activity rebuilds (theme switch), so the new home screen shows its apps at once.
    private var apps = APPS ?: emptyList()
    private var appsDirty = APPS == null
    private var editing = false
    private var grabbed: View? = null
    private var holdFired = false
    private var dark = false
    private var fg = Color.BLACK
    private var ground = Color.WHITE
    private var cardRest = intArrayOf(Color.WHITE, Color.WHITE)
    private var cardLit = cardRest
    private var focusFill = Color.WHITE // 30nama: focus is white (dark ink on it); in light mode it turns dark
    private var focusInk = Color.BLACK

    private lateinit var rows: LinearLayout // the home rows, top to bottom; see makeRow
    private lateinit var rowStack: View
    private lateinit var appRow: LinearLayout // each row is known by its strip of items
    private lateinit var watchRow: LinearLayout
    private lateinit var consoleRow: LinearLayout
    private val cardRows = LinkedHashMap<String, LinearLayout>() // card rows by key (see queryContent), app rows added as found
    private val rowKeys = HashMap<View, String>() // what each card row shows, to skip unchanged rebuilds
    private var navigated = false // the remote has moved focus since launch: stop moving it for them
    private val appsTitle by lazy { findViewById<TextView>(R.id.appsTitle) }
    private val hero by lazy { findViewById<ImageView>(R.id.hero) }
    /** Everything behind All apps, which is opaque: not drawn while it's open. */
    private val homeLayers by lazy { listOf(R.id.wallpaper, R.id.hero, R.id.stageScrim, R.id.content).map { findViewById<View>(it) } }
    private val shelf by lazy { findViewById<View>(R.id.shelf) }
    private var shelfFor: View? = null
    private val railItems by lazy { findViewById<LinearLayout>(R.id.railItems) }
    private val railLabels = ArrayList<TextView>()
    private var railOpen = false
    private var lastRowItem: View? = null // where focus last was in the rows: the menu and top bar return to it
    private var lastTop: View? = null // last focused top-end button
    private var railKey: String? = null // the pinned apps the menu was built with
    private lateinit var allApps: View
    private lateinit var allAppsGrid: GridLayout
    private lateinit var wifi: ImageView

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            appsDirty = true
            i.data?.schemeSpecificPart?.let { GLYPHS.remove(it); ACCENTS.remove(it) } // an update may bring a new icon
        }
    }

    private val net = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
            ui.post {
                showNet(caps)
                // Online again (e.g. Wi-Fi coming up after boot): fetch any posters that failed meanwhile.
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) retryPosters()
            }
        }

        override fun onLost(n: Network) {
            ui.post { showNet(null) }
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(localized(base))

    /** Persian lays the screen out right to left: the menu on the right, rows running leftwards. */
    private val rtl get() = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    /** Left and Right as "toward the start" and "toward the end" of the screen: swapped right to left. */
    private fun logical(key: Int) = when {
        !rtl -> key
        key == KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_RIGHT
        key == KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_LEFT
        else -> key
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        CrashLog.install(this) // a crash's text kept on the TV (Settings → OUSWIS → the crash log)
        // Something ended the app last time: say where to read it
        io.execute { if (CrashLog.news(this)) ui.post { android.widget.Toast.makeText(this, R.string.crash_note, android.widget.Toast.LENGTH_LONG).show() } }
        // Some TVs (the TCL) don't take the direction from a language set in-app: give it to the window outright.
        window.decorView.layoutDirection = resources.configuration.layoutDirection
        setContentView(R.layout.activity_main)
        takeTestSites(intent)
        loadCarriers()
        LiveTv.alive = { ch -> streamAlive(ch) }
        ChannelHints.onChange = Runnable { ui.post {
            OUSWIS_MATCHES = pickMatches(OUSWIS_ESPN)
            if (OUSWIS_MATCHES.isNotEmpty()) OUSWIS_MATCH_STATE = "ok"
            dashMatches(); if (dashTab == "sport") dashRow(); resolveMatchChannels()
        } }
        ouswisIo.execute { restoreMatchChannels() }
        // the subscription's sports channels right away (beside the films' fetch, not after it), and every listed
        // match's channel from them, so the first press on a match plays at once
        // (the list kept from the last time first: a press right after the start plays at once; then the fresh one)
        xtream()?.let { acc -> Thread {
            try { LiveTv.restore(liveFile, acc); ui.post { resolveMatchChannels() } } catch (e: Throwable) { }
            try { LiveTv.load(acc); LiveTv.save(liveFile, acc); ui.post { resolveMatchChannels() } } catch (e: Throwable) { android.util.Log.w("OUSWIS", "live at start: $e") }
        }.start() }
        if (Build.VERSION.SDK_INT >= 29) {
            // Drawn into its own quarter-size layer, scaled back up smoothly by the glass: the softening. One GPU pass;
            // a blur effect took four or five on the TCL, each a render-target switch its tiled GPU pays dearly for.
            backdrop.live?.setUseCompositingLayer(true, null)
            // Not under the settings panel: the glass is blurred there anyway, and a new recording each frame made
            // Android blur the whole home screen again every frame.
            window.decorView.viewTreeObserver.addOnPreDrawListener { if (settingsScrim.visibility != View.VISIBLE) recordBackdrop(); true }
        }
        allApps = findViewById(R.id.allApps)
        allAppsGrid = findViewById(R.id.allAppsGrid)
        applyTheme()
        loadWallpaper()
        rows = findViewById(R.id.rows)
        rowStack = findViewById(R.id.rowStack)
        // Its lines never overlap, so a fade can go straight to each line instead of through an offscreen copy.
        findViewById<View>(R.id.shelf).forceHasOverlappingRendering(false)
        // Top to bottom; rows for other apps that publish to the home screen follow Spotify as they're found.
        watchRow = makeRow(getString(R.string.row_continue))
        appRow = makeRow(getString(R.string.row_apps)).apply { id = R.id.appRow }
        consoleRow = makeRow(getString(R.string.row_consoles))
        cardRows["watch"] = watchRow
        cardRows["nama"] = makeRow("30nama")
        cardRows["youtube"] = makeRow("YouTube")
        cardRows["spotify"] = makeRow("Spotify")
        // Room under the last row so it too can scroll up to the top line, like every other row.
        rowStack.post { rows.setPadding(0, 0, 0, rowStack.height) }
        wifi = findViewById(R.id.wifi)
        // The language's own order and punctuation ("Fri, Oct 16", "ven. 16 oct.", "جمعه ۱۶ اکتبر").
        android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd").let { pattern ->
            findViewById<android.widget.TextClock>(R.id.date).apply { format12Hour = pattern; format24Hour = pattern }
        }
        buildRail()
        buildDash() // OUSWIS Glass TV's home, over Koolest's (whose rail and rows stay built but hidden)
        dash.post { claimFocus() }
        // Top end: network, Android settings, Koolest settings. Round, lit on focus.
        for ((id, action) in listOf<Pair<Int, () -> Unit>>(
            R.id.wifi to { unlock { openSettings(Settings.ACTION_WIFI_SETTINGS) } },
            R.id.systemSettings to { unlock { openSettings(Settings.ACTION_SETTINGS) } },
            R.id.launcherSettings to { unlock { openLauncherSettings() } },
        )) findViewById<ImageView>(id).apply {
            setColorFilter(fg)
            val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            background = ring
            setOnFocusChangeListener { v, focused ->
                if (focused) lastTop = v
                ring.setColor(if (focused) focusFill else 0)
                setColorFilter(if (focused) focusInk else fg) // no grow: the circle already fills its slot in the capsule
            }
            setOnClickListener { action() }
        }
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, now -> onHomeFocus(old, now) }
        // With a touchscreen (the emulator) nothing is focused, and the first D-pad press only leaves touch mode,
        // focusing Android's pick (a top button). Start at the rows instead, as on a TV. Posted, so Android still
        // treats that press as just "show focus" (were something focused already, it would also move or click).
        window.decorView.viewTreeObserver.addOnTouchModeChangeListener { touch ->
            if (!touch && settingsScrim.visibility != View.VISIBLE && allApps.visibility != View.VISIBLE) ui.post { claimFocus() }
        }

        val reopen = prefs.getInt("reopen_row", -1) // a theme or language change rebuilt the screen
        if (reopen >= 0) {
            prefs.edit().remove("reopen_row").apply()
            ui.post { openLauncherSettings(focus = reopen) }
        } else if (!homeServiceOn() && !prefs.getBoolean("setup_shown", false)) {
            // Fresh install. Koolest opened settings here on the Home button row; on the OUSWIS home that panel held
            // the remote's focus from the start, so it no longer opens by itself (Settings → This TV → Home button).
            prefs.edit().putBoolean("setup_shown", true).apply()
            prefs.edit().putString("seen_version", myVersion()).apply() // nothing is new on a fresh install
        } else whatsNewOnce()
        // Started by the Home button service to run a remote button's Koolest action (see onNewIntent).
        if (intent.getBooleanExtra(RemoteKeys.EXTRA, false)) RemoteKeys.takePending()?.let { ui.post { runKeyAction(it) } }

        registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        // Application context: ConnectivityManager keeps its first instance (and that instance's context) in a
        // static callback handler forever, so an Activity context here leaks the whole first home screen.
        applicationContext.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(net)
        getSystemService(TvInputManager::class.java)?.registerCallback(inputCallback, ui)

        // OUSWIS: no permission request at start. Koolest asked for READ_TV_LISTINGS (its Continue watching row) on
        // every start; on the MECOOL the system's permission window opened unseen over the home and took the remote's
        // keys until Back closed it. The OUSWIS home has no Continue watching row, so nothing asks for it here.
    }

    override fun onResume() {
        super.onResume()
        homeShown = true
        motion?.resume()
        // While Koolest is on screen, the Home button service hands every button to it first: past the service, the
        // TV's own handling (TCL's app and menu keys) would run before Koolest saw an Only-in-Koolest button.
        HomeOverride.inKoolest = keyHook
        Locale.setDefault(resources.configuration.locales[0]) // Android may have put the TV's back meanwhile (see localized)
        quietVideo(this) // back from an app: its video shouldn't keep playing behind the home screen
        keepAwakeForMusic(this, false) // the screensaver kept the TV awake for music: the person's own sleep timer again
        ensureHomeService()
        if (wantDark() != dark) {
            recreate()
            return
        }
        // Only rebuild what changed, so focus stays where it was when returning from an app.
        if (appsDirty) refreshApps() else if (appRow.childCount == 0) renderApps()
        ui.removeCallbacks(inputPoll)
        ui.post(inputPoll)
        refreshWatchNext()
        showWeather()
        ui.removeCallbacks(weatherTick)
        ui.post(weatherTick)
        ui.postDelayed(themeTick, 60_000L)
        ui.removeCallbacks(wallpaperTick)
        ui.post(wallpaperTick)
        ui.removeCallbacks(musicTick)
        ui.post(musicTick)
        ui.removeCallbacks(ouswisTick)
        ui.removeCallbacks(heroTick)
        dashDock()
        dashWeather()
        ui.post(ouswisTick)
        ui.postDelayed(heroTick, 9_000L)
        if (railOpen) ui.post(snapTick) // the menu's glass, stopped while away
        // Gallery chosen but its paintings missing (updated from a version that bundled them): fetch them.
        if (galleryOn() && photoScreensaver() == null && !paintingsReady(this)) downloadPaintings {}
        checkUpdate(force = false)
    }

    /** Auto theme flips at 7:00 and 19:00 even while the home screen just sits there. */
    private val themeTick = object : Runnable {
        override fun run() {
            if (wantDark() != dark) recreate() else ui.postDelayed(this, 60_000L)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (code != MEDIA_REQUEST) return refreshWatchNext()
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) afterPhotoAccess?.invoke()
        else Toast.makeText(this, R.string.need_photos, Toast.LENGTH_LONG).show()
    }

    @Deprecated("Only used for the default-home role request")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == ROLE_REQUEST && settingsScrim.visibility == View.VISIBLE) renderSettings(DEFAULT_HOME_ROW)
    }

    override fun onPause() {
        homeShown = false
        motion?.pause() // nothing moves behind an app
        if (HomeOverride.inKoolest === keyHook) HomeOverride.inKoolest = null // only our own: another screen may have resumed first
        // Leaving while waiting for a button: stop, or the next app's first button would be swallowed.
        learning = null
        HomeOverride.learning = null
        ui.removeCallbacks(inputPoll)
        ui.removeCallbacks(weatherTick)
        ui.removeCallbacks(themeTick)
        ui.removeCallbacks(wallpaperTick)
        ui.removeCallbacks(musicTick)
        ui.removeCallbacks(ouswisTick)
        ui.removeCallbacks(heroTick)
        ui.removeCallbacks(snapTick)
        if (editing) endEdit()
        super.onPause()
    }

    override fun onStop() {
        unlockedUntil = 0L // leaving the home screen locks it again (onPause would also fire for permission dialogs)
        // "Add from phone" serves the network only while someone is looking at it: leaving closes it.
        if (upload != null) closeLauncherSettings()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        posters.evictAll()
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        applicationContext.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(net)
        getSystemService(TvInputManager::class.java)?.unregisterCallback(inputCallback)
        upload?.stop()
        ui.removeCallbacksAndMessages(null) // the weather and wallpaper clocks, and anything still queued
        io.shutdownNow()
        posterIo.shutdownNow()
        ouswisIo.shutdownNow()
        watchIo.shutdownNow()
        super.onDestroy()
    }

    /**
     * Keeps the Home service bound (see [HomeOverride.revive]): Android drops it when the app is force-stopped and
     * doesn't rebind it after the process dies. Needs the adb-granted permission; respects the user turning it off.
     */
    private fun ensureHomeService() {
        if (homeServiceOn()) prefs.edit().remove("home_off").apply() // what Android says wins
        // Once, from 1.3: it saved "off" whenever Android unbound the service (a force-stop does), not only from the switch.
        if (!prefs.getBoolean("home_off_fixed", false)) prefs.edit().remove("home_off").putBoolean("home_off_fixed", true).apply()
        HomeOverride.keepAlive(this)
        ui.postDelayed({ HomeOverride.revive(this) }, 1500) // a process just started may still be binding it
    }

    private fun homeServiceOn() = HomeOverride.listed(this)

    private fun toggleHomeButton() = if (homeServiceOn()) turnOffHomeButton() else turnOnHomeButton()

    /** Off hands Home back to the TV's own launcher, and Koolest leaves it off until switched on again. */
    private fun turnOffHomeButton() {
        prefs.edit().putBoolean("home_off", true).apply()
        HomeOverride.running?.disableSelf()
        if (homeServiceOn() && checkSelfPermission(WRITE_SECURE) == PackageManager.PERMISSION_GRANTED) {
            val me = ComponentName(this, HomeOverride::class.java)
            val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            Settings.Secure.putString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                on.split(':').filter { ComponentName.unflattenFromString(it) != me }.joinToString(":"))
        }
        if (homeServiceOn()) {
            Toast.makeText(this, R.string.home_off_hint, Toast.LENGTH_LONG).show()
            openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        renderSettings(HOME_BUTTON_ROW)
    }

    /** The Home key service is an accessibility service, which Android only lets the user switch on. */
    private fun turnOnHomeButton() {
        prefs.edit().remove("home_off").apply()
        if (checkSelfPermission(WRITE_SECURE) == PackageManager.PERMISSION_GRANTED) { // the adb permission: switch it on ourselves
            return HomeOverride.revive(this) { ui.post { renderSettings(HOME_BUTTON_ROW) } }
        }
        // The written path is the safety net: some Google TVs (a Xiaomi stick) answer the Accessibility link
        // with "You don't have an app that can do this", which we can't detect from here.
        Toast.makeText(this, R.string.home_on_hint, Toast.LENGTH_LONG).show()
        val service = ComponentName(this, HomeOverride::class.java).flattenToString()
        val tries = listOf(
            // Straight to our own toggle (Android 12+, where the TV supports it), then the list, then Settings.
            Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, service),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in tries) {
            try {
                return startActivity(intent) // not resolveActivity(): Android 11+ hides other apps from that
            } catch (e: Exception) {
            }
        }
    }

    // ---------- adb shortcuts (sideload build only, see SelfAdb) ----------
    // The README's adb lines, run through the TV's own network debugging so nobody needs a computer.

    /** Grants what "Recommended" in the README grants: the Home service then switches itself back on. */
    private fun adbSetup() = if (!SelfAdb.AVAILABLE) Unit else viaAdb(ADB_SETUP_ROW, grants()) { // the play build compiles none of this
        if (checkSelfPermission(WRITE_SECURE) != PackageManager.PERMISSION_GRANTED) return@viaAdb getString(R.string.adb_setup_failed)
        HomeOverride.revive(this)
        null
    }

    private fun grants() = listOf("pm grant $packageName $WRITE_SECURE", "appops set $packageName APP_AUTO_START allow") // the second is TCL's; others ignore it

    /** Every other home screen on the TV (Google TV's and its setup screen), not Android's fallback. */
    private fun otherHomes() = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        .map { it.activityInfo.packageName }.filter { it != packageName && it != "com.android.tv.settings" }.toSet()

    private fun homesOff() = prefs.getStringSet("homes_off", emptySet())!!

    private fun onlyLauncher() = homesOff().isNotEmpty() && homesOff().all { pkg ->
        try {
            packageManager.getApplicationEnabledSetting(pkg) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        } catch (e: IllegalArgumentException) {
            true // uninstalled since
        }
    }

    /** On switches the other home screens off (and does the setup too); off turns back on the ones Koolest switched off. */
    private fun toggleOnlyLauncher() {
        if (!SelfAdb.AVAILABLE) return
        if (onlyLauncher()) {
            val homes = homesOff()
            return viaAdb(ONLY_LAUNCHER_ROW, homes.map { "pm enable $it" }) {
                prefs.edit().remove("homes_off").apply()
                null
            }
        }
        val homes = otherHomes() + homesOff()
        if (homes.isEmpty()) return Toast.makeText(this, R.string.only_launcher_already, Toast.LENGTH_SHORT).show()
        prefs.edit().putStringSet("homes_off", homes).apply()
        viaAdb(ONLY_LAUNCHER_ROW, grants() + homes.map { "pm disable-user --user 0 $it" }) {
            if (!onlyLauncher()) getString(R.string.only_launcher_failed) else {
                HomeOverride.revive(this)
                null
            }
        }
    }

    /**
     * Runs [commands] through the TV's adb, then [check] on the UI thread: null when it worked, or what to say.
     * adb off: a page that walks through switching on network debugging.
     */
    private fun viaAdb(row: Int, commands: List<String>, check: () -> String?) {
        Toast.makeText(this, R.string.adb_allow, Toast.LENGTH_LONG).show()
        SelfAdb.run(this, commands) { result ->
            result.onSuccess { android.util.Log.i("Koolest", "adb: $it") }.onFailure { android.util.Log.w("Koolest", "adb failed ($it)") }
            ui.post {
                val error = result.exceptionOrNull()
                when {
                    error is java.net.ConnectException -> return@post adbHelp(row, commands, check)
                    error != null -> Toast.makeText(this, R.string.adb_denied, Toast.LENGTH_LONG).show()
                    else -> Toast.makeText(this, check() ?: getString(R.string.done), Toast.LENGTH_LONG).show()
                }
                if (settingsScrim.visibility == View.VISIBLE) renderSettings(row)
            }
        }
    }

    private fun adbHelp(row: Int, commands: List<String>, check: () -> String?) {
        val steps = label(getString(R.string.adb_help), 13f).apply {
            maxLines = 20
            alpha = 0.8f
            setPadding(dp(14), dp(8), dp(14), dp(12))
        }
        showPage(getString(R.string.turn_on_debugging), listOf(
            page(getString(R.string.open_dev_options)) { openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
            page(getString(R.string.try_again)) { viaAdb(row, commands, check) },
        ), top = steps, back = { renderSettings(row) })
    }

    /** Whether Home really lands here: holding Android's "home" role isn't enough where the TV's launcher outranks it. */
    private fun isDefaultHome() = defaultHome() == packageName

    /** Who answers Home ("android" when nobody's been chosen: the system asks). */
    private fun defaultHome() = packageManager.resolveActivity(HOME_INTENT, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

    /**
     * Android TV's and Google TV's launchers declare a higher priority than any app can, and Android looks at
     * priority before the user's choice: there, no default makes Home ours, and the Home button service does it.
     */
    private fun stockOutranks(): Boolean {
        val homes = packageManager.queryIntentActivities(HOME_INTENT, 0)
        val top = homes.maxByOrNull { it.priority } ?: return false
        return top.activityInfo.packageName != packageName &&
            top.priority > (homes.firstOrNull { it.activityInfo.packageName == packageName }?.priority ?: 0)
    }

    /**
     * Makes us the default home app, where that's what decides Home (TVs whose launcher doesn't outrank apps):
     * Android's own dialog from Android 10; before it, Android's home chooser or the old default's "Clear defaults".
     */
    private fun makeDefaultHome() {
        if (isDefaultHome()) return openSettings(Settings.ACTION_HOME_SETTINGS) // Android lets apps ask for Home, not give it back
        if (stockOutranks()) {
            Toast.makeText(this, R.string.home_outranked, Toast.LENGTH_LONG).show()
            return renderSettings(HOME_BUTTON_ROW)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                @Suppress("DEPRECATION")
                return startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), ROLE_REQUEST)
            }
        }
        // Most TVs have no Home app page. With no default, pressing Home makes Android ask which one (with
        // "Always"); with another default, its app page has "Clear defaults".
        val now = defaultHome()
        if (now == "android") {
            Toast.makeText(this, R.string.pick_home_hint, Toast.LENGTH_LONG).show()
            if (tryStart(Intent(HOME_INTENT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return
        } else if (now != null && !tryStart(Intent(Settings.ACTION_HOME_SETTINGS))) {
            val name = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(now, 0))
            } catch (e: PackageManager.NameNotFoundException) {
                now
            }
            Toast.makeText(this, getString(R.string.clear_defaults_hint, name), Toast.LENGTH_LONG).show()
            return openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$now"))
        }
    }

    /** Home pressed while already home: close whatever is open and go back to the start of the apps row. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeTestSites(intent)
        if (intent.action == UPDATE_STATUS) return installStatus(intent)
        if (intent.getBooleanExtra(RemoteKeys.EXTRA, false)) return RemoteKeys.takePending()?.let { runKeyAction(it) } ?: Unit
        backToRows()
    }

    /** Close whatever is open (editing, settings, All apps) and focus the first row. */
    private fun backToRows() {
        if (editing) endEdit()
        if (settingsScrim.visibility == View.VISIBLE) closeLauncherSettings()
        if (allApps.visibility == View.VISIBLE) closeAllApps()
        dashHome()?.requestFocus()
    }

    @Deprecated("Home screen: Back only closes overlays")
    override fun onBackPressed() {
        when {
            settingsScrim.visibility == View.VISIBLE -> pageBack?.invoke() ?: closeLauncherSettings()
            allApps.visibility == View.VISIBLE -> closeAllApps()
            railOpen -> leaveRail()
            else -> dashHome()?.requestFocus() // OUSWIS home: Back goes to the featured spot

        }
    }

    /** Back on the home screen: deep in a row, to its first item; from a first item, to the menu; from the top buttons, back to the rows. */
    private fun backFrom(v: View) {
        if (v.parent === wifi.parent) return leaveRail()
        if (rowOf(v) == null) return
        val item = itemOf(v)
        val strip = item.parent as ViewGroup
        if (strip.indexOfChild(item) > 0) focusTarget(strip.getChildAt(0))?.requestFocus()
        else findViewById<View>(R.id.railHome).requestFocus()
    }

    /** A row item's focusable view: a tile itself, or a card's picture inside its column. */
    private fun focusTarget(x: View?) = x?.let { if (it.isFocusable) it else (it as ViewGroup).getChildAt(0) }

    // ---------- theme ----------

    private fun wantDark() = prefersDark(prefs)

    private fun applyTheme() {
        dark = wantDark()
        // 30nama style guide tokens: warm white / ink text, surface cards, and focus that is a solid fill.
        fg = if (dark) 0xFFF4F1EA.toInt() else 0xFF14161C.toInt()
        focusFill = if (dark) Color.WHITE else 0xFF16181E.toInt()
        focusInk = if (dark) 0xFF0B0C10.toInt() else Color.WHITE
        cardRest = if (dark) intArrayOf(0xFF161922.toInt(), 0xFF161922.toInt()) else intArrayOf(0xD9EFF0F2.toInt(), 0xD9E4E5E8.toInt())
        cardLit = intArrayOf(focusFill, focusFill)
        // Must match the colour each wallpaper fades into, or the bottom edge shows a seam
        // (the dark one ends at ~#0F1014, which is 30nama's bg-1). Light is a soft white, not paper white: a white
        // screen glares across a dark living room.
        ground = if (dark) 0xFF0E1016.toInt() else 0xFFE3E4E6.toInt()
        // The ground colour is the window's background, not the root's too (one full-screen layer instead of two).
        // Keep the window's: without one, Android composites the screen the slow way and frames drop further.
        window.setBackgroundDrawable(ColorDrawable(ground))
        findViewById<ImageView>(R.id.wallpaper).let { if (it.drawable == null) it.setImageDrawable(ColorDrawable(ground)) }
        allApps.setBackgroundColor(ground)
        // The top bar's capsule: smoky grey glass with a light hairline edge in dark, frosted white in light.
        backdrop.panes.clear() // the panes are made again below, in this theme
        findViewById<View>(R.id.topBar).background = glass(dp(22), if (dark) 0x404A4D57 else 0x52FAFAFB, frosted = true)
        // The hairlines' 20 % is in their colour, not view alpha: alpha on a filled view draws it offscreen every frame.
        for (id in intArrayOf(R.id.infoDivider, R.id.iconDivider, R.id.npDivider)) findViewById<View>(id).setBackgroundColor((fg and 0xFFFFFF) or 0x33000000)
        for (id in intArrayOf(R.id.clock, R.id.date, R.id.wxTemp, R.id.wxDesc, R.id.appsTitle, R.id.allAppsTitle,
            R.id.shelfTitle, R.id.shelfMeta, R.id.shelfPlot, R.id.npTitle, R.id.npArtist, R.id.faDate)) {
            findViewById<TextView>(id).setTextColor(fg)
        }
        if (!dark) {
            // Secondary text: the layout's 60-72 % suits light ink on dark; dark ink that faint reads as grey. In the
            // colour, not view alpha, which with a glow would draw each line offscreen.
            for (id in intArrayOf(R.id.npArtist, R.id.wxDesc, R.id.date, R.id.faDate, R.id.shelfMeta, R.id.shelfPlot)) findViewById<TextView>(id).apply {
                alpha = 1f
                setTextColor((fg and 0xFFFFFF) or 0xD1000000.toInt())
            }
            // Over the picture, a soft glow of the ground colour keeps the text readable where the light scrims no longer do.
            for (id in intArrayOf(R.id.shelfEyebrow, R.id.shelfTitle, R.id.shelfMeta, R.id.shelfPlot)) findViewById<TextView>(id)
                .setShadowLayer(dp(10).toFloat(), 0f, 0f, (ground and 0xFFFFFF) or 0xE6000000.toInt())
        }
        // The scrims as live gradients were most of the TCL GPU's time per frame (25 ms of it; 8 ms without them).
        // Painted once into a screen-sized picture instead, dithered like the wallpaper fades, which then takes over.
        val scrim = findViewById<View>(R.id.stageScrim).apply { background = stageScrims(ground) }
        val scrimGround = ground
        @Suppress("DEPRECATION")
        val painted = stageScrims(ground).apply { setDither(true) }
        io.execute {
            val m = resources.displayMetrics
            val bmp = try {
                Bitmap.createBitmap(m.widthPixels, m.heightPixels, Bitmap.Config.ARGB_8888)
            } catch (e: OutOfMemoryError) {
                return@execute // the gradients stay
            }
            painted.setBounds(0, 0, bmp.width, bmp.height)
            painted.draw(Canvas(bmp))
            ui.post { if (ground == scrimGround) scrim.background = BitmapDrawable(resources, bmp) else bmp.recycle() }
        }
        // The menu: clear frosted glass (a faint white veil) round the icons at rest; open, a card of the same height,
        // a little denser so the labels read, over the dimmed screen.
        findViewById<View>(R.id.railRest).background = glass(dp(26), if (dark) 0x1FFFFFFF else 0x3DFAFAFB, frosted = true, inMenu = true)
        findViewById<View>(R.id.railPanel).background = glass(dp(26), if (dark) 0x8C1C1E24.toInt() else 0x99F7F7F8.toInt(), frosted = true, inMenu = true)
        // Under an open menu the screen dims, as under an iOS sheet: toward the ground in dark, toward black in light,
        // where fading toward white washed the screen out.
        findViewById<View>(R.id.railDim).setBackgroundColor(if (dark) ground else Color.BLACK)
        // Glass floats: a soft shadow under each pane (its outline comes from LiquidGlass). It's what makes
        // light glass visible at all, white on a light screen; in dark the rim does that and a shadow would vanish.
        // Not the menu: its glass is a sibling behind the icons, and elevation would lift it over them.
        for (id in intArrayOf(R.id.topBar, R.id.settingsPanel)) findViewById<View>(id).apply {
            elevation = if (dark) 0f else dp(10).toFloat()
            if (Build.VERSION.SDK_INT >= 28) {
                outlineAmbientShadowColor = 0x40000000
                outlineSpotShadowColor = 0x59000000
            }
        }
    }

    /** A rounded Liquid Glass surface for the navigation layer (see [LiquidGlass]); [frosted] shows the screen behind. */
    private fun glass(radius: Int, fill: Int, frosted: Boolean = false, inMenu: Boolean = false) =
        LiquidGlass(radius.toFloat(), fill, dark, resources.displayMetrics.density, if (frosted) backdrop else null, inMenu)

    private val backdrop = Backdrop()
    private var wallpaperBmp: Bitmap? = null

    /** Rebuilds what the floating glass shows through it: [picture] (the art or the wallpaper) under the scrims. */
    private fun updateBackdrop(picture: Bitmap?) {
        if (backdrop.live != null) return // Android 10+ records the real screen every frame instead
        val m = resources.displayMetrics
        val scrims = stageScrims(ground)
        io.execute {
            val built = try {
                Backdrop.build(picture, scrims, m.widthPixels, m.heightPixels, ground)
            } catch (e: Exception) { // the picture was recycled meanwhile: the next change rebuilds it
                null
            } ?: return@execute
            ui.post { backdrop.frost = built }
        }
    }

    /**
     * 30nama's stage scrims, of the ground colour: from the start edge 96 % → 78 % (30 %) → 0 (68 %), up from the
     * bottom 100 % → 85 % (32 %) → 0 (62 %), and 50 % → 0 over the top 22 % for the clock and weather. Exact stops need
     * Android 10; before it they're spread evenly. Light has its own, eased (no visible edge where a fade starts):
     * near-white at dark's strength turned the picture into fog. The start edge only softens (60 % → 0 by 55 %), the
     * bottom fades the picture into the ground under the rows, and the top has none (the bar is glass). The text over
     * the picture gets a soft glow instead (see applyTheme).
     */
    private fun stageScrims(ground: Int): Drawable {
        fun a(alpha: Float) = (ground and 0xFFFFFF) or ((alpha * 255).toInt() shl 24)
        fun scrim(o: GradientDrawable.Orientation, stops: FloatArray, alphas: FloatArray) = GradientDrawable(o, alphas.map { a(it) }.toIntArray()).apply {
            if (Build.VERSION.SDK_INT >= 29) setColors(alphas.map { a(it) }.toIntArray(), stops)
        }
        // Each covers only the part of the screen where it isn't clear (its stops rescaled to that part): blending
        // three full-screen layers every frame was a good share of what made the TV's GPU drop frames.
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        // Physical sides for the start edge: this is also drawn into the glass backdrop, which has no layout direction.
        val rtl = rtl
        val start = if (rtl) GradientDrawable.Orientation.RIGHT_LEFT else GradientDrawable.Orientation.LEFT_RIGHT
        if (!dark) return LayerDrawable(arrayOf(
            scrim(start, floatArrayOf(0f, .25f, .5f, .75f, 1f), floatArrayOf(.60f, .42f, .20f, .06f, 0f)),
            scrim(GradientDrawable.Orientation.BOTTOM_TOP, floatArrayOf(0f, .3f, .5f, .7f, .85f, 1f), floatArrayOf(1f, .94f, .72f, .36f, .12f, 0f)),
        )).apply {
            setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
            setLayoutDirection(window.decorView.layoutDirection)
            setLayerWidth(0, (w * .55f).toInt())
            setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
            setLayerHeight(1, (h * .62f).toInt())
        }
        return LayerDrawable(arrayOf(
            scrim(start, floatArrayOf(0f, .30f / .68f, 1f), floatArrayOf(.96f, .78f, 0f)),
            scrim(GradientDrawable.Orientation.BOTTOM_TOP, floatArrayOf(0f, .32f / .62f, 1f), floatArrayOf(1f, .85f, 0f)),
            scrim(GradientDrawable.Orientation.TOP_BOTTOM, floatArrayOf(0f, 1f), floatArrayOf(.5f, 0f)),
        )).apply {
            setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
            setLayoutDirection(window.decorView.layoutDirection)
            setLayerWidth(0, (w * .68f).toInt())
            setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
            setLayerHeight(1, (h * .62f).toInt())
            setLayerGravity(2, Gravity.TOP or Gravity.FILL_HORIZONTAL)
            setLayerHeight(2, (h * .22f).toInt())
        }
    }

    // ---------- wallpapers ----------
    // Bundled ones have their fade baked in. Your own go in Android/data/dev.koolest/files/wallpapers/
    // (adb push, no permission needed) and get the fade painted once when loaded. A folder on the TV (MediaStore,
    // so USB drives too) shows its photos in shuffled turns, one decoded at a time.
    // Each theme remembers its own pick. Decoded off the UI thread, max 1080p (~8 MB). Full colour, not RGB_565:
    // 565 rounds a smooth sky's 1-2 level JPEG ripples into visible grey and green blocks.

    private fun wallpaperDir() = getExternalFilesDir("wallpapers")

    /** A plain choice first (just the theme's base colour, no image), then pictures. */
    private fun wallpaperChoices(forDark: Boolean): List<Pair<String, String>> =
        listOf(plainWallpaper(forDark).let { wallpaperName(it) to it }) +
            BUNDLED_WALLPAPERS.keys.map { wallpaperName("res:$it") to "res:$it" } +
            (wallpaperDir()?.listFiles { f -> f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
                ?.sortedBy { it.name }?.map { it.nameWithoutExtension to "file:${it.name}" } ?: emptyList()) +
            listOf(wallpaperName(UNSPLASH) to UNSPLASH) +
            listOfNotNull(currentWallpaper(forDark).takeIf { it.startsWith("folder:") }?.let { wallpaperName(it) to it })

    // Light gets a soft white (the light ground colour), not #FFFFFF: pure white glares on a TV.
    private fun plainWallpaper(forDark: Boolean) = if (forDark) "plain:Pure black" else "plain:Soft white"

    private fun defaultWallpaper(forDark: Boolean) = if (forDark) "res:OUSWIS night" else "res:Rockies (day)"

    private fun currentWallpaper(forDark: Boolean = dark) =
        prefs.getString(if (forDark) "wp_dark" else "wp_light", null) ?: defaultWallpaper(forDark)

    /** Fade your own photos into the background at the bottom. Bundled wallpapers have it baked in either way. */
    private fun wallpaperFade() = prefs.getBoolean("wp_fade", true)

    // Choices are saved by their English names; only what's shown is translated.
    private fun wallpaperName(choice: String) =
        if (choice.startsWith("folder:")) getString(R.string.folder_name, choice.substringAfter(':').substringAfter(':'))
        else WALLPAPER_NAMES[choice]?.let(::getString) ?: choice.substringAfter(':').substringBeforeLast('.')

    private fun loadWallpaper() {
        val view = findViewById<ImageView>(R.id.wallpaper)
        val choice = currentWallpaper()
        if (choice.startsWith("plain:")) return view.setImageDrawable(ColorDrawable(ground))
        val fallback = defaultWallpaper(dark)
        io.execute {
            // OutOfMemoryError isn't an Exception: a photo too big for this TV falls back like a broken one.
            val bmp = try {
                decodeWallpaper(choice)
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            } ?: try {
                decodeWallpaper(fallback)
            } catch (e: OutOfMemoryError) {
                null // a plain colour, below
            }
            ui.post {
                val old = view.drawable
                wallpaperBmp = bmp
                if (hero.alpha == 0f) updateBackdrop(bmp)
                if (bmp == null) return@post view.setImageDrawable(ColorDrawable(ground))
                if (old == null) return@post view.setImageBitmap(bmp)
                // Soft change from one photo to the next; then drop the old one so only one stays in memory.
                val fade = TransitionDrawable(arrayOf(old, BitmapDrawable(resources, bmp))).apply { isCrossFadeEnabled = true }
                view.setImageDrawable(fade)
                fade.startTransition(800)
                ui.postDelayed({ if (view.drawable === fade) view.setImageBitmap(bmp) }, 900)
            }
        }
    }

    private fun decodeWallpaper(choice: String): Bitmap? {
        BUNDLED_WALLPAPERS[choice.removePrefix("res:")]?.let { res ->
            return BitmapFactory.decodeResource(resources, res)
        }
        // fitWallpaper's bitmap is mutable: the fades are painted onto it.
        val bmp = when {
            choice.startsWith("folder:") -> {
                val uri = ContentUris.withAppendedId(PHOTOS, folderPhoto(choice) ?: return null)
                fitWallpaper { contentResolver.openInputStream(uri) ?: throw IOException("gone: $uri") }
            }
            choice == UNSPLASH -> {
                val file = onlinePhoto() ?: return null
                fitWallpaper { file.inputStream() }
            }
            else -> {
                val file = File(wallpaperDir(), choice.removePrefix("file:"))
                fitWallpaper { file.inputStream() }
            }
        } ?: return null
        // Same fade as the bundled ones: clear above 28% height, into the background colour by 50%.
        val h = bmp.height.toFloat()
        val base = ground and 0x00FFFFFF
        // Dithered: near black these fades have only a few steps, which show as bands (twice as tall on a 4K panel).
        // Painted once into the bitmap in software, so it costs nothing per frame.
        // Light: an eased, later, lighter fade and no top veil (the top bar is glass now). White at dark's strength
        // turned photos into fog; the stage scrims still fade the bottom into the ground under the rows.
        if (wallpaperFade()) Canvas(bmp).drawRect(0f, 0f, bmp.width.toFloat(), h, Paint().apply {
            isDither = true
            shader = if (dark) LinearGradient(0f, h * 0.28f, 0f, h * 0.5f, base, base or 0xE6000000.toInt(), Shader.TileMode.CLAMP)
            else LinearGradient(0f, h * 0.35f, 0f, h * 0.75f, intArrayOf(base, base or 0x24000000, base or 0x80000000.toInt(), base or 0xB3000000.toInt()),
                floatArrayOf(0f, .3f, .7f, 1f), Shader.TileMode.CLAMP)
        })
        // Photos rarely have the bundled ones' empty sky: a soft veil behind the clock and top-bar icons keeps them readable.
        // Strong over the clock and icons (top ~20%), gone by 30% so the photo still shows above the apps.
        if (dark) Canvas(bmp).drawRect(0f, 0f, bmp.width.toFloat(), h * 0.3f, Paint().apply {
            isDither = true
            shader = LinearGradient(0f, 0f, 0f, h * 0.3f, intArrayOf(base or 0xC0000000.toInt(), base or 0xA0000000.toInt(), base),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        })
        return bmp
    }

    /** Wallpapers page, framed by "Add from phone…" first and, once there are photos, "Remove a photo…" last. */
    private fun pickWallpaper(forDark: Boolean) {
        val row = if (forDark) 3 else 2
        val choices = wallpaperChoices(forDark)
        val own = choices.filter { it.second.startsWith("file:") }
        val current = currentWallpaper(forDark)
        val rows = listOf(page(getString(R.string.add_from_phone)) { uploadWallpaper(forDark) }, page(getString(R.string.choose_from_tv)) { pickFolder(forDark) }) +
            choices.map { (name, choice) -> page(name, if (choice == current) CHOSEN else "") { setWallpaper(forDark, choice); renderSettings(row) } } +
            if (own.isEmpty()) emptyList() else listOf(page(getString(R.string.remove_photo_more)) { removeWallpaper(own, forDark) })
        showPage(getString(if (forDark) R.string.dark_wallpaper_title else R.string.light_wallpaper_title), rows, 2 + choices.indexOfFirst { it.second == current }) {
            renderSettings(row)
        }
    }

    private fun setWallpaper(forDark: Boolean, choice: String) {
        prefs.edit().putString(if (forDark) "wp_dark" else "wp_light", choice)
            .remove(photoKey(forDark)).putLong(photoAtKey(forDark), System.currentTimeMillis()).apply()
        if (forDark == dark) loadWallpaper()
        ui.removeCallbacks(wallpaperTick) // a changing wallpaper starts its clock now, not on the next visit home
        ui.post(wallpaperTick)
    }

    /**
     * The online photo on show, downloaded again when the photo is due to change (photoKey cleared). Offline, the
     * last one stays. Runs on the io thread.
     * shortcut: Lorem Picsum's random Unsplash photos (no key needed, any subject); with an Unsplash API key,
     * api.unsplash.com/photos/random?query=landscape would let it pick a theme.
     */
    private fun onlinePhoto(): File? {
        val file = File(filesDir, "online_wallpaper.jpg")
        if (!prefs.contains(photoKey()) || !file.exists()) try {
            val m = resources.displayMetrics
            val tmp = File(filesDir, "online_wallpaper.part")
            // Random photos can be anything: try a few until one suits the theme (see photoFits). If none does,
            // keep the one on show; with none on show yet, take the last try.
            for (attempt in 1..PHOTO_TRIES) {
                openStream("https://picsum.photos/${m.widthPixels}/${m.heightPixels}").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                val small = BitmapFactory.decodeFile(tmp.path, BitmapFactory.Options().apply { inSampleSize = 8 })
                    ?: throw IOException("not an image") // e.g. a captive-portal page
                val grey = Bitmap.createScaledBitmap(small, 120, 68, true).let { b ->
                    IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                        .map { (Color.red(it) * 299 + Color.green(it) * 587 + Color.blue(it) * 114) / 1000 }.toIntArray()
                        .also { if (b !== small) b.recycle() }
                }
                small.recycle()
                if (photoFits(grey, 120, dark) || (attempt == PHOTO_TRIES && !file.exists())) {
                    tmp.renameTo(file)
                    break
                }
            }
            tmp.delete()
            prefs.edit().putLong(photoKey(), System.currentTimeMillis()).apply()
        } catch (e: Exception) {
            android.util.Log.w("Koolest", "online wallpaper: $e") // keep the last one
        }
        return file.takeIf { it.exists() }
    }

    // ---------- folder wallpapers ----------

    private var afterPhotoAccess: (() -> Unit)? = null // what asked, while Android's permission prompt is up
    private val deck = ArrayDeque<Long>() // photos not shown yet this round; io thread only

    private fun photoKey(forDark: Boolean = dark) = if (forDark) "wp_photo_dark" else "wp_photo_light"
    private fun photoAtKey(forDark: Boolean = dark) = if (forDark) "wp_photo_at_dark" else "wp_photo_at_light"
    private fun photoEvery() = prefs.getInt("wp_every", 30)

    private fun pickPhotoEvery() {
        val rows = PHOTO_EVERY.map { minutes ->
            page(everyName(minutes), if (minutes == photoEvery()) CHOSEN else "") {
                prefs.edit().putInt("wp_every", minutes).apply()
                ui.removeCallbacks(wallpaperTick)
                ui.post(wallpaperTick)
                renderSettings(5)
            }
        }
        showPage(getString(R.string.folder_photo_changes), rows, PHOTO_EVERY.indexOf(photoEvery())) { renderSettings(5) }
    }

    private fun everyName(minutes: Int) = when (minutes) {
        1 -> getString(R.string.every_minute)
        60 -> getString(R.string.every_hour)
        1440 -> getString(R.string.every_day)
        else -> getString(R.string.every_n_min, minutes)
    }

    /** While the home screen shows, a folder wallpaper moves on to its next photo when its time is up. */
    private val wallpaperTick = object : Runnable {
        override fun run() {
            val every = photoEvery() * 60_000L
            if (!currentWallpaper().startsWith("folder:") && currentWallpaper() != UNSPLASH) return
            val wait = prefs.getLong(photoAtKey(), 0) + every - System.currentTimeMillis()
            if (wait <= 0) nextPhoto()
            ui.postDelayed(this, if (wait <= 0) every else wait)
        }
    }

    private fun nextPhoto() {
        prefs.edit().remove(photoKey()).putLong(photoAtKey(), System.currentTimeMillis()).apply()
        loadWallpaper()
    }

    /** The folder's photo on show now, or the next one in this round's shuffle. Runs on the io thread. */
    private fun folderPhoto(choice: String): Long? {
        val ids = folderPhotos(contentResolver, choice)
        val all = ids.toHashSet()
        prefs.getLong(photoKey(), -1).takeIf { it in all }?.let { return it }
        deck.removeAll { it !in all } // deleted, or another folder's
        if (deck.isEmpty()) deck.addAll(ids.shuffled())
        return deck.removeFirstOrNull()?.also { prefs.edit().putLong(photoKey(), it).apply() }
    }

    /** Every folder with photos in it, internal storage and USB drives alike: (bucket id, name, photo count). */
    private fun photoFolders(): List<Triple<String, String, Int>> {
        val found = LinkedHashMap<String, Pair<String, Int>>()
        contentResolver.query(PHOTOS, arrayOf(MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
            null, null, "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} COLLATE NOCASE")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                found[id] = (c.getString(1) ?: getString(R.string.photos)) to (found[id]?.second ?: 0) + 1
            }
        }
        return found.map { (id, v) -> Triple(id, v.first, v.second) }
    }

    private fun pickFolder(forDark: Boolean) = pickFolder({ pickWallpaper(forDark) }) { choice ->
        setWallpaper(forDark, choice)
        renderSettings(if (forDark) 3 else 2)
    }

    /** Folders page for wallpapers and the screensaver; [onPick] gets "folder:<bucket id>:<name>". */
    private fun pickFolder(back: () -> Unit, onPick: (String) -> Unit) {
        if (checkSelfPermission(READ_PHOTOS) != PackageManager.PERMISSION_GRANTED) {
            afterPhotoAccess = { pickFolder(back, onPick) }
            return requestPermissions(arrayOf(READ_PHOTOS), MEDIA_REQUEST)
        }
        val folders = photoFolders()
        if (folders.isEmpty()) {
            return Toast.makeText(this, R.string.no_photos, Toast.LENGTH_LONG).show()
        }
        val rows = folders.map { (id, name, n) ->
            page(name, resources.getQuantityString(R.plurals.n_photos, n, n)) { onPick("folder:$id:$name") }
        }
        showPage(getString(R.string.choose_folder), rows, back = back)
    }

    private fun removeWallpaper(own: List<Pair<String, String>>, forDark: Boolean) {
        showPage(getString(R.string.remove_photo), own.map { (name, choice) ->
            page(name) {
                showPage(getString(R.string.delete_q, name), listOf(
                    page(getString(R.string.cancel)) { removeWallpaper(own, forDark) },
                    page(getString(R.string.delete)) {
                        File(wallpaperDir(), choice.removePrefix("file:")).delete()
                        // A theme showing it falls back to its default.
                        prefs.edit().apply {
                            if (prefs.getString("wp_light", null) == choice) remove("wp_light")
                            if (prefs.getString("wp_dark", null) == choice) remove("wp_dark")
                        }.apply()
                        loadWallpaper()
                        pickWallpaper(forDark)
                    },
                )) { removeWallpaper(own, forDark) }
            }
        }) { pickWallpaper(forDark) }
    }

    private var upload: UploadServer? = null

    /**
     * "Add from phone": a QR code for a page served from this TV. The phone posts a photo, we turn it into a
     * wallpaper and show it at once. The server runs only while this panel is open.
     */
    private fun uploadWallpaper(forDark: Boolean) {
        val ip = lanAddress() ?: return Toast.makeText(this, R.string.need_network, Toast.LENGTH_LONG).show()
        val dir = wallpaperDir() ?: return
        val status = label(getString(R.string.waiting_photo), 14f).apply { gravity = Gravity.CENTER; maxLines = 2 }
        val server = try {
            // 64 random bits: unguessable by others on the Wi-Fi, and only ever scanned, never typed.
            UploadServer(ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }, File(cacheDir, "upload.tmp")) { file ->
                val saved = importWallpaper(file, dir) ?: return@UploadServer null
                ui.post {
                    setWallpaper(forDark, "file:${saved.name}")
                    status.text = getString(R.string.added_photo, saved.nameWithoutExtension)
                }
                saved.nameWithoutExtension
            }
        } catch (e: IOException) {
            return Toast.makeText(this, R.string.upload_failed, Toast.LENGTH_LONG).show()
        }
        upload = server
        val url = "http://$ip:${server.port}/${server.code}"
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(12))
            addView(ImageView(this@MainActivity).apply { setImageBitmap(qrBitmap(url, dp(200))) })
            addView(label(url, 14f).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(4)) })
            addView(label(getString(R.string.scan_hint), 12f).apply {
                gravity = Gravity.CENTER
                alpha = 0.6f
                maxLines = 3
            })
            addView(status.apply { setPadding(0, dp(12), 0, 0) })
        }
        showPage(getString(R.string.add_from_your_phone), listOf(page(getString(R.string.done)) { pickWallpaper(forDark) }), top = box) { pickWallpaper(forDark) }
        pageExit = {
            server.stop()
            if (upload === server) upload = null
        }
    }

    /** The TV's own address on the home network (IPv4: easy to read and type). */
    private fun lanAddress(): String? {
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.map { it.address }
            ?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    /** Black on white with the standard 4-module quiet zone, whole pixels per module so it stays sharp. */
    private fun qrBitmap(text: String, maxPx: Int): Bitmap {
        val m = Qr.encode(text)
        val n = m.size + 8
        val px = maxOf(1, maxPx / n)
        val bmp = Bitmap.createBitmap(n * px, n * px, Bitmap.Config.RGB_565)
        bmp.eraseColor(Color.WHITE)
        val canvas = Canvas(bmp)
        val paint = Paint().apply { color = Color.BLACK }
        for (r in m.indices) for (c in m.indices) if (m[r][c]) {
            canvas.drawRect(((c + 4) * px).toFloat(), ((r + 4) * px).toFloat(), ((c + 5) * px).toFloat(), ((r + 5) * px).toFloat(), paint)
        }
        return bmp
    }

    // ---------- launcher settings panel (top-bar button; the Settings tile is Android's) ----------

    private val settingsScrim by lazy { findViewById<View>(R.id.settingsScrim) }
    private val settingsList by lazy { findViewById<LinearLayout>(R.id.settingsList) }

    /** Opens on the groups, or straight on one setting (by its place in [renderSettings]'s list). */
    private fun openLauncherSettings(focus: Int? = null) {
        showPanel()
        if (focus == null) settingsHome() else renderSettings(focus)
    }

    private fun showPanel() {
        // where it opened from (a second page shown in the open panel, as a match's answer after its waiting page,
        // keeps that: Back still returns to the match)
        if (settingsScrim.visibility != View.VISIBLE || panelFrom == null) panelFrom = currentFocus
        // A floating glass card. On Android 12+ the home screen under it is blurred, so the glass is truly frosted
        // and the screen recedes, as iOS does under a sheet; before that, the dimming alone separates them.
        val frost = Build.VERSION.SDK_INT >= 31
        val panel = findViewById<View>(R.id.settingsPanel)
        panel.background = glass(dp(PANEL_RADIUS), if (dark) (if (frost) 0xA61C1E25 else 0xF21C1E25).toInt() else (if (frost) 0xB8F7F7F8 else 0xF5F7F7F8).toInt())
        findViewById<TextView>(R.id.settingsTitle).setTextColor(fg)
        // One blur on the frame that holds the home screen's layers (and one on All apps): each blurred view is a
        // full-screen offscreen layer composited every frame, and four of them made the TCL drop most frames.
        if (frost) listOf(findViewById<View>(R.id.home), allApps).forEach { it.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(24).toFloat(), dp(24).toFloat(), android.graphics.Shader.TileMode.CLAMP)) }
        // Grows out of the settings button (top end), as iOS menus open from what you pressed; closing stays
        // instant, see closeLauncherSettings.
        if (settingsScrim.visibility != View.VISIBLE) {
            settingsScrim.alpha = 0f
            panel.pivotX = if (rtl) 0f else panel.width.toFloat().takeIf { it > 0 } ?: dp(380).toFloat()
            panel.pivotY = 0f
            panel.scaleX = .9f
            panel.scaleY = .9f
            panel.alpha = 0f
        }
        settingsScrim.visibility = View.VISIBLE
        settingsScrim.animate().alpha(1f).setDuration(240).setInterpolator(EASE_OUT).start()
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380).setInterpolator(EMPH).start()
        homeFocusable(false)
    }

    private fun closeLauncherSettings() {
        pageExit?.invoke()
        pageExit = null
        pageBack = null
        settingsScrim.visibility = View.GONE // instant: a dozen key paths read "visible" as "open"
        if (Build.VERSION.SDK_INT >= 31) listOf(findViewById<View>(R.id.home), allApps).forEach { it.setRenderEffect(null) }
        homeFocusable(allApps.visibility != View.VISIBLE) // the PIN can open over All apps
        // Back where it opened from; if that item was rebuilt meanwhile, the home's first item.
        // (A match card redrawn meanwhile, when the site's team names came in: the new card with the same id.)
        (panelFrom?.takeIf { it.isAttachedToWindow && it.isShown }
            ?: panelFrom?.id?.takeIf { it == R.id.dashMatch1 || it == R.id.dashMatch2 }?.let { findViewById<View>(it) }?.takeIf { it.isShown }
            ?: (if (::dash.isInitialized) dashHome() else null) ?: findViewById(R.id.launcherSettings))?.requestFocus()
        panelFrom = null
    }

    private var panelFrom: View? = null // focus to go back to when the panel closes

    private fun renderSettings(focus: Int) {
        val theme = prefs.getString("theme", "dark")!!
        val sort = prefs.getString("sort", "manual")!!
        val hidden = prefs.getStringSet("hidden_watch", emptySet())!!.size
        val weather = prefs.getString("weather", "off")!!
        val unit = if (weather == "off") prefs.getString("wx_unit", "c")!! else weather
        val cwOff = prefs.getStringSet("cw_off", emptySet())!!.count { pkg -> apps.any { it.pkg == pkg } } // uninstalled ones don't count
        val rowHidden = rowHiddenSet().count { pkg -> apps.any { it.pkg == pkg } }
        val names = rowNames()
        val colour = colourIcons()
        val ssDates = prefs.getString("ss_dates", "g")!!
        val s: (Int) -> String = ::getString
        val rows = listOf<Triple<String, String, () -> Unit>>(
            Triple(s(R.string.rearrange_apps), "") { closeLauncherSettings(); startEdit(grab = null) },
            Triple(s(R.string.theme), s(mapOf("light" to R.string.light, "dark" to R.string.dark, "auto" to R.string.auto)[theme]!!)) {
                prefs.edit().putString("theme", mapOf("light" to "dark", "dark" to "auto", "auto" to "light")[theme])
                    .putInt("reopen_row", 1).apply()
                recreate() // colours are applied once per activity; reopen the panel after
            },
            Triple(s(R.string.light_wallpaper), wallpaperName(currentWallpaper(false))) { pickWallpaper(false) },
            Triple(s(R.string.dark_wallpaper), wallpaperName(currentWallpaper(true))) { pickWallpaper(true) },
            Triple(s(R.string.soften_photos), toggle(wallpaperFade())) {
                prefs.edit().putBoolean("wp_fade", !wallpaperFade()).apply()
                loadWallpaper()
                renderSettings(4)
            },
            Triple(s(R.string.photo_changes), everyName(photoEvery())) { pickPhotoEvery() },
            Triple(s(R.string.app_order), s(if (sort == "manual") R.string.your_order else R.string.most_used)) {
                prefs.edit().putString("sort", if (sort == "manual") "usage" else "manual").apply()
                renderApps()
                renderSettings(6)
            },
            Triple(s(R.string.apps_shown), if (rowHidden == 0) s(R.string.all) else getString(R.string.n_of_m, apps.size - rowHidden, apps.size)) { pickRowApps() },
            Triple(s(R.string.app_names), s(mapOf("focus" to R.string.on_focus, "always" to R.string.always, "never" to R.string.never)[names]!!)) {
                prefs.edit().putString("names", mapOf("focus" to "always", "always" to "never", "never" to "focus")[names]).apply()
                renderApps()
                renderSettings(8)
            },
            Triple(s(R.string.logo_colours), s(if (colour) R.string.colour else R.string.plain)) {
                prefs.edit().putBoolean("colour_icons", !colour).apply()
                renderApps()
                renderSettings(9)
            },
            Triple(s(R.string.hidden_shows), if (hidden == 0) s(R.string.none) else getString(R.string.show_n, hidden)) {
                prefs.edit().remove("hidden_watch").apply()
                rowKeys.clear()
                refreshWatchNext()
                renderSettings(10)
            },
            Triple(s(R.string.row_apps), if (cwOff == 0) s(R.string.all) else resources.getQuantityString(R.plurals.n_off, cwOff, cwOff)) { pickWatchSources() },
            // "weather" is off/c/f as before; "wx_unit" keeps the unit while it's off.
            Triple(s(R.string.weather), toggle(weather != "off")) {
                if (weather == "off") prefs.edit().putString("weather", unit).apply()
                else prefs.edit().putString("wx_unit", weather).putString("weather", "off").apply()
                showWeather()
                ui.removeCallbacks(weatherTick)
                ui.post(weatherTick)
                renderSettings(12)
            },
            Triple(s(R.string.units), if (unit == "f") "°F" else "°C") {
                val next = if (unit == "f") "c" else "f"
                prefs.edit().putString("wx_unit", next).putString("weather", if (weather == "off") "off" else next).apply()
                showWeather()
                renderSettings(13)
            },
            Triple(s(R.string.location), if (manualCity()) prefs.getString("geo_city", null) ?: "" else s(R.string.automatic)) { pickCity() },
            Triple(s(R.string.screensaver), when {
                downloading -> s(R.string.downloading)
                !galleryOn() -> screensaverName()
                else -> photoScreensaver()?.let { wallpaperName(it) } ?: s(R.string.gallery)
            }) { pickScreensaver() },
            Triple(s(R.string.preview), "") { testScreensaver() },
            Triple(s(R.string.when_it_starts), "") { openScreensaverSettings() },
            Triple(s(R.string.home_button), toggle(homeServiceOn())) { toggleHomeButton() },
            Triple(s(R.string.default_home), s(if (isDefaultHome()) R.string.yes else R.string.set)) { makeDefaultHome() },
            Triple(s(R.string.updates), when {
                updating -> s(R.string.updating)
                checking && asked -> s(R.string.checking)
                availableUpdate() != null -> getString(R.string.get_version, availableUpdate())
                else -> getString(R.string.version_latest, myVersion())
            }) { availableUpdate()?.let { installUpdate(it) } ?: checkUpdate(force = true) },
            Triple(s(R.string.pin_lock), toggle(lockOn())) {
                if (!lockOn()) return@Triple setLock()
                prefs.edit().remove("lock_pin").apply()
                renderSettings(LOCK_ROW)
            },
            Triple(s(R.string.menu_apps), railApps().count { pkg -> apps.any { it.pkg == pkg } }.let { resources.getQuantityString(R.plurals.n_apps, it, it) }) { pickRailApps() },
            Triple(s(R.string.rows), rowChoices().count { rowOff(it.second) }.let { if (it == 0) s(R.string.all_on) else resources.getQuantityString(R.plurals.n_off, it, it) }) { pickRows() },
            Triple(s(R.string.keep_home_working), s(if (checkSelfPermission(WRITE_SECURE) == PackageManager.PERMISSION_GRANTED) R.string.done else R.string.set_up)) { adbSetup() },
            Triple(s(R.string.only_launcher), toggle(onlyLauncher())) { toggleOnlyLauncher() },
            // The screensaver's dates: "g" Gregorian, "both" (a tile each), "one" (both in one tile), or "fa" Persian (Shamsi) only.
            Triple(s(R.string.dates), s(mapOf("both" to R.string.both_separate, "one" to R.string.both_one_tile, "fa" to R.string.persian)[ssDates] ?: R.string.gregorian)) {
                prefs.edit().putString("ss_dates", mapOf("g" to "both", "both" to "one", "one" to "fa", "fa" to "g")[ssDates] ?: "g").apply()
                renderSettings(DATES_ROW)
            },
            // Music needs notification access (that's how Android shares what's playing); tapping it sets that up.
            Triple(s(R.string.music), if (!musicAccess(this)) s(R.string.set_up) else toggle(prefs.getBoolean("ss_music", true))) {
                if (!musicAccess(this)) allowMusic(MUSIC_ROW) else prefs.edit().putBoolean("ss_music", !prefs.getBoolean("ss_music", true)).apply()
                renderSettings(MUSIC_ROW)
            },
            Triple(s(R.string.now_playing), if (!musicAccess(this)) s(R.string.set_up) else toggle(homeMusic())) {
                if (!musicAccess(this)) allowMusic(HOME_MUSIC_ROW) else prefs.edit().putBoolean("home_music", !homeMusic()).apply()
                showNowPlaying()
                renderSettings(HOME_MUSIC_ROW)
            },
            Triple(s(R.string.starts_after), minutes(Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 600_000))) { pickTimeout(false) },
            Triple(s(R.string.tv_sleeps_after), minutes(Settings.Secure.getInt(contentResolver, SLEEP_TIMEOUT, -1))) { pickTimeout(true) },
            Triple(s(R.string.top_bar_date), s(mapOf("gh" to R.string.gregorian_hijri, "h" to R.string.hijri, "both" to R.string.both, "fa" to R.string.persian)[barDates()] ?: R.string.gregorian)) {
                prefs.edit().putString("bar_dates", mapOf("gh" to "h", "h" to "g", "g" to "both", "both" to "fa", "fa" to "gh")[barDates()] ?: "gh").apply()
                showDates()
                renderSettings(BAR_DATES_ROW)
            },
            Triple(s(R.string.language), LANGUAGES[appLanguage(this)] ?: s(R.string.tv_language)) { pickLanguage() },
            Triple(s(R.string.remote_buttons), "") { remoteButtons() },
            Triple(s(R.string.shows_per_app), getString(R.string.n_plain, perApp())) {
                prefs.edit().putInt("cw_per_app", PER_APP_CHOICES.let { it[(it.indexOf(perApp()) + 1) % it.size] }).apply()
                refreshWatchNext()
                renderSettings(PER_APP_ROW)
            },
            Triple(s(R.string.smooth_volume), toggle(prefs.getBoolean("smooth_volume", false))) { toggleSmoothVolume() },
            // 36, 37: OUSWIS
            Triple(s(R.string.xtream_account), xtream()?.server?.substringAfter("://") ?: s(R.string.xtream_not_set)) { xtreamPage() },
            Triple(s(R.string.refresh_content), "") {
                refreshOuswis(force = true)
                Toast.makeText(this, R.string.refreshing, Toast.LENGTH_SHORT).show()
                renderSettings(OUSWIS_REFRESH_ROW)
            },
            // 38
            Triple(s(R.string.keys_received), lastKey) { keysPage() },
            // 39: the installed build, as the download links name it (preview-N)
            Triple(s(R.string.installed_build), packageManager.getPackageInfo(packageName, 0).let { "preview-" + it.longVersionCode + " · " + getString(R.string.dash_build, it.versionName, it.longVersionCode.toString()) }) {},
            // 40: the home's gentle movements (drifting background, depth, the featured spot's glow, the weather icon)
            Triple(s(R.string.home_motion), toggle(motionOn)) {
                prefs.edit().putBoolean("home_motion", !motionOn).apply()
                motion?.setOn(motionOn)
                heroShown = ""; dashWeather(); dashPrayer(); dashHero()
                renderSettings(MOTION_ROW)
            },
            // 41: the last presses on a match and what each found
            Triple(s(R.string.match_log), "") { matchLogPage() },
            // 42: what ended the app the last times
            Triple(s(R.string.crash_log), "") { crashLogPage() },
            // 43: the small bar «العشاء بعد ٩ دقائق» in the 10 minutes before each adhan
            Triple(s(R.string.adhan_alert), toggle(adhanAlertOn())) {
                prefs.edit().putBoolean("adhan_alert", !adhanAlertOn()).apply()
                dashPrayer()
                renderSettings(ADHAN_ROW)
            },
            // 44: who carries each competition (the rights change every season)
            Triple(s(R.string.carriers_table), "") { carriersPage() },
        )
        val (name, _, picks) = SETTINGS_GROUPS.first { focus in it.third }
        showPage(s(name), picks.map { rows[it] }, picks.indexOf(focus), back = { settingsHome(SETTINGS_GROUPS.indexOfFirst { it.first == name }) })
    }

    /**
     * Off by default. On some TVs the Home service's key filter costs Volume its key repeats, so holding it moves one
     * step. Turning the filter off fixes that, at a price the warning page spells out before it's turned on.
     */
    private fun toggleSmoothVolume() {
        fun set(on: Boolean) {
            prefs.edit().putBoolean("smooth_volume", on).apply()
            HomeOverride.running?.applyKeyFilter()
            renderSettings(SMOOTH_VOLUME_ROW)
        }
        if (prefs.getBoolean("smooth_volume", false)) return set(false)
        val warn = label(getString(R.string.smooth_volume_warning), 15f).apply {
            maxLines = 12
            setLineSpacing(0f, 1.2f)
            setPaddingRelative(dp(14), dp(8), dp(14), dp(12))
        }
        showPage(getString(R.string.smooth_volume), listOf(
            page(getString(R.string.smooth_volume_keep_off)) { renderSettings(SMOOTH_VOLUME_ROW) },
            page(getString(R.string.smooth_volume_turn_on)) { set(true) },
        ), top = warn) { renderSettings(SMOOTH_VOLUME_ROW) }
    }

    /** "" follows the TV's language. Any change rebuilds the screen in the new one, like the theme. */
    private fun pickLanguage() {
        val now = appLanguage(this)
        // Arabic first, then the TV's language and the others
        val choices = listOf("ar" to LANGUAGES.getValue("ar"), "" to getString(R.string.tv_language)) + LANGUAGES.toList().filter { it.first != "ar" }
        showPage(getString(R.string.language), choices.map { (tag, name) ->
            page(name, if (tag == now) CHOSEN else "") {
                if (tag == now) return@page renderSettings(LANG_ROW)
                prefs.edit().putString("lang", tag).putInt("reopen_row", LANG_ROW).apply()
                recreate()
            }
        }, choices.indexOfFirst { it.first == now }.coerceAtLeast(0)) { renderSettings(LANG_ROW) }
    }

    /** The first settings page: a few groups, each a short list. */
    private fun settingsHome(focus: Int = 0) = showPage(getString(R.string.settings_title), SETTINGS_GROUPS.map { (name, hint, picks) ->
        page(getString(name), getString(hint)) {
            when (picks.first()) {
                REMOTE_ROW -> remoteButtons()
                ABOUT_ROW -> about()
                BG_ROW -> backgroundPage()
                else -> renderSettings(picks.first())
            }
        }
    }, focus, back = null)

    // ---------- the home's background ----------

    private var homeBgView: ImageView? = null
    private val bgTiles = ArrayList<View>()
    private fun homeBgIndex() = prefs.getInt("home_bg", 0).coerceIn(0, HOME_BGS.size - 1)

    /**
     * The 13 backgrounds as small pictures with their names, three to a line; OK on one puts it behind the home at
     * once (read off the main thread) and keeps it. The chosen one wears a gold line and a check under its picture.
     */
    private fun backgroundPage(focus: Int = homeBgIndex()) {
        val names = resources.getStringArray(R.array.bg_names)
        val back = { settingsHome(SETTINGS_GROUPS.indexOfFirst { it.third.first() == BG_ROW }) }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(16)) }
        val tiles = bgTiles.apply { clear() }
        for (line in 0 until (HOME_BGS.size + 2) / 3) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 3) {
                val i = line * 3 + k
                if (i >= HOME_BGS.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)); continue }
                val chosen = i == homeBgIndex()
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    contentDescription = names[i]
                    addView(FrameLayout(context).apply {
                        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0xFF070F24.toInt())
                            if (chosen) setStroke(dp(2), 0xFFE8C26A.toInt()) }
                        clip(this, 8)
                        addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageResource(HOME_BG_THUMBS[i]); setPadding(dp(2), dp(2), dp(2), dp(2)) },
                            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    }, LinearLayout.LayoutParams(MATCH_PARENT, dp(64)))
                    addView(label((if (chosen) "✓ " else "") + names[i], 12f).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(3), 0, 0) },
                        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                    // in focus, the panel slides to show it whole (its picture and its name)
                    glow(this, 10, 1.04f) { f -> if (f) postDelayed({ revealInPanel(this) }, 60) }
                    setOnClickListener {
                        prefs.edit().putInt("home_bg", i).apply()
                        android.util.Log.i("OUSWIS", "home bg: $i ${names[i]}")
                        val view = homeBgView
                        io.execute {
                            val d = try { resources.getDrawable(HOME_BGS[i], theme) } catch (e: Exception) { null }
                            ui.post { if (d != null) view?.setImageDrawable(d) }
                        }
                        backgroundPage(i)
                    }
                }.also { tiles += it }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            grid.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        showPage(getString(R.string.bg_title), emptyList(), top = grid, back = back)
        tiles.getOrNull(focus)?.let { t -> t.requestFocus(); t.postDelayed({ revealInPanel(t) }, 150) }
    }

    /** Scrolls the settings panel so [v] (inside its list) shows whole, with a little room round it. */
    private fun revealInPanel(v: View) {
        val sv = settingsList.parent as? android.widget.ScrollView ?: return
        if (!v.isAttachedToWindow || sv.height == 0) return
        var y = 0
        var p: View = v
        while (p !== settingsList) { y += p.top; p = p.parent as? View ?: return }
        val top = y - dp(6)
        val bottom = y + v.height + dp(12)
        val to = when {
            bottom > sv.scrollY + sv.height -> bottom - sv.height
            top < sv.scrollY -> maxOf(0, top)
            else -> sv.scrollY
        }
        if (to != sv.scrollY) sv.smoothScrollTo(0, to)
        val whole = y >= to && y + v.height <= to + sv.height
        android.util.Log.i("OUSWIS", "panel shows ${v.contentDescription}: ${if (whole) "whole" else "cut"} (${y}-${y + v.height} in $to-${to + sv.height})")
    }

    // ---------- about ----------

    /** Who makes Koolest, its version and licence, and QR codes to support it or find it (a TV can't open links). */
    private fun about(focus: Int = 0) {
        val back = { settingsHome(SETTINGS_GROUPS.indexOfFirst { it.third.first() == ABOUT_ROW }) }
        fun qr(title: Int, vararg links: Pair<String, String>, at: Int) = { qrPage(getString(title), links.toList()) { about(at) } }
        showPage(getString(R.string.about), listOf(
            page(getString(R.string.version), myVersion()) {},
            page(getString(R.string.made_by), "OUSWIS · Koolest (Parsa Kamalipour) · Plume (aradhyas8)") {},
            page(getString(R.string.whats_new)) { whatsNew { about(2) } },
            page(getString(R.string.support_koolest), getString(R.string.scan_with_phone),
                qr(R.string.support_koolest, "Koolest TV Launcher" to UPSTREAM_URL, at = 3)),
            page(getString(R.string.website), SITE_URL.removePrefix("https://"), qr(R.string.website, "" to SITE_URL, at = 4)),
            page(getString(R.string.source_code), "GitHub", qr(R.string.source_code, "" to "https://github.com/$REPO", at = 5)),
            page(getString(R.string.license), "GPL-3.0") {},
        ), focus, back = back)
    }

    /** QR codes side by side, each with its caption (if any) and address under it. */
    private fun qrPage(title: String, links: List<Pair<String, String>>, back: () -> Unit) {
        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
            links.forEach { (name, url) ->
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(12), 0, dp(12), 0)
                    addView(ImageView(this@MainActivity).apply { setImageBitmap(qrBitmap(url, dp(if (links.size > 1) 150 else 200))) })
                    if (name.isNotEmpty()) addView(label(name, 14f).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
                    addView(label(url.removePrefix("https://"), 12f).apply { gravity = Gravity.CENTER; alpha = 0.6f; maxLines = 2; setPadding(0, dp(4), 0, 0) })
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) // equal columns, so a long address can't squeeze its neighbour
            }
        }
        showPage(title, listOf(page(getString(R.string.done), action = back)), top = box, back = back)
    }

    /** This version's notes, bundled and translated. [back] null: shown on its own after an update, so Done or Back marks them read and closes the panel. */
    private fun whatsNew(back: (() -> Unit)?) {
        val close = back ?: { prefs.edit().putString("seen_version", myVersion()).apply(); closeLauncherSettings() }
        val notes = label(getString(R.string.whats_new_notes), 14f).apply {
            maxLines = 30
            setLineSpacing(0f, 1.25f)
            setPadding(dp(8), dp(4), dp(8), dp(12))
        }
        showPage(getString(R.string.whats_new_in, myVersion()), listOf(page(getString(R.string.done), action = close)), top = notes, back = close)
    }

    /** After an update (not a fresh install), What's new opens until it's closed with Done or Back (Home closing it doesn't count). */
    private fun whatsNewOnce() {
        val ver = myVersion()
        val seen = prefs.getString("seen_version", null)
        if (seen == ver) return
        val updated = seen != null || prefs.getBoolean("setup_shown", false) || homeServiceOn() // users from before this key
        // OUSWIS: never opened by itself. On the OUSWIS home it took the focus into the settings panel at start, so
        // the remote seemed dead; the notes stay under Settings → About → What's new.
        if (updated) android.util.Log.i("OUSWIS", "updated to $ver")
        prefs.edit().putString("seen_version", ver).apply()
    }

    // Pages inside the settings panel (wallpaper list, app toggles…) instead of system dialogs, so they
    // match Koolest's look. Back goes up one page; from the main list it closes the panel.

    private var pageBack: (() -> Unit)? = null
    private var pageExit: (() -> Unit)? = null // cleanup when the page goes away (stops the upload server)

    private fun page(title: String, value: String = "", action: () -> Unit) = Triple(title, value, action)

    private fun showPage(title: String, rows: List<Triple<String, String, () -> Unit>>, focus: Int = 0, top: View? = null, back: (() -> Unit)?) {
        if (title != matchWaitTitle) matchWait++ // another page: the match's waiting page is gone, its timer with it
        pageExit?.invoke()
        pageExit = null
        pageBack = back
        findViewById<TextView>(R.id.settingsTitle).text = title
        settingsList.removeAllViews()
        top?.let { settingsList.addView(it) }
        val first = settingsList.childCount
        rows.forEach { (name, value, action) ->
            settingsList.addView(settingsRow(name, value, action), LinearLayout.LayoutParams(MATCH_PARENT, dp(44)).apply {
                topMargin = dp(4)
            })
        }
        // Keep focus inside the panel: Up from the first row and Down from the last go nowhere.
        (settingsList.parent as View).scrollTo(0, 0)
        if (rows.isEmpty()) return // a page that's all [top], like the PIN boxes, focuses itself
        settingsList.getChildAt(first).let { it.nextFocusUpId = it.id }
        settingsList.getChildAt(first + rows.size - 1).let { it.nextFocusDownId = it.id }
        settingsList.getChildAt(first + focus.coerceIn(0, rows.size - 1)).requestFocus()
    }

    // ---------- menu apps ----------
    // The apps pinned to the menu, between Home and All apps: rearrange, remove, add.

    private fun pickRailApps(focus: Int = 0) {
        val pinned = railApps().filter { pkg -> apps.any { it.pkg == pkg } } // uninstalled ones drop out
        showPage(getString(R.string.menu_apps), pinned.mapIndexed { i, pkg ->
            page(apps.first { it.pkg == pkg }.label, getString(R.string.move_or_remove)) { railAppPage(pinned, i) }
        } + page(getString(R.string.add_an_app)) { addRailApp(pinned) }, focus, back = { renderSettings(MENU_APPS_ROW) })
    }

    private fun railAppPage(pinned: List<String>, i: Int) {
        fun moved(to: Int) = pinned.toMutableList().apply { add(to, removeAt(i)) }
        showPage(apps.first { it.pkg == pinned[i] }.label, listOfNotNull(
            if (i == 0) null else page(getString(R.string.move_up)) { saveRailApps(moved(i - 1)); pickRailApps(i - 1) },
            if (i == pinned.lastIndex) null else page(getString(R.string.move_down)) { saveRailApps(moved(i + 1)); pickRailApps(i + 1) },
            page(getString(R.string.remove_from_menu)) { saveRailApps(pinned - pinned[i]); pickRailApps(minOf(i, pinned.size - 2).coerceAtLeast(0)) },
        ), back = { pickRailApps(i) })
    }

    private fun addRailApp(pinned: List<String>) {
        val choices = apps.filter { it.pkg !in pinned }.sortedBy { it.label.lowercase() }
        showPage(getString(R.string.add_to_menu), choices.map { a ->
            page(a.label) { saveRailApps(pinned + a.pkg); pickRailApps(pinned.size) }
        }, back = { pickRailApps(pinned.size) })
    }

    // ---------- layout lock ----------
    // A PIN in front of Koolest settings, the top bar's Wi-Fi and Android settings, and everything that changes
    // the home screen; apps still open as usual. It keeps the layout safe from small hands, it doesn't keep apps
    // from kids: voice search and the remote's own Settings button get past it, so it's called a layout lock,
    // not parental controls.

    private fun lockOn() = prefs.contains("lock_pin")

    private var unlockedUntil = 0L // one PIN covers a few minutes of changes, until the home screen is left
    private var pinFails = 0
    private var pinWaitUntil = 0L // ponytail: in memory, so restarting Koolest resets the wait; fine for kids at a remote
    private var pinBox: View? = null

    private fun locked() = lockOn() && SystemClock.elapsedRealtime() > unlockedUntil

    /** Runs [then] at once when unlocked, otherwise after the right PIN. */
    private fun unlock(then: () -> Unit) {
        if (!locked()) return then()
        showPanel()
        pinPage(getString(R.string.enter_pin), back = null) { pin ->
            val now = SystemClock.elapsedRealtime()
            if (now < pinWaitUntil) return@pinPage getString(R.string.too_many_tries, (pinWaitUntil - now) / 1000 + 1)
            if (!pinMatches(prefs.getString("lock_pin", null)!!, pin)) {
                if (++pinFails < PIN_TRIES) return@pinPage getString(R.string.wrong_pin)
                pinFails = 0
                pinWaitUntil = now + 30_000L
                return@pinPage getString(R.string.too_many_tries, 30)
            }
            pinFails = 0
            unlockedUntil = now + UNLOCKED_MS
            closeLauncherSettings()
            then()
            null
        }
    }

    private fun setLock(): Unit = pinPage(getString(R.string.choose_pin), { renderSettings(LOCK_ROW) }) { first ->
        pinPage(getString(R.string.enter_again), { renderSettings(LOCK_ROW) }) { again ->
            if (again != first) {
                Toast.makeText(this, R.string.pins_mismatch, Toast.LENGTH_LONG).show()
                setLock()
                return@pinPage null
            }
            prefs.edit().putString("lock_pin", hashPin(first)).apply()
            unlockedUntil = SystemClock.elapsedRealtime() + UNLOCKED_MS // no PIN straight away for the one who set it
            renderSettings(LOCK_ROW)
            Toast.makeText(this, R.string.layout_locked, Toast.LENGTH_LONG).show()
            null
        }
        null
    }

    /**
     * Four digit boxes: ▲ ▼ change a digit, ◀ ▶ move between boxes, number keys type, OK enters.
     * [done] gets the PIN and returns null when it's accepted, or a message to show before trying again.
     */
    private fun pinPage(title: String, back: (() -> Unit)?, done: (String) -> String?) {
        val digits = arrayOfNulls<Int>(4)
        var at = 0
        val boxes = List(4) { label("", 24f).apply { gravity = Gravity.CENTER } }
        val status = label("", 13f).apply { gravity = Gravity.CENTER; alpha = 0.6f }
        val row = LinearLayout(this).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER
            isFocusable = true
            layoutDirection = View.LAYOUT_DIRECTION_LTR // a PIN reads left to right in Persian too, and ◀ ▶ move that way
            boxes.forEach { addView(it, LinearLayout.LayoutParams(dp(48), dp(56)).apply { marginStart = dp(6); marginEnd = dp(6) }) }
        }
        fun draw() = boxes.forEachIndexed { i, b ->
            // Only the box being changed shows its digit.
            b.text = if (digits[i] == null) "" else if (i == at) digits[i].toString() else "•"
            b.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (dark) 0xFF161922.toInt() else Color.WHITE)
                if (i == at) setStroke(dp(2), ACCENT)
            }
        }
        fun submit() {
            val error = done(digits.joinToString("")) ?: return
            digits.fill(null)
            at = 0
            draw()
            status.text = error
            ObjectAnimator.ofFloat(row, View.TRANSLATION_X, 0f, -dp(12).toFloat(), dp(12).toFloat(), -dp(8).toFloat(), dp(8).toFloat(), 0f).setDuration(300).start()
        }
        row.setOnKeyListener { _, code, e ->
            val digit = when (code) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
                else -> null
            }
            if (digit == null && code !in PIN_KEYS) return@setOnKeyListener false // Back still leaves
            if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener true
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> digits[at] = ((digits[at] ?: 0) + 1) % 10
                KeyEvent.KEYCODE_DPAD_DOWN -> digits[at] = ((digits[at] ?: 0) + 9) % 10
                KeyEvent.KEYCODE_DPAD_LEFT -> at = maxOf(0, at - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (digits[at] != null) at = minOf(3, at + 1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (digits.all { it != null }) return@setOnKeyListener true.also { submit() }
                    else if (digits[at] != null) at = minOf(3, at + 1)
                else -> {
                    digits[at] = digit
                    if (at == 3) return@setOnKeyListener true.also { draw(); submit() }
                    at++
                }
            }
            draw()
            true
        }
        draw()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(8))
            addView(row)
            addView(status.apply { setPadding(0, dp(12), 0, 0) })
            addView(label(getString(R.string.pin_keys_hint), 12f).apply {
                maxLines = 2
                gravity = Gravity.CENTER
                alpha = 0.6f
                setPadding(0, dp(8), 0, 0)
            })
            if (lockOn()) addView(label(getString(R.string.pin_forgot), 12f).apply {
                gravity = Gravity.CENTER
                alpha = 0.6f
                maxLines = 3
                setPadding(0, dp(24), 0, 0)
            })
        }
        showPage(title, emptyList(), top = box, back = back)
        pinBox = row
        row.requestFocus()
    }

    private fun settingsRow(title: String, value: String, action: () -> Unit): View {
        // Concentric with the panel: its radius less the padding round the rows.
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0)).apply { cornerRadius = dp(PANEL_RADIUS - PANEL_PAD).toFloat() }
        return LinearLayout(this).apply {
            id = View.generateViewId()
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            background = bg
            isFocusable = true
            isClickable = true
            val icon = settingIcons[title]?.let { getDrawable(it)!!.mutate() }
            val app = if (icon == null) apps.firstOrNull { it.label == title } else null
            val img = (icon ?: app?.let { railIcon(it).constantState?.newDrawable(resources) })?.let { d ->
                ImageView(context).apply {
                    setImageDrawable(d)
                    if (icon != null) setColorFilter(fg) else {
                        outlineProvider = object : android.view.ViewOutlineProvider() { // an app's icon, softly rounded like the menu's
                            override fun getOutline(view: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, view.width, view.height, view.width * 0.28f)
                        }
                        clipToOutline = true
                    }
                }
            }
            img?.let { addView(it, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }) }
            // To the row's start edge whatever the text's own direction: an English app name in a Persian list too.
            addView(label(title, 14f).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_START },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (value == TOGGLE_ON || value == TOGGLE_OFF) addView(switch(value == TOGGLE_ON), LinearLayout.LayoutParams(dp(36), dp(20)))
            else addView(label(value, 13f).apply { alpha = 0.6f }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(8) // a long title truncates rather than running into its value
            })
            setOnClickListener { action() }
            setOnFocusChangeListener { _, focused ->
                bg.colors = if (focused) cardLit else intArrayOf(0, 0)
                for (i in 0 until childCount) (getChildAt(i) as? TextView)?.setTextColor(if (focused) focusInk else fg)
                if (settingIcons[title] != null) (getChildAt(0) as? ImageView)?.setColorFilter(if (focused) focusInk else fg)
            }
        }
    }

    /** [SETTING_ICONS] by the names as shown, in this language. */
    private val settingIcons by lazy { SETTING_ICONS.mapKeys { getString(it.key) } }

    private fun toggle(on: Boolean) = if (on) TOGGLE_ON else TOGGLE_OFF

    /** On/off switch: accent track with a white knob right when on, outlined and left when off. */
    private fun switch(on: Boolean) = FrameLayout(this).apply {
        val faint = 0xFF8A8C92.toInt() // mid grey: reads on the row at rest and on its focus fill, in both themes
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            if (on) setColor(ACCENT) else setStroke(dp(2), faint)
        }
        addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (on) Color.WHITE else faint)
            }
        }, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER_VERTICAL or if (on) Gravity.END else Gravity.START).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        })
    }

    private fun showNet(caps: NetworkCapabilities?) {
        lastNet = caps
        val ethernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        wifi.setImageResource(if (ethernet) R.drawable.ic_ethernet else R.drawable.rail_wifi)
        // Dim only the icon: the focus pill is the background and should stay full strength.
        wifi.imageAlpha = if (caps == null) 90 else 255
        if (::dash.isInitialized) dash.findViewWithTag<ImageView>("dashNet")?.let {
            it.setImageResource(if (ethernet) R.drawable.ic_ethernet else R.drawable.rail_wifi)
            val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            it.imageAlpha = if (online) 255 else 80
            it.foreground = if (online) null else GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), 0xCCFF5A6E.toInt()) }
        }
    }
    private var lastNet: NetworkCapabilities? = null

    private fun openSettings(action: String, data: Uri? = null) {
        if (!tryStart(Intent(action, data)) && !tryStart(Intent(Settings.ACTION_SETTINGS))) {
            Toast.makeText(this, R.string.no_settings_page, Toast.LENGTH_LONG).show()
        }
    }

    /** False where the TV has nothing for [intent]: brands leave out settings pages, apps get uninstalled. */
    private fun tryStart(intent: Intent, options: Bundle? = null) = try {
        startActivity(intent, options)
        true
    } catch (e: Exception) {
        false
    }

    // ---------- apps row ----------

    /** Labels and icons come from each app's resources, ~200 ms on this TV: done off the UI thread. */
    private fun refreshApps() {
        appsDirty = false
        io.execute {
            val list = try {
                loadApps()
            } catch (e: Exception) {
                return@execute
            }
            ui.post {
                apps = list
                APPS = list
                renderApps()
            }
        }
    }

    /**
     * TV apps, then phone apps installed on the TV (Android TV's own launcher leaves those out, so on boxes that
     * run them they'd be unreachable). An app with both is listed once, as its TV self.
     */
    private fun loadApps(): List<App> {
        val pm = packageManager
        val ownLanguage = appLanguage(this).isEmpty()
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { cat -> pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0).map { cat to it.activityInfo } }
            .filter { (_, a) -> a.packageName != packageName && a.packageName !in SETTINGS_APPS }
            .distinctBy { (_, a) -> a.packageName }
            .map { (cat, a) ->
                App(
                    a.packageName,
                    ((if (ownLanguage) null else labelIn(a)) ?: a.loadLabel(pm)).toString(),
                    Intent(Intent.ACTION_MAIN).addCategory(cat)
                        .setComponent(ComponentName(a.packageName, a.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    a.loadIcon(pm),
                    a.loadBanner(pm),
                )
            } + consoleInputs()
    }

    /**
     * An app's name in Koolest's language, set apart from the TV's: Android looks names up in the TV's language.
     * Null when the app gives no translatable name.
     */
    private fun labelIn(a: ActivityInfo): CharSequence? {
        val res = if (a.nonLocalizedLabel != null) 0 else if (a.labelRes != 0) a.labelRes else a.applicationInfo.labelRes
        if (res == 0) return null
        return try {
            createPackageContext(a.packageName, 0).createConfigurationContext(resources.configuration).getText(res)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Devices on HDMI that name themselves over CEC (the PS5 shows up as "PlayStation 5"), as app tiles.
     * Opening one switches the TV to that HDMI input, which also wakes the device over CEC.
     */
    private fun consoleInputs(): List<App> = try {
        val hdmi = getSystemService(TvInputManager::class.java).tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
        val devices = hdmi.filter { it.parentId != null }
        // A port with a named device on it shows as that device; an empty or unnamed port still gets a tile ("HDMI 2").
        (devices + hdmi.filter { port -> port.parentId == null && devices.none { it.parentId == port.id } })
            .map { input ->
                val name = input.loadLabel(this).toString()
                // A name given in the TV's input settings wins. The TV's own port names ("HDMI 2") get this language's
                // digits; a device's own name ("PlayStation 5") stays as it is.
                val custom = input.loadCustomLabel(this)?.toString()?.takeIf { it.isNotBlank() }
                val label = custom ?: if (input.parentId == null) name.replace(Regex("\\d+")) { digits(it.value) } else name
                val port = input.parentId ?: input.id
                App(
                    HDMI + port,
                    label,
                    Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(port))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    getDrawable(deviceLogo(custom ?: name).res)!!,
                )
            }
            .distinctBy { it.pkg }
    } catch (e: Exception) {
        android.util.Log.w("Koolest", "HDMI inputs failed", e) // a bad mark once hid every console
        emptyList()
    }

    // After the TV turns on, a console often shows first as a bare port ("HDMI 3") and gets its name over CEC
    // ("PlayStation 5") seconds later: that arrives as an update, not as a new input.
    private val inputCallback = object : TvInputManager.TvInputCallback() {
        override fun onInputAdded(id: String) = inputsChanged()
        override fun onInputRemoved(id: String) = inputsChanged()
        override fun onInputUpdated(id: String) = inputsChanged()
        override fun onTvInputInfoUpdated(info: TvInputInfo) = inputsChanged()
    }

    private val inputRefresh = Runnable { refreshApps() }

    /** Several of these come at once while the TV settles; rebuild once they stop. */
    private fun inputsChanged() {
        ui.removeCallbacks(inputRefresh)
        ui.postDelayed(inputRefresh, 600)
    }

    /** The HDMI inputs and the names they go by, to notice a console being recognised. */
    private fun inputNames() = try {
        getSystemService(TvInputManager::class.java).tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
            .joinToString("|") { "${it.id}=${it.loadLabel(this)}" }
    } catch (e: Exception) {
        ""
    }

    // shortcut: also checked every 15 s while home is on screen, as some TVs (TCL) don't report a name arriving.
    private var lastInputNames: String? = null
    private val inputPoll = object : Runnable {
        override fun run() {
            val now = inputNames()
            if (lastInputNames != null && now != lastInputNames) inputsChanged()
            lastInputNames = now
            ui.postDelayed(this, 15_000L)
        }
    }

    private fun sortedApps(): List<App> {
        // Streaming apps first by default, then alphabetical; manual order or usage overrides.
        val byDefault = compareBy<App> { DEFAULT_ORDER.indexOf(it.pkg).let { i -> if (i < 0) Int.MAX_VALUE else i } }
            .thenBy { it.label.lowercase() }
        if (prefs.getString("sort", "manual") == "usage") {
            return apps.sortedWith(compareByDescending<App> { prefs.getInt("n_" + it.pkg, 0) }.then(byDefault))
        }
        val order = prefs.getString("order", "")!!.split(',')
        // A console not yet placed by hand goes first, so it's visible without scrolling.
        return apps.sortedWith(compareBy<App> {
            order.indexOf(it.pkg).let { i -> if (i >= 0) i else if (it.pkg.startsWith(HDMI)) -1 else Int.MAX_VALUE }
        }.then(byDefault))
    }

    /**
     * Every app, logo only, on the same 8-column grid as the Continue Watching cards (one card = two
     * tiles), so 8 show at once and the row scrolls for the rest. All apps and Settings are in the top bar.
     */
    private fun renderApps() {
        if (::dash.isInitialized) dashDock()
        val focusedTag = currentFocus?.tag
        // Rebuilds can happen in the background (an app or HDMI device added); only take focus if a tile row had it.
        // Or if nothing's been pressed yet: Android's default focus (a top button) isn't where the screen opens.
        val takeFocus = currentFocus == null || currentFocus?.parent === appRow || currentFocus?.parent === consoleRow ||
            !navigated && settingsScrim.visibility != View.VISIBLE && allApps.visibility != View.VISIBLE
        buildRail() // its pinned apps may have just loaded or changed
        val gap = dp(ITEM_GAP) // as cards: tiles are card-sized, so app rows line up with card rows
        val shown = sortedApps().filter { it.pkg !in rowHiddenSet() }
        val off = rowsOff()
        for ((row, list) in listOf(
            consoleRow to shown.filter { it.pkg.startsWith(HDMI) && "consoles" !in off },
            appRow to shown.filter { !it.pkg.startsWith(HDMI) && "apps" !in off },
        )) {
            row.removeAllViews()
            list.forEachIndexed { i, a ->
                row.addView(appTile(a, dp(200), labeled = rowNames() == "always").apply { id = View.generateViewId() },
                    LinearLayout.LayoutParams(dp(200), WRAP_CONTENT).apply { if (i > 0) marginStart = gap })
            }
            rowOf(row)!!.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        }
        if (takeFocus) (kids(consoleRow).plus(kids(appRow)).firstOrNull { it.tag == focusedTag } ?: firstRowEntry())?.requestFocus()
        if (!prefs.getBoolean("tip_move", false)) {
            prefs.edit().putBoolean("tip_move", true).apply()
            Toast.makeText(this, R.string.tip_move, Toast.LENGTH_LONG).show()
        }
    }

    /** App names: "focus" (the shelf names the focused app), "always" (under every tile too) or "never". */
    private fun rowNames() = prefs.getString("names", "focus")!!

    /** Each app's own shipped icon instead of the mono mark, in the row and All apps. */
    private fun colourIcons() = prefs.getBoolean("colour_icons", false)

    /** The home row shows marks only by default (see rowNames); the All apps grid always labels them. */
    private fun appTile(a: App, width: Int, labeled: Boolean = true): View {
        val logo = LOGOS[a.pkg]
        val custom = customIcon(a.pkg)
        val name = a.label.takeIf { labeled }
        // Colour mode keeps the same marks, tinted with the brand colour (or the colour the app's icon is mostly).
        val colour = colourIcons()
        val inset = width * 2 / 9 // a wordmark fills the middle of the tile's width
        val t = when {
            custom != null -> tile(name, custom, false, a.pkg, width) { launch(a) }
            // Consoles: the mark on the brand's colour (PS5 white, PlayStation blue, Xbox green), the way Apple TV tiles look.
            a.pkg.startsWith(HDMI) -> deviceLogo(a.label).let { d ->
                tile(name.takeIf { !d.wordmark }, a.icon, true, a.pkg, width, wordmarkInset = if (d.wordmark) inset else null,
                    tint = d.ink.takeIf { d.colour != null }, fill = d.colour) { launch(a) }
            }
            a.banner != null -> tile(name, a.icon, false, a.pkg, width, banner = a.banner) { launch(a) }
            logo != null -> tile(name.takeIf { !logo.second }, getDrawable(logo.first)!!, true, a.pkg, width,
                wordmarkInset = if (!logo.second) null else inset,
                tint = BRAND_COLOURS[a.pkg]?.takeIf { colour }) { launch(a) }
            else -> cachedGlyph(a)?.let { tile(name, it, true, a.pkg, width, tint = if (colour) cachedAccent(a) else null) { launch(a) } }
                ?: if (colour) tile(name, a.icon.constantState?.newDrawable(resources) ?: a.icon, false, a.pkg, width) { launch(a) }
                // A copy: greying the shared icon itself would keep it grey after switching to colour.
                else tile(name, (a.icon.constantState?.newDrawable(resources) ?: a.icon).mutate().apply { colorFilter = GREYSCALE }, false, a.pkg, width) { launch(a) }
        }
        t.contentDescription = a.label
        return t
    }
    /**
     * An app tile the Apple TV way: a rounded 16:9 picture, card-sized. Apps show their own TV banner; without
     * one, the mark sits centred on a plain tile, or on [fill] (a console's brand colour). A hairline rim of
     * light (tvOS's glass edge); focus lifts it like a card. The name, when shown, sits underneath.
     */
    private fun tile(label: String?, icon: Drawable, mono: Boolean, tag: String, width: Int, wordmarkInset: Int? = null, tint: Int? = null,
                     banner: Drawable? = null, fill: Int? = null, onClick: () -> Unit): View {
        val radius = dp(8).toFloat()
        val img = ImageView(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(fill ?: if (dark) 0xFF20242F.toInt() else 0xFFE5E2DC.toInt())
            }
            clipToOutline = true
            if (banner != null) {
                setImageDrawable(banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
            } else {
                setImageDrawable(icon.mutate())
                if (mono) setColorFilter(tint ?: fg)
                // Icons share one height. Wordmarks sit in a square viewport, so fit them by width instead
                // (crop the empty top and bottom) or they shrink to a sliver.
                if (wordmarkInset != null) {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setPadding(wordmarkInset, 0, wordmarkInset, 0)
                } else {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    // A console's symbol-over-model mark sits in a square with room round it: give it more of the tile.
                    val pad = if (fill != null) width / 14 else width / 7
                    setPadding(0, pad, 0, pad)
                }
            }
            foreground = GradientDrawable().apply {
                cornerRadius = radius
                setStroke(dp(1), if (dark) 0x2EFFFFFF else 0x1A000000)
            }
        }
        val frame = FrameLayout(this).apply { addView(img, MATCH_PARENT, MATCH_PARENT) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(frame, LinearLayout.LayoutParams(width, width * 9 / 16))
        }
        val text = label?.let {
            label(it, 13f).apply {
                gravity = Gravity.CENTER
                alpha = 0.72f
                setPadding(dp(4), dp(14), dp(4), 0)
                col.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        }
        // The column takes focus (row code knows tiles by it); the picture lifts, the name brightens.
        val lift = cardFocus(frame, radius)
        style(col, 0, card = false, lift = 1f, bare = true) { focused ->
            lift(focused)
            text?.animate()?.alpha(if (focused) 1f else 0.72f)?.setDuration(180)?.start()
        }
        col.tag = tag
        col.setOnClickListener { onClick() }
        return col
    }

    /**
     * The card focus look on [frame], for its own or a parent's focus: scale, a 4 px white ring 6 px outside it
     * (drawn past its bounds, nothing up the tree clips) and a lift shadow.
     */
    private fun cardFocus(frame: FrameLayout, radius: Float, lift: Float = FOCUS_LIFT): (Boolean) -> Unit {
        frame.clipChildren = false
        frame.outlineProvider = object : android.view.ViewOutlineProvider() { // for the lift shadow
            override fun getOutline(view: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, view.width, view.height, radius)
        }
        if (Build.VERSION.SDK_INT >= 28) {
            frame.outlineSpotShadowColor = if (dark) Color.BLACK else 0x40000000
            frame.outlineAmbientShadowColor = if (dark) Color.BLACK else 0x26000000
        }
        val ring = GradientDrawable().apply {
            cornerRadius = radius + dp(3)
            setStroke(dp(2), focusFill)
            alpha = 0
        }
        val sheen = Sheen(radius)
        frame.foreground = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.InsetDrawable(ring, -dp(5)), sheen))
        val sweep = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 120 // once the lift is under way
            duration = 700
            interpolator = PathInterpolator(.45f, 0f, .3f, 1f) // even in and out: no long crawl at the end
            addUpdateListener { sheen.progress = it.animatedValue as Float }
        }
        return { focused ->
            ring.alpha = if (focused) 255 else 0
            sweep.cancel()
            sheen.progress = 0f
            if (focused && android.animation.ValueAnimator.areAnimatorsEnabled()) sweep.start() // not with animations off (reduced motion)
            frame.animate().scaleX(if (focused) lift else 1f).scaleY(if (focused) lift else 1f)
                .translationZ(if (focused) dp(18).toFloat() else 0f).setDuration(220).setInterpolator(EASE_OUT).start()
        }
    }

    /**
     * A mono mark from an adaptive icon's foreground layer (its symbol, without the coloured backplate),
     * cropped to the safe zone. Brightness becomes opacity: the light symbol becomes the mark, and dark
     * details in it (a note inside a circle) become holes, so the mono tint keeps them. Null for old
     * single-layer icons and for photo-like layers that fill the square, which keep the greyscale look.
     */
    private fun glyph(icon: Drawable): Bitmap? {
        val fg = (icon as? AdaptiveIconDrawable)?.foreground ?: return null
        val size = dp(96) // large, so a small symbol is still sharp after trimming and scaling up
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        // Layers are 108dp with the symbol inside the middle 72dp; drawing at 1.5x crops to that.
        fg.setBounds(-size / 4, -size / 4, size * 5 / 4, size * 5 / 4)
        fg.draw(Canvas(bmp))
        val px = IntArray(size * size)
        bmp.getPixels(px, 0, size, 0, 0, size, size)
        if (px.count { Color.alpha(it) > 200 } > px.size * 0.7) return null // a picture, not a symbol
        val alpha = FloatArray(px.size) { i ->
            val c = px[i]
            Color.alpha(c) * (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
        }
        val peak = alpha.max().takeIf { it > 0f } ?: return null
        // Stretch so the brightest part is fully opaque: an orange symbol shouldn't look dimmer than a white one.
        for (i in px.indices) px[i] = Color.argb((alpha[i] * 255f / peak).toInt().coerceAtMost(255), 255, 255, 255)
        bmp.setPixels(px, 0, size, 0, 0, size, size)
        // Trim to the visible mark (as a square, centred), so small symbols fill the tile like the logos do.
        val on = px.indices.filter { Color.alpha(px[it]) > 40 }.ifEmpty { return null }
        val l = on.minOf { it % size }; val r = on.maxOf { it % size }
        val t = on.minOf { it / size }; val b = on.maxOf { it / size }
        val side = maxOf(r - l, b - t) + 1
        val x = ((l + r + 1 - side) / 2).coerceIn(0, size - side)
        val y = ((t + b + 1 - side) / 2).coerceIn(0, size - side)
        return Bitmap.createBitmap(bmp, x, y, side, side)
    }

    /** glyph() walks every pixel, too slow to redo on each row rebuild; kept per app until the app changes. */
    private fun cachedGlyph(a: App): Drawable? {
        val bmp = if (a.pkg in GLYPHS) GLYPHS[a.pkg] else glyph(a.icon).also { GLYPHS[a.pkg] = it }
        return bmp?.let { BitmapDrawable(resources, it) }
    }

    /**
     * The colour an icon is mostly, for tinting its mark: the biggest hue among its vivid pixels (backplate
     * included, which is where most apps keep their colour). Null if it's all greys, or too close to the
     * card colour to read on it; the mark then stays the theme's mono colour.
     */
    private fun accent(icon: Drawable): Int? {
        val size = 32
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        icon.constantState?.newDrawable(resources)?.apply { setBounds(0, 0, size, size) }?.draw(Canvas(bmp)) ?: return null
        val px = IntArray(size * size).also { bmp.getPixels(it, 0, size, 0, 0, size, size) }
        bmp.recycle()
        val hsv = FloatArray(3)
        val buckets = px.filter { Color.alpha(it) > 200 }
            .filter { Color.colorToHSV(it, hsv); hsv[1] > 0.35f && hsv[2] > 0.3f }
            .groupBy { Color.colorToHSV(it, hsv); (hsv[0] / 30).toInt() } // 12 hue buckets
        val top = buckets.values.maxByOrNull { it.size }?.takeIf { it.size > px.size / 20 } ?: return null
        return Color.rgb(top.sumOf { Color.red(it) } / top.size, top.sumOf { Color.green(it) } / top.size, top.sumOf { Color.blue(it) } / top.size)
    }

    /** accent() per app, kept like GLYPHS; the contrast check is per theme, so it runs on every use. */
    private fun cachedAccent(a: App): Int? {
        val c = if (a.pkg in ACCENTS) ACCENTS[a.pkg] else accent(a.icon).also { ACCENTS[a.pkg] = it }
        val lum = c?.let { Color.luminance(it) } ?: return null
        return c.takeIf { if (dark) lum > 0.08f else lum < 0.6f }
    }

    /** Optional per-theme icons: assets/icons/<package>_dark.png, <package>_light.png, or <package>.png. */
    private fun customIcon(pkg: String): Drawable? =
        listOf("icons/${pkg}_${if (dark) "dark" else "light"}.png", "icons/$pkg.png").firstNotNullOfOrNull { path ->
            try {
                assets.open(path).use { Drawable.createFromStream(it, null) }
            } catch (e: IOException) {
                null
            }
        }

    // ---------- holding OK, and editing the apps row ----------

    /**
     * Hold detection lives here, not in View long-click: this TV's remote doesn't reliably trigger the
     * framework's long-press timer. We treat the first auto-repeat of OK as "held"; the long-click
     * listener in style() is a fallback for remotes that send no repeats. [holdFired] stops both firing.
     */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        logKey(e)
        val confirm = e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER ||
            e.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        remoteKey(e)?.let { return it }
        // The remote's Menu button opens the same menu as holding OK.
        if (e.keyCode == KeyEvent.KEYCODE_MENU && !editing && settingsScrim.visibility != View.VISIBLE && currentFocus != null) {
            if (e.action == KeyEvent.ACTION_UP) currentFocus?.let { onHold(it) }
            return true
        }
        if (confirm) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) holdFired = false
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount > 0) {
                if (!holdFired) currentFocus?.let { fireHold(it) }
                return true
            }
            if (e.action == KeyEvent.ACTION_UP && holdFired) {
                currentFocus?.isPressed = false
                return true
            }
        }
        // The settings panel is a vertical list: don't let Left/Right leak focus to the home screen behind it.
        // The PIN boxes and the city search box use them themselves.
        if (settingsScrim.visibility == View.VISIBLE && currentFocus !== pinBox && currentFocus !is EditText &&
            (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            // The backgrounds' grid (Settings → Background): Left and Right go along its lines, within the panel.
            val at = bgTiles.indexOf(currentFocus)
            if (at >= 0 && e.action == KeyEvent.ACTION_DOWN) {
                val rtl = currentFocus!!.layoutDirection == View.LAYOUT_DIRECTION_RTL
                val j = at + if ((e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) == rtl) 1 else -1
                if (j / 3 == at / 3) bgTiles.getOrNull(j)?.requestFocus()
            }
            return true
        }
        if (editing && editKey(e, confirm)) return true
        if (::dash.isInitialized && e.action == KeyEvent.ACTION_DOWN && (confirm || e.keyCode in 19..22) &&
            settingsScrim.visibility != View.VISIBLE && allApps.visibility != View.VISIBLE &&
            currentFocus?.let { inDash(it) && it.isShown } != true) {
            claimFocus(force = true)
            if (currentFocus?.let(::inDash) == true) return true // this press only shows where focus is
        }
        if (e.action == KeyEvent.ACTION_DOWN && settingsScrim.visibility != View.VISIBLE && allApps.visibility != View.VISIBLE) {
            if (e.keyCode in EDIT_KEYS) navigated = true
            currentFocus?.let { homeNav(it, e.keyCode) }?.let { it.requestFocus(); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    /**
     * The home screen is the menu rail beside a stack of rows (the 30nama layout), with buttons at the top end.
     * Left/Right step along a row; Left from its first item opens the menu, Right leaves it back to where you
     * were. Up/Down move between rows and land on the row's first item; Up from the first row goes to
     * the top buttons. Returns the view to focus (itself = stay), or null to let Android handle the key.
     * Right to left the whole layout is mirrored, so Left and Right swap (see [logical]).
     */
    private fun homeNav(v: View, physicalKey: Int): View? {
        val key = logical(physicalKey)
        if ((v.parent as? View)?.parent === railItems) { // the menu
            val i = railItems.indexOfChild(v.parent as View)
            fun at(j: Int) = (railItems.getChildAt(j) as? ViewGroup)?.let { it.getChildAt(it.childCount - 1) }
            return when (key) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> lastRowItem?.takeIf { it.isAttachedToWindow } ?: firstRowEntry() ?: v
                KeyEvent.KEYCODE_DPAD_LEFT -> v
                KeyEvent.KEYCODE_DPAD_UP -> if (i <= 0) v else at(i - 1)
                KeyEvent.KEYCODE_DPAD_DOWN -> at(i + 1) ?: v
                else -> null
            }
        }
        if (v.parent === wifi.parent) return when (key) { // top end buttons
            KeyEvent.KEYCODE_DPAD_DOWN -> lastRowItem?.takeIf { it.isAttachedToWindow } ?: firstRowEntry() ?: v
            KeyEvent.KEYCODE_DPAD_UP -> v
            KeyEvent.KEYCODE_DPAD_LEFT -> if (v.id == R.id.wifi) findViewById(R.id.railHome) else null
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (v.id == R.id.launcherSettings) v else null
            else -> null
        }
        val row = rowOf(v) ?: return null
        val visible = kids(rows).filter { it.visibility == View.VISIBLE }
        val i = visible.indexOf(row)
        val item = itemOf(v)
        val strip = item.parent as ViewGroup
        val at = strip.indexOfChild(item)
        return when (key) {
            KeyEvent.KEYCODE_DPAD_UP -> if (i <= 0) lastTop?.takeIf { it.isAttachedToWindow } ?: wifi else entry(visible[i - 1])
            KeyEvent.KEYCODE_DPAD_DOWN -> if (i == visible.lastIndex) v else entry(visible[i + 1])
            KeyEvent.KEYCODE_DPAD_LEFT -> if (at > 0) focusTarget(strip.getChildAt(at - 1)) else if (editing) v else findViewById(R.id.railHome)
            KeyEvent.KEYCODE_DPAD_RIGHT -> focusTarget(strip.getChildAt(at + 1)) ?: v
            else -> null
        }
    }

    /** The row's direct item [v] belongs to: a tile itself, or a card's column around its focusable picture. */
    private fun itemOf(v: View): View {
        var item = v
        while ((item.parent as View).parent !is SnapScrollView) item = item.parent as View
        return item
    }
    /** Overlays (All apps, launcher settings) sit on top of the home rows; keep focus from slipping behind them. */
    private fun homeFocusable(on: Boolean) {
        findViewById<ViewGroup>(R.id.content).descendantFocusability =
            if (on) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    private fun fireHold(v: View) {
        holdFired = true
        v.cancelLongPress()
        v.isPressed = false
        onHold(v)
    }

    // ---------- remote buttons ----------
    // Learned from what the remote sends (thousands of remotes, no lists); see RemoteKeys and Settings → This TV.

    private fun keyMaps() = RemoteKeys.decode(prefs.getString("remote_keys", null))
    private fun saveKeyMaps(m: List<KeyMap>) = prefs.edit().putString("remote_keys", RemoteKeys.encode(m)).apply()
    /** Buttons added with Add a button, newest first. ("remote_seen", from a test build, listed every key pressed: dropped.) */
    private fun seenKeys() = prefs.getString("remote_learned", "")!!.split(',').mapNotNull { it.toIntOrNull() }

    /** Puts a just-added button at the top of the list. */
    private fun noteKey(id: Int) {
        val seen = seenKeys()
        prefs.edit().putString("remote_learned", (listOf(id) + (seen - id)).take(30).joinToString(",")).apply()
    }

    private val keyHook: (KeyEvent) -> Boolean = { e -> remoteKey(e, fromService = true) ?: false }

    /** Set by the learn page: the next button goes here instead of doing anything. */
    private var learning: ((Int) -> Unit)? = null

    /**
     * A non-core button: learn it, run its mapping, or null to carry on as before (no mapping, or "TV decides").
     * [fromService]: the Home button service asking while Koolest is on screen; null there means "pass it on".
     */
    private fun remoteKey(e: KeyEvent, fromService: Boolean = false): Boolean? {
        if (RemoteKeys.isCore(e.keyCode)) {
            if (!fromService && learning != null && e.keyCode != KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                Toast.makeText(this, R.string.remote_core, Toast.LENGTH_SHORT).show()
            }
            return null
        }
        if (currentFocus === pinBox || currentFocus is EditText) return null
        val id = RemoteKeys.id(e.keyCode, e.scanCode)
        learning?.let { learn ->
            if (RemoteKeys.fires(e.action, e.repeatCount, e.isCanceled)) learn(id)
            return true
        }
        val m = RemoteKeys.find(keyMaps(), e.keyCode, e.scanCode) ?: return null
        if (m.action == RemoteKeys.TV) return if (fromService) null else super.dispatchKeyEvent(e) // chosen: skip Koolest's own use (Menu's item menu)
        if (m.action == RemoteKeys.APP && apps.none { it.pkg == m.arg }) return null // app since uninstalled
        if (RemoteKeys.fires(e.action, e.repeatCount, e.isCanceled)) runKeyAction(m)
        return true
    }

    private fun runKeyAction(m: KeyMap) {
        when (m.action) {
            RemoteKeys.APP -> apps.firstOrNull { it.pkg == m.arg }?.let { launch(it) }
            RemoteKeys.MENU -> if (!editing && settingsScrim.visibility != View.VISIBLE) currentFocus?.let { onHold(it) }
            RemoteKeys.ALL_APPS -> if (allApps.visibility != View.VISIBLE) { backToRows(); openAllApps() }
            RemoteKeys.HOME -> backToRows()
            RemoteKeys.SEARCH -> search()
            RemoteKeys.SETTINGS -> if (settingsScrim.visibility != View.VISIBLE) unlock { openLauncherSettings() }
            RemoteKeys.SCREENSAVER -> testScreensaver()
            RemoteKeys.ANDROID_SETTINGS -> unlock { openSettings(Settings.ACTION_SETTINGS) }
        }
    }

    // Settings → This TV → Remote buttons: the buttons this remote has sent, newest first, and Add a button.

    private fun keyName(id: Int, m: KeyMap? = keyMaps().firstOrNull { it.id == id }) = m?.name?.takeIf { it.isNotEmpty() }
        ?: readableKey(id)?.let { name -> if (sharesKeyCode(id)) "$name · ${RemoteKeys.scanCode(id)}" else name }
        ?: getString(R.string.remote_button_n, RemoteKeys.keyCode(id).takeIf { it != 0 } ?: id)

    private fun readableKey(id: Int) = RemoteKeys.keyCode(id).takeIf { it != 0 }?.let { RemoteKeys.readable(KeyEvent.keyCodeToString(it)) }

    /** Another listed button sends the same key code (told apart by scan code). */
    private fun sharesKeyCode(id: Int) = remoteIds().any { it != id && RemoteKeys.keyCode(it) == RemoteKeys.keyCode(id) && RemoteKeys.keyCode(id) != 0 }

    private fun actionLabel(a: String) = getString(when (a) {
        RemoteKeys.APP -> R.string.remote_an_app
        RemoteKeys.MENU -> R.string.remote_menu
        RemoteKeys.ALL_APPS -> R.string.all_apps
        RemoteKeys.HOME -> R.string.remote_home
        RemoteKeys.SEARCH -> R.string.search
        RemoteKeys.SETTINGS -> R.string.settings_title
        RemoteKeys.SCREENSAVER -> R.string.screensaver
        RemoteKeys.ANDROID_SETTINGS -> R.string.remote_android_settings
        RemoteKeys.NONE -> R.string.remote_none
        else -> R.string.remote_tv
    })

    /** Before anyone sets it: Android's Menu key opens the item menu (#13), anything else is the TV's. */
    private fun defaultAction(id: Int) = if (RemoteKeys.keyCode(id) == KeyEvent.KEYCODE_MENU) RemoteKeys.MENU else RemoteKeys.TV

    /** What a button does, as its row's value; an app by its name. */
    private fun actionName(id: Int, m: KeyMap?) = when {
        m == null -> actionLabel(defaultAction(id))
        m.action == RemoteKeys.APP -> apps.firstOrNull { it.pkg == m.arg }?.label ?: getString(R.string.not_installed)
        else -> actionLabel(m.action)
    }

    private fun setKey(id: Int, change: (KeyMap) -> KeyMap) {
        val maps = keyMaps()
        saveKeyMaps(maps.filter { it.id != id } + change(maps.firstOrNull { it.id == id } ?: KeyMap(id, defaultAction(id))))
    }

    private fun remoteIds() = (seenKeys() + keyMaps().map { it.id }).distinct()

    private fun remoteButtons(focus: Int = 0) {
        val maps = keyMaps()
        showPage(getString(R.string.remote_buttons), listOf(page(getString(R.string.remote_add)) { learnKey() }) + remoteIds().map { id ->
            val m = maps.firstOrNull { it.id == id }
            val value = when {
                m?.everywhere == true && !homeServiceOn() -> getString(R.string.remote_needs_service)
                m?.everywhere == true -> actionName(id, m) + " · " + getString(R.string.remote_everywhere)
                else -> actionName(id, m)
            }
            page(keyName(id, m), value) { remoteKeyPage(id) }
        } + listOfNotNull(if (remoteIds().isEmpty()) null else page(getString(R.string.remote_reset)) { resetKeys() }), focus, top = if (remoteIds().isEmpty()) label(getString(R.string.remote_empty), 14f).apply {
            alpha = 0.7f
            maxLines = 4
            textDirection = View.TEXT_DIRECTION_LOCALE
            setPaddingRelative(dp(14), dp(4), dp(14), dp(8))
        } else null) { settingsHome(SETTINGS_GROUPS.indexOfFirst { it.third.first() == REMOTE_ROW }) }
    }

    /** Every button back to what it did before, and the added ones forgotten; asks first. */
    private fun resetKeys() {
        val back = { remoteButtons(remoteIds().size + 1) }
        showPage(getString(R.string.remote_reset), listOf(
            page(getString(R.string.remote_reset_do)) {
                prefs.edit().remove("remote_keys").remove("remote_learned").apply()
                remoteButtons()
            },
            page(getString(R.string.remote_reset_keep)) { back() },
        ), 1, top = label(getString(R.string.remote_reset_why), 14f).apply {
            alpha = 0.7f
            maxLines = 4
            textDirection = View.TEXT_DIRECTION_LOCALE
            setPaddingRelative(dp(14), dp(4), dp(14), dp(8))
        }) { back() }
    }

    private fun remoteKeyPage(id: Int, focus: Int = 0) {
        val m = keyMaps().firstOrNull { it.id == id }
        val where = m != null && RemoteKeys.canBeEverywhere(id, m.action)
        val generic = id == RemoteKeys.UNKNOWN_BASE + RemoteKeys.GENERIC_SCAN
        showPage(keyName(id, m), listOfNotNull(
            page(getString(R.string.remote_does), actionName(id, m)) { pickKeyAction(id) },
            if (!where) null else page(getString(R.string.remote_where), getString(when {
                m!!.everywhere && !homeServiceOn() -> R.string.remote_needs_service
                m.everywhere -> R.string.remote_everywhere
                else -> R.string.remote_only_koolest
            })) {
                setKey(id) { it.copy(everywhere = !it.everywhere) }
                remoteKeyPage(id, 1)
            },
            page(getString(R.string.remote_rename), m?.name.orEmpty()) { renameKey(id) },
            page(getString(R.string.remote_forget)) {
                saveKeyMaps(keyMaps().filter { it.id != id })
                prefs.edit().putString("remote_learned", (seenKeys() - id).joinToString(",")).apply()
                remoteButtons()
            },
        ), focus, top = if (generic) label(getString(R.string.remote_generic), 12f).apply {
            alpha = 0.6f
            maxLines = 3
            textDirection = View.TEXT_DIRECTION_LOCALE
            setPaddingRelative(dp(14), dp(4), dp(14), dp(8))
        } else null) { remoteButtons(remoteIds().indexOf(id) + 1) }
    }

    private fun pickKeyAction(id: Int) {
        val now = keyMaps().firstOrNull { it.id == id }?.action ?: defaultAction(id)
        val choices = listOf(RemoteKeys.TV, RemoteKeys.APP, RemoteKeys.MENU, RemoteKeys.ALL_APPS, RemoteKeys.HOME, RemoteKeys.SEARCH,
            RemoteKeys.SETTINGS, RemoteKeys.SCREENSAVER, RemoteKeys.ANDROID_SETTINGS, RemoteKeys.NONE)
        showPage(getString(R.string.remote_does), choices.map { a ->
            page(actionLabel(a), if (a == now) CHOSEN else "") {
                if (a == RemoteKeys.APP) return@page pickKeyApp(id)
                setKey(id) { it.copy(action = a, arg = "", everywhere = RemoteKeys.everywhereFor(it, a)) }
                remoteKeyPage(id)
            }
        }, choices.indexOf(now)) { remoteKeyPage(id) }
    }

    private fun pickKeyApp(id: Int) {
        showPage(getString(R.string.remote_an_app), apps.sortedBy { it.label.lowercase() }.map { a ->
            page(a.label) {
                setKey(id) { it.copy(action = RemoteKeys.APP, arg = a.pkg, everywhere = RemoteKeys.everywhereFor(it, RemoteKeys.APP)) }
                remoteKeyPage(id)
            }
        }) { pickKeyAction(id) }
    }

    /** Waits 10 s for a button, in Koolest or (with the Home button service on) wherever Android sends it first. */
    private fun learnKey() {
        val text = label(getString(R.string.remote_press), 16f).apply {
            maxLines = 4
            textDirection = View.TEXT_DIRECTION_LOCALE // Persian text that starts with "Koolest" is still right to left
            setPaddingRelative(dp(14), dp(12), dp(14), dp(12))
        }
        showPage(getString(R.string.remote_add), emptyList(), top = text) { remoteButtons() }
        val stop = {
            learning = null
            HomeOverride.learning = null
        }
        val timeout = Runnable {
            stop()
            text.text = getString(R.string.remote_not_received)
        }
        val got: (Int) -> Unit = { id ->
            ui.post {
                if (learning != null) {
                    ui.removeCallbacks(timeout)
                    stop()
                    // Set up by key code alone before: that setting becomes this button's.
                    val k = RemoteKeys.keyCode(id)
                    saveKeyMaps(RemoteKeys.adopt(keyMaps(), id))
                    prefs.edit().putString("remote_learned", seenKeys().filter { it != k || it == id }.joinToString(",")).apply()
                    noteKey(id)
                    // A second button with the same key code gets asked for a name, so the two can be told apart.
                    val named = keyMaps().any { it.id == id && it.name.isNotEmpty() } || readableKey(id) != null && !sharesKeyCode(id)
                    if (named) remoteKeyPage(id) else renameKey(id, first = true)
                }
            }
        }
        learning = got
        HomeOverride.learning = got
        ui.postDelayed(timeout, 10_000)
        pageExit = {
            ui.removeCallbacks(timeout)
            stop()
        }
    }

    /** [first]: just added and Android has no name for it, so ask for one ("Netflix") before anything else. */
    private fun renameKey(id: Int, first: Boolean = false) {
        val field = EditText(this).apply {
            setText(keyMaps().firstOrNull { it.id == id }?.name.orEmpty())
            setSelection(text.length)
            hint = getString(R.string.remote_name_hint)
            textSize = 14f
            setTextColor(fg)
            setHintTextColor(Color.argb(120, Color.red(fg), Color.green(fg), Color.blue(fg)))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.argb(80, Color.red(fg), Color.green(fg), Color.blue(fg)))
            }
            setOnEditorActionListener { v, _, _ ->
                setKey(id) { it.copy(name = v.text.toString().trim()) }
                remoteKeyPage(id)
                true
            }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (first) addView(label(getString(R.string.remote_name_why), 14f).apply {
                alpha = 0.7f
                maxLines = 4
                textDirection = View.TEXT_DIRECTION_LOCALE
                setPaddingRelative(dp(14), dp(4), dp(14), dp(10))
            })
            addView(field, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))
        }
        showPage(getString(if (first) R.string.remote_name_title else R.string.remote_rename), emptyList(), top = top) { remoteKeyPage(id) }
        field.requestFocus()
    }

    /** What holding OK does depends on what's focused. */
    private fun onHold(v: View) {
        val tag = v.tag as? String
        when {
            allApps.visibility == View.VISIBLE && tag != null -> gridMenu(v, tag)
            v.parent === appRow || v.parent === consoleRow -> appMenu(v)
            (v.getTag(R.id.watchRow) as? Prog)?.pkg == OUSWIS_PKG -> Unit
            v.getTag(R.id.watchRow) is Prog -> watchMenu(v, v.getTag(R.id.watchRow) as Prog)
        }
    }

    /** Hold OK (or Menu) on a row app: Move (OK places it), Remove from row (stays in All apps), App info, Uninstall. Locked: Open only. */
    private fun appMenu(v: View) {
        val pkg = v.tag as String
        if (locked()) return holdMenu(v, listOf(
            getString(R.string.open) to { v.performClick(); Unit },
            getString(R.string.unlock_to_edit) to { unlock { v.requestFocus(); appMenu(v) } },
        ))
        holdMenu(v, listOfNotNull(
            if (v.parent !== appRow) null else getString(R.string.move) to { startEdit(grab = v, once = true) }, // consoles keep their own order
            getString(R.string.remove_from_row) to {
                val row = v.parent as ViewGroup
                val i = row.indexOfChild(v)
                prefs.edit().putStringSet("row_hidden", rowHiddenSet() + pkg).apply()
                renderApps()
                (row.getChildAt(minOf(i, row.childCount - 1)) ?: firstRowEntry())?.requestFocus()
                Toast.makeText(this, R.string.removed_from_row, Toast.LENGTH_SHORT).show()
            },
        ) + appItems(pkg))
    }

    /** Hold OK in All apps: first in the row (unhiding it), add to the menu, App info, Uninstall. Locked: Open only. */
    private fun gridMenu(v: View, pkg: String) {
        if (locked()) return holdMenu(v, listOf(
            getString(R.string.open) to { v.performClick(); Unit },
            getString(R.string.unlock_to_edit) to { unlock { v.requestFocus(); gridMenu(v, pkg) } },
        ))
        holdMenu(v, listOfNotNull(
            getString(R.string.first_in_row) to {
                prefs.edit().putStringSet("row_hidden", rowHiddenSet() - pkg).apply()
                saveOrder(listOf(pkg) + sortedApps().map { it.pkg }.filter { it != pkg })
                closeAllApps()
                appRow.getChildAt(0)?.requestFocus() // show the app just pinned
                Unit
            },
            if (pkg in railApps()) null else getString(R.string.add_to_menu) to {
                saveRailApps(railApps() + pkg)
                Toast.makeText(this, R.string.added_to_menu, Toast.LENGTH_SHORT).show()
            },
        ) + appItems(pkg))
    }

    /** App info, and Uninstall for apps that can be uninstalled; nothing for a console. */
    private fun appItems(pkg: String): List<Pair<String, () -> Unit>> = if (pkg.startsWith(HDMI)) emptyList() else listOfNotNull(
        getString(R.string.app_info) to {
            openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
        },
        if (runCatching { packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(true)) null
        else getString(R.string.uninstall) to {
            // The system asks to confirm; PACKAGE_REMOVED then refreshes the rows.
            if (!tryStart(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null)))) {
                openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
            }
        },
    )

    /** Hold OK on a Continue Watching card: hide the show, or open its app rather than the episode. */
    private fun watchMenu(v: View, p: Prog) {
        holdMenu(v, listOfNotNull(
            if (locked()) null else getString(R.string.hide_from_home) to { hideWatch(p) },
            if (!locked()) null else getString(R.string.unlock_to_edit) to { unlock { v.requestFocus(); watchMenu(v, p) } },
            p.pkg?.let { pkg ->
                getString(R.string.open_app) to {
                    (packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg))
                        ?.let { tryStart(it) }
                    Unit
                }
            },
        ))
    }

    /** A small Koolest-styled menu just above [anchor]; Back closes it. */
    private fun holdMenu(anchor: View, items: List<Pair<String, () -> Unit>>) {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = window.decorView.layoutDirection // a popup is its own window
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (dark) 0xFF161922.toInt() else 0xFFF7F7F8.toInt())
            }
            elevation = dp(8).toFloat()
        }
        val menu = PopupWindow(list, dp(260), LinearLayout.LayoutParams.WRAP_CONTENT, true)
        items.forEachIndexed { i, (name, action) ->
            list.addView(settingsRow(name, "") { menu.dismiss(); action() }, LinearLayout.LayoutParams(MATCH_PARENT, dp(40)).apply {
                if (i > 0) topMargin = dp(2)
            })
        }
        list.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val at = IntArray(2).also { anchor.getLocationInWindow(it) }
        menu.elevation = dp(8).toFloat()
        menu.showAtLocation(anchor, Gravity.NO_GRAVITY, at[0], maxOf(dp(8), at[1] - list.measuredHeight - dp(8)))
        list.getChildAt(0).requestFocus()
    }

    private fun appTileCount() = appRow.childCount

    private var moveOnce = false // moving one app from the hold menu: OK places it and editing ends

    private fun startEdit(grab: View?, once: Boolean = false) {
        if (appRow.childCount == 0) return Toast.makeText(this, R.string.turn_apps_row_on, Toast.LENGTH_SHORT).show()
        editing = true
        moveOnce = once
        appsTitle.text = getString(if (once) R.string.moving_hint else R.string.editing_hint)
        appsTitle.visibility = View.VISIBLE
        (grab ?: appRow.getChildAt(0)).requestFocus()
        setGrabbed(grab)
    }

    private fun setGrabbed(v: View?) {
        grabbed?.alpha = 1f
        grabbed = v
        v?.alpha = 0.6f
    }

    private fun endEdit() {
        setGrabbed(null)
        editing = false
        moveOnce = false
        appsTitle.visibility = View.GONE
        val row = (0 until appTileCount()).map { appRow.getChildAt(it).tag as String }
        saveOrder(row + sortedApps().map { it.pkg }.filter { it !in row })
        shelfFor = null
        focusShelf(currentFocus) // the billboard was hidden while editing
    }

    /** While editing, keys only rearrange the row; nothing launches and focus can't leave it. */
    private fun editKey(e: KeyEvent, confirm: Boolean): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) endEdit()
            return true
        }
        val v = currentFocus ?: return false
        val i = appRow.indexOfChild(v)
        if (confirm) {
            if (e.action == KeyEvent.ACTION_UP && i in 0 until appTileCount()) {
                if (moveOnce) endEdit() else setGrabbed(if (grabbed === v) null else v)
            }
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN) return e.keyCode in EDIT_KEYS
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> return true
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val j = if (logical(e.keyCode) == KeyEvent.KEYCODE_DPAD_LEFT) i - 1 else i + 1
                if (j !in 0 until appTileCount()) return true
                if (grabbed === v) {
                    // Swap layout params too, so the first tile keeps no leading margin.
                    val other = appRow.getChildAt(j)
                    val lp = v.layoutParams
                    v.layoutParams = other.layoutParams
                    other.layoutParams = lp
                    appRow.removeViewAt(i)
                    appRow.addView(v, j)
                    v.requestFocus()
                    v.post { glideStrip(v) } // focus didn't change, so nothing else moves the track
                    return true
                }
                return false // not holding anything: normal focus movement within the row
            }
        }
        return false
    }

    /** Apps left out of the home row; they stay in All apps. New installs show until hidden. */
    /** Every home row that can be turned off: the fixed ones, then the app rows found so far. */
    /** Channel rows are listed on their own only when their app's are set to move separately. */
    private fun rowChoices() = (listOf("watch", "apps", "consoles", "nama", "youtube", "spotify") + cardRows.keys.filter { '/' !in it })
        .distinct()
        .flatMap { key -> listOf(key) + if (key in splitRows()) channelKeys(key) else emptyList() }
        .mapNotNull { key -> rowLabel(key)?.let { it to key } }

    /** A row's name: "SmartTube", or for a channel row "SmartTube · Subscriptions". Null for an app no longer installed. */
    private fun rowLabel(key: String): String? {
        val row = key.substringBefore('/')
        val name = mapOf("watch" to getString(R.string.row_continue), "apps" to getString(R.string.row_apps), "consoles" to getString(R.string.row_consoles),
            "nama" to "30nama", "youtube" to "YouTube", "spotify" to "Spotify",
            "o_movies" to getString(R.string.row_movies), "o_series" to getString(R.string.row_series),
            "o_matches" to getString(R.string.row_matches), "o_prayer" to getString(R.string.row_prayer))[row] ?: apps.firstOrNull { it.pkg == row }?.label ?: return null
        return if (key == row) name else name + getString(R.string.sep) + key.substringAfter('/')
    }

    /** Rows top to bottom as they show: by the saved order ("row_order"), new ones where they were made. */
    private fun orderedRows() = rowChoices().sortedBy { (_, key) -> rowOrder().indexOf(key).let { if (it < 0) Int.MAX_VALUE else it } }

    /** Every row key top to bottom on the home screen: channel rows that move together follow their app's row. */
    private fun screenOrder() = orderedRows().flatMap { (_, key) -> listOf(key) + if ('/' in key || key in splitRows()) emptyList() else channelKeys(key) }

    private fun rowOrder() = prefs.getString("row_order", "")!!.split(',').filter { it.isNotEmpty() }

    /** Each row's container in [rows], by key. */
    private fun rowViews(): Map<String, View> =
        (mapOf("apps" to appRow, "consoles" to consoleRow) + cardRows).mapNotNull { (k, strip) -> rowOf(strip)?.let { k to it } }.toMap()

    /** Puts the rows on the home screen in the saved order; does nothing when they already are. */
    private fun applyRowOrder() {
        val views = rowViews()
        val want = screenOrder().mapNotNull { views[it] } // even with no saved order: channel rows go under their app
        val now = kids(rows).filter { it in want }
        if (now == want) return
        val focus = currentFocus
        want.forEach { rows.removeView(it) }
        want.forEach { rows.addView(it) } // others (none today) stay ahead of them
        focus?.takeIf { it.isAttachedToWindow }?.requestFocus()
    }

    private fun pickRows(focus: Int = 0) {
        val list = orderedRows()
        showPage(getString(R.string.rows), list.mapIndexed { i, (name, key) ->
            page(name, getString(if (rowOff(key)) R.string.off else R.string.on)) { rowPage(list, i) }
        }, focus, back = {
            rowKeys.clear()
            refreshWatchNext()
            renderApps()
            renderSettings(ROWS_ROW)
        })
    }

    private fun rowPage(list: List<Pair<String, String>>, i: Int, focus: Int = 0) {
        val (name, key) = list[i]
        fun move(to: Int) {
            prefs.edit().putString("row_order", list.map { it.second }.toMutableList().apply { add(to, removeAt(i)) }.joinToString(",")).apply()
            applyRowOrder()
            pickRows(to)
        }
        val channel = '/' in key
        val on = if (channel) channelShows(key) else key !in rowsOff()
        val split = key in splitRows() && appChannels[key] != null // the app may be down to one channel since
        fun reopen() = orderedRows().let { now -> rowPage(now, now.indexOfFirst { it.second == key }, 2) } // the list changed; focus stays on the switch
        showPage(name, listOfNotNull(
            page(getString(R.string.show), toggle(on)) {
                if (channel) setChannel(key, !on) else prefs.edit().putStringSet("rows_off", if (on) rowsOff() + key else rowsOff() - key).apply()
                rowPage(list, i)
            },
            if (channel || appChannels[key] == null) null else page(getString(R.string.channels)) { pickChannels(key) { rowPage(list, i, 1) } },
            if (channel || appChannels[key] == null) null else page(getString(R.string.move_channels_apart), toggle(split)) {
                // Moving them apart starts them where they were: right under the app's row.
                if (!split) prefs.edit().putString("row_order", list.flatMap { (_, k) -> if (k == key) listOf(k) + channelKeys(k) else listOf(k) }.joinToString(",")).apply()
                prefs.edit().putStringSet("ch_split", if (split) splitRows() - key else splitRows() + key).apply()
                applyRowOrder()
                reopen()
            },
            // An app whose channel rows move on their own has no row of its own to move.
            if (i == 0 || split) null else page(getString(R.string.move_up)) { move(i - 1) },
            if (i == list.lastIndex || split) null else page(getString(R.string.move_down)) { move(i + 1) },
        ), focus, back = { pickRows(i) })
    }

    /** Settings → Rows → an app → Channels: each channel's row on or off (#19). */
    private fun pickChannels(row: String, focus: Int = 0, back: () -> Unit) {
        val keys = channelKeys(row)
        showPage(getString(R.string.channels), keys.mapIndexed { i, key ->
            page(key.substringAfter('/'), getString(if (channelShows(key)) R.string.on else R.string.off)) {
                setChannel(key, !channelShows(key))
                pickChannels(row, i, back)
            }
        }, focus, back = back)
    }

    private fun rowHiddenSet() = prefs.getStringSet("row_hidden", emptySet())!!

    private fun pickRowApps() {
        val list = sortedApps()
        toggles(getString(R.string.apps_in_row), list.map { it.label to it.pkg }, "row_hidden", getString(R.string.shown), getString(R.string.hidden)) {
            renderApps()
            renderSettings(7)
        }
    }

    /** A page of on/off rows saved as the set of keys that are off; [done] runs on Back. */
    private fun toggles(title: String, items: List<Pair<String, String>>, pref: String, on: String, off: String, focus: Int = 0, done: () -> Unit) {
        val offSet = prefs.getStringSet(pref, emptySet())!!
        showPage(title, items.mapIndexed { i, (name, key) ->
            page(name, if (key in offSet) off else on) {
                prefs.edit().putStringSet(pref, if (key in offSet) offSet - key else offSet + key).apply()
                toggles(title, items, pref, on, off, i, done)
            }
        }, focus, back = done)
    }

    private fun saveOrder(pkgs: List<String>) {
        prefs.edit().putString("order", pkgs.joinToString(",")).putString("sort", "manual").apply()
    }

    private fun launch(a: App) {
        prefs.edit().putInt("n_" + a.pkg, prefs.getInt("n_" + a.pkg, 0) + 1).putLong("t_" + a.pkg, System.currentTimeMillis()).apply()
        if (prefs.getString("sort", "manual") == "usage") appsDirty = true
        if (!tryStart(a.launch, zoomFromFocus())) {
            (packageManager.getLeanbackLaunchIntentForPackage(a.pkg) ?: packageManager.getLaunchIntentForPackage(a.pkg))
                ?.let { tryStart(it, zoomFromFocus()) }
        }
    }

    /** Apps open by growing out of the tile or card that launched them. */
    private fun zoomFromFocus() = currentFocus?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }

    /** Back from an app: the home screen rises into place instead of popping in. */
    override fun onRestart() {
        super.onRestart()
        val c = findViewById<View>(R.id.content)
        c.alpha = 0f
        c.translationY = dp(18).toFloat()
        c.animate().alpha(1f).translationY(0f).setDuration(520).setInterpolator(EMPH).setUpdateListener(onUiThread).start()
    }

    // ---------- all apps ----------

    private fun openAllApps() {
        val sort = findViewById<LinearLayout>(R.id.allAppsSort)
        sort.background = glass(dp(18), if (dark) 0x14FFFFFF else 0x14000000) // the segmented control's track
        fillSorts(sort)
        fillAllApps()
        allApps.scrollTo(0, 0)
        allApps.alpha = 0f
        allApps.scaleX = 0.97f
        allApps.scaleY = 0.97f
        allApps.visibility = View.VISIBLE
        allApps.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(340).setInterpolator(EMPH)
            .withEndAction { if (allApps.visibility == View.VISIBLE) homeLayers.forEach { it.visibility = View.INVISIBLE } }.start()
        homeFocusable(false)
        allAppsGrid.getChildAt(0)?.requestFocus()
    }

    /** The grid, five card-size tiles across with names, in the chosen order. */
    private fun fillAllApps() {
        allAppsGrid.removeAllViews()
        val gap = dp(16)
        val width = (resources.displayMetrics.widthPixels - dp(96) - gap * 4) / 5
        for (a in allAppsSorted()) {
            val t = appTile(a, width) // holding OK here pins it to the row (see onHold)
            allAppsGrid.addView(t, GridLayout.LayoutParams().apply {
                this.width = width
                height = GridLayout.LayoutParams.WRAP_CONTENT
                marginEnd = gap
                bottomMargin = gap
            })
        }
    }

    private fun allSort() = prefs.getString("all_sort", "home")!!

    private fun allAppsSorted(): List<App> = when (allSort()) {
        "name" -> apps.sortedBy { it.label.lowercase() }
        "used" -> apps.sortedByDescending { prefs.getInt("n_" + it.pkg, 0) }
        "recent" -> apps.sortedByDescending { prefs.getLong("t_" + it.pkg, 0) }
        "installed" -> apps.sortedByDescending { installedAt(it.pkg) }
        else -> sortedApps()
    }

    /** First install time; 0 for HDMI devices, which sort last. */
    private fun installedAt(pkg: String) = try {
        packageManager.getPackageInfo(pkg, 0).firstInstallTime
    } catch (e: PackageManager.NameNotFoundException) {
        0L
    }

    private fun fillSorts(sort: LinearLayout) {
        sort.removeAllViews()
        for ((key, name) in ALL_SORTS) sort.addView(sortPill(key, getString(name)), LinearLayout.LayoutParams(WRAP_CONTENT, dp(28)))
    }

    /**
     * One segment of the iOS-style segmented control: clear at rest, the current one a raised lighter segment,
     * the focused one white with dark ink. Picking one reorders the grid and keeps focus on the segment.
     */
    private fun sortPill(key: String, name: String): View {
        val current = key == allSort()
        val rest = if (!current) 0 else if (dark) 0x33FFFFFF else Color.WHITE
        val bg = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(rest)
        }
        return label(name, 13f).apply {
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(16), 0, dp(16), 0)
            alpha = if (current) 1f else 0.75f
            background = bg
            isFocusable = true
            isClickable = true
            setOnFocusChangeListener { _, focused ->
                bg.setColor(if (focused) focusFill else rest)
                setTextColor(if (focused) focusInk else fg)
                alpha = if (focused || current) 1f else 0.75f
            }
            setOnClickListener {
                prefs.edit().putString("all_sort", key).apply()
                val sort = parent as LinearLayout
                val at = sort.indexOfChild(this)
                fillSorts(sort)
                fillAllApps()
                sort.getChildAt(at).requestFocus()
            }
        }
    }
    private fun closeAllApps() {
        allApps.visibility = View.GONE // instant, like the settings panel: key handling reads "visible" as "open"
        homeLayers.forEach { it.visibility = View.VISIBLE }
        if (hero.alpha == 1f && hero.drawable != null) findViewById<View>(R.id.wallpaper).visibility = View.INVISIBLE // under the art, see showArt
        homeFocusable(true)
        renderApps()
        (findViewById<View>(R.id.dashMenu)?.takeIf { it.isShown } ?: findViewById<View>(R.id.allAppsButton)).requestFocus() // back where it was opened from
    }

    // ---------- screensaver ----------
    // Gallery on: remember whatever screensaver was set (Aerial Views here) and switch to ours.
    // Gallery off: put that one back. Needs the adb-granted WRITE_SECURE_SETTINGS, like the Home service.

    private fun gallery() = ComponentName(this, GalleryDream::class.java).flattenToString()

    private fun currentScreensaver() = Settings.Secure.getString(contentResolver, "screensaver_components").orEmpty()

    // Compared as components: set by hand (adb, Android's settings) it may be stored in the short form.
    private fun galleryOn() = ComponentName.unflattenFromString(currentScreensaver()) == ComponentName(this, GalleryDream::class.java)

    private fun screensaverName(component: String = currentScreensaver()): String {
        val pkg = ComponentName.unflattenFromString(component)?.packageName ?: return getString(R.string.off)
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            getString(R.string.system_default)
        }
    }

    /** The folder the Gallery screensaver shows instead of paintings, or null for paintings. */
    private fun photoScreensaver() = prefs.getString("ss_folder", null)

    private fun pickScreensaver(focus: Int = 0) {
        val paintings = galleryOn() && photoScreensaver() == null
        val photos = galleryOn() && photoScreensaver() != null
        val other = if (galleryOn()) prefs.getString("prev_screensaver", "").orEmpty() else currentScreensaver()
        showPage(getString(R.string.screensaver), listOf(
            page(getString(R.string.gallery_paintings), if (paintings) CHOSEN else if (downloading) getString(R.string.downloading) else Formatter.formatShortFileSize(this, PAINTINGS_BYTES)) {
                useGallery(null)
                pickScreensaver(0)
            },
            page(getString(R.string.your_photos), if (photos) "${wallpaperName(photoScreensaver()!!)} $CHOSEN" else "") {
                pickFolder({ pickScreensaver(1) }) { choice ->
                    useGallery(choice)
                    pickScreensaver(1)
                }
            },
            page(screensaverName(other), if (galleryOn()) "" else CHOSEN) {
                if (galleryOn()) stopGallery()
                pickScreensaver(2)
            },
        ), focus) { renderSettings(SCREENSAVER_ROW) }
    }

    /** Gallery on, with paintings ([folder] null, downloaded first if needed) or a folder of photos. */
    private fun useGallery(folder: String?) {
        prefs.edit().putString("ss_folder", folder).apply()
        if (folder == null && !paintingsReady(this)) return downloadPaintings { useGallery(null) }
        if (folder != null) paintingsDir(this).deleteRecursively() // not needed for photos: give the space back
        if (galleryOn()) return
        if (checkSelfPermission(WRITE_SECURE) != PackageManager.PERMISSION_GRANTED) {
            // Without the adb permission Koolest can't switch it itself; Android's own list has "Gallery".
            Toast.makeText(this, R.string.choose_gallery_here, Toast.LENGTH_LONG).show()
            return openScreensaverSettings()
        }
        prefs.edit().putString("prev_screensaver", currentScreensaver()).apply()
        Settings.Secure.putString(contentResolver, "screensaver_components", gallery())
        Settings.Secure.putInt(contentResolver, "screensaver_enabled", 1)
    }

    /**
     * Switches on Koolest's notification listener so the screensaver can show what's playing. Since Android 10 the
     * system keeps its own list of allowed listeners, so the secure setting alone does nothing: the sideload build
     * asks through the TV's adb, the Play build opens Android's notification access page (which some TVs don't have).
     */
    private fun allowMusic(row: Int) {
        prefs.edit().putBoolean(if (row == MUSIC_ROW) "ss_music" else "home_music", true).apply()
        if (SelfAdb.AVAILABLE) return viaAdb(row, listOf("cmd notification allow_listener ${ComponentName(this, MediaListener::class.java).flattenToString()}")) {
            if (musicAccess(this)) null else getString(R.string.tv_didnt_allow)
        }
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.no_notification_page, Toast.LENGTH_LONG).show()
        }
    }

    private fun minutes(ms: Int) = when {
        ms < 0 || ms >= Int.MAX_VALUE / 2 -> getString(R.string.never)
        ms < 3_600_000 -> getString(R.string.n_min, ms / 60_000)
        ms % 3_600_000 == 0 -> getString(R.string.n_h, ms / 3_600_000)
        else -> getString(R.string.n_h_min, ms / 3_600_000, ms % 3_600_000 / 60_000)
    }

    /**
     * When the screensaver starts (Android's screen-off time, a system setting) or, with [sleep], how long it runs
     * before the TV goes to sleep (a secure setting, which the adb permission already covers).
     */
    private fun pickTimeout(sleep: Boolean) {
        val row = if (sleep) SLEEP_ROW else START_ROW
        val now = if (sleep) Settings.Secure.getInt(contentResolver, SLEEP_TIMEOUT, -1)
            else Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 600_000)
        val choices = if (sleep) listOf(1_800_000, 3_600_000, 7_200_000, 14_400_000, -1) else listOf(60_000, 120_000, 300_000, 600_000, 900_000, 1_800_000)
        showPage(getString(if (sleep) R.string.tv_sleeps_after else R.string.screensaver_starts_after), choices.map { ms ->
            page(minutes(ms), if (ms == now || (ms < 0 && now < 0)) CHOSEN else "") {
                if (setTimeout(sleep, ms)) pickTimeout(sleep)
            }
        }, choices.indexOfFirst { it == now }.coerceAtLeast(0), back = { renderSettings(row) })
    }

    /** False when Koolest isn't allowed yet: then it asks (adb in the sideload build, else Android's page). */
    private fun setTimeout(sleep: Boolean, ms: Int): Boolean {
        if (sleep) {
            if (checkSelfPermission(WRITE_SECURE) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, R.string.setup_keep_home_first, Toast.LENGTH_LONG).show()
                return false
            }
            prefs.edit().remove("sleep_saved").apply() // the person's choice wins over one kept aside for music
            return Settings.Secure.putInt(contentResolver, SLEEP_TIMEOUT, ms)
        }
        if (Settings.System.canWrite(this)) return Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
        if (SelfAdb.AVAILABLE) viaAdb(START_ROW, listOf("appops set $packageName WRITE_SETTINGS allow")) {
            if (Settings.System.canWrite(this)) { Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms); null }
            else getString(R.string.tv_didnt_allow)
        } else try {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.no_allow_page, Toast.LENGTH_LONG).show()
        }
        return false
    }

    /** Back to whatever screensaver was set before Gallery. */
    private fun stopGallery() {
        if (checkSelfPermission(WRITE_SECURE) != PackageManager.PERMISSION_GRANTED) return openScreensaverSettings()
        Settings.Secure.putString(contentResolver, "screensaver_components", prefs.getString("prev_screensaver", "") ?: "")
        paintingsDir(this).deleteRecursively() // another screensaver is in charge: give the space back
    }

    /** Android's screensaver settings (timing, sleep): plain Android TV and Google TV name them differently. */
    private fun openScreensaverSettings() {
        for (action in listOf(Settings.ACTION_DREAM_SETTINGS, "com.google.android.tv.settings.ambient")) {
            try {
                return startActivity(Intent(action))
            } catch (e: Exception) {
            }
        }
        openSettings(Settings.ACTION_SETTINGS)
    }

    @Volatile private var downloading = false

    /**
     * Fetches the Gallery paintings into a temporary folder and only swaps it in once every file arrived,
     * so a dropped connection never leaves a half-filled Gallery behind.
     */
    private fun downloadPaintings(then: () -> Unit) {
        if (downloading) return
        downloading = true
        Toast.makeText(this, getString(R.string.downloading_paintings, Formatter.formatShortFileSize(this, PAINTINGS_BYTES)), Toast.LENGTH_SHORT).show()
        Thread {
            val part = File(filesDir, "paintings.part").apply { deleteRecursively(); mkdirs() }
            val ok = try {
                for (f in PAINTING_FILES) {
                    val have = File(paintingsDir(this), f) // after an update that adds paintings, keep the ones already here
                    if (have.exists()) have.copyTo(File(part, f)) else openStream(PAINTINGS_URL + f).use { input ->
                        File(part, f).outputStream().use { input.copyTo(it) }
                    }
                }
                paintingsDir(this).deleteRecursively()
                part.renameTo(paintingsDir(this))
            } catch (e: Exception) {
                android.util.Log.w("Koolest", "paintings download failed ($e)")
                part.deleteRecursively()
                false
            }
            ui.post {
                downloading = false
                if (ok) then() else Toast.makeText(this, R.string.paintings_failed, Toast.LENGTH_LONG).show()
                if (settingsScrim.visibility == View.VISIBLE) renderSettings(SCREENSAVER_ROW)
            }
        }.start()
    }

    /**
     * Starts whichever screensaver is set: Koolest's own Gallery is shown directly (some TVs, the TCL, ignore
     * SystemUI's "dream now" entry point); another screensaver is asked for through it.
     */
    private fun testScreensaver() {
        if (galleryOn()) return startActivity(Intent(this, GalleryActivity::class.java))
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator"))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.cant_start_screensaver, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- updates (GitHub releases) ----------
    // Checked once a day from the home screen; a new version is announced once, then waits in settings.
    // The APK streams straight into an install session, so there's no temporary file to clean up.

    @Volatile private var checking = false
    private var asked = false // the running check was asked for from the Updates row, so it shows and reports there
    @Volatile private var updating = false

    private fun myVersion() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    /** The newer version a check found, if any (null again once it's installed). */
    private fun availableUpdate() = prefs.getString("upd_ver", null)?.takeIf { newerVersion(it, myVersion()) }

    private fun checkUpdate(force: Boolean) {
        if (force && checking) asked = true // the daily check is already out: report it here
        if (force) renderSettings(UPDATE_ROW)
        if (checking || !force && System.currentTimeMillis() - prefs.getLong("upd_time", 0) < 24 * 3600_000L) return
        checking = true
        asked = force
        io.execute {
            val latest = try {
                getJson("https://api.github.com/repos/$REPO/releases/latest").getString("tag_name").removePrefix("v")
            } catch (e: Exception) {
                android.util.Log.w("Koolest", "update check failed ($e)")
                null
            }
            if (latest != null) prefs.edit().putString("upd_ver", latest).putLong("upd_time", System.currentTimeMillis()).apply()
            ui.post {
                checking = false
                val force = asked
                val ver = availableUpdate()
                if (ver != null && (force || prefs.getString("upd_told", null) != ver)) {
                    prefs.edit().putString("upd_told", ver).apply()
                    if (!force) Toast.makeText(this, getString(R.string.update_available, ver), Toast.LENGTH_LONG).show()
                } else if (force) {
                    Toast.makeText(this, if (latest == null) R.string.update_check_failed else R.string.up_to_date, Toast.LENGTH_SHORT).show()
                }
                // Only a check asked for from the Updates row redraws it; the daily one mustn't pull focus off another page.
                if (force && settingsScrim.visibility == View.VISIBLE) renderSettings(UPDATE_ROW)
            }
        }
    }

    private fun installUpdate(ver: String) {
        if (updating) return
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.allow_installs, Toast.LENGTH_LONG).show()
            return openSettings(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        }
        updating = true
        renderSettings(UPDATE_ROW)
        val installer = packageManager.packageInstaller
        io.execute {
            val ok = try {
                // Downloaded to a file first (no session left open if it fails), which TVs with no install
                // confirm screen also get, through their own installer.
                val apk = UpdateFile.file(this)
                try {
                    openStream("https://github.com/$REPO/releases/download/v$ver/$APK_NAME").use { input ->
                        apk.outputStream().use { input.copyTo(it) }
                    }
                } catch (e: Exception) {
                    apk.delete()
                    throw e
                }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(packageName)
                // Android 12+ can skip the confirm box when we're the app's installer; otherwise Android asks.
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                // Status messages arrive at this exported activity: only ones naming this session are acted on.
                prefs.edit().putInt("update_session", id).apply()
                installer.openSession(id).use { session ->
                    try {
                        apk.inputStream().use { input ->
                            session.openWrite(APK_NAME, 0, apk.length()).use { out ->
                                input.copyTo(out)
                                session.fsync(out)
                            }
                        }
                    } catch (e: Exception) {
                        session.abandon()
                        throw e
                    }
                    val done = PendingIntent.getActivity(this, 0,
                        Intent(this, MainActivity::class.java).setAction(UPDATE_STATUS),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    session.commit(done.intentSender)
                }
                true
            } catch (e: Exception) {
                android.util.Log.w("Koolest", "update download failed ($e)")
                UpdateFile.file(this).delete()
                false
            }
            ui.post {
                if (!ok) {
                    updating = false
                    Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_LONG).show()
                }
                if (settingsScrim.visibility == View.VISIBLE) renderSettings(UPDATE_ROW)
            }
        }
    }

    /** The install session reports back here: show Android's confirm box, or say why it failed. */
    private fun installStatus(intent: Intent) {
        // Any app can start this activity: only Android's report on the session we opened counts (kept in prefs,
        // in case Koolest was restarted while the install ran).
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (session == -1 || session != prefs.getInt("update_session", -1)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirm != null && tryStart(confirm)) return
            // No confirm screen on this TV (e.g. Xiaomi HyperOS): drop the session, use the TV's own installer.
            try {
                packageManager.packageInstaller.abandonSession(session)
            } catch (e: Exception) {
                // already gone
            }
            prefs.edit().remove("update_session").apply()
            // Only the TV's built-in installer gets the file, not any app that says it opens APKs.
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(UpdateFile.uri(this), UpdateFile.APK_TYPE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val system = packageManager.queryIntentActivities(view, 0)
                .firstOrNull { it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 }
            updating = false
            if (system == null || !tryStart(view.setPackage(system.activityInfo.packageName))) {
                UpdateFile.file(this).delete()
                Toast.makeText(this, R.string.update_install_failed, Toast.LENGTH_LONG).show()
            }
            if (settingsScrim.visibility == View.VISIBLE) renderSettings(UPDATE_ROW)
            return
        }
        updating = false
        prefs.edit().remove("update_session").apply()
        if (status != PackageInstaller.STATUS_SUCCESS) {
            UpdateFile.file(this).delete()
            val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            android.util.Log.w("Koolest", "update install failed: $status $why")
            if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                Toast.makeText(this, R.string.update_install_failed, Toast.LENGTH_LONG).show()
            }
        }
        if (settingsScrim.visibility == View.VISIBLE) renderSettings(UPDATE_ROW)
    }

    // ---------- now playing (top bar) ----------

    private fun homeMusic() = prefs.getBoolean("home_music", true)

    /** Checks what's playing every 2 s while the home screen shows; cheap (one system call), no listener to leak. */
    private val musicTick = object : Runnable {
        override fun run() {
            showNowPlaying()
            showDates() // the Persian date has no TextClock to turn it over at midnight
            ui.postDelayed(this, 2000)
        }
    }

    private var npShown: Track? = null

    /** "g" Gregorian, "fa" Persian (Shamsi), or "both" in the top bar. */
    // OUSWIS adds "gh" (Gregorian and Hijri, the default) and "h" (Hijri only), in the Umm al-Qura calendar.
    private fun barDates() = prefs.getString("bar_dates", "gh")!!

    private fun showDates() {
        val mode = barDates()
        val alone = mode == "fa" || mode == "h"
        val hijri = mode == "gh" || mode == "h"
        findViewById<View>(R.id.date).visibility = if (alone) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.faDate).apply {
            visibility = if (mode == "g") View.GONE else View.VISIBLE
            if (mode == "g") return
            // On its own it takes the weekday; beside the other date, the day and month are enough.
            val fa = if (hijri) android.icu.text.SimpleDateFormat(if (alone) "EEEE d MMMM y G" else "d MMMM y G",
                android.icu.util.ULocale("${if (Locale.getDefault().language == "ar") "ar_SA" else "en"}@calendar=islamic-umalqura;numbers=latn")).format(java.util.Date())
            else android.icu.text.SimpleDateFormat(if (mode == "fa") "EEEE d MMMM" else "d MMMM",
                android.icu.util.ULocale("fa_IR@calendar=persian")).format(java.util.Date())
            // Beside the other date, the dot leads (on the side facing it: the right, when the screen runs right to
            // left) and the Persian is isolated so its own direction doesn't swap them round. A Persian screen gets the
            // Persian comma instead: beside Persian digits the dot reads as a zero ("۲۴ ·" looks like ۲۴۰).
            text = if (!alone) "${if (rtl) "،" else "·"} \u2068$fa\u2069" else fa
            textDirection = if (alone) View.TEXT_DIRECTION_FIRST_STRONG else if (rtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            // The comma hugs the date before it, as Persian punctuation does; the dot keeps its gap.
            val gap = if (!alone && rtl) 0 else dp(6)
            (layoutParams as ViewGroup.MarginLayoutParams).let { if (it.marginStart != gap) layoutParams = it.apply { marginStart = gap } }
        }
    }

    private fun showNowPlaying() {
        val view = findViewById<View>(R.id.nowPlaying)
        val t = if (homeMusic()) nowPlaying(this) else null
        if (t == null) {
            npShown = null
            if (view.visibility == View.VISIBLE) view.animate().alpha(0f).setDuration(200).withEndAction { view.visibility = View.GONE }.start()
            return
        }
        if (npShown?.title != t.title || npShown?.artist != t.artist) {
            findViewById<TextView>(R.id.npTitle).text = t.title
            findViewById<TextView>(R.id.npArtist).text = t.artist
            findViewById<ImageView>(R.id.npArt).apply {
                if (t.art != null) setImageBitmap(t.art) else setImageResource(R.drawable.ic_s_music)
                if (t.art == null) setColorFilter(fg) else clearColorFilter()
                outlineProvider = object : android.view.ViewOutlineProvider() { // round, like the capsule it sits in
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setOval(0, 0, v.width, v.height)
                }
                clipToOutline = true
            }
        }
        npShown = t
        if (view.visibility != View.VISIBLE) {
            view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(300).start()
        }
    }

    // ---------- weather (under the date) ----------
    // Location comes from the public IP (ipwho.is): a TV has no GPS and Android TV no location service.
    // Weather is Open-Meteo. Both are free and keyless. We always fetch Celsius and convert, so
    // switching units needs no refetch. The last reading is kept in prefs and shows instantly.

    private val weatherTick = object : Runnable {
        override fun run() {
            refreshWeather()
            ui.postDelayed(this, 30 * 60_000L)
        }
    }

    private fun refreshWeather() {
        if (prefs.getString("weather", "off") == "off") return
        if (System.currentTimeMillis() - prefs.getLong("wx_time", 0) < 25 * 60_000L && prefs.contains("wx_hum")) return
        io.execute {
            try {
                locate(prefs)
                if (!prefs.contains("geo_lat")) return@execute
                val now = getJson("https://api.open-meteo.com/v1/forecast?latitude=${prefs.getFloat("geo_lat", 0f)}" +
                    "&longitude=${prefs.getFloat("geo_lon", 0f)}&current=temperature_2m,apparent_temperature,is_day,weather_code,relative_humidity_2m,wind_speed_10m").getJSONObject("current")
                prefs.edit()
                    .putFloat("wx_temp", now.getDouble("temperature_2m").toFloat())
                    .putFloat("wx_feel", now.getDouble("apparent_temperature").toFloat())
                    .putBoolean("wx_day", now.getInt("is_day") == 1)
                    .putInt("wx_code", now.getInt("weather_code"))
                    .putInt("wx_hum", now.optInt("relative_humidity_2m", -1))
                    .putFloat("wx_wind", now.optDouble("wind_speed_10m", -1.0).toFloat())
                    .putLong("wx_time", System.currentTimeMillis()).apply()
                ui.post { showWeather() }
            } catch (e: Exception) {
                android.util.Log.w("Koolest", "weather failed ($e)") // keep the last reading; next tick retries
            }
        }
    }

    // An IP's location is wherever the provider routes it, sometimes a whole region off (Rome showing as
    // Sicily), so you can pick the city instead. Open-Meteo's geocoding, also free and keyless.

    private fun manualCity() = prefs.getBoolean("geo_manual", false)

    private class City(val name: String, val where: String, val lat: Float, val lon: Float)

    /** Automatic first, then the search box; a search lists what it found under them. */
    private fun pickCity(query: String = "", found: List<City>? = null, status: String = "") {
        val field = EditText(this).apply {
            id = View.generateViewId()
            setText(query)
            setSelection(query.length)
            hint = getString(R.string.city_hint)
            textSize = 14f
            setTextColor(fg)
            setHintTextColor(Color.argb(120, Color.red(fg), Color.green(fg), Color.blue(fg)))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.argb(80, Color.red(fg), Color.green(fg), Color.blue(fg)))
            }
            setOnEditorActionListener { v, _, _ -> searchCity(v.text.toString().trim()); true }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
            addView(field, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))
            if (status.isNotEmpty()) addView(label(status, 12f).apply { alpha = 0.6f; setPaddingRelative(dp(14), dp(8), 0, 0) })
        }
        val rows = listOf(page(getString(R.string.automatic), if (manualCity()) "" else CHOSEN) {
            prefs.edit().remove("geo_manual").remove("geo_time").remove("wx_time").apply()
            refreshWeather()
            renderSettings(CITY_ROW)
        }) + found.orEmpty().map { c ->
            page(c.name, c.where) {
                prefs.edit().putBoolean("geo_manual", true).putString("geo_city", c.name)
                    .putFloat("geo_lat", c.lat).putFloat("geo_lon", c.lon).remove("wx_time").apply()
                refreshWeather()
                renderSettings(CITY_ROW)
            }
        }
        showPage(getString(R.string.weather_location), rows, if (found.isNullOrEmpty()) 0 else 1, top = top) { renderSettings(CITY_ROW) }
        // showPage pins Up on the first row to itself; here Up goes to the search box.
        settingsList.getChildAt(1).nextFocusUpId = field.id
        if (found.isNullOrEmpty()) field.requestFocus()
        // Results in: put the keyboard away, it would cover them.
        else getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun searchCity(query: String) {
        if (query.isEmpty()) return
        pickCity(query, status = getString(R.string.searching))
        io.execute {
            val found = try {
                val r = getJson("https://geocoding-api.open-meteo.com/v1/search?count=8&format=json" +
                    "&language=${java.util.Locale.getDefault().language}&name=${URLEncoder.encode(query, "UTF-8")}")
                val list = r.optJSONArray("results")
                (0 until (list?.length() ?: 0)).map { i ->
                    val c = list!!.getJSONObject(i)
                    City(c.getString("name"), listOf(c.optString("admin1"), c.optString("country")).filter { it.isNotEmpty() }.joinToString(", "),
                        c.getDouble("latitude").toFloat(), c.getDouble("longitude").toFloat())
                }
            } catch (e: Exception) {
                null
            }
            ui.post {
                // Only if the page is still open: Back may have left it while the search ran.
                if (settingsScrim.visibility != View.VISIBLE || findViewById<TextView>(R.id.settingsTitle).text.toString() != getString(R.string.weather_location)) return@post
                when {
                    found == null -> pickCity(query, status = getString(R.string.search_failed))
                    found.isEmpty() -> pickCity(query, status = getString(R.string.no_places, query))
                    else -> pickCity(query, found)
                }
            }
        }
    }

    private fun showWeather() {
        if (::dash.isInitialized) dashWeather()
        val view = findViewById<View>(R.id.weather)
        val unit = prefs.getString("weather", "off")
        if (unit == "off" || !prefs.contains("wx_temp")) {
            view.visibility = View.GONE
            return
        }
        fun deg(c: Float) = degrees(Math.round(if (unit == "f") c * 9 / 5 + 32 else c))
        val code = prefs.getInt("wx_code", 0)
        findViewById<View>(R.id.weather).contentDescription = weatherWord(this, code)
        findViewById<ImageView>(R.id.wxIcon).setImageResource(weatherIcon(code, prefs.getBoolean("wx_day", true)))
        findViewById<TextView>(R.id.wxTemp).text = deg(prefs.getFloat("wx_temp", 0f)) // the icon says what the sky is doing
        findViewById<TextView>(R.id.wxDesc).text = listOfNotNull(
            if (prefs.contains("wx_feel")) getString(R.string.feels, deg(prefs.getFloat("wx_feel", 0f))) else null,
            cityName(prefs).takeIf { it.isNotEmpty() },
        ).joinToString(getString(R.string.sep))
        view.visibility = View.VISIBLE
    }

    private fun getJson(url: String) = JSONObject(openStream(url).use { it.readBytes().decodeToString() })

    // ---------- OUSWIS Glass home ----------
    // The home screen of OUSWIS Glass TV, laid out like the approved design on the 960 × 540 dp canvas: a top bar
    // (logo, sections, clock and Hijri date), weather and prayer times on the left, the featured spot in the middle,
    // today's matches on the right, a row of films and series, and the favourite apps along the bottom. Every part
    // shows real data or says plainly why it's empty: Open-Meteo for the weather, Umm al-Qura times computed on the
    // TV, ESPN's public football feed, and the person's own Xtream account. Koolest's settings, All apps, remote
    // buttons, Home button service, screensaver and updates are all still there, opened from here.

    private val ouswisIo = Executors.newFixedThreadPool(2)
    /** What the viewer opens (a series' episodes): its own threads, never queued behind the long background work. */
    private val watchIo = Executors.newFixedThreadPool(2)
    private lateinit var dash: FrameLayout
    private var motion: HomeMotion? = null
    private var homePage: FrameLayout? = null
    private var pageOff = 0
    private var pageAnim: android.animation.ValueAnimator? = null
    private fun isInside(v: View, group: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === group) return true; p = p.parent }
        return false
    }

    /** The page glides (a quarter second) just enough to show the item in focus whole; nothing moves if it shows. */
    private fun pageFollow(f: View) {
        val page = homePage ?: return
        var p: android.view.ViewParent? = f.parent
        while (p != null && p !== page) p = p.parent
        if (p == null || dash.height <= 0) return
        val r = android.graphics.Rect()
        f.getDrawingRect(r)
        page.offsetDescendantRectToMyCoords(f, r)
        val screen = dash.height
        var off = pageOff
        // the posters and the bottom bar: the page's foot, so a poster grown in focus and the bar both show whole
        val low = findViewById<View>(R.id.dashRowScroll)?.let { isInside(f, it) } == true || findViewById<View>(R.id.dashDock)?.let { isInside(f, it) } == true
        if (low) off = Int.MAX_VALUE
        else {
            if (r.top < off) off = r.top - dp(12)
            if (r.bottom > off + screen) off = r.bottom - screen + dp(12)
        }
        off = off.coerceIn(0, maxOf(0, page.height - screen))
        if (off == pageOff) return
        val from = pageOff
        pageOff = off
        pageAnim?.cancel()
        pageAnim = android.animation.ValueAnimator.ofInt(from, off).apply {
            duration = 250
            interpolator = EMPH
            addUpdateListener { (page.layoutParams as FrameLayout.LayoutParams).topMargin = -(it.animatedValue as Int); page.requestLayout() }
            start()
        }
    }
    private var motionFocusHooked = false
    private val motionAt = IntArray(2)
    private var dashTab = "home" // home, movies, series, sport
    private var heroAt = 0
    private var dockKey: String? = null
    private var rowShown: String? = null
    @Volatile private var xFetching = false // this screen's own films-and-series fetch is running
    private val navPills = LinkedHashMap<String, TextView>()

    private fun xtream(): XtreamAccount? {
        val server = prefs.getString("x_server", null)?.takeIf { it.isNotBlank() } ?: return null
        return XtreamAccount(server, prefs.getString("x_user", "")!!, prefs.getString("x_pass", "")!!)
    }

    /** Every minute while the home screen shows: the clock's Hijri date, the prayer card, and any data that's due. */
    private val ouswisTick = object : Runnable {
        override fun run() {
            dashDate()
            dashPrayer()
            refreshOuswis(force = false)
            ChannelHints.refreshIfStale(this@MainActivity) // returns at once unless due: every 2 minutes while a match is on
            ui.postDelayed(this, 60_000L)
        }
    }

    /** The featured spot turns to the next title every 9 s while focus isn't on it. */
    private val heroTick = object : Runnable {
        override fun run() {
            val inHero = currentFocus?.let { f -> generateSequence(f) { it.parent as? View }.any { it.id == R.id.dashHero } } == true
            // Turns only once the spot shows the current list (a list just arrived starts at its first title).
            val items = heroItems()
            if (!inHero && items.size > 1 && heroIds == items.joinToString(",") { it.id + it.series }) heroTurn(1, items.size)
            ui.postDelayed(this, 9_000L)
        }
    }

    /** Matches every 10 minutes (5 while one is live), Xtream every 6 hours, or now when [force]d. */
    private fun refreshOuswis(force: Boolean) {
        val now = System.currentTimeMillis()
        val live = OUSWIS_MATCHES.any { it.state == "in" }
        if (force || now - OUSWIS_MATCHES_AT > (if (live) 5 else 10) * 60_000L) {
            OUSWIS_MATCHES_AT = now
            if (OUSWIS_MATCH_STATE != "ok") OUSWIS_MATCH_STATE = "loading"
            dashMatches()
            ChannelHints.refreshIfStale(this) // the Arabic sites: each match's channel, and the teams' Arabic names
            val arabic = Locale.getDefault().language == "ar"
            ouswisIo.execute {
                val list = try { Matches.load(arabic) } catch (e: Throwable) { Matches.lastError = e.toString().take(80); null }
                android.util.Log.i("OUSWIS", "matches: ${list?.size ?: "failed"} ${Matches.lastError}")
                if (list != null) { OUSWIS_ESPN = list; OUSWIS_MATCHES = pickMatches(list); OUSWIS_MATCH_STATE = "ok"; resolveMatchChannels() }
                else if (SiteMatches.matches(ChannelHints.yallaRows()).isNotEmpty()) { OUSWIS_MATCHES = pickMatches(emptyList()); OUSWIS_MATCH_STATE = "ok" }
                else if (OUSWIS_MATCH_STATE != "ok") { OUSWIS_MATCH_STATE = "error"; OUSWIS_MATCHES_AT = now - 8 * 60_000L } // again in 2 minutes
                ui.post { dashMatches(); if (dashTab == "sport") dashRow() }
            }
        }
        val acc = xtream()
        if (acc == null) {
            OUSWIS_MOVIES = emptyList(); OUSWIS_SERIES = emptyList(); OUSWIS_X_STATE = "none"
            dashHero(); dashRow()
        } else if (force || now - OUSWIS_X_AT > 6 * 3600_000L || (OUSWIS_X_STATE == "loading" && !xFetching)) {
            // "loading" with no fetch of this screen's own: the screen that started it was closed (the TV going off
            // and on, or the box changing its display mode, rebuilds the home), its fetch was stopped or its result
            // went to the old screen, and the state stayed "loading" for six hours. Fetch again.
            OUSWIS_X_AT = now
            // the last lists this box received show at once (after a restart or the TV waking): no «loading» while
            // the subscription answers; the fresh lists replace them when they come
            if (OUSWIS_MOVIES.isEmpty() && OUSWIS_SERIES.isEmpty()) loadXCache(acc)
            OUSWIS_X_STATE = if (OUSWIS_MOVIES.isNotEmpty() || OUSWIS_SERIES.isNotEmpty()) "ok" else "loading"
            xFetching = true
            dashHero(); dashRow()
            ouswisIo.execute {
                var error: Throwable? = null
                // the newest additions and as many works drawn from the whole subscription, a new draw at every refresh
                // (Arabic first), so the featured spot and the row change from day to day
                val seed = System.currentTimeMillis()
                val movies = try { Xtream.newest(acc, series = false, limit = 15, random = 15, seed = seed) } catch (e: Throwable) { error = e; null }
                val series = try { Xtream.newest(acc, series = true, limit = 15, random = 15, seed = seed + 1) } catch (e: Throwable) { error = error ?: e; null }
                movies?.let { OUSWIS_MOVIES = it }
                series?.let { OUSWIS_SERIES = it }
                val cached = OUSWIS_MOVIES.isNotEmpty() || OUSWIS_SERIES.isNotEmpty()
                OUSWIS_X_STATE = if (movies == null && series == null && !cached) "error" else "ok"
                if (movies != null || series != null) saveXCache(acc)
                OUSWIS_X_ERROR = error?.let { it.javaClass.simpleName + (it.message?.let { m -> ": " + m.take(80) } ?: "") }.orEmpty()
                if (movies == null && series == null) OUSWIS_X_AT = now - 6 * 3600_000L + 5 * 60_000L // again in 5 minutes (the kept lists show meanwhile)
                android.util.Log.i("OUSWIS", "xtream: ${OUSWIS_MOVIES.size} films, ${OUSWIS_SERIES.size} series, $OUSWIS_X_STATE $OUSWIS_X_ERROR")
                // Show the films and series now: the live channels below can take minutes (or wait on the
                // matches' lock), and the featured spot and the row stayed on "loading" all that time.
                xFetching = false
                ui.post { dashHero(); dashRow() }
                // The live sports channels and their guides, so a match opens its channel at once.
                if (OUSWIS_X_STATE == "ok") try { LiveTv.load(acc); LiveTv.save(liveFile, acc); resolveMatchChannels() } catch (e: Throwable) { android.util.Log.w("OUSWIS", "live: $e") }
                // then the sports channels' guides (which match each plays now), and the matches' channels again with them
                if (OUSWIS_X_STATE == "ok") try { LiveTv.scan(acc); resolveMatchChannels() } catch (e: Throwable) { android.util.Log.w("OUSWIS", "guides: $e") }
            }
        } else {
            dashHero(); dashRow() // a fetch that ended while another screen was showing: show its result here (both skip unchanged rebuilds)
        }
        // The weather (and prayer times) need a place: the IP's, or the city picked in settings.
        if (!prefs.contains("weather")) prefs.edit().putString("weather", "c").apply()
        refreshWeather()
        if (!prefs.contains("geo_lat")) io.execute {
            try { locate(prefs) } catch (e: Exception) { }
            ui.post { dashPrayer(); dashWeather() }
        }
    }

    // ----- building blocks -----

    private val dashBold by lazy { try { resources.getFont(R.font.vazirmatn_bold) } catch (e: Exception) { android.graphics.Typeface.DEFAULT_BOLD } }
    private val dashMedium by lazy { try { resources.getFont(R.font.vazirmatn_medium) } catch (e: Exception) { android.graphics.Typeface.DEFAULT } }
    private val dashRegular by lazy { try { resources.getFont(R.font.vazirmatn_regular) } catch (e: Exception) { android.graphics.Typeface.DEFAULT } }

    private fun at(x: Int, y: Int, w: Int, h: Int) = FrameLayout.LayoutParams(dp(w), dp(h)).apply { leftMargin = dp(x); topMargin = dp(y) }

    /** The design's pixels on a 1920 × 1080 screen, scaled to this screen (the viewer gives the home's sizes in them). */
    private fun px(v: Int) = Math.round(v * maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) / 1920f)
    private fun atPx(x: Int, y: Int, w: Int, h: Int) = FrameLayout.LayoutParams(px(w), px(h)).apply { leftMargin = px(x); topMargin = px(y) }

    private fun txt(text: String, sp: Float, bold: Boolean = false, alpha: Float = 1f, lines: Int = 1) = TextView(this).apply {
        this.text = text
        textSize = sp
        typeface = if (bold) dashMedium else dashRegular // the design's lighter, finer type
        setTextColor(Color.WHITE)
        this.alpha = alpha
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    /** Frosted-looking glass: a violet-to-blue tint, a light top edge, a hairline border. */
    private fun glassBg(radius: Int, strong: Boolean = false) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        if (strong) intArrayOf(0x8C3B2A9A.toInt(), 0x80203A8C.toInt()) else intArrayOf(0x592A1F6E, 0x4D17285E)).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), 0x3DFFFFFF)
    }

    /** The design's gold button. */
    private fun goldPill(radius: Int) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFF6D58E.toInt(), 0xFFD4A64A.toInt())).apply {
        cornerRadius = dp(radius).toFloat()
    }

    /** The design's glass: a dark blue pane with a thin golden rim. */
    private fun goldGlass(radius: Int): android.graphics.drawable.Drawable = frame(radius)

    /**
     * The design's own glass frame (the picture the viewer gave, as a nine-patch: its corners and gold edge keep their
     * size, the middle stretches): its glass filled, or with a clear middle (ring) over a picture. Small corners for
     * small things (posters, the Watch now pill).
     */
    private fun frame(radius: Int, ring: Boolean = false): android.graphics.drawable.Drawable = object : android.graphics.drawable.DrawableWrapper(getDrawable(
        if (radius >= 14) (if (ring) R.drawable.frame_card_ring else R.drawable.frame_card)
        else (if (ring) R.drawable.frame_small_ring else R.drawable.frame_small))!!.mutate()) {
        // the picture's own size is no minimum: a small pill or a bar keeps the size it is laid out at
        override fun getIntrinsicWidth() = -1
        override fun getIntrinsicHeight() = -1
    }

    /** A card's glass: the design's frame, and across it the design's slanting band of golden light. */
    private fun cardGlass(): android.graphics.drawable.Drawable = LayerDrawable(arrayOf(
        frame(16),
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x00F3D08A, 0x00F3D08A, 0x30F3D08A, 0x0AF3D08A, 0x00F3D08A)).apply { cornerRadius = dp(10).toFloat() },
    )).apply { setLayerInset(1, dp(4), dp(4), dp(4), dp(4)) }

    private fun pillBg(radius: Int, on: Boolean) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        if (on) intArrayOf(0xFF7C3AED.toInt(), 0xFF4F46E5.toInt()) else intArrayOf(0x00000000, 0x00000000)).apply {
        cornerRadius = dp(radius).toFloat()
    }

    /**
     * The focus frame on every OUSWIS item, gold as on the design: a 5 dp gold ring with a 2 dp white line inside, and
     * a lift. The white line reads on any picture, and the remote test looks for it on screen.
     */
    private fun glow(v: View, radius: Int, lift: Float = 1.08f, rise: Int = 0, ring: Int = 0xFFE8C26A.toInt(), edge: Int = 5, white: Boolean = true, onFocus: ((Boolean) -> Unit)? = null) {
        v.isFocusable = true
        val r = dp(radius).toFloat()
        val frameRing = LayerDrawable(arrayOf(
            GradientDrawable().apply { cornerRadius = r; setStroke(dp(edge), ring) }, // the design's gold frame
            GradientDrawable().apply { cornerRadius = (r - dp(edge - 2)).coerceAtLeast(0f); setStroke(if (white) dp(2) else 0, Color.WHITE) },
        )).apply { setLayerInset(1, dp(edge - 2), dp(edge - 2), dp(edge - 2), dp(edge - 2)); alpha = 0 }
        v.foreground = frameRing
        v.setOnFocusChangeListener { _, f ->
            onFocus?.invoke(f)
            frameRing.alpha = if (f) 255 else 0
            v.invalidate()
            v.animate().scaleX(if (f) lift else 1f).scaleY(if (f) lift else 1f).translationZ(if (f) dp(if (rise > 0) 14 else 8).toFloat() else 0f)
                .translationY(if (f) -dp(rise).toFloat() else 0f)
                .setDuration(160).setInterpolator(EMPH).start()
        }
    }

    /** The home's gentle movements (Settings → Motion). On by default; off, everything stands still. */
    private val motionOn get() = prefs.getBoolean("home_motion", true)

    /** A soft, slow breathing of [v]'s background (a reminder, never a flash); stops when the view goes away. */
    private fun pulse(v: View) {
        if (!motionOn) return
        val bg = v.background ?: return
        val a = android.animation.ValueAnimator.ofInt(255, 110).apply {
            duration = 1400
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { bg.alpha = it.animatedValue as Int }
        }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { if (!a.isStarted) a.start() }
            override fun onViewDetachedFromWindow(x: View) = a.cancel()
        })
        if (v.isAttachedToWindow) a.start()
    }

    /** A white soft-edged rounded box, drawn once small (scaled up, it stays soft): tinted, the featured spot's glow. */
    private fun softGlow(w: Int, h: Int, blur: Float): Bitmap {
        val b = Bitmap.createBitmap(maxOf(w, 8), maxOf(h, 8), Bitmap.Config.ALPHA_8)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL) }
        Canvas(b).drawRoundRect(blur * 1.4f, blur * 1.4f, b.width - blur * 1.4f, b.height - blur * 1.4f, blur, blur, p)
        return b
    }

    /** The picture's liveliest colour (its most saturated tone among a few averaged patches), brightened for a glow. */
    private fun liveTone(b: Bitmap): Int? = try {
        val small = Bitmap.createScaledBitmap(b, 6, 4, true)
        val hsv = FloatArray(3)
        var best: FloatArray? = null
        for (y in 0 until small.height) for (x in 0 until small.width) {
            Color.colorToHSV(small.getPixel(x, y), hsv)
            val score = hsv[1] * (0.4f + hsv[2])
            if (hsv[2] > 0.15f && (best == null || score > best[1] * (0.4f + best[2]))) best = hsv.copyOf()
        }
        if (small !== b) small.recycle()
        best?.let { Color.HSVToColor(floatArrayOf(it[0], (it[1] * 1.2f).coerceIn(0.45f, 0.95f), 1f)) }
    } catch (e: Exception) { null }

    /** The glow behind the featured spot takes [c], over most of a second when the motion is on. */
    private fun heroGlowTo(c: Int) {
        val g = dash.findViewWithTag<ImageView>("heroGlow") ?: return
        val from = g.imageTintList?.defaultColor ?: HERO_GOLD
        heroGlowAnim?.cancel()
        if (!motionOn || from == c) { g.imageTintList = android.content.res.ColorStateList.valueOf(c); return }
        heroGlowAnim = android.animation.ValueAnimator.ofArgb(from, c).apply {
            duration = 900
            addUpdateListener { g.imageTintList = android.content.res.ColorStateList.valueOf(it.animatedValue as Int) }
            start()
        }
    }
    private var heroGlowAnim: android.animation.ValueAnimator? = null

    /**
     * The weather icon floats up and down a few pixels, slowly (as the design's live icons); stops when it goes away.
     * Moved inside its view (its image matrix), not the view itself, so the screen reads as still to accessibility.
     */
    private fun bob(v: ImageView) = bobImpl(v)

    private fun xCacheFile() = java.io.File(filesDir, "xtream-lists.json")

    /** The newest films and series as last received, kept for the next start (this subscription's only). */
    private fun saveXCache(acc: XtreamAccount) { try {
        fun arr(l: List<XItem>) = org.json.JSONArray().apply {
            l.forEach { x -> put(org.json.JSONObject().put("i", x.id).put("n", x.name).put("p", x.image).put("r", x.rating).put("y", x.year)
                .put("e", x.ext).put("t", x.time).put("b", x.backdrop).put("s", x.series)) }
        }
        xCacheFile().writeText(org.json.JSONObject().put("who", acc.server + "|" + acc.user).put("m", arr(OUSWIS_MOVIES)).put("s", arr(OUSWIS_SERIES)).toString())
    } catch (e: Exception) { } }

    private fun loadXCache(acc: XtreamAccount) { try {
        val o = org.json.JSONObject(xCacheFile().readText())
        if (o.optString("who") == acc.server + "|" + acc.user) {
            fun list(a: org.json.JSONArray) = (0 until a.length()).map { k -> a.getJSONObject(k).let { j ->
                XItem(j.getString("i"), j.getString("n"), j.optString("p"), j.optString("r"), j.optString("y"), j.optString("e"), "", j.optLong("t"), j.optString("b"), j.optBoolean("s"))
            } }
            OUSWIS_MOVIES = list(o.getJSONArray("m")); OUSWIS_SERIES = list(o.getJSONArray("s"))
            android.util.Log.i("OUSWIS", "xtream: ${OUSWIS_MOVIES.size} films, ${OUSWIS_SERIES.size} series from the last time")
        }
    } catch (e: Exception) { } }

    private fun bobImpl(v: ImageView) {
        if (!motionOn) return
        val m = android.graphics.Matrix()
        val src = android.graphics.RectF(); val dst = android.graphics.RectF()
        val a = android.animation.ValueAnimator.ofFloat(dp(2).toFloat(), -dp(3).toFloat()).apply {
            duration = 2600
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener {
                val d = v.drawable ?: return@addUpdateListener
                if (v.width <= 0) return@addUpdateListener
                src.set(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
                dst.set(0f, 0f, v.width.toFloat(), v.height.toFloat())
                m.setRectToRect(src, dst, android.graphics.Matrix.ScaleToFit.CENTER)
                m.postTranslate(0f, it.animatedValue as Float)
                v.scaleType = ImageView.ScaleType.MATRIX
                v.imageMatrix = m
            }
        }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { if (!a.isStarted) a.start() }
            override fun onViewDetachedFromWindow(x: View) = a.cancel()
        })
        if (v.isAttachedToWindow) a.start()
    }

    private fun clip(v: View, radius: Int) {
        v.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, view.width, view.height, dp(radius).toFloat())
        }
        v.clipToOutline = true
    }

    /** A logo or poster off the network, at [px] wide, with its transparency kept (club badges). */
    private fun loadArgb(img: ImageView, url: String, px: Int) {
        if (url.isEmpty()) return
        img.tag = url
        posterIo.execute {
            val b = try { decode(url, px, Bitmap.Config.ARGB_8888) } catch (e: Exception) { null }
            ui.post { if (img.tag == url && b != null) img.setImageBitmap(b) }
        }
    }

    // ----- the screen -----

    private fun buildDash() {
        val content = findViewById<FrameLayout>(R.id.content)
        // Koolest's own home (rail, rows, top bar) stays built but hidden, and can never take the focus: a hidden view
        // still accepts requestFocus, and Koolest's code asks for its buttons and rows in many places (closing a panel,
        // a row loading), which left the remote driving something no one could see.
        for (i in 0 until content.childCount) content.getChildAt(i).let {
            it.visibility = View.GONE
            it.isFocusable = false
            (it as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        dash = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR // placed as on the design; the text inside is still Arabic
            clipChildren = false
            clipToPadding = false
        }
        content.addView(dash, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        HomeBackdrop.home = dash
        // Koolest's full-screen art layer stays off here: posters (with their own lettering) showed behind the top bar.
        hero.visibility = View.GONE
        // The viewer's chosen picture, fixed behind the whole home (silk waves of blue, gold and red): kept as it was
        // given (1376 × 768, almost exactly the screen's 16:9), scaled to fill the screen without stretching; at most a
        // few pixels at its sides fall outside. Nothing else (posters, changing pictures) is drawn behind the home.
        val homeBg = ImageView(this).apply {
            setImageResource(HOME_BGS[homeBgIndex()])
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        homeBgView = homeBg
        android.util.Log.i("OUSWIS", "home bg shown: ${homeBgIndex()}")
        dash.setBackgroundColor(0xFF070F24.toInt())
        dash.addView(homeBg, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // Everything else is on a page taller than the screen (the design's sizes don't fit one 1080p screen): the
        // top (logo, clock, the cards, the featured spot) shows at first; going down to the posters and the bar, the
        // page glides up just enough to show the item in focus, and back down going up.
        val page = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        dash.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) // all on one screen, as the design
        homePage = page; pageOff = 0
        // Its slow drift and its depth as the focus moves (Settings → Look → Motion); still while the panel is open.
        motion?.setOn(false)
        motion = HomeMotion(homeBg, resources.displayMetrics.density) { settingsScrim.visibility == View.VISIBLE }.also { it.setOn(motionOn) }
        if (!motionFocusHooked) {
            motionFocusHooked = true
            window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, f ->
                if (f == null || !::dash.isInitialized || settingsScrim.visibility == View.VISIBLE) return@addOnGlobalFocusChangeListener
                pageFollow(f)
                f.getLocationInWindow(motionAt)
                motion?.focusAt(motionAt[0] + f.width / 2f, motionAt[1] + f.height / 2f, dash.width, dash.height)
            }
        }

        // The top bar, as the design: the name on the left, the date in the middle, the clock large on the right, all
        // clear of the screen's edges.
        page.addView(FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            // the gold play mark before the name, as the design
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_logo_gold) },
                FrameLayout.LayoutParams(px(46), px(46), Gravity.LEFT or Gravity.CENTER_VERTICAL).apply { leftMargin = px(90) })
            addView(txt("", 21f, bold = true).apply {
                text = android.text.SpannableString("OUSWIS Glass TV").apply {
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), 7, 15, 0)
                }
                setTextColor(0xFFF3D9A4.toInt())
                textDirection = View.TEXT_DIRECTION_LTR
                setShadowLayer(dp(6).toFloat(), 0f, dp(2).toFloat(), 0x88000000.toInt())
            }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.LEFT or Gravity.CENTER_VERTICAL).apply { leftMargin = px(148) })
            addView(txt("", 12.5f, alpha = 0.95f).apply { id = R.id.dashDate; gravity = Gravity.CENTER; setTextColor(0xFFF3D9A4.toInt()) },
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            addView(LinearLayout(this@MainActivity).apply {
                id = R.id.dashClock
                gravity = Gravity.BOTTOM
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                // Wi-Fi before the clock (dim while the TV has no network)
                addView(ImageView(context).apply {
                    tag = "dashNet"; scaleType = ImageView.ScaleType.FIT_CENTER
                    imageTintList = android.content.res.ColorStateList.valueOf(0xFFF6E7C1.toInt())
                    setImageResource(R.drawable.rail_wifi)
                },
                    LinearLayout.LayoutParams(px(44), px(44)).apply { rightMargin = px(22); bottomMargin = px(10) })
                addView(TextView(context).apply {
                    tag = "clockTime"
                    textSize = 38f; typeface = dashRegular; setTextColor(0xFFF6E7C1.toInt()); includeFontPadding = false
                    setShadowLayer(dp(8).toFloat(), 0f, dp(2).toFloat(), 0x88000000.toInt())
                })
                addView(TextView(context).apply {
                    tag = "clockAmPm"
                    textSize = 14f; typeface = dashRegular; setTextColor(0xFFF6E7C1.toInt()); alpha = 0.9f
                    setPadding(dp(5), 0, 0, dp(4))
                })
            }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.RIGHT or Gravity.CENTER_VERTICAL).apply { rightMargin = px(80) })
        }, atPx(0, 0, 1920, 130)) // the header, 0–130: the mark from 90, the clock up to 1840
        // Before each adhan (10 minutes): a glass bar at the top, under the clock and clear of the cards (102–152), seen
        // from the sofa: the mosque, «العشاء بعد ٩ دقائق» at 26 px, in a gold frame that glows and breathes softly
        page.addView(LinearLayout(this).apply {
            id = R.id.dashAdhan
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(px(18), 0, px(22), 0)
            elevation = dp(6).toFloat()
            outlineAmbientShadowColor = 0xFFE8C26A.toInt(); outlineSpotShadowColor = 0xFFE8C26A.toInt()
            background = GradientDrawable().apply { cornerRadius = px(25).toFloat(); setColor(0xB30B1430.toInt()); setStroke(px(3), 0xFFE8C26A.toInt()) }
            addView(ImageView(context).apply { setImageResource(R.drawable.prayer_mosque); scaleType = ImageView.ScaleType.FIT_CENTER },
                LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(12) })
            addView(TextView(context).apply {
                tag = "adhanText"; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(26).toFloat())
                setTextColor(0xFFF6D58E.toInt()); typeface = dashBold; maxLines = 1; includeFontPadding = false
            })
            pulse(this)
        }, FrameLayout.LayoutParams(WRAP_CONTENT, px(50)).apply { topMargin = px(102); rightMargin = px(160); gravity = Gravity.TOP or Gravity.RIGHT })

        // The sections, small in the top corner (the design leaves the centre to the clock); the build under them.
        val nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glassBg(16)
            setPadding(dp(3), 0, dp(3), 0)
        }
        listOf("home" to R.string.dash_home, "movies" to R.string.dash_movies, "series" to R.string.dash_series,
            "sport" to R.string.dash_sport, "apps" to R.string.row_apps, "settings" to R.string.cd_settings).forEach { (key, name) ->
            val pill = txt(getString(name), 10.5f, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(9), 0, dp(9), 0)
                setOnClickListener {
                    when (key) {
                        "apps" -> openAllApps()
                        "settings" -> unlock { openLauncherSettings() }
                        else -> setTab(key)
                    }
                }
            }
            pill.id = mapOf("home" to R.id.dashNavHome, "movies" to R.id.dashNavMovies, "series" to R.id.dashNavSeries,
                "sport" to R.id.dashNavSport, "apps" to R.id.dashNavApps, "settings" to R.id.dashNavSettings).getValue(key)
            glow(pill, 13, 1.04f)
            navPills[key] = pill
            nav.addView(pill, LinearLayout.LayoutParams(WRAP_CONTENT, dp(26)).apply { setMargins(dp(1), 0, dp(1), 0) })
        }
        // (as on the design, no section bar on the home: the OUSWIS tile, first in the bottom bar, opens the sections)
        // (the build, the last button and the focus are no longer on the home: Settings → OUSWIS has the build and the buttons)

        // The glass cards: weather, the day's prayers, the matches (live and coming, with their channel).
        page.addView(LinearLayout(this).apply {
            id = R.id.dashWeather
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = cardGlass()
            clip(this, 11)
            glow(this, 11, 1.03f)
            setOnClickListener { unlock { showPanel(); pickCity() } }
        }, atPx(185, 155, 495, 280))
        page.addView(FrameLayout(this).apply {
            id = R.id.dashPrayer
            background = cardGlass()
            clip(this, 11)
            glow(this, 11, 1.03f)
            setOnClickListener { prayerPage() }
        }, atPx(725, 155, 495, 280))
        page.addView(LinearLayout(this).apply {
            id = R.id.dashMatches
            orientation = LinearLayout.VERTICAL
            background = cardGlass()
            clip(this, 11)
            setPadding(dp(8), 0, dp(8), dp(2))
        }, atPx(1265, 155, 495, 280))

        // The large featured spot: the newest films and series of the subscription, by their Arabic name.
        // as on the design, the titles before and after it peek in at its sides
        // (no titles peeking at the sides: one title's card, as the design)
        // A soft light behind the featured spot, in the colour of the picture it shows (gold while the motion is off).
        page.addView(ImageView(this).apply {
            tag = "heroGlow"
            scaleType = ImageView.ScaleType.FIT_XY
            setImageBitmap(softGlow(px(1615) / 4, px(265) / 4, px(24) / 4f))
            imageTintList = android.content.res.ColorStateList.valueOf(HERO_GOLD)
            alpha = 0.75f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, atPx(165, 445, 1615, 265))
        page.addView(FrameLayout(this).apply {
            id = R.id.dashHero
            background = getDrawable(R.drawable.hero_frame) // the viewer's wide glass frame, its gold edge glowing
            foreground = getDrawable(R.drawable.hero_frame_ring) // the same edge over the title's picture
            clipChildren = true
            // a sliding title never shows outside the card (its own bounds clip it, frame and glow included)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setRect(0, 0, v.width, v.height)
            }
            clipToOutline = true
        }, atPx(185, 465, 1575, 225))

        // The posters: the one in focus grows and shows «مشاهدة الآن».
        page.addView(txt("", 11.5f, bold = true).apply { id = R.id.dashRowTitle; visibility = View.GONE }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        page.addView(android.widget.HorizontalScrollView(this).apply {
            id = R.id.dashRowScroll
            isFocusable = false // only its cards are; an empty row is skipped
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            setPadding(0, 0, 0, 0)
            // from the right in Arabic, under the featured spot's text
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            addView(LinearLayout(context).apply { id = R.id.dashRow; clipChildren = false; clipToPadding = false; gravity = Gravity.CENTER_VERTICAL })
        }, atPx(155, 695, 1610, 240)) // the posters 729–901, the one in focus 696–934 (clear of the bar at 945)
        page.addView(txt("", 13f, alpha = 0.8f, lines = 2).apply { id = R.id.dashRowEmpty; gravity = Gravity.CENTER; visibility = View.GONE }, atPx(155, 775, 1610, 80))

        // Bottom: the favourite apps on a wave («مدرج الموجة»), 155–1765 × 938–1080 under the posters (they end at 934):
        // round icons (95 px, 115 in focus) close together in the middle, on a light glass band with a thin gold edge as
        // wide as they are, a still line inside it whose crest follows the focus, and the focused app's name under it.
        page.addView(FrameLayout(this).apply {
            id = R.id.dashDock
            clipChildren = false; clipToPadding = false
            addView(View(context).apply {
                id = R.id.dashDockGlass
                background = GradientDrawable().apply { cornerRadius = px(52).toFloat(); setColor(0x330B1430); setStroke(maxOf(1, px(2)), 0xB3E8C26A.toInt()) }
            }, FrameLayout.LayoutParams(px(400), px(104), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(WaveLine(context).apply { id = R.id.dashWave }, FrameLayout.LayoutParams(px(400), px(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = px(58) })
            addView(LinearLayout(context).apply {
                id = R.id.dashDockRow
                gravity = Gravity.CENTER
                clipChildren = false; clipToPadding = false
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            }, FrameLayout.LayoutParams(MATCH_PARENT, px(104)))
            addView(TextView(context).apply {
                id = R.id.dashDockLabel
                gravity = Gravity.CENTER; maxLines = 2; includeFontPadding = false
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(17).toFloat()); typeface = dashBold; setTextColor(0xFFF6E7C1.toInt())
                setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
            }, FrameLayout.LayoutParams(px(260), WRAP_CONTENT).apply { topMargin = px(105) })
        }, FrameLayout.LayoutParams(px(1610), px(142)).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; topMargin = px(938) }) // 155–1765 × 938–1080

        setTab("home", focus = false)
        ui.removeCallbacks(clockTick); ui.post(clockTick)
        showBuild()
        dashDate(); dashWeather(); dashPrayer(); dashHero(); dashMatches(); dashDock(); showNet(lastNet)
    }

    // ----- key log: what the remote actually sends to this app (Settings → OUSWIS → Last buttons received) -----

    private val keyFile by lazy { java.io.File(filesDir, "keys.log") }
    private val keyStamp = java.text.SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun viewName(v: View?): String = when {
        v == null -> "none"
        v.id != View.NO_ID -> try { resources.getResourceEntryName(v.id) } catch (e: Exception) { v.javaClass.simpleName }
        else -> v.javaClass.simpleName + (v.contentDescription?.let { " \"" + it.toString().take(20) + "\"" } ?: "")
    }

    /** One line in the key log file (newest last; trimmed to the last 400 lines) and in the system log. */
    private fun keyLogLine(text: String) {
        val line = keyStamp.format(java.util.Date()) + "  " + text
        android.util.Log.i("OUSWIS-KEY", line)
        io.execute {
            try {
                keyFile.appendText(line + "\n")
                if (keyFile.length() > 64_000) keyFile.writeText(keyFile.readLines().takeLast(400).joinToString("\n", postfix = "\n"))
            } catch (e: Exception) { }
        }
    }

    private fun logKey(e: KeyEvent) {
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount > 0) return // a held key: its first press is enough
        val name = KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_")
        keyLogLine("${if (e.action == KeyEvent.ACTION_DOWN) "down" else "up  "} ${e.keyCode} $name scan=${e.scanCode} device=${e.deviceId} focus=${viewName(currentFocus)}")
        if (e.action == KeyEvent.ACTION_DOWN && ::dash.isInitialized) {
            lastKey = "$name (${e.keyCode})"
            showBuild()
        }
    }

    private var lastKey = ""

    /** Version and the last button received, under the logo: which build is installed, and whether keys arrive. */
    private fun showBuild() {
        val info = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.dashBuild)?.text = getString(R.string.dash_build, info.versionName, info.longVersionCode.toString()) +
            if (lastKey.isEmpty()) "" else "   ·   " + getString(R.string.dash_last_key, lastKey) + "   ·   " +
                getString(R.string.dash_focus, viewName(currentFocus)) + if (window.decorView.isInTouchMode) "  (touch)" else ""
    }

    /** Settings → OUSWIS → Last buttons received: the newest 60 lines of the key log. */
    private fun keysPage() {
        io.execute {
            val lines = try { if (keyFile.exists()) keyFile.readLines().filter { it.isNotBlank() }.takeLast(60).reversed() else emptyList() } catch (e: Exception) { emptyList() }
            ui.post {
                if (settingsScrim.visibility != View.VISIBLE) return@post
                showPage(getString(R.string.keys_received), listOf(page(getString(R.string.keys_clear)) {
                    io.execute { try { keyFile.delete() } catch (e: Exception) { } }
                    renderSettings(KEYS_ROW)
                }) + (if (lines.isEmpty()) listOf(page(getString(R.string.keys_none)) {}) else lines.map { l ->
                    page(l.substringAfter("  ").substringBefore(" focus="), l.substringBefore("  ") + (l.substringAfter(" focus=", "").takeIf { it.isNotEmpty() }?.let { "  ·  $it" } ?: "")) {}
                }), back = { renderSettings(KEYS_ROW) })
            }
        }
    }

    private fun inDash(v: View): Boolean = ::dash.isInitialized && generateSequence(v) { it.parent as? View }.any { it === dash }

    /** Gives the home's first item focus unless an overlay is open or focus is already somewhere on the home. */
    private fun claimFocus(force: Boolean = false) {
        if (!::dash.isInitialized || settingsScrim.visibility == View.VISIBLE || allApps.visibility == View.VISIBLE) return
        if (!force && currentFocus?.let(::inDash) == true) return
        val target = dashHome()
        // In touch mode (some boxes start in it) a plain requestFocus is refused: ask for it as a key press would.
        val took = target != null && (target.requestFocus() || run { target.isFocusableInTouchMode = true; target.requestFocus() })
        android.util.Log.i("OUSWIS", "focus: ${if (took) resources.getResourceEntryName(target!!.id) else "refused"} (was $currentFocus)")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        keyLogLine("window focus: $hasFocus")
        if (hasFocus && ::dash.isInitialized) dash.post { claimFocus() }
    }

    private fun setTab(tab: String, focus: Boolean = true) {
        dashTab = tab
        for ((k, v) in navPills) v.background = if (k == tab) GradientDrawable().apply { cornerRadius = dp(13).toFloat(); setColor(0x33E8C26A); setStroke(dp(2), 0xFFE8C26A.toInt()) } else null
        dashRow()
        if (focus) firstDashItem()?.requestFocus()
    }

    private fun firstDashItem(): View? = findViewById<LinearLayout>(R.id.dashRow)?.getChildAt(0)

    /** Where focus starts and where Back and Home return: the featured spot's play button, else the Home section. */
    private fun dashHome(): View? = findViewById<View>(R.id.dashPlay)?.takeIf { it.isShown }
        ?: firstDashItem()?.takeIf { it.isShown && it.isFocusable }
        ?: findViewById<View>(R.id.dashWeather)?.takeIf { it.isShown } // high on the screen, so every arrow has somewhere to go
        ?: findViewById(R.id.dashMenu)

    private val clockTick = object : Runnable {
        override fun run() {
            dashClock()
            ui.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 50)
        }
    }

    /** The large clock: "3:50" and «م» (or "15:50" on a 24-hour TV), in Latin digits as on the design. */
    private fun dashClock() {
        if (!::dash.isInitialized) return
        val now = java.time.LocalTime.now()
        val h24 = android.text.format.DateFormat.is24HourFormat(this)
        dash.findViewWithTag<TextView>("clockTime")?.text = now.format(java.time.format.DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm", Locale.US))
        dash.findViewWithTag<TextView>("clockAmPm")?.text = if (h24) "" else now.format(java.time.format.DateTimeFormatter.ofPattern("a", Locale.getDefault()))
        dashDate()
    }

    /** The day by both calendars, as on the design: «الخميس ٣ ديسمبر ٢٠٢٦ · ١٢ جمادى الآخرة ١٤٤٨ هـ». */
    private fun dashDate() {
        val v = findViewById<TextView>(R.id.dashDate) ?: return
        val arabic = Locale.getDefault().language == "ar"
        val now = java.util.Date()
        val loc = android.icu.util.ULocale(if (arabic) "ar_SA@numbers=latn" else "en")
        val day = android.icu.text.SimpleDateFormat("EEEE", loc).format(now)
        val greg = android.icu.text.SimpleDateFormat("d MMMM y", loc).format(now) + if (arabic) " م" else ""
        val hijri = android.icu.text.SimpleDateFormat("d MMMM y G",
            android.icu.util.ULocale("${if (arabic) "ar_SA" else "en"}@calendar=islamic-umalqura;numbers=latn")).format(now)
        v.text = "$day $hijri / $greg" // as the design: «الجمعة 25 جمادى الآخرة 1448 هـ / 4 ديسمبر 2026 م»
    }

    /** The weather card: its title, the city, the sky's picture, the temperature large and the sky in words. */
    private fun dashWeather() {
        val card = findViewById<LinearLayout>(R.id.dashWeather) ?: return
        card.removeAllViews()
        card.addView(cardTitle(getString(R.string.weather)), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (!prefs.contains("wx_temp")) {
            card.addView(txt(getString(R.string.dash_weather_empty), 11f, alpha = 0.8f, lines = 3).apply { gravity = Gravity.CENTER; setPadding(dp(10), dp(14), dp(10), 0) })
            return
        }
        val code = prefs.getInt("wx_code", 0)
        card.contentDescription = weatherWord(this, code)
        // the city in the title («الطقس - جدة»), as the design
        (card.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.let { (it as? TextView)?.text = getString(R.string.weather) + " - " + cityName(prefs) }
        // as the design: the sky's picture on the left, the temperature large, the sky in words and humidity and wind
        // on the right
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(ImageView(context).apply { setImageResource(weatherPicture(code)); scaleType = ImageView.ScaleType.FIT_CENTER; bob(this) },
                LinearLayout.LayoutParams(0, dp(84), 0.9f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.RIGHT
                addView(txt(String.format(Locale.US, "%d°C", Math.round(prefs.getFloat("wx_temp", 0f))), 30f).apply {
                    gravity = Gravity.RIGHT; textDirection = View.TEXT_DIRECTION_LTR; setTextColor(0xFFF6E7C1.toInt()); includeFontPadding = false
                })
                addView(txt(weatherWord(this@MainActivity, code), 14f, bold = true).apply { gravity = Gravity.RIGHT })
                // humidity and wind, from the same reading (left out when the service didn't give them)
                val hum = prefs.getInt("wx_hum", -1); val wind = prefs.getFloat("wx_wind", -1f)
                if (hum >= 0 && wind >= 0) addView(txt(String.format(Locale.US, getString(R.string.wx_hum_wind), hum, Math.round(wind)), 9f).apply {
                    gravity = Gravity.RIGHT; setTextColor(0xFFF3D9A4.toInt()); setPadding(0, dp(4), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.3f))
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { setMargins(dp(10), 0, dp(14), dp(4)) })
    }

    /** A card's title, as on the design: centred, light gold, a thin line under it. */
    private fun cardTitle(text: String, compact: Boolean = false) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(txt(text, 13f, bold = true).apply { gravity = Gravity.CENTER; setTextColor(0xFFF3D9A4.toInt()); letterSpacing = 0.04f; setPadding(0, dp(if (compact) 4 else 6), 0, dp(if (compact) 1 else 3)) })
        addView(View(context).apply { setBackgroundColor(0x40E8C26A) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { setMargins(dp(14), 0, dp(14), dp(if (compact) 1 else 3)) })
    }

    /**
     * The design's picture for the sky now (Open-Meteo's code): clear, partly cloudy, cloudy, rain; the night ones after
     * Maghrib and before Fajr (today's prayer times; the weather service's day flag when they aren't known). Snow and
     * fog have no picture of their own: cloudy. Dust has a picture but the weather service never reports dust.
     */
    private fun weatherPicture(code: Int): Int {
        val night = nightNow() ?: !prefs.getBoolean("wx_day", true)
        return when (code) {
            0, 1 -> if (night) R.drawable.wx_night_clear else R.drawable.wx_clear
            2 -> if (night) R.drawable.wx_night_cloudy else R.drawable.wx_partly
            in 51..67, in 80..82, in 95..99 -> R.drawable.wx_rain
            else -> if (night) R.drawable.wx_night_cloudy else R.drawable.wx_cloudy
        }
    }

    /** True from Maghrib to Fajr by today's prayer times; null while the place isn't known. */
    private fun nightNow(): Boolean? {
        if (!prefs.contains("geo_lat")) return null
        val now = java.time.ZonedDateTime.now()
        val d = now.toLocalDate()
        val t = PrayerTimes.compute(d, prefs.getFloat("geo_lat", 0f).toDouble(), prefs.getFloat("geo_lon", 0f).toDouble(), now.offset.totalSeconds / 3600.0, isRamadan(d))
        val m = now.hour * 60 + now.minute
        return m < t[0] || m >= t[4]
    }

    private fun prayerTimes(): Triple<java.time.LocalDate, IntArray, Int>? {
        if (!prefs.contains("geo_lat")) return null
        val now = java.time.ZonedDateTime.now()
        val tz = now.offset.totalSeconds / 3600.0
        var date = now.toLocalDate()
        fun calc(d: java.time.LocalDate) = PrayerTimes.compute(d, prefs.getFloat("geo_lat", 0f).toDouble(), prefs.getFloat("geo_lon", 0f).toDouble(), tz, isRamadan(d))
        var times = calc(date)
        var next = PrayerTimes.next(times, now.hour * 60 + now.minute)
        if (next < 0) { date = date.plusDays(1); times = calc(date); next = 0 } // after Isha: tomorrow's Fajr
        return Triple(date, times, next)
    }

    private val prayerNames by lazy { listOf(R.string.prayer_fajr, R.string.prayer_sunrise, R.string.prayer_dhuhr, R.string.prayer_asr, R.string.prayer_maghrib, R.string.prayer_isha).map(::getString) }

    private fun clock(min: Int): String = java.time.LocalTime.of(min / 60 % 24, min % 60).format(
        java.time.format.DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", Locale.getDefault()))

    /** The day's five prayers (sunrise left out), the coming one marked in gold; a mosque beside them. */
    private fun adhanAlertOn() = prefs.getBoolean("adhan_alert", true)
    /** Test only (the emulator's «ouswis_adhan» extra): the bar shown at any hour, to be looked at. */
    private var adhanPreview = false

    private fun dashPrayer() {
        val card = findViewById<FrameLayout>(R.id.dashPrayer) ?: return
        card.removeAllViews()
        card.addView(cardTitle(getString(R.string.row_prayer)), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
        val p = prayerTimes()
        if (p == null) {
            card.addView(txt(getString(R.string.dash_prayer_empty), 11f, alpha = 0.8f, lines = 2).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).apply { setMargins(dp(8), dp(18), dp(8), 0) })
            return
        }
        val (date, times, next) = p
        // How long until the coming prayer (as on the design: the prayer and the time left), under the mosque; in its
        // last 10 minutes the coming prayer's line glows softly, as a gentle reminder that the adhan is near.
        val now = java.time.ZonedDateTime.now()
        val left = times[next] + (if (date.isAfter(now.toLocalDate())) 1440 else 0) - (now.hour * 60 + now.minute)
        val near = left in 0..10
        // the bar under the clock: in the last 10 minutes before the adhan, gone at its time (or when turned off)
        findViewById<View>(R.id.dashAdhan)?.let { bar ->
            val on = adhanPreview || adhanAlertOn() && left in 1..10 && next != 1 // (no adhan at sunrise)
            if (on) bar.findViewWithTag<TextView>("adhanText")?.text = getString(R.string.adhan_in, prayerNames[next], if (adhanPreview) 9 else left)
            bar.visibility = if (on) View.VISIBLE else View.GONE
        }
        // As the design: the mosque on the left; on the right the coming prayer and its time in gold, the time left,
        // then the day's times (the coming one in a gold frame).
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(ImageView(context).apply { setImageResource(R.drawable.prayer_mosque); scaleType = ImageView.ScaleType.FIT_CENTER },
                LinearLayout.LayoutParams(0, MATCH_PARENT, 0.75f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LOCALE
                addView(txt(getString(R.string.prayer_named, prayerNames[next], clock(times[next])), 11f, bold = true).apply {
                    gravity = Gravity.CENTER; setTextColor(0xFFF6D58E.toInt())
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                val leftText = if (left >= 60) String.format(Locale.US, getString(R.string.prayer_in_hm), left / 60, left % 60) else String.format(Locale.US, getString(R.string.prayer_in_m), maxOf(left, 0))
                addView(txt("$leftText  ›", 8.5f).apply { tag = "prayerLeft"; gravity = Gravity.CENTER; setTextColor(0xFFF3D9A4.toInt()) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                for (i in listOf(0, 2, 3, 4, 5)) { // الفجر، الظهر، العصر، المغرب، العشاء
                    val on = i == next
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_LOCALE // the name first as the language reads, the time after it
                        setPadding(dp(6), 0, dp(6), 0)
                        if (on) background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(if (near) 0x55E8C26A else 0x33E8C26A); setStroke(dp(1), 0xCCE8C26A.toInt()) }
                        if (on && near) { tag = "prayerNear"; pulse(this) }
                        addView(txt(prayerNames[i], 8.5f, bold = on).apply { if (on) setTextColor(0xFFF6D58E.toInt()) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        addView(txt(clock(times[i]), 8.5f, bold = on).apply { textDirection = View.TEXT_DIRECTION_RTL; if (on) setTextColor(0xFFF6D58E.toInt()) })
                    }, LinearLayout.LayoutParams(MATCH_PARENT, dp(13)).apply { topMargin = dp(1) })
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.25f))
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { setMargins(dp(8), dp(31), dp(10), dp(5)) })
    }

    /** All of today's times, in the settings panel. */
    private fun prayerPage() {
        val p = prayerTimes() ?: return unlock { showPanel(); pickCity() }
        val (date, times, next) = p
        showPanel()
        showPage(getString(R.string.row_prayer), (0 until PrayerTimes.COUNT).map { i ->
            page(prayerNames[i] + if (i == next) "  ·  " + getString(R.string.prayer_next) else "", clock(times[i])) {}
        } + page(getString(R.string.prayer_method), cityName(prefs) + "  " + date) {}, next, back = { closeLauncherSettings() })
    }

    /** Up to six titles for the featured spot: the newest films and series, taken in turn. */
    private fun heroItems(): List<XItem> {
        val out = ArrayList<XItem>()
        val films = OUSWIS_MOVIES.filterNot { Titles.isPersian(it.name) }
        val series = OUSWIS_SERIES.filterNot { Titles.isPersian(it.name) } // no Persian titles on the home (the viewer's choice)
        for (i in 0 until 3) { films.getOrNull(i)?.let(out::add); series.getOrNull(i)?.let(out::add) }
        // Arabic works first (an Arabic name), the rest after them, each group in its order
        return out.distinctBy { Titles.workKey(it.name) }.sortedBy { if (Titles.hasArabic(it.name)) 0 else 1 }
    }

    /** A message where content would be, with an optional button. */
    private fun emptyNote(parent: FrameLayout, message: String, button: String? = null, action: (() -> Unit)? = null) {
        parent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(txt(message, 13f, lines = 2, alpha = 0.92f).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) })
            if (button != null && action != null) addView(txt(button, 13f, bold = true).apply {
                id = R.id.dashPlay
                gravity = Gravity.CENTER
                background = pillBg(18, true)
                setPadding(dp(20), 0, dp(20), 0)
                glow(this, 18)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, dp(32)).apply { topMargin = dp(8) })
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun xtreamNote(): String = when (OUSWIS_X_STATE) {
        "loading" -> getString(R.string.dash_loading)
        "error" -> getString(R.string.dash_x_error) + if (OUSWIS_X_ERROR.isNotEmpty()) "\n" + OUSWIS_X_ERROR else ""
        else -> getString(R.string.dash_x_empty)
    }

    private var heroShown: String? = null
    private val heroWide = java.util.concurrent.ConcurrentHashMap<String, String>() // a title's wide backdrop from its page
    private var heroIds = ""

    /** Rebuilds the featured spot only when what it shows changed, keeping focus in it if it was there. */
    private fun dashHero() {
        val hero = findViewById<FrameLayout>(R.id.dashHero) ?: return
        val items = heroItems()
        val ids = items.joinToString(",") { it.id + it.series }
        if (ids != heroIds) { heroIds = ids; heroAt = 0 } // a new list: from its first (Arabic first) title
        val key = "${xtream()?.server}|$OUSWIS_X_STATE|$OUSWIS_X_ERROR|$heroAt|$ids"
        if (key == heroShown && hero.childCount > 0) return
        if (heroShown?.isNotEmpty() == true && heroShown?.endsWith(ids) == false) android.util.Log.i("OUSWIS", "hero list: $heroShown -> $key")
        heroShown = key
        val hadFocus = hero.hasFocus()
        hero.removeAllViews()
        buildHero(hero, items)
        if (hadFocus) dashHome()?.requestFocus()
    }

    private fun buildHero(hero: FrameLayout, items: List<XItem>) {
        if (xtream() == null) {
            emptyNote(hero, getString(R.string.dash_x_none), getString(R.string.xtream_account)) { unlock { showPanel(); xtreamPage() } }
            return
        }
        if (items.isEmpty()) {
            if (OUSWIS_X_STATE == "error") emptyNote(hero, xtreamNote(), getString(R.string.try_again)) { refreshOuswis(force = true) }
            else emptyNote(hero, xtreamNote())
            return
        }
        heroAt %= items.size
        val x = items[heroAt]
        for (side in listOf(-1, 1)) dash.findViewWithTag<ImageView>("heroPeek$side")?.let { peek ->
            val other = if (items.size > 1) items[(heroAt + side + items.size) % items.size] else null
            peek.setImageDrawable(null)
            peek.visibility = if (other == null) View.INVISIBLE else View.VISIBLE
            other?.let { o -> loadArgb(peek, o.backdrop.ifEmpty { o.image }, dp(80)) }
        }
        android.util.Log.i("OUSWIS", "hero: ${x.name} (${heroAt + 1}/${items.size})")
        // The title's picture fills the whole card: its wide backdrop (the list's, else the one its own page in the
        // panel gives), else its poster; never an empty card.
        // The title (its picture, its name, Watch now) in one box inside the frame's gold edge, clipped to it: Left and
        // Right slide it out and the next title in, inside the same frame, which stays still.
        val box = FrameLayout(this).apply { tag = "heroSlide"; clip(this, 10) }
        hero.addView(box, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { setMargins(dp(7), dp(7), dp(7), dp(7)) })
        // the title's picture across the whole banner, faded dark towards the name on the left
        val bg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(bg, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) // across the whole banner
        val acc = xtream()
        posterIo.execute {
            val wide = x.backdrop.ifEmpty { heroWide.getOrPut(x.id + x.series) { acc?.let { a -> try { Xtream.backdrop(a, x.id, x.series) } catch (e: Exception) { "" } }.orEmpty() } }
            var b: Bitmap? = null
            for (url in listOf(wide, x.image)) {
                if (url.isEmpty()) continue
                b = try { decode(url, dp(900), Bitmap.Config.ARGB_8888) } catch (e: Exception) { null }
                if (b != null) break
            }
            val tone = b?.let { liveTone(it) }
            ui.post {
                if (bg.isAttachedToWindow && b != null) bg.setImageBitmap(b)
                if (bg.isAttachedToWindow) heroGlowTo(if (motionOn) tone ?: HERO_GOLD else HERO_GOLD)
            }
        }
        // A fixed, soft dark fade from the name (left) into the picture, which shows clear on the right.
        box.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF2070F24.toInt(), 0xE6070F24.toInt(), 0xB3070F24.toInt(), 0x59070F24, 0x14070F24, 0x00070F24, 0x26070F24))
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // the name large on the left, and under it the kind, the year and the rating
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val shownName = shownName(x)
            addView(txt(shownName, if (shownName.length > 24) 22f else 28f, bold = true).apply {
                gravity = Gravity.CENTER; setTextColor(0xFFF6E2B0.toInt()); setShadowLayer(dp(6).toFloat(), 0f, dp(2).toFloat(), 0xAA000000.toInt())
            })
            val meta = listOfNotNull(getString(if (x.series) R.string.dash_series_one else R.string.dash_movie_one), x.year.takeIf { it.isNotEmpty() },
                x.rating.takeIf { it.isNotEmpty() }?.let { "★ $it" }).joinToString(getString(R.string.sep))
            addView(txt(meta, 14f).apply { gravity = Gravity.CENTER; setTextColor(0xFFEDE3CC.toInt()) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
        }, FrameLayout.LayoutParams(px(760), WRAP_CONTENT, Gravity.LEFT or Gravity.CENTER_VERTICAL).apply { leftMargin = px(50) })
        // the design's Watch now, gold, on the right (OK anywhere on the card plays the title)
        box.addView(txt(getString(R.string.dash_watch), 15f, bold = true).apply {
            gravity = Gravity.CENTER; setTextColor(0xFFF6E7C1.toInt()); background = frame(9)
        }, FrameLayout.LayoutParams(px(270), px(66), Gravity.RIGHT or Gravity.CENTER_VERTICAL).apply { rightMargin = px(50) })
        // The whole card is the button: OK plays the title; Right slides in the next title, Left the one before.
        hero.addView(FrameLayout(this).apply {
            id = R.id.dashPlay
            nextFocusDownId = R.id.dashFirst
            contentDescription = shownName(x) + " · " + getString(R.string.dash_watch)
            glow(this, 18, 1f)
            setOnClickListener { openItem(x) }
            setOnKeyListener { _, code, e ->
                val step = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
                if (step == 0 || items.size < 2) return@setOnKeyListener false
                if (e.action == KeyEvent.ACTION_DOWN) { android.util.Log.i("OUSWIS", "hero key: step=$step of ${items.size} at=$heroAt sliding=$heroSliding"); heroTurn(step, items.size) }
                true
            }
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun shownName(x: XItem) = Titles.arabicName(x.name)

    /**
     * The next (+1) or the previous (-1) title in the same frame: the shown one slides out, the new one slides in
     * from the other side (a fifth of a second each way).
     */
    private fun heroTurn(step: Int, size: Int) {
        val hero = findViewById<FrameLayout>(R.id.dashHero) ?: return
        // a key during a slide (or the 9-second turn) never gets lost: the slide in progress ends where it is
        if (heroSliding) { hero.findViewWithTag<View>("heroSlide")?.animate()?.cancel(); heroSliding = false }
        val old = hero.findViewWithTag<View>("heroSlide")
        heroAt = (heroAt + step + size) % size
        android.util.Log.i("OUSWIS", "hero turn: to ${heroAt + 1}/$size box=${old?.width}")
        if (old == null || old.width == 0) { dashHero(); return }
        // Right: the shown title leaves to the left and the next comes in from the right; Left: the other way
        val dir = -step
        val w = old.width * 0.6f
        heroSliding = true
        ui.postDelayed({ heroSliding = false }, 700) // never stuck, whatever happens to the animation
        old.animate().translationX(dir * w).alpha(0f).setDuration(170).setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
            dashHero()
            val now = hero.findViewWithTag<View>("heroSlide")
            if (now == null) { heroSliding = false; return@withEndAction }
            now.translationX = -dir * w
            now.animate().translationX(0f).setDuration(220).setInterpolator(EMPH).withEndAction { heroSliding = false }.start()
            ui.postDelayed({ now.translationX = 0f; now.alpha = 1f }, 600) // in place whatever stopped the slide
        }.start()
    }
    private var heroSliding = false

    /**
     * A match: the channel the Arabic sites (Yallakora, then Filgoal) say carries it, found in the viewer's Xtream
     * subscription, plays at once in the built-in player, its best copy first and the others in the player's quality
     * list. Unknown (or not in the subscription): a line says so; never a list of channels.
     */
    private fun openMatch(m: Match) {
        val acc = xtream() ?: return unlock { showPanel(); xtreamPage() }
        val asked = SystemClock.elapsedRealtime()
        // Worked out ahead (resolveMatchChannels): the player opens at once on the match's channel, no panel.
        OUSWIS_MATCH_OPTS[m.key]?.takeIf { it.channels.isNotEmpty() && !testStall }?.let { o ->
            if (early(m)) return startsPage(m, o.channels, o)
            logMatchOpen(m, o, asked)
            return playChannel(m, o.channels)
        }
        // Never a press without an answer: at once a page with the match and its channel while the channel is found.
        val title = "${m.home} × ${m.away}"
        showPanel()
        showPage(title, listOf(page(getString(R.string.match_opening), channelLabel(m)) {}), back = { matchWanted = null; closeLauncherSettings() })
        matchWanted = m
        // never more than 10 seconds of waiting: then why (as far as known) and «إعادة المحاولة». (By a token of this
        // page, not its title: nothing but another page or another press stops it.)
        matchWaitTitle = title
        val wait = ++matchWait
        ui.postDelayed({
            if (wait != matchWait || settingsScrim.visibility != View.VISIBLE) return@postDelayed
            matchWanted = null
            matchOpening = false // (a retry starts a fresh look-up; the late one's answer is left unused)
            val o = OUSWIS_MATCH_OPTS[m.key]
            val why = when {
                LiveTv.channels.isEmpty() -> getString(R.string.match_wait_list)
                o == null -> getString(R.string.match_wait_unknown)
                o.source == "rejected" || o.source == "taken" -> getString(R.string.match_all_other)
                o.names.isEmpty() && o.channels.isEmpty() -> getString(R.string.match_site_no_channel)
                o.channels.isEmpty() -> getString(R.string.match_not_in_subscription)
                else -> getString(R.string.match_wait_unknown)
            }
            val carrier = carrierOf(m)
            android.util.Log.i("OUSWIS", "match wait: 10 s, carrier=${carrier.orEmpty()}, ${if (carrier != null) "" else why}")
            matchLogAdd(m, o, SystemClock.elapsedRealtime() - asked, carrier?.let { getString(R.string.match_carrier, it) } ?: why)
            if (carrier != null) {
                // (the table knows who carries it: its line, its nearest channel to open now, and «إعادة المحاولة»)
                val near = LiveTv.nearest(Carriers.forCompetition(m.competition))
                showPage(title, listOfNotNull(page(startsLine(m, carrier)) { closeLauncherSettings() },
                    near.takeIf { it.isNotEmpty() }?.let { page(getString(R.string.match_open_nearest, carrier)) { closeLauncherSettings(); playChannel(m, it) } },
                    page(getString(R.string.xtream_retry)) { openMatch(m) }), focus = 1, back = { closeLauncherSettings() })
                return@postDelayed
            }
            showPage(title, listOf(page(why) { closeLauncherSettings() }, page(getString(R.string.xtream_retry)) { openMatch(m) }), focus = 1, back = { closeLauncherSettings() })
        }, 10_000)
        // one look-up at a time (this press is answered when the one under way ends); one that never answered (a
        // stalled read) no longer blocks every later press
        if (matchOpening && asked - matchOpeningAt < 25_000) return
        matchOpening = true; matchOpeningAt = asked
        ChannelHints.refreshIfStale(this)
        ouswisIo.execute {
            val result = try {
                LiveTv.restore(liveFile, acc) // (the list kept from the last time: no waiting on the panel's long list)
                if (LiveTv.channels.isEmpty()) { LiveTv.load(acc); LiveTv.save(liveFile, acc) } // (a fresh one comes in the background)
                // the sites' answer, when they are being read now (at most 3 seconds: the press must open quickly)
                while (SystemClock.elapsedRealtime() - asked < 3_000) {
                    ChannelHints.refreshIfStale(this)
                    if (!ChannelHints.busy()) break
                    Thread.sleep(150)
                }
                if (testStall) Thread.sleep(30_000)
                // never the channel another match at the same time has (unless the guide says it's this one)
                val mine = HashMap(OUSWIS_MATCH_OPTS).apply { put(m.key, LiveTv.options(this@MainActivity, m)) }
                LiveTv.spread(OUSWIS_MATCHES.let { l -> if (l.any { it.key == m.key }) l else l + m }, mine)
                mine[m.key]
            } catch (e: Throwable) {
                android.util.Log.w("OUSWIS", "match channels: $e")
                matchLogAdd(m, null, SystemClock.elapsedRealtime() - asked, e.javaClass.simpleName)
                null
            }
            ui.post {
                matchOpening = false
                if (matchWanted === m) matchWait++ // answered in time: the 10-second limit no longer applies
                if (isFinishing) return@post
                resolveMatchChannels() // everything is loaded now: the other matches' channels too
                // (pressed before its time: the page with its time first; the open is logged when its button opens it)
                if (result != null && !(result.channels.isNotEmpty() && early(m))) logMatchOpen(m, result, asked)
                // another match pressed meanwhile: that one now (everything is loaded: at once)
                val want = matchWanted
                if (want != null && want.key != m.key) { openMatch(want); return@post }
                // the viewer went back from the waiting page: nothing opens behind their back
                if (want == null || settingsScrim.visibility != View.VISIBLE || findViewById<TextView>(R.id.settingsTitle).text.toString() != title) return@post
                matchWanted = null
                when {
                    result != null && result.channels.isNotEmpty() && early(m) -> startsPage(m, result.channels, result)
                    result != null && result.channels.isNotEmpty() -> { closeLauncherSettings(); playChannel(m, result.channels) }
                    // the table names its broadcaster: never «not known»; its nearest channel to open anyway
                    carrierOf(m) != null -> startsPage(m, LiveTv.nearest(Carriers.forCompetition(m.competition)), result)
                    // only when the channel is unknown: a panel that says why (the site named none, or the subscription lacks it)
                    result == null -> { showPanel(); showPage(title, listOf(page(getString(R.string.dash_x_error), getString(R.string.try_again)) { closeLauncherSettings(); openMatch(m) }), back = { closeLauncherSettings() }) }
                    result.source == "none-rights" -> { showPanel(); showPage(title, listOf(page(getString(R.string.match_rights_channel, result.names.joinToString(" / "))) { closeLauncherSettings() },
                        page(getString(R.string.match_not_in_subscription)) { closeLauncherSettings() }, closestLine(result.names)), back = { closeLauncherSettings() }) }
                    // every channel of the broadcaster shows something else (or is taken by another match at the same time)
                    result.source == "rejected" || result.source == "taken" -> { showPanel(); showPage(title, listOf(page(getString(R.string.match_all_other)) { closeLauncherSettings() },
                        page(result.trace.substringAfter(" · ").take(90)) { closeLauncherSettings() }), back = { closeLauncherSettings() }) }
                    result.names.isEmpty() -> { showPanel(); showPage(title, listOf(page(getString(R.string.match_site_no_channel)) { closeLauncherSettings() }), back = { closeLauncherSettings() }) }
                    // one short line each (a row is one line: a title with a long value beside it was squeezed out)
                    else -> { showPanel(); showPage(title, listOf(page(getString(R.string.match_site_channel, result.names.joinToString(" / "))) { closeLauncherSettings() },
                        page(getString(R.string.match_not_in_subscription)) { closeLauncherSettings() }, closestLine(result.names)), back = { closeLauncherSettings() }) }
                }
            }
        }
    }

    /**
     * Under «not in your subscription»: how many sports channels were read from it, and the nearest names it has (same
     * first word, e.g. every "STC …" one), so the viewer can see what the app looked through.
     */
    private fun closestLine(names: List<String>) = run {
        val words = names.mapNotNull { n -> ChannelHints.hintKey(n).takeIf { it.length >= 3 }?.let { k -> Regex("^[a-z]+|^\\p{L}+").find(k)?.value?.take(5) } }.toSet()
        val near = LiveTv.channels.filter { c -> val k = ChannelHints.hintKey(c.name); words.any { w -> w.isNotEmpty() && k.contains(w) } }
            .map { LiveMatch.shown(it.name) }.distinct().take(3)
        page(getString(R.string.match_sports_read, LiveTv.channels.size), near.joinToString(" / ").ifEmpty { "—" }) { closeLauncherSettings() }
    }

    private val liveFile by lazy { java.io.File(filesDir, "live-sports.tsv") }
    private var matchOpening = false
    private var matchOpeningAt = 0L
    private var matchWanted: Match? = null
    private var matchWait = 0
    private var matchWaitTitle = ""
    /** Test only (the emulator's «ouswis_stall» extra): a match's look-up that never answers. */
    private var testStall = false

    private fun logMatchOpen(m: Match, o: LiveTv.Options, asked: Long) {
        android.util.Log.i("OUSWIS", checkLine(m, o))
        android.util.Log.i("OUSWIS", "match open: ${SystemClock.elapsedRealtime() - asked} ms spread=${if (o.guessed) "unsure" else if (o.source == "guide") "guide" else "-"} id=${m.key} source=${o.source} site=${o.names.joinToString(" / ")} names=${o.channels.joinToString(" / ") { it.name }}")
        matchLogAdd(m, o, SystemClock.elapsedRealtime() - asked)
    }

    /**
     * Settings → OUSWIS → the matches' log: the last 10 presses on a match, each with where its channel came from, the
     * name expected and the channel found (or why none), so the viewer can see on the TV where a match went wrong.
     */
    private val matchLogFile by lazy { java.io.File(filesDir, "match-log.txt") }

    private fun matchLogAdd(m: Match, o: LiveTv.Options?, ms: Long, error: String = "") {
        val at = java.time.LocalTime.now().let { clock(it.hour * 60 + it.minute) }
        val src = when (o?.source) {
            "site" -> getString(R.string.match_src_site); "guide" -> getString(R.string.match_src_guide); "kooora" -> getString(R.string.match_src_kooora)
            "rights", "none-rights" -> getString(R.string.match_src_rights); null -> getString(R.string.match_src_failed)
            else -> getString(R.string.match_src_none)
        }
        val named = o?.names?.joinToString(" / ").orEmpty().ifEmpty { "—" }
        val found = when {
            o == null && error.isNotEmpty() && error.any { it in '\u0600'..'\u06FF' || it == ' ' } -> error
            o == null -> getString(R.string.dash_x_error) + if (error.isNotEmpty()) " ($error)" else ""
            o.channels.isNotEmpty() -> LiveMatch.shown(o.channels[0].name)
            o.names.isEmpty() -> getString(R.string.match_site_no_channel)
            else -> getString(R.string.match_not_in_subscription)
        }
        // where the channel's number came from: Yallakora, Filgoal, Kooora, the guide, the rights holder, or unsettled
        val number = when {
            o == null || o.channels.isEmpty() -> ""
            o.guessed -> " · " + getString(R.string.match_number_guessed)
            else -> " · " + getString(R.string.match_number_from, when {
                o.origin == "yallakora" -> getString(R.string.match_src_yalla)
                o.origin == "filgoal" -> getString(R.string.match_src_filgoal)
                else -> src
            })
        }
        val version = try { packageManager.getPackageInfo(packageName, 0).longVersionCode } catch (e: Exception) { 0L }
        // what was checked: the broadcaster in the table, each channel looked at and why it was left, the one chosen
        val line = "$at · v$version  ${m.home} × ${m.away}\t$src · $named → $found$number · $ms ms" + (o?.trace?.takeIf { it.isNotEmpty() }?.let { "\t$it" } ?: "")
        io.execute {
            try {
                val old = if (matchLogFile.exists()) matchLogFile.readLines().filter { it.isNotBlank() } else emptyList()
                matchLogFile.writeText((old + line.replace("\n", " ")).takeLast(10).joinToString("\n", postfix = "\n"))
            } catch (e: Exception) { }
        }
    }

    private fun crashLogPage() {
        io.execute {
            val lines = CrashLog.lines(this)
            CrashLog.seen(this)
            ui.post {
                if (settingsScrim.visibility != View.VISIBLE) return@post
                showPage(getString(R.string.crash_log), if (lines.isEmpty()) listOf(page(getString(R.string.crash_none)) {})
                    else lines.take(60).map { l -> page(l.take(90), l.drop(90).take(90)) {} }, back = { renderSettings(CRASH_LOG_ROW) })
            }
        }
    }

    private fun matchLogPage() {
        io.execute {
            val lines = try { if (matchLogFile.exists()) matchLogFile.readLines().filter { it.isNotBlank() }.takeLast(10).reversed() else emptyList() } catch (e: Exception) { emptyList() }
            ui.post {
                if (settingsScrim.visibility != View.VISIBLE) return@post
                // each press (its line, then what was checked, a row per part), then every listed match's channel now
                fun parts(trace: String) = trace.split(" · ").filter { it.isNotBlank() }.flatMap { it.chunked(88) }.map { page("   $it") {} }
                val pressed = lines.flatMap { l -> l.split('\t').let { f -> listOf(page(f[0], f.getOrElse(1) { "" }) {}) + parts(f.getOrElse(2) { "" }) } }
                val now = OUSWIS_MATCHES.filter { it.state != "post" }.take(12).flatMap { m ->
                    val o = OUSWIS_MATCH_OPTS[m.key]
                    listOf(page("${m.home} × ${m.away}", channelLabel(m).ifEmpty { "—" }) {}) + parts(o?.trace.orEmpty())
                }
                val rows = (if (lines.isEmpty()) listOf(page(getString(R.string.match_log_none)) {}) else pressed) +
                    (if (now.isEmpty()) emptyList() else listOf(page(getString(R.string.match_log_now)) {}) + now)
                showPage(getString(R.string.match_log), rows, back = { renderSettings(MATCH_LOG_ROW) })
            }
        }
    }

    /**
     * Every listed match's channel, worked out in the background whenever the matches, the subscription's channels or
     * the sites' answer change, and kept in a file, so pressing a match opens the player at once (after a restart too).
     */
    private fun resolveMatchChannels() {
        val acc = xtream() ?: return
        val list = OUSWIS_MATCHES
        scheduleKickoffCheck()
        ouswisIo.execute {
            LiveTv.probeHere.set(true)
            try {
                // (the sites' reading may be finishing: it tells its listeners just before it ends)
                for (i in 0 until 50) { if (!ChannelHints.busy()) break; Thread.sleep(100) }
                if (LiveTv.channels.isEmpty() || !ChannelHints.ready() || list.isEmpty()) return@execute
                val out = HashMap(OUSWIS_MATCH_OPTS)
                // (until the guides are read after a start, a match keeps the channel the last run checked)
                list.forEach { m -> out[m.key] = OUSWIS_MATCH_OPTS[m.key]?.takeIf { !LiveTv.guidesRead() && it.channels.isNotEmpty() } ?: LiveTv.options(this, m) }
                LiveTv.spread(list, out) // two matches at the same time never on one channel
                OUSWIS_MATCH_OPTS = out
                val items = org.json.JSONObject()
                out.forEach { (k, o) ->
                    items.put(k, org.json.JSONObject().put("s", o.source).put("o", o.origin).put("g", o.guessed).put("t", o.trace).put("n", org.json.JSONArray(o.names))
                        .put("c", org.json.JSONArray().apply { o.channels.forEach { put(org.json.JSONArray().put(it.id).put(it.name)) } }))
                }
                java.io.File(filesDir, "match-channels.json").writeText(org.json.JSONObject().put("who", acc.server + "|" + acc.user).put("items", items).toString())
                android.util.Log.i("OUSWIS", "match channels: ${out.values.count { it.channels.isNotEmpty() }} of ${list.size} matches known ahead")
                list.forEach { m -> out[m.key]?.let { o -> android.util.Log.i("OUSWIS", checkLine(m, o)) } }
                ui.post { dashMatches(); if (dashTab == "sport") dashRow() } // the checked channels on the card and the Sport row
            } catch (e: Throwable) {
                android.util.Log.w("OUSWIS", "match channels: $e")
            } finally {
                LiveTv.probeHere.set(false)
            }
        }
    }

    /** Pressed more than 5 minutes before its kickoff: a page with its time and channel first, and a button to open it. */
    private fun early(m: Match) = m.state == "pre" && m.kickoff - System.currentTimeMillis() > 5 * 60_000L

    /** The table's broadcaster of the match, as the card writes it («ثمانية»), or null for a competition it doesn't list. */
    private fun carrierOf(m: Match): String? = Carriers.forCompetition(m.competition).firstOrNull()?.let { id ->
        Carriers.name(id).let { if (Locale.getDefault().language == "ar") LiveTv.shortArabic(it) else it } }

    /** «تبدأ الساعة ٧:٠٠ م على ثمانية» (or, once on, the channel alone). */
    private fun startsLine(m: Match, on: String): String {
        val t = java.time.Instant.ofEpochMilli(m.kickoff).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        return if (m.state == "pre") getString(R.string.match_starts_on, clock(t.hour * 60 + t.minute), on) else getString(R.string.match_carrier, on)
    }

    private fun startsPage(m: Match, channels: List<LiveChannel>, o: LiveTv.Options?) {
        val on = shortChannel(m).ifEmpty { carrierOf(m).orEmpty() }
        android.util.Log.i("OUSWIS", "match early: ${m.key.substringAfter(':')} on=$on channels=${channels.size}")
        showPanel()
        showPage("${m.home} × ${m.away}", listOfNotNull(page(startsLine(m, on)) { closeLauncherSettings() },
            channels.takeIf { it.isNotEmpty() }?.let { cs -> page(getString(R.string.match_open_nearest, on)) {
                o?.let { logMatchOpen(m, it, SystemClock.elapsedRealtime()) }
                closeLauncherSettings(); playChannel(m, cs) } }
                ?: page(getString(R.string.match_not_in_subscription)) { closeLauncherSettings() }),
            focus = 1, back = { closeLauncherSettings() })
    }

    /** A match's check for the log: whether its guide confirmed it, what the card writes, what opens, and the trace. */
    private fun checkLine(m: Match, o: LiveTv.Options) = "match check: ${m.key.substringAfter(':')} sure=${if (o.channels.isNotEmpty() && !o.guessed) "yes" else "no"}" +
        " label=${channelLabel(m)} source=${o.source} names=${o.channels.joinToString(" / ") { it.name }} · ${o.trace}"

    /** Half an hour before a match and when it begins: its channel checked again against the guides read now. */
    private val kickoffCheck = Runnable { kickoffRecheck() }

    private fun scheduleKickoffCheck() {
        ui.removeCallbacks(kickoffCheck)
        val now = System.currentTimeMillis()
        val next = OUSWIS_MATCHES.filter { it.state != "post" }.flatMap { listOf(it.kickoff - 30 * 60_000L, it.kickoff + 60_000L) }.filter { it > now }.minOrNull() ?: return
        ui.postDelayed(kickoffCheck, (next - now).coerceAtMost(6 * 3600_000L))
    }

    private fun kickoffRecheck() {
        val acc = xtream() ?: return
        val now = System.currentTimeMillis()
        // (half an hour before its kickoff, and when it begins)
        fun at(t: Long) = Math.abs(t - now) < 3 * 60_000L
        val starting = OUSWIS_MATCHES.filter { it.state != "post" && (at(it.kickoff - 30 * 60_000L) || at(it.kickoff + 60_000L)) }
        if (starting.isEmpty()) return scheduleKickoffCheck()
        android.util.Log.i("OUSWIS", "match start: ${starting.joinToString(" ") { it.key.substringAfter(':') }} checked again")
        ouswisIo.execute {
            try { LiveTv.rescan(acc, starting) } catch (e: Throwable) { android.util.Log.w("OUSWIS", "match start: $e") }
            resolveMatchChannels() // (the card then writes the channel with its number, once its guide names the match)
        }
    }

    /** Whether the home screen is in front (a channel's stream is checked only then: never while something plays). */
    @Volatile private var homeShown = false
    private val aliveSeen = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean?, Long>>()
    private val aliveLock = Any()

    /**
     * Whether a channel's stream answers, asked one channel at a time (never two connections to the subscription at
     * once), once in 15 minutes per channel, only while the home screen is in front. Only «no such stream» (404, 410)
     * is no; a server that doesn't answer, is slow, or refuses (its connections full) is «not known»: never dead.
     */
    private fun streamAlive(ch: LiveChannel): Boolean? = synchronized(aliveLock) {
        aliveSeen[ch.id]?.let { (ok, at) -> if (System.currentTimeMillis() - at < 15 * 60_000L) return ok }
        if (!homeShown) return null
        val acc = xtream() ?: return null
        val ok: Boolean? = try {
            val c = java.net.URL(acc.liveUrl(ch.id)).openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 3000; c.readTimeout = 3000; c.setRequestProperty("User-Agent", "OUSWIS-Glass-TV")
            try {
                when (c.responseCode) { 404, 410 -> false; in 200..299 -> true; else -> null }
            } finally { c.disconnect() }
        } catch (e: Exception) { null }
        aliveSeen[ch.id] = ok to System.currentTimeMillis()
        android.util.Log.i("OUSWIS", "match check: ${ch.name} answers: ${ok ?: "not known"}")
        return ok
    }

    // ---------- the broadcasters' table (Settings → OUSWIS → «ناقلو البطولات») ----------

    private val carrierRows = mapOf("cups" to R.string.carriers_cups, "saudi" to R.string.carriers_saudi, "eng_esp_fra" to R.string.carriers_eng,
        "italy" to R.string.carriers_italy, "germany" to R.string.carriers_germany, "europe" to R.string.carriers_europe)
    private val carrierChoices = listOf(listOf("thmanyah"), listOf("bein"), listOf("stctv", "starzplay"), listOf("starzplay"), listOf("stctv"),
        listOf("mbcaction", "shahid"), listOf("mbcaction"), listOf("shahid"), emptyList())

    private fun loadCarriers() {
        Carriers.overrides = Carriers.ROWS.mapNotNull { r -> prefs.getString("carriers_" + r.id, null)?.let { r.id to Carriers.parse(it) } }.toMap()
    }

    private fun carriersValue(ids: List<String>) = if (ids.isEmpty()) getString(R.string.carriers_none) else Carriers.names(ids)

    private fun carriersPage(focus: Int = 0) {
        val rows = Carriers.ROWS
        showPage(getString(R.string.carriers_table), rows.mapIndexed { i, r ->
            page(getString(carrierRows.getValue(r.id)), carriersValue(Carriers.broadcasters(r))) { carrierPick(i) }
        } + page(getString(R.string.carriers_reset)) {
            prefs.edit().apply { rows.forEach { remove("carriers_" + it.id) } }.apply()
            loadCarriers(); resolveMatchChannels(); carriersPage(rows.size)
        }, focus, back = { renderSettings(CARRIERS_ROW) })
    }

    private fun carrierPick(i: Int) {
        val r = Carriers.ROWS[i]
        val now = Carriers.broadcasters(r)
        showPage(getString(carrierRows.getValue(r.id)), carrierChoices.map { c ->
            page(carriersValue(c), if (c == now) "✓" else "") {
                prefs.edit().putString("carriers_" + r.id, c.joinToString(",")).apply()
                loadCarriers(); resolveMatchChannels(); carriersPage(i)
            }
        }, carrierChoices.indexOf(now).coerceAtLeast(0), back = { carriersPage(i) })
    }

    /** The answers saved by the last run (same account), so the first press after a restart is instant too. */
    private fun restoreMatchChannels() {
        val acc = xtream() ?: return
        if (OUSWIS_MATCH_OPTS.isNotEmpty()) return
        try {
            val f = java.io.File(filesDir, "match-channels.json")
            if (!f.exists()) return
            val root = org.json.JSONObject(f.readText())
            if (root.optString("who") != acc.server + "|" + acc.user) return
            val items = root.getJSONObject("items")
            val out = HashMap<String, LiveTv.Options>()
            for (k in items.keys()) {
                val o = items.getJSONObject(k)
                val n = o.getJSONArray("n").let { a -> (0 until a.length()).map { a.getString(it) } }
                val c = o.getJSONArray("c").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { r -> LiveChannel(r.getString(0), r.getString(1), "") } } }
                out[k] = LiveTv.Options(c, o.optString("s", if (c.isEmpty()) "none" else "site"), c.isNotEmpty(), n, o.optString("o"), o.optBoolean("g"), o.optString("t"))
            }
            OUSWIS_MATCH_OPTS = out
        } catch (e: Exception) { }
    }

    /** The carrying channel's best copy plays; its other copies are the player's quality choices. */
    private fun playChannel(m: Match, copies: List<LiveChannel>) {
        val acc = xtream() ?: return
        val ch = copies[0]
        android.util.Log.i("OUSWIS", "match play: ${ch.name}")
        // At once: the player opens on the match's channel; Up and Down there go through the network's channels
        // (beIN 1 → 2 → 3), which the player itself works out in the background (a long list took 4 s here, frozen)
        startActivity(PlayerActivity.intent(this, acc.liveUrl(ch.id), "${m.home} × ${m.away} · ${LiveMatch.shown(ch.name)}", live = true,
            qualities = if (copies.size > 1) copies.map { LiveTv.qualityLabel(it.name).ifEmpty { getString(R.string.player_quality_plain) } to acc.liveUrl(it.id) } else emptyList(),
            base = "${m.home} × ${m.away}").putExtra("channelName", ch.name).putExtra("liveUrl0", acc.liveUrl("0")))
    }

    /** The match list: Yallakora's own (Arabic names, channel and time from one card); ESPN's only when the site gave none. */
    private fun pickMatches(espn: List<Match>): List<Match> =
        // (the new day's page never drops a match still being played: it stays until it's over)
        SiteMatches.keepRunning(OUSWIS_MATCHES, SiteMatches.matches(ChannelHints.yallaRows()).ifEmpty { withSiteNames(espn) })

    /**
     * The channel written on a match's card: the site's (on its own card, or found by the teams' names), else the
     * competition's rights holder, marked as expected. ESPN's American broadcasters never.
     */
    private fun channelLabel(m: Match): String {
        // only a channel of the subscription, once worked out (never a site's name the subscription lacks)
        val o = OUSWIS_MATCH_OPTS[m.key]
        val ch = o?.channels?.firstOrNull() ?: return Carriers.forCompetition(m.competition).firstOrNull()?.let { Carriers.name(it) }.orEmpty()
        if (!o.guessed) return LiveMatch.shown(ch.name) // its guide names the match: the channel with its number
        // its number not sure: the broadcaster alone («beIN SPORTS», «THMANYAH», «STC TV»)
        val bare = LiveMatch.shown(ch.name).replace(Regex("\\s*\\d+\\b"), "").trim()
        return if (LiveTv.aliasKey(bare).isNotEmpty()) bare else Carriers.ALL[LiveTv.family(ch.name).ifEmpty { LiveTv.catFamily(ch) }] ?: bare
    }

    /** The teams as Yallakora writes them, on an Arabic screen (ESPN's English names otherwise stay). */
    private fun withSiteNames(list: List<Match>): List<Match> {
        if (Locale.getDefault().language != "ar") return list
        return list.map { m ->
            val n = ChannelHints.arabicNames(m) ?: return@map m
            if (n[0] == m.home && n[1] == m.away) m
            else Match(m.key, m.competition, n[0], n[1], m.homeLogo, m.awayLogo, m.kickoff, m.state, m.homeScore, m.awayScore, m.homeEn, m.awayEn, m.broadcasts)
        }
    }

    /** Only the emulator test: its stand-in for the two sites (http://10.0.2.2:port), kept across restarts. */
    private fun takeTestSites(i: Intent?) {
        if (i?.hasExtra("ouswis_stall") == true) testStall = i.getBooleanExtra("ouswis_stall", false)
        if (i?.hasExtra("ouswis_adhan") == true) { adhanPreview = i.getBooleanExtra("ouswis_adhan", false); ui.post { dashPrayer() } }
        val base = i?.getStringExtra("ouswis_sites")
        if (base != null && base.matches(Regex("http://10\\.0\\.2\\.2:\\d{2,5}"))) {
            prefs.edit().putString("test_sites", base).apply()
            if (base != ChannelHints.testBase) { OUSWIS_MATCH_OPTS = emptyMap(); java.io.File(filesDir, "match-channels.json").delete() }
            ChannelHints.useTestBase(this, base)
            ChannelHints.refreshIfStale(this)
        } else if (ChannelHints.testBase == null) {
            prefs.getString("test_sites", null)?.let { ChannelHints.testBase = it }
        }
    }

    private fun openItem(x: XItem) {
        val acc = xtream() ?: return
        if (x.series) return openSeries(x.id, x.name)
        // The built-in player, in this task: Back returns here with the focus still on this poster.
        startActivity(PlayerActivity.intent(this, acc.movieUrl(x.id, x.ext), x.name))
    }

    private fun dayLabel(at: java.time.ZonedDateTime): String {
        val today = java.time.LocalDate.now()
        return when (at.toLocalDate()) {
            today -> getString(R.string.today)
            today.plusDays(1) -> getString(R.string.tomorrow)
            else -> at.format(java.time.format.DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))
        }
    }

    /**
     * The matches card, as on the design: two whole matches at a time, the live ones first (score, «مباشر» in red),
     * then the coming ones (time, «قادمة»), each with both teams' logos and names and its channel; Up and Down move
     * through the rest inside the card.
     */
    private fun dashMatches() {
        val card = findViewById<LinearLayout>(R.id.dashMatches) ?: return
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now()
        // live (truly on now) first, then the coming ones by time; one the site still marks as on long after its time
        // is over and left out
        val nowMs = System.currentTimeMillis()
        val shown = (OUSWIS_MATCHES.filter { SiteMatches.liveNow(it, nowMs) } +
            OUSWIS_MATCHES.filter { !SiteMatches.liveNow(it, nowMs) && it.state != "post" && it.kickoff > nowMs - 15 * 60_000L }.sortedBy { it.kickoff }).take(12)
        // The live scores come again every 2 minutes: the card is built again only when something on it changed, and
        // the match in focus keeps the focus.
        val key = (if (shown.isEmpty()) matchNote() else "") + today + shown.joinToString("|") { it.key + SiteMatches.liveNow(it, nowMs) + it.homeScore + it.awayScore + it.home + it.away + channelLabel(it) }
        if (key == matchesShown && card.childCount > 0) return
        matchesShown = key
        val hadFocus = card.hasFocus()
        val focusedKey = (currentFocus?.takeIf { hadFocus }?.tag as? String)
        card.removeAllViews()
        card.addView(cardTitle(getString(R.string.matches_today), compact = true), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) // (room for larger logos)
        if (shown.isEmpty()) {
            card.addView(txt(matchNote(), 11f, alpha = 0.85f, lines = 5).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            return
        }
        // Two whole matches at a time, never a slice of a third: Down from the second goes to the next two, Up from
        // the first back to the two before. Each row is half the card's height, its names whole inside its gold frame.
        val pages = (shown.size + 1) / 2
        if (focusedKey != null) shown.indexOfFirst { it.key == focusedKey }.takeIf { it >= 0 }?.let { matchPage = it / 2 }
        matchPage = matchPage.coerceIn(0, pages - 1)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        fun page(focusAt: Int) {
            list.removeAllViews()
            for (i in matchPage * 2 until minOf(shown.size, matchPage * 2 + 2)) {
                val m = shown[i]
                if (i % 2 == 1) list.addView(View(this).apply { setBackgroundColor(0x26E8C26A) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { setMargins(dp(6), 0, dp(6), 0) })
                val at = java.time.Instant.ofEpochMilli(m.kickoff).atZone(zone)
                val live = SiteMatches.liveNow(m, nowMs) // «مباشر» and the score only for a match on now; the others their time
                // As the design: a large logo at each side with the team's whole name under it, and in the middle a small
                // «مباشر» (red) or «قادمة», the score or the time large (with its day: «غدًا 3:30 م»), and the channel.
                list.addView(LinearLayout(this).apply {
                    when (i) { 0 -> id = R.id.dashMatch1; 1 -> id = R.id.dashMatch2; 2 -> id = R.id.dashMatch3 }
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    contentDescription = "${m.home} × ${m.away}"
                    tag = m.key
                    setPadding(dp(6), dp(4), dp(6), dp(4)) // the gold frame (a thin one here, 3dp) goes round the logos and names, never over them
                    glow(this, 10, 1f, edge = 3)
                    setOnClickListener { openMatch(m) }
                    setOnKeyListener { _, code, e ->
                        if (e.action != KeyEvent.ACTION_DOWN) false
                        else if (code == KeyEvent.KEYCODE_DPAD_DOWN && i % 2 == 1 && matchPage < pages - 1) { matchPage++; page(0); true }
                        else if (code == KeyEvent.KEYCODE_DPAD_UP && i % 2 == 0 && matchPage > 0) { matchPage--; page(1); true }
                        else false
                    }
                    fun side(name: String, logo: String) = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; loadArgb(this, logo, dp(72)) }, LinearLayout.LayoutParams(dp(34), 0, 1f))
                        // the whole name: smaller when long, never cut
                        addView(txt(name, 9f, bold = true).apply {
                            gravity = Gravity.CENTER; ellipsize = null; includeFontPadding = false
                            setAutoSizeTextTypeUniformWithConfiguration(5, 9, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(12)).apply { topMargin = dp(1) })
                    }
                    addView(side(m.home, m.homeLogo), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        // «مباشر» with a small red dot that pulses beside it, for a match on now only
                        addView(LinearLayout(context).apply {
                            gravity = Gravity.CENTER
                            if (live) addView(View(context).apply {
                                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF3B4E.toInt()) }
                                pulse(this)
                            }, LinearLayout.LayoutParams(dp(5), dp(5)).apply { marginEnd = dp(3) })
                            addView(txt(getString(if (live) R.string.match_live else R.string.match_upcoming), 7.5f, bold = true).apply {
                                gravity = Gravity.CENTER; includeFontPadding = false; setTextColor(if (live) 0xFFFF5A6E.toInt() else 0xFFF3D9A4.toInt())
                            })
                        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                        val big = if (live) "${m.homeScore} - ${m.awayScore}"
                            else (if (at.toLocalDate() != today) dayLabel(at) + " " else "") + clock(at.hour * 60 + at.minute)
                        addView(txt(big, if (live) 14f else 11.5f, bold = true).apply {
                            gravity = Gravity.CENTER; ellipsize = null; includeFontPadding = false
                            setTextColor(0xFFF6E7C1.toInt()); textDirection = if (live) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_RTL
                            setAutoSizeTextTypeUniformWithConfiguration(7, if (live) 14 else 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                        // the channel on one small line, its short Arabic name («بي إن سبورت ١»), whole
                        addView(txt(shortChannel(m), 8f).apply {
                            gravity = Gravity.CENTER; includeFontPadding = false; textDirection = View.TEXT_DIRECTION_RTL; setTextColor(0xFFD8C8FF.toInt())
                            ellipsize = null; maxLines = 1; contentDescription = channelLabel(m) // the whole name
                            setAutoSizeTextTypeUniformWithConfiguration(6, 8, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(13)))
                    }, LinearLayout.LayoutParams(dp(92), MATCH_PARENT))
                    addView(side(m.away, m.awayLogo), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                // Watch now under the first match, between the two (it plays the first one)
                if (i == 0) list.addView(txt(getString(R.string.dash_watch), 10f, bold = true).apply {
                    id = R.id.dashMatchWatch
                    gravity = Gravity.CENTER
                    setTextColor(0xFFF6E7C1.toInt())
                    background = frame(9)
                    contentDescription = getString(R.string.dash_watch) + " · " + m.home + " × " + m.away
                    glow(this, 10, 1.05f)
                    setOnClickListener { openMatch(m) }
                }, LinearLayout.LayoutParams(dp(104), dp(16)).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(1), 0, dp(1)) })
            }
            if (focusAt >= 0) list.getChildAt(if (focusAt == 0) 0 else list.childCount - 1)?.requestFocus()
        }
        page(-1)
        if (hadFocus) (focusedKey?.let { card.findViewWithTag<View>(it) } ?: card.findViewById<View>(R.id.dashMatch1) ?: list.getChildAt(0) ?: dashHome())?.requestFocus()
    }
    /** Which two of the card's matches show (0: the first two). */
    private var matchPage = 0
    /** The channel's short Arabic name on an Arabic screen («F: SHAHID SPORT 1» is «شاهد سبورت ١»). */
    private fun shortChannel(m: Match): String = channelLabel(m).let { if (Locale.getDefault().language == "ar") LiveTv.shortArabic(it) else it }
    private var matchesShown = ""

    private fun matchNote(): String = when (OUSWIS_MATCH_STATE) {
        "loading" -> getString(R.string.dash_loading)
        "error" -> getString(R.string.dash_matches_error) + Matches.lastError.takeIf { it.isNotEmpty() }?.let { "\n$it" }.orEmpty()
        else -> getString(R.string.dash_matches_none)
    }

    /** The row under the featured spot: films and series (Home), films, series, or matches (Sport). */
    private fun dashRow() {
        val row = findViewById<LinearLayout>(R.id.dashRow) ?: return
        val title = findViewById<TextView>(R.id.dashRowTitle)
        val empty = findViewById<TextView>(R.id.dashRowEmpty)
        title.text = getString(when (dashTab) { "movies" -> R.string.dash_movies; "series" -> R.string.dash_series; "sport" -> R.string.row_matches; else -> R.string.dash_row })
        val items: List<Any> = when (dashTab) {
            "movies" -> OUSWIS_MOVIES
            "series" -> OUSWIS_SERIES
            "sport" -> OUSWIS_MATCHES
            else -> OUSWIS_MOVIES.zip(OUSWIS_SERIES).flatMap { listOf(it.first, it.second) } +
                (if (OUSWIS_MOVIES.size > OUSWIS_SERIES.size) OUSWIS_MOVIES.drop(OUSWIS_SERIES.size) else OUSWIS_SERIES.drop(OUSWIS_MOVIES.size))
        }.let { list ->
            // one card per work (a panel lists the same film under several names or copies), Arabic works first
            val works = list.filterIsInstance<XItem>()
            if (works.isEmpty()) list else works.filterNot { Titles.isPersian(it.name) } // no Persian titles (the viewer's choice)
                .distinctBy { Titles.workKey(it.name) }.sortedBy { if (Titles.hasArabic(it.name)) 0 else 1 }
        }.take(13) // about 13 posters across, as the design
        val key = dashTab + ":" + items.joinToString("|") { if (it is XItem) it.id + it.series else (it as Match).key + it.state + it.homeScore + it.awayScore + it.home + it.away + channelLabel(it) }
        if (key == rowShown && row.childCount > 0) return
        rowShown = key
        val hadFocus = row.hasFocus()
        // (a match's channel checked again redraws the row: the focus stays on the same card, not the first)
        val focusedAt = row.focusedChild?.let { row.indexOfChild(it) } ?: -1
        row.removeAllViews()
        if (items.isEmpty()) {
            if (hadFocus) dashHome()?.requestFocus()
            empty.visibility = View.VISIBLE
            empty.text = if (dashTab == "sport") matchNote()
                else if (xtream() == null) getString(R.string.dash_x_none) else xtreamNote()
            return
        }
        empty.visibility = View.GONE
        items.forEachIndexed { i, item ->
            val card = if (item is XItem) posterCard(item) else matchCard(item as Match)
            if (i == 0) card.id = R.id.dashFirst // Down from the featured spot lands here, not on the dock
            row.addView(card, LinearLayout.LayoutParams(if (item is XItem) px(115) else px(258), px(172)).apply { if (i > 0) leftMargin = px(9) })
        }
        if (hadFocus) (row.getChildAt(focusedAt)?.takeIf { dashTab == "sport" } ?: firstDashItem())?.requestFocus()
    }

    /**
     * A poster (2:3) with its name inside at the bottom; in focus it grows (115 × 172 → 159 × 237 px), in a glowing gold
     * frame, with «مشاهدة الآن» under its name, as the design.
     */
    private fun posterBadges(x: XItem): List<String> {
        val out = ArrayList<String>(2)
        if (Regex("(?i)\\b(4k|uhd|2160p?)\\b").containsMatchIn(LiveMatch.plain(x.name))) out += "4K"
        val week = System.currentTimeMillis() / 1000 - 7 * 86400
        if (x.time > week && x.time < System.currentTimeMillis() / 1000 + 86400) out += getString(if (x.series) R.string.badge_new_episodes else R.string.badge_new)
        return out
    }

    private fun posterCard(x: XItem): View = FrameLayout(this).apply {
        background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(0xFF101A33.toInt()) }
        clip(this, 7)
        addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; loadArgb(this, x.image, px(160)) }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // the name inside, at the bottom, over a dark fade so it reads on any picture; Watch now under it in focus
        val watch = txt(getString(R.string.dash_watch), 5.5f, bold = true).apply {
            gravity = Gravity.CENTER; setTextColor(0xFFF6E7C1.toInt()); background = frame(9); visibility = View.GONE
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(12), dp(3), dp(4))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC05080F.toInt(), 0xF005080F.toInt()))
            addView(txt(Titles.arabicName(x.name), 7f, bold = true, lines = 2).apply { gravity = Gravity.CENTER })
            addView(watch, LinearLayout.LayoutParams(MATCH_PARENT, dp(11)).apply { topMargin = dp(2) })
        }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        addView(View(context).apply { background = frame(7, ring = true) }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) // the gold frame on every poster
        // small glass badges in the top corner, from the panel's own data: «4K» (in the name), «جديد» (added within 7
        // days), «حلقات جديدة» (a series with an episode added within 7 days)
        val badges = posterBadges(x)
        if (badges.isNotEmpty()) addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            badges.forEach { b ->
                addView(txt(b, 5f, bold = true).apply {
                    tag = "badge"; includeFontPadding = false; setTextColor(0xFFF6E7C1.toInt()); setPadding(dp(3), dp(1), dp(3), dp(1))
                    background = GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(0x99101A33.toInt()); setStroke(1, 0xB3E8C26A.toInt()) }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = dp(2) })
            }
        }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(4), dp(4), dp(4), 0) })
        contentDescription = x.name + badges.joinToString("") { " · $it" }
        if (Build.VERSION.SDK_INT >= 28) { outlineSpotShadowColor = 0xFFFFC25A.toInt(); outlineAmbientShadowColor = 0xFFE8C26A.toInt() }
        glow(this, 7, 1.38f, ring = 0xFFFFDA6E.toInt()) { f -> watch.visibility = if (f) View.VISIBLE else View.GONE } // 115 × 172 → 159 × 237, a brighter gold
        setOnClickListener { openItem(x) }
    }

    /**
     * The match row's glass: dark and see-through (the home's waves show behind it; no live blur, for the box's
     * speed), a faint diagonal gold sheen and a thin gold edge, as the cards above.
     */
    private fun matchGlass(live: Boolean): Drawable {
        val r = dp(12).toFloat()
        return LayerDrawable(arrayOf(
            GradientDrawable().apply { cornerRadius = r; setColor(if (live) 0x9E101A3A.toInt() else 0x8C0B1430.toInt()) },
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x00E8C26A, 0x1FE8C26A, 0x00E8C26A)).apply { cornerRadius = r },
            GradientDrawable().apply { cornerRadius = r; setStroke(maxOf(1, dp(1)), 0xB3E8C26A.toInt()) },
        ))
    }

    private fun matchCard(m: Match): View = ImageView(this).apply {
        val zone = java.time.ZoneId.systemDefault()
        val at = java.time.Instant.ofEpochMilli(m.kickoff).atZone(zone)
        val live = SiteMatches.liveNow(m)
        val centre = if (live) "${m.homeScore} - ${m.awayScore}" else clock(at.hour * 60 + at.minute)
        val under = (if (live) getString(R.string.match_live) else dayLabel(at)) + shortChannel(m).takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        val uri = "ouswis:game:${m.key}:$centre:$under"
        OUSWIS_ARTS[uri] = ArtSpec.Game(m.competition, m.home, m.away, m.homeLogo, m.awayLogo, centre, under, live)
        clip(this, 12)
        background = matchGlass(live)
        scaleType = ImageView.ScaleType.FIT_XY
        contentDescription = "${m.home} × ${m.away}"
        glow(this, 12, 1.08f, ring = 0xFFFFD97A.toInt()) // brighter gold than the thin edge it stands on
        setOnClickListener { openMatch(m) }
        tag = uri
        posterIo.execute {
            val b = try { ouswisArt(uri, dp(150), dp(80)) } catch (e: Exception) { null }
            ui.post { if (tag == uri && b != null) setImageBitmap(b) }
        }
    }

    /** The dock: All apps, Films, Series, the pinned apps (Settings → Menu apps), and Add. */
    private fun dashDock() {
        val dock = findViewById<LinearLayout>(R.id.dashDockRow) ?: return
        // only the apps the viewer picked that are installed on this TV (as on the design), then +
        val pinned = railApps().mapNotNull { pkg -> apps.firstOrNull { it.pkg == pkg } }.filter { !it.pkg.startsWith(HDMI) }.take(9)
        val key = pinned.joinToString(",") { it.pkg } + apps.size
        if (key == dockKey) return
        dockKey = key
        val hadFocus = dock.hasFocus()
        dock.removeAllViews()
        val tiles = ArrayList<View>()
        // OUSWIS first (it opens the sections), the picked apps, then +: each the app's own icon, whole, in a circle
        tiles += dockCircle("OUSWIS", getDrawable(R.drawable.ouswis_icon)!!, padding = 0) { sectionsMenu() }.apply { id = R.id.dashMenu }
        // the apps' own icons filling their circles (85 %), cut round, never stretched
        pinned.forEach { a -> tiles += dockCircle(a.label, a.icon.constantState?.newDrawable(resources) ?: a.icon, padding = Math.round(px(95) * 0.075f), fill = true) { launch(a) } }
        tiles += dockCircle(getString(R.string.dash_add), null) { unlock { showPanel(); pickRailApps() } }
        // 20 px apart, the group in the middle; the glass band and its wave as wide as the group
        val gap = px(20)
        tiles.forEach { dock.addView(it, LinearLayout.LayoutParams(px(95), px(95)).apply { setMargins(gap / 2, 0, gap / 2, 0) }) }
        val band = tiles.size * (px(95) + gap) + px(40)
        (dock.parent as? View)?.let { bar ->
            listOf(R.id.dashDockGlass, R.id.dashWave).forEach { id -> bar.findViewById<View>(id)?.let { v -> v.layoutParams = v.layoutParams.apply { width = band } } }
        }
        if (hadFocus) dock.getChildAt(0)?.requestFocus()
    }

    /**
     * One app in the bottom bar: its own icon whole in a glass circle (70 px) with a thin gold edge; in focus it grows to
     * 85 px and rises a little (never up to the posters), a gold ring round it, the wave's crest under it and its whole
     * name below (two lines if long, never cut). [pic] null: the «+».
     */
    private fun dockCircle(name: String, pic: Drawable?, padding: Int = px(12), fill: Boolean = false, open: () -> Unit): View = FrameLayout(this).apply {
        contentDescription = name
        isFocusable = true
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC0B1430.toInt()); setStroke(maxOf(1, px(2)), 0x99E8C26A.toInt()) }
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
        }
        clipToOutline = true
        if (pic != null && fill) addView(ImageView(context).apply {
            // the icon fills 85 % of the circle, cut round (a square icon loses only its corners)
            setImageDrawable(pic); scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
            }
            clipToOutline = true
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { setMargins(padding, padding, padding, padding) })
        else if (pic != null) addView(ImageView(context).apply { setImageDrawable(pic); scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(padding, padding, padding, padding) },
            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        else addView(txt("+", 26f, bold = true).apply { gravity = Gravity.CENTER; setTextColor(0xFFF6E7C1.toInt()) }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(px(4), 0xFFE8C26A.toInt()); alpha = 0 }
        foreground = ring
        setOnClickListener { open() }
        setOnFocusChangeListener { v, has ->
            val k = if (has) 115f / 95f else 1f
            v.animate().scaleX(k).scaleY(k).translationY(if (has) -px(6).toFloat() else 0f).setDuration(160).start()
            ring.alpha = if (has) 255 else 0
            v.elevation = if (has) dp(6).toFloat() else 0f
            if (Build.VERSION.SDK_INT >= 28) { v.outlineSpotShadowColor = 0xFFE8C26A.toInt(); v.outlineAmbientShadowColor = 0xFFE8C26A.toInt() }
            // (the activity's views: inside this apply, a bare findViewById would search the circle itself)
            val dock = this@MainActivity.findViewById<View>(R.id.dashDock) ?: return@setOnFocusChangeListener
            val label = this@MainActivity.findViewById<TextView>(R.id.dashDockLabel)
            val wave = this@MainActivity.findViewById<WaveLine>(R.id.dashWave)
            if (has) {
                // the centre of this circle in the bar's own coordinates
                var x = v.width / 2f; var p: View = v
                while (p !== dock) { x += p.left - (p.parent as? View)?.scrollX.let { it ?: 0 }; p = p.parent as? View ?: break }
                wave?.crestAt(x - (wave.left))
                label?.let { l -> l.text = name; l.translationX = x - px(130) }
            } else ui.post {
                // (only when the focus left the bar altogether)
                if (currentFocus?.let { isInside(it, dock) } != true) { wave?.crestAt(null); label?.text = "" }
            }
        }
    }

    /** The colour at a picture's edge (its corner), so a logo fitted whole into a square sits on its own colour. */
    private fun edgeColour(d: Drawable): Int = try {
        val b = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val copy = d.constantState?.newDrawable(resources) ?: d
        val w = maxOf(copy.intrinsicWidth, 1); val h = maxOf(copy.intrinsicHeight, 1)
        val sc = 24f / maxOf(w, h)
        copy.setBounds(0, 0, (w * sc).toInt().coerceAtLeast(1), (h * sc).toInt().coerceAtLeast(1))
        copy.draw(Canvas(b))
        val c = b.getPixel(1, 1)
        b.recycle()
        if (Color.alpha(c) < 200) 0xF0182444.toInt() else c or 0xFF000000.toInt()
    } catch (e: Exception) { 0xF0182444.toInt() }

    /** The sections, from the OUSWIS tile (the design has no section bar): films, series, sport, apps, settings. */
    private fun sectionsMenu() {
        showPanel()
        showPage("OUSWIS", listOf(
            page(getString(R.string.dash_home)) { closeLauncherSettings(); setTab("home", focus = false); dashHome()?.requestFocus() },
            page(getString(R.string.dash_movies)) { closeLauncherSettings(); setTab("movies") },
            page(getString(R.string.dash_series)) { closeLauncherSettings(); setTab("series") },
            page(getString(R.string.dash_sport)) { closeLauncherSettings(); setTab("sport") },
            page(getString(R.string.row_apps)) { closeLauncherSettings(); openAllApps() },
            page(getString(R.string.cd_settings)) { closeLauncherSettings(); unlock { openLauncherSettings() } },
        ), back = { closeLauncherSettings() })
    }

    private fun isOuswisRow(key: String) = key.startsWith("o_")

    /** Draws an OUSWIS card ("ouswis:…" picture address); null if it isn't one of ours. */
    private fun ouswisArt(uri: String, w: Int = dp(200), h: Int = w * 9 / 16): Bitmap? {
        val spec = OUSWIS_ARTS[uri] ?: return null
        val art = GlassArt.render(this, spec, w, h, rtl) { url -> try { decode(url, dp(120), Bitmap.Config.ARGB_8888) } catch (e: Exception) { null } }
        if (spec is ArtSpec.Game) return art // see-through over the card's glass, so it keeps its alpha
        return art.copy(Bitmap.Config.RGB_565, false).also { art.recycle() }
    }

    /**
     * A series' episodes in the settings panel, season by season; OK plays one in the TV's video player. Read on
     * [watchIo] (never behind the background work), kept on disk after the first reading (shown at once next time,
     * read again quietly), and after 15 seconds without an answer the page says what went wrong, with Try again.
     */
    private fun openSeries(id: String, title: String) {
        val acc = xtream() ?: return
        showPanel()
        val cached = loadEpisodes(acc, id)
        if (cached != null) showEpisodes(acc, title, cached)
        else showPage(title, listOf(page(getString(R.string.dash_loading)) {}), back = { closeLauncherSettings() })
        val asked = Any()
        seriesAsked = asked
        fun stillWaiting() = seriesAsked === asked && cached == null && settingsScrim.visibility == View.VISIBLE &&
            findViewById<TextView>(R.id.settingsTitle).text.toString() == title
        fun failed(why: String) = showPage(title, listOf(page(getString(R.string.dash_x_error), why) {},
            page(getString(R.string.try_again)) { openSeries(id, title) }), back = { closeLauncherSettings() })
        ui.postDelayed({ if (stillWaiting()) failed(getString(R.string.series_timeout)) }, 15_000)
        watchIo.execute {
            var error = ""
            val t0 = SystemClock.elapsedRealtime()
            val eps = try { Xtream.episodes(acc, id) } catch (e: Exception) { error = e.javaClass.simpleName + (e.message?.let { ": " + it.take(80) } ?: ""); null }
            android.util.Log.i("OUSWIS", "series $id: ${eps?.size ?: error} in ${SystemClock.elapsedRealtime() - t0} ms${if (cached != null) " (kept list shown)" else ""}")
            if (!eps.isNullOrEmpty()) saveEpisodes(acc, id, eps)
            ui.post {
                if (seriesAsked !== asked || settingsScrim.visibility != View.VISIBLE) return@post
                val shown = findViewById<TextView>(R.id.settingsTitle).text.toString()
                if (cached != null) return@post // the kept list is on screen: the fresh one is for next time
                if (shown != title) return@post
                when {
                    eps == null -> failed(error)
                    eps.isEmpty() -> showPage(title, listOf(page(getString(R.string.no_episodes)) { closeLauncherSettings() }), back = { closeLauncherSettings() })
                    else -> showEpisodes(acc, title, eps)
                }
            }
        }
    }
    private var seriesAsked: Any? = null

    private fun showEpisodes(acc: XtreamAccount, title: String, eps: List<XEpisode>) {
        val seasons = eps.groupBy { it.season }.toSortedMap()
        fun episodes(season: Int, focus: Int = 0) {
            val list = seasons[season].orEmpty()
            showPage("$title · ${getString(R.string.season_n, season)}", list.map { e ->
                page(getString(R.string.episode_n, e.number), e.title.takeIf { it.isNotEmpty() && !it.contains(title) }.orEmpty()) {
                    closeLauncherSettings()
                    startActivity(PlayerActivity.intent(this, acc.episodeUrl(e.id, e.ext), "$title · ${getString(R.string.season_n, e.season)} · ${getString(R.string.episode_n, e.number)}"))
                }
            }, focus, back = if (seasons.size > 1) ({ seasonsPage(title, seasons.keys.toList()) { episodes(it) } }) else ({ closeLauncherSettings() }))
        }
        if (seasons.size == 1) episodes(seasons.keys.first()) else seasonsPage(title, seasons.keys.toList()) { episodes(it) }
    }

    /** A series' episodes as last read, one file per account and series (id, season, number, extension, title). */
    private fun episodesFile(acc: XtreamAccount, id: String) =
        java.io.File(java.io.File(filesDir, "episodes").apply { mkdirs() }, Integer.toHexString((acc.server + "|" + acc.user).hashCode()) + "-" + id.filter { it.isLetterOrDigit() } + ".tsv")

    private fun saveEpisodes(acc: XtreamAccount, id: String, eps: List<XEpisode>) = try {
        episodesFile(acc, id).writeText(eps.joinToString("\n") { e -> listOf(e.id, e.season, e.number, e.ext, e.title.replace('\t', ' ').replace('\n', ' ')).joinToString("\t") })
    } catch (e: Exception) { }

    private fun loadEpisodes(acc: XtreamAccount, id: String): List<XEpisode>? = try {
        episodesFile(acc, id).takeIf { it.exists() }?.readLines()?.mapNotNull { l ->
            val f = l.split('\t'); if (f.size < 5) null else XEpisode(f[0], f[1].toIntOrNull() ?: 0, f[2].toIntOrNull() ?: 0, f[4], f[3])
        }?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) { null }

    private fun seasonsPage(title: String, seasons: List<Int>, pick: (Int) -> Unit) =
        showPage(title, seasons.map { s -> page(getString(R.string.season_n, s)) { pick(s) } }, back = { closeLauncherSettings() })

    /** Settings → OUSWIS → Xtream account: server, user name and password, checked before they're kept. */
    private fun xtreamPage(status: String = "", typed: Triple<String, String, String>? = null, retry: Boolean = false) {
        fun field(hint: Int, value: String, password: Boolean) = EditText(this).apply {
            id = View.generateViewId()
            setText(value)
            this.hint = getString(hint)
            textSize = 14f
            setTextColor(fg)
            setHintTextColor(Color.argb(120, Color.red(fg), Color.green(fg), Color.blue(fg)))
            isSingleLine = true
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            textDirection = View.TEXT_DIRECTION_LTR
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.argb(80, Color.red(fg), Color.green(fg), Color.blue(fg)))
            }
        }
        // what was typed stays in the fields while it's checked and after a failure, to be corrected
        val server = field(R.string.xtream_server, typed?.first ?: prefs.getString("x_server", "")!!, false)
        val user = field(R.string.xtream_user, typed?.second ?: prefs.getString("x_user", "")!!, false)
        val pass = field(R.string.xtream_pass, typed?.third ?: prefs.getString("x_pass", "")!!, true)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
            listOf(server, user, pass).forEach { addView(it, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)).apply { bottomMargin = dp(6) }) }
            if (status.isNotEmpty()) addView(label(status, 12f).apply { alpha = 0.7f; maxLines = 3; setPaddingRelative(dp(14), dp(4), 0, 0) })
        }
        server.nextFocusDownId = user.id
        user.nextFocusUpId = server.id
        user.nextFocusDownId = pass.id
        pass.nextFocusUpId = user.id
        val save = {
            val now = Triple(server.text.toString(), user.text.toString(), pass.text.toString())
            val acc = XtreamAccount(now.first, now.second.trim(), now.third)
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(pass.windowToken, 0)
            // all three, or no check at all
            if (now.first.isBlank() || now.second.isBlank() || now.third.isEmpty()) xtreamPage(getString(R.string.xtream_fill), now)
            else {
                val run = ++xtreamCheck
                xtreamPage(getString(R.string.xtream_checking), now)
                xtreamChecking = true
                // its own thread (not the catalogue's, which a big panel can keep busy), and 15 seconds at most
                Thread {
                    val why = Xtream.checkWhy(acc, 15000)
                    ui.post {
                        if (run != xtreamCheck) return@post // Back, or another try, since
                        xtreamChecking = false
                        if (why == null) {
                            prefs.edit().putString("x_server", acc.server).putString("x_user", acc.user).putString("x_pass", acc.pass).apply()
                            refreshOuswis(force = true)
                        }
                        if (settingsScrim.visibility == View.VISIBLE && findViewById<TextView>(R.id.settingsTitle).text.toString() == getString(R.string.xtream_account))
                            if (why == null) renderSettings(XTREAM_ROW)
                            else xtreamPage(getString(R.string.xtream_failed) + "\n" + getString(R.string.xtream_error, xtreamReason(why)), now, retry = true)
                    }
                }.apply { isDaemon = true }.start()
            }
        }
        val rows = listOfNotNull(
            page(getString(R.string.xtream_save)) { save() },
            if (retry) page(getString(R.string.xtream_retry)) { save() } else null,
            if (xtream() == null) null else page(getString(R.string.xtream_remove)) {
                prefs.edit().remove("x_server").remove("x_user").remove("x_pass").apply()
                refreshOuswis(force = true)
                renderSettings(XTREAM_ROW)
            },
        )
        // Back closes the panel, even while it checks (the check's answer is then left unused)
        showPage(getString(R.string.xtream_account), rows, top = top) {
            if (xtreamChecking) { xtreamCheck++; xtreamChecking = false; closeLauncherSettings() } else renderSettings(XTREAM_ROW)
        }
        settingsList.getChildAt(1).nextFocusUpId = pass.id
        pass.nextFocusDownId = settingsList.getChildAt(1).id
        if (prefs.getString("x_server", null) == null && status.isEmpty()) server.requestFocus()
        if (retry) settingsList.getChildAt(2)?.requestFocus()
        if (status == getString(R.string.xtream_fill)) listOf(server, user, pass).firstOrNull { it.text.isBlank() }?.requestFocus() // the first one left empty
    }
    private var xtreamCheck = 0
    private var xtreamChecking = false
    private fun xtreamReason(why: String) = when {
        why == "timeout" -> getString(R.string.xtream_err_timeout)
        why == "auth=0" -> getString(R.string.xtream_err_auth)
        why == "url" -> getString(R.string.xtream_err_url)
        why.startsWith("host:") -> getString(R.string.xtream_err_host)
        else -> why
    }

    // ---------- continue watching (Android TV Watch Next) ----------

    /** Fills every card row (Continue watching, 30nama, YouTube, Spotify, other apps' rows) from the TV's listings. */
    private fun refreshWatchNext() {
        if (checkSelfPermission(TV_LISTINGS) != PackageManager.PERMISSION_GRANTED) {
            cardRows.filterKeys { !isOuswisRow(it) }.values.forEach { showCards(it, emptyList()) }
            return
        }
        io.execute {
            val lists = try {
                queryContent()
            } catch (e: Exception) {
                android.util.Log.w("Koolest", "TV listings failed", e)
                return@execute
            }
            ui.post {
                for ((key, list) in lists) {
                    val row = cardRows.getOrPut(key) { makeRow(rowLabel(key) ?: key) }
                    showCards(row, if (rowOff(key)) emptyList() else list)
                }
                for ((key, row) in cardRows) if (key !in lists && !isOuswisRow(key)) showCards(row, emptyList()) // stopped publishing
                applyRowOrder() // rows for newly found apps were just added at the end
            }
        }
    }

    /**
     * Every card row, by key: "watch", "nama", "youtube", "spotify", then one per other app (its package) that
     * publishes to the home screen, most used first. Continue watching is the system Watch Next list plus any
     * app's own "Continue Watching" channel (Stremio publishes one instead of using Watch Next; its rows carry
     * no times, so they use the time the app was last opened from Koolest). It leaves out browsers, which
     * list web pages there. The apps used most come first, each with its newest [perApp] shows.
     */
    private fun queryContent(): Map<String, List<Prog>> {
        val hidden = prefs.getStringSet("hidden_watch", emptySet())!!
        val channels = HashMap<Long, Triple<String, String, Boolean>>() // id → package, name, the TV shows it
        contentResolver.query(TvContract.Channels.CONTENT_URI, arrayOf("_id", "package_name", "display_name", "browsable"), null, null, null)?.use { c ->
            // A channel name is part of its row's key, and saved row orders are comma-separated: a look-alike comma (U+201A) keeps them apart.
            while (c.moveToNext()) c.getString(1)?.takeIf { it != packageName }?.let {
                channels[c.getLong(0)] = Triple(it, c.getString(2).orEmpty().replace(',', '\u201A').ifEmpty { "#${c.getLong(0)}" }, c.getInt(3) != 0)
            }
        }
        // One read for every app's programs. Where the TV only allows reading them channel by channel, do that.
        val previews = readPrograms(TvContract.PreviewPrograms.CONTENT_URI, hidden).takeIf { it.isNotEmpty() || channels.isEmpty() }
            ?: channels.keys.flatMap { readPrograms(TvContract.buildPreviewProgramsUriForChannel(it), hidden) }
        val (resume, shelves) = previews.filter { it.channel in channels }.partition { channels[it.channel]!!.second.lowercase() in RESUME_CHANNELS }
        val watchNext = readPrograms(TvContract.WatchNextPrograms.CONTENT_URI, hidden).map { it.time to it.prog } +
            // Their own last-watched time when the app sets it, else when it was last opened from Koolest. Weight
            // first, so among equal times (the stable sort below keeps this order) the app's newest come first.
            resume.sortedByDescending { it.weight }.map { (it.time.takeIf { t -> t > 0 } ?: prefs.getLong("t_${it.prog.pkg}", 0)) to it.prog }
        publishingPkgs = watchNext.mapNotNull { it.second.pkg }.toSet()
        val browsers = browsers()
        val off = prefs.getStringSet("cw_off", emptySet())!!
        val watching = watchNext.filter { it.second.pkg !in off && it.second.pkg !in browsers }.distinctBy { it.second.intent ?: it.second.title }
        val uses = { pkg: String? -> prefs.getInt("n_$pkg", 0) }
        // Each app's own shelves, in the order the app made its channels.
        val shelf = shelves.sortedBy { it.channel }.groupBy({ it.prog.pkg }, { channels[it.channel]!!.second to it.prog })
        // Each row's channels (#19), in the app's order: name → the TV shows it.
        val ownChannels = channels.entries.sortedBy { it.key }.filter { it.value.second.lowercase() !in RESUME_CHANNELS }
            .groupBy({ rowFor(it.value.first) }, { it.value.second to it.value.third })
            .mapValues { (_, l) -> l.distinctBy { it.first } }
        appChannels = ownChannels.filterValues { it.size > 1 }
        val chosenOn = prefs.getStringSet("ch_on", emptySet())!!
        val chosenOff = prefs.getStringSet("ch_off", emptySet())!!
        /** [row]'s rows: one, or one per channel; [lead] (what you're partway through) goes first. */
        fun shelfOf(row: String, pkgs: Set<String>, lead: List<Prog> = emptyList()): Map<String, List<Prog>> {
            val chans = ownChannels[row].orEmpty()
            val anyShown = chans.any { it.second }
            val split = channelRows(row, chans.map { it.first }, pkgs.flatMap { shelf[it].orEmpty() }) { ch ->
                channelOn("$row/$ch", chans.first { it.first == ch }.second, anyShown, chosenOn, chosenOff)
            }
            val first = split.keys.firstOrNull { it != row } ?: row.takeIf { chans.size < 2 } // every channel off: none
            return split.mapValues { (k, l) -> ((if (k == first) lead else emptyList()) + l).distinctBy { it.intent ?: it.title }.take(20) }
        }
        val installed = apps.map { it.pkg }.toSet()
        val others = shelf.keys.filterNotNull()
            .filter { it in installed && it !in YOUTUBE && it !in NAMA && it !in SPOTIFY && it !in browsers }
            .sortedByDescending(uses)
        return linkedMapOf(
            "watch" to byAppUse(watching, perApp(), uses) { it.pkg }.take(perApp() * 4), // 5 per app keeps the old 20
        ) + shelfOf("nama", NAMA, watching.filter { it.second.pkg in NAMA }.sortedByDescending { it.first }.map { it.second }) +
            shelfOf("youtube", YOUTUBE) + shelfOf("spotify", SPOTIFY) + others.flatMap { shelfOf(it, setOf(it)).toList() }
    }

    /** The home row an app's listings go in: 30nama, YouTube and Spotify have their own, other apps' rows are their package. */
    private fun rowFor(pkg: String) = when (pkg) {
        in NAMA -> "nama"
        in YOUTUBE -> "youtube"
        in SPOTIFY -> "spotify"
        else -> pkg
    }

    /** Rows whose app has two or more channels, so each channel gets a row (#19): channel name → the TV shows it. */
    @Volatile private var appChannels = emptyMap<String, List<Pair<String, Boolean>>>()

    /** [row]'s channel rows, "<row>/<channel>", in the app's order (none for an app with one channel). */
    private fun channelKeys(row: String) = appChannels[row].orEmpty().map { "$row/${it.first}" }

    /** Rows whose channel rows are moved on their own in Settings → Rows, instead of together. */
    private fun splitRows() = prefs.getStringSet("ch_split", emptySet())!!

    /** Whether channel row [key] shows (see [channelOn]). */
    private fun channelShows(key: String): Boolean {
        val chans = appChannels[key.substringBefore('/')].orEmpty()
        return channelOn(key, chans.firstOrNull { it.first == key.substringAfter('/') }?.second ?: true, chans.any { it.second },
            prefs.getStringSet("ch_on", emptySet())!!, prefs.getStringSet("ch_off", emptySet())!!)
    }

    private fun setChannel(key: String, on: Boolean) {
        val chosenOn = prefs.getStringSet("ch_on", emptySet())!! - key
        val chosenOff = prefs.getStringSet("ch_off", emptySet())!! - key
        prefs.edit().putStringSet("ch_on", if (on) chosenOn + key else chosenOn).putStringSet("ch_off", if (on) chosenOff else chosenOff + key).apply()
    }

    /** Off in Settings → Rows: the row itself, its app, or (a channel row) its channel. */
    private fun rowOff(key: String) = key in rowsOff() || key.substringBefore('/') in rowsOff() || '/' in key && !channelShows(key)

    /** Continue Watching shows per app (#18); anything not on offer falls back to the default. */
    private fun perApp() = prefs.getInt("cw_per_app", PER_APP_CHOICES[0]).takeIf { it in PER_APP_CHOICES } ?: PER_APP_CHOICES[0]

    /** Apps that open any web page: their Watch Next entries are tabs, not shows. */
    private fun browsers(): Set<String> =
        packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.toSet() - YOUTUBE - NAMA - SPOTIFY

    /** Home rows turned off in settings: "watch", "apps", "consoles", "nama", "youtube", "spotify" or an app's package. */
    private fun rowsOff() = prefs.getStringSet("rows_off", emptySet())!!

    /** Apps last seen publishing, so the settings list includes them even without the permission check. */
    @Volatile private var publishingPkgs = emptySet<String>()

    /**
     * Apps that can feed Continue Watching: anything allowed to write TV listings, plus anything
     * actually publishing now. Built from installed apps each time, so new apps appear on their own.
     */
    private fun watchSources(): List<App> = apps.filter { a ->
        a.pkg in publishingPkgs || try {
            packageManager.getPackageInfo(a.pkg, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.contains(WRITE_EPG) == true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }.sortedBy { it.label.lowercase() }

    private fun pickWatchSources() {
        val sources = watchSources()
        if (sources.isEmpty()) {
            Toast.makeText(this, R.string.no_watch_sources, Toast.LENGTH_SHORT).show()
            return
        }
        toggles(getString(R.string.row_apps), sources.map { it.label to it.pkg }, "cw_off", getString(R.string.on), getString(R.string.off)) {
            rowKeys.clear()
            refreshWatchNext()
            renderSettings(11)
        }
    }

    /** A listing row: last engagement time (0 if the app doesn't set it), its channel (0 for Watch Next), the item, and its weight (channel rows; higher = newer). */
    private class Listed(val time: Long, val channel: Long, val prog: Prog, val weight: Long = 0)

    private fun readPrograms(uri: Uri, hidden: Set<String>): List<Listed> {
        val out = ArrayList<Listed>()
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            fun str(col: String) = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) null else c.getString(it) }
            fun num(col: String) = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) 0L else c.getLong(it) }
            while (c.moveToNext()) {
                if (str("browsable") == "0") continue
                val title = str("title") ?: continue
                if (hideKey(str("package_name"), title) in hidden) continue
                val season = displayNumber(str("season_display_number"))
                val episode = displayNumber(str("episode_display_number"))
                val duration = num("duration_millis")
                val position = num("last_playback_position_millis")
                val details = listOfNotNull(
                    if (season != null && episode != null) getString(R.string.season_episode, digits(season), digits(episode)) else null,
                    // Under a second in means "not really started": no "time left", no bar.
                    if (duration > 0 && position in 1000 until duration) timeLeft(duration - position) else null,
                ).joinToString(getString(R.string.sep))
                val short = str("short_description").orEmpty()
                val sub = details.ifEmpty { short } // e.g. a video's channel and age
                val plot = str("long_description") ?: short.takeIf { details.isNotEmpty() }.orEmpty()
                val progress = if (duration > 0 && position >= 1000) (position * 100 / duration).toInt().coerceIn(0, 100) else 0
                val prog = Prog(title, sub, progress, str("thumbnail_uri") ?: str("poster_art_uri"), str("intent_uri"), str("package_name"), plot)
                out += Listed(engagementMillis(num("last_engagement_time_utc_millis")), num("channel_id"), prog, num("weight"))
            }
        }
        return out
    }

    private fun hideKey(pkg: String?, title: String) = "$pkg/$title"

    /** We can't delete another app's Watch Next row, so hiding is a local filter. */
    private fun hideWatch(p: Prog) {
        val hidden = prefs.getStringSet("hidden_watch", emptySet())!! + hideKey(p.pkg, p.title)
        prefs.edit().putStringSet("hidden_watch", hidden).apply()
        Toast.makeText(this, R.string.hidden_from_home, Toast.LENGTH_SHORT).show()
        refreshWatchNext()
    }

    /** Small source-app mark for the details line: black logo when we have one, else greyscale icon. */
    private fun sourceIcon(pkg: String?): Drawable? {
        if (pkg == null) return null
        LOGOS[pkg]?.takeIf { !it.second }?.let { return getDrawable(it.first)!!.mutate().apply { setTint(fg) } }
        return try {
            packageManager.getApplicationIcon(pkg).mutate().apply { colorFilter = GREYSCALE }
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** A number the app gave as text ("3"), in the language's digits (۳ in Persian). */
    private fun digits(n: String) = n.toIntOrNull()?.let { "%d".format(it) } ?: n

    private fun timeLeft(ms: Long): String {
        val min = ms / 60_000
        return if (min >= 60) getString(R.string.time_left_h, min / 60, min % 60) else if (min > 0) getString(R.string.time_left_min, min) else getString(R.string.almost_done)
    }

    private fun showCards(row: LinearLayout, list: List<Prog>) {
        val key = list.joinToString("|") { "${it.title}/${it.sub}/${it.progress}/${it.image}" }
        if (key == rowKeys[row]) { // unchanged: keep views (and focus) as they are, just fill in missing posters
            retryPosters()
            return
        }
        rowKeys[row] = key
        val focusedAt = row.indexOfChild(currentFocus?.parent as? View)
        row.removeAllViews()
        rowOf(row)!!.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        // ~16 ms per card here and only four show at once: build them four per frame, not all 20 in one.
        fun addCards(from: Int) {
            if (rowKeys[row] != key) return // a newer list replaced this one
            list.subList(from, minOf(from + 4, list.size)).forEach { row.addView(watchCard(it, row.childCount)) }
            if (from + 4 < list.size) ui.post { addCards(from + 4) }
        }
        addCards(0)
        if (focusedAt >= 0) {
            ((row.getChildAt(focusedAt.coerceAtMost(row.childCount - 1)) as? LinearLayout)?.getChildAt(0) ?: firstRowEntry())?.requestFocus()
        } else if (!navigated && list.isNotEmpty()) {
            firstRowEntry()?.requestFocus() // still on the opening screen: start at the top row
        }
    }
    /**
     * 30nama's landscape card, 400 × 225 at 1080p: the art with a 6 px progress bar inset 12 inside it, and the
     * details under it ("S1 · E5 · 23 min left"). The title is on the billboard. Focus: scale 1.06, a 4 px white
     * ring 6 px outside the card, and a lift shadow.
     */
    private fun watchCard(p: Prog, index: Int): View {
        val gapBefore = index > 0
        val w = dp(200)
        val radius = dp(6).toFloat()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (gapBefore) marginStart = dp(ITEM_GAP)
            }
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(if (dark) 0xFF20242F.toInt() else 0xFFDDE1E5.toInt())
            }
            clipToOutline = true
        }
        val frame = FrameLayout(this).apply {
            addView(img, MATCH_PARENT, MATCH_PARENT)
            if (p.progress > 0) addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = p.progress
                progressDrawable = progressBarDrawable()
            }, FrameLayout.LayoutParams(MATCH_PARENT, dp(3), Gravity.BOTTOM).apply { setMargins(dp(6), 0, dp(6), dp(6)) })
        }
        style(frame, 0, card = false, lift = 1f, bare = true, onFocus = cardFocus(frame, radius))
        frame.contentDescription = p.title
        frame.setOnClickListener { open(p) }
        frame.setTag(R.id.watchRow, p) // holding OK hides it (see onHold)
        col.addView(frame, LinearLayout.LayoutParams(w, w * 9 / 16))
        col.addView(label(p.sub.ifEmpty { p.title }, 13f).apply {
            alpha = 0.72f
            setPadding(0, dp(14), 0, 0)
        })
        img.tag = p.image
        if (index < EAGER_POSTERS) loadPoster(img, p.image) // the rest load as focus comes near (loadNear)
        return col
    }

    /** A card's picture (column → frame → image), or null for an app tile. */
    private fun posterOf(card: View?) = ((card as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.getChildAt(0) as? ImageView

    /** Loads the pictures of the cards from [at] to a screenful past it, so they're there before focus arrives. */
    private fun loadNear(strip: ViewGroup, at: Int) {
        for (i in at until minOf(at + EAGER_POSTERS, strip.childCount)) {
            val img = posterOf(strip.getChildAt(i)) ?: return
            if (img.drawable == null) loadPoster(img, img.tag as? String)
        }
    }
    // ---------- rows, menu and billboard (the 30nama home layout) ----------
    // The rows stack scrolls so the focused row's title sits at y 640 px, the rows above fading out, and
    // each track glides so its focused item sits at the content edge. Above them the billboard names
    // what's focused; a card's picture, once focus rests on it, fades in behind everything.

    /** One home row: its name over a sideways strip of tiles or cards. Hidden until it has something; returns the strip. */
    private fun makeRow(title: String): LinearLayout {
        // The strip holds the room for focus lifts and rings (FOCUS_ROOM round it): its track clips, and a clipping
        // parent also clips each child to its own bounds.
        val strip = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(dp(FOCUS_ROOM), dp(14), dp(FOCUS_ROOM), dp(18))
        }
        rows.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            // 32 px bold, text-2 at rest and text-1 on the focused row (see glideRows).
            addView(label(title, 16f).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                alpha = 0.72f
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(92) })
            // The track starts at the content edge (x 184 px) and glides so the focused item sits there,
            // the ones before it sliding on under the menu; it runs to the screen's end edge.
            addView(SnapScrollView(context, null).apply {
                isHorizontalScrollBarEnabled = false
                // Items sliding on under the menu fade out as they pass the content edge (x 92), instead of showing
                // through the glass. Android's fading edge would start at the padding, over the focused item itself.
                setOnScrollChangeListener { track, x, _, _, _ ->
                    val edge = dp(92).toFloat()
                    for (i in 0 until strip.childCount) strip.getChildAt(i).let { item ->
                        // How far the item has slid past the content edge, 92 in from the start side (the right, right to left).
                        // strip.left already includes the padding.
                        val past = if (rtl) strip.left + item.right - x - (track.width - edge) else edge - (strip.left + item.left - x)
                        item.alpha = if (past <= dp(2)) 1f else (1f - past / item.width).coerceIn(0f, 1f)
                    }
                }
                clipToPadding = false
                setPaddingRelative(dp(92 - FOCUS_ROOM), 0, dp(48 - FOCUS_ROOM), 0) // items still start at x 92
                addView(strip)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
        return strip
    }
    private fun kids(g: ViewGroup) = (0 until g.childCount).map { g.getChildAt(it) }

    /** The row (child of [rows]) that [v] sits in, or null outside the rows. */
    private fun rowOf(v: View?): View? {
        var x = v
        while (x != null && x.parent !== rows) x = x.parent as? View
        return x
    }

    /** Where focus lands entering [row]: always its first tile or card (a row starts over each time you come back). */
    private fun entry(row: View): View? {
        val first = (((row as ViewGroup).getChildAt(1) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(0) ?: return null
        return if (first.isFocusable) first else (first as ViewGroup).getChildAt(0)
    }

    private fun firstRowEntry() = kids(rows).firstOrNull { it.visibility == View.VISIBLE }?.let { entry(it) }

    /** Focus moved: open or close the menu, glide its row and track into place, rewind the row left, update the billboard. */
    private fun onHomeFocus(@Suppress("UNUSED_PARAMETER") old: View?, v: View?) {
        if (::dash.isInitialized) { keyLogLine("focus -> ${viewName(v)}"); showBuild() }
        if (v != null && inDash(v)) { if (railOpen) setRail(false); return } // OUSWIS home: none of Koolest's rail, rows or billboard
        val inRail = (v?.parent as? View)?.parent === railItems
        if (inRail != railOpen) setRail(inRail)
        val row = rowOf(v)
        if (row != null) {
            // Moving to another row: the one left slides back to its start, where focus will land on return.
            rowOf(lastRowItem)?.takeIf { it !== row }?.let { left ->
                val track = (left as ViewGroup).getChildAt(1) as ViewGroup
                ObjectAnimator.ofInt(track, "scrollX", if (rtl) trackEnd(track) else 0).apply {
                    setAutoCancel(true)
                    duration = 320
                    interpolator = EMPH
                }.start()
            }
            lastRowItem = v
            rowStack.post { // posted: a row just shown has no position yet
                glideRows(row)
                glideStrip(v!!)
                val item = itemOf(v)
                (item.parent as? ViewGroup)?.let { loadNear(it, it.indexOfChild(item)) }
            }
        }
        if (!inRail) focusShelf(v.takeIf { row != null }) // the billboard stays up behind the open menu
    }

    private fun glideRows(row: View) {
        ObjectAnimator.ofInt(rowStack, "scrollY", row.top).apply {
            setAutoCancel(true)
            duration = 420
            interpolator = EMPH
        }.start()
        for (r in kids(rows)) {
            val a = if (r.top < row.top) 0f else 1f
            if (r.alpha != a) r.animate().alpha(a).setDuration(240).withLayer().start()
            (r as ViewGroup).getChildAt(0).alpha = if (r === row) 1f else 0.72f
        }
    }

    /** A track's largest scroll: its far end, or its start right to left, where tracks begin scrolled all the way. */
    private fun trackEnd(track: ViewGroup) =
        (track.getChildAt(0).width - (track.width - track.paddingLeft - track.paddingRight)).coerceAtLeast(0)

    /** Slides [v]'s track so its item sits at the content edge (clamped at the track's end). */
    private fun glideStrip(v: View) {
        val item = itemOf(v)
        val strip = item.parent as View
        val track = strip.parent as ViewGroup
        // Right to left the edge is the item's right side, 92 in from the screen's right.
        val to = if (rtl) strip.left + item.right + strip.paddingRight + track.paddingRight - track.width else item.left - strip.paddingLeft
        ObjectAnimator.ofInt(track, "scrollX", to.coerceIn(0, trackEnd(track))).apply {
            setAutoCancel(true)
            duration = 320
            interpolator = EMPH
        }.start()
    }

    /**
     * The menu, a taskbar: Search, Home (here), the pinned apps (Koolest settings → Menu apps; YouTube, Spotify and
     * 30nama to start) and All apps last. Rebuilt only when the pinned apps change.
     */
    private fun buildRail() {
        // Once: a menu already set up by hand gets the consoles too (they joined the menu after it was first set).
        val consoles = apps.filter { it.pkg.startsWith(HDMI) && deviceLogo(it.label).res != R.drawable.logo_dev_hdmi }.sortedBy { it.label }.map { it.pkg }
        val saved = prefs.getString("rail_apps", null)
        if (saved != null && consoles.isNotEmpty() && !prefs.getBoolean("rail_consoles", false)) {
            prefs.edit().putBoolean("rail_consoles", true).apply()
            saveRailApps(railApps() + consoles.filter { it !in railApps() })
            return // saveRailApps built it
        }
        val pinned = railApps().mapNotNull { pkg -> apps.firstOrNull { it.pkg == pkg } }
        val key = pinned.joinToString(",") { "${it.pkg}=${it.label}" } // a console's mark follows its name
        if (key == railKey) return
        railKey = key
        railItems.removeAllViews()
        // 33 dp each, squeezed when a long menu would run off the screen (less the two gaps between groups).
        railItemHeight = minOf(dp(33), (resources.displayMetrics.heightPixels - dp(60 + 2 * RAIL_GAP)) / (pinned.size + 3))
        railLabels.clear()
        railItem(R.id.railSearch, getDrawable(R.drawable.rail_search)!!, getString(R.string.search)) { search() }
        railItem(R.id.railHome, getDrawable(R.drawable.rail_home)!!, getString(R.string.home), current = true) { leaveRail() }
        pinned.forEachIndexed { i, a -> railItem(View.generateViewId(), railIcon(a), a.label, app = true, gap = i == 0) { launch(a) } }
        railItem(R.id.allAppsButton, getDrawable(R.drawable.rail_apps)!!, getString(R.string.all_apps), gap = true) { openAllApps() }
        // The capsule and card hug the items (they're siblings of the list, not its parent): 6 dp above and below.
        val h = (pinned.size + 3) * railItemHeight + dp(2 * RAIL_GAP + 12)
        for (id in intArrayOf(R.id.railRest, R.id.railPanel)) findViewById<View>(id).let { it.layoutParams = it.layoutParams.apply { height = h } }
    }

    private var railItemHeight = 0

    /** The pinned menu apps; until changed in settings, the usual streaming apps and every named console. */
    private fun railApps() = prefs.getString("rail_apps", null)?.split(',')?.filter { it.isNotEmpty() }
        ?: (DEFAULT_RAIL.split(',') + apps.filter { it.pkg.startsWith(HDMI) && deviceLogo(it.label).res != R.drawable.logo_dev_hdmi }.sortedBy { it.label }.map { it.pkg })

    /** An app's own icon; a console, a tiny version of its tile (its mark on its colour). */
    private fun railIcon(a: App): Drawable {
        if (!a.pkg.startsWith(HDMI)) return a.icon
        val d = deviceLogo(a.label)
        val mark = getDrawable(d.res)!!.mutate().apply { setTint(if (d.colour != null) d.ink else fg) }
        return LayerDrawable(arrayOf(ColorDrawable(d.colour ?: 0xFF20242F.toInt()), android.graphics.drawable.InsetDrawable(mark, dp(1))))
    }

    private fun saveRailApps(pkgs: List<String>) {
        prefs.edit().putString("rail_apps", pkgs.joinToString(",")).apply()
        buildRail()
        if (::dash.isInitialized) dashDock()
    }
    /**
     * One menu item, 68 px tall (a little under 30nama's 72, so a dozen fit): a 40 px icon (text-3, the current one text-1 with a 4 × 28 accent bar at
     * the edge) and its label, shown once the menu opens. Focused, it's a white 300 × 64 pill.
     */
    private fun railItem(id: Int, icon: Drawable, name: String, current: Boolean = false, app: Boolean = false, gap: Boolean = false, action: () -> Unit) {
        val rest = if (current) fg else fg and 0xFFFFFF or (if (dark) 0x75000000 else 0xA6000000.toInt())
        val img = ImageView(this).apply {
            setImageDrawable(icon)
            if (app) {
                // Apps keep their own colours in a soft rounded square, softened at rest in dark; in light, fading toward
                // the white glass only washed them out.
                if (dark) alpha = 0.7f
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, view.width, view.height, view.width * 0.28f)
                }
                clipToOutline = true
                // An iOS-style hairline round the icon, so dark ones (PS3, Crave) keep their edge on the glass.
                foreground = GradientDrawable().apply {
                    cornerRadius = dp(26) * 0.28f
                    setStroke(dp(1), if (dark) 0x33FFFFFF else 0x1A000000)
                }
            } else {
                setColorFilter(rest)
            }
        }
        val text = label(name, 14f).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            alpha = 0f
            railLabels += this
        }
        val pill = GradientDrawable().apply { cornerRadius = dp(16).toFloat() }
        val item = LinearLayout(this).apply {
            this.id = id
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            contentDescription = name
            background = pill
            setPaddingRelative(dp(8), 0, dp(10), 0)
            addView(img, LinearLayout.LayoutParams(dp(if (app) 26 else 20), dp(if (app) 26 else 20)).apply { if (!app) marginStart = dp(3) }) // glyphs centred on the icons
            addView(text, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(if (app) 12 else 15) })
            setOnClickListener { action() }
            setOnFocusChangeListener { _, focused ->
                pill.setColor(if (focused) focusFill else 0)
                if (app) { if (dark) img.alpha = if (focused) 1f else 0.7f } else img.setColorFilter(if (focused) focusInk else rest)
                text.setTextColor(if (focused) focusInk else fg)
            }
        }
        railItems.addView(FrameLayout(this).apply {
            if (current) addView(View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(1).toFloat()
                    setColor(ACCENT)
                }
            // START with the margins: with no side given, a frame places its child by the left margin, whatever the direction.
            }, FrameLayout.LayoutParams(dp(2), dp(14), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(20) }) // inside the capsule
            addView(item, FrameLayout.LayoutParams(dp(150), railItemHeight - dp(2), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(21) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, railItemHeight).apply { if (gap) topMargin = dp(RAIL_GAP) })
    }

    /** Focus entering the menu opens it: panel and labels fade in (labels 20 ms apart), the screen behind dims. */
    private fun setRail(open: Boolean) {
        railOpen = open
        val t = if (open) 1f else 0f
        // Before Android 10 (no live backdrop): the screen behind keeps moving while the menu is open (rows glide back
        // on Home, art cross-fades), so the glass retakes its view 5 times a second until the menu closes.
        ui.removeCallbacks(snapTick)
        backdrop.snapshot = if (open && backdrop.live == null) homeSnapshot() else null
        if (open && backdrop.live == null) ui.postDelayed(snapTick, 200)
        findViewById<View>(R.id.railPanel).animate().alpha(t).setDuration(240).setInterpolator(EASE_OUT).setUpdateListener(onUiThread).start() // its glass is recorded only while it shows
        findViewById<View>(R.id.railRest).animate().alpha(1 - t).setDuration(240).setInterpolator(EASE_OUT).setUpdateListener(onUiThread).start() // else it shows through the card
        val dim = findViewById<View>(R.id.railDim)
        val dimColor = if (dark) ground else Color.BLACK
        dim.animate().alpha(t * if (dark) 0.7f else 0.25f).setDuration(240).setInterpolator(EASE_OUT)
            .setUpdateListener { backdrop.dim = (dimColor and 0xFFFFFF) or ((dim.alpha * 255).toInt() shl 24) }.start()
        railLabels.forEachIndexed { i, l ->
            l.animate().alpha(t).setStartDelay(if (open) i * 20L else 0L).setDuration(240).setInterpolator(EASE_OUT).start()
        }
    }

    private val snapTick = object : Runnable {
        override fun run() {
            if (!railOpen) return
            backdrop.snapshot = homeSnapshot()
            ui.postDelayed(this, 200)
        }
    }

    /** The glass panes and the menu's dimming: never drawn into what the glass shows (glass on glass, and a loop). */
    private val glassLayers by lazy { listOf(R.id.topBar, R.id.rail, R.id.railDim).map { findViewById<View>(it) } }

    /**
     * For animators on the layers [drawHome] draws and on the glass panes: a listener keeps the animation on the UI thread, so a frame and
     * a new backdrop recording follow every step. Without one, Android may run it on the render thread alone, and
     * the glass would show the end state while the screen behind is still fading.
     */
    private val onUiThread = android.animation.ValueAnimator.AnimatorUpdateListener {}

    /** The home screen as it's drawn now, in screen pixels, without [glassLayers]: what's behind the glass. */
    private fun drawHome(c: Canvas) {
        fun layer(v: View) {
            if (v.visibility != View.VISIBLE || v.alpha <= 0f || v in glassLayers) return
            val saved = c.save()
            c.translate(v.left.toFloat(), v.top.toFloat())
            c.concat(v.matrix) // translation and scale (rows gliding, cards lifting)
            if (v.alpha < 1f) c.saveLayerAlpha(0f, 0f, v.width.toFloat(), v.height.toFloat(), (v.alpha * 255).toInt())
            val group = v as? ViewGroup
            // content holds the glass itself: its children one by one, so the bar and the menu can be left out.
            if (v.id == R.id.content && group != null) for (i in 0 until group.childCount) layer(group.getChildAt(i)) else v.draw(c)
            c.restoreToCount(saved)
        }
        homeLayers.forEach(::layer)
    }

    /** The glass that shows [Backdrop.live]: the top bar and the menu's resting capsule and open card. */
    private val glassPanes by lazy { listOf(R.id.topBar, R.id.railRest, R.id.railPanel).map { findViewById<View>(it) } }
    private val paneAt = IntArray(2)

    /**
     * Records what's behind the glass into [Backdrop.live], before every frame the window draws. Only references to
     * the views' own GPU drawings go in, at a quarter size, so the glass shows the screen as it is in that same frame.
     * Each pane's area is recorded on its own, clipped: the GPU skips everything the glass doesn't cover.
     */
    @android.annotation.TargetApi(29)
    private fun recordBackdrop() {
        val node = backdrop.live ?: return
        val m = resources.displayMetrics
        node.setPosition(0, 0, m.widthPixels / 4, m.heightPixels / 4)
        val edge = dp(4).toFloat() // a little more round each pane, for the smoothing where it's scaled back up
        val c = node.beginRecording()
        try {
            c.scale(.25f, .25f)
            for (pane in glassPanes) if (pane.isShown && pane.alpha > 0f) { // the menu's card is there only while open
                pane.getLocationOnScreen(paneAt)
                val saved = c.save()
                c.clipRect(paneAt[0] - edge, paneAt[1] - edge, paneAt[0] + pane.width + edge, paneAt[1] + pane.height + edge)
                c.drawColor(ground)
                drawHome(c)
                c.restoreToCount(saved)
            }
        } finally {
            node.endRecording()
        }
    }

    /**
     * The home screen as it's drawn now, without the menu and its dimming, at a quarter size: what the open menu's
     * glass shows. Drawn in software, so it's taken between frames and nothing flickers.
     */
    private fun homeSnapshot(): Bitmap? = try {
        val m = resources.displayMetrics
        val bmp = Bitmap.createBitmap(m.widthPixels / 4, m.heightPixels / 4, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(ground)
            scale(.25f, .25f)
            drawHome(this)
        }
        bmp
    } catch (e: Exception) { // a hardware bitmap a software canvas can't draw: the glass falls back to the picture
        null
    }

    /** Back to the row item the menu was opened from (Right, Back, or Home in the menu). */
    private fun leaveRail() {
        (lastRowItem?.takeIf { it.isAttachedToWindow } ?: firstRowEntry())?.requestFocus()
    }

    /** The TV's own search (Google TV's search screen), or the assistant where that's what search is. */
    private fun search() {
        for (action in listOf("android.search.action.GLOBAL_SEARCH", Intent.ACTION_ASSIST)) {
            try {
                return startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                // try the next
            }
        }
        Toast.makeText(this, R.string.no_search, Toast.LENGTH_SHORT).show()
    }
    private val shelfTick = Runnable {
        val v = shelfFor
        val card = (v?.getTag(R.id.watchRow) as? Prog)?.image
        // OUSWIS films and series show their poster full screen; prayer and match cards leave the wallpaper.
        val ours = card?.startsWith("ouswis:") == true
        val uri = if (!ours) card else (OUSWIS_ARTS[card] as? ArtSpec.Poster)?.image?.takeIf { it.isNotEmpty() } ?: return@Runnable showArt(null)
        // A screen-size copy of the picture when we have one; else the card's own while that one loads.
        uri?.let { heroArt.get(it) }?.let { return@Runnable showArt(it) }
        if (!ours) artOf(v)?.let { showArt(it) }
        if (uri == null) return@Runnable
        posterIo.execute {
            val big = try {
                hiRes(uri)?.let { decodeOrNull(it, resources.displayMetrics.widthPixels, Bitmap.Config.ARGB_8888) }
                    ?: decode(uri, resources.displayMetrics.widthPixels, Bitmap.Config.ARGB_8888)
            } catch (e: Exception) {
                null
            } ?: return@execute
            ui.post {
                heroArt.put(uri, big)
                if (shelfFor === v) showArt(big, swap = true)
            }
        }
    }

    /** Billboard pictures at screen size (ARGB: no banding in dark skies), the last couple kept for going back. */
    private val heroArt = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** A bigger version of the same picture where the source has one: YouTube's thumbnails come in sizes. */
    private fun hiRes(uri: String): String? =
        Regex("(https?://i\\d?\\.ytimg\\.com/vi/[^/]+/)(?:hq|mq|sd)default(\\.jpg)").find(uri)?.let { "${it.groupValues[1]}maxresdefault${it.groupValues[2]}" }

    private fun decodeOrNull(uri: String, minWidth: Int, config: Bitmap.Config) = try {
        decode(uri, minWidth, config)
    } catch (e: Exception) {
        null // e.g. no maxres version of this video: the caller falls back to the original
    }

    /**
     * The focused card's own poster. Not from the poster cache: with every card row loaded it holds far
     * fewer posters than are on screen, so the focused one has often been evicted already.
     */
    private fun artOf(v: View?) = ((v as? ViewGroup)?.getChildAt(0) as? ImageView)?.takeIf { it.getTag(R.id.hero) != true }
        ?.drawable.let { it as? android.graphics.drawable.BitmapDrawable }?.bitmap

    private fun focusShelf(v: View?) {
        if (v === shelfFor) return
        shelfFor = v
        ui.removeCallbacks(shelfTick)
        val p = v?.getTag(R.id.watchRow) as? Prog
        val title = p?.title ?: v?.contentDescription?.toString()?.takeIf { rowNames() != "never" }
        if (title == null || editing) {
            shelf.animate().alpha(0f).setDuration(160).setInterpolator(EASE_OUT).setUpdateListener(onUiThread).start()
        } else {
            val header = ((rowOf(v) as ViewGroup).getChildAt(0) as TextView).text.toString()
            val source = p?.pkg?.let { pkg -> apps.firstOrNull { it.pkg == pkg }?.label }?.takeIf { it != header.substringBefore(getString(R.string.sep)) } // "YouTube · Trending" names it
            findViewById<TextView>(R.id.shelfEyebrow).text = listOfNotNull(header, source).joinToString(getString(R.string.sep))
            findViewById<TextView>(R.id.shelfTitle).text = title
            findViewById<TextView>(R.id.shelfMeta).text = p?.sub.orEmpty()
            findViewById<TextView>(R.id.shelfPlot).apply {
                text = p?.plot.orEmpty()
                visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            }
            shelf.alpha = 0f
            shelf.translationY = dp(10).toFloat()
            shelf.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(EMPH).setUpdateListener(onUiThread).start()
        }
        // The art waits for focus to settle, so moving along a row doesn't flash every poster. A card whose picture
        // is still on its way keeps the current art up until it arrives; only items without art (apps) clear it.
        if (p != null) ui.postDelayed(shelfTick, 280) else showArt(null)
    }

    /** Cross-fades the billboard art to [art] (no dip to the wallpaper between cards); [swap] sharpens the same picture in place. */
    private fun showArt(art: Bitmap?, swap: Boolean = false) {
        val wallpaper = findViewById<View>(R.id.wallpaper)
        if (::dash.isInitialized) { wallpaper.visibility = View.VISIBLE; return } // the OUSWIS home keeps its wallpaper
        updateBackdrop(art ?: wallpaperBmp)
        if (art == null) {
            wallpaper.visibility = View.VISIBLE
            return run { hero.animate().alpha(0f).setDuration(420).setInterpolator(EASE_OUT).setUpdateListener(onUiThread).start() }
        }
        val now = (hero.drawable as? android.graphics.drawable.TransitionDrawable)?.getDrawable(1) ?: hero.drawable
        // Same picture already set (e.g. back on the first card after an app tile faded the art out): keep it, but
        // still stop that fade-out and bring it back up below. Returning early here left the wallpaper showing.
        if ((now as? CenterCrop)?.bitmap !== art) {
            val next = CenterCrop(art)
            if (swap || now == null || hero.alpha == 0f) {
                hero.setImageDrawable(next)
            } else {
                hero.setImageDrawable(android.graphics.drawable.TransitionDrawable(arrayOf(now, next)).apply {
                    isCrossFadeEnabled = true
                    startTransition(360)
                })
            }
        }
        hero.animate().cancel()
        // Once the art is fully up it hides the wallpaper completely: stop drawing the wallpaper under it.
        if (hero.alpha < 1f) hero.animate().alpha(1f).setDuration(480).setInterpolator(EASE_OUT).setUpdateListener(onUiThread)
            .withEndAction { if (hero.alpha == 1f) wallpaper.visibility = View.INVISIBLE }.start()
        else wallpaper.visibility = View.INVISIBLE
    }

    private fun progressBarDrawable(): Drawable {
        fun bar(color: Int) = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(color) }
        return LayerDrawable(arrayOf(
            bar(0x38FFFFFF), // white 22 %: the bar sits on the art, in either theme
            ClipDrawable(bar(ACCENT), Gravity.START, ClipDrawable.HORIZONTAL),
        )).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun open(p: Prog) {
        if (p.pkg == OUSWIS_PKG) {
            p.intent?.takeIf { it.startsWith(SERIES_SCHEME) }?.let { return openSeries(it.removePrefix(SERIES_SCHEME), p.title) }
            if (p.intent == null) return // prayer and match cards: the billboard says it all
        }
        prefs.edit().putLong("t_${p.pkg}", System.currentTimeMillis()).putInt("n_${p.pkg}", prefs.getInt("n_${p.pkg}", 0) + 1).apply()
        val card = try {
            Intent.parseUri(p.intent, Intent.URI_INTENT_SCHEME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (e: Exception) {
            null
        }
        if (card == null || !tryStart(card, zoomFromFocus())) {
            p.pkg?.let { packageManager.getLeanbackLaunchIntentForPackage(it) ?: packageManager.getLaunchIntentForPackage(it) }
                ?.let { tryStart(it, zoomFromFocus()) }
        }
    }

    private fun loadPoster(v: ImageView, uri: String?) {
        if (uri == null) return
        posters.get(uri)?.let { v.setTag(R.id.hero, null); v.setImageBitmap(it); return }
        v.tag = uri
        loading[uri]?.let { it += v; return } // already on its way (the same show in two rows)
        loading[uri] = mutableListOf(v)
        posterIo.execute {
            val bmp = try {
                decode(uri)
            } catch (e: Exception) {
                android.util.Log.w("Koolest", "poster failed: $uri ($e)") // retried by retryPosters()
                null
            }
            ui.post {
                val waiting = loading.remove(uri).orEmpty()
                if (bmp == null) return@post waiting.filter { it.tag == uri && it.drawable == null }.forEach(::posterFallback)
                posters.put(uri, bmp)
                for (w in waiting) if (w.tag == uri) {
                    w.setTag(R.id.hero, null)
                    w.setImageBitmap(bmp)
                    if (w.parent === shelfFor) ui.postDelayed(shelfTick, 0) // the focused card's poster just arrived
                }
            }
        }
    }

    /** Cards whose poster never arrived (offline, server timeout) try again; ones not yet near focus wait for it. */
    private fun retryPosters() {
        for (strip in cardRows.values) kids(strip).take(EAGER_POSTERS).forEach { card ->
            val img = posterOf(card) ?: return@forEach
            if (img.drawable == null || img.getTag(R.id.hero) == true) loadPoster(img, img.tag as? String)
        }
    }

    /** A card whose picture can't be had (its server is down): the app's own banner instead of a blank card. */
    private fun posterFallback(img: ImageView) {
        val pkg = ((img.parent as? View)?.getTag(R.id.watchRow) as? Prog)?.pkg ?: return
        val banner = apps.firstOrNull { it.pkg == pkg }?.banner ?: return
        img.setImageDrawable(banner.constantState?.newDrawable(resources) ?: return)
        img.setTag(R.id.hero, true) // not art: the billboard skips it and retryPosters tries again
    }

    /** Downsample to card size in RGB_565 so a dozen posters stay around 1-2 MB. */
    private fun decode(uri: String, minWidth: Int = dp(220), config: Bitmap.Config = Bitmap.Config.RGB_565): Bitmap? = try {
        decodeSampled(uri, minWidth, config)
    } catch (e: OutOfMemoryError) {
        null // too big for this TV: shown like a picture that failed to load
    }

    private fun decodeSampled(uri: String, minWidth: Int, config: Bitmap.Config): Bitmap? {
        if (uri.startsWith("ouswis:")) return ouswisArt(uri)
        val bytes = openStream(uri).use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= minWidth) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun openStream(uri: String): InputStream =
        if (uri.startsWith("http")) {
            (URL(uri).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }.inputStream
        } else {
            contentResolver.openInputStream(Uri.parse(uri)) ?: throw IOException("no stream for $uri")
        }

    // ---------- shared view bits ----------

    /**
     * 30nama focus: the focused card fills with the focus colour (posters keep their art and get a focus
     * ring instead), scales up and lifts. No resting shadow; depth appears only on focus.
     * Only transform/alpha/colour change, so it stays on the GPU and costs no re-layout.
     */
    private fun style(v: View, radius: Int, card: Boolean, lift: Float = 1.08f, bare: Boolean = false, onFocus: ((Boolean) -> Unit)? = null) {
        // shortcut: the ring is drawn inside the edge (the card clips to its outline), not 6 px outside as in 30nama.
        val ring = GradientDrawable().apply {
            cornerRadius = radius.toFloat()
            setStroke(dp(2), focusFill)
            alpha = 0
        }
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (card) cardRest else intArrayOf(0, 0)).apply {
            cornerRadius = radius.toFloat()
        }
        // Bare (app marks): no card, ring or clip; the caller draws its own focus, which may spill past the bounds.
        if (!bare) {
            v.background = bg
            v.foreground = ring
            v.clipToOutline = true
        }
        // The focus lift's shadow: deep in dark; in light a soft grey one, as black looked like a hole in the page.
        if (Build.VERSION.SDK_INT >= 28) { // shadow colours are Android 9+; before that, the default grey
            v.outlineSpotShadowColor = if (dark) Color.BLACK else 0x40000000
            v.outlineAmbientShadowColor = if (dark) Color.BLACK else 0x26000000
        }
        v.elevation = 0f
        v.isFocusable = true
        v.isClickable = true
        v.setOnLongClickListener { if (!holdFired) fireHold(v); true }
        v.setOnFocusChangeListener { _, focused ->
            ring.alpha = if (focused) 255 else 0
            if (card) bg.colors = if (focused) cardLit else cardRest
            v.animate()
                .scaleX(if (focused) lift else 1f).scaleY(if (focused) lift else 1f)
                .translationZ(if (focused) dp(18).toFloat() else 0f)
                .setDuration(220).setInterpolator(EASE_OUT).start()
            onFocus?.invoke(focused)
        }
    }

    private fun label(text: String, size: Float) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(fg)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val TV_LISTINGS = "android.permission.READ_TV_LISTINGS"
        const val WRITE_SECURE = "android.permission.WRITE_SECURE_SETTINGS"
        const val ROLE_REQUEST = 2
        val HOME_INTENT = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        const val CITY_ROW = 14 // positions in the settings list (see renderSettings), not where they show
        /** Settings groups: name, a hint of what's in it, and its settings (positions in renderSettings' list) in show order. */
        val SETTINGS_GROUPS = listOf(
            Triple(R.string.ouswis_group, R.string.ouswis_hint, listOf(VERSION_ROW, XTREAM_ROW, OUSWIS_REFRESH_ROW, KEYS_ROW, CARRIERS_ROW, MATCH_LOG_ROW, CRASH_LOG_ROW)),
            Triple(R.string.look, R.string.look_hint, listOf(LANG_ROW, MOTION_ROW, ADHAN_ROW, 1, 2, 3, 4, 5)),
            Triple(R.string.bg_title, R.string.bg_hint, listOf(BG_ROW)), // its own page of pictures (settingsHome)
            Triple(R.string.home_screen, R.string.home_screen_hint, listOf(ROWS_ROW, 0, 22, HOME_MUSIC_ROW, BAR_DATES_ROW, 6, 7, 8, 9)),
            Triple(R.string.row_continue, R.string.continue_hint, listOf(PER_APP_ROW, 11, 10)),
            Triple(R.string.weather, R.string.weather_hint, listOf(12, 13, 14)),
            Triple(R.string.screensaver, R.string.screensaver_hint, listOf(15, DATES_ROW, MUSIC_ROW, 16, START_ROW, SLEEP_ROW, 17)),
            Triple(R.string.this_tv, R.string.this_tv_hint,
                if (SelfAdb.AVAILABLE) listOf(18, SMOOTH_VOLUME_ROW, ADB_SETUP_ROW, 19, ONLY_LAUNCHER_ROW, 21, 20) else listOf(18, SMOOTH_VOLUME_ROW, 19, 21, 20)),
            Triple(R.string.remote_buttons, R.string.remote_hint, listOf(REMOTE_ROW)), // opens its own page (settingsHome)
            Triple(R.string.about, R.string.about_hint, listOf(ABOUT_ROW)), // its own page too, not in renderSettings' list
        )
        const val LANG_ROW = 32
        const val XTREAM_ROW = 36
        const val OUSWIS_REFRESH_ROW = 37
        const val KEYS_ROW = 38
        const val VERSION_ROW = 39
        const val MOTION_ROW = 40
        const val MATCH_LOG_ROW = 41
        const val CRASH_LOG_ROW = 42
        const val ADHAN_ROW = 43
        const val CARRIERS_ROW = 44
        const val PAGE_H = 800 // dp: the home's page (the screen is 540)
        const val HERO_GOLD = 0xFFE8C26A.toInt()
        /** The "package" of OUSWIS's own cards (films, series, matches, prayer times). */
        const val OUSWIS_PKG = "io.ouswis.glasstv.rows"
        const val SERIES_SCHEME = "ouswis-series:"
        @Volatile var OUSWIS_MOVIES: List<XItem> = emptyList()
        @Volatile var OUSWIS_SERIES: List<XItem> = emptyList()
        @Volatile var OUSWIS_MATCHES: List<Match> = emptyList()
        /** ESPN's list, kept only for when the site can't be read. */
        @Volatile var OUSWIS_ESPN: List<Match> = emptyList()
        /** Each match's channel, worked out ahead (match key → the channel's copies and what the sites call it). */
        @Volatile var OUSWIS_MATCH_OPTS: Map<String, LiveTv.Options> = emptyMap()
        @Volatile var OUSWIS_X_AT = 0L
        @Volatile var OUSWIS_MATCHES_AT = 0L
        @Volatile var OUSWIS_X_STATE = "none" // none, loading, ok, error
        @Volatile var OUSWIS_X_ERROR = ""
        @Volatile var OUSWIS_MATCH_STATE = "loading" // loading, ok, error
        /** What each OUSWIS card picture shows, by its "ouswis:…" address (kept across screen rebuilds). */
        val OUSWIS_ARTS = java.util.concurrent.ConcurrentHashMap<String, ArtSpec>()
        const val REMOTE_ROW = 33
        const val PER_APP_ROW = 34
        const val SMOOTH_VOLUME_ROW = 35
        const val BG_ROW = 101 // never an index into renderSettings' list: settingsHome opens backgroundPage() instead
        /** The home's backgrounds (Settings → Background), in the viewer's order; the first is the original. */
        val HOME_BGS = intArrayOf(R.drawable.home_background, R.drawable.home_bg_02, R.drawable.home_bg_03, R.drawable.home_bg_04,
            R.drawable.home_bg_05, R.drawable.home_bg_06, R.drawable.home_bg_07, R.drawable.home_bg_08, R.drawable.home_bg_09,
            R.drawable.home_bg_10, R.drawable.home_bg_11, R.drawable.home_bg_12, R.drawable.home_bg_13)
        val HOME_BG_THUMBS = intArrayOf(R.drawable.home_bg_01_thumb, R.drawable.home_bg_02_thumb, R.drawable.home_bg_03_thumb,
            R.drawable.home_bg_04_thumb, R.drawable.home_bg_05_thumb, R.drawable.home_bg_06_thumb, R.drawable.home_bg_07_thumb,
            R.drawable.home_bg_08_thumb, R.drawable.home_bg_09_thumb, R.drawable.home_bg_10_thumb, R.drawable.home_bg_11_thumb,
            R.drawable.home_bg_12_thumb, R.drawable.home_bg_13_thumb)
        const val ABOUT_ROW = 100 // never an index into renderSettings' list: settingsHome opens about() instead
        /** Each language by its own name; "" (the TV's language) is added in front where they're listed. */
        val LANGUAGES = linkedMapOf("ar" to "العربية", "en" to "English", "fr" to "Français", "fa" to "فارسی")
        const val ADB_SETUP_ROW = 24
        const val ONLY_LAUNCHER_ROW = 25
        const val DATES_ROW = 26
        const val MUSIC_ROW = 27
        const val HOME_MUSIC_ROW = 28
        const val START_ROW = 29
        const val SLEEP_ROW = 30
        const val BAR_DATES_ROW = 31
        const val SLEEP_TIMEOUT = "sleep_timeout" // Settings.Secure, hidden: how long the screensaver runs before the TV sleeps
        const val SCREENSAVER_ROW = 15
        const val HOME_BUTTON_ROW = 18
        const val DEFAULT_HOME_ROW = 19
        const val UPDATE_ROW = 20
        const val LOCK_ROW = 21
        const val MENU_APPS_ROW = 22
        const val ROWS_ROW = 23
        /** Icons beside setting names (groups and rows); app names get the app's own icon instead. */
        val SETTING_ICONS = mapOf(
            R.string.look to R.drawable.ic_s_palette, R.string.home_screen to R.drawable.rail_home, R.string.row_continue to R.drawable.ic_s_history,
            R.string.weather to R.drawable.ic_s_sunny, R.string.screensaver to R.drawable.ic_s_image, R.string.this_tv to R.drawable.ic_s_tv,
            R.string.language to R.drawable.ic_s_text,
            R.string.theme to R.drawable.ic_s_theme, R.string.light_wallpaper to R.drawable.ic_s_image, R.string.dark_wallpaper to R.drawable.ic_s_image,
            R.string.soften_photos to R.drawable.ic_s_gradient, R.string.photo_changes to R.drawable.ic_s_timer, R.string.rows to R.drawable.ic_s_rows,
            R.string.rearrange_apps to R.drawable.ic_s_move, R.string.menu_apps to R.drawable.ic_s_menu, R.string.app_order to R.drawable.ic_s_sort,
            R.string.apps_shown to R.drawable.ic_s_eye, R.string.app_names to R.drawable.ic_s_text, R.string.logo_colours to R.drawable.ic_s_palette,
            R.string.hidden_shows to R.drawable.ic_s_eye, R.string.shows_per_app to R.drawable.ic_s_history, R.string.row_apps to R.drawable.rail_apps, R.string.row_consoles to R.drawable.ic_s_gamepad,
            R.string.units to R.drawable.ic_s_thermo, R.string.location to R.drawable.ic_s_place, R.string.automatic to R.drawable.ic_s_place,
            R.string.preview to R.drawable.ic_s_play, R.string.dates to R.drawable.ic_s_text, R.string.music to R.drawable.ic_s_music, R.string.now_playing to R.drawable.ic_s_music, R.string.top_bar_date to R.drawable.ic_s_text,
            R.string.starts_after to R.drawable.ic_s_timer, R.string.tv_sleeps_after to R.drawable.ic_s_timer, R.string.move_up to R.drawable.ic_s_move, R.string.move_down to R.drawable.ic_s_move, R.string.when_it_starts to R.drawable.ic_s_timer, R.string.home_button to R.drawable.rail_home,
            R.string.default_home to R.drawable.ic_s_tv, R.string.pin_lock to R.drawable.ic_s_lock, R.string.remote_buttons to R.drawable.ic_s_remote, R.string.updates to R.drawable.ic_s_update,
            R.string.keep_home_working to R.drawable.rail_home, R.string.only_launcher to R.drawable.ic_s_tv, R.string.smooth_volume to R.drawable.ic_s_music,
            R.string.open_dev_options to R.drawable.ic_s_tv, R.string.about to R.drawable.ic_s_info, R.string.version to R.drawable.ic_s_info,
            R.string.made_by to R.drawable.ic_s_heart, R.string.whats_new to R.drawable.ic_s_update, R.string.support_koolest to R.drawable.ic_s_heart,
            R.string.website to R.drawable.ic_s_tv, R.string.source_code to R.drawable.ic_s_text, R.string.license to R.drawable.ic_s_text, R.string.try_again to R.drawable.ic_s_update,
        )
        // The menu's apps to start with (any not installed are skipped), followed by the consoles (see railApps).
        const val DEFAULT_RAIL = "com.google.android.youtube.tv,com.netflix.ninja,com.amazon.amazonvideo.livingroom,com.spotify.tv.android,com.nama30.tv"
        val ALL_SORTS = linkedMapOf(
            "home" to R.string.sort_home, "name" to R.string.sort_az, "used" to R.string.most_used, "recent" to R.string.sort_recent,
            "installed" to R.string.sort_installed,
        )
        const val TOGGLE_ON = "\u0000on" // row values drawn as a switch instead of text
        const val TOGGLE_OFF = "\u0000off"
        const val PIN_TRIES = 5 // wrong PINs before a 30 s wait
        const val UNLOCKED_MS = 5 * 60_000L
        const val MEDIA_REQUEST = 3
        val PER_APP_CHOICES = listOf(5, 10, 15) // Continue Watching items per app; the first is the default
        // Channels that list what you're partway through, rather than recommendations (lower case).
        val RESUME_CHANNELS = setOf("continue watching", "keep watching", "resume watching", "continue listening")
        // Focus grows a 200 dp item by 6 dp a side, and its ring sits 5 dp past that: 11 dp, so a 20 dp gap keeps
        // the focused item clear of its neighbours.
        const val FOCUS_LIFT = 1.06f
        const val PANEL_RADIUS = 28 // dp, the settings card
        const val PANEL_PAD = 14 // dp between the card's edge and its rows
        const val ITEM_GAP = 20
        const val FOCUS_ROOM = 14 // dp round a row's items for the focused one's lift and ring (11 dp)
        const val EAGER_POSTERS = 6 // card pictures loaded per row up front (a screenful); the rest as focus nears
        // Apps with their own home rows (what they publish to the TV home screen).
        val YOUTUBE = setOf("com.google.android.youtube.tv", "io.gh.reisxd.tizentube.cobalt")
        val NAMA = setOf("com.nama30.tv", "com.tv30namarn")
        val SPOTIFY = setOf("com.spotify.tv.android")
        val READ_PHOTOS = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_IMAGES" else "android.permission.READ_EXTERNAL_STORAGE"
        /** Minutes between folder photos. */
        val PHOTO_EVERY = listOf(1, 5, 10, 15, 30, 60, 1440)
        const val CHOSEN = "✓"
        const val SITE_URL = "https://github.com/vipkash13-prog/OUSWIS-Glass-TV"
        const val UPSTREAM_URL = "https://github.com/KoolestTVLauncher/Koolest-TV-Launcher" // GPL-3.0 original this is built on
        const val APK_NAME = "OUSWIS-Glass-TV.apk" // the asset every release carries; the in-app updater downloads it
        const val SPONSORS_URL = "https://github.com/sponsors/benymaxparsa"
        const val COFFEE_URL = "https://buymeacoffee.com/parsakamalipour"
        const val REPO = "vipkash13-prog/OUSWIS-Glass-TV" // this repo's releases, which the in-app updater installs
        const val ACCENT = 0xFF8B5CF6.toInt() // OUSWIS violet: progress, switches on, the current PIN box
        const val UNSPLASH = "online:Unsplash photos" // a new photo every "Photo changes", see onlinePhoto
        const val PHOTO_TRIES = 6
        const val RAIL_GAP = 12 // dp between the menu's groups: Search/Home, the apps, All apps
        const val UPDATE_STATUS = "io.ouswis.glasstv.UPDATE_STATUS"
        const val WRITE_EPG ="com.android.providers.tv.permission.WRITE_EPG_DATA"
        /** Opened from the top bar instead (Android TV's, and the phone one that some TV boxes have). */
        val SETTINGS_APPS = setOf("com.android.tv.settings", "com.android.settings")
        const val HDMI = "hdmi:" // App.pkg prefix for HDMI device tiles; the rest is the TV input id
        val BUNDLED_WALLPAPERS = linkedMapOf(
            "Rockies (day)" to R.drawable.wallpaper,
            "Rockies (dusk)" to R.drawable.wallpaper_dark,
            "OUSWIS night" to R.drawable.wallpaper_ouswis,
        )
        val WALLPAPER_NAMES = mapOf(
            "plain:Pure black" to R.string.wp_pure_black, "plain:Soft white" to R.string.wp_soft_white,
            "res:Rockies (day)" to R.string.wp_rockies_day, "res:Rockies (dusk)" to R.string.wp_rockies_dusk, "res:OUSWIS night" to R.string.wp_ouswis_night, UNSPLASH to R.string.wp_unsplash,
        )
        val PIN_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        )
        val EDIT_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        )
        val GREYSCALE = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        // 30nama motion curves: EASE_OUT for focus and small moves, EMPH for big travel (screens, panels, the shelf).
        val EASE_OUT = PathInterpolator(.2f, .8f, .2f, 1f)
        val EMPH = PathInterpolator(.16f, 1f, .3f, 1f)
        @Volatile var APPS: List<App>? = null
        /** Mono marks made by glyph(), by package; null = icon has no usable symbol. Main thread only. */
        val GLYPHS = HashMap<String, Bitmap?>()
        /** accent() colours by package; null = no clear colour. Main thread only. */
        val ACCENTS = HashMap<String, Int?>()

        /**
         * Colour mode tints for the bundled marks: Simple Icons' brand hex, except where that's too dark to
         * read on dark cards (Prime Video) or grey (Google Play), where the brand's brighter blue/green is used.
         * HDMI devices carry their own (see deviceLogo).
         */
        val BRAND_COLOURS = mapOf(
            "com.netflix.ninja" to 0xFFE50914.toInt(),
            "com.stremio.one" to 0xFF8D3DAF.toInt(),
            "io.gh.reisxd.tizentube.cobalt" to 0xFFFF0000.toInt(),
            "com.google.android.youtube.tv" to 0xFFFF0000.toInt(),
            "com.google.android.youtube.tvmusic" to 0xFFFF0000.toInt(),
            "com.amazon.amazonvideo.livingroom" to 0xFF00A8E1.toInt(),
            "com.spotify.tv.android" to 0xFF1DB954.toInt(),
            "org.videolan.vlc" to 0xFFFF8800.toInt(),
            "com.android.vending" to 0xFF01875F.toInt(),
        )

        val DEFAULT_ORDER = listOf(
            "com.netflix.ninja",
            "com.stremio.one",
            "io.gh.reisxd.tizentube.cobalt",
            "com.google.android.youtube.tv",
            "com.amazon.amazonvideo.livingroom",
            "com.spotify.tv.android",
        )

        /** Monochrome brand marks (Simple Icons, CC0). `true` = wordmark, shown without a label. */
        val LOGOS = mapOf(
            "com.netflix.ninja" to (R.drawable.logo_netflix to false),
            "com.stremio.one" to (R.drawable.logo_stremio to false),
            "io.gh.reisxd.tizentube.cobalt" to (R.drawable.logo_youtube to false),
            "com.google.android.youtube.tv" to (R.drawable.logo_youtube to false),
            "com.google.android.youtube.tvmusic" to (R.drawable.logo_youtubemusic to false),
            "com.amazon.amazonvideo.livingroom" to (R.drawable.logo_primevideo to true),
            "com.spotify.tv.android" to (R.drawable.logo_spotify to false),
            "org.videolan.vlc" to (R.drawable.logo_vlcmediaplayer to false),
            "com.android.vending" to (R.drawable.logo_googleplay to false),
        )
    }
}
