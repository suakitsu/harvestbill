package com.pocket.autoledger.overlay

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.pocket.autoledger.classifier.ClassificationResult
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.parser.BillCandidate
import com.pocket.autoledger.parser.BillDeduplicator
import kotlin.math.abs

/**
 * Hardware-accelerated frosted-glass top floating confirmation card.
 *
 * Smoothness design (60/120Hz Xiaomi HyperOS):
 * - Starts with FLAG_NOT_FOCUSABLE + FLAG_HARDWARE_ACCELERATED so opening never steals
 *   window focus or triggers an IME relayout hiccup over WeChat/Alipay.
 * - Promotes to focusable seamlessly on first tap of Amount / Merchant / Note EditText.
 * - Uses GPU-accelerated ViewPropertyAnimator (withLayer) for fluid spring-out entrance & exit.
 * - Uses 60/120fps RenderThread ObjectAnimator(SCALE_X) for the countdown bar (no 10fps ProgressBar jitter).
 * - Supports 1:1 interactive swipe-up-to-dismiss with velocity tracking.
 */
class ConfirmOverlayManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val inputMethodManager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    private val enterInterpolator = PathInterpolator(0.20f, 0.96f, 0.25f, 1.0f)
    private val exitInterpolator = PathInterpolator(0.40f, 0.0f, 1.0f, 1.0f)

    private class OverlayRequest(
        val candidate: BillCandidate,
        val initialClassification: ClassificationResult,
        val allCategories: List<CategoryEntity>,
        val countdownSeconds: Int,
        val onConfirm: (
            type: TransactionType,
            category: CategoryEntity,
            amountCents: Long,
            merchant: String,
            note: String,
            userChangedCategory: Boolean
        ) -> Unit,
        val onIgnore: () -> Unit
    ) {
        val committed = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private val pendingLock = Any()
    private var activeRequest: OverlayRequest? = null
    private val pendingQueue = ArrayDeque<OverlayRequest>()

    private var currentWrapper: View? = null
    private var currentContainer: View? = null
    private var currentBadgeUpdater: ((queuedCount: Int) -> Unit)? = null
    private var progressAnimator: ObjectAnimator? = null
    private var countdownTickRunnable: Runnable? = null
    private var countdownDeadlineRunnable: Runnable? = null
    private var dismissFallbackRunnable: Runnable? = null

    @Volatile
    private var isDismissing: Boolean = false

    @Volatile
    private var activeFingerprint: String? = null

    fun isShowingFingerprint(fingerprint: String): Boolean {
        return synchronized(pendingLock) {
            (activeRequest?.candidate?.fingerprint == fingerprint && !isDismissing) ||
                pendingQueue.any { it.candidate.fingerprint == fingerprint }
        }
    }

    /**
     * Checks whether an identical/compatible bill is currently displayed OR waiting in the FIFO queue,
     * while allowing distinct merchants/order IDs with the same amount & channel to enqueue cleanly.
     */
    fun hasPendingMatch(candidate: BillCandidate): Boolean = synchronized(pendingLock) {
        hasPendingMatchLocked(candidate)
    }

    private fun hasPendingMatchLocked(candidate: BillCandidate): Boolean {
        val active = activeRequest
        if (active != null && !isDismissing && isSamePendingBill(active.candidate, candidate)) {
            return true
        }
        return pendingQueue.any { isSamePendingBill(it.candidate, candidate) }
    }

    private fun isSamePendingBill(existing: BillCandidate, incoming: BillCandidate): Boolean {
        val sameExplicitOrder = BillDeduplicator.hasSameExplicitOrder(existing.rawSummary, incoming.rawSummary)
        if (!sameExplicitOrder && kotlin.math.abs(existing.timestamp - incoming.timestamp) > 120_000L) {
            return false
        }
        return BillDeduplicator.isLikelySameBill(
            existingChannel = existing.channel,
            existingType = existing.type,
            existingAmountCents = existing.amountCents,
            existingMerchant = existing.merchant,
            existingRawSummary = existing.rawSummary,
            incoming = incoming
        )
    }

    fun show(
        candidate: BillCandidate,
        initialClassification: ClassificationResult,
        allCategories: List<CategoryEntity>,
        countdownSeconds: Int,
        onConfirm: (
            type: TransactionType,
            category: CategoryEntity,
            amountCents: Long,
            merchant: String,
            note: String,
            userChangedCategory: Boolean
        ) -> Unit,
        onIgnore: () -> Unit
    ) {
        val request = OverlayRequest(
            candidate = candidate,
            initialClassification = initialClassification,
            allCategories = allCategories.toList(),
            countdownSeconds = countdownSeconds,
            onConfirm = onConfirm,
            onIgnore = onIgnore
        )

        if (!Settings.canDrawOverlays(context)) {
            fallbackAutoConfirm(request)
            return
        }

        val autoConfirmOverflow: Boolean
        val accepted = synchronized(pendingLock) {
            if (hasPendingMatchLocked(candidate)) {
                autoConfirmOverflow = false
                false
            } else if (pendingQueue.size >= MAX_PENDING_QUEUE) {
                // Only auto-confirm overflow when countdown auto-confirm is enabled; never bypass manual confirmation (countdownSeconds == 0)
                if (countdownSeconds > 0) {
                    autoConfirmOverflow = true
                    false
                } else if (pendingQueue.size < MAX_MANUAL_PENDING_QUEUE) {
                    autoConfirmOverflow = false
                    pendingQueue.addLast(request)
                    true
                } else {
                    autoConfirmOverflow = false
                    false
                }
            } else {
                autoConfirmOverflow = false
                pendingQueue.addLast(request)
                true
            }
        }
        if (autoConfirmOverflow) {
            fallbackAutoConfirm(request)
            return
        }
        if (!accepted) return

        scheduleDrainOnMain()
    }

    private fun scheduleDrainOnMain() {
        mainHandler.removeCallbacks(drainRunnable)
        mainHandler.post(drainRunnable)
    }

    private val drainRunnable = Runnable { drainQueueOnMain() }

    private fun drainQueueOnMain() {
        while (true) {
            val queuedCount = synchronized(pendingLock) { pendingQueue.size }
            if (currentWrapper != null || isDismissing) {
                // Never preempt/drop an unconfirmed active card; notify the user that another bill is queued
                currentBadgeUpdater?.invoke(queuedCount)
                return
            }
            val next = synchronized(pendingLock) {
                if (pendingQueue.isEmpty()) {
                    activeRequest = null
                    null
                } else {
                    pendingQueue.removeFirst().also { activeRequest = it }
                }
            } ?: return

            // Iterative loop: if presentRequestOnMain fails immediately (no permission/empty categories/addView error),
            // it returns false after fallback and we seamlessly advance to the next item without recursion!
            if (presentRequestOnMain(next)) {
                return
            }
        }
    }

    private fun notifyNotSaved() {
        mainHandler.post {
            android.widget.Toast.makeText(
                context.applicationContext,
                "确认窗不可用，本笔账单未入账，请手动记账",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun fallbackAutoConfirm(req: OverlayRequest) {
        if (!req.committed.compareAndSet(false, true)) return
        if (req.countdownSeconds <= 0) {
            notifyNotSaved()
            return
        }
        val cats = req.allCategories.filter { it.type == req.candidate.type.name }
        val fallbackCat = cats.firstOrNull { it.id == req.initialClassification.categoryId }
            ?: cats.lastOrNull()
            ?: run {
                notifyNotSaved()
                return
            }
        req.onConfirm(
            req.candidate.type,
            fallbackCat,
            req.candidate.amountCents,
            req.candidate.merchant.ifBlank { req.candidate.channel.label },
            "",
            false
        )
    }

    /**
     * Returns true if the overlay card was successfully added and is now active on screen;
     * returns false if it fell back immediately so [drainQueueOnMain] can iteratively advance.
     */
    private fun presentRequestOnMain(request: OverlayRequest): Boolean {
        val candidate = request.candidate
        val initialClassification = request.initialClassification
        val allCategories = request.allCategories
        val countdownSeconds = request.countdownSeconds
        val onConfirm = request.onConfirm
        val onIgnore = request.onIgnore

        if (!Settings.canDrawOverlays(context)) {
            synchronized(pendingLock) {
                if (activeRequest === request) activeRequest = null
            }
            fallbackAutoConfirm(request)
            return false
        }

        run {
            var selectedType = candidate.type
            fun categoriesFor(type: TransactionType): List<CategoryEntity> {
                return allCategories.filter { it.type == type.name }
            }

            val initialCats = categoriesFor(selectedType)
            val selectedCatInitial = initialCats.firstOrNull { it.id == initialClassification.categoryId }
                ?: initialCats.firstOrNull()
                ?: run {
                    synchronized(pendingLock) {
                        if (activeRequest === request) activeRequest = null
                    }
                    notifyNotSaved()
                    return false
                }

            var selectedCategory = selectedCatInitial
            var userChangedCategory = false
            var isFocusableEnabled = false
            var countdownPaused = false
            var touchSuspended = false
            var activeDeadlineUptime = 0L
            var remainingMsOnTouch = 0L
            val actionCommitted = request.committed

            // Responsive overlay width (live WindowMetrics on API 30+ foldables/tablets, capped at 460dp centered)
            val screenWidthPx = resolveCurrentDisplayWidthPx()
            val overlayWidth = minOf(screenWidthPx, dp(460))
            val statusBarHeightPx = resolveStatusBarHeightPx()

            val params = WindowManager.LayoutParams(
                overlayWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_SECURE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = statusBarHeightPx + dp(6)
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            }

            var onRootDown: (() -> Unit)? = null
            val wrapper = object : FrameLayout(context) {
                override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
                        currentWrapper === this && !isDismissing && !actionCommitted.get()
                    ) {
                        onRootDown?.invoke()
                    }
                    return super.dispatchTouchEvent(ev)
                }
            }.apply {
                clipToPadding = false
                clipChildren = false
                setPadding(dp(14), dp(8), dp(14), dp(20))
            }

            fun ensureFocusableAndShowIme(target: EditText) {
                if (!isFocusableEnabled && currentWrapper === wrapper) {
                    isFocusableEnabled = true
                    params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    runCatching { windowManager.updateViewLayout(wrapper, params) }
                }
                target.post {
                    target.requestFocus()
                    target.setSelection(target.text?.length ?: 0)
                    inputMethodManager?.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)
                }
            }

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FCFFFFFF"))
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.parseColor("#DCE7F5"))
                }
                elevation = dp(12).toFloat()
            }

            // 1. Header row: Channel badge + countdown label
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val baseBadgeText = "${candidate.channel.shortLabel} · ${initialClassification.matchedTier.label}"
            val badgeView = TextView(context).apply {
                val initialQueued = synchronized(pendingLock) { pendingQueue.size }
                text = if (initialQueued > 0) "$baseBadgeText · 队列 +$initialQueued" else baseBadgeText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.parseColor("#2563EB"))
                setPadding(dp(10), dp(3), dp(10), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E5F0FF"))
                    cornerRadius = dp(12).toFloat()
                }
            }
            val badgeUpdater: (Int) -> Unit = { queued ->
                badgeView.text = if (queued > 0) "$baseBadgeText · 队列 +$queued" else baseBadgeText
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

            // Smooth GPU progress track & fill (animated via SCALE_X on RenderThread)
            val progressFill = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2563EB"))
                    cornerRadius = dp(2).toFloat()
                }
                pivotX = 0f
            }
            val progressTrack = FrameLayout(context).apply {
                visibility = if (countdownSeconds > 0) View.VISIBLE else View.GONE
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E2E8F0"))
                    cornerRadius = dp(2).toFloat()
                }
                addView(
                    progressFill,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            fun pauseCountdown() {
                if (countdownSeconds <= 0 || countdownPaused) return
                countdownPaused = true
                touchSuspended = false
                cancelTimers()
                countdownLabel.text = "已暂停自动入账"
                progressFill.animate().alpha(0.35f).setDuration(150L).start()
            }
            onRootDown = { pauseCountdown() }
            // 2. Silky Gliding Segmented Type Switcher (支出 / 收入 / 其他)
            fun colorForType(t: TransactionType): Int = when (t) {
                TransactionType.INCOME -> Color.parseColor("#059669")
                TransactionType.TRANSFER -> Color.parseColor("#475569")
                TransactionType.EXPENSE -> Color.parseColor("#2563EB")
            }

            var currentIndicatorColor = colorForType(selectedType)
            val indicatorDrawable = GradientDrawable().apply {
                setColor(currentIndicatorColor)
                cornerRadius = dp(14).toFloat()
            }
            val typeIndicator = View(context).apply {
                background = indicatorDrawable
                // Must stay at elevation = 0f so it never draws above typeRow's white text labels!
                elevation = 0f
            }
            val typeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                elevation = dp(1).toFloat()
            }
            val typeSegmentFrame = FrameLayout(context).apply {
                setPadding(dp(3), dp(3), dp(3), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F1F5F9"))
                    cornerRadius = dp(17).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(34)
                ).apply { topMargin = dp(10) }
                addView(
                    typeIndicator,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                addView(
                    typeRow,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            val signPrefix = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTypeface(null, Typeface.BOLD)
            }

            fun makeEditableFieldBg(): GradientDrawable = GradientDrawable().apply {
                setColor(Color.parseColor("#F8FAFC"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }

            val amountInput = EditText(context).apply {
                setText(MoneyFormat.centsToYuanString(candidate.amountCents))
                hint = "0.00"
                setHintTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                setTypeface(null, Typeface.BOLD)
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                isSingleLine = true
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = makeEditableFieldBg()
                setOnTouchListener { v, ev ->
                    if (ev.action == MotionEvent.ACTION_UP) {
                        pauseCountdown()
                        ensureFocusableAndShowIme(v as EditText)
                    }
                    false
                }
            }

            val merchantInput = EditText(context).apply {
                setText(candidate.merchant.ifBlank { candidate.channel.label })
                hint = "商户名称"
                setHintTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = makeEditableFieldBg()
                setOnTouchListener { v, ev ->
                    if (ev.action == MotionEvent.ACTION_UP) {
                        pauseCountdown()
                        ensureFocusableAndShowIme(v as EditText)
                    }
                    false
                }
            }

            val chipRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            fun refreshAmountStyle() {
                val color = when (selectedType) {
                    TransactionType.EXPENSE -> Color.parseColor("#0F172A")
                    TransactionType.INCOME -> Color.parseColor("#059669")
                    TransactionType.TRANSFER -> Color.parseColor("#475569")
                }
                signPrefix.text = when (selectedType) {
                    TransactionType.EXPENSE -> "-¥"
                    TransactionType.INCOME -> "+¥"
                    TransactionType.TRANSFER -> "¥"
                }
                signPrefix.setTextColor(color)
                amountInput.setTextColor(color)
            }

            fun rebuildCategoryChips(animate: Boolean) {
                chipRow.removeAllViews()
                val cats = categoriesFor(selectedType)
                if (cats.none { it.id == selectedCategory.id }) {
                    selectedCategory = cats.firstOrNull() ?: return
                }
                val chipBindings = mutableListOf<Pair<CategoryEntity, TextView>>()
                fun highlight() {
                    val activeColor = colorForType(selectedType)
                    chipBindings.forEach { (cat, tv) ->
                        val isSelected = cat.id == selectedCategory.id
                        // Assign a fresh explicit drawable + high-contrast ink color so HWUI / HyperOS
                        // never keeps a stale light background behind white selected text.
                        tv.background = GradientDrawable().apply {
                            cornerRadius = dp(16).toFloat()
                            if (isSelected) {
                                setColor(activeColor)
                            } else {
                                setColor(Color.parseColor("#F1F5F9"))
                                setStroke(dp(1), Color.parseColor("#CBD5E1"))
                            }
                        }
                        tv.setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#1E293B"))
                        tv.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                        tv.invalidate()
                    }
                }
                cats.forEach { cat ->
                    val chip = TextView(context).apply {
                        text = cat.name
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            isForceDarkAllowed = false
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { rightMargin = dp(6) }
                        setOnClickListener {
                            pauseCountdown()
                            selectedCategory = cat
                            userChangedCategory = true
                            highlight()
                        }
                    }
                    chipBindings += cat to chip
                    chipRow.addView(chip)
                }
                highlight()
                if (animate) {
                    chipRow.alpha = 0.35f
                    chipRow.animate().alpha(1f).setDuration(150L).start()
                }
            }

            val typeBindings = mutableListOf<Pair<TransactionType, TextView>>()
            fun refreshTypeTabs(animate: Boolean) {
                val activeIndex = TransactionType.entries.indexOf(selectedType).coerceAtLeast(0)
                val targetColor = colorForType(selectedType)

                typeBindings.forEach { (t, tv) ->
                    val active = t == selectedType
                    tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#64748B"))
                    tv.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                }

                fun positionIndicator() {
                    val innerWidth = typeSegmentFrame.width - typeSegmentFrame.paddingLeft - typeSegmentFrame.paddingRight
                    if (innerWidth <= 0) return
                    val slotWidth = innerWidth / TransactionType.entries.size
                    if (typeIndicator.layoutParams.width != slotWidth) {
                        typeIndicator.layoutParams = typeIndicator.layoutParams.apply { width = slotWidth }
                    }
                    val targetX = (slotWidth * activeIndex).toFloat()
                    if (animate) {
                        typeIndicator.animate()
                            .translationX(targetX)
                            .setDuration(220L)
                            .setInterpolator(enterInterpolator)
                            .start()
                        if (currentIndicatorColor != targetColor) {
                            ValueAnimator.ofArgb(currentIndicatorColor, targetColor).apply {
                                duration = 220L
                                addUpdateListener { indicatorDrawable.setColor(it.animatedValue as Int) }
                                start()
                            }
                            currentIndicatorColor = targetColor
                        }
                    } else {
                        typeIndicator.translationX = targetX
                        indicatorDrawable.setColor(targetColor)
                        currentIndicatorColor = targetColor
                    }
                }

                if (typeSegmentFrame.width > 0) {
                    positionIndicator()
                } else {
                    typeSegmentFrame.post { positionIndicator() }
                }
            }

            TransactionType.entries.forEach { t ->
                val tab = TextView(context).apply {
                    text = t.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1f
                    )
                    isEnabled = categoriesFor(t).isNotEmpty()
                    alpha = if (isEnabled) 1f else 0.4f
                    setOnClickListener {
                        if (categoriesFor(t).isEmpty()) return@setOnClickListener
                        pauseCountdown()
                        if (selectedType != t) {
                            selectedType = t
                            userChangedCategory = true
                            refreshTypeTabs(animate = true)
                            refreshAmountStyle()
                            rebuildCategoryChips(animate = true)
                        }
                    }
                }
                typeBindings += t to tab
                typeRow.addView(tab)
            }
            refreshTypeTabs(animate = false)
            refreshAmountStyle()
            container.addView(typeSegmentFrame)

            // 3. Editable Amount + Editable Merchant Row
            val editRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(8))
            }

            val amountBox = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(8)
                }
            }
            amountBox.addView(signPrefix)
            amountBox.addView(
                amountInput,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(4)
                }
            )

            editRow.addView(amountBox)
            editRow.addView(
                merchantInput,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f)
            )
            container.addView(editRow)

            // 4. Horizontal category chip selector
            val chipScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                setPadding(0, dp(2), 0, dp(8))
            }
            rebuildCategoryChips(animate = false)
            chipScroll.addView(chipRow)
            container.addView(chipScroll)

            // 5. Optional quick note input
            val noteInput = EditText(context).apply {
                hint = "点此补充备注（可选）"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#0F172A"))
                setHintTextColor(Color.parseColor("#94A3B8"))
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = makeEditableFieldBg()
                setOnTouchListener { v, ev ->
                    if (ev.action == MotionEvent.ACTION_UP) {
                        pauseCountdown()
                        ensureFocusableAndShowIme(v as EditText)
                    }
                    false
                }
            }
            container.addView(
                noteInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )

            // 6. Smooth GPU countdown bar
            container.addView(
                progressTrack,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3)).apply {
                    bottomMargin = dp(10)
                }
            )

            fun commitConfirm(fromCountdown: Boolean = false) {
                if (actionCommitted.get() || isDismissing || activeRequest !== request || currentWrapper !== wrapper) return
                val rawAmt = amountInput.text?.toString().orEmpty()
                val parsedCents = MoneyFormat.parseYuanToCents(rawAmt)
                if (parsedCents == null || parsedCents <= 0L) {
                    if (fromCountdown) {
                        // Countdown auto-confirm uses original candidate amount if user hasn't touched input
                    } else {
                        countdownPaused = true
                        cancelTimers()
                        amountInput.error = "请输入有效金额"
                        return
                    }
                }
                val finalCents = parsedCents?.takeIf { it > 0L } ?: candidate.amountCents
                if (!actionCommitted.compareAndSet(false, true)) return
                val finalMerchant = merchantInput.text?.toString()?.trim().orEmpty()
                    .ifBlank { candidate.merchant.ifBlank { candidate.channel.label } }
                val note = noteInput.text?.toString()?.trim().orEmpty()
                // Submit persistence immediately BEFORE cosmetic exit animation so slow/cancelled animations can never delay or lose a bill!
                try {
                    onConfirm(
                        selectedType,
                        selectedCategory,
                        finalCents,
                        finalMerchant,
                        note,
                        userChangedCategory
                    )
                } finally {
                    dismissAnimated(request)
                }
            }

            fun commitIgnore() {
                if (actionCommitted.get() || isDismissing || activeRequest !== request || currentWrapper !== wrapper) return
                if (!actionCommitted.compareAndSet(false, true)) return
                try {
                    onIgnore()
                } finally {
                    dismissAnimated(request)
                }
            }

            fun startOrResumeCountdown(durationMs: Long) {
                if (durationMs <= 0L || countdownPaused || isDismissing || actionCommitted.get() || currentWrapper !== wrapper) return
                cancelTimers()
                val totalMs = (countdownSeconds * 1000L).coerceAtLeast(1L)
                val startScale = (durationMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                val deadlineUptime = SystemClock.uptimeMillis() + durationMs
                activeDeadlineUptime = deadlineUptime

                progressFill.post {
                    if (currentWrapper !== wrapper || countdownPaused || touchSuspended || isDismissing || actionCommitted.get()) return@post
                    progressFill.pivotX = 0f
                    progressFill.scaleX = startScale
                    progressAnimator = ObjectAnimator.ofFloat(progressFill, View.SCALE_X, startScale, 0f).apply {
                        duration = durationMs
                        interpolator = LinearInterpolator()
                        start()
                    }
                }

                // Absolute uptime deadline guarantees exact expiration even under busy Main thread or Robolectric looper jumps
                val deadlineCommit = Runnable {
                    if (!countdownPaused && !touchSuspended && !isDismissing && !actionCommitted.get() && currentWrapper === wrapper) {
                        commitConfirm(fromCountdown = true)
                    }
                }
                countdownDeadlineRunnable = deadlineCommit
                mainHandler.postAtTime(deadlineCommit, deadlineUptime)

                val tick = object : Runnable {
                    override fun run() {
                        if (countdownPaused || touchSuspended || isDismissing || actionCommitted.get() || currentWrapper !== wrapper) return
                        val remainingMs = deadlineUptime - SystemClock.uptimeMillis()
                        if (remainingMs <= 0L) {
                            commitConfirm(fromCountdown = true)
                        } else {
                            val sec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                            countdownLabel.text = "${sec}s 后自动入账"
                            mainHandler.postDelayed(this, minOf(1000L, remainingMs))
                        }
                    }
                }
                countdownTickRunnable = tick
                val initialSec = ((durationMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                countdownLabel.text = "${initialSec}s 后自动入账"
                mainHandler.postDelayed(tick, minOf(1000L, durationMs))
            }

            fun suspendCountdownForTouch() {
                if (countdownSeconds <= 0 || countdownPaused || touchSuspended || actionCommitted.get()) return
                touchSuspended = true
                remainingMsOnTouch = (activeDeadlineUptime - SystemClock.uptimeMillis()).coerceAtLeast(800L)
                cancelTimers()
            }

            fun resumeCountdownAfterTouch() {
                if (!touchSuspended || countdownPaused || actionCommitted.get() || isDismissing || currentWrapper !== wrapper) return
                touchSuspended = false
                startOrResumeCountdown(remainingMsOnTouch)
            }

            // 7. Action buttons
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
                setOnTouchListener { _, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> suspendCountdownForTouch()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resumeCountdownAfterTouch()
                    }
                    false
                }
                setOnClickListener { commitIgnore() }
            }

            val saveBtn = TextView(context).apply {
                text = "立即记账"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(22), dp(8), dp(22), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2563EB"))
                    cornerRadius = dp(14).toFloat()
                }
                setOnTouchListener { _, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> suspendCountdownForTouch()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resumeCountdownAfterTouch()
                    }
                    false
                }
                setOnClickListener { commitConfirm(fromCountdown = false) }
            }

            actionRow.addView(ignoreBtn)
            actionRow.addView(saveBtn)
            container.addView(actionRow)

            // 8. Subtle bottom drag grabber pill (signals swipe-up to dismiss)
            val grabber = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CBD5E1"))
                    cornerRadius = dp(2).toFloat()
                }
            }
            val grabberHolder = FrameLayout(context).apply {
                isClickable = true
                setPadding(0, dp(10), 0, dp(4))
                addView(
                    grabber,
                    FrameLayout.LayoutParams(dp(34), dp(3), Gravity.CENTER)
                )
            }
            container.addView(grabberHolder)

            // Interactive 1:1 swipe-up-to-dismiss gesture (dedicated grabber owns DOWN->MOVE->UP/CANCEL reliably)
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
            var downY = 0f
            var isDraggingUp = false
            var velocityTracker: VelocityTracker? = null

            fun createSwipeListener(consumeDown: Boolean): View.OnTouchListener = View.OnTouchListener { _, event ->
                if (isDismissing || actionCommitted.get()) return@OnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!consumeDown) return@OnTouchListener false
                        downY = event.rawY
                        isDraggingUp = false
                        velocityTracker?.recycle()
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                        suspendCountdownForTouch()
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        velocityTracker?.addMovement(event)
                        val dy = event.rawY - downY
                        if (!isDraggingUp && dy < -touchSlop) {
                            isDraggingUp = true
                            container.animate().cancel()
                        }
                        if (isDraggingUp) {
                            val clamped = dy.coerceAtMost(0f)
                            container.translationY = clamped
                            container.alpha = (1f + clamped / dp(160)).coerceIn(0.45f, 1f)
                            true
                        } else {
                            consumeDown
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                        val vt = velocityTracker
                        vt?.addMovement(event)
                        vt?.computeCurrentVelocity(1000)
                        val vy = vt?.yVelocity ?: 0f
                        vt?.recycle()
                        velocityTracker = null

                        if (isDraggingUp) {
                            isDraggingUp = false
                            val moved = container.translationY
                            if (!isCancel && (moved < -dp(42) || vy < -850f)) {
                                commitIgnore()
                            } else {
                                container.animate()
                                    .translationY(0f)
                                    .alpha(1f)
                                    .setDuration(200L)
                                    .setInterpolator(enterInterpolator)
                                    .start()
                                resumeCountdownAfterTouch()
                            }
                            true
                        } else {
                            resumeCountdownAfterTouch()
                            consumeDown
                        }
                    }
                    else -> false
                }
            }

            wrapper.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    velocityTracker?.recycle()
                    velocityTracker = null
                        onRootDown = null
                        // 主动退场由 finishRemoval 负责；旧窗口迟到的 detach 不碰新窗口。
                        if (currentWrapper !== wrapper || isDismissing) return
                        val wasPending = request.committed.compareAndSet(false, true)
                        cancelTimers()
                        currentWrapper = null
                        currentContainer = null
                        currentBadgeUpdater = null
                        activeFingerprint = null
                        synchronized(pendingLock) {
                            if (activeRequest === request) activeRequest = null
                        }
                        scheduleDrainOnMain()
                        if (wasPending) notifyNotSaved()
                    }
            })

            grabberHolder.setOnTouchListener(createSwipeListener(consumeDown = true))
            headerRow.isClickable = true
            headerRow.setOnTouchListener(createSwipeListener(consumeDown = true))

            wrapper.addView(
                container,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
            // Prevent Xiaomi HyperOS / Android Force Dark from inverting overlay card/chip colors
            disableForceDarkRecursively(wrapper)

            // Prepare off-screen initial transform for smooth slide-in entrance
            container.translationY = -dp(92).toFloat()
            container.alpha = 0f
            container.scaleX = 0.96f
            container.scaleY = 0.96f

            val added = runCatching {
                windowManager.addView(wrapper, params)
                true
            }.getOrDefault(false)

            if (!added) {
                // If WindowManager.addView failed (e.g. OEM denied overlay mid-flight), never drop the bill silently!
                synchronized(pendingLock) {
                    if (activeRequest === request) activeRequest = null
                }
                fallbackAutoConfirm(request)
                return false
            }

            currentWrapper = wrapper
            currentContainer = container
            currentBadgeUpdater = badgeUpdater
            activeFingerprint = candidate.fingerprint
            isDismissing = false

            // Start fluid RenderThread entrance animation on first frame (guarded against committed/dismissing state)
            container.post {
                if (currentWrapper !== wrapper || isDismissing || actionCommitted.get()) return@post
                container.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(290L)
                    .setInterpolator(enterInterpolator)
                    .withLayer()
                    .start()
            }

            if (countdownSeconds > 0) {
                startOrResumeCountdown(countdownSeconds * 1000L)
            }
            return true
        }
    }

    fun dismiss() {
        val target = synchronized(pendingLock) { activeRequest } ?: return
        mainHandler.post { dismissAnimated(target) }
    }

    private fun cancelTimers() {
        countdownTickRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownTickRunnable = null
        countdownDeadlineRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownDeadlineRunnable = null
        progressAnimator?.cancel()
        progressAnimator = null
    }

    private fun dismissAnimated(request: OverlayRequest?) {
        if (request != null) {
            val isCurrent = synchronized(pendingLock) { activeRequest === request }
            if (!isCurrent) return
        }
        cancelTimers()
        val wrapper = currentWrapper
        val container = currentContainer
        if (wrapper == null || container == null) {
            activeFingerprint = null
            currentBadgeUpdater = null
            isDismissing = false
            synchronized(pendingLock) {
                if (request == null || activeRequest === request) activeRequest = null
            }
            scheduleDrainOnMain()
            return
        }
        if (isDismissing) return
        isDismissing = true
        activeFingerprint = null
        currentBadgeUpdater = null

        var finalized = false
        fun finishRemoval() {
            if (finalized) return
            finalized = true
            dismissFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
            dismissFallbackRunnable = null
            if (currentWrapper === wrapper) {
                runCatching { windowManager.removeView(wrapper) }
                currentWrapper = null
                currentContainer = null
                isDismissing = false
            }
            synchronized(pendingLock) {
                if (request == null || activeRequest === request) activeRequest = null
            }
            scheduleDrainOnMain()
        }

        // Register unscaled 220ms fallback BEFORE touching IME or animations so no exception can ever stall the queue
        val fallback = Runnable { finishRemoval() }
        dismissFallbackRunnable = fallback
        mainHandler.postDelayed(fallback, 220L)

        runCatching { inputMethodManager?.hideSoftInputFromWindow(wrapper.windowToken, 0) }

        container.animate().cancel()
        container.animate()
            .translationY(-dp(76).toFloat())
            .alpha(0f)
            .scaleX(0.97f)
            .scaleY(0.97f)
            .setDuration(190L)
            .setInterpolator(exitInterpolator)
            .withLayer()
            .withEndAction { finishRemoval() }
            .start()
    }

    private fun disableForceDarkRecursively(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            view.isForceDarkAllowed = false
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                disableForceDarkRecursively(view.getChildAt(i))
            }
        }
    }

    private fun resolveCurrentDisplayWidthPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val w = windowManager.currentWindowMetrics.bounds.width()
                if (w > 0) return w
            }
        }
        return context.resources.displayMetrics.widthPixels
    }

    private fun resolveStatusBarHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val insets = windowManager.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                    )
                if (insets.top > 0) return insets.top
            }
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(32)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    companion object {
        private const val MAX_PENDING_QUEUE = 64
        private const val MAX_MANUAL_PENDING_QUEUE = 256
    }
}
