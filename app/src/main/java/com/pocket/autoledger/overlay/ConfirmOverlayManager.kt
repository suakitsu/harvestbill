package com.pocket.autoledger.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.pocket.autoledger.classifier.ClassificationResult
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.parser.BillCandidate

/**
 * Pure WindowManager frosted-glass floating confirmation card.
 */
class ConfirmOverlayManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var currentView: View? = null
    private var activeTimer: CountDownTimer? = null

    fun show(
        candidate: BillCandidate,
        initialClassification: ClassificationResult,
        categories: List<CategoryEntity>,
        countdownSeconds: Int,
        onConfirm: (
            category: CategoryEntity,
            amountCents: Long,
            merchant: String,
            note: String,
            userChangedCategory: Boolean
        ) -> Unit,
        onIgnore: () -> Unit
    ) {
        if (!Settings.canDrawOverlays(context)) return

        mainHandler.post {
            dismissInternal()

            val selectedCatInitial = categories.firstOrNull { it.id == initialClassification.categoryId }
                ?: categories.firstOrNull()
                ?: return@post

            var selectedCategory = selectedCatInitial
            var userChangedCategory = false

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F5FFFFFF"))
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.parseColor("#DCE7F5"))
                }
                elevation = dp(12).toFloat()
            }

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val badgeView = TextView(context).apply {
                text = "${candidate.channel.shortLabel} · ${initialClassification.matchedTier.label}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.parseColor("#2563EB"))
                setPadding(dp(10), dp(3), dp(10), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E5F0FF"))
                    cornerRadius = dp(12).toFloat()
                }
            }

            val countdownLabel = TextView(context).apply {
                text = if (countdownSeconds > 0) "${countdownSeconds}s 后自动入账" else "等待确认"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            headerRow.addView(badgeView)
            headerRow.addView(countdownLabel)
            container.addView(headerRow)

            // Amount + Merchant row
            val infoRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(8))
            }

            val amountColor = when (candidate.type) {
                TransactionType.EXPENSE -> Color.parseColor("#0F172A")
                TransactionType.INCOME -> Color.parseColor("#10B981")
                TransactionType.TRANSFER -> Color.parseColor("#64748B")
            }

            val amountText = TextView(context).apply {
                text = MoneyFormat.centsToDisplay(candidate.amountCents, candidate.type)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(amountColor)
            }

            val merchantCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val merchantText = TextView(context).apply {
                text = candidate.merchant.ifBlank { candidate.channel.label }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                maxLines = 1
            }

            val subMethodText = TextView(context).apply {
                text = buildString {
                    append(candidate.type.label)
                    if (candidate.paymentMethod.isNotBlank()) {
                        append(" · ").append(candidate.paymentMethod)
                    }
                }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.parseColor("#64748B"))
            }

            merchantCol.addView(merchantText)
            merchantCol.addView(subMethodText)
            infoRow.addView(amountText)
            infoRow.addView(merchantCol)
            container.addView(infoRow)

            // Horizontal category chip selector
            val chipScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(2), 0, dp(8))
            }
            val chipRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val chipViews = mutableListOf<Pair<CategoryEntity, TextView>>()
            fun refreshChips() {
                chipViews.forEach { (cat, tv) ->
                    val isSelected = cat.id == selectedCategory.id
                    tv.setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#334155"))
                    tv.background = GradientDrawable().apply {
                        setColor(if (isSelected) Color.parseColor("#2563EB") else Color.parseColor("#F1F5F9"))
                        cornerRadius = dp(16).toFloat()
                    }
                }
            }

            fun pauseCountdown() {
                activeTimer?.cancel()
                activeTimer = null
                countdownLabel.text = "已暂停自动入账"
            }

            categories.forEach { cat ->
                val chip = TextView(context).apply {
                    text = cat.name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6) }
                    setOnClickListener {
                        pauseCountdown()
                        selectedCategory = cat
                        userChangedCategory = (cat.id != selectedCatInitial.id)
                        refreshChips()
                    }
                }
                chipViews += cat to chip
                chipRow.addView(chip)
            }
            refreshChips()
            chipScroll.addView(chipRow)
            container.addView(chipScroll)

            // Optional quick note input
            val noteInput = EditText(context).apply {
                hint = "点此补充备注（可选）"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#0F172A"))
                setHintTextColor(Color.parseColor("#94A3B8"))
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F8FAFC"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor("#E2E8F0"))
                }
                setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) pauseCountdown()
                }
            }
            container.addView(
                noteInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )

            // Countdown progress bar
            val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = if (countdownSeconds > 0) 100 else 0
                visibility = if (countdownSeconds > 0) View.VISIBLE else View.GONE
            }
            container.addView(
                progressBar,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)).apply {
                    bottomMargin = dp(10)
                }
            )

            // Action buttons
            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }

            val ignoreBtn = TextView(context).apply {
                text = "忽略"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(8), dp(18), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F1F5F9"))
                    cornerRadius = dp(12).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
                setOnClickListener {
                    dismissInternal()
                    onIgnore()
                }
            }

            val saveBtn = TextView(context).apply {
                text = "立即记账"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(8), dp(20), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2563EB"))
                    cornerRadius = dp(14).toFloat()
                }
                setOnClickListener {
                    val note = noteInput.text?.toString()?.trim().orEmpty()
                    dismissInternal()
                    onConfirm(
                        selectedCategory,
                        candidate.amountCents,
                        candidate.merchant,
                        note,
                        userChangedCategory
                    )
                }
            }

            actionRow.addView(ignoreBtn)
            actionRow.addView(saveBtn)
            container.addView(actionRow)

            // Pause countdown when user touches the card
            container.setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    pauseCountdown()
                }
                false
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(42)
                horizontalMargin = 0.04f
            }

            val wrapper = LinearLayout(context).apply {
                setPadding(dp(14), dp(4), dp(14), dp(4))
                addView(
                    container,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            runCatching {
                windowManager.addView(wrapper, params)
                currentView = wrapper

                if (countdownSeconds > 0) {
                    val totalMs = countdownSeconds * 1000L
                    activeTimer = object : CountDownTimer(totalMs, 100L) {
                        override fun onTick(millisUntilFinished: Long) {
                            val sec = ((millisUntilFinished + 900) / 1000).toInt()
                            countdownLabel.text = "${sec}s 后自动入账"
                            progressBar.progress = ((millisUntilFinished * 100) / totalMs).toInt()
                        }

                        override fun onFinish() {
                            val note = noteInput.text?.toString()?.trim().orEmpty()
                            dismissInternal()
                            onConfirm(
                                selectedCategory,
                                candidate.amountCents,
                                candidate.merchant,
                                note,
                                userChangedCategory
                            )
                        }
                    }.start()
                }
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        activeTimer?.cancel()
        activeTimer = null
        currentView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        currentView = null
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
