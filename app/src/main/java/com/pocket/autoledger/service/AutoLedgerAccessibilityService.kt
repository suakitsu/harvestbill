package com.pocket.autoledger.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.CaptureStatus
import com.pocket.autoledger.data.prefs.AppSettings
import com.pocket.autoledger.ocr.UniversalOcrBillParser
import com.pocket.autoledger.parser.AlipayScreenParser
import com.pocket.autoledger.parser.DynamicRuleEngine
import com.pocket.autoledger.parser.EcommerceScreenParser
import com.pocket.autoledger.parser.QQScreenParser
import com.pocket.autoledger.parser.WeChatScreenParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Low-power, event-throttled AccessibilityService.
 *
 * Battery & thermal safeguards:
 * 1. Caches AppSettings in RAM via Flow collector (zero DataStore I/O per event).
 * 2. Uses only window state changes, a 500ms notification timeout and bounded traversal.
 * 3. Stops traversal as soon as a newer window replaces the current one.
 * 4. Never runs silent ML Kit OCR loops on video/feed/chat screens; silent auto-OCR is opt-in
 *    and strictly gated to payment/WebView/mini-program screens with a 20s cooldown.
 */
class AutoLedgerAccessibilityService : AccessibilityService() {

    private val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
        android.util.Log.e("AutoLedgerA11y", "无障碍后台任务异常：${error.javaClass.simpleName}")
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val ocrCaptureInFlight = AtomicBoolean(false)

    @Volatile
    private var cachedSettings: AppSettings = AppSettings()

    private var debounceJob: Job? = null
    private var settingsJob: Job? = null
    private var lastAutoOcrMs = 0L
    private var lastAutoOcrWindowKey: String = ""
    private var lastWindowClassName: String = ""
    private var lastWindowPkg: String = ""
    private var lastInspectedSignature: Int = 0
    private var lastInspectedAtMs: Long = 0L
    private var lastAppliedPackagesKey: String = ""
    private var shakeTrigger: ShakeTriggerManager? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        isRunning = true
        KeepAliveForegroundService.refreshIfNeeded(this)

        settingsJob?.cancel()
        shakeTrigger?.setEnabled(false)
        shakeTrigger = ShakeTriggerManager(this) {
            triggerOcrScreenCapture(strictContext = false, showFeedback = true)
        }

