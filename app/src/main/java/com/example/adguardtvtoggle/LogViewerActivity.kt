package com.example.adguardtvtoggle

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogViewerActivity : Activity() {
    private lateinit var tvLogContent: TextView
    private lateinit var tvErrorIndicator: TextView
    private lateinit var tvSystemSummary: TextView
    private lateinit var rowAutoStart: LinearLayout
    private lateinit var switchAutoStart: Switch
    private lateinit var btnRefresh: Button
    private lateinit var btnSyncNow: Button
    private lateinit var btnClearLogs: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(applicationContext)
        setContentView(R.layout.activity_log_viewer)

        tvLogContent = findViewById(R.id.tvLogContent)
        tvErrorIndicator = findViewById(R.id.tvErrorIndicator)
        tvSystemSummary = findViewById(R.id.tvSystemSummary)
        rowAutoStart = findViewById(R.id.rowAutoStart)
        switchAutoStart = findViewById(R.id.switchAutoStart)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnSyncNow = findViewById(R.id.btnSyncNow)
        btnClearLogs = findViewById(R.id.btnClearLogs)

        val reason = intent.getStringExtra("error_reason")
        if (!reason.isNullOrBlank()) {
            AppLogger.error("LogViewer", reason)
        }

        switchAutoStart.isChecked = AdZeroPreferences.isAutoStartOnBoot(this)
        rowAutoStart.setOnClickListener {
            val newState = !switchAutoStart.isChecked
            switchAutoStart.isChecked = newState
            AdZeroPreferences.setAutoStartOnBoot(this, newState)
            val label = getString(if (newState) R.string.state_on else R.string.state_off)
            AppLogger.log("Settings", "Auto-Start on Boot set to $label")
            Toast.makeText(this, getString(R.string.auto_start_boot_format, label), Toast.LENGTH_SHORT).show()
        }

        btnRefresh.setOnClickListener { loadLogs() }

        btnSyncNow.setOnClickListener {
            BlocklistUpdateWorker.triggerImmediateSync(applicationContext)
            Toast.makeText(this, R.string.toast_sync_started, Toast.LENGTH_SHORT).show()
            loadLogs()
        }

        btnClearLogs.setOnClickListener {
            try {
                val logFile = AppLogger.resolveLogFile(this)
                if (logFile.exists()) logFile.writeText("")
                AppLogger.log("LogViewer", "Log file cleared by user")
                Toast.makeText(this, R.string.toast_logs_cleared, Toast.LENGTH_SHORT).show()
                loadLogs()
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.toast_clear_logs_failed, e.localizedMessage ?: ""), Toast.LENGTH_SHORT).show()
            }
        }

        loadLogs()
        rowAutoStart.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        switchAutoStart.isChecked = AdZeroPreferences.isAutoStartOnBoot(this)
        loadLogs()
    }

    private fun loadLogs() {
        val vpnStatus = getString(if (AdZeroVpnService.isRunning()) R.string.vpn_status_active else R.string.vpn_status_stopped)
        val rulesCount = AdZeroPreferences.getBlocklistRuleCount(this)
        val blockedCount = AdZeroPreferences.getBlockedCount(this)
        val lastSyncMs = AdZeroPreferences.getLastBlocklistSync(this)
        val lastSyncLabel = if (lastSyncMs > 0L) {
            SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(lastSyncMs))
        } else {
            getString(R.string.sync_never)
        }
        tvSystemSummary.text = getString(R.string.system_summary_format, vpnStatus, rulesCount, blockedCount, lastSyncLabel)

        try {
            val logFile = AppLogger.resolveLogFile(this)
            if (logFile.exists()) {
                val content = logFile.readText()
                tvLogContent.text = if (content.isNotBlank()) content else getString(R.string.log_empty)

                val errorCount = content.lines().count { it.contains("ERROR/") || it.contains("CRASH") }
                if (errorCount > 0) {
                    tvErrorIndicator.text = getString(R.string.status_errors_recorded, errorCount)
                    tvErrorIndicator.setTextColor(Color.parseColor("#FF5252"))
                } else {
                    tvErrorIndicator.setText(R.string.status_all_normal)
                    tvErrorIndicator.setTextColor(Color.parseColor("#4CAF50"))
                }
            } else {
                tvLogContent.setText(R.string.log_not_found)
                tvErrorIndicator.setText(R.string.status_all_normal_no_logs)
                tvErrorIndicator.setTextColor(Color.parseColor("#4CAF50"))
            }
        } catch (e: Exception) {
            tvLogContent.text = getString(R.string.log_read_error, e.localizedMessage ?: "")
            tvErrorIndicator.setText(R.string.status_error_reading_log)
            tvErrorIndicator.setTextColor(Color.parseColor("#FF5252"))
        }
    }
}
