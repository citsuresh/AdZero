package com.example.adguardtvtoggle

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Main entry point for both Android TV (D-pad focusable 10-foot UI) and Android phones.
 * Directly manages [AdZeroVpnService], VPN permission flow, boot auto-start preference,
 * manual blocklist sync, and diagnostics navigation.
 */
class MainActivity : Activity() {

    private lateinit var ivAppIcon: ImageView
    private lateinit var cardBatteryWarning: LinearLayout
    private lateinit var tvStatusBadge: TextView
    private lateinit var btnToggleVpn: Button
    private lateinit var tvBlockedCount: TextView
    private lateinit var tvAllowedCount: TextView
    private lateinit var tvRulesCount: TextView
    private lateinit var btnBootToggle: Button
    private lateinit var btnSyncBlocklists: Button
    private lateinit var btnOpenLogs: Button
    private lateinit var tvFooterInfo: TextView

    private var isSyncing = false

    private val syncWorkObserver = Observer<List<WorkInfo>> { infos ->
        val running = infos.any {
            it.state == WorkInfo.State.RUNNING
        }
        if (running != isSyncing) {
            isSyncing = running
            refreshUi()
        }
    }

    private val vpnStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(applicationContext)
        BlocklistUpdateWorker.schedulePeriodicSync(applicationContext)
        setContentView(R.layout.activity_main)

        ivAppIcon = findViewById(R.id.ivAppIcon)
        cardBatteryWarning = findViewById(R.id.cardBatteryWarning)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        btnToggleVpn = findViewById(R.id.btnToggleVpn)
        tvBlockedCount = findViewById(R.id.tvBlockedCount)
        tvAllowedCount = findViewById(R.id.tvAllowedCount)
        tvRulesCount = findViewById(R.id.tvRulesCount)
        btnBootToggle = findViewById(R.id.btnBootToggle)
        btnSyncBlocklists = findViewById(R.id.btnSyncBlocklists)
        btnOpenLogs = findViewById(R.id.btnOpenLogs)
        tvFooterInfo = findViewById(R.id.tvFooterInfo)

