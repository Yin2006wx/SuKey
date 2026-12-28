/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

class LiquidItemUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme
    private var lastColorGen: Long = ColorManager.colorGeneration

    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        textSize = theme.style.keyTextSize
        typeface = theme.fonts.key
        setPaddingDp(6, 4, 6, 4)
        setTextColor(scope.colors.keyTextColor)
    }

    private fun buildTileBackground(): RippleDrawable {
        val colors = scope.colors
        val cornerPx = ctx.dp(theme.style.roundCorner.coerceAtLeast(8f))
        val strokePx = ctx.dp(theme.style.keyBorder.coerceAtLeast(1))
        val shape =
            GradientDrawable().apply {
                this.shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(colors.keyBackColor)
                setStroke(strokePx, colors.keyBorderColor)
            }
        val mask =
            GradientDrawable().apply {
                this.shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(Color.WHITE)
            }
        val rippleColor = ColorUtils.setAlphaComponent(colors.keyTextColor, 32)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), shape, mask)
    }

    private val content = constraintLayout {
        background = buildTileBackground()
        add(
            mainText,
            lParams(wrapContent, wrapContent) {
                centerInParent()
            },
        )
    }

    override val root = view(::GestureFrame) {
        add(content, lParams(matchParent, matchParent))
    }

    /** Restyles the item after a scheme switch. */
    fun refreshColors() {
        val colorGen = ColorManager.colorGeneration
        if (lastColorGen == colorGen) return
        lastColorGen = colorGen
        mainText.setTextColor(scope.colors.keyTextColor)
        content.background = buildTileBackground()
    }
}
