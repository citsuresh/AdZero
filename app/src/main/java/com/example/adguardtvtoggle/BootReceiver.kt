package com.example.adguardtvtoggle

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON" ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {

            val pendingResult = goAsync()
            val handler = Handler(Looper.getMainLooper())

            // Wait 8 seconds for TV system services and Wi-Fi to stabilize after boot
            handler.postDelayed({
                try {
                    Log.d("BootReceiver", "Boot completed detected. Launching AdGuard TV after boot delay...")
                    AdGuardAccessibilityService.shouldToggle = true

                    val adguardIntent = Intent().apply {
                        component = ComponentName("com.adguard.android", "com.adguard.android.ui.activity.SplashActivity")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(adguardIntent)
                } catch (e: Exception) {
                    Log.e("BootReceiver", "Error launching AdGuard on boot", e)
                } finally {
                    pendingResult.finish()
                }
            }, 8000)
        }
    }
}