        if (isTvDevice()) {
            val headerContainer = findViewById<LinearLayout>(R.id.headerContainer)
            headerContainer.orientation = LinearLayout.HORIZONTAL
            headerContainer.gravity = android.view.Gravity.CENTER_VERTICAL

            val iconParams = LinearLayout.LayoutParams(56.dpToPx(), 56.dpToPx()).apply {
                this.marginEnd = 16.dpToPx()
                this.bottomMargin = 0
            }
            ivAppIcon.layoutParams = iconParams

            val textContainer = findViewById<LinearLayout>(R.id.textContainer)
            textContainer.gravity = android.view.Gravity.START
            textContainer.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                this.weight = 1f
            }
        }

        requestNotificationPermissionIfNeeded()

        btnToggleVpn.setOnClickListener {
            if (AdZeroVpnService.isRunning()) {
                AdZeroVpnService.stopService(this)
            } else {
                requestVpnPermissionAndStart()
            }
        }

        btnBootToggle.setOnClickListener {
            val next = !AdZeroPreferences.isAutoStartOnBoot(this)
            AdZeroPreferences.setAutoStartOnBoot(this, next)
            val label = getString(if (next) R.string.state_on else R.string.state_off)
            AppLogger.log("MainActivity", "Auto-Start on Boot toggled $label")
            Toast.makeText(this, getString(R.string.auto_start_boot_format, label), Toast.LENGTH_SHORT).show()
            refreshUi()
        }

        btnSyncBlocklists.setOnClickListener {
            if (isSyncing) return@setOnClickListener
            isSyncing = true
            refreshUi()
            BlocklistUpdateWorker.triggerImmediateSync(applicationContext)
            Toast.makeText(this, R.string.toast_syncing_blocklists, Toast.LENGTH_SHORT).show()

            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (isSyncing) {
                    isSyncing = false
                    refreshUi()
                }
            }, 4000L)
        }

        btnOpenLogs.setOnClickListener {
            startActivity(Intent(this, LogViewerActivity::class.java))
        }

        cardBatteryWarning.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

        refreshUi()
        btnToggleVpn.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(AdZeroVpnService.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(this, vpnStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        WorkManager.getInstance(applicationContext)
            .getWorkInfosForUniqueWorkLiveData("adzero_blocklist_manual_sync")
            .observeForever(syncWorkObserver)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    override fun onStop() {
        try {
            unregisterReceiver(vpnStateReceiver)
        } catch (_: Exception) {}
        WorkManager.getInstance(applicationContext)
            .getWorkInfosForUniqueWorkLiveData("adzero_blocklist_manual_sync")
            .removeObserver(syncWorkObserver)
        super.onStop()
    }

    private fun requestVpnPermissionAndStart() {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            AppLogger.log("MainActivity", "Requesting system VPN permission dialog")
            @Suppress("DEPRECATION")
            startActivityForResult(prepareIntent, REQ_VPN_PERMISSION)
        } else {
            AdZeroVpnService.startService(this)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN_PERMISSION) {
            if (resultCode == RESULT_OK) {
                AppLogger.log("MainActivity", "VPN permission granted by user")
                AdZeroVpnService.startService(this)
            } else {
                AppLogger.warn("MainActivity", "VPN permission denied by user")
                Toast.makeText(this, R.string.toast_vpn_permission_required, Toast.LENGTH_LONG).show()
            }
            refreshUi()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF_PERMISSION)
            }
        }
    }

    private fun refreshUi() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBattery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
            pm.isIgnoringBatteryOptimizations(packageName)
        } else {
            true
        }
        cardBatteryWarning.visibility = if (ignoringBattery) View.GONE else View.VISIBLE

        val running = AdZeroVpnService.isRunning()
        if (running) {
            ivAppIcon.setImageResource(R.drawable.ic_adzero_enabled)
            tvStatusBadge.setText(R.string.status_protection_on)
            tvStatusBadge.setTextColor(Color.parseColor("#81C784"))
            btnToggleVpn.setText(R.string.btn_stop_protection)
            btnToggleVpn.setBackgroundResource(R.drawable.bg_dpad_primary_on)
        } else {
            ivAppIcon.setImageResource(R.drawable.ic_adzero_disabled)
            tvStatusBadge.setText(R.string.status_protection_off)
            tvStatusBadge.setTextColor(Color.parseColor("#FF8A80"))
            btnToggleVpn.setText(R.string.btn_start_protection)
            btnToggleVpn.setBackgroundResource(R.drawable.bg_dpad_primary_off)
        }

        tvBlockedCount.text = AdZeroPreferences.getBlockedCount(this).toString()
        tvAllowedCount.text = AdZeroPreferences.getAllowedCount(this).toString()
        tvRulesCount.text = AdZeroPreferences.getBlocklistRuleCount(this).toString()

        val bootOn = AdZeroPreferences.isAutoStartOnBoot(this)
        val bootLabel = getString(if (bootOn) R.string.state_on else R.string.state_off)
        btnBootToggle.text = getString(R.string.auto_start_boot_format, bootLabel)

        val lastSyncMs = AdZeroPreferences.getLastBlocklistSync(this)
        val syncLabel = if (lastSyncMs > 0L) {
            SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(lastSyncMs))
        } else {
            getString(R.string.sync_never)
        }
        val title = getString(
            if (isSyncing) R.string.btn_sync_blocklists_syncing else R.string.btn_sync_blocklists
        )
        val subtitle = getString(R.string.btn_sync_blocklists_subtitle, syncLabel)
        val isOutOfDate = lastSyncMs == 0L || (System.currentTimeMillis() - lastSyncMs) > 25L * 60L * 60L * 1000L
        val subtitleColor = if (isOutOfDate) Color.parseColor("#FFB74D") else Color.parseColor("#90A4AE")
        val fullText = "$title\n$subtitle"
        val spannable = SpannableString(fullText).apply {
            val start = title.length + 1
            setSpan(RelativeSizeSpan(0.78f), start, fullText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(subtitleColor), start, fullText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        btnSyncBlocklists.isEnabled = !isSyncing
        btnSyncBlocklists.alpha = if (isSyncing) 0.6f else 1.0f
        btnSyncBlocklists.text = spannable
        tvFooterInfo.setText(R.string.footer_info_format)
    }

    private fun requestIgnoreBatteryOptimizations() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Toast.makeText(
                this,
                "To keep protection active, please go to Android TV Settings -> Apps -> AdZero.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun isTvDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        if (uiModeManager?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) {
            return true
        }
        return packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEVISION)
    }

    private fun Int.dpToPx(): Int = (this * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_VPN_PERMISSION = 2001
        private const val REQ_NOTIF_PERMISSION = 2002
    }
}
