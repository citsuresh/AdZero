package com.example.adguardtvtoggle

import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.currentState
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.color.ColorProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Responsive Jetpack Glance home screen widget for one-tap AdZero VPN toggling on Android phones.
 */
class AdZeroWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(
        setOf(
            DpSize(56.dp, 56.dp),
            DpSize(130.dp, 56.dp),
            DpSize(210.dp, 56.dp)
        )
    )
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            // Reading Glance Preferences state forces recomposition whenever KEY_STATE_TICK changes
            currentState<Preferences>()[KEY_STATE_TICK]
            val isRunning = AdZeroVpnService.isRunning()
            val blockedCount = AdZeroPreferences.getBlockedCount(context)

            WidgetContent(
                isRunning = isRunning,
                blockedCount = blockedCount
            )
        }
    }

    @Composable
    private fun WidgetContent(isRunning: Boolean, blockedCount: Long) {
        val size: DpSize = LocalSize.current
        val bgColor = Color(0x881E293B)
        val accentColor = if (isRunning) Color(0xFF6EE7B7) else Color(0xFFFCA5A5)
        val statusText = if (isRunning) "ON" else "OFF"

        if (size.width < 130.dp) {
            // Compact 1x1 layout: centered icon + small status pill below
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(bgColor)
                    .cornerRadius(16.dp)
                    .clickable(actionRunCallback<ToggleAdZeroAction>())
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    provider = ImageProvider(
                        if (isRunning) R.drawable.ic_adzero_enabled else R.drawable.ic_adzero_disabled
                    ),
                    contentDescription = "AdZero",
                    modifier = GlanceModifier.size(44.dp)
                )
                Spacer(modifier = GlanceModifier.height(4.dp))
                Text(
                    text = statusText,
                    style = TextStyle(
                        color = ColorProvider(day = accentColor, night = accentColor),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        } else if (size.width < 200.dp) {
            // Medium 2x1 layout: icon + ON/OFF pill (no wrapped text)
            Row(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(bgColor)
                    .cornerRadius(16.dp)
                    .clickable(actionRunCallback<ToggleAdZeroAction>())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    provider = ImageProvider(
                        if (isRunning) R.drawable.ic_adzero_enabled else R.drawable.ic_adzero_disabled
                    ),
                    contentDescription = "AdZero",
                    modifier = GlanceModifier.size(38.dp)
                )

                Spacer(modifier = GlanceModifier.width(10.dp))

                Column(
                    modifier = GlanceModifier
                        .background(Color(0x33000000))
                        .cornerRadius(10.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusText,
                        style = TextStyle(
                            color = ColorProvider(day = accentColor, night = accentColor),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        } else {
            // Wide 3x1+ layout: icon + title/stats + ON/OFF pill
            Row(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(bgColor)
                    .cornerRadius(16.dp)
                    .clickable(actionRunCallback<ToggleAdZeroAction>())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.Start
            ) {
                Image(
                    provider = ImageProvider(
                        if (isRunning) R.drawable.ic_adzero_enabled else R.drawable.ic_adzero_disabled
                    ),
                    contentDescription = "AdZero",
                    modifier = GlanceModifier.size(40.dp)
                )

                Spacer(modifier = GlanceModifier.width(10.dp))

                Column(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "AdZero",
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(day = Color.White, night = Color.White),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = "Blocked: $blockedCount",
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(day = Color(0xFFCBD5E1), night = Color(0xFFCBD5E1)),
                            fontSize = 11.sp
                        )
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Column(
                    modifier = GlanceModifier
                        .background(Color(0x33000000))
                        .cornerRadius(10.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusText,
                        style = TextStyle(
                            color = ColorProvider(day = accentColor, night = accentColor),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }

    companion object {
        private val KEY_STATE_TICK = longPreferencesKey("state_tick")

        fun refreshAll(context: Context) {
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val manager = GlanceAppWidgetManager(appContext)
                    val ids = manager.getGlanceIds(AdZeroWidget::class.java)
                    val widget = AdZeroWidget()
                    val tick = System.currentTimeMillis()
                    ids.forEach { glanceId ->
                        updateAppWidgetState(appContext, glanceId) { prefs ->
                            prefs[KEY_STATE_TICK] = tick
                        }
                        widget.update(appContext, glanceId)
                    }
                } catch (e: Exception) {
                    AppLogger.warn("AdZeroWidget", "Failed to update widget: ${e.message}")
                }
            }
        }
    }
}

class ToggleAdZeroAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val appContext = context.applicationContext
        AppLogger.init(appContext)

        val prepareIntent = VpnService.prepare(appContext)
        if (prepareIntent != null) {
            val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            appContext.startActivity(launchIntent)
        } else {
            AdZeroVpnService.toggleService(appContext)
        }
    }
}

class AdZeroWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AdZeroWidget()
}
