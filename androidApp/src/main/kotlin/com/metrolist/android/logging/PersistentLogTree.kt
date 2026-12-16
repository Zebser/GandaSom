package com.metrolist.android.logging

import android.content.Context
import android.util.Log
import com.metrolist.shared.youtube.playback.PlaybackEventLevel
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import timber.log.Timber
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Keeps the app's info lines and every playback event of info level or above in a small file that survives
 * the process being killed, so a car playback failure can still be exported later from Devtools.
 * Warnings and errors reach the file through the playback event log, which already collects them.
 */
class PersistentLogTree(
    context: Context,
) : Timber.Tree() {
    private val file = logFile(context)
    private val previous = File(file.parentFile, "$LOG_NAME.1")
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "gs-log").apply { isDaemon = true } }
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)

    init {
        PlaybackEventLog.events.onAppend = { entry ->
            writer.execute {
                val event = entry.value
                if (event.level >= PlaybackEventLevel.INFO) write(event.toLogLine())
            }
        }
    }

    override fun isLoggable(
        tag: String?,
        priority: Int,
    ): Boolean = priority == Log.INFO

    override fun log(
        priority: Int,
        tag: String?,
        message: String,
        t: Throwable?,
    ) {
        val stack = t?.let { StringWriter().also { w -> it.printStackTrace(PrintWriter(w)) }.toString() }
        val line = "${timeFormat.format(Date())} I/${tag ?: "App"} ${message.take(MAX_LINE)}" +
            (stack?.let { "\n" + it.take(MAX_STACK) } ?: "")
        writer.execute { write(line) }
    }

    private fun write(line: String) {
        runCatching {
            if (file.length() > MAX_BYTES) {
                previous.delete()
                file.renameTo(previous)
            }
            file.appendText(line + "\n")
        }
    }

    companion object {
        private const val LOG_NAME = "ganda-som.log"
        private const val MAX_BYTES = 1_000_000L
        private const val MAX_LINE = 2_000
        private const val MAX_STACK = 6_000

        fun logFile(context: Context): File = File(File(context.filesDir, "logs").apply { mkdirs() }, LOG_NAME)

        /** Older lines first, then the current file. */
        fun readAll(context: Context): String {
            val current = logFile(context)
            val older = File(current.parentFile, "$LOG_NAME.1")
            return listOf(older, current).filter { it.exists() }.joinToString("") { it.readText() }
        }
    }
}
