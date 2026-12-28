/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.data.theme.model.GeneralStyle
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.baselineToBaselineOf
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.bottomToTopOf
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.topToBottomOf
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.horizontalPadding

class CandidateItemUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme
        get() = scope.theme

    private val textSize = theme.style.candidateTextSize
    private val commentSize = theme.style.commentTextSize

    // Read at use time so a scheme switch re-binds rows with the new colors.
    private val textColor: Int get() = scope.colors.candidateTextColor
    private val commentColor: Int get() = scope.colors.commentTextColor
    private val hlCommentColor: Int get() = scope.colors.hilitedCommentTextColor
    private val hlTextColor: Int get() = scope.colors.hilitedCandidateTextColor
    private val hlBackColor: Int get() = scope.colors.hilitedCandidateBackColor

    private val commentPosition = theme.style.commentPosition
    private val commentVerticalBias = theme.style.commentVerticalBias
    private val candidateTextVerticalBias = theme.style.candidateTextVerticalBias

    private val text =
        view(::AutoScaleTextView) {
            id = View.generateViewId()
            this.textSize = this@CandidateItemUi.textSize
            typeface = theme.fonts.candidate
            isSingleLine = true
            gravity = gravityCenter
            scaleMode = AutoScaleTextView.Mode.Proportional
        }

    private val comment =
        view(::AutoScaleTextView) {
            id = View.generateViewId()
            this.textSize = commentSize
            typeface = theme.fonts.comment
            isSingleLine = true
            gravity = gravityCenter
            scaleMode = AutoScaleTextView.Mode.Proportional
        }

    private val content = constraintLayout {
        horizontalPadding = dp(theme.style.candidatePadding)
        when (commentPosition) {
            GeneralStyle.CommentPosition.RIGHT -> {
                add(
                    text,
                    lParams(wrapContent, wrapContent) {
                        centerVertically()
                        startOfParent()
                        endToStartOf(comment)
                        horizontalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED
                    },
                )
                add(
                    comment,
                    lParams(wrapContent, wrapContent) {
                        startToEndOf(text, ctx.dp(1))
                        endOfParent()
                        baselineToBaselineOf(text)
                        horizontalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED
                    },
                )
            }

            GeneralStyle.CommentPosition.TOP -> {
                add(
                    text,
                    lParams(wrapContent, matchConstraints) {
                        centerHorizontally()
                        bottomOfParent()
                        topToBottomOf(comment)
                    },
                )
                add(
                    comment,
                    lParams(wrapContent, matchConstraints) {
                        matchConstraintPercentHeight = 0.4f
                        topOfParent()
                        centerHorizontally()
                        bottomToTopOf(text)
                    },
                )
            }

            GeneralStyle.CommentPosition.OVERLAY -> {
                add(
                    text,
                    lParams(wrapContent, wrapContent) {
                        centerInParent()
                        verticalBias = candidateTextVerticalBias
                    },
                )
                add(
                    comment,
                    lParams(wrapContent, wrapContent) {
                        centerInParent()
                        verticalBias = commentVerticalBias
                    },
                )
            }
        }
    }

    private val contentDrawable = GradientDrawable()
    private val maskDrawable = GradientDrawable().apply { setColor(Color.WHITE) }
    private var cachedHlBackColor: Int = hlBackColor
    private val rippleDrawable = RippleDrawable(ColorStateList.valueOf(cachedHlBackColor), contentDrawable, maskDrawable)
    private var cachedRawCornerRadius: Float = Float.NaN
    private var cachedHighlighted: Boolean? = null
    private var cachedTextColor: Int = 0
    private var hasTextColor = false
    private var cachedCommentColor: Int = 0
    private var hasCommentColor = false
    private var cachedText: String? = null
    private var cachedComment: String? = null
    private var cachedCommentVisible: Boolean? = null

    /**
     * candidate long press feedback is handled by `showCandidateActionMenu`
     */
    override val root = view(::GestureFrame) {
        add(
            content,
            lParams(wrapContent, dp(theme.style.candidateViewHeight)) {
                gravity = gravityCenter
            },
        )
    }

    init {
        content.background = rippleDrawable
    }

    @SuppressLint("UseKtx")
    fun update(
        item: CandidateProto,
        highlighted: Boolean,
    ) {
        val tColor = if (highlighted) hlTextColor else textColor
        val cColor = if (highlighted) hlCommentColor else commentColor
        val rawCornerRadius = theme.style.candidateCornerRadius
        val currentHlBackColor = hlBackColor

        if (rawCornerRadius != cachedRawCornerRadius) {
            cachedRawCornerRadius = rawCornerRadius
            val cornerRadius = ctx.dp(rawCornerRadius)
            contentDrawable.cornerRadius = cornerRadius
            maskDrawable.cornerRadius = cornerRadius
        }

        val hlBackColorChanged = currentHlBackColor != cachedHlBackColor
        if (hlBackColorChanged) {
            cachedHlBackColor = currentHlBackColor
            rippleDrawable.setColor(ColorStateList.valueOf(currentHlBackColor))
        }

        if (highlighted != cachedHighlighted || (highlighted && hlBackColorChanged)) {
            cachedHighlighted = highlighted
            contentDrawable.setColor(if (highlighted) currentHlBackColor else Color.TRANSPARENT)
        }

        if (cachedText != item.text) {
            cachedText = item.text
            text.text = item.text
        }
        if (!hasTextColor || tColor != cachedTextColor) {
            hasTextColor = true
            cachedTextColor = tColor
            text.setTextColor(tColor)
        }

        val commentText = item.comment
        val hasComment = commentText.isNotEmpty()
        if (cachedCommentVisible != hasComment) {
            cachedCommentVisible = hasComment
            comment.isVisible = hasComment
        }
        if (hasComment && cachedComment != commentText) {
            cachedComment = commentText
            comment.text = commentText
        } else if (!hasComment && cachedComment != null) {
            cachedComment = null
            comment.text = ""
        }
        if (hasComment && (!hasCommentColor || cColor != cachedCommentColor)) {
            hasCommentColor = true
            cachedCommentColor = cColor
            comment.setTextColor(cColor)
        }
    }
}
