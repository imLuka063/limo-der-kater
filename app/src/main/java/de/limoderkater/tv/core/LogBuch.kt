package de.limoderkater.tv.core

import android.content.Context
import android.os.Build
import android.util.Log
import de.limoderkater.tv.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Kleines Fehlerprotokoll in zwei rotierenden Dateien.
 * Zugangsdaten werden vor dem Schreiben unkenntlich gemacht, damit ein Export unbedenklich bleibt.
 */
object LogBuch {
    private const val MAX_BYTES = 512 * 1024L
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "logbuch").apply { isDaemon = true } }
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    @Volatile private var dir: File? = null

    fun init(context: Context) {
        dir = File(context.filesDir, "logs").apply { mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { append(format("ABSTURZ", thread.name, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun info(tag: String, message: String) = write("INFO", tag, message, null)
    fun fehler(tag: String, message: String, error: Throwable? = null) = write("FEHLER", tag, message, error)

    private fun write(level: String, tag: String, message: String, error: Throwable?) {
        val clean = redact(message)
        if (level == "FEHLER") Log.e("Limo/$tag", clean) else Log.i("Limo/$tag", clean)
        executor.execute { runCatching { append(format(level, "$tag: $clean", error)) } }
    }

    private fun format(level: String, message: String, error: Throwable?): String {
        val trace = error?.let { StringWriter().also { w -> it.printStackTrace(PrintWriter(w)) }.toString() }
        return buildString {
            append(LocalDateTime.now().format(time)).append(' ').append(level).append(' ').append(message).append('\n')
            if (trace != null) append(redact(trace)).append('\n')
        }
    }

    @Synchronized
    private fun append(text: String) {
        val folder = dir ?: return
        val current = File(folder, "limo.log")
        if (current.length() > MAX_BYTES) current.renameTo(File(folder, "limo.alt.log").also { it.delete() })
        current.appendText(text)
    }

    /** Vollständiges Protokoll mit Gerätekopf für den Export. */
    @Synchronized
    fun export(): String = buildString {
        append("Limo der Kater ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        append("Gerät: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        append("Prozessor: ${Build.SUPPORTED_ABIS.joinToString()}\n\n")
        dir?.let { d -> listOf("limo.alt.log", "limo.log").map { File(d, it) }.filter { it.exists() }.forEach { append(it.readText()) } }
    }

    @Synchronized
    fun leeren() { dir?.listFiles()?.forEach { it.delete() } }

    private val queryPattern = Regex("(?i)(username|password|user|pass|token|mac|sn|api_token)=[^&\\s\"']+")
    private val pathPattern = Regex("(?i)(https?://[^/\\s]+/(?:live/|movie/|series/|timeshift/)?)[^/\\s]+/[^/\\s]+/(?=[^\\s]*)")
    private val userInfo = Regex("(?i)([a-z]+://)[^/@\\s]+@")
    private val macPattern = Regex("(?i)\\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\\b")

    fun redact(text: String): String = text
        .replace(queryPattern) { "${it.groupValues[1]}=***" }
        .replace(userInfo) { "${it.groupValues[1]}***@" }
        .replace(pathPattern) { "${it.groupValues[1]}***/***/" }
        .replace(macPattern, "**:**:**:**:**:**")
}
