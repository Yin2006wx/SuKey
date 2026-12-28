/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.popup.PopupAction
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.util.sp
import splitties.dimensions.dp

@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class KeyView(
    context: Context,
    private val theme: Theme,
    private val key: Key,
    private val keyboard: Keyboard,
    private val keyboardView: KeyViewHost,
    private val keyboardActionListener: KeyboardActionListener,
) : GestureFrame(context) {

    private val service: TrimeInputMethodService
        get() = keyboardView.service

    private val popup: PopupDelegate
        get() = keyboardView.popup

    private val deletedTextBuffer = ArrayDeque<String>()

    // The Android view id is only a view identifier; popup/combo bookkeeping
    // needs the key's index within its keyboard, which is tracked separately.
    private val keyIndex: Int get() = key.index

    private var keyPressed = false
    override fun isPressed(): Boolean = keyPressed

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private var cachedIcon: IconicsDrawable? = null
    private var cachedIconName: String? = null

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()

    private val labelFontMetrics = Paint.FontMetrics()
    private var labelMetricsSize = Float.NaN
    private val symbolFontMetrics = Paint.FontMetrics()
    private var symbolMetricsSize = Float.NaN
    private val hintFontMetrics = Paint.FontMetrics()
    private var hintMetricsSize = Float.NaN

    private var cachedSymbolLabel: String? = null
    private var cachedSymbolLines: List<String> = emptyList()
    private var cachedHintLabel: String? = null
    private var cachedHintLines: List<String> = emptyList()

    private var iconColorFilter: PorterDuffColorFilter? = null
    private var iconColorFilterColor = 0

    // Draw-path caches to keep onDraw() allocation-free and avoid redundant dp/sp conversions
    private var lastBackgroundDrawable: Drawable? = null
    private var lastRoundCorner: Float = Float.NaN
    private var lastRoundCornerPx: Float = 0f
    private var lastBorderWidth: Int = -1
    private var lastBorderWidthPx: Int = 0
    private var lastBorderColor: Int = 0
    private var lastAppliedBorderWidthPx: Int = -1
    private var lastBgWidth: Int = -1
    private var lastBgHeight: Int = -1
    private var lastBgPadLeft: Int = -1
    private var lastBgPadTop: Int = -1
    private var lastBgPadRight: Int = -1
    private var lastBgPadBottom: Int = -1

    private var cachedLabelSp: Float = Float.NaN
    private var cachedLabelPx: Float = 0f
    private var cachedSymbolSp: Float = Float.NaN
    private var cachedSymbolPx: Float = 0f
    private var cachedHintSp: Float = Float.NaN
    private var cachedHintPx: Float = 0f

    private var resolvedShadowOffsetPx: Float = Float.NaN
    private var resolvedHorizontalInsetPx: Float = Float.NaN
    private var resolvedVerticalInsetPx: Float = Float.NaN
    private var resolvedBandGapPx: Float = Float.NaN

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pressOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val backgroundRect = RectF()

    fun updateBounds() {
        val (x, y) = cachedLocation.also { getLocationInWindow(it) }
        cachedBounds.set(x + key.extraWidthLeft, y, x + width - key.extraWidthRight, y + height)
    }

    init {
        setWillNotDraw(false)
        isRepeatable = key.click?.isRepeatable ?: false
        isSlideCursor = key.click?.isSlideCursor ?: false
        isSlideDelete = key.click?.isSlideDelete ?: false
        hasLongPress = key.hasAction(KeyBehavior.LONG_CLICK) || (key.click?.isModifierKey == true)
        hasDouble = key.hasAction(KeyBehavior.DOUBLE_CLICK)
        hasLazyDouble = key.hasAction(KeyBehavior.LAZY_DOUBLE_CLICK)
        hasPopup = key.popup.isNotEmpty()

        onPress = {
            if (keyboard.firstPressedKeyIndex == -1) keyboard.firstPressedKeyIndex = keyIndex
            setPressedState(true)
            key.getCode(KeyBehavior.CLICK).let { keyboardActionListener.onPress(it) }
            showPopupPreview()
        }

        onRelease = { behavior, isFromLongPress ->
            if (isFromLongPress) {
                if (hasPopup) {
                    val triggerAction = PopupAction.TriggerAction(keyIndex)
                    popup.listener.onPopupAction(triggerAction)
                    triggerAction.outAction?.let { action ->
                        processKeyAction(theme.resolveAction(action), KeyBehavior.LONG_CLICK)
                    }
                    dismissPopupPreview()
                    setPressedState(false)
                } else if (isRepeatable) {
                    if (behavior == KeyBehavior.CLICK) {
                        key.getAction(KeyBehavior.CLICK)?.let { processKeyAction(it, KeyBehavior.CLICK) }
                    } else {
                        setPressedState(false)
                        dismissPopupPreview()
                    }
                }
            } else {
                when (behavior) {
                    KeyBehavior.CLICK -> {
                        val pressedIdx = keyboard.firstPressedKeyIndex
                        val actionBehavior = if (pressedIdx != -1 && pressedIdx != keyIndex) KeyBehavior.COMBO else behavior
                        key.getAction(actionBehavior)?.let { processKeyAction(it, actionBehavior) }
                    }

                    KeyBehavior.DOUBLE_CLICK, KeyBehavior.LAZY_DOUBLE_CLICK,
                    KeyBehavior.SWIPE_UP, KeyBehavior.SWIPE_DOWN, KeyBehavior.SWIPE_LEFT, KeyBehavior.SWIPE_RIGHT,
                    ->
                        key.getAction(behavior)?.let { processKeyAction(it, behavior) }

                    else -> {}
                }

                setPressedState(false)
                dismissPopupPreview()
            }
            if (!isFromLongPress || behavior != KeyBehavior.CLICK) {
                if (keyboard.firstPressedKeyIndex == keyIndex) keyboard.firstPressedKeyIndex = -1
            }
        }

        onSwipe = { direction ->
            setPressedState(true)
            showPopupPreview(direction)
        }

        onSlide = { delta, _, _ ->
            if (isSlideCursor) {
                when {
                    delta > 0 -> repeat(delta) { keyboardActionListener.onAction(theme.resolveAction("Right"), keyboard) }
                    delta < 0 -> repeat(-delta) { keyboardActionListener.onAction(theme.resolveAction("Left"), keyboard) }
                }
            } else if (isSlideDelete) {
                val ic = service.currentInputConnection
                if (ic != null) {
                    when {
                        delta < 0 -> {
                            repeat(-delta) {
                                val before = ic.getTextBeforeCursor(2, 0) ?: ""
                                if (before.isNotEmpty()) {
                                    val deleteLen =
                                        if (before.length >= 2 &&
                                            Character.isLowSurrogate(before[before.length - 1]) &&
                                            Character.isHighSurrogate(before[before.length - 2])
                                        ) {
                                            2
                                        } else {
                                            1
                                        }
                                    val removed = before.substring(before.length - deleteLen)
                                    deletedTextBuffer.addFirst(removed)
                                    ic.deleteSurroundingText(deleteLen, 0)
                                }
                            }
                        }

                        delta > 0 -> {
                            repeat(delta) {
                                if (deletedTextBuffer.isNotEmpty()) {
                                    ic.commitText(deletedTextBuffer.removeFirst(), 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        onLongClick = {
            if (key.popup.isNotEmpty()) {
                dismissPopupPreview()
                showPopupKeyboard()
            } else if (key.hasAction(KeyBehavior.LONG_CLICK)) {
                key.getAction(KeyBehavior.LONG_CLICK)?.let {
                    processKeyAction(it, KeyBehavior.LONG_CLICK)
                    setPressedState(false)
                    dismissPopupPreview()
                }
            } else if (key.click?.isModifierKey == true) {
                processKeyAction(key.click!!, KeyBehavior.LONG_CLICK)
                setPressedState(false)
                dismissPopupPreview()
            }
        }

        onMove = { x, y, isLongPress ->
            if (isLongPress && hasPopup) {
                popup.listener.onPopupAction(PopupAction.ChangeFocusAction(keyIndex, x - key.extraWidthLeft, y))
            }
        }

        onCancel = {
            deletedTextBuffer.clear()
            if (keyboard.firstPressedKeyIndex == keyIndex) keyboard.firstPressedKeyIndex = -1
            setPressedState(false)
            dismissPopupPreview()
        }
    }

    fun setPressedState(pressed: Boolean) {
        if (keyPressed != pressed) {
            keyPressed = pressed
            if (pressed) {
                key.onPressed()
            } else {
                key.onReleased()
            }
            invalidate()
        }
    }

    private fun processKeyAction(action: KeyAction, behavior: KeyBehavior) {
        if (action.isModifierKey) {
            keyboard.setShiftHooked(false)
            keyboard.clickModifierKey(
                action.isShiftLock xor (behavior == KeyBehavior.LONG_CLICK),
                action.modifierKeyOnMask,
            )
            keyboardView.invalidateAllKeys()
            return
        }

        keyboardActionListener.onAction(action, keyboard)

        val hookArrow = if (keyboardView.hookShiftArrow) {
            when (action.code) {
                in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END -> true
                else -> false
            }
        } else {
            false
        }

        if (hookArrow) {
            // Keep Shift across the selection update caused by the arrow key.
            keyboard.setShiftHooked(keyboard.isShifted)
        } else {
            keyboard.setShiftHooked(false)
            if (keyboard.refreshModifier()) {
                keyboardView.invalidateAllKeys()
            }
        }
    }

    private fun showPopupKeyboard() {
        val popupKeys = key.popup
        if (popupKeys.isEmpty()) return

        popup.listener.onPopupAction(
            PopupAction.ShowKeyboardAction(keyIndex, popupKeys, popupBounds()),
        )
    }

    private fun showPopupPreview(behavior: KeyBehavior = KeyBehavior.CLICK) {
        if (!keyboardView.popupOnKeyPress) return
        key.getPreviewText(behavior).takeIf { it.isNotEmpty() }?.let { previewText ->
            val context = if (previewText.isIconFont) {
                previewText
            } else {
                String(Character.toChars(previewText.codePointAt(0)))
            }
            popup.listener.onPopupAction(PopupAction.PreviewAction(keyIndex, context, popupBounds()))
        }
    }

    /**
     * Refreshes the bounds instead of reusing the last popup position: moving
     * the floating card translates an ancestor without laying the keys out
     * again.
     */
    private fun popupBounds(): Rect {
        updateBounds()
        return cachedBounds
    }

    private fun dismissPopupPreview() {
        popup.listener.onPopupAction(
            PopupAction.DismissAction(keyIndex),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalWidth = key.width + key.extraWidthLeft + key.extraWidthRight
        val desiredWidth = totalWidth + paddingLeft + paddingRight
        val desiredHeight = key.height + paddingTop + paddingBottom

        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        drawBackground(canvas, key)

        val innerLeft = paddingLeft.toFloat()
        val innerTop = paddingTop.toFloat()
        val innerRight = (width - paddingRight).toFloat()
        val innerBottom = (height - paddingBottom).toFloat()
        val innerWidth = innerRight - innerLeft
        val innerHeight = innerBottom - innerTop
        if (innerWidth <= 0f || innerHeight <= 0f) return

        if (resolvedHorizontalInsetPx.isNaN()) {
            resolvedHorizontalInsetPx = dp(2f)
            resolvedVerticalInsetPx = dp(2f)
            resolvedBandGapPx = dp(1.5f)
        }

        val horizontalInset = resolvedHorizontalInsetPx.coerceAtMost(innerWidth * 0.1f)
        val verticalEdgeInset = resolvedVerticalInsetPx.coerceAtMost(innerHeight * 0.08f)
        val bandGap = resolvedBandGapPx.coerceAtMost(innerHeight * 0.05f)
        val maxTextWidth = (innerWidth - horizontalInset * 2f).coerceAtLeast(1f)
        val availableTotalHeight = (innerHeight - verticalEdgeInset * 2f).coerceAtLeast(1f)

        val label = key.getLabel().let {
            if (it == "enter_labels") keyboardView.labelEnter else it
        }
        val symbol = if (!keyboardView.hideKeySymbol) key.symbolLabel else ""
        val hint = if (!keyboardView.hideKeyHint) key.hint else ""

        val hasLabel = label.isNotEmpty()
        val hasTop = symbol.isNotEmpty()
        val hasBottom = hint.isNotEmpty()

        val auxMaxFraction = when {
            hasLabel && hasTop && hasBottom -> 0.24f
            hasLabel && (hasTop || hasBottom) -> 0.28f
            hasTop && hasBottom -> 0.45f
            else -> 0.90f
        }
        val auxMaxHeight = (availableTotalHeight * auxMaxFraction).coerceAtLeast(1f)

        var topBandHeight = 0f
        var topTextSizePx = 0f
        if (hasTop) {
            val desiredSp = key.symbolTextSize.takeIf { it > 0f } ?: keyboardView.symbolTextSize
            val desiredPx = resolveSymbolPx(desiredSp)
            if (symbol.isIconFont) {
                topTextSizePx = minOf(desiredPx, auxMaxHeight, maxTextWidth).coerceAtLeast(1f)
                topBandHeight = topTextSizePx
            } else {
                val lines = getCachedSymbolLines(symbol)
                topTextSizePx = fitAuxTextSize(
                    lines = lines,
                    desiredSizePx = desiredPx,
                    maxWidth = maxTextWidth,
                    maxHeight = auxMaxHeight,
                    metrics = symbolFontMetrics,
                    isTop = true,
                )
                topBandHeight = (symbolFontMetrics.descent - symbolFontMetrics.ascent) * lines.size
            }
        }

        var bottomBandHeight = 0f
        var bottomTextSizePx = 0f
        if (hasBottom) {
            val desiredSp = key.symbolTextSize.takeIf { it > 0f } ?: keyboardView.symbolTextSize
            val desiredPx = resolveHintPx(desiredSp)
            if (hint.isIconFont) {
                bottomTextSizePx = minOf(desiredPx, auxMaxHeight, maxTextWidth).coerceAtLeast(1f)
                bottomBandHeight = bottomTextSizePx
            } else {
                val lines = getCachedHintLines(hint)
                bottomTextSizePx = fitAuxTextSize(
                    lines = lines,
                    desiredSizePx = desiredPx,
                    maxWidth = maxTextWidth,
                    maxHeight = auxMaxHeight,
                    metrics = hintFontMetrics,
                    isTop = false,
                )
                bottomBandHeight = (hintFontMetrics.descent - hintFontMetrics.ascent) * lines.size
            }
        }

        val labelTopBound = innerTop + verticalEdgeInset + if (hasTop) topBandHeight + bandGap else 0f
        val labelBottomBound = innerBottom - verticalEdgeInset - if (hasBottom) bottomBandHeight + bandGap else 0f
        val availableLabelHeight = (labelBottomBound - labelTopBound).coerceAtLeast(1f)

        if (hasLabel) {
            drawLabelOptical(
                canvas = canvas,
                label = label,
                innerLeft = innerLeft,
                innerWidth = innerWidth,
                maxTextWidth = maxTextWidth,
                labelTopBound = labelTopBound,
                labelBottomBound = labelBottomBound,
                availableLabelHeight = availableLabelHeight,
            )
        }

        if (hasTop) {
            drawAuxOptical(
                canvas = canvas,
                text = symbol,
                isTop = true,
                textSizePx = topTextSizePx,
                innerLeft = innerLeft,
                innerWidth = innerWidth,
                edgeY = innerTop + verticalEdgeInset,
            )
        }

        if (hasBottom) {
            drawAuxOptical(
                canvas = canvas,
                text = hint,
                isTop = false,
                textSizePx = bottomTextSizePx,
                innerLeft = innerLeft,
                innerWidth = innerWidth,
                edgeY = innerBottom - verticalEdgeInset,
            )
        }
    }

    private fun resolveLabelPx(sizeSp: Float): Float {
        if (cachedLabelSp != sizeSp) {
            cachedLabelSp = sizeSp
            cachedLabelPx = if (sizeSp > 0f) sp(sizeSp) else 0f
        }
        return cachedLabelPx
    }

    private fun resolveSymbolPx(sizeSp: Float): Float {
        if (cachedSymbolSp != sizeSp) {
            cachedSymbolSp = sizeSp
            cachedSymbolPx = if (sizeSp > 0f) sp(sizeSp) else 0f
        }
        return cachedSymbolPx
    }

    private fun resolveHintPx(sizeSp: Float): Float {
        if (cachedHintSp != sizeSp) {
            cachedHintSp = sizeSp
            cachedHintPx = if (sizeSp > 0f) sp(sizeSp) else 0f
        }
        return cachedHintPx
    }

    private fun spIfNonZero(value: Float): Float = if (value == 0f) 0f else sp(value)

    private fun getCachedSymbolLines(text: String): List<String> {
        if (cachedSymbolLabel != text) {
            cachedSymbolLines = if ('\n' in text) text.split('\n') else listOf(text)
            cachedSymbolLabel = text
        }
        return cachedSymbolLines
    }

    private fun getCachedHintLines(text: String): List<String> {
        if (cachedHintLabel != text) {
            cachedHintLines = if ('\n' in text) text.split('\n') else listOf(text)
            cachedHintLabel = text
        }
        return cachedHintLines
    }

    private fun updateAuxFontMetrics(
        textSizePx: Float,
        metrics: Paint.FontMetrics,
        isTop: Boolean,
    ) {
        if (isTop) {
            if (symbolMetricsSize != textSizePx) {
                symbolPaint.getFontMetrics(metrics)
                symbolMetricsSize = textSizePx
            }
        } else {
            if (hintMetricsSize != textSizePx) {
                symbolPaint.getFontMetrics(metrics)
                hintMetricsSize = textSizePx
            }
        }
    }

    private fun fitAuxTextSize(
        lines: List<String>,
        desiredSizePx: Float,
        maxWidth: Float,
        maxHeight: Float,
        metrics: Paint.FontMetrics,
        isTop: Boolean,
    ): Float {
        var size = desiredSizePx.coerceAtLeast(1f)
        symbolPaint.typeface = theme.fonts.symbol
        symbolPaint.textSize = size

        var widest = 0f
        for (i in lines.indices) {
            val w = symbolPaint.measureText(lines[i])
            if (w > widest) widest = w
        }
        if (widest > maxWidth && widest > 0f) {
            size = (size * (maxWidth / widest)).coerceAtLeast(1f)
            symbolPaint.textSize = size
        }

        updateAuxFontMetrics(size, metrics, isTop)
        val totalHeight = (metrics.descent - metrics.ascent) * lines.size
        if (totalHeight > maxHeight && totalHeight > 0f) {
            size = (size * (maxHeight / totalHeight)).coerceAtLeast(1f)
            symbolPaint.textSize = size
            updateAuxFontMetrics(size, metrics, isTop)
        }
        return size
    }

    private fun drawBackground(canvas: Canvas, k: Key) {
        val bg = k.getBackgroundDrawable() ?: return
        val left = paddingLeft
        val top = paddingTop
        val right = width - paddingRight
        val bottom = height - paddingBottom
        if (right <= left || bottom <= top) return

        val corner = k.roundCorner
        if (lastRoundCorner != corner) {
            lastRoundCorner = corner
            lastRoundCornerPx = if (corner > 0f) dp(corner) else 0f
        }
        val borderWidth = k.keyBorder
        if (lastBorderWidth != borderWidth) {
            lastBorderWidth = borderWidth
            lastBorderWidthPx = if (borderWidth > 0) dp(borderWidth) else 0
        }
        val borderColor = if (lastBorderWidthPx > 0) k.getBorderColor() else 0

        if (bg is GradientDrawable) {
            val drawableChanged = bg !== lastBackgroundDrawable
            if (drawableChanged || bg.cornerRadius != lastRoundCornerPx) {
                if (lastRoundCornerPx > 0f) bg.cornerRadius = lastRoundCornerPx
            }
            if (drawableChanged ||
                lastBorderColor != borderColor ||
                lastAppliedBorderWidthPx != lastBorderWidthPx
            ) {
                if (lastBorderWidthPx > 0) {
                    bg.setStroke(lastBorderWidthPx, borderColor)
                } else {
                    bg.setStroke(0, 0)
                }
                lastBorderColor = borderColor
                lastAppliedBorderWidthPx = lastBorderWidthPx
            }
        }

        if (bg !== lastBackgroundDrawable ||
            lastBgWidth != width ||
            lastBgHeight != height ||
            lastBgPadLeft != left ||
            lastBgPadTop != top ||
            lastBgPadRight != paddingRight ||
            lastBgPadBottom != paddingBottom
        ) {
            bg.setBounds(left, top, right, bottom)
            lastBackgroundDrawable = bg
            lastBgWidth = width
            lastBgHeight = height
            lastBgPadLeft = left
            lastBgPadTop = top
            lastBgPadRight = paddingRight
            lastBgPadBottom = paddingBottom
        }

        if (bg is GradientDrawable && !keyPressed && paddingBottom >= 1) {
            if (resolvedShadowOffsetPx.isNaN()) {
                resolvedShadowOffsetPx = dp(1f)
            }
            val lipOffset = resolvedShadowOffsetPx.coerceAtMost(paddingBottom.toFloat())
            if (lipOffset > 0f) {
                shadowPaint.color = SHADOW_LIP_COLOR
                backgroundRect.set(
                    left.toFloat(),
                    top + lipOffset,
                    right.toFloat(),
                    bottom + lipOffset,
                )
                canvas.drawRoundRect(backgroundRect, lastRoundCornerPx, lastRoundCornerPx, shadowPaint)
            }
        }

        bg.draw(canvas)

        if (keyPressed && bg is GradientDrawable) {
            val isLightKey = androidx.core.graphics.ColorUtils.calculateLuminance(k.getTextColor()) < 0.5
            pressOverlayPaint.color = if (isLightKey) PRESS_OVERLAY_LIGHT_KEY else PRESS_OVERLAY_DARK_KEY
            backgroundRect.set(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
            canvas.drawRoundRect(backgroundRect, lastRoundCornerPx, lastRoundCornerPx, pressOverlayPaint)
        }
    }

    private fun drawLabelOptical(
        canvas: Canvas,
        label: String,
        innerLeft: Float,
        innerWidth: Float,
        maxTextWidth: Float,
        labelTopBound: Float,
        labelBottomBound: Float,
        availableLabelHeight: Float,
    ) {
        val textColor = key.getTextColor()
        val desiredSp = key.keyTextSize.takeIf { it > 0 }
            ?: if (label.length > 1 && !label.isIconFont) keyboardView.keyLongTextSize else keyboardView.keyTextSize
        var textSize = resolveLabelPx(desiredSp).coerceAtLeast(1f)

        if (label.isIconFont) {
            val iconSize = minOf(textSize, availableLabelHeight, maxTextWidth).toInt().coerceAtLeast(1)
            val centerY = (labelTopBound + labelBottomBound) * 0.5f
            drawIconAt(
                canvas = canvas,
                iconName = label,
                size = iconSize,
                color = textColor,
                centerX = innerLeft + innerWidth * 0.5f + spIfNonZero(key.keyTextOffsetX),
                centerY = centerY + spIfNonZero(key.keyTextOffsetY),
            )
            return
        }

        textPaint.color = textColor
        textPaint.typeface = theme.fonts.key
        textPaint.textSize = textSize
        textPaint.clearShadowLayer()

        val measuredWidth = textPaint.measureText(label)
        if (measuredWidth > maxTextWidth && measuredWidth > 0f) {
            textSize = (textSize * (maxTextWidth / measuredWidth)).coerceAtLeast(1f)
            textPaint.textSize = textSize
        }

        if (labelMetricsSize != textSize) {
            textPaint.getFontMetrics(labelFontMetrics)
            labelMetricsSize = textSize
        }
        val textHeight = labelFontMetrics.descent - labelFontMetrics.ascent
        if (textHeight > availableLabelHeight && textHeight > 0f) {
            textSize = (textSize * (availableLabelHeight / textHeight)).coerceAtLeast(1f)
            textPaint.textSize = textSize
            textPaint.getFontMetrics(labelFontMetrics)
            labelMetricsSize = textSize
        }

        val centerX = innerLeft + innerWidth * 0.5f
        val centerY = (labelTopBound + labelBottomBound) * 0.5f
        val adjustmentY = -(labelFontMetrics.ascent + labelFontMetrics.descent) * 0.5f

        canvas.drawText(
            label,
            centerX + spIfNonZero(key.keyTextOffsetX),
            centerY + adjustmentY + spIfNonZero(key.keyTextOffsetY),
            textPaint,
        )
    }

    private fun drawIconAt(
        canvas: Canvas,
        iconName: String,
        size: Int,
        color: Int,
        centerX: Float,
        centerY: Float,
    ) {
        val halfSize = size / 2f

        val icon = if (cachedIconName == iconName) {
            cachedIcon!!
        } else {
            IconicsDrawable(context, iconName.toIconName()).apply {
                sizeDp = size
            }.also {
                cachedIcon = it
                cachedIconName = iconName
            }
        }

        if (iconColorFilterColor != color || iconColorFilter == null) {
            iconColorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            iconColorFilterColor = color
        }
        icon.colorFilter = iconColorFilter

        icon.setBounds(
            (centerX - halfSize).toInt(),
            (centerY - halfSize).toInt(),
            (centerX + halfSize).toInt(),
            (centerY + halfSize).toInt(),
        )
        icon.draw(canvas)
    }

    private fun drawAuxOptical(
        canvas: Canvas,
        text: String,
        isTop: Boolean,
        textSizePx: Float,
        innerLeft: Float,
        innerWidth: Float,
        edgeY: Float,
    ) {
        val textColor = key.getSymbolColor()
        val offsetX = if (isTop) key.keySymbolOffsetX else key.keyHintOffsetX
        val offsetY = if (isTop) key.keySymbolOffsetY else key.keyHintOffsetY
        val centerX = innerLeft + innerWidth * 0.5f + spIfNonZero(offsetX)

        if (text.isIconFont) {
            val iconSize = textSizePx.toInt().coerceAtLeast(1)
            val centerY = if (isTop) {
                edgeY + iconSize * 0.5f + spIfNonZero(offsetY)
            } else {
                edgeY - iconSize * 0.5f + spIfNonZero(offsetY)
            }
            drawIconAt(canvas, text, iconSize, textColor, centerX, centerY)
            return
        }

        symbolPaint.color = textColor
        symbolPaint.textSize = textSizePx
        symbolPaint.typeface = theme.fonts.symbol

        val lines = if (isTop) getCachedSymbolLines(text) else getCachedHintLines(text)
        val metrics = if (isTop) symbolFontMetrics else hintFontMetrics
        updateAuxFontMetrics(textSizePx, metrics, isTop)
        val lineHeight = metrics.descent - metrics.ascent

        val startBaselineY = if (isTop) {
            edgeY - metrics.ascent + spIfNonZero(offsetY)
        } else {
            val lastBaseline = edgeY - metrics.descent + spIfNonZero(offsetY)
            lastBaseline - (lines.size - 1) * lineHeight
        }

        for (i in lines.indices) {
            val lineY = startBaselineY + lineHeight * i
            canvas.drawText(lines[i], centerX, lineY, symbolPaint)
        }
    }

    companion object {
        private const val SHADOW_LIP_COLOR = 0x22000000
        private const val PRESS_OVERLAY_LIGHT_KEY = 0x10000000
        private const val PRESS_OVERLAY_DARK_KEY = 0x14FFFFFF
    }
}
