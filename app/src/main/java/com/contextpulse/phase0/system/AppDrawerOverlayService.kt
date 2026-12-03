package com.contextpulse.phase0.system

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.contextpulse.phase0.Phase0Application
import com.contextpulse.phase0.model.QuickAppShortcut
import com.contextpulse.phase0.ui.theme.AppThemeKey
import com.contextpulse.phase0.ui.theme.AppThemeRepository
import org.json.JSONArray

/**
 * Floating draggable ContextPulse logo overlay with a numeric count bubble that expands
 * into a 1–4 app quick-launch App Drawer styled dynamically to the user's selected color theme.
 */
class AppDrawerOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var rootContainer: LinearLayout? = null
    private var logoTriggerContainer: FrameLayout? = null
    private var logoCardView: FrameLayout? = null
    private var logoImageView: ImageView? = null
    private var countBubbleView: TextView? = null
    private var drawerPanel: LinearLayout? = null

    private var currentTitle: String = "App Drawer"
    private var currentApps: List<QuickAppShortcut> = emptyList()
    private var isExpanded: Boolean = false
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "App Drawer"
        val appsJson = intent?.getStringExtra(EXTRA_APPS_JSON).orEmpty()
        val parsedApps = parseAppsJson(appsJson).take(4)

        if (parsedApps.isEmpty()) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }

        currentTitle = title
        currentApps = parsedApps

        startForegroundNotification(title, "${parsedApps.size} quick app${if (parsedApps.size == 1) "" else "s"} ready")

        if (overlayView == null) {
            createAndAttachOverlay()
        } else {
            rebuildDrawerContent()
        }

        return START_STICKY
    }

    private fun startForegroundNotification(title: String, subtitle: String) {
        try {
            val notification = NotificationCompat.Builder(this, Phase0Application.CHANNEL_BLE_SERVICE)
                .setSmallIcon(android.R.drawable.ic_menu_sort_by_size)
                .setContentTitle("ContextPulse • $title")
                .setContentText(subtitle)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setShowWhen(false)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start foreground notification for App Drawer", e)
        }
    }

    private fun toAndroidColor(argbLong: Long): Int = argbLong.toInt()

    private fun withAlpha(argbLong: Long, alphaFraction: Float): Int {
        val base = argbLong.toInt()
        val a = (255 * alphaFraction).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
    }

    private fun currentUserTheme(): AppThemeKey {
        return try {
            AppThemeRepository.getInstance(this).currentTheme.value
        } catch (_: Exception) {
            AppThemeKey.CANARY_YELLOW
        }
    }

    private fun createAndAttachOverlay() {
        val wm = windowManager ?: return
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 320
        }
        layoutParams = params

        val density = resources.displayMetrics.density
        val dpToPx = { dp: Int -> (dp * density).toInt() }
        val theme = currentUserTheme()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            elevation = dpToPx(12).toFloat()
        }
        rootContainer = root

        // Floating collapsed handle: ContextPulse Logo + small count bubble
        val triggerWrapper = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        val triggerLp = LinearLayout.LayoutParams(dpToPx(58), dpToPx(58))
        logoTriggerContainer = triggerWrapper

        val logoCardSize = dpToPx(48)
        val logoCorner = dpToPx(15).toFloat()
        val logoCard = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = logoCorner
                setColor(toAndroidColor(theme.surfaceHex))
                setStroke(dpToPx(2), toAndroidColor(theme.primaryHex))
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, logoCorner)
                }
            }
            clipToOutline = true
            elevation = dpToPx(6).toFloat()
        }
        logoCardView = logoCard

        val logoImg = ImageView(this).apply {
            setImageResource(theme.getLauncherIconResId())
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        logoImageView = logoImg
        logoCard.addView(
            logoImg,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val cardLp = FrameLayout.LayoutParams(logoCardSize, logoCardSize, Gravity.BOTTOM or Gravity.START)
        triggerWrapper.addView(logoCard, cardLp)

        // Small circular bubble badge showing app count
        val badgeSize = dpToPx(20)
        val badgeTv = TextView(this).apply {
            text = "${currentApps.size}"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(toAndroidColor(theme.onPrimaryHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(toAndroidColor(theme.primaryHex))
                setStroke(dpToPx(2), toAndroidColor(theme.surfaceHex))
            }
            elevation = dpToPx(8).toFloat()
        }
        countBubbleView = badgeTv
        triggerWrapper.addView(
            badgeTv,
            FrameLayout.LayoutParams(badgeSize, badgeSize, Gravity.TOP or Gravity.END)
        )

        // Expanded panel containing up to 4 quick-launch apps styled cleanly with user theme
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
            background = GradientDrawable().apply {
                cornerRadius = dpToPx(18).toFloat()
                setColor(withAlpha(theme.surfaceHex, 0.96f))
                setStroke(dpToPx(1), withAlpha(theme.primaryHex, 0.7f))
            }
            visibility = if (isExpanded) View.VISIBLE else View.GONE
        }
        val panelLp = LinearLayout.LayoutParams(
            dpToPx(220),
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dpToPx(6)
        }
        drawerPanel = panel

        root.addView(triggerWrapper, triggerLp)
        root.addView(panel, panelLp)

        // Draggable + tap-to-toggle touch handler on the ContextPulse logo badge
        triggerWrapper.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        // Since gravity is TOP|END, moving right decreases x offset from right edge
                        val dx = (initialTouchX - event.rawX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) {
                            isDragging = true
                        }
                        params.x = (initialX + dx).coerceAtLeast(0)
                        params.y = (initialY + dy).coerceAtLeast(0)
                        try {
                            wm.updateViewLayout(root, params)
                        } catch (_: Exception) {}
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) {
                            isExpanded = !isExpanded
                            updateExpandedVisibility()
                        }
                        return true
                    }
                }
                return false
            }
        })

        rebuildDrawerContent()

        try {
            wm.addView(root, params)
            overlayView = root
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach AppDrawer overlay", e)
        }
    }

    private fun updateExpandedVisibility() {
        drawerPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        val overlay = overlayView
        val params = layoutParams
        if (overlay != null && params != null) {
            try {
                windowManager?.updateViewLayout(overlay, params)
            } catch (_: Exception) {}
        }
    }

    private fun rebuildDrawerContent() {
        val density = resources.displayMetrics.density
        val dpToPx = { dp: Int -> (dp * density).toInt() }
        val theme = currentUserTheme()

        // Re-theme collapsed ContextPulse logo trigger & bubble count
        logoImageView?.setImageResource(theme.getLauncherIconResId())
        logoCardView?.background = GradientDrawable().apply {
            cornerRadius = dpToPx(15).toFloat()
            setColor(toAndroidColor(theme.surfaceHex))
            setStroke(dpToPx(2), toAndroidColor(theme.primaryHex))
        }
        countBubbleView?.apply {
            text = "${currentApps.size}"
            setTextColor(toAndroidColor(theme.onPrimaryHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(toAndroidColor(theme.primaryHex))
                setStroke(dpToPx(2), toAndroidColor(theme.surfaceHex))
            }
        }

        val panel = drawerPanel ?: return
        panel.background = GradientDrawable().apply {
            cornerRadius = dpToPx(18).toFloat()
            setColor(withAlpha(theme.surfaceHex, 0.96f))
            setStroke(dpToPx(1), withAlpha(theme.primaryHex, 0.7f))
        }
        panel.removeAllViews()

        val headerTv = TextView(this).apply {
            text = currentTitle.uppercase()
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(toAndroidColor(theme.primaryHex))
            letterSpacing = 0.08f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpToPx(4), 0, dpToPx(4), dpToPx(8))
        }
        panel.addView(headerTv)

        val pm = packageManager
        currentApps.forEachIndexed { index, shortcut ->
            val resolvedLabel = shortcut.appName.ifBlank {
                try {
                    val info = pm.getApplicationInfo(shortcut.packageName, 0)
                    pm.getApplicationLabel(info).toString()
                } catch (_: Exception) {
                    shortcut.packageName.substringAfterLast('.')
                }
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpToPx(9), dpToPx(8), dpToPx(9), dpToPx(8))
                background = GradientDrawable().apply {
                    cornerRadius = dpToPx(11).toFloat()
                    setColor(toAndroidColor(theme.surfaceVariantHex))
                    setStroke(dpToPx(1), toAndroidColor(theme.borderHex))
                }
                setOnClickListener {
                    launchAppFromDrawer(shortcut.packageName, resolvedLabel)
                }
            }
            val rowLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index < currentApps.lastIndex) bottomMargin = dpToPx(6)
            }

            val iconView = ImageView(this).apply {
                val iconDrawable = try {
                    pm.getApplicationIcon(shortcut.packageName)
                } catch (_: Exception) {
                    null
                }
                if (iconDrawable != null) {
                    setImageDrawable(iconDrawable)
                } else {
                    setImageResource(android.R.drawable.sym_def_app_icon)
                }
            }
            val iconLp = LinearLayout.LayoutParams(dpToPx(26), dpToPx(26)).apply {
                marginEnd = dpToPx(9)
            }
            row.addView(iconView, iconLp)

            val labelTv = TextView(this).apply {
                text = resolvedLabel
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(toAndroidColor(theme.textPrimaryHex))
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            val labelLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            row.addView(labelTv, labelLp)

            panel.addView(row, rowLp)
        }

        updateExpandedVisibility()
    }

    private fun launchAppFromDrawer(packageName: String, label: String) {
        try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                startActivity(launchIntent)
                isExpanded = false
                updateExpandedVisibility()
            } else {
                Toast.makeText(this, "Could not launch $label", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error launching $packageName from AppDrawer", e)
            Toast.makeText(this, "Unable to open $label", Toast.LENGTH_SHORT).show()
        }
    }

    private fun parseAppsJson(json: String): List<QuickAppShortcut> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = mutableListOf<QuickAppShortcut>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { obj ->
                    val item = QuickAppShortcut.fromJsonObject(obj)
                    if (item.packageName.isNotBlank()) list.add(item)
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun removeOverlay() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        if (overlayView != null) {
            try {
                windowManager?.removeView(overlayView)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing AppDrawer overlayView", e)
            }
            overlayView = null
            rootContainer = null
            logoTriggerContainer = null
            logoCardView = null
            logoImageView = null
            countBubbleView = null
            drawerPanel = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        removeOverlay()
    }

    companion object {
        private const val TAG = "AppDrawerOverlay"
        private const val NOTIFICATION_ID = 2003
        private const val ACTION_SHOW_OR_UPDATE = "com.contextpulse.phase0.action.SHOW_APP_DRAWER"
        private const val ACTION_STOP = "com.contextpulse.phase0.action.STOP_APP_DRAWER"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_APPS_JSON = "extra_apps_json"

        fun startOrUpdate(context: Context, title: String, apps: List<QuickAppShortcut>) {
            val arr = JSONArray()
            apps.take(4).forEach { arr.put(it.toJsonObject()) }
            val intent = Intent(context, AppDrawerOverlayService::class.java).apply {
                action = ACTION_SHOW_OR_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_APPS_JSON, arr.toString())
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start AppDrawerOverlayService", e)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AppDrawerOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to stop AppDrawerOverlayService", e)
            }
        }
    }
}
