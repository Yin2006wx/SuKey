/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.preference.PreferenceFragmentCompat
import com.osfans.trime.util.applyNavBarInsetsBottomPadding
import splitties.dimensions.dp

/**
 * Base preference fragment applying Material 3 spacing, clean dividerless rows,
 * and navigation bar edge-to-edge bottom insets.
 */
abstract class PaddingPreferenceFragment : PreferenceFragmentCompat() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = super.onCreateView(inflater, container, savedInstanceState).apply {
        setDivider(null)
        setDividerHeight(0)
        listView.apply {
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(16))
            applyNavBarInsetsBottomPadding()
        }
    }
}
