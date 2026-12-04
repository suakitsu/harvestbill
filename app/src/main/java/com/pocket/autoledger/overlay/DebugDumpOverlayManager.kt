package com.pocket.autoledger.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pocket.autoledger.service.AutoLedgerAccessibilityService
import kotlin.math.abs

/**
 * Draggable frosted floating capsule with two instant actions:
 * - "识屏" (Tap): Triggers offline ML Kit OCR on ANY payment screen (mini-program/bank/parking/etc.)
 * - "抓节点" (Tap): Dumps raw Accessibility nodes to logs for rule debugging
 */
class DebugDumpOverlayManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: View? = null

    fun setVisible(visible: Boolean) {
        mainHandler.post {
            if (visible) showInternal() else hideInternal()
        }
    }

    private fun showInternal() {
        if (rootView != null || !Settings.canDrawOverlays(context)) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(260)
        }

        val capsule = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60F172A"))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.parseColor("#66FFFFFF"))
            }
            elevation = dp(8).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                isForceDarkAllowed = false
            }
        }

        fun makeDragHandler(onClick: () -> Unit): View.OnTouchListener {
            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var isDrag = false
            return View.OnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDrag = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 8 || abs(dy) > 8) isDrag = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        runCatching { windowManager.updateViewLayout(capsule, params) }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDrag) onClick()
                        true
                    }
                    else -> false
                }
            }
        }

        val ocrBtn = TextView(context).apply {
            text = "OCR识屏"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = dp(18).toFloat()
            }
            setOnTouchListener(makeDragHandler {
                val ok = AutoLedgerAccessibilityService.requestManualOcrCapture()
                val msg = if (ok) "正在离线 OCR 识别当前屏幕…" else "请先开启无障碍服务"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            })
        }

        val dumpBtn = TextView(context).apply {
            text = "抓节点"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(9), dp(6), dp(10), dp(6))
            setOnTouchListener(makeDragHandler {
                val ok = AutoLedgerAccessibilityService.requestDebugNodeDump()
                val msg = if (ok) "已抓取节点到识别日志" else "请先开启无障碍服务"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            })
        }

        capsule.addView(ocrBtn)
        capsule.addView(dumpBtn)

        runCatching {
            windowManager.addView(capsule, params)
            rootView = capsule
        }
    }

    private fun hideInternal() {
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
