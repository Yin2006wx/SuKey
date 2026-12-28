/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import com.google.android.material.color.MaterialColors
import splitties.views.dsl.core.Ui

/**
 * Safely resolves a Material 3 theme color attribute, supporting both direct color
 * values and ColorStateList XML references (which Splitties' `styledColor` rejects).
 */
@ColorInt
fun Context.resolveThemeColor(
    @AttrRes attr: Int,
    @ColorInt fallback: Int = Color.GRAY,
): Int = MaterialColors.getColor(this, attr, fallback)

@ColorInt
fun View.resolveThemeColor(
    @AttrRes attr: Int,
    @ColorInt fallback: Int = Color.GRAY,
): Int = context.resolveThemeColor(attr, fallback)

@ColorInt
fun Ui.resolveThemeColor(
    @AttrRes attr: Int,
    @ColorInt fallback: Int = Color.GRAY,
): Int = ctx.resolveThemeColor(attr, fallback)
