/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.daemon.RimeConnection
import com.osfans.trime.daemon.launchOnReady
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.feedback.InputFeedbackManager
import com.osfans.trime.ime.page.InputBarSpec
import com.osfans.trime.ime.page.InputNavigator
import com.osfans.trime.ime.page.InputPage
import com.osfans.trime.ime.page.InputRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.kodein.di.DI
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent
import java.util.Locale

/**
 * [InputPage] for [InputRoute.Voice] providing 100% offline Mandarin voice input via Vosk.
 */
class VoiceInputPage(di: DI) : InputPage(di) {
    override val route: InputRoute
        get() = InputRoute.Voice

    private val service: TrimeInputMethodService by instance()
    private val rime: RimeConnection by instance()
    private val navigator: InputNavigator by instance()
    private val scope: ThemeScope by instance()

    private val modelManager by lazy { VoiceModelManager(context.applicationContext) }

    private val controllerLazy =
        lazy {
            VoiceInputController(
                scope = service.lifecycleScope,
                modelDirProvider = { modelManager.ensureModelReady() },
                recognizerFactory = {
                    VoskOfflineVoiceRecognizer(
                        onModelLoadFailure = { modelManager.invalidateReadyMarker() },
                    )
                },
                audioSourceFactory = { MicAudioSource(context.applicationContext) },
                permissionChecker = { MicAudioSource.hasRecordPermission(context.applicationContext) },
                onCommitText = { text -> commitRecognizedText(text) },
                ioDispatcher = Dispatchers.IO,
            )
        }

    internal val controller: VoiceInputController get() = controllerLazy.value

    private var stateCollectJob: Job? = null
    private var permissionCollectJob: Job? = null
    private var viewCreated = false
    private var lastVisualKey: Int = Int.MIN_VALUE

