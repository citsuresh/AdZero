package com.example.adguardtvtoggle

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.Looper

/**
 * Starts [AdZeroVpnService] automatically after device boot (Android TV & phones)
 * when the user's Auto-Start on Boot preference is enabled (default: ON).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            val appContext = context.applicationContext
            AppLogger.init(appContext)

            if (!AdZeroPreferences.isAutoStartOnBoot(appContext) || !AdZeroPreferences.isVpnEnabled(appContext)) {
                AppLogger.log(TAG, "Boot completed ($action), but auto-start or VPN enabled preference is false.")
                return
            }

            val pendingResult = goAsync()
            val handler = Handler(Looper.getMainLooper())

            // Brief delay to allow TV/phone network services to stabilize after boot
            handler.postDelayed({
                try {
                    BlocklistUpdateWorker.schedulePeriodicSync(appContext)

                    val prepareIntent = VpnService.prepare(appContext)
                    if (prepareIntent != null) {
                        AppLogger.warn(
                            TAG,
                            "Boot auto-start skipped: VPN permission not granted yet. Open AdZero once to approve."
                        )
                    } else {
                        AppLogger.log(TAG, "Boot completed ($action). Starting AdZeroVpnService...")
                        AdZeroVpnService.startService(appContext)
                    }
                } catch (e: Exception) {
                    AppLogger.error(TAG, "Error starting AdZeroVpnService on boot", e)
                } finally {
                    pendingResult.finish()
                }
            }, BOOT_START_DELAY_MS)
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
        private const val BOOT_START_DELAY_MS = 8_000L
    }
}
