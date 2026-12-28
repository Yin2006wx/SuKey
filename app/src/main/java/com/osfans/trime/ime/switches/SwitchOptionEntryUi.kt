/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.switches

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.imageDrawable

class SwitchOptionEntryUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme
    private var currentActive: Boolean = false
    private var isStaticEntry: Boolean = true
    private var lastSurfaceColorGen: Long = Long.MIN_VALUE
    private var lastSurfaceActive: Boolean? = null

    val icon =
        imageView {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

    val textIcon =
        view(::AutoScaleTextView) {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            gravity = gravityCenter
            maxLines = 1
            typeface = semiBoldTypeface(typeface)
        }

    val label =
        textView {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = gravityCenter
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

    private val activeIndicator =
        view(::View) {
            visibility = View.GONE
        }

    private val contentColumn =
        verticalLayout {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            add(icon, lParams(dp(20), dp(20)))
            add(textIcon, lParams(matchParent, dp(22)))
            add(
                label,
                lParams(matchParent, wrapContent) {
                    topMargin = dp(4)
                },
            )
        }

    val bkg =
        constraintLayout {
            minHeight = dp(60)
            add(
                contentColumn,
                lParams(matchConstraints, wrapContent) {
                    startOfParent()
                    endOfParent()
                    topOfParent()
                    bottomOfParent()
                },
            )
            add(
                activeIndicator,
                lParams(dp(5), dp(5)) {
                    topOfParent(dp(6))
                    endOfParent(dp(6))
                },
            )
        }

    override val root =
        object : GestureFrame(ctx) {
            init {
                setPadding(dp(4), dp(4), dp(4), dp(4))
                minimumHeight = dp(68)
                add(bkg, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                layoutParams = ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }

    private fun semiBoldTypeface(base: Typeface?): Typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Typeface.create(base, 600, false)
    } else {
        Typeface.create(base, Typeface.BOLD)
    }

    private fun resolveCardSurface(active: Boolean) {
        val colorGen = ColorManager.colorGeneration
        if (lastSurfaceColorGen == colorGen && lastSurfaceActive == active) return
        lastSurfaceColorGen = colorGen
        lastSurfaceActive = active

        val colors = scope.colors
        val baseBack = colors.keyBackColor
        val baseBorder = colors.keyBorderColor
        val accent = colors.hilitedTextColor
        val cornerPx = ctx.dp(theme.style.roundCorner.coerceAtLeast(10f))
        val strokePx = ctx.dp(theme.style.keyBorder.coerceAtLeast(1))

        val fillColor =
            if (active && Color.alpha(baseBack) == 255 && Color.alpha(accent) == 255) {
                ColorUtils.blendARGB(baseBack, accent, 0.12f)
            } else {
                baseBack
            }

        val borderColor =
            if (active && Color.alpha(baseBorder) == 255 && Color.alpha(accent) == 255) {
                ColorUtils.blendARGB(baseBorder, accent, 0.45f)
            } else {
                baseBorder
            }

        val shape =
            GradientDrawable().apply {
                this.shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(fillColor)
                setStroke(strokePx, borderColor)
            }
        val mask =
            GradientDrawable().apply {
                this.shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(Color.WHITE)
            }
        val rippleColor = ColorUtils.setAlphaComponent(colors.keyTextColor, 36)
        bkg.background = RippleDrawable(ColorStateList.valueOf(rippleColor), shape, mask)

        activeIndicator.background =
            GradientDrawable().apply {
                this.shape = GradientDrawable.OVAL
                setColor(accent)
            }
    }

    private fun primaryTextColor(): Int = scope.colors.keyTextColor

    private fun secondaryTextColor(): Int = scope.colors.keySymbolColor

    /** Restyles the tile after a scheme switch; icon/text colors are re-applied on bind. */
    fun refreshColors() {
        resolveCardSurface(currentActive)
        val primary = primaryTextColor()
        label.setTextColor(if (isStaticEntry) primary else secondaryTextColor())
        textIcon.setTextColor(primary)
        icon.drawable?.mutate()?.setTint(primary)
    }

    fun setEntry(entry: SwitchOptionEntry) {
        val primaryColor = primaryTextColor()
        val secondaryColor = secondaryTextColor()
        when (entry) {
            is SwitchOptionEntry.Static -> {
                isStaticEntry = true
                currentActive = false
                resolveCardSurface(active = false)
                activeIndicator.visibility = View.GONE
                icon.visibility = View.VISIBLE
                textIcon.visibility = View.GONE
                icon.imageDrawable = ctx.drawable(entry.icon)?.mutate()?.apply {
                    setTint(primaryColor)
                }
                label.text = entry.label
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                label.setTextColor(primaryColor)
                label.typeface = Typeface.DEFAULT
            }

            is SwitchOptionEntry.Custom -> {
                isStaticEntry = false
                currentActive = entry.isActive
                resolveCardSurface(active = entry.isActive)
                activeIndicator.visibility = if (entry.isActive) View.VISIBLE else View.GONE
                icon.visibility = View.GONE
                textIcon.visibility = View.VISIBLE
                textIcon.text = entry.currentState
                textIcon.setTextColor(primaryColor)
                label.text =
                    when {
                        entry.isMultiOption -> ctx.getString(R.string.switch_multi_option_hint)
                        !entry.alternateState.isNullOrEmpty() -> "→ ${entry.alternateState}"
                        else -> ""
                    }
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                label.setTextColor(secondaryColor)
                label.typeface = Typeface.DEFAULT
            }
        }
    }
}
