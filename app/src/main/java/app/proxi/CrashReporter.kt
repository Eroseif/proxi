package app.proxi

import android.content.Context
import android.os.Build
import app.proxi.wireless.NearbyManager
import java.io.File
import java.time.LocalDateTime

/**
 * If PROXI ever closes unexpectedly it saves a short report on this phone (nothing is sent anywhere). On the next
 * start the app offers to share it, so the cause can be found and fixed. The report has technical details and the
 * last connection log lines only; it has no messages.
 */
object CrashReporter {
    private fun file(context: Context) = File(context.filesDir, "crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, previous))
    }

    private class Handler(private val app: Context, private val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
                val log = runCatching { NearbyManager.log.value.takeLast(40).joinToString("\n") }.getOrDefault("")
                file(app).writeText(
                    "PROXI crash report\n" +
                        "Time: ${LocalDateTime.now()}\n" +
                        "App: $version\n" +
                        "Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                        "Thread: ${t.name}\n\n" +
                        e.stackTraceToString().take(6000) + "\n\nLast log lines:\n" + log
                )
            } catch (ignored: Throwable) {
            }
            previous?.uncaughtException(t, e)
        }
    }

    fun pending(context: Context): String? = file(context).takeIf { it.exists() }?.readText()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
