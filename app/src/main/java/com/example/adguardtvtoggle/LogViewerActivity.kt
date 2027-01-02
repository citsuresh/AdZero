package com.example.adguardtvtoggle

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogViewerActivity : Activity() {

    private val activityScope = CoroutineScope(Dispatchers.Main + Job())

    private lateinit var tvTitle: TextView
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvSystemSummary: TextView
    private lateinit var btnToggleProtection: Button

    private lateinit var btnTabLiveDns: Button
    private lateinit var btnTabCustomRules: Button
    private lateinit var btnTabWhitelist: Button
    private lateinit var btnTabLogs: Button

    private lateinit var layoutLiveDns: LinearLayout
    private lateinit var etFilterApp: EditText
    private lateinit var lvLiveDns: ListView

    private lateinit var layoutCustomRules: LinearLayout
    private lateinit var etCustomDomain: EditText
    private lateinit var btnAddCustomDomain: Button
    private lateinit var lvCustomRules: ListView

    private lateinit var layoutWhitelist: LinearLayout
    private lateinit var etWhitelistDomain: EditText
    private lateinit var btnAddWhitelistDomain: Button
    private lateinit var lvWhitelistRules: ListView

    private lateinit var layoutLogs: LinearLayout
    private lateinit var rowAutoStart: LinearLayout
    private lateinit var switchAutoStart: Switch
    private lateinit var tvLogContent: TextView

    private lateinit var btnRefresh: Button
    private lateinit var btnSyncNow: Button
    private lateinit var btnClearLogs: Button

    private var activeTab = TAB_LIVE_DNS

    private val vpnStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshActiveTabData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(applicationContext)
        setContentView(R.layout.activity_log_viewer)

        tvTitle = findViewById(R.id.tvTitle)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvSystemSummary = findViewById(R.id.tvSystemSummary)
        btnToggleProtection = findViewById(R.id.btnToggleProtection)

        btnTabLiveDns = findViewById(R.id.btnTabLiveDns)
        btnTabCustomRules = findViewById(R.id.btnTabCustomRules)
        btnTabWhitelist = findViewById(R.id.btnTabWhitelist)
        btnTabLogs = findViewById(R.id.btnTabLogs)

        layoutLiveDns = findViewById(R.id.layoutLiveDns)
        etFilterApp = findViewById(R.id.etFilterApp)
        lvLiveDns = findViewById(R.id.lvLiveDns)

        layoutCustomRules = findViewById(R.id.layoutCustomRules)
        etCustomDomain = findViewById(R.id.etCustomDomain)
        btnAddCustomDomain = findViewById(R.id.btnAddCustomDomain)
        lvCustomRules = findViewById(R.id.lvCustomRules)

        layoutWhitelist = findViewById(R.id.layoutWhitelist)
        etWhitelistDomain = findViewById(R.id.etWhitelistDomain)
        btnAddWhitelistDomain = findViewById(R.id.btnAddWhitelistDomain)
        lvWhitelistRules = findViewById(R.id.lvWhitelistRules)

        layoutLogs = findViewById(R.id.layoutLogs)
        rowAutoStart = findViewById(R.id.rowAutoStart)
        switchAutoStart = findViewById(R.id.switchAutoStart)
        tvLogContent = findViewById(R.id.tvLogContent)

        btnRefresh = findViewById(R.id.btnRefresh)
        btnSyncNow = findViewById(R.id.btnSyncNow)
        btnClearLogs = findViewById(R.id.btnClearLogs)

        btnToggleProtection.setOnClickListener {
            if (AdZeroVpnService.isRunning()) {
                AdZeroVpnService.stopService(this)
            } else {
                requestVpnPermissionAndStart()
            }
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

        btnTabLiveDns.setOnClickListener { selectTab(TAB_LIVE_DNS) }
        btnTabCustomRules.setOnClickListener { selectTab(TAB_CUSTOM_RULES) }
        btnTabWhitelist.setOnClickListener { selectTab(TAB_WHITELIST) }
        btnTabLogs.setOnClickListener { selectTab(TAB_LOGS) }

        etFilterApp.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (activeTab == TAB_LIVE_DNS) {
                    loadLiveDnsQueries()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnAddCustomDomain.setOnClickListener {
            val raw = etCustomDomain.text.toString()
            addCustomDomain(raw)
        }

        btnAddWhitelistDomain.setOnClickListener {
            val raw = etWhitelistDomain.text.toString()
            addWhitelistDomain(raw)
        }

        btnRefresh.setOnClickListener { refreshActiveTabData() }

        btnSyncNow.setOnClickListener {
            BlocklistUpdateWorker.triggerImmediateSync(applicationContext)
            Toast.makeText(this, R.string.toast_sync_started, Toast.LENGTH_SHORT).show()
            refreshActiveTabData()
        }

        btnClearLogs.setOnClickListener {
            if (activeTab == TAB_LIVE_DNS) {
                AdZeroVpnService.clearRecentQueries()
                Toast.makeText(this, "Live DNS query buffer cleared", Toast.LENGTH_SHORT).show()
                loadLiveDnsQueries()
            } else {
                try {
                    val logFile = AppLogger.resolveLogFile(this)
                    if (logFile.exists()) logFile.writeText("")
                    AppLogger.log("LogViewer", "Log file cleared by user")
                    Toast.makeText(this, R.string.toast_logs_cleared, Toast.LENGTH_SHORT).show()
                    loadSystemLogs()
                } catch (e: Exception) {
                    Toast.makeText(this, getString(R.string.toast_clear_logs_failed, e.localizedMessage ?: ""), Toast.LENGTH_SHORT).show()
                }
            }
        }

        selectTab(TAB_LIVE_DNS)
        btnTabLiveDns.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(AdZeroVpnService.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(this, vpnStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onResume() {
        super.onResume()
        switchAutoStart.isChecked = AdZeroPreferences.isAutoStartOnBoot(this)
        refreshActiveTabData()
    }

    override fun onStop() {
        try {
            unregisterReceiver(vpnStateReceiver)
        } catch (_: Exception) {}
        super.onStop()
    }

    private fun requestVpnPermissionAndStart() {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            AppLogger.log("LogViewerActivity", "Requesting VPN permission dialog")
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
                AppLogger.log("LogViewerActivity", "VPN permission granted")
                AdZeroVpnService.startService(this)
            } else {
                AppLogger.warn("LogViewerActivity", "VPN permission denied")
                Toast.makeText(this, R.string.toast_vpn_permission_required, Toast.LENGTH_LONG).show()
            }
            refreshActiveTabData()
        }
    }

    private fun selectTab(tab: Int) {
        activeTab = tab
        layoutLiveDns.visibility = if (tab == TAB_LIVE_DNS) View.VISIBLE else View.GONE
        layoutCustomRules.visibility = if (tab == TAB_CUSTOM_RULES) View.VISIBLE else View.GONE
        layoutWhitelist.visibility = if (tab == TAB_WHITELIST) View.VISIBLE else View.GONE
        layoutLogs.visibility = if (tab == TAB_LOGS) View.VISIBLE else View.GONE

        btnTabLiveDns.alpha = if (tab == TAB_LIVE_DNS) 1.0f else 0.6f
        btnTabCustomRules.alpha = if (tab == TAB_CUSTOM_RULES) 1.0f else 0.6f
        btnTabWhitelist.alpha = if (tab == TAB_WHITELIST) 1.0f else 0.6f
        btnTabLogs.alpha = if (tab == TAB_LOGS) 1.0f else 0.6f

        refreshActiveTabData()
    }

    private fun refreshActiveTabData() {
        loadSystemSummary()
        when (activeTab) {
            TAB_LIVE_DNS -> loadLiveDnsQueries()
            TAB_CUSTOM_RULES -> loadCustomRules()
            TAB_WHITELIST -> loadWhitelistRules()
            TAB_LOGS -> loadSystemLogs()
        }
    }

    private fun loadSystemSummary() {
        val isRunning = AdZeroVpnService.isRunning()
        if (isRunning) {
            tvStatusBadge.setText(R.string.status_protection_on)
            tvStatusBadge.setTextColor(Color.parseColor("#81C784"))
            btnToggleProtection.setText(R.string.btn_stop_protection)
            btnToggleProtection.setBackgroundResource(R.drawable.bg_dpad_primary_on)
        } else {
            tvStatusBadge.setText(R.string.status_protection_off)
            tvStatusBadge.setTextColor(Color.parseColor("#FF8A80"))
            btnToggleProtection.setText(R.string.btn_start_protection)
            btnToggleProtection.setBackgroundResource(R.drawable.bg_dpad_primary_off)
        }

        val rulesCount = AdZeroPreferences.getBlocklistRuleCount(this)
        val blockedCount = AdZeroPreferences.getBlockedCount(this)
        val lastSyncMs = AdZeroPreferences.getLastBlocklistSync(this)
        val lastSyncLabel = if (lastSyncMs > 0L) {
            SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(lastSyncMs))
        } else {
            getString(R.string.sync_never)
        }
        tvSystemSummary.text = "Rules: $rulesCount | Blocked: $blockedCount | Last Sync: $lastSyncLabel"
    }

    private fun loadLiveDnsQueries() {
        val filter = etFilterApp.text.toString().trim().lowercase(Locale.getDefault())
        val allQueries = AdZeroVpnService.getRecentQueries()
        val queries = if (filter.isBlank()) {
            allQueries
        } else {
            allQueries.filter {
                it.appName.lowercase(Locale.getDefault()).contains(filter) ||
                it.packageName.lowercase(Locale.getDefault()).contains(filter) ||
                it.domain.lowercase(Locale.getDefault()).contains(filter)
            }
        }

        val adapter = object : ArrayAdapter<DnsQueryLogEntry>(this, R.layout.item_live_dns, queries) {
            private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_live_dns, parent, false)
                val item = getItem(position) ?: return view

                val tvDomain = view.findViewById<TextView>(R.id.tvDomain)
                val tvCategoryBadge = view.findViewById<TextView>(R.id.tvCategoryBadge)
                val tvAppInfo = view.findViewById<TextView>(R.id.tvAppInfo)
                val tvTime = view.findViewById<TextView>(R.id.tvTime)
                val tvStatusBadge = view.findViewById<TextView>(R.id.tvStatusBadge)
                val btnBlockToggle = view.findViewById<Button>(R.id.btnBlockToggle)

                tvDomain.text = item.domain

                when (item.category) {
                    DomainCategory.AD_SERVER -> {
                        tvCategoryBadge.text = "🚨 AD SERVER"
                        tvCategoryBadge.setTextColor(Color.parseColor("#FFAB40"))
                        tvCategoryBadge.visibility = View.VISIBLE
                    }
                    DomainCategory.TRACKER -> {
                        tvCategoryBadge.text = "📊 TRACKER"
                        tvCategoryBadge.setTextColor(Color.parseColor("#FFD54F"))
                        tvCategoryBadge.visibility = View.VISIBLE
                    }
                    DomainCategory.MEDIA_STREAM -> {
                        tvCategoryBadge.text = "▶️ MEDIA STREAM"
                        tvCategoryBadge.setTextColor(Color.parseColor("#4FC3F7"))
                        tvCategoryBadge.visibility = View.VISIBLE
                    }
                    DomainCategory.GENERAL -> {
                        tvCategoryBadge.visibility = View.GONE
                    }
                }

                if (item.appName.isNotBlank()) {
                    tvAppInfo.text = if (item.packageName.isNotBlank()) "${item.appName} (${item.packageName})" else item.appName
                    tvAppInfo.visibility = View.VISIBLE
                } else {
                    tvAppInfo.visibility = View.GONE
                }
                tvTime.text = timeFormat.format(Date(item.timestamp))

                val isBlockedCurrently = AdZeroVpnService.isDomainBlocked(item.domain)
                if (isBlockedCurrently) {
                    tvStatusBadge.text = "BLOCKED"
                    tvStatusBadge.setTextColor(Color.parseColor("#FF5252"))
                    btnBlockToggle.text = getString(R.string.btn_unblock_domain)
                    btnBlockToggle.setOnClickListener {
                        removeCustomDomain(item.domain)
                    }
                } else {
                    tvStatusBadge.text = "ALLOWED"
                    tvStatusBadge.setTextColor(Color.parseColor("#4CAF50"))
                    btnBlockToggle.text = getString(R.string.btn_block_domain)
                    btnBlockToggle.setOnClickListener {
                        addCustomDomain(item.domain)
                    }
                }
                return view
            }
        }
        lvLiveDns.adapter = adapter
    }

    private fun loadCustomRules() {
        activityScope.launch {
            val items = withContext(Dispatchers.IO) {
                BlocklistDatabase.seedDefaultsIfEmpty(
                    applicationContext,
                    setOf(
                        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
                        "pagead2.googlesyndication.com", "imasdk.googleapis.com",
                        "hesads.akamaized.net", "assets.adobedtm.com", "demdex.net",
                        "inmobi.com", "applovin.com", "shifu.hotstarext.com",
                        "hotstarext.com", "bifrost-api.hotstar.com", "img1.hotstarext.com"
                    )
                )
                BlocklistDatabase.getCustomAndSeedDomains(applicationContext)
            }
            val adapter = object : ArrayAdapter<BlockedDomain>(this@LogViewerActivity, R.layout.item_custom_rule, items) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_custom_rule, parent, false)
                    val item = getItem(position) ?: return view

                    val tvCustomDomain = view.findViewById<TextView>(R.id.tvCustomDomain)
                    val tvSourceBadge = view.findViewById<TextView>(R.id.tvSourceBadge)
                    val btnRemoveCustomRule = view.findViewById<Button>(R.id.btnRemoveCustomRule)

                    tvCustomDomain.text = item.domain
                    if (item.source == BlockedDomain.SOURCE_SEED) {
                        tvSourceBadge.text = "DEFAULT SEED"
                        tvSourceBadge.setTextColor(Color.parseColor("#FFB74D"))
                        tvSourceBadge.visibility = View.VISIBLE
                    } else {
                        tvSourceBadge.text = "USER CUSTOM"
                        tvSourceBadge.setTextColor(Color.parseColor("#4FC3F7"))
                        tvSourceBadge.visibility = View.VISIBLE
                    }

                    btnRemoveCustomRule.setOnClickListener {
                        removeCustomDomain(item.domain)
                    }
                    return view
                }
            }
            lvCustomRules.adapter = adapter
        }
    }

    private fun loadWhitelistRules() {
        activityScope.launch {
            val rules = withContext(Dispatchers.IO) {
                BlocklistDatabase.seedWhitelistDefaultsIfEmpty(
                    applicationContext,
                    setOf("service.hotstar.com", "apix.hotstar.com", "hf-apix.hotstar.com", "hotstar.com")
                )
                BlocklistDatabase.getEffectiveWhitelist(applicationContext).toList().sorted()
            }
            val adapter = object : ArrayAdapter<String>(this@LogViewerActivity, R.layout.item_whitelist_rule, rules) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_whitelist_rule, parent, false)
                    val domain = getItem(position) ?: return view

                    val tvWhitelistDomain = view.findViewById<TextView>(R.id.tvWhitelistDomain)
                    val btnRemoveWhitelistRule = view.findViewById<Button>(R.id.btnRemoveWhitelistRule)

                    tvWhitelistDomain.text = domain
                    btnRemoveWhitelistRule.setOnClickListener {
                        removeWhitelistDomain(domain)
                    }
                    return view
                }
            }
            lvWhitelistRules.adapter = adapter
        }
    }

    private fun addCustomDomain(rawDomain: String) {
        activityScope.launch {
            val success = withContext(Dispatchers.IO) {
                val added = BlocklistDatabase.addCustomDomain(applicationContext, rawDomain)
                if (added) {
                    val effective = BlocklistDatabase.getEffectiveBlocklist(applicationContext)
                    AdZeroVpnService.updateBlocklist(effective)
                    AdZeroPreferences.setBlocklistRuleCount(applicationContext, effective.size)
                }
                added
            }
            if (success) {
                etCustomDomain.setText("")
                val cleaned = rawDomain.trim().lowercase().trimEnd('.')
                Toast.makeText(this@LogViewerActivity, getString(R.string.toast_domain_added, cleaned), Toast.LENGTH_SHORT).show()
                refreshActiveTabData()
            } else {
                Toast.makeText(this@LogViewerActivity, R.string.toast_invalid_domain, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun removeCustomDomain(rawDomain: String) {
        activityScope.launch {
            withContext(Dispatchers.IO) {
                BlocklistDatabase.removeCustomDomain(applicationContext, rawDomain)
                val effective = BlocklistDatabase.getEffectiveBlocklist(applicationContext)
                AdZeroVpnService.updateBlocklist(effective)
                AdZeroPreferences.setBlocklistRuleCount(applicationContext, effective.size)
            }
            val cleaned = rawDomain.trim().lowercase().trimEnd('.')
            Toast.makeText(this@LogViewerActivity, getString(R.string.toast_domain_removed, cleaned), Toast.LENGTH_SHORT).show()
            refreshActiveTabData()
        }
    }

    private fun addWhitelistDomain(rawDomain: String) {
        activityScope.launch {
            val success = withContext(Dispatchers.IO) {
                val added = BlocklistDatabase.addWhitelistDomain(applicationContext, rawDomain)
                if (added) {
                    val effective = BlocklistDatabase.getEffectiveWhitelist(applicationContext)
                    AdZeroVpnService.updateWhitelist(effective)
                }
                added
            }
            if (success) {
                etWhitelistDomain.setText("")
                val cleaned = rawDomain.trim().lowercase().trimEnd('.')
                Toast.makeText(this@LogViewerActivity, getString(R.string.toast_whitelist_added, cleaned), Toast.LENGTH_SHORT).show()
                refreshActiveTabData()
            } else {
                Toast.makeText(this@LogViewerActivity, R.string.toast_invalid_domain, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun removeWhitelistDomain(rawDomain: String) {
        activityScope.launch {
            withContext(Dispatchers.IO) {
                BlocklistDatabase.removeWhitelistDomain(applicationContext, rawDomain)
                val effective = BlocklistDatabase.getEffectiveWhitelist(applicationContext)
                AdZeroVpnService.updateWhitelist(effective)
            }
            val cleaned = rawDomain.trim().lowercase().trimEnd('.')
            Toast.makeText(this@LogViewerActivity, getString(R.string.toast_whitelist_removed, cleaned), Toast.LENGTH_SHORT).show()
            refreshActiveTabData()
        }
    }

    private fun loadSystemLogs() {
        try {
            val logFile = AppLogger.resolveLogFile(this)
            if (logFile.exists()) {
                val content = logFile.readText()
                tvLogContent.text = if (content.isNotBlank()) content else getString(R.string.log_empty)
            } else {
                tvLogContent.setText(R.string.log_not_found)
            }
        } catch (e: Exception) {
            tvLogContent.text = getString(R.string.log_read_error, e.localizedMessage ?: "")
        }
    }

    companion object {
        private const val TAB_LIVE_DNS = 0
        private const val TAB_CUSTOM_RULES = 1
        private const val TAB_WHITELIST = 2
        private const val TAB_LOGS = 3
        private const val REQ_VPN_PERMISSION = 2003
    }
}