        val app = applicationContext as? AutoLedgerApp ?: return
        settingsJob = serviceScope.launch {
            combine(app.settingsStore.settingsFlow, DynamicRuleEngine.status) { settings, _ -> settings }
                .collectLatest { settings ->
                    cachedSettings = settings
                    kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                        if (!settings.autoLedgerEnabled) {
                            windowGeneration.incrementAndGet()
                            debounceJob?.cancel()
                        }
                        shakeTrigger?.setEnabled(settings.autoLedgerEnabled && settings.shakeToOcrEnabled)
                        syncServiceInfo(settings)
                    }
                }
        }
    }

    private fun syncServiceInfo(settings: AppSettings) {
        val packages = buildList {
            if (settings.autoLedgerEnabled) {
                if (settings.listenWechat) {
                    add(WeChatScreenParser.PACKAGE_NAME)
                }
                if (settings.listenWechat || settings.listenEcommerce) {
                    add("com.tencent.mobileqq")
                    add("com.tencent.tim")
                }
                if (settings.listenAlipay) {
                    add(AlipayScreenParser.PACKAGE_NAME)
                }
                if (settings.listenEcommerce) {
                    addAll(
                        listOf(
                            "com.jingdong.app.mall",
                            "com.jd.jrapp",
                            "com.taobao.taobao",
                            "com.tmall.wireless",
                            "com.sankuai.meituan",
                            "com.sankuai.meituan.takeoutnew",
                            "com.ss.android.ugc.aweme",
                            "com.ss.android.ugc.aweme.lite",
                            "com.ss.android.ugc.lifeservices",
                            "com.lucky.luckyclient",
                            "com.xunmeng.pinduoduo",
                            "com.unionpay",
                            "cn.gov.pbc.dcep",
                            "me.ele",
                            "com.sdu.didi.psnger"
                        )
                    )
                    addAll(DynamicRuleEngine.allScreenRulePackages())
                }
            }
        }
        val effectivePackages = if (packages.isEmpty()) arrayOf("com.pocket.autoledger.idle") else packages.distinct().toTypedArray()
        val key = effectivePackages.joinToString(",")
        if (key == lastAppliedPackagesKey) return

        val applied = runCatching {
            val info = serviceInfo ?: return@runCatching false
            info.packageNames = effectivePackages
            info.notificationTimeout = 500L
            serviceInfo = info
            true
        }.getOrDefault(false)
        if (applied) {
            lastAppliedPackagesKey = key
        }
    }

    fun syncShakeSetting() {
        val s = cachedSettings
        mainHandler.post {
            shakeTrigger?.setEnabled(s.autoLedgerEnabled && s.shakeToOcrEnabled)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        // Only handle TYPE_WINDOW_STATE_CHANGED (zero continuous TYPE_WINDOW_CONTENT_CHANGED IPC storms!)
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val settings = cachedSettings
        if (!settings.autoLedgerEnabled) return

        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return

        val cls = event.className?.toString().orEmpty()
        // Zero-IPC fast drop: ignore toasts, IME/keyboard windows, system popups & transient overlays
        if (isIgnoredTransientWindow(cls)) return

        val isRealActivityClass = cls.isNotBlank() &&
            !cls.startsWith("android.widget.") &&
            !cls.startsWith("android.view.") &&
            !cls.contains("PopupWindow", ignoreCase = true)
        if (isRealActivityClass) {
            lastWindowClassName = cls
            lastWindowPkg = pkg
        }
        val currentGen = windowGeneration.incrementAndGet()
        debounceJob?.cancel()

        // Fast-exit if package is not enabled in user settings
        val enabledForPkg = when {
            pkg == WeChatScreenParser.PACKAGE_NAME -> settings.listenWechat
            pkg == AlipayScreenParser.PACKAGE_NAME -> settings.listenAlipay
            QQScreenParser.isSupportedPackage(pkg) -> settings.listenWechat || settings.listenEcommerce
            EcommerceScreenParser.isSupportedPackage(pkg) -> settings.listenEcommerce
            else -> false
        }
        if (!enabledForPkg) return

        val effectiveClass = if (isRealActivityClass) cls else if (lastWindowPkg == pkg) lastWindowClassName else cls

        // Zero-IPC thermal gate: NEVER walk AccessibilityNodeInfo trees on social feeds, video players,
        // chat lists, photo viewers, or non-payment pages of heavy apps!
        if (!shouldInspectWindowClass(pkg, effectiveClass, cls)) {
            return
        }

        // Bounded adaptive inspection tied to currentGen so switching windows immediately invalidates stale jobs
        debounceJob = serviceScope.launch {
            delay(380L)
            if (windowGeneration.get() != currentGen) return@launch
            when (inspectCurrentWindow(pkg, currentGen, allowAutoOcr = false)) {
                InspectOutcome.MATCHED, InspectOutcome.DEFINITELY_NON_PAYMENT -> return@launch
                InspectOutcome.CONTINUE_WAIT -> Unit
            }

            delay(1150L)
            if (windowGeneration.get() != currentGen) return@launch
            when (inspectCurrentWindow(pkg, currentGen, allowAutoOcr = false)) {
                InspectOutcome.MATCHED, InspectOutcome.DEFINITELY_NON_PAYMENT -> return@launch
                InspectOutcome.CONTINUE_WAIT -> Unit
            }

            delay(1500L)
            if (windowGeneration.get() != currentGen) return@launch
            when (inspectCurrentWindow(pkg, currentGen, allowAutoOcr = false)) {
                InspectOutcome.MATCHED, InspectOutcome.DEFINITELY_NON_PAYMENT -> return@launch
                InspectOutcome.CONTINUE_WAIT -> Unit
            }

            delay(1800L)
            if (windowGeneration.get() != currentGen) return@launch
            inspectCurrentWindow(pkg, currentGen, allowAutoOcr = true)
        }
    }

    private enum class InspectOutcome {
        MATCHED,
        DEFINITELY_NON_PAYMENT,
        CONTINUE_WAIT
    }

    private suspend fun inspectCurrentWindow(pkg: String, expectedGen: Long, allowAutoOcr: Boolean): InspectOutcome {
        if (windowGeneration.get() != expectedGen) return InspectOutcome.DEFINITELY_NON_PAYMENT
        val settings = cachedSettings
        if (!settings.autoLedgerEnabled) return InspectOutcome.DEFINITELY_NON_PAYMENT

        val texts = ArrayList<String>(40)
        val root = rootInActiveWindow ?: return InspectOutcome.CONTINUE_WAIT
        root.useNode {
            val rootPkg = root.packageName?.toString().orEmpty()
            if (rootPkg.isNotEmpty() && rootPkg != pkg) return InspectOutcome.DEFINITELY_NON_PAYMENT
            collectVisibleTexts(root, texts, depth = 0, maxDepth = MAX_DEPTH, maxNodes = MAX_NODES)
        }
        currentCoroutineContext().ensureActive()
        if (windowGeneration.get() != expectedGen) return InspectOutcome.DEFINITELY_NON_PAYMENT

        // Skip redundant re-parsing when the active window text tree & rule generation haven't changed,
        // EXCEPT when allowAutoOcr is true on the final shot (so sparse WebView/Lynx payment results can still trigger OCR!)
        val now = System.currentTimeMillis()
        val ruleGen = DynamicRuleEngine.currentGeneration()
        val windowSig = ((pkg.hashCode() * 31) + texts.hashCode()) * 31 + ruleGen.hashCode()
        val isDuplicateTree = windowSig == lastInspectedSignature && now - lastInspectedAtMs < 20_000L
        if (isDuplicateTree && !allowAutoOcr) {
            return if (texts.size >= 8 && looksLikeNonPaymentScreen(texts)) {
                InspectOutcome.DEFINITELY_NON_PAYMENT
            } else {
                InspectOutcome.CONTINUE_WAIT
            }
        }
        lastInspectedSignature = windowSig
        lastInspectedAtMs = now

        val app = applicationContext as? AutoLedgerApp ?: return InspectOutcome.DEFINITELY_NON_PAYMENT

        val candidate = if (isDuplicateTree) null else (
            DynamicRuleEngine.matchScreen(pkg, texts) ?: when {
                pkg == WeChatScreenParser.PACKAGE_NAME -> {
                    if (!settings.listenWechat) null
                    else WeChatScreenParser.parse(texts, allowBillDetail = settings.recordBillDetailPage)
                }

                pkg == AlipayScreenParser.PACKAGE_NAME -> {
                    if (!settings.listenAlipay) null
                    else AlipayScreenParser.parse(texts, allowBillDetail = settings.recordBillDetailPage)
                }

                QQScreenParser.isSupportedPackage(pkg) -> {
                    QQScreenParser.parse(texts)
                }

                EcommerceScreenParser.isSupportedPackage(pkg) -> {
                    if (!settings.listenEcommerce) null
                    else EcommerceScreenParser.parse(pkg, texts)
                }

                else -> null
            }
        )

        currentCoroutineContext().ensureActive()
        if (windowGeneration.get() != expectedGen) return InspectOutcome.DEFINITELY_NON_PAYMENT
        if (candidate != null) {
            app.coordinator.onCandidateCaptured(candidate, pkg)
            return InspectOutcome.MATCHED
        }

        // Stop early on clearly non-payment screens OR any non-payment/non-loading activity
        // so Shot 2 & 3 wakeups ONLY run when actually waiting for a payment/transfer result!
        if (looksLikeNonPaymentScreen(texts) || !shouldContinueWaitingForPayment(texts, lastWindowClassName)) {
            return InspectOutcome.DEFINITELY_NON_PAYMENT
        }

        // Low-power AI semantic fallback on final shot when screen has readable text but missed all local rules
        if (allowAutoOcr && texts.size >= 3) {
            app.coordinator.onUnmatchedTextCandidate(
                source = CaptureSource.ACCESSIBILITY,
                sourcePackage = pkg,
                rawText = texts.take(28).joinToString(" | "),
                nowMs = now
            )
        }

        // Opt-in silent offline OCR fallback (Android 11+):
        // Strictly gated to explicit payment/WebView/mini-program screens + 20s cooldown
        if (allowAutoOcr &&
            settings.autoOcrFallbackEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            texts.size in 0..3 &&
            isLikelyPaymentOrWebViewActivity(lastWindowClassName)
        ) {
            val windowKey = "$pkg|$lastWindowClassName"
            val cooledDown = now - lastAutoOcrMs > AUTO_OCR_COOLDOWN_MS
            if (cooledDown && (windowKey != lastAutoOcrWindowKey || now - lastAutoOcrMs > AUTO_OCR_COOLDOWN_MS * 2)) {
                lastAutoOcrMs = now
                lastAutoOcrWindowKey = windowKey
                triggerOcrScreenCapture(
                    sourcePackageHint = pkg,
                    strictContext = true,
                    showFeedback = false,
                    expectedWindowGen = expectedGen
                )
                return InspectOutcome.MATCHED
            }
        }
        return InspectOutcome.CONTINUE_WAIT
    }

    private fun shouldContinueWaitingForPayment(texts: List<String>, className: String): Boolean {
        if (texts.size <= 5) return true
        if (isLikelyPaymentOrWebViewActivity(className)) return true
        return texts.any { t ->
            t.contains("付款") || t.contains("支付") || t.contains("转账") || t.contains("收款") ||
                t.contains("红包") || t.contains("处理中") || t.contains("加载") ||
                t.contains("指纹") || t.contains("面容") || t.contains("密码") ||
                t.contains("银行") || t.contains("储蓄卡") || t.contains("信用卡") ||
                t.contains("收银台") || t.contains("安全验证") || t.contains("短信验证")
        }
    }

    private fun isIgnoredTransientWindow(cls: String): Boolean {
        if (cls.isBlank()) return false
        return cls.contains("Toast", ignoreCase = true) ||
            cls.contains("PopupWindow", ignoreCase = true) ||
            cls.contains("InputMethod", ignoreCase = true) ||
            cls.contains("SoftInput", ignoreCase = true) ||
            cls.contains("StatusBar", ignoreCase = true) ||
            cls.contains("VolumeDialog", ignoreCase = true) ||
            cls == "android.widget.FrameLayout" ||
            cls == "android.widget.LinearLayout" ||
            cls == "android.widget.RelativeLayout"
    }

    private fun shouldInspectWindowClass(pkg: String, effectiveClass: String, rawEventClass: String): Boolean {
        val c = effectiveClass
        val isDialogEvent = rawEventClass.contains("Dialog", ignoreCase = true)
        return when {
            pkg == WeChatScreenParser.PACKAGE_NAME -> {
                // Skip heavy non-payment social/video/gallery pages completely
                if (WECHAT_SKIP_CLASSES.any { c.contains(it, ignoreCase = true) } && !isDialogEvent) {
                    false
                } else {
                    true
                }
            }

            pkg == AlipayScreenParser.PACKAGE_NAME -> {
                if (ALIPAY_SKIP_CLASSES.any { c.contains(it, ignoreCase = true) } && !isDialogEvent) {
                    false
                } else {
                    true
                }
            }

            QQScreenParser.isSupportedPackage(pkg) -> {
                // On QQ/TIM, only inspect wallet/red-packet/browser/plugin/dialog windows, NEVER chat/QZone/splash!
                if (QQ_SKIP_CLASSES.any { c.contains(it, ignoreCase = true) } && !isDialogEvent) {
                    false
                } else {
                    isDialogEvent || QQ_ALLOW_CLASSES.any { c.contains(it, ignoreCase = true) }
                }
            }

            EcommerceScreenParser.isSupportedPackage(pkg) -> {
                // On heavy video/e-commerce apps (Douyin, 抖省省, Taobao, JD, Meituan, PDD),
                // allow payment/cashier/order/checkout/result/Lynx/WebView containers while skipping feeds/video/home
                if (isDialogEvent) {
                    true
                } else if (ECOMMERCE_SKIP_CLASSES.any { c.contains(it, ignoreCase = true) }) {
                    false
                } else {
                    ECOMMERCE_ALLOW_CLASSES.any { c.contains(it, ignoreCase = true) } ||
                        DynamicRuleEngine.extraScreenAllowClasses().any { c.contains(it, ignoreCase = true) }
                }
            }

            else -> false
        }
    }

    private fun looksLikeNonPaymentScreen(texts: List<String>): Boolean {
        if (texts.isEmpty()) return false
        val hasPaymentOrLoadingWord = texts.any { t ->
            t.contains("支付") || t.contains("付款") || t.contains("转账") || t.contains("收款") ||
                t.contains("红包") || t.contains("订单") || t.contains("扣款") || t.contains("处理中") ||
                t.contains("验证") || t.contains("密码") || t.contains("指纹") || t.contains("面容") ||
                t.contains("¥") || t.contains("￥")
        }
        if (hasPaymentOrLoadingWord) return false

        // Chat composer bar ("发送" / "按住说话") or bottom navigation home tabs ("首页" + "我的")
        val hasChatComposer = texts.any { it == "发送" || it == "按住 说话" || it == "按住说话" }
        val hasHomeTabs = texts.any { it == "首页" || it == "消息" || it == "通讯录" } &&
            texts.any { it == "我的" || it == "我" || it == "发现" }
        return hasChatComposer || hasHomeTabs
    }

    private fun isLikelyPaymentOrWebViewActivity(className: String): Boolean {
        if (className.isBlank()) return false
        if (NON_PAYMENT_ACTIVITIES.any { className.contains(it, ignoreCase = true) }) return false
        return PAYMENT_OR_WEBVIEW_HINTS.any { className.contains(it, ignoreCase = true) }
    }

    /**
     * Triggered by the notification shade action button ("识别当前页"):
     * 1. Smoothly dismisses the notification shade so the underlying payment page is exposed.
     * 2. Waits ~560ms for the shade collapse animation to complete.
     * 3. Runs fast Accessibility node parsing first (including bill detail pages), and if
     *    unmatched automatically falls back to offline ML Kit Chinese OCR on the current screen.
     */
    fun dismissShadeAndRecognizeCurrentScreen() {
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        }
        serviceScope.launch {
            delay(560L)
            val app = applicationContext as? AutoLedgerApp ?: return@launch
            val root = rootInActiveWindow
            val texts = ArrayList<String>(48)
            val pkg = root?.useNode {
                val name = root.packageName?.toString().orEmpty()
                if (name != this@AutoLedgerAccessibilityService.packageName) {
                    collectVisibleTexts(root, texts, depth = 0, maxDepth = 18, maxNodes = 160)
                }
                name
            }.orEmpty()
            if (root != null && pkg != packageName) {
                val a11yCandidate = DynamicRuleEngine.matchScreen(pkg, texts) ?: when {
                    pkg == WeChatScreenParser.PACKAGE_NAME ->
                        WeChatScreenParser.parse(texts, allowBillDetail = true)
                    pkg == AlipayScreenParser.PACKAGE_NAME ->
                        AlipayScreenParser.parse(texts, allowBillDetail = true)
                    QQScreenParser.isSupportedPackage(pkg) ->
                        QQScreenParser.parse(texts)
                    EcommerceScreenParser.isSupportedPackage(pkg) ->
                        EcommerceScreenParser.parse(pkg, texts)
                    else -> null
                }
                if (a11yCandidate != null) {
                    app.coordinator.onCandidateCaptured(
                        candidate = a11yCandidate,
                        sourcePackage = pkg.ifBlank { "manual.shade" },
                        bypassEnabledCheck = true,
                        bypassDedup = true
                    )
                    return@launch
                }
            }

            // Fallback to full offline ML Kit OCR on the exposed screen (works on ANY app/WebView/mini-program!)
            mainHandler.post {
                Toast.makeText(
                    this@AutoLedgerAccessibilityService,
                    "正在离线识别当前页面…",
                    Toast.LENGTH_SHORT
                ).show()
            }
            triggerOcrScreenCapture(
                sourcePackageHint = pkg,
                strictContext = false,
                showFeedback = true,
                bypassDedup = true
            )
        }
    }

    fun triggerOcrScreenCapture(
        sourcePackageHint: String = "",
        strictContext: Boolean = false,
        showFeedback: Boolean = true,
        bypassDedup: Boolean = false,
        expectedWindowGen: Long? = null
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (showFeedback) {
                mainHandler.post {
                    Toast.makeText(this, "截屏识图需要 Android 11 及以上，请使用首页「相册识图」", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        if (!ocrCaptureInFlight.compareAndSet(false, true)) {
            if (showFeedback) {
                mainHandler.post {
                    Toast.makeText(this, "正在识别中，请稍候", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val captureGen = expectedWindowGen ?: windowGeneration.get()
        if (strictContext && windowGeneration.get() != captureGen) {
            ocrCaptureInFlight.set(false)
            return
        }
        val livePkg = try {
            rootInActiveWindow?.useNode { packageName?.toString() }.orEmpty()
        } catch (e: RuntimeException) {
            ocrCaptureInFlight.set(false)
            return
        }
        if (strictContext && (livePkg.isBlank() || livePkg != sourcePackageHint)) {
            ocrCaptureInFlight.set(false)
            return
        }
        val activePkg = if (strictContext && sourcePackageHint.isNotBlank()) {
            sourcePackageHint
        } else {
            livePkg.ifBlank { sourcePackageHint }
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val bufferClosed = AtomicBoolean(false)
                        fun closeBufferOnce() {
                            if (bufferClosed.compareAndSet(false, true)) {
                                runCatching { hwBuffer.close() }
                            }
                        }
                        if (!isRunning || !serviceScope.isActive) {
                            closeBufferOnce()
                            ocrCaptureInFlight.set(false)
                            return
                        }
                        val job = serviceScope.launch {
                            val swBitmap = try {
                                val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                try {
                                    wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                } finally {
                                    wrapped?.recycle()
                                }
                            } finally {
                                closeBufferOnce()
                            } ?: return@launch

                            try {
                                if (strictContext && windowGeneration.get() != captureGen) return@launch
                                val app = applicationContext as? AutoLedgerApp ?: return@launch
                                val ocrLines = app.ocrEngine.recognizeBitmap(swBitmap)
                                val candidate = UniversalOcrBillParser.parse(
                                    rawOcrLines = ocrLines,
                                    sourcePackage = activePkg,
                                    strictPaymentContext = strictContext
                                )
                                if (strictContext && (windowGeneration.get() != captureGen ||
                                        !cachedSettings.autoLedgerEnabled || !cachedSettings.autoOcrFallbackEnabled)
                                ) return@launch
                                if (candidate != null) {
                                    app.coordinator.onCandidateCaptured(
                                        candidate = candidate,
                                        sourcePackage = activePkg.ifBlank { "ocr.screen" },
                                        bypassEnabledCheck = !strictContext,
                                        bypassDedup = bypassDedup
                                    )
                                } else if (showFeedback) {
                                    // Never persist full arbitrary screen OCR text (may contain chats/OTPs/cards) to logs!
                                    app.repository.logCapture(
                                        source = CaptureSource.OCR.name,
                                        packageName = activePkg.ifBlank { "ocr.screen" },
                                        status = CaptureStatus.UNMATCHED,
                                        summary = "OCR 识屏未检测到有效金额 (${ocrLines.size}行)",
                                        rawText = "[为保护隐私，未匹配页面原文已省略；共识别 ${ocrLines.size} 行]"
                                    )
                                    mainHandler.post {
                                        Toast.makeText(
                                            this@AutoLedgerAccessibilityService,
                                            "未识别到有效账单金额",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            } finally {
                                if (!swBitmap.isRecycled) swBitmap.recycle()
                            }
                        }
                        job.invokeOnCompletion {
                            closeBufferOnce()
                            ocrCaptureInFlight.set(false)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        ocrCaptureInFlight.set(false)
                        if (showFeedback) {
                            mainHandler.post {
                                Toast.makeText(
                                    this@AutoLedgerAccessibilityService,
                                    "截屏失败(错误码 $errorCode)，部分加密页面可使用相册识图",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            )
        } catch (e: Exception) {
            ocrCaptureInFlight.set(false)
            android.util.Log.w("AutoLedgerA11y", "截屏调用异常：${e.javaClass.simpleName}")
        }
    }

    fun dumpCurrentWindowToLog() {
        serviceScope.launch {
            val root = rootInActiveWindow ?: return@launch
            val lines = mutableListOf<String>()
            val pkg = root.useNode {
                collectVisibleTexts(root, lines, depth = 0, maxDepth = 20, maxNodes = 180, includeViewId = true)
                packageName?.toString().orEmpty()
            }
            val app = applicationContext as? AutoLedgerApp ?: return@launch
            app.repository.logCapture(
                source = CaptureSource.ACCESSIBILITY.name,
                packageName = pkg.ifBlank { "unknown" },
                status = CaptureStatus.DEBUG_DUMP,
                summary = "手动抓包：$pkg (${lines.size} 个文本节点)",
                rawText = lines.joinToString("\n")
            )
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <T> AccessibilityNodeInfo.useNode(block: AccessibilityNodeInfo.() -> T): T =
        try {
            block()
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) recycle()
        }

    private suspend fun collectVisibleTexts(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int,
        maxDepth: Int,
        maxNodes: Int,
        includeViewId: Boolean = false,
        visitedBudget: IntArray = intArrayOf(MAX_VISITED_NODES)
    ) {
        currentCoroutineContext().ensureActive()
        if (node == null || depth > maxDepth || out.size >= maxNodes || visitedBudget[0] <= 0) return
        visitedBudget[0]--
        // Skip hidden/off-screen subtrees to slash Binder IPC and prevent off-screen ads eating node budget
        if (depth > 0 && !node.isVisibleToUser) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val viewId = if (includeViewId) node.viewIdResourceName?.substringAfterLast('/').orEmpty() else ""

        if (text.isNotEmpty()) {
            out += if (includeViewId && viewId.isNotEmpty()) "[$viewId] $text" else text
        } else if (desc.isNotEmpty()) {
            out += if (includeViewId && viewId.isNotEmpty()) "[$viewId/desc] $desc" else desc
        }

        if (depth >= maxDepth) return
        val count = node.childCount
        for (i in 0 until count) {
            currentCoroutineContext().ensureActive()
            if (out.size >= maxNodes || visitedBudget[0] <= 0) break
            // Deduct Binder IPC budget BEFORE calling getChild(i), even when child is null
            visitedBudget[0]--
            val child = node.getChild(i) ?: continue
            child.useNode {
                collectVisibleTexts(child, out, depth + 1, maxDepth, maxNodes, includeViewId, visitedBudget)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        shakeTrigger?.setEnabled(false)
        shakeTrigger = null
        isRunning = false
        instanceRef = null
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        KeepAliveForegroundService.refreshIfNeeded(this)
    }

    companion object {
        // Depth 22 reaches deep Alipay BirdNest/MspContainer result trees while isVisibleToUser + visitedBudget cap Binder IPC
        private const val MAX_DEPTH = 22
        private const val MAX_NODES = 120
        private const val MAX_VISITED_NODES = 480
        private const val AUTO_OCR_COOLDOWN_MS = 20_000L

        private val WECHAT_SKIP_CLASSES = listOf(
            "SnsTimeLineUI", "FTSMainUI", "Finder", "ImageGalleryUI", "AlbumPreviewUI",
            "ContactInfoUI", "AddressUI", "Voip", "VideoActivity", "SightPlay", "Emoji"
        )

        private val ALIPAY_SKIP_CLASSES = listOf(
            "AlipayLogin", "AntForest", "AntFarm", "ShortVideo", "VideoPlayer", "LiveRoom", "SearchActivity"
        )

        private val QQ_SKIP_CLASSES = listOf(
            "SplashActivity", "MainFragment", "ChatActivity", "QZone", "Photo", "Gallery",
            "Troop", "Video", "Audio", "Contact", "Setting", "Search"
        )

        private val QQ_ALLOW_CLASSES = listOf(
            "QWallet", "Tenpay", "Pay", "LuckyMoney", "Hongbao", "RedPacket",
            "PluginProxy", "QQBrowser", "Translucent", "Bridge", "Wallet"
        )

        private val ECOMMERCE_SKIP_CLASSES = listOf(
            "MainActivity", "HomeActivity", "SplashActivity", "Feed", "Video", "Live",
            "GoodsDetail", "ProductDetail", "ItemDetail", "PoiDetail", "AwemeDetail",
            "Search", "Comment", "Profile", "Shop"
        )

        private val ECOMMERCE_ALLOW_CLASSES = listOf(
            "Pay", "Cashier", "CashDesk", "Checkout", "Order", "Trade", "Wallet", "Bill",
            "Baitiao", "Credit", "Result", "Success", "Msp", "H5", "WebView", "Trans",
            "Bullet", "CrossPlatform", "MiniApp", "MicroApp", "Bdp", "Tma", "Half",
            "Lynx", "Annie", "Spark", "Container", "CJ", "Caijing", "Finance", "Bank",
            "Card", "Verify", "Sheet", "LocalLife", "LifeService", "GroupBuy", "Coupon", "Deal"
        )

        private val NON_PAYMENT_ACTIVITIES = listOf(
            "LauncherUI", "ChattingUI", "SnsTimeLineUI", "FTSMainUI", "ContactInfoUI",
            "AlbumPreviewUI", "FinderHome", "MainActivity", "HomeActivity"
        )

        private val PAYMENT_OR_WEBVIEW_HINTS = listOf(
            "Pay", "Wallet", "Cashier", "CashDesk", "Order", "Bill", "Remittance", "LuckyMoney",
            "AppBrand", "WebView", "Msp", "FlyBird", "Transfer", "MiniApp", "MicroApp", "Bullet",
            "CrossPlatform", "Lynx", "Annie", "Spark", "CJ", "Caijing", "Bank", "Card"
        )

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var instanceRef: WeakReference<AutoLedgerAccessibilityService>? = null

        fun requestDebugNodeDump(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dumpCurrentWindowToLog()
            return true
        }

        fun requestManualOcrCapture(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.triggerOcrScreenCapture(strictContext = false, showFeedback = true, bypassDedup = true)
            return true
        }

        fun requestShadeDismissAndRecognize(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dismissShadeAndRecognizeCurrentScreen()
            return true
        }

        fun refreshShakeSetting() {
            instanceRef?.get()?.syncShakeSetting()
        }

        fun refreshPackages() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.syncServiceInfo(svc.cachedSettings)
            }
        }
    }
}
