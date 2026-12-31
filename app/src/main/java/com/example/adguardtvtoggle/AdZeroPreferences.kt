package com.example.adguardtvtoggle

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

object AdZeroPreferences {
    private const val PREFS_NAME = "adzero_prefs"
    private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
    private const val KEY_VPN_ENABLED = "vpn_enabled"
    private const val KEY_BLOCKED_COUNT = "blocked_count"
    private const val KEY_ALLOWED_COUNT = "allowed_count"
    private const val KEY_UPSTREAM_DNS = "upstream_dns"
    private const val KEY_LAST_BLOCKLIST_SYNC = "last_blocklist_sync"
    private const val KEY_BLOCKLIST_RULE_COUNT = "blocklist_rule_count"

    const val DEFAULT_UPSTREAM_DNS = "1.1.1.1"
    const val FALLBACK_UPSTREAM_DNS = "8.8.8.8"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAutoStartOnBoot(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_START_ON_BOOT, true)

    fun setAutoStartOnBoot(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_AUTO_START_ON_BOOT, enabled) }
    }

    fun isVpnEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VPN_ENABLED, false)

    fun setVpnEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_VPN_ENABLED, enabled) }
    }

    fun getBlockedCount(context: Context): Long =
        prefs(context).getLong(KEY_BLOCKED_COUNT, 0L)

    fun incrementBlockedCount(context: Context): Long {
        val next = getBlockedCount(context) + 1L
        prefs(context).edit { putLong(KEY_BLOCKED_COUNT, next) }
        return next
    }

    fun getAllowedCount(context: Context): Long =
        prefs(context).getLong(KEY_ALLOWED_COUNT, 0L)

    fun incrementAllowedCount(context: Context): Long {
        val next = getAllowedCount(context) + 1L
        prefs(context).edit { putLong(KEY_ALLOWED_COUNT, next) }
        return next
    }

    fun resetStats(context: Context) {
        prefs(context).edit {
            putLong(KEY_BLOCKED_COUNT, 0L)
            putLong(KEY_ALLOWED_COUNT, 0L)
        }
    }

    fun getUpstreamDns(context: Context): String =
        prefs(context).getString(KEY_UPSTREAM_DNS, DEFAULT_UPSTREAM_DNS) ?: DEFAULT_UPSTREAM_DNS

    fun setUpstreamDns(context: Context, dnsIp: String) {
        prefs(context).edit { putString(KEY_UPSTREAM_DNS, dnsIp) }
    }

    fun getLastBlocklistSync(context: Context): Long =
        prefs(context).getLong(KEY_LAST_BLOCKLIST_SYNC, 0L)

    fun setLastBlocklistSync(context: Context, timestampMs: Long) {
        prefs(context).edit { putLong(KEY_LAST_BLOCKLIST_SYNC, timestampMs) }
    }

    fun getBlocklistRuleCount(context: Context): Int =
        prefs(context).getInt(KEY_BLOCKLIST_RULE_COUNT, 0)

    fun setBlocklistRuleCount(context: Context, count: Int) {
        prefs(context).edit { putInt(KEY_BLOCKLIST_RULE_COUNT, count) }
    }
}
