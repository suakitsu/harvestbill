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
import com.pocket.autoledger.ocr.UniversalOcrBillParser
import com.pocket.autoledger.parser.AlipayScreenParser
import com.pocket.autoledger.parser.EcommerceScreenParser
import com.pocket.autoledger.parser.WeChatScreenParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class AutoLedgerAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var debounceJob: Job? = null
    private var lastAutoOcrMs = 0L
    private var shakeTrigger: ShakeTriggerManager? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        isRunning = true
        KeepAliveForegroundService.refreshIfNeeded(this)

        shakeTrigger = ShakeTriggerManager(this) {
            triggerOcrScreenCapture(strictContext = false, showFeedback = true)
        }
        syncShakeSetting()
    }

    fun syncShakeSetting() {
        val app = applicationContext as? AutoLedgerApp ?: return
        serviceScope.launch {
            val s = app.settingsStore.current()
            mainHandler.post {
                shakeTrigger?.setEnabled(s.autoLedgerEnabled && s.shakeToOcrEnabled)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        val isSupported = pkg == WeChatScreenParser.PACKAGE_NAME ||
            pkg == AlipayScreenParser.PACKAGE_NAME ||
            EcommerceScreenParser.isSupportedPackage(pkg)
        if (!isSupported) return

        // Debounce rapid TYPE_WINDOW_CONTENT_CHANGED bursts during screen rendering
        debounceJob?.cancel()
        debounceJob = serviceScope.launch {
            delay(280L)
            inspectCurrentWindow(pkg)
        }
    }

    private suspend fun inspectCurrentWindow(pkg: String) {
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectVisibleTexts(root, texts, depth = 0)

        val app = applicationContext as? AutoLedgerApp ?: return
        val settings = app.settingsStore.current()
        if (!settings.autoLedgerEnabled) return

        val candidate = when {
            pkg == WeChatScreenParser.PACKAGE_NAME -> {
                if (!settings.listenWechat) null
                else WeChatScreenParser.parse(texts, allowBillDetail = settings.recordBillDetailPage)
            }

            pkg == AlipayScreenParser.PACKAGE_NAME -> {
                if (!settings.listenAlipay) null
                else AlipayScreenParser.parse(texts, allowBillDetail = settings.recordBillDetailPage)
            }

            EcommerceScreenParser.isSupportedPackage(pkg) -> {
                if (!settings.listenEcommerce) null
                else EcommerceScreenParser.parse(pkg, texts)
            }

            else -> null
        }

        if (candidate != null) {
            app.coordinator.onCandidateCaptured(candidate, pkg)
            return
        }

        // Offline OCR fallback (Android 11+) for WebView/Flutter/Canvas payment screens with sparse Accessibility nodes
        if (settings.autoOcrFallbackEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            texts.size < 4
        ) {
            val now = System.currentTimeMillis()
            if (now - lastAutoOcrMs > 4_000L) {
                lastAutoOcrMs = now
                triggerOcrScreenCapture(
                    sourcePackageHint = pkg,
                    strictContext = true,
                    showFeedback = false
                )
            }
        }
    }

    fun triggerOcrScreenCapture(
        sourcePackageHint: String = "",
        strictContext: Boolean = false,
        showFeedback: Boolean = true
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
                                    bypassEnabledCheck = !strictContext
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
            collectVisibleTexts(root, lines, depth = 0, includeViewId = true)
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
        includeViewId: Boolean = false
    ) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_NODES) return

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
            if (out.size >= MAX_NODES) break
            val child = node.getChild(i) ?: continue
            collectVisibleTexts(child, out, depth + 1, includeViewId)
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
        private const val MAX_DEPTH = 22
        private const val MAX_NODES = 240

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
            svc.triggerOcrScreenCapture(strictContext = false, showFeedback = true)
            return true
        }

        fun refreshShakeSetting() {
            instanceRef?.get()?.syncShakeSetting()
        }
    }
}
