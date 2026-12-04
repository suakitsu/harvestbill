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
import com.pocket.autoledger.parser.EcommerceScreenParser
import com.pocket.autoledger.parser.QQScreenParser
import com.pocket.autoledger.parser.WeChatScreenParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Low-power, event-throttled AccessibilityService.
 *
 * Battery & thermal safeguards:
 * 1. Caches AppSettings in RAM via Flow collector (zero DataStore I/O per event).
 * 2. Uses flagDefault + 350ms notificationTimeout + shallow bounded traversal (depth<=14, nodes<=80)
 *    to avoid Binder IPC storms while scrolling Douyin/WeChat/Taobao feeds.
 * 3. Throttles noisy TYPE_WINDOW_CONTENT_CHANGED events (700ms) while responding quickly
 *    to TYPE_WINDOW_STATE_CHANGED (260ms) when real payment pages appear.
 * 4. Never runs silent ML Kit OCR loops on video/feed/chat screens; silent auto-OCR is opt-in
 *    and strictly gated to payment/WebView/mini-program screens with a 20s cooldown.
 */
class AutoLedgerAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var cachedSettings: AppSettings = AppSettings()

    private var debounceJob: Job? = null
    private var lastContentInspectMs = 0L
    private var lastAutoOcrMs = 0L
    private var lastAutoOcrWindowKey: String = ""
    private var lastWindowClassName: String = ""
    private var lastWindowPkg: String = ""
    private var lastInspectedSignature: Int = 0
    private var lastInspectedAtMs: Long = 0L
    private var shakeTrigger: ShakeTriggerManager? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        isRunning = true
        KeepAliveForegroundService.refreshIfNeeded(this)

        shakeTrigger = ShakeTriggerManager(this) {
            triggerOcrScreenCapture(strictContext = false, showFeedback = true)
        }

        val app = applicationContext as? AutoLedgerApp ?: return
        serviceScope.launch {
            app.settingsStore.settingsFlow.collectLatest { settings ->
                cachedSettings = settings
                mainHandler.post {
                    shakeTrigger?.setEnabled(settings.autoLedgerEnabled && settings.shakeToOcrEnabled)
                }
            }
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
        if (cls.isNotBlank() &&
            !cls.startsWith("android.widget.") &&
            !cls.startsWith("android.view.") &&
            !cls.contains("PopupWindow", ignoreCase = true)
        ) {
            lastWindowClassName = cls
            lastWindowPkg = pkg
        }

        // Fast-exit if package is not enabled in user settings
        val enabledForPkg = when {
            pkg == WeChatScreenParser.PACKAGE_NAME -> settings.listenWechat
            pkg == AlipayScreenParser.PACKAGE_NAME -> settings.listenAlipay
            QQScreenParser.isSupportedPackage(pkg) -> settings.listenWechat || settings.listenEcommerce
            EcommerceScreenParser.isSupportedPackage(pkg) -> settings.listenEcommerce
            else -> false
        }
        if (!enabledForPkg) return

        // Skip known heavy non-payment social/video feeds immediately
        if (pkg == WeChatScreenParser.PACKAGE_NAME && isWeChatLowPriorityFeed(lastWindowClassName)) {
            return
        }

        // Two-shot bounded inspection for the newly opened window (320ms + 1 optional retry at +850ms
        // for async H5/WebView payment success screens), then go 100% idle (0% CPU).
        debounceJob?.cancel()
        debounceJob = serviceScope.launch {
            delay(320L)
            val matchedFirst = inspectCurrentWindow(pkg, allowAutoOcr = false)
            if (matchedFirst) return@launch

            delay(850L)
            inspectCurrentWindow(pkg, allowAutoOcr = true)
        }
    }

    private suspend fun inspectCurrentWindow(pkg: String, allowAutoOcr: Boolean): Boolean {
        val settings = cachedSettings
        if (!settings.autoLedgerEnabled) return false

        val root = rootInActiveWindow ?: return false
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg.isNotEmpty() && rootPkg != pkg) return false

        val texts = ArrayList<String>(32)
        collectVisibleTexts(root, texts, depth = 0, maxDepth = MAX_DEPTH, maxNodes = MAX_NODES)

        // Skip redundant re-parsing when the active window text tree hasn't changed
        val now = System.currentTimeMillis()
        val windowSig = (pkg.hashCode() * 31) + texts.hashCode()
        if (windowSig == lastInspectedSignature && now - lastInspectedAtMs < 20_000L) {
            return false
        }
        lastInspectedSignature = windowSig
        lastInspectedAtMs = now

        val app = applicationContext as? AutoLedgerApp ?: return false

        // Note: Do NOT blindly block WeChatScreenParser by lastWindowClassName, because WeChat
        // frequently presents WalletPaidOrderUI / AppBrand / H5 payment sheets as dialogs over ChattingUI!
        // WeChatScreenParser itself strictly guards against chat windows using real visible text markers.
        val candidate = when {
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

        if (candidate != null) {
            app.coordinator.onCandidateCaptured(candidate, pkg)
            return true
        }

        // Opt-in silent offline OCR fallback (Android 11+):
        // Strictly gated to explicit payment/WebView/mini-program screens + 20s cooldown
        // so it NEVER runs on Douyin video feeds, Xiaohongshu feeds, or WeChat chats!
        if (allowAutoOcr &&
            settings.autoOcrFallbackEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            texts.size in 1..3 &&
            isLikelyPaymentOrWebViewActivity(lastWindowClassName)
        ) {
            val windowKey = "$pkg|$lastWindowClassName"
            if (now - lastAutoOcrMs > AUTO_OCR_COOLDOWN_MS && windowKey != lastAutoOcrWindowKey) {
                lastAutoOcrMs = now
                lastAutoOcrWindowKey = windowKey
                triggerOcrScreenCapture(
                    sourcePackageHint = pkg,
                    strictContext = true,
                    showFeedback = false
                )
                return true
            }
        }
        return false
    }

    private fun isWeChatLowPriorityFeed(className: String): Boolean {
        return className.contains("SnsTimeLineUI", ignoreCase = true) ||
            className.contains("FTSMainUI", ignoreCase = true) ||
            className.contains("FinderHome", ignoreCase = true)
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
            val pkg = root?.packageName?.toString().orEmpty()
            if (root != null && pkg != packageName) {
                val texts = ArrayList<String>(48)
                collectVisibleTexts(root, texts, depth = 0, maxDepth = 18, maxNodes = 160)
                val a11yCandidate = when {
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
        bypassDedup: Boolean = false
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (showFeedback) {
                mainHandler.post {
                    Toast.makeText(this, "截屏识图需要 Android 11 及以上，请使用首页「相册识图」", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val activePkg = sourcePackageHint.ifBlank { rootInActiveWindow?.packageName?.toString().orEmpty() }
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    serviceScope.launch {
                        val hwBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val swBitmap = try {
                            val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                            val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped?.recycle()
                            copy
                        } finally {
                            hwBuffer.close()
                        } ?: return@launch

                        try {
                            val app = applicationContext as? AutoLedgerApp ?: return@launch
                            val ocrLines = app.ocrEngine.recognizeBitmap(swBitmap)
                            val candidate = UniversalOcrBillParser.parse(
                                rawOcrLines = ocrLines,
                                sourcePackage = activePkg,
                                strictPaymentContext = strictContext
                            )
                            if (candidate != null) {
                                app.coordinator.onCandidateCaptured(
                                    candidate = candidate,
                                    sourcePackage = activePkg.ifBlank { "ocr.screen" },
                                    bypassEnabledCheck = !strictContext,
                                    bypassDedup = bypassDedup
                                )
                            } else if (showFeedback) {
                                app.repository.logCapture(
                                    source = CaptureSource.OCR.name,
                                    packageName = activePkg.ifBlank { "ocr.screen" },
                                    status = CaptureStatus.UNMATCHED,
                                    summary = "OCR 识屏未检测到有效金额 (${ocrLines.size}行)",
                                    rawText = ocrLines.joinToString("\n")
                                )
                                mainHandler.post {
                                    Toast.makeText(
                                        this@AutoLedgerAccessibilityService,
                                        "未识别到有效账单金额，已记录 OCR 文本到日志",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } finally {
                            if (!swBitmap.isRecycled) swBitmap.recycle()
                        }
                    }
                }

                override fun onFailure(errorCode: Int) {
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
    }

    fun dumpCurrentWindowToLog() {
        serviceScope.launch {
            val root = rootInActiveWindow ?: return@launch
            val pkg = root.packageName?.toString().orEmpty()
            val lines = mutableListOf<String>()
            collectVisibleTexts(root, lines, depth = 0, maxDepth = 20, maxNodes = 180, includeViewId = true)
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

    private fun collectVisibleTexts(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int,
        maxDepth: Int,
        maxNodes: Int,
        includeViewId: Boolean = false
    ) {
        if (node == null || depth > maxDepth || out.size >= maxNodes) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val viewId = if (includeViewId) node.viewIdResourceName?.substringAfterLast('/').orEmpty() else ""

        if (text.isNotEmpty()) {
            out += if (includeViewId && viewId.isNotEmpty()) "[$viewId] $text" else text
        } else if (desc.isNotEmpty()) {
            out += if (includeViewId && viewId.isNotEmpty()) "[$viewId/desc] $desc" else desc
        }

        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= maxNodes) break
            val child = node.getChild(i) ?: continue
            collectVisibleTexts(child, out, depth + 1, maxDepth, maxNodes, includeViewId)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        shakeTrigger?.setEnabled(false)
        shakeTrigger = null
        isRunning = false
        instanceRef = null
        serviceScope.cancel()
        KeepAliveForegroundService.refreshIfNeeded(this)
    }

    companion object {
        private const val MAX_DEPTH = 14
        private const val MAX_NODES = 80
        private const val CONTENT_THROTTLE_MS = 700L
        private const val AUTO_OCR_COOLDOWN_MS = 20_000L

        private val NON_PAYMENT_ACTIVITIES = listOf(
            "LauncherUI", "ChattingUI", "SnsTimeLineUI", "FTSMainUI", "ContactInfoUI",
            "AlbumPreviewUI", "FinderHome", "MainActivity", "HomeActivity"
        )

        private val PAYMENT_OR_WEBVIEW_HINTS = listOf(
            "Pay", "Wallet", "Cashier", "Order", "Bill", "Remittance", "LuckyMoney", "AppBrand", "WebView"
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
    }
}
