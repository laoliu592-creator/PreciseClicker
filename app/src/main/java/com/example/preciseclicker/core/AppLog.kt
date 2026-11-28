package com.example.preciseclicker.core

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLog {
    private const val MAX_LINES = 120
    private const val LOG_FILE_NAME = "app_runtime.log"
    private const val CRASH_FILE_NAME = "last_crash.log"

    private val formatter = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    private var logFile: File? = null
    private var crashFile: File? = null

    val entries = mutableStateListOf<String>()

    fun init(context: Context) {
        val appContext = context.applicationContext
        val dir = appContext.filesDir
        val lFile = File(dir, LOG_FILE_NAME)
        val cFile = File(dir, CRASH_FILE_NAME)
        logFile = lFile
        crashFile = cFile

        val history = ArrayList<String>()
        if (cFile.exists()) {
            val crashText = runCatching { cFile.readText() }.getOrDefault("")
            if (crashText.isNotBlank()) {
                history.add("=== LAST CRASH ===")
                history.addAll(crashText.lines().filter { it.isNotBlank() }.takeLast(45))
            }
        }
        if (lFile.exists()) {
            val savedLines = runCatching { lFile.readLines() }.getOrDefault(emptyList())
            history.addAll(savedLines.takeLast(MAX_LINES))
        }

        entries.clear()
        entries.addAll(history.takeLast(MAX_LINES))
        i("AppLog initialized")
    }

    fun i(msg: String) = append("I", msg)
    fun w(msg: String) = append("W", msg)
    fun e(msg: String, tr: Throwable? = null) {
        append("E", if (tr != null) "$msg | ${tr.javaClass.simpleName}: ${tr.message}" else msg)
    }

    fun recordUncaughtCrash(threadName: String, throwable: Throwable) {
        val stack = throwable.stackTraceToString()
        val fullReport = "thread=$threadName\n$stack"
        runCatching {
            crashFile?.writeText(fullReport)
            logFile?.appendText("${formatter.format(Date())} [CRASH] $fullReport\n")
        }
        val lines = fullReport.lines().filter { it.isNotBlank() }.take(35)
        synchronized(entries) {
            entries.add("=== CRASH ===")
            entries.addAll(lines)
            while (entries.size > MAX_LINES) {
                entries.removeAt(0)
            }
        }
    }

    fun clear() {
        entries.clear()
        runCatching {
            logFile?.writeText("")
            crashFile?.writeText("")
        }
        i("Logs cleared")
    }

    private fun append(level: String, msg: String) {
        val line = "${formatter.format(Date())} [$level] $msg"
        synchronized(entries) {
            entries.add(line)
            while (entries.size > MAX_LINES) {
                entries.removeAt(0)
            }
        }
        runCatching {
            logFile?.appendText("$line\n")
        }
    }
}
