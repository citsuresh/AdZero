package com.example.adguardtvtoggle

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class AdGuardAccessibilityService : AccessibilityService() {

    companion object {
        const val TAG = "AdGuardToggleDebug"
        var shouldToggle: Boolean = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var hasTriggered = false
    private var pollAttempts = 0
    private val maxPollAttempts = 240 // 240 * 250ms = 60 seconds (1 minute) max polling for TV boot-up & VPN handshake

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                Log.d(TAG, "Screen turned ON (wake up). Automatically checking and toggling AdGuard...")
                shouldToggle = true
                try {
                    val adguardIntent = Intent().apply {
                        component = ComponentName("com.adguard.android", "com.adguard.android.ui.activity.SplashActivity")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(adguardIntent)
                } catch (e: Exception) {
                    Log.e(TAG, "Error launching AdGuard on screen ON", e)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppLogger.init(applicationContext)
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            registerReceiver(screenOnReceiver, filter)
            AppLogger.log(TAG, "Successfully registered ACTION_SCREEN_ON dynamic receiver.")
        } catch (e: Exception) {
            AppLogger.error(TAG, "Error registering ACTION_SCREEN_ON receiver", e)
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(screenOnReceiver)
            Log.d(TAG, "Unregistered ACTION_SCREEN_ON receiver.")
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!shouldToggle) {
            resetState()
            return
        }

        if (event.packageName != "com.adguard.android") return
        if (hasTriggered) return

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {

            hasTriggered = true
            Log.d(TAG, "AdGuard window detected. Waiting 1500ms for UI to fully load and render...")

            handler.postDelayed({
                executeToggleOnOnly()
            }, 1500)
        }
    }

    private fun getAdGuardRootNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow
        if (root != null && root.packageName == "com.adguard.android") {
            return root
        }
        for (window in windows) {
            val rootNode = window.root ?: continue
            if (rootNode.packageName == "com.adguard.android") {
                return rootNode
            }
        }
        return root
    }

    private fun executeToggleOnOnly() {
        try {
            val rootNode = getAdGuardRootNode()
            if (rootNode == null) {
                Log.w(TAG, "AdGuard root node is null. Retrying in 500ms...")
                handler.postDelayed({ executeToggleOnOnly() }, 500)
                return
            }

            // 1. Capture initial status text
            val initialStatusText = findTitleStatusText(rootNode)
            Log.d(TAG, "Initial protection status captured: '$initialStatusText'")

            // 2. Check if already enabled -> if so, close automatically without toggling off
            if (initialStatusText != null && initialStatusText.contains("enabled", ignoreCase = true)) {
                Log.d(TAG, "AdGuard is ALREADY enabled. Closing automatically without toggling off.")
                returnHome("AdGuard is already ON")
                return
            }

            // 3. Otherwise (disabled), perform toggle ON
            val switchNode = findSwitchNode(rootNode)
            if (switchNode != null) {
                Log.d(TAG, "Protection is disabled. Focusing and toggling ON...")
                switchNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val clicked = switchNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Log.d(TAG, "Switch focus + click result: $clicked")
                if (!clicked) {
                    val parentClicked = switchNode.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
                    Log.d(TAG, "Parent click result: $parentClicked")
                    if (!parentClicked) {
                        rootNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                }
            } else {
                Log.w(TAG, "Switch node not found. Clicking root...")
                rootNode.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    ?: rootNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }

            // 4. Start polling loop to strictly wait until protection status shows "Protection is enabled"
            pollAttempts = 0
            startPollForEnabledState()

        } catch (e: Exception) {
            Log.e(TAG, "Error executing toggle ON", e)
            handler.postDelayed({ returnHome("AdGuard Error") }, 1000)
        }
    }

    private fun startPollForEnabledState() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                pollAttempts++
                val rootNode = getAdGuardRootNode()
                val currentStatus = rootNode?.let { findTitleStatusText(it) }

                Log.d(TAG, "Polling attempt $pollAttempts/$maxPollAttempts: currentStatus='$currentStatus'")

                // Strictly require "Protection is enabled" before finishing
                val isFullyEnabled = currentStatus?.contains("Protection is enabled", ignoreCase = true) == true

                if (isFullyEnabled || pollAttempts >= maxPollAttempts) {
                    val msg = if (isFullyEnabled) "AdGuard: Turned ON successfully" else "AdGuard ON (Timeout)"
                    Log.d(TAG, msg)
                    returnHome(msg)
                } else {
                    handler.postDelayed(this, 250)
                }
            }
        }, 250)
    }

    private fun findTitleStatusText(node: AccessibilityNodeInfo): String? {
        val id = node.viewIdResourceName?.lowercase() ?: ""
        val text = node.text?.toString() ?: ""

        if (text.contains("Protection is", ignoreCase = true) ||
            text.contains("Enabling", ignoreCase = true) ||
            text.contains("Enabled", ignoreCase = true) ||
            id.contains("title") ||
            id.contains("status")) {
            if (text.isNotBlank()) {
                return text
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findTitleStatusText(child)
            if (!found.isNullOrBlank()) {
                return found
            }
        }
        return null
    }

    private fun findSwitchNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val clazz = node.className?.toString() ?: ""
        val id = node.viewIdResourceName?.lowercase() ?: ""

        if (id.contains("main_switch") || id.contains("switch") || clazz.contains("Switch", ignoreCase = true) || clazz.contains("CompoundButton", ignoreCase = true)) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSwitchNode(child)
            if (found != null) {
                return found
            }
        }
        return null
    }

    private fun returnHome(message: String) {
        handler.removeCallbacksAndMessages(null)
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Log.e(TAG, "Error returning home", e)
        } finally {
            resetState()
        }
    }

    private fun resetState() {
        handler.removeCallbacksAndMessages(null)
        shouldToggle = false
        hasTriggered = false
        pollAttempts = 0
    }

    override fun onInterrupt() {
        resetState()
    }
}
