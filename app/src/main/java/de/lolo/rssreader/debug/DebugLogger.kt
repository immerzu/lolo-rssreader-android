package de.lolo.rssreader.debug

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DebugLogger {
    private const val APP_TAG = "RSSReaderDebug"
    private const val MAX_LOG_SIZE_BYTES = 256 * 1024L
    private const val FLUSH_TIMEOUT_MS = 2_000L

    @Volatile
    private var logFile: File? = null
    @Volatile
    private var isInitialized = false
    @Volatile
    private var uncaughtHandlerInstalled = false
    @Volatile
    private var debugEnabled = false

    private val timestampFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.GERMANY)

    // Dateizugriffe liefen frueher synchron im aufrufenden Thread - also auch im Main-Thread
    // (RSS-PERF-001). Jetzt schreibt genau ein Hintergrund-Thread in Reihenfolge; Logcat
    // erhaelt die Zeile weiterhin sofort.
    private val writer = DebugLogWriter(
        fileProvider = { logFile },
        maxBytes = MAX_LOG_SIZE_BYTES,
        flushTimeoutMs = FLUSH_TIMEOUT_MS
    )

    fun init(context: Context) {
        debugEnabled = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debugEnabled) {
            return
        }
        if (isInitialized) {
            return
        }
        val appContext = context.applicationContext
        // Nur den Pfad merken; Verzeichnis, Rotationspruefung und Versionsabfrage laufen
        // im Hintergrund-Thread (RSS-PERF-002).
        logFile = File(File(appContext.filesDir, "debug"), "rss-reader-debug.log")
        installUncaughtExceptionHandler()
        isInitialized = true
        writer.appendLazy { buildSessionHeader(appContext) }
        d("App", "Debug-Logging initialisiert: ${logFile?.absolutePath.orEmpty()}")
    }

    private fun buildSessionHeader(context: Context): String {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }
        val path = logFile?.absolutePath.orEmpty()
        return buildString {
            appendLine()
            appendLine("=".repeat(88))
            appendLine(
                "Debug-Logging initialisiert: $path | " +
                    "version=${packageInfo.versionName.orEmpty()} ($versionCode)"
            )
            appendLine("=".repeat(88))
        }
    }

    fun d(tag: String, message: String) = write("D", tag, message, null)

    fun i(tag: String, message: String) = write("I", tag, message, null)

    fun w(tag: String, message: String, throwable: Throwable? = null) = write("W", tag, message, throwable)

    fun e(tag: String, message: String, throwable: Throwable? = null) = write("E", tag, message, throwable)

    fun currentLogFilePath(): String? {
        return if (debugEnabled) {
            logFile?.absolutePath
        } else {
            null
        }
    }

    /**
     * Wartet, bis alle bisher eingereihten Zeilen geschrieben sind. Wird beim Absturz und in
     * Tests benutzt; im normalen Betrieb nicht noetig.
     */
    fun flush() {
        if (!debugEnabled || !isInitialized) {
            return
        }
        writer.flush()
    }

    private fun write(level: String, tag: String, message: String, throwable: Throwable?) {
        if (!debugEnabled) {
            return
        }

        val formatted = formatLine(level, tag, message, throwable)

        runCatching {
            when (level) {
                "D" -> Log.d(APP_TAG, formatted)
                "I" -> Log.i(APP_TAG, formatted)
                "W" -> Log.w(APP_TAG, formatted, throwable)
                else -> Log.e(APP_TAG, formatted, throwable)
            }
        }

        enqueueAppend(formatted + "\n")
    }

    private fun formatLine(level: String, tag: String, message: String, throwable: Throwable?): String =
        buildString {
            append(timestampFormatter.format(Date()))
            append(" [")
            append(level)
            append("] ")
            append(tag)
            append(": ")
            append(message)
            if (throwable != null) {
                append(" | ")
                append(throwable.javaClass.simpleName)
                append(": ")
                append(throwable.message.orEmpty())
            }
        }

    private fun enqueueAppend(text: String) {
        writer.append(text)
    }

    private fun installUncaughtExceptionHandler() {
        if (uncaughtHandlerInstalled) {
            return
        }
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            write(
                level = "E",
                tag = "Crash",
                message = "Unbehandelte Exception im Thread ${thread.name}",
                throwable = throwable
            )
            // Vor dem Prozessende sicherstellen, dass der Absturz im Log steht.
            flush()
            previousHandler?.uncaughtException(thread, throwable)
        }
        uncaughtHandlerInstalled = true
    }
}
