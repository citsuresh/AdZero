package com.example.adguardtvtoggle

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import java.io.File

class LogViewerActivity : Activity() {
    private lateinit var tvLogContent: TextView
    private lateinit var tvErrorIndicator: TextView
    private lateinit var btnRefresh: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log_viewer)

        tvLogContent = findViewById(R.id.tvLogContent)
        tvErrorIndicator = findViewById(R.id.tvErrorIndicator)
        btnRefresh = findViewById(R.id.btnRefresh)

        // Show reason if passed via intent extra
        val reason = intent.getStringExtra("error_reason")
        if (!reason.isNullOrBlank()) {
            AppLogger.error("LogViewer", reason)
        }

        btnRefresh.setOnClickListener { loadLogs() }
        loadLogs()
    }

    private fun loadLogs() {
        try {
            val dir = getExternalFilesDir(null) ?: filesDir
            val logFile = File(dir, "AdGuardTvToggle_DebugLog.txt")
            if (logFile.exists()) {
                val content = logFile.readText()
                tvLogContent.text = if (content.isNotBlank()) content else "Log file is empty."

                val errorCount = content.lines().count { it.contains("ERROR") || it.contains("CRASH") }
                if (errorCount > 0) {
                    tvErrorIndicator.text = "⚠️ Status: $errorCount error(s)/crash(es) recorded in log!"
                    tvErrorIndicator.setTextColor(Color.parseColor("#FF5252"))
                } else {
                    tvErrorIndicator.text = "✓ Status: All systems normal (No errors recorded)"
                    tvErrorIndicator.setTextColor(Color.parseColor("#4CAF50"))
                }
            } else {
                tvLogContent.text = "No debug log file found yet."
                tvErrorIndicator.text = "✓ Status: No logs recorded"
                tvErrorIndicator.setTextColor(Color.parseColor("#4CAF50"))
            }
        } catch (e: Exception) {
            tvLogContent.text = "Error reading logs: ${e.localizedMessage}"
            tvErrorIndicator.text = "⚠️ Status: Error reading log file"
            tvErrorIndicator.setTextColor(Color.parseColor("#FF5252"))
        }
    }
}
