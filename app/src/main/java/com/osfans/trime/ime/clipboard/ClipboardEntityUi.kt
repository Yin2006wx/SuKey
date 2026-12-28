/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import splitties.views.setPaddingDp

class ClipboardEntityUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme
    private var lastColorGen: Long = ColorManager.colorGeneration

    val textView =
        textView {
            minLines = 1
            maxLines = 4
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(0f, 1.18f)
            typeface = theme.fonts.key
            setPaddingDp(10, 8, 10, 8)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(scope.colors.keyTextColor)
        }

    val pin =
        imageView {
            imageDrawable =
                drawable(R.drawable.ic_baseline_push_pin_24)!!.mutate().apply {
                    setTint(scope.colors.hilitedTextColor)
                    alpha = 217
                }
        }

    // The minimum height lives here rather than on the root: the root is a
    // FrameLayout, which leaves a single match_parent child at its wrapped
    // height, so one-line entries would sit at the top of the row.
    val layout =
        constraintLayout {
            minHeight = dp(38)
            add(
                textView,
                lParams(matchParent, wrapContent) {
                    centerVertically()
                },
            )
            add(
                pin,
                lParams(dp(12), dp(12)) {
                    bottomOfParent(dp(4))
                    endOfParent(dp(5))
                },
            )
        }

    private fun buildCardBackground(): RippleDrawable {
        val colors = scope.colors
        val cornerPx = ctx.dp(theme.style.roundCorner.coerceAtLeast(10f))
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

    override val root =
        GestureFrame(ctx).apply {
            isClickable = true
            background = buildCardBackground()
            add(layout, lParams(matchParent, wrapContent))
            layoutParams = lParams(matchParent, wrapContent)
        }

    fun setEntity(
        text: String,
        pinned: Boolean,
    ) {
        textView.text = text
        pin.visibility = if (pinned) View.VISIBLE else View.GONE
        textView.setPaddingDp(10, 8, if (pinned) 22 else 10, 8)
    }

    /** Restyles the row after a scheme switch. */
    fun refreshColors() {
        val colorGen = ColorManager.colorGeneration
        if (lastColorGen == colorGen) return
        lastColorGen = colorGen
        textView.setTextColor(scope.colors.keyTextColor)
        pin.drawable?.mutate()?.setTint(scope.colors.hilitedTextColor)
        root.background = buildCardBackground()
    }
}
