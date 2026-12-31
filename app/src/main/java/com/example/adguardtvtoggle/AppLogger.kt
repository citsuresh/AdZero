package com.example.adguardtvtoggle

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    private const val TAG = "AdZeroLogger"
    const val LOG_FILE_NAME = "AdGuardTvToggle_DebugLog.txt"
    private const val MAX_LOG_SIZE_BYTES = 1024L * 1024L // 1 MB rotation cap

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        try {
            val file = resolveLogFile(context)
            logFile = file

            if (!crashHandlerInstalled) {
                crashHandlerInstalled = true
                val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    error("CRASH", "Uncaught exception on thread ${thread.name}", throwable)
                    defaultHandler?.uncaughtException(thread, throwable)
                }
            }
            log("AppLogger", "Logger initialized. Log path: ${file.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AppLogger", e)
        }
    }

    fun resolveLogFile(context: Context): File {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(dir, LOG_FILE_NAME)
    }

    fun log(tag: String, message: String) {
        Log.d(tag, message)
        writer(tag, message)
    }

    fun warn(tag: String, message: String) {
        Log.w(tag, message)
        writer("WARN/$tag", message)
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
            if (file.exists() && file.length() > MAX_LOG_SIZE_BYTES) {
                val backup = File(file.parentFile, "$LOG_FILE_NAME.bak")
                if (backup.exists()) backup.delete()
                file.renameTo(backup)
            }
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            FileWriter(file, true).use { fw ->
                fw.append("[$timestamp][$tag] $message\n")
            }
        } catch (_: Exception) {}
    }
}
