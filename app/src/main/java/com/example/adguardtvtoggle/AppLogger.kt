package com.example.adguardtvtoggle

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    private const val TAG = "AdGuardToggleLogger"
    private var logFile: File? = null

    fun init(context: Context) {
        try {
            if (logFile != null) return // Already initialized
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            logFile = File(dir, "AdGuardTvToggle_DebugLog.txt")

            // Set global crash handler
            val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                error("CRASH", "Uncaught exception on thread ${thread.name}", throwable)
                defaultHandler?.uncaughtException(thread, throwable)
            }
            log("AppLogger", "Logger initialized. Log path: ${logFile?.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AppLogger", e)
        }
    }

    fun log(tag: String, message: String) {
        Log.d(tag, message)
        writer(tag, message)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        val fullMsg = if (throwable != null) "$message\n${throwable.stackTraceToString()}" else message
        writer("ERROR/$tag", fullMsg)
    }

    @Synchronized
    private fun writer(tag: String, message: String) {
        try {
            val file = logFile ?: return
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            FileWriter(file, true).use { fw ->
                fw.append("[$timestamp][$tag] $message\n")
            }
        } catch (_: Exception) {}
    }
}