    private val statusDot =
        View(context).apply {
            val size = context.dp(8)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = context.dp(8)
            }
        }

    private val statusText =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

    private val grantPermissionButton =
        TextView(context).apply {
            text = context.getString(R.string.grant_permission)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
            isVisible = false
            setOnClickListener {
                VoicePermissionActivity.launch(context)
            }
        }

    private val transcriptText =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setLineSpacing(0f, 1.25f)
            gravity = Gravity.START or Gravity.TOP
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }

    private val transcriptScroll =
        ScrollView(context).apply {
            isFillViewport = true
            addView(
                transcriptText,
                LinearLayout.LayoutParams(matchParent, wrapContent),
            )
        }

    private val backButton =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(context.dp(6), 0, context.dp(6), 0)
            setOnClickListener {
                InputFeedbackManager.keyPressVibrate(it)
                controller.stopListeningAsync()
                if (!navigator.back()) {
                    navigator.resetTo(InputRoute.Keyboard)
                }
            }
        }

    private val clearButton =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(context.dp(6), 0, context.dp(6), 0)
            setOnClickListener {
                InputFeedbackManager.keyPressVibrate(it)
                controller.clearTranscriptAsync()
            }
        }

    private val micIcon =
        ImageView(context).apply {
            setImageResource(R.drawable.ic_baseline_mic_24)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

    private val micLabel =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

    private val micButton =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(context.dp(8), context.dp(6), context.dp(10), context.dp(6))
            addView(
                micIcon,
                LinearLayout.LayoutParams(context.dp(18), context.dp(18)).apply {
                    marginEnd = context.dp(4)
                },
            )
            addView(micLabel, LinearLayout.LayoutParams(wrapContent, wrapContent))
            setOnClickListener {
                InputFeedbackManager.keyPressVibrate(it)
                controller.toggleListeningAsync()
            }
        }

    private val commitButton =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(context.dp(6), 0, context.dp(6), 0)
            setOnClickListener {
                InputFeedbackManager.keyPressVibrate(it)
                controller.commitTranscriptAsync { committed ->
                    if (committed.isNotEmpty()) {
                        navigator.resetTo(InputRoute.Keyboard)
                    }
                }
            }
        }

    private val rootView by lazy {
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))

            val headerRow =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(context.dp(2), 0, context.dp(2), context.dp(6))
                    addView(statusDot)
                    addView(
                        statusText,
                        LinearLayout.LayoutParams(0, wrapContent, 1f),
                    )
                    addView(grantPermissionButton, LinearLayout.LayoutParams(wrapContent, wrapContent))
                }
            add(headerRow, lParams(matchParent, wrapContent))

            add(
                transcriptScroll,
                LinearLayout.LayoutParams(matchParent, 0, 1f).apply {
                    bottomMargin = context.dp(8)
                },
            )

            val buttonHeight = context.dp(38)
            val gap = context.dp(6)
            val actionsRow =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        backButton,
                        LinearLayout.LayoutParams(0, buttonHeight, 0.95f).apply {
                            marginEnd = gap
                        },
                    )
                    addView(
                        clearButton,
                        LinearLayout.LayoutParams(0, buttonHeight, 0.85f).apply {
                            marginEnd = gap
                        },
                    )
                    addView(
                        micButton,
                        LinearLayout.LayoutParams(0, buttonHeight, 1.5f).apply {
                            marginEnd = gap
                        },
                    )
                    addView(
                        commitButton,
                        LinearLayout.LayoutParams(0, buttonHeight, 1f),
                    )
                }
            add(actionsRow, lParams(matchParent, wrapContent))
        }
    }

    override fun contentView(): View {
        viewCreated = true
        applyLocalizedLabels()
        applyColors(controller.state.value)
        renderState(controller.state.value)
        return rootView
    }

    override fun barSpec(): InputBarSpec = InputBarSpec(title = context.getString(R.string.offline_voice_input))

    override fun onShown() {
        applyLocalizedLabels()
        stateCollectJob?.cancel()
        stateCollectJob =
            service.lifecycleScope.launch {
                controller.state.collect { state ->
                    renderState(state)
                }
            }
        permissionCollectJob?.cancel()
        permissionCollectJob =
            service.lifecycleScope.launch {
                VoicePermissionActivity.permissionResults.collect { granted ->
                    if (granted) {
                        controller.startListening()
                    }
                }
            }
        val current = controller.state.value
        if (current is VoiceInputState.Idle || current is VoiceInputState.Error) {
            controller.startListening()
        }
    }

    override fun onHidden() {
        stateCollectJob?.cancel()
        stateCollectJob = null
        permissionCollectJob?.cancel()
        permissionCollectJob = null
        if (controllerLazy.isInitialized()) {
            controller.stopListeningAsync()
        }
    }

    override fun onDispose() {
        stateCollectJob?.cancel()
        stateCollectJob = null
        permissionCollectJob?.cancel()
        permissionCollectJob = null
        if (controllerLazy.isInitialized()) {
            controller.releaseAsync()
        }
    }

    override fun refreshColors() {
        if (!viewCreated) return
        lastVisualKey = Int.MIN_VALUE
        applyColors(controller.state.value)
    }

    private fun commitRecognizedText(text: String) {
        if (text.isEmpty()) return
        val commit = {
            rime.launchOnReady { api ->
                api.clearComposition()
            }
            service.commitText(text)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            commit()
        } else {
            service.lifecycleScope.launch(Dispatchers.Main.immediate) {
                commit()
            }
        }
    }

    private fun renderState(state: VoiceInputState) {
        if (!viewCreated) return
        val strings = localizedStrings()
        val isListening = state is VoiceInputState.Listening
        val isLoading = state is VoiceInputState.LoadingModel
        val hasTranscript = state.fullText.isNotEmpty()

        statusText.text =
            when (state) {
                is VoiceInputState.Idle ->
                    if (hasTranscript) strings.readyToCommit else strings.idlePrompt

                is VoiceInputState.LoadingModel -> context.getString(R.string.loading)

                is VoiceInputState.Listening -> strings.listening

                is VoiceInputState.Error ->
                    when (state.error) {
                        VoiceError.PERMISSION_DENIED -> strings.permissionDenied
                        VoiceError.MODEL_LOAD_FAILED -> strings.modelFailed
                        VoiceError.AUDIO_CAPTURE_FAILED -> strings.audioFailed
                        VoiceError.RECOGNIZER_FAILED -> strings.recognizerFailed
                    }
            }

        grantPermissionButton.isVisible =
            state is VoiceInputState.Error && state.error == VoiceError.PERMISSION_DENIED

        val fullText = state.fullText
        if (fullText.isEmpty()) {
            transcriptText.text =
                if (isListening) strings.listeningPlaceholder else strings.emptyPlaceholder
        } else {
            transcriptText.text = fullText
            transcriptScroll.post {
                transcriptScroll.fullScroll(View.FOCUS_DOWN)
            }
        }

        micLabel.text =
            when {
                isListening -> strings.stop
                isLoading -> context.getString(R.string.loading)
                else -> strings.start
            }

        clearButton.isEnabled = hasTranscript
        clearButton.alpha = if (hasTranscript) 1f else 0.45f
        commitButton.isEnabled = hasTranscript
        commitButton.alpha = if (hasTranscript) 1f else 0.45f

        applyColors(state)
    }

    private fun applyColors(state: VoiceInputState) {
        val isListening = state is VoiceInputState.Listening
        val isError = state is VoiceInputState.Error
        val hasTranscript = state.fullText.isNotEmpty()
        val visualKey =
            (if (isListening) 1 else 0) or
                (if (isError) 2 else 0) or
                (if (hasTranscript) 4 else 0)
        if (visualKey == lastVisualKey) return
        lastVisualKey = visualKey

        val colors = scope.colors
        val canvasBg = safeColor("keyboard_back_color", colors.textBackColor)
        val cardBg = safeColor("key_back_color", colors.textBackColor)
        val borderColor = safeColor("key_border_color", colors.borderColor)
        val primaryText = safeColor("key_text_color", colors.textColor)
        val secondaryText = safeColor("key_symbol_color", colors.commentTextColor)
        val offBg = safeColor("off_key_back_color", cardBg)
        val offText = safeColor("off_key_text_color", primaryText)
        val offBorder = safeColor("off_key_border_color", borderColor)
        val accentBg = safeColor("hilited_candidate_back_color", colors.hilitedTextColor)
        val accentText = safeColor("hilited_candidate_text_color", Color.WHITE)
        val hilitedText = safeColor("hilited_text_color", accentBg)
        val isDarkCanvas = ColorUtils.calculateLuminance(canvasBg) < 0.5
        val stopRed = Color.parseColor(if (isDarkCanvas) "#EF4444" else "#DC2626")
        val errorTextColor = Color.parseColor(if (isDarkCanvas) "#F87171" else "#DC2626")
        val pressedOverlay = ColorUtils.setAlphaComponent(accentText, 48)

        rootView.setBackgroundColor(canvasBg)

        val transcriptStroke =
            if (isListening && Color.alpha(borderColor) == 255 && Color.alpha(accentBg) == 255) {
                ColorUtils.blendARGB(borderColor, accentBg, 0.55f)
            } else {
                borderColor
            }
        transcriptScroll.background =
            GradientDrawable().apply {
                setColor(cardBg)
                cornerRadius = context.dp(12f)
                setStroke(context.dp(1), transcriptStroke)
            }

        transcriptText.setTextColor(if (hasTranscript) primaryText else secondaryText)

        val dotColor =
            when {
                isListening -> stopRed
                isError -> errorTextColor
                else -> secondaryText
            }
        statusDot.background =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        statusText.setTextColor(
            when {
                isListening -> hilitedText
                isError -> errorTextColor
                else -> secondaryText
            },
        )

        grantPermissionButton.apply {
            setTextColor(accentText)
            background = pillDrawable(accentBg, borderColor = accentBg, radiusDp = 8f, rippleColor = pressedOverlay)
        }

        val secondaryRipple = ColorUtils.setAlphaComponent(primaryText, 32)
        backButton.apply {
            setTextColor(offText)
            background = pillDrawable(offBg, offBorder, radiusDp = 10f, rippleColor = secondaryRipple)
        }
        clearButton.apply {
            setTextColor(offText)
            background = pillDrawable(offBg, offBorder, radiusDp = 10f, rippleColor = secondaryRipple)
        }

        val micBg = if (isListening) stopRed else safeColor("on_key_back_color", accentBg)
        val micFg = if (isListening) Color.WHITE else safeColor("on_key_text_color", accentText)
        micButton.background = pillDrawable(micBg, micBg, radiusDp = 21f, rippleColor = pressedOverlay)
        micLabel.setTextColor(micFg)
        micIcon.imageTintList = ColorStateList.valueOf(micFg)

        commitButton.apply {
            setTextColor(accentText)
            background = pillDrawable(accentBg, accentBg, radiusDp = 10f, rippleColor = pressedOverlay)
        }
    }

    private fun pillDrawable(
        fillColor: Int,
        borderColor: Int,
        radiusDp: Float,
        rippleColor: Int,
    ): RippleDrawable {
        val content =
            GradientDrawable().apply {
                setColor(fillColor)
                cornerRadius = context.dp(radiusDp)
                setStroke(context.dp(1), borderColor)
            }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, content)
    }

    private fun safeColor(key: String, fallback: Int): Int = runCatching { scope.color(key) }.getOrDefault(fallback)

    private fun applyLocalizedLabels() {
        val strings = localizedStrings()
        backButton.text = strings.backToKeyboard
        backButton.contentDescription = strings.backToKeyboard
        clearButton.text = strings.clear
        clearButton.contentDescription = strings.clear
        commitButton.text = strings.commit
        commitButton.contentDescription = strings.commit
        micButton.contentDescription = strings.start
    }

    private fun localizedStrings(): VoiceStrings {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        return when {
            locale.language == "zh" && (
                locale.country.equals("TW", ignoreCase = true) ||
                    locale.country.equals("HK", ignoreCase = true) ||
                    locale.country.equals("MO", ignoreCase = true) ||
                    locale.script.equals("Hant", ignoreCase = true)
                ) -> VoiceStrings.ZH_TW

            locale.language == "zh" -> VoiceStrings.ZH_CN

            else -> VoiceStrings.EN
        }
    }

    private data class VoiceStrings(
        val idlePrompt: String,
        val readyToCommit: String,
        val listening: String,
        val permissionDenied: String,
        val modelFailed: String,
        val audioFailed: String,
        val recognizerFailed: String,
        val emptyPlaceholder: String,
        val listeningPlaceholder: String,
        val start: String,
        val stop: String,
        val clear: String,
        val commit: String,
        val backToKeyboard: String,
    ) {
        companion object {
            val EN =
                VoiceStrings(
                    idlePrompt = "Offline ready (no network)",
                    readyToCommit = "Ready to commit",
                    listening = "Listening offline…",
                    permissionDenied = "Microphone permission required",
                    modelFailed = "Failed to load offline voice model",
                    audioFailed = "Microphone unavailable",
                    recognizerFailed = "Offline speech recognition error",
                    emptyPlaceholder = "Tap Start to speak offline in Mandarin.",
                    listeningPlaceholder = "Speak now…",
                    start = "Start",
                    stop = "Stop",
                    clear = "Clear",
                    commit = "Commit",
                    backToKeyboard = "Keyboard",
                )

            val ZH_CN =
                VoiceStrings(
                    idlePrompt = "离线语音就绪（无需网络）",
                    readyToCommit = "识别完成，可上屏",
                    listening = "正在离线聆听…",
                    permissionDenied = "需要麦克风权限才能录音",
                    modelFailed = "离线语音模型加载失败",
                    audioFailed = "无法开启麦克风",
                    recognizerFailed = "离线语音识别出错",
                    emptyPlaceholder = "点击“开始”即可离线说话输入中文。",
                    listeningPlaceholder = "请说话…",
                    start = "开始",
                    stop = "停止",
                    clear = "清空",
                    commit = "上屏",
                    backToKeyboard = "键盘",
                )

            val ZH_TW =
                VoiceStrings(
                    idlePrompt = "離線語音就緒（無需網路）",
                    readyToCommit = "辨識完成，可上屏",
                    listening = "正在離線聆聽…",
                    permissionDenied = "需要麥克風權限才能錄音",
                    modelFailed = "離線語音模型載入失敗",
                    audioFailed = "無法開啟麥克風",
                    recognizerFailed = "離線語音辨識出錯",
                    emptyPlaceholder = "點擊「開始」即可離線說話輸入中文。",
                    listeningPlaceholder = "請說話…",
                    start = "開始",
                    stop = "停止",
                    clear = "清空",
                    commit = "上屏",
                    backToKeyboard = "鍵盤",
                )
        }
    }
}
