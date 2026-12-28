/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.osfans.trime.R
import com.osfans.trime.daemon.launchOnReady
import com.osfans.trime.util.InputMethodUtils
import com.osfans.trime.util.navigateWithAnim
import kotlinx.coroutines.launch
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

/**
 * Material 3 minimalist dashboard home for SuKey.
 */
class MainFragment : Fragment() {
    private val viewModel: MainViewModel by activityViewModels()

    private data class SettingRowSpec(
        @StringRes val titleRes: Int,
        @StringRes val subtitleRes: Int,
        @DrawableRes val iconRes: Int,
        val route: NavigationRoute,
    )

    private var statusSubtitleView: TextView? = null
    private var statusActionButton: MaterialButton? = null
    private var statusActivePill: TextView? = null
    private var schemaChipView: TextView? = null

    override fun onStart() {
        super.onStart()
        viewModel.enableTopOptionsMenu()
    }

    override fun onStop() {
        viewModel.disableTopOptionsMenu()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshLiveStatus()
    }

    override fun onDestroyView() {
        statusSubtitleView = null
        statusActionButton = null
        statusActivePill = null
        schemaChipView = null
        super.onDestroyView()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        val scroll =
            NestedScrollView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(matchParent, matchParent)
                isFillViewport = true
                clipToPadding = false
                ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                    val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                    v.updatePadding(bottom = nav.bottom)
                    insets
                }
            }

        val content =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = ViewGroup.LayoutParams(matchParent, wrapContent)
                setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(28))
            }

        content.addView(buildHeroStatusCard(ctx))

        content.addView(buildSectionTitle(ctx, R.string.m3_section_input_appearance))
        content.addView(
            buildGroupedSettingsCard(
                ctx,
                listOf(
                    SettingRowSpec(
                        R.string.schemata,
                        R.string.m3_desc_schemata,
                        R.drawable.ic_round_view_list_24,
                        NavigationRoute.SchemaList,
                    ),
                    SettingRowSpec(
                        R.string.theme,
                        R.string.m3_desc_theme,
                        R.drawable.ic_baseline_color_lens_24,
                        NavigationRoute.Theme,
                    ),
                    SettingRowSpec(
                        R.string.virtual_keyboard,
                        R.string.m3_desc_keyboard,
                        R.drawable.ic_baseline_keyboard_24,
                        NavigationRoute.VirtualKeyboard,
                    ),
                ),
            ),
        )

        content.addView(buildSectionTitle(ctx, R.string.m3_section_data_tools))
        content.addView(
            buildGroupedSettingsCard(
                ctx,
                listOf(
                    SettingRowSpec(
                        R.string.candidates_window,
                        R.string.m3_desc_candidates,
                        R.drawable.ic_baseline_list_alt_24,
                        NavigationRoute.CandidatesWindow,
                    ),
                    SettingRowSpec(
                        R.string.clipboard,
                        R.string.m3_desc_clipboard,
                        R.drawable.ic_clipboard_24,
                        NavigationRoute.Clipboard,
                    ),
                    SettingRowSpec(
                        R.string.user_dictionary,
                        R.string.m3_desc_userdict,
                        R.drawable.ic_baseline_book_24,
                        NavigationRoute.UserDict,
                    ),
                    SettingRowSpec(
                        R.string.profile,
                        R.string.m3_desc_profile,
                        R.drawable.ic_baseline_snippet_folder_24,
                        NavigationRoute.Profile,
                    ),
                ),
            ),
        )

        content.addView(buildSectionTitle(ctx, R.string.m3_section_system))
        content.addView(
            buildGroupedSettingsCard(
                ctx,
                listOf(
                    SettingRowSpec(
                        R.string.general,
                        R.string.m3_desc_general,
                        R.drawable.ic_baseline_tune_24,
                        NavigationRoute.General,
                    ),
                    SettingRowSpec(
                        R.string.advanced,
                        R.string.m3_desc_advanced,
                        R.drawable.ic_baseline_more_horiz_24,
                        NavigationRoute.Advanced,
                    ),
                ),
            ),
        )

        scroll.addView(content)
        refreshLiveStatus()
        return scroll
    }

    private fun buildHeroStatusCard(ctx: Context): MaterialCardView {
        val primaryContainer = m3Color(ctx, com.google.android.material.R.attr.colorPrimaryContainer, R.color.md_theme_primaryContainer)
        val onPrimaryContainer = m3Color(ctx, com.google.android.material.R.attr.colorOnPrimaryContainer, R.color.md_theme_onPrimaryContainer)
        val primary = m3Color(ctx, androidx.appcompat.R.attr.colorPrimary, R.color.md_theme_primary)
        val onPrimary = m3Color(ctx, com.google.android.material.R.attr.colorOnPrimary, R.color.md_theme_onPrimary)
        val surfaceLowest = m3Color(ctx, com.google.android.material.R.attr.colorSurfaceContainerLowest, R.color.md_theme_surfaceContainerLowest)
        val onSurface = m3Color(ctx, com.google.android.material.R.attr.colorOnSurface, R.color.md_theme_onSurface)

        val card =
            MaterialCardView(ctx).apply {
                layoutParams =
                    LinearLayout.LayoutParams(matchParent, wrapContent).apply {
                        bottomMargin = ctx.dp(8)
                    }
                radius = ctx.dp(28f)
                cardElevation = 0f
                strokeWidth = 0
                setCardBackgroundColor(primaryContainer)
            }

        val inner =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.dp(20), ctx.dp(20), ctx.dp(20), ctx.dp(18))
            }

        val headerRow =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

        val iconView =
            ImageView(ctx).apply {
                setImageResource(R.mipmap.ic_app_icon)
                layoutParams =
                    LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)).apply {
                        marginEnd = ctx.dp(14)
                    }
            }

        val titleColumn =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, wrapContent, 1f)
            }

        val appTitle =
            TextView(ctx).apply {
                text = ctx.getString(R.string.trime_app_name)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = semiBoldTypeface(typeface)
                setTextColor(onPrimaryContainer)
            }

        val statusSubtitle =
            TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(onPrimaryContainer)
                alpha = 0.85f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }.also { statusSubtitleView = it }

        titleColumn.addView(appTitle)
        titleColumn.addView(statusSubtitle)

        val activePill =
            TextView(ctx).apply {
                text = ctx.getString(R.string.m3_action_active_badge)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = semiBoldTypeface(typeface)
                setTextColor(onPrimary)
                gravity = Gravity.CENTER
                setPadding(ctx.dp(12), ctx.dp(6), ctx.dp(12), ctx.dp(6))
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = ctx.dp(16f)
                        setColor(primary)
                    }
                isVisible = false
            }.also { statusActivePill = it }

        val actionBtn =
            MaterialButton(ctx).apply {
                cornerRadius = ctx.dp(20)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                insetTop = 0
                insetBottom = 0
                minHeight = ctx.dp(36)
                minimumHeight = ctx.dp(36)
                backgroundTintList = ColorStateList.valueOf(primary)
                setTextColor(onPrimary)
                isVisible = false
            }.also { statusActionButton = it }

        headerRow.addView(iconView)
        headerRow.addView(titleColumn)
        headerRow.addView(activePill)
        headerRow.addView(actionBtn)
        inner.addView(headerRow)

        val chipRow =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams =
                    LinearLayout.LayoutParams(matchParent, wrapContent).apply {
                        topMargin = ctx.dp(14)
                    }
            }

        fun createInfoChip(initialText: String): TextView = TextView(ctx).apply {
            text = initialText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = semiBoldTypeface(typeface)
            setTextColor(onPrimaryContainer)
            setPadding(ctx.dp(10), ctx.dp(5), ctx.dp(10), ctx.dp(5))
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = ctx.dp(12f)
                    setColor(Color.argb(32, Color.red(onPrimaryContainer), Color.green(onPrimaryContainer), Color.blue(onPrimaryContainer)))
                }
        }

        val schemaChip =
            createInfoChip(ctx.getString(R.string.m3_chip_schema, "Rime")).apply {
                layoutParams =
                    LinearLayout.LayoutParams(wrapContent, wrapContent).apply {
                        marginEnd = ctx.dp(8)
                    }
            }.also { schemaChipView = it }

        val voiceChip = createInfoChip(ctx.getString(R.string.m3_chip_offline_voice))
        chipRow.addView(schemaChip)
        chipRow.addView(voiceChip)
        inner.addView(chipRow)

        val actionsRow =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams =
                    LinearLayout.LayoutParams(matchParent, wrapContent).apply {
                        topMargin = ctx.dp(16)
                    }
            }

        fun createQuickButton(
            @StringRes textRes: Int,
            @DrawableRes iconRes: Int,
            marginEndDp: Int,
            onClick: () -> Unit,
        ): MaterialButton = MaterialButton(ctx).apply {
            text = ctx.getString(textRes)
            setIconResource(iconRes)
            iconSize = ctx.dp(16)
            iconPadding = ctx.dp(4)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconTint = ColorStateList.valueOf(onSurface)
            setTextColor(onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            backgroundTintList = ColorStateList.valueOf(surfaceLowest)
            cornerRadius = ctx.dp(18)
            elevation = 0f
            stateListAnimator = null
            insetTop = 0
            insetBottom = 0
            minWidth = 0
            minimumWidth = 0
            setPadding(ctx.dp(8), 0, ctx.dp(8), 0)
            minHeight = ctx.dp(40)
            minimumHeight = ctx.dp(40)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams =
                LinearLayout.LayoutParams(0, ctx.dp(40), 1f).apply {
                    if (marginEndDp > 0) marginEnd = ctx.dp(marginEndDp)
                }
            setOnClickListener { onClick() }
        }

        actionsRow.addView(
            createQuickButton(R.string.test_input, R.drawable.ic_baseline_keyboard_24, 8) {
                (activity as? MainActivity)?.showTestInput()
            },
        )
        actionsRow.addView(
            createQuickButton(R.string.deploy, R.drawable.ic_baseline_refresh_reversed_24, 8) {
                Toast.makeText(ctx, R.string.deploy_progress, Toast.LENGTH_SHORT).show()
                viewModel.rime.launchOnReady { api ->
                    api.deploy()
                    lifecycleScope.launch {
                        if (isAdded) {
                            Toast.makeText(requireContext(), R.string.done, Toast.LENGTH_SHORT).show()
                            refreshLiveStatus()
                        }
                    }
                }
            },
        )
        actionsRow.addView(
            createQuickButton(R.string.schemata, R.drawable.ic_round_view_list_24, 0) {
                findNavController().navigateWithAnim(NavigationRoute.SchemaList)
            },
        )

        inner.addView(actionsRow)
        card.addView(inner)
        return card
    }

    private fun buildSectionTitle(
        ctx: Context,
        @StringRes titleRes: Int,
    ): TextView {
        val primary = m3Color(ctx, androidx.appcompat.R.attr.colorPrimary, R.color.md_theme_primary)
        return TextView(ctx).apply {
            text = ctx.getString(titleRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = semiBoldTypeface(typeface)
            setTextColor(primary)
            layoutParams =
                LinearLayout.LayoutParams(matchParent, wrapContent).apply {
                    topMargin = ctx.dp(16)
                    bottomMargin = ctx.dp(8)
                    marginStart = ctx.dp(8)
                }
        }
    }

    private fun buildGroupedSettingsCard(
        ctx: Context,
        rows: List<SettingRowSpec>,
    ): MaterialCardView {
        val surfaceLow = m3Color(ctx, com.google.android.material.R.attr.colorSurfaceContainerLow, R.color.md_theme_surfaceContainerLow)
        val outlineVariant = m3Color(ctx, com.google.android.material.R.attr.colorOutlineVariant, R.color.md_theme_outlineVariant)

        val card =
            MaterialCardView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent)
                radius = ctx.dp(24f)
                cardElevation = 0f
                strokeWidth = ctx.dp(1)
                strokeColor = outlineVariant
                setCardBackgroundColor(surfaceLow)
            }

        val column =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = ViewGroup.LayoutParams(matchParent, wrapContent)
            }

        rows.forEachIndexed { index, spec ->
            column.addView(buildSettingRow(ctx, spec))
            if (index < rows.lastIndex) {
                column.addView(
                    View(ctx).apply {
                        setBackgroundColor(outlineVariant)
                        layoutParams =
                            LinearLayout.LayoutParams(matchParent, ctx.dp(1)).apply {
                                marginStart = ctx.dp(72)
                                marginEnd = ctx.dp(16)
                            }
                    },
                )
            }
        }

        card.addView(column)
        return card
    }

    private fun buildSettingRow(
        ctx: Context,
        spec: SettingRowSpec,
    ): View {
        val secondaryContainer = m3Color(ctx, com.google.android.material.R.attr.colorSecondaryContainer, R.color.md_theme_secondaryContainer)
        val onSecondaryContainer = m3Color(ctx, com.google.android.material.R.attr.colorOnSecondaryContainer, R.color.md_theme_onSecondaryContainer)
        val onSurface = m3Color(ctx, com.google.android.material.R.attr.colorOnSurface, R.color.md_theme_onSurface)
        val onSurfaceVariant = m3Color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, R.color.md_theme_onSurfaceVariant)

        val rippleAttr = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, rippleAttr, true)

        val row =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setBackgroundResource(rippleAttr.resourceId)
                minimumHeight = ctx.dp(66)
                setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(14), ctx.dp(12))
                setOnClickListener {
                    findNavController().navigateWithAnim(spec.route)
                }
            }

        val iconContainer =
            ImageView(ctx).apply {
                setImageResource(spec.iconRes)
                imageTintList = ColorStateList.valueOf(onSecondaryContainer)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(ctx.dp(10), ctx.dp(10), ctx.dp(10), ctx.dp(10))
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = ctx.dp(14f)
                        setColor(secondaryContainer)
                    }
                layoutParams =
                    LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply {
                        marginEnd = ctx.dp(16)
                    }
            }

        val textColumn =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, wrapContent, 1f)
            }

        val titleView =
            TextView(ctx).apply {
                text = ctx.getString(spec.titleRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = semiBoldTypeface(typeface)
                setTextColor(onSurface)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

        val subtitleView =
            TextView(ctx).apply {
                text = ctx.getString(spec.subtitleRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onSurfaceVariant)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams =
                    LinearLayout.LayoutParams(matchParent, wrapContent).apply {
                        topMargin = ctx.dp(2)
                    }
            }

        textColumn.addView(titleView)
        textColumn.addView(subtitleView)

        val chevron =
            ImageView(ctx).apply {
                setImageResource(R.drawable.ic_baseline_chevron_right_24)
                imageTintList = ColorStateList.valueOf(onSurfaceVariant)
                alpha = 0.7f
                layoutParams =
                    LinearLayout.LayoutParams(ctx.dp(20), ctx.dp(20)).apply {
                        marginStart = ctx.dp(8)
                    }
            }

        row.addView(iconContainer)
        row.addView(textColumn)
        row.addView(chevron)
        return row
    }

    private fun refreshLiveStatus() {
        val ctx = context ?: return
        val enabled = runCatching { InputMethodUtils.checkIsTrimeEnabled() }.getOrDefault(false)
        val selected = runCatching { InputMethodUtils.checkIsTrimeSelected() }.getOrDefault(false)

        when {
            enabled && selected -> {
                statusSubtitleView?.text = ctx.getString(R.string.m3_ime_status_active)
                statusActivePill?.isVisible = true
                statusActionButton?.isVisible = false
            }

            enabled -> {
                statusSubtitleView?.text = ctx.getString(R.string.m3_ime_status_enabled_not_selected)
                statusActivePill?.isVisible = false
                statusActionButton?.apply {
                    isVisible = true
                    text = ctx.getString(R.string.m3_action_select_ime)
                    setOnClickListener { InputMethodUtils.showImePicker() }
                }
            }

            else -> {
                statusSubtitleView?.text = ctx.getString(R.string.m3_ime_status_disabled)
                statusActivePill?.isVisible = false
                statusActionButton?.apply {
                    isVisible = true
                    text = ctx.getString(R.string.m3_action_enable_ime)
                    setOnClickListener { InputMethodUtils.showImeEnablerActivity(ctx) }
                }
            }
        }

        viewModel.rime.runIfReady {
            val schemaName = statusCached.schemaName.takeIf { it.isNotEmpty() } ?: statusCached.schemaId
            if (schemaName.isNotEmpty()) {
                lifecycleScope.launch {
                    if (isAdded) {
                        schemaChipView?.text = requireContext().getString(R.string.m3_chip_schema, schemaName)
                    }
                }
            }
        }
    }

    private fun m3Color(
        ctx: Context,
        attr: Int,
        fallbackColorRes: Int,
    ): Int = MaterialColors.getColor(ctx, attr, ContextCompat.getColor(ctx, fallbackColorRes))

    private fun semiBoldTypeface(base: Typeface?): Typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Typeface.create(base, 600, false)
    } else {
        Typeface.create(base, Typeface.BOLD)
    }
}
