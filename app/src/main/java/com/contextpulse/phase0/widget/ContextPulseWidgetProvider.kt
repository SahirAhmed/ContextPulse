package com.contextpulse.phase0.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import com.contextpulse.phase0.model.RoomItem
import com.contextpulse.phase0.model.TriggerSource
import com.contextpulse.phase0.repository.RoomProfileRepository
import com.contextpulse.phase0.system.ProfileActivationHelper
import com.contextpulse.phase0.system.SnoozeManager
import com.contextpulse.phase0.ui.MainActivity
import com.contextpulse.phase0.ui.theme.AppThemeRepository
import com.example.R

/**
 * Home Screen Widget for ContextPulse:
 * - Allows users to view and switch between up to 3 chosen Contexts directly from their home screen.
 * - Dynamically inherits the exact color scheme (including tertiary accents) chosen by the user.
 * - Accurately reflects live Snooze / Pause status and updates immediately when the timer expires.
 */
class ContextPulseWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_SWITCH_PROFILE = "com.contextpulse.phase0.widget.ACTION_SWITCH_PROFILE"
        const val ACTION_REFRESH_WIDGET = "com.contextpulse.phase0.widget.ACTION_REFRESH_WIDGET"
        const val EXTRA_ROOM_ID = "EXTRA_ROOM_ID"

        fun updateAllWidgets(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val thisWidget = ComponentName(context, ContextPulseWidgetProvider::class.java)
            val appWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
            for (appWidgetId in appWidgetIds) {
                updateWidget(context, appWidgetManager, appWidgetId)
            }
            QuickSwitch6WidgetProvider.updateAllWidgets(context)
            ActiveContextWidgetProvider.updateAllWidgets(context)
        }

        fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val remoteViews = buildRemoteViews(context, appWidgetId)
            appWidgetManager.updateAppWidget(appWidgetId, remoteViews)
        }

        fun buildRemoteViews(context: Context, appWidgetId: Int): RemoteViews {
            val remoteViews = RemoteViews(context.packageName, R.layout.widget_contextpulse_4x1)

            val themeRepo = AppThemeRepository.getInstance(context)
            val currentTheme = themeRepo.currentTheme.value

            val roomRepo = RoomProfileRepository.getInstance(context)
            val allRooms = roomRepo.rooms.value
            val activeRoom = roomRepo.activeRoom.value
            val activeRoomId = activeRoom?.id

            val snoozeManager = SnoozeManager.getInstance(context)
            val isSnoozed = snoozeManager.isSnoozeActive()
            val remainingSnoozeMins = snoozeManager.getRemainingMinutes()

            val chosenProfileIds = WidgetPreferences.getChosenProfileIds(context, appWidgetId)
            val validRooms = chosenProfileIds.mapNotNull { id -> allRooms.find { it.id == id } }.take(3)

            // 1. Theme-based Widget Root Background Card
            val bgBitmap = createCardBitmap(
                widthPx = 720,
                heightPx = 140,
                cornerRadiusPx = 28f,
                fillColor = currentTheme.surfaceHex.toInt(),
                strokeColor = currentTheme.borderHex.toInt(),
                strokeWidthPx = 3f
            )
            remoteViews.setImageViewBitmap(R.id.widget_bg, bgBitmap)

            // Brand Logo
            val logoBmp = createThemeLogoBitmap(context, currentTheme.getLauncherIconResId(), 96, 22f)
            if (logoBmp != null) {
                remoteViews.setImageViewBitmap(R.id.widget_logo, logoBmp)
            } else {
                remoteViews.setImageViewResource(R.id.widget_logo, currentTheme.getLauncherIconResId())
            }

            val appLaunchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val appPendingIntent = PendingIntent.getActivity(
                context,
                1000 + appWidgetId,
                appLaunchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            remoteViews.setOnClickPendingIntent(R.id.widget_brand_container, appPendingIntent)

            // 2. Configure Button (Tinted with theme secondary accent color)
            remoteViews.setInt(R.id.widget_configure_icon, "setColorFilter", currentTheme.accentHex.toInt())
            val configIntent = Intent(context, ContextPulseWidgetConfigureActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(ContextPulseWidgetConfigureActivity.EXTRA_MAX_SLOTS, 3)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val configPendingIntent = PendingIntent.getActivity(
                context,
                2000 + appWidgetId,
                configIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            remoteViews.setOnClickPendingIntent(R.id.widget_btn_configure, configPendingIntent)

            // 3. Render 1..3 Context Slots dynamically (hiding unused slots so remaining fill the space)
            val slotContainers = listOf(R.id.slot_1_container, R.id.slot_2_container, R.id.slot_3_container)
            val slotBgs = listOf(R.id.slot_1_bg, R.id.slot_2_bg, R.id.slot_3_bg)
            val slotTitles = listOf(R.id.slot_1_title, R.id.slot_2_title, R.id.slot_3_title)
            val slotStatuses = listOf(R.id.slot_1_status, R.id.slot_2_status, R.id.slot_3_status)
            val slotIndicators = listOf(R.id.slot_1_indicator, R.id.slot_2_indicator, R.id.slot_3_indicator)

            if (validRooms.isEmpty()) {
                remoteViews.setViewVisibility(slotContainers[0], View.VISIBLE)
                remoteViews.setViewVisibility(slotContainers[1], View.GONE)
                remoteViews.setViewVisibility(slotContainers[2], View.GONE)

                val emptyCardBitmap = createCardBitmap(
                    widthPx = 600,
                    heightPx = 110,
                    cornerRadiusPx = 20f,
                    fillColor = (currentTheme.surfaceHex.toInt() and 0x00FFFFFF) or 0x44000000,
                    strokeColor = currentTheme.borderHex.toInt(),
                    strokeWidthPx = 1.5f
                )
                remoteViews.setImageViewBitmap(slotBgs[0], emptyCardBitmap)
                remoteViews.setTextViewText(slotTitles[0], "+ Select Contexts")
                remoteViews.setTextColor(slotTitles[0], currentTheme.tertiaryHex.toInt())
                remoteViews.setTextViewText(slotStatuses[0], "Tap to configure")
                remoteViews.setTextColor(slotStatuses[0], currentTheme.textSecondaryHex.toInt())
                remoteViews.setViewVisibility(slotIndicators[0], View.GONE)
                remoteViews.setOnClickPendingIntent(slotContainers[0], configPendingIntent)
            } else {
                val cardWidthPx = when (validRooms.size) {
                    1 -> 600
                    2 -> 310
                    else -> 210
                }
                for (i in 0 until 3) {
                    val containerId = slotContainers[i]
                    val room = validRooms.getOrNull(i)
                    if (room == null) {
                        remoteViews.setViewVisibility(containerId, View.GONE)
                        continue
                    }
                    remoteViews.setViewVisibility(containerId, View.VISIBLE)

                    val bgId = slotBgs[i]
                    val titleId = slotTitles[i]
                    val statusId = slotStatuses[i]
                    val indicatorId = slotIndicators[i]
                    val isActive = room.id == activeRoomId

                    if (isActive) {
                        val activeCardBitmap = createCardBitmap(
                            widthPx = cardWidthPx,
                            heightPx = 110,
                            cornerRadiusPx = 20f,
                            fillColor = currentTheme.primaryHex.toInt(),
                            strokeColor = null
                        )
                        remoteViews.setImageViewBitmap(bgId, activeCardBitmap)
                        remoteViews.setTextViewText(titleId, room.name)
                        remoteViews.setTextColor(titleId, currentTheme.onPrimaryHex.toInt())

                        val activeLabel = if (isSnoozed && remainingSnoozeMins > 0) {
                            "PAUSED (${remainingSnoozeMins}m)"
                        } else {
                            "ACTIVE • Tap to exit"
                        }
                        remoteViews.setTextViewText(statusId, activeLabel)
                        remoteViews.setTextColor(statusId, currentTheme.onPrimaryHex.toInt())

                        val dotColor = if (isSnoozed && remainingSnoozeMins > 0) {
                            0xFFF59E0B.toInt()
                        } else {
                            currentTheme.onPrimaryHex.toInt()
                        }
                        val dotBitmap = createDotBitmap(16, dotColor)
                        remoteViews.setImageViewBitmap(indicatorId, dotBitmap)
                        remoteViews.setViewVisibility(indicatorId, View.VISIBLE)
                    } else {
                        val inactiveCardBitmap = createCardBitmap(
                            widthPx = cardWidthPx,
                            heightPx = 110,
                            cornerRadiusPx = 20f,
                            fillColor = currentTheme.surfaceVariantHex.toInt(),
                            strokeColor = currentTheme.borderHex.toInt(),
                            strokeWidthPx = 2f
                        )
                        remoteViews.setImageViewBitmap(bgId, inactiveCardBitmap)
                        remoteViews.setTextViewText(titleId, room.name)
                        remoteViews.setTextColor(titleId, currentTheme.textPrimaryHex.toInt())

                        remoteViews.setTextViewText(statusId, "Switch")
                        remoteViews.setTextColor(statusId, currentTheme.tertiaryHex.toInt())
                        remoteViews.setViewVisibility(indicatorId, View.GONE)
                    }

                    val switchIntent = Intent(context, ContextPulseWidgetProvider::class.java).apply {
                        action = ACTION_SWITCH_PROFILE
                        putExtra(EXTRA_ROOM_ID, room.id)
                    }
                    val switchPendingIntent = PendingIntent.getBroadcast(
                        context,
                        (appWidgetId * 10) + i,
                        switchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    remoteViews.setOnClickPendingIntent(containerId, switchPendingIntent)
                }
            }

            return remoteViews
        }

        internal fun createThemeLogoBitmap(
            context: Context,
            resId: Int,
            sizePx: Int,
            cornerRadiusPx: Float
        ): Bitmap? {
            val iconDrawable = androidx.core.content.ContextCompat.getDrawable(context, resId) ?: return null
            val logoBmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(logoBmp)
            val path = Path().apply {
                addRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            }
            canvas.clipPath(path)
            iconDrawable.setBounds(0, 0, sizePx, sizePx)
            iconDrawable.draw(canvas)
            return logoBmp
        }

        internal fun createCardBitmap(
            widthPx: Int,
            heightPx: Int,
            cornerRadiusPx: Float,
            fillColor: Int,
            strokeColor: Int? = null,
            strokeWidthPx: Float = 0f
        ): Bitmap {
            val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(10), heightPx.coerceAtLeast(10), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = fillColor
                style = Paint.Style.FILL
            }
            val rect = RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat())
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)

            if (strokeColor != null && strokeWidthPx > 0f) {
                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = strokeColor
                    style = Paint.Style.STROKE
                    this.strokeWidth = strokeWidthPx
                }
                val inset = strokeWidthPx / 2f
                val strokeRect = RectF(inset, inset, widthPx - inset, heightPx - inset)
                canvas.drawRoundRect(strokeRect, cornerRadiusPx, cornerRadiusPx, strokePaint)
            }
            return bitmap
        }

        internal fun createDotBitmap(sizePx: Int, color: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            }
            canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2.5f, paint)
            return bitmap
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            WidgetPreferences.deleteWidgetPreferences(context, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return

        when (action) {
            ACTION_SWITCH_PROFILE -> {
                val roomId = intent.getStringExtra(EXTRA_ROOM_ID)
                if (!roomId.isNullOrBlank()) {
                    ProfileActivationHelper.toggleOrActivateFromTrigger(
                        context = context,
                        roomId = roomId,
                        triggerSource = TriggerSource.MANUAL,
                        triggerName = "Quick Switch (3) Widget"
                    )
                    updateAllWidgets(context)
                }
            }
            ACTION_REFRESH_WIDGET,
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                // Ensure SnoozeManager evaluates expiration before refreshing widgets
                SnoozeManager.getInstance(context).isSnoozeActive()
                updateAllWidgets(context)
            }
        }
    }
}
