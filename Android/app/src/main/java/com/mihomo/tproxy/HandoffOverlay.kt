package com.mihomo.tproxy

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

/**
 * Displays a brief, non-interactive (touch pass-through, non-focusable) island-style
 * floating capsule near the top of any screen when a network handoff completes.
 *
 * Uses pure Android Views rather than Compose so it can attach in <2 ms from either
 * the background repository or a cold-woken BroadcastReceiver with zero Activity lifecycle.
 */
object HandoffOverlay {

    private const val ENTER_MS = 260L
    private const val EXIT_MS = 230L
    private const val HOLD_NORMAL_MS = 3200L
    private const val HOLD_CRITICAL_MS = 4200L

    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeWm: WindowManager? = null
    private var activeRoot: FrameLayout? = null
    private var activePill: LinearLayout? = null
    private var activeIcon: ImageView? = null
    private var activeIconBadge: FrameLayout? = null
    private var activeText: TextView? = null
    private var activeDot: View? = null
    private var activeOnFinished: (() -> Unit)? = null
    private var dismissRunnable: Runnable? = null

    fun canDraw(ctx: Context): Boolean =
        runCatching { Settings.canDrawOverlays(ctx.applicationContext) }.getOrDefault(false)

    /**
     * Shows or updates the floating capsule on the main thread.
     * Returns true if overlay permission is granted and display was scheduled.
     */
    fun show(
        ctx: Context,
        message: String,
        critical: Boolean = false,
        onFinished: (() -> Unit)? = null
    ): Boolean {
        val text = message.trim()
        if (text.isBlank()) return false
        val appCtx = ctx.applicationContext
        if (!canDraw(appCtx)) return false

        val displayBlock = Runnable {
            showOnMain(appCtx, text, critical, onFinished)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            displayBlock.run()
        } else {
            mainHandler.post(displayBlock)
        }
        return true
    }

    private fun showOnMain(
        appCtx: Context,
        message: String,
        critical: Boolean,
        onFinished: (() -> Unit)?
    ) {
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            onFinished?.invoke()
            return
        }

        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activeOnFinished?.invoke()
        activeOnFinished = onFinished

        val holdMs = if (critical) HOLD_CRITICAL_MS else HOLD_NORMAL_MS
        val existingRoot = activeRoot
        val existingPill = activePill
        if (existingRoot != null && existingPill != null && existingRoot.isAttachedToWindow) {
            applyStyle(appCtx, message, critical)
            existingPill.animate().cancel()
            existingPill.alpha = 1f
            existingPill.translationY = 0f
            existingPill.scaleX = 1f
            existingPill.scaleY = 1f
            scheduleDismiss(holdMs)
            return
        }

        removeActiveImmediate(invokeFinished = false)

        val d = appCtx.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d + 0.5f).toInt()
        val maxTextWidth = min(
            (appCtx.resources.displayMetrics.widthPixels - dp(112f)).coerceAtLeast(dp(160f)),
            dp(290f)
        )

        val root = FrameLayout(appCtx).apply {
            clipChildren = false
            clipToPadding = false
            // Small padding keeps drop shadow unclipped inside the overlay surface.
            setPadding(dp(12f), dp(6f), dp(12f), dp(14f))
        }

        val pill = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(14f), dp(8f))
            elevation = dp(10f).toFloat()
        }

        val iconBadge = FrameLayout(appCtx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24f), dp(24f))
        }
        val iconView = ImageView(appCtx).apply {
            setImageResource(R.drawable.ic_tile)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(14f), dp(14f), Gravity.CENTER)
        }
        iconBadge.addView(iconView)

        val label = TextView(appCtx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = maxTextWidth
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(8f)
            }
        }

        val statusDot = View(appCtx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
                marginStart = dp(8f)
            }
        }

        pill.addView(iconBadge)
        pill.addView(label)
        pill.addView(statusDot)
        root.addView(
            pill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        )

        activeWm = wm
        activeRoot = root
        activePill = pill
        activeIcon = iconView
        activeIconBadge = iconBadge
        activeText = label
        activeDot = statusDot
        applyStyle(appCtx, message, critical)

        val topInset = resolveTopOffsetPx(appCtx, d)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topInset
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            title = "TunClashHandoffCapsule"
        }

        val added = runCatching {
            wm.addView(root, lp)
            true
        }.getOrDefault(false)

        if (!added) {
            removeActiveImmediate(invokeFinished = true)
            return
        }

        pill.alpha = 0f
        pill.translationY = -dp(22f).toFloat()
        pill.scaleX = 0.92f
        pill.scaleY = 0.92f
        pill.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(ENTER_MS)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .start()

        scheduleDismiss(holdMs)
    }

    private fun applyStyle(appCtx: Context, message: String, critical: Boolean) {
        val d = appCtx.resources.displayMetrics.density
        val strokePx = (1f * d + 0.5f).toInt().coerceAtLeast(1)

        // Android 12+ clamps touch-passing TYPE_APPLICATION_OVERLAY windows to 0.8f alpha,
        // so keep the pill background opaque to avoid double-transparency washout over icons.
        val bgColor = if (critical) Color.parseColor("#FF381114") else Color.parseColor("#FF10161B")
        val borderColor = if (critical) Color.parseColor("#80FF7B72") else Color.parseColor("#47FFFFFF")
        val badgeColor = if (critical) Color.parseColor("#3DFF7B72") else Color.parseColor("#334FD8C4")
        val iconTint = if (critical) Color.parseColor("#FF8A80") else Color.parseColor("#5BE4CE")
        val textColor = if (critical) Color.parseColor("#FFF2F0") else Color.parseColor("#F5FBF9")
        val dotColor = if (critical) Color.parseColor("#FF6B6B") else Color.parseColor("#4ADE80")

        activePill?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * d
            setColor(bgColor)
            setStroke(strokePx, borderColor)
        }
        activeIconBadge?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(badgeColor)
        }
        activeIcon?.imageTintList = ColorStateList.valueOf(iconTint)
        activeText?.apply {
            text = message
            setTextColor(textColor)
        }
        activeDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
    }

    private fun scheduleDismiss(holdMs: Long) {
        val r = Runnable {
            val pill = activePill
            if (pill == null) {
                removeActiveImmediate(invokeFinished = true)
                return@Runnable
            }
            val d = pill.resources.displayMetrics.density
            pill.animate().cancel()
            pill.animate()
                .alpha(0f)
                .translationY(-18f * d)
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(EXIT_MS)
                .setInterpolator(AccelerateInterpolator(1.5f))
                .withEndAction { removeActiveImmediate(invokeFinished = true) }
                .start()
        }
        dismissRunnable = r
        mainHandler.postDelayed(r, holdMs)
    }

    private fun removeActiveImmediate(invokeFinished: Boolean) {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        val root = activeRoot
        val wm = activeWm
        activePill?.animate()?.cancel()
        if (root != null && wm != null) {
            runCatching { wm.removeViewImmediate(root) }
        }
        activeWm = null
        activeRoot = null
        activePill = null
        activeIcon = null
        activeIconBadge = null
        activeText = null
        activeDot = null
        val cb = activeOnFinished
        activeOnFinished = null
        if (invokeFinished) {
            runCatching { cb?.invoke() }
        }
    }

    private fun resolveTopOffsetPx(ctx: Context, density: Float): Int {
        val res = ctx.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar = if (id > 0) res.getDimensionPixelSize(id) else (36f * density).toInt()
        return statusBar + (4f * density).toInt()
    }
}
