/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.setup

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.osfans.trime.R
import com.osfans.trime.core.data.DataStorageMode
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.databinding.FragmentSetupBinding
import com.osfans.trime.util.serializable
import splitties.dimensions.dp

class SetupFragment : Fragment() {
    private var binding: FragmentSetupBinding? = null

    private val page: SetupPage by lazy { requireArguments().serializable("page")!! }

    private val prefs = AppPrefs.defaultInstance().profile

    private fun selectStorageMode(newMode: DataStorageMode) {
        if (prefs.dataStorageMode.getValue() != newMode) {
            prefs.dataStorageMode.setValue(newMode)
        }
        sync()
        (requireActivity() as SetupActivity).updateButtons()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val viewBinding = FragmentSetupBinding.inflate(inflater).apply {
            cardExternalSync.setOnClickListener { selectStorageMode(DataStorageMode.EXTERNAL_SYNC) }
            syncFromExternalOption.setOnClickListener { selectStorageMode(DataStorageMode.EXTERNAL_SYNC) }
            syncFromExternalDesc.setOnClickListener { selectStorageMode(DataStorageMode.EXTERNAL_SYNC) }

            cardAppStorage.setOnClickListener { selectStorageMode(DataStorageMode.APP_STORAGE) }
            appSpecificStorageOption.setOnClickListener { selectStorageMode(DataStorageMode.APP_STORAGE) }
            appSpecificStorageDesc.setOnClickListener { selectStorageMode(DataStorageMode.APP_STORAGE) }
        }
        binding = viewBinding
        sync()
        return viewBinding.root
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    private fun styleSelectableCard(card: MaterialCardView, selected: Boolean) {
        val ctx = requireContext()
        val primary = MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, ContextCompat.getColor(ctx, R.color.md_theme_primary))
        val outline = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOutlineVariant, ContextCompat.getColor(ctx, R.color.md_theme_outlineVariant))
        val surfaceLow = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurfaceContainerLow, ContextCompat.getColor(ctx, R.color.md_theme_surfaceContainerLow))
        val secondaryContainer = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSecondaryContainer, ContextCompat.getColor(ctx, R.color.md_theme_secondaryContainer))

        card.setCardBackgroundColor(if (selected) secondaryContainer else surfaceLow)
        card.strokeColor = if (selected) primary else outline
        card.strokeWidth = ctx.dp(if (selected) 2 else 1)
    }

    // Called on window focus changed
    fun sync() {
        val viewBinding = binding ?: return
        val ctx = context ?: return
        val done = page.isDone()
        val isStorageModePage = page == SetupPage.Mode
        val mode = prefs.dataStorageMode.getValue()
        val secondaryContainer = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSecondaryContainer, ContextCompat.getColor(ctx, R.color.md_theme_secondaryContainer))
        val primaryContainer = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorPrimaryContainer, ContextCompat.getColor(ctx, R.color.md_theme_primaryContainer))

        with(viewBinding) {
            stepBadge.text = ctx.getString(R.string.m3_step_progress, page.ordinal + 1, SetupPage.entries.size)
            stepBadge.background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = ctx.dp(16f)
                    setColor(secondaryContainer)
                }

            storageModeOptions.isVisible = isStorageModePage
            val externalSelected = mode == DataStorageMode.EXTERNAL_SYNC
            syncFromExternalOption.isChecked = externalSelected
            appSpecificStorageOption.isChecked = !externalSelected
            styleSelectableCard(cardExternalSync, externalSelected)
            styleSelectableCard(cardAppStorage, !externalSelected)

            stepText.text = page.getStepText(ctx)
            hintText.text = page.getHintText(ctx)

            val showActionButton = !done && page.showActionButton()
            actionButton.isVisible = showActionButton
            actionButton.text = page.getButtonText(ctx)
            actionButton.setOnClickListener { page.getButtonAction(requireActivity()) }

            doneBanner.isVisible = done
            doneBanner.background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = ctx.dp(20f)
                    setColor(primaryContainer)
                }
            doneText.isVisible = done
            doneIcon.isVisible = done
        }
    }
}
