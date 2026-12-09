package com.pocket.autoledger.util

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import java.util.concurrent.atomic.AtomicBoolean
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.util.Locale

enum class VoiceListenState {
    IDLE,
    STARTING,
    LISTENING,
    FINALIZING
}

/**
 * Hold-to-speak streaming Android SpeechRecognizer wrapper (WeChat/QQ voice-to-text style):
 * - Unlimited duration while user keeps holding the Mic button: if the OS engine finishes a
 *   segment or hits silence timeout while still held, the committed text is preserved in
 *   [accumulatedText] and recognition seamlessly continues without dropping state.
 * - Streams live [accumulatedText + currentPartial] directly into the input box via [onLiveTextChanged].
 * - Stops ONLY when [releaseHold] or [cancel] is called (with a 1.2s finalizing grace window
 *   so trailing words are never cut off).
 * - Hardened for Xiaomi HyperOS: distinguishes app RECORD_AUDIO permission from system
 *   "系统语音引擎" (com.xiaomi.mibrain.speech) rejection, never triggers the broken "似乎出错了呢 (2)" dialog.
 */
class VoiceRecognizerHelper(
    private val context: Context,
    private val onStateChanged: (VoiceListenState) -> Unit,
    private val onRmsChanged: (Float) -> Unit,
    private val onLiveTextChanged: (fullRecognizedText: String) -> Unit,
    private val onHoldFinished: (finalRecognizedText: String) -> Unit,
    private val onError: (
        message: String,
        suggestImeVoice: Boolean,
        rejectedEnginePackage: String?
    ) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var state: VoiceListenState = VoiceListenState.IDLE

    private var isHolding = false
    private val accumulatedText = StringBuilder()
    private var latestPartial = ""

    private var sessionToken = 0
    private var remainingCandidates: ArrayDeque<ComponentName?> = ArrayDeque()
    private var workingComponent: ComponentName? = null
    private var hasVerifiedWorkingComponent = false
    private var currentComponent: ComponentName? = null
    private var readyReceived = false

    private var startupWatchdog: Runnable? = null
    private var finalizingWatchdog: Runnable? = null
    private var restartRunnable: Runnable? = null
    private var lastRmsEmitMs = 0L
    private var holdStartedAtMs = 0L
    private var consecutiveEmptyRestarts = 0
private var holdFinished = AtomicBoolean(true)

private fun finishOnce(text: String) {
    if (holdFinished.compareAndSet(false, true)) onHoldFinished(text)
}
    fun hasAppMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Called immediately when the user presses and holds the Mic button.
     */
    fun startHold() {
        mainHandler.post {
            sessionToken++
            clearAllTimers()
            releaseRecognizerInternal()
            holdFinished = AtomicBoolean(false)
            if (!hasAppMicPermission()) {
                isHolding = false
                updateState(VoiceListenState.IDLE)
                onError("请先授予麦克风录音权限", false, null)
                return@post
            }

            isHolding = true
            holdStartedAtMs = System.currentTimeMillis()
            consecutiveEmptyRestarts = 0
            lastRmsEmitMs = 0L
            accumulatedText.setLength(0)
            latestPartial = ""

            val queue = ArrayDeque<ComponentName?>()
            if (runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)) {
                queue.addLast(null)
            }
            // Only fall back to preinstalled/system RecognitionServices (never arbitrary untrusted 3rd-party apps)
            val systemCandidates = runCatching {
                val intent = Intent(android.speech.RecognitionService.SERVICE_INTERFACE)
                context.packageManager.queryIntentServices(intent, 0)
                    .mapNotNull { ri ->
                        val si = ri.serviceInfo ?: return@mapNotNull null
                        val isSystem = (si.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                            (si.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                        if (isSystem) ComponentName(si.packageName, si.name) else null
                    }
            }.getOrDefault(emptyList())
            systemCandidates.forEach { cn ->
                if (cn !in queue) queue.addLast(cn)
            }

            if (queue.isEmpty()) {
                isHolding = false
                updateState(VoiceListenState.IDLE)
                onError(
                    "当前系统未安装内置语音引擎，已为你聚焦输入框，请直接使用输入法麦克风说话",
                    true,
                    resolveActiveEnginePackage()
                )
                return@post
            }

            remainingCandidates = queue
            startNextCandidate(keepListeningVisual = false)
        }
    }

    /**
     * Called when the user releases their finger normally.
     * Stops recognition and flushes any trailing words within a short 1.2s grace window.
     */
    fun releaseHold() {
        mainHandler.post {
            if (!isHolding && state == VoiceListenState.IDLE) return@post
            isHolding = false
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null

            when (state) {
                VoiceListenState.STARTING -> {
                    // Released before engine even opened: clean silent stop
                    val text = buildCombinedText()
                    sessionToken++
                    releaseRecognizerInternal()
                    updateState(VoiceListenState.IDLE)
                    onRmsChanged(0f)
                    finishOnce(text)
                }

                VoiceListenState.LISTENING -> {
                    updateState(VoiceListenState.FINALIZING)
                    onRmsChanged(0f)
                    runCatching { recognizer?.stopListening() }

                    val tokenSnapshot = sessionToken
                    val watchdog = Runnable {
                        if (tokenSnapshot == sessionToken && state == VoiceListenState.FINALIZING) {
                            commitPartialIntoAccumulated()
                            val finalText = accumulatedText.toString().trim()
                            releaseRecognizerInternal()
                            updateState(VoiceListenState.IDLE)
                            onLiveTextChanged(finalText)
                            finishOnce(finalText)
                        }
                    }
                    finalizingWatchdog = watchdog
                    mainHandler.postDelayed(watchdog, 1200L)
                }

                VoiceListenState.FINALIZING, VoiceListenState.IDLE -> Unit
            }
        }
    }

    /**
     * Called when the user slides up to cancel OR closes the sheet.
     */
    fun cancel() {
        mainHandler.post {
            isHolding = false
            holdFinished.set(true)
            sessionToken++
            accumulatedText.setLength(0)
            latestPartial = ""
            remainingCandidates.clear()
            clearAllTimers()
            releaseRecognizerInternal()
            updateState(VoiceListenState.IDLE)
            onRmsChanged(0f)
        }
    }

    fun destroy() {
        mainHandler.post {
            isHolding = false
            holdFinished.set(true)
            sessionToken++
            accumulatedText.setLength(0)
            latestPartial = ""
            remainingCandidates.clear()
            clearAllTimers()
            releaseRecognizerInternal()
            state = VoiceListenState.IDLE
        }
    }

    private fun startNextCandidate(keepListeningVisual: Boolean) {
        releaseRecognizerInternal()
        if (!isHolding) {
            updateState(VoiceListenState.IDLE)
            return
        }

        if (remainingCandidates.isEmpty()) {
            isHolding = false
            updateState(VoiceListenState.IDLE)
            val enginePkg = resolveActiveEnginePackage()
            onError(
                "手机自带「系统语音引擎」自身未授权（不是 HarvestBill 没权限）。可直接用输入法麦克风说话，或点右侧去授权语音引擎",
                true,
                enginePkg
            )
            return
        }

        val candidate = remainingCandidates.removeFirst()
        currentComponent = candidate
        readyReceived = false
        val myToken = ++sessionToken

        runCatching {
            val sr = if (candidate == null) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context, candidate)
            }
            sr.setRecognitionListener(createListener(myToken))
            recognizer = sr
            if (!keepListeningVisual) {
                updateState(VoiceListenState.STARTING)
            }
            sr.startListening(buildHoldRecognizerIntent())

            val watchdog = Runnable {
                if (myToken == sessionToken && !readyReceived && isHolding) {
                    releaseRecognizerInternal()
                    if (remainingCandidates.isNotEmpty()) {
                        startNextCandidate(keepListeningVisual = keepListeningVisual)
                    } else {
                        isHolding = false
                        updateState(VoiceListenState.IDLE)
                        onError(
                            "系统语音引擎响应超时，已为你聚焦输入框，可直接点输入法麦克风说话",
                            true,
                            resolveActiveEnginePackage()
                        )
                    }
                }
            }
            startupWatchdog = watchdog
            mainHandler.postDelayed(watchdog, 2500L)
        }.onFailure {
            releaseRecognizerInternal()
            if (remainingCandidates.isNotEmpty()) {
                startNextCandidate(keepListeningVisual = keepListeningVisual)
            } else {
                isHolding = false
                updateState(VoiceListenState.IDLE)
                onError(
                    "系统语音引擎暂不可用，已为你聚焦输入框，可直接使用输入法语音说话",
                    true,
                    resolveActiveEnginePackage()
                )
            }
        }
    }

    private fun scheduleSeamlessContinue(delayMs: Long = 100L) {
        if (!isHolding) return
        // Safety cap (3 minutes continuous hold) prevents orphaned background CPU drain
        if (System.currentTimeMillis() - holdStartedAtMs > MAX_CONTINUOUS_HOLD_MS) {
            releaseHold()
            return
        }
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            if (!isHolding) return@Runnable
            remainingCandidates = ArrayDeque<ComponentName?>().apply {
                addLast(if (hasVerifiedWorkingComponent) workingComponent else currentComponent)
            }
            startNextCandidate(keepListeningVisual = true)
        }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun buildCombinedText(): String {
        val base = accumulatedText.toString()
        val partial = latestPartial.trim()
        if (base.isBlank()) return partial
        if (partial.isBlank()) return base
        return "$base$partial"
    }

    private fun commitSegment(segment: String) {
        val clean = segment.trim()
        if (clean.isEmpty()) return
        if (accumulatedText.isNotEmpty()) {
            val lastChar = accumulatedText.last()
            if (lastChar !in charArrayOf('，', '。', '、', ',', '.', ' ')) {
                accumulatedText.append('，')
            }
        }
        accumulatedText.append(clean)
        latestPartial = ""
        onLiveTextChanged(accumulatedText.toString())
    }

    private fun commitPartialIntoAccumulated() {
        if (latestPartial.isNotBlank()) {
            commitSegment(latestPartial)
        }
    }

    private fun updateState(newState: VoiceListenState) {
        if (state != newState) {
            state = newState
            onStateChanged(newState)
        }
    }

    private fun clearAllTimers() {
        startupWatchdog?.let { mainHandler.removeCallbacks(it) }
        startupWatchdog = null
        finalizingWatchdog?.let { mainHandler.removeCallbacks(it) }
        finalizingWatchdog = null
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private fun releaseRecognizerInternal() {
        startupWatchdog?.let { mainHandler.removeCallbacks(it) }
        startupWatchdog = null
        val sr = recognizer ?: return
        sessionToken++
        recognizer = null
        runCatching { sr.cancel() }
        runCatching { sr.destroy() }
    }


    private fun resolveActiveEnginePackage(): String? {
        currentComponent?.packageName?.let { return it }
        runCatching {
            val configured = Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            if (!configured.isNullOrBlank()) {
                val pkg = configured.substringBefore('/').trim()
                if (pkg.isNotEmpty()) return pkg
            }
        }
        return if (HyperOsHelper.isXiaomiDevice()) XIAOMI_SPEECH_ENGINE_PKG else null
    }

    private fun createListener(token: Int): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (token != sessionToken) return
            startupWatchdog?.let { mainHandler.removeCallbacks(it) }
            startupWatchdog = null
            readyReceived = true
            workingComponent = currentComponent
            hasVerifiedWorkingComponent = true
            remainingCandidates.clear()
            if (isHolding) {
                updateState(VoiceListenState.LISTENING)
            }
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            if (token != sessionToken || state != VoiceListenState.LISTENING) return
            // Throttle RMS UI updates to ~12Hz (80ms) to avoid 60-100Hz Compose recomposition heat
            val now = System.currentTimeMillis()
            if (now - lastRmsEmitMs < 80L) return
            lastRmsEmitMs = now
            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            onRmsChanged(norm)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (token != sessionToken) return
            // While user is STILL holding their finger down, do NOT drop UI — wait for onResults and seamlessly continue!
            if (!isHolding && state == VoiceListenState.LISTENING) {
                updateState(VoiceListenState.FINALIZING)
                onRmsChanged(0f)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (token != sessionToken) return
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotBlank()) {
                latestPartial = partial
                onLiveTextChanged(buildCombinedText())
            }
        }

        override fun onResults(results: Bundle?) {
            if (token != sessionToken) return
            finalizingWatchdog?.let { mainHandler.removeCallbacks(it) }
            finalizingWatchdog = null

            val best = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
                .ifBlank { latestPartial.trim() }

            if (best.isNotBlank()) {
                consecutiveEmptyRestarts = 0
                commitSegment(best)
            } else {
                latestPartial = ""
            }

            releaseRecognizerInternal()

            if (isHolding) {
                // Unlimited hold-to-speak: user is still holding, seamlessly keep listening!
                scheduleSeamlessContinue(delayMs = 100L)
            } else {
                updateState(VoiceListenState.IDLE)
                onRmsChanged(0f)
                finishOnce(accumulatedText.toString().trim())
            }
        }

        override fun onError(error: Int) {
            if (token != sessionToken) return
            finalizingWatchdog?.let { mainHandler.removeCallbacks(it) }
            finalizingWatchdog = null
            releaseRecognizerInternal()

            // If partial text was captured, keep it!
            val hadPartial = latestPartial.isNotBlank()
            commitPartialIntoAccumulated()

            // Unlimited hold-to-speak: if engine hit silence/no-match while finger is STILL held down,
            // seamlessly restart with 400ms backoff (prevents tight CPU spin loops on noisy OEM engines!)
            if (isHolding && readyReceived &&
                (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            ) {
                consecutiveEmptyRestarts = if (hadPartial) 0 else consecutiveEmptyRestarts + 1
                if (consecutiveEmptyRestarts <= 6) {
                    scheduleSeamlessContinue(delayMs = 400L)
                    return
                }
            }

            // If user already released and engine timed out with no extra trailing words, finish cleanly!
            if (!isHolding &&
                (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_CLIENT)
            ) {
                updateState(VoiceListenState.IDLE)
                onRmsChanged(0f)
                finishOnce(accumulatedText.toString().trim())
                return
            }

            // Startup rejection (e.g. Xiaomi HyperOS XiaoAi/MiBrain code 9): try next installed engine
            val isStartupRejection = !readyReceived && (
                error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                    error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_SERVER ||
                    error == SpeechRecognizer.ERROR_AUDIO ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                )
            if (isHolding && isStartupRejection && remainingCandidates.isNotEmpty()) {
                startNextCandidate(keepListeningVisual = false)
                return
            }

            isHolding = false
            updateState(VoiceListenState.IDLE)
            onRmsChanged(0f)

            if (error == SpeechRecognizer.ERROR_CLIENT && readyReceived) {
                finishOnce(accumulatedText.toString().trim())
                return
            }

            val appHasMic = hasAppMicPermission()
            val enginePkg = resolveActiveEnginePackage()

            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    if (!appHasMic) {
                        onError("请先授予麦克风录音权限", false, null)
                    } else {
                        onError(
                            "手机自带「系统语音引擎」自身未授权（不是 HarvestBill 没权限）。可直接用输入法麦克风说话，或点右侧去授权语音引擎",
                            true,
                            enginePkg
                        )
                    }
                }

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                    onError(
                        "系统语音识别网络连接失败，已为你聚焦输入框，可直接使用输入法麦克风说话",
                        true,
                        null
                    )
                }

                SpeechRecognizer.ERROR_AUDIO -> {
                    onError(
                        "系统语音引擎采集受限，已为你聚焦输入框，可直接使用输入法语音说话",
                        true,
                        enginePkg
                    )
                }

                else -> {
                    onError(
                        "系统语音服务暂不可用（错误码 $error），已为你聚焦输入框，可直接点输入法麦克风说话",
                        true,
                        enginePkg
                    )
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    companion object {
        const val XIAOMI_SPEECH_ENGINE_PKG = "com.xiaomi.mibrain.speech"
        private const val MAX_CONTINUOUS_HOLD_MS = 180_000L

        private fun buildHoldRecognizerIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.CHINA.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Generous silence thresholds while user holds the button (plus seamless auto-restart loop)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 15_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 15_000L)
        }
    }
}
