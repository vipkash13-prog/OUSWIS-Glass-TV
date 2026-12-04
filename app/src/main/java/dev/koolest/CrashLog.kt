package dev.koolest

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * What ended the app the last times, kept on the TV so the viewer can read it in Settings → OUSWIS → «سجل الأعطال»:
 * a crash's own text (caught here as it happens), and Android's record of the app's ends (a freeze it closed, a crash
 * in native code, a lack of memory), with a freeze's stack when Android kept one.
 */
object CrashLog {
    private const val FILE = "crash-last.txt"
    @Volatile private var installed = false

    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val text = StringBuilder()
                text.append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
                    .append(" · version ").append(versionCode(app)).append(" · thread ").append(t.name).append('\n')
                text.append(android.util.Log.getStackTraceString(e).lines().take(60).joinToString("\n"))
                File(app.filesDir, FILE).writeText(text.toString())
            } catch (x: Throwable) { }
            before?.uncaughtException(t, e)
        }
    }

    private fun versionCode(c: Context) = try {
        @Suppress("DEPRECATION") c.packageManager.getPackageInfo(c.packageName, 0).versionCode.toString()
    } catch (e: Exception) { "?" }

    /** The lines to show: the last crash caught, then Android's record of the last ends (newest first). */
    fun lines(c: Context): List<String> {
        val out = ArrayList<String>()
        try { File(c.filesDir, FILE).takeIf { it.exists() }?.readLines()?.let { out += it } } catch (e: Exception) { }
        if (Build.VERSION.SDK_INT >= 30) try {
            val am = c.getSystemService(ActivityManager::class.java)
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            for (x in am.getHistoricalProcessExitReasons(c.packageName, 0, 5)) {
                val why = when (x.reason) {
                    ApplicationExitInfo.REASON_ANR -> "ANR (froze)"
                    ApplicationExitInfo.REASON_CRASH -> "CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH (native)"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW MEMORY"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "TOO MUCH RESOURCE USE"
                    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    else -> continue // (a normal close, an update, the viewer's own stop)
                }
                out += "— ${fmt.format(java.util.Date(x.timestamp))} · $why · ${x.description.orEmpty().take(120)} · ${x.pss / 1024} MB"
                if (x.reason == ApplicationExitInfo.REASON_ANR) try {
                    x.traceInputStream?.bufferedReader()?.useLines { seq ->
                        // the main thread's stack: what it was doing when it froze
                        val all = seq.take(4000).toList()
                        val i = all.indexOfFirst { it.startsWith("\"main\"") }
                        if (i >= 0) out += all.drop(i).take(30).filter { it.isNotBlank() }
                    }
                } catch (e: Exception) { }
            }
        } catch (e: Exception) { }
        return out
    }

    /** True when something new ended the app since the viewer last looked (its first line changed). */
    fun news(c: Context): Boolean {
        val first = lines(c).firstOrNull() ?: return false
        val p = c.getSharedPreferences("crash", Context.MODE_PRIVATE)
        return p.getString("seen", "") != first
    }

    fun seen(c: Context) {
        val first = lines(c).firstOrNull() ?: return
        c.getSharedPreferences("crash", Context.MODE_PRIVATE).edit().putString("seen", first).apply()
    }
}
