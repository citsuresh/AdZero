package com.example.adguardtvtoggle

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.widget.Toast

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(applicationContext)
        AppLogger.log("MainActivity", "MainActivity started. Checking status...")

        val pm = packageManager
        val onAlias = ComponentName(this, "com.example.adguardtvtoggle.MainActivityOn")
        val offAlias = ComponentName(this, "com.example.adguardtvtoggle.MainActivityOff")

        val isOnState = pm.getComponentEnabledSetting(onAlias) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        // 1. Check if Accessibility Service is enabled
        if (!isAccessibilityServiceEnabled(this, AdGuardAccessibilityService::class.java)) {
            Toast.makeText(this, "Please enable 'AdGuard Toggle' in TV Accessibility Settings!", Toast.LENGTH_LONG).show()
            try {
                val settingsIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(settingsIntent)
            } catch (e: Exception) {
                try {
                    val fallbackIntent = Intent(Settings.ACTION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(fallbackIntent)
                } catch (_: Exception) {}
            }
            handler.postDelayed({
                finish()
            }, 500)
            return
        }

        // 2. Check if system VPN is already active -> if so, skip launching AdGuard UI entirely!
        if (isVpnConnected(this)) {
            Toast.makeText(this, "AdGuard VPN is already active!", Toast.LENGTH_SHORT).show()
            try {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(homeIntent)
            } catch (_: Exception) {}
            finish()
            return
        }

        try {
            // Enable accessibility auto-toggle trigger
            AdGuardAccessibilityService.shouldToggle = true

            // Launch AdGuard TV
            val intent = Intent().apply {
                component = ComponentName("com.adguard.android", "com.adguard.android.ui.activity.SplashActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)

            if (isOnState) {
                pm.setComponentEnabledSetting(onAlias, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(offAlias, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                Toast.makeText(this, "AdGuard TV: Toggling OFF...", Toast.LENGTH_LONG).show()
            } else {
                pm.setComponentEnabledSetting(onAlias, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(offAlias, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                Toast.makeText(this, "AdGuard TV: Toggling ON...", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Error: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }

        finish()
    }

    private fun isVpnConnected(context: Context): Boolean {
        val connectivityManager = context.getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun isAccessibilityServiceEnabled(context: Context, service: Class<*>): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        val targetPackage = context.packageName
        val targetSimpleName = service.simpleName

        while (splitter.hasNext()) {
            val componentString = splitter.next()
            val enabledComponent = ComponentName.unflattenFromString(componentString)
            if (enabledComponent != null) {
                if (enabledComponent.packageName == targetPackage &&
                    (enabledComponent.className == service.name || enabledComponent.className.endsWith(targetSimpleName))) {
                    return true
                }
            }
        }
        return false
    }
}
