/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.switches

import androidx.annotation.DrawableRes
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeSchema
import com.osfans.trime.daemon.RimeConnection

sealed class SwitchOptionEntry(
    val label: String,
    @param:DrawableRes
    val icon: Int,
) {
    class Static(label: String, icon: Int, val type: Type) : SwitchOptionEntry(label, icon) {
        enum class Type {
            SchemaList,
            UpdateConfig,
            Keyboard,
            ThemeList,
        }
    }

    class Custom(
        val switch: RimeSchema.Switch,
        label: String,
        icon: Int,
        val currentState: String = label,
        val alternateState: String? = null,
        val isActive: Boolean = false,
        val isMultiOption: Boolean = false,
    ) : SwitchOptionEntry(label, icon)

    companion object {
        suspend fun fromSwitch(api: RimeApi, it: RimeSchema.Switch): Custom? {
            val labels = it.states
            if (labels.size <= 1) return null
            return if (it.name.isNotEmpty()) {
                if (labels.size != 2) return null
                val (disabledText, enabledText) = labels
                val value = api.getRuntimeOption(it.name)
                val current = if (value) enabledText else disabledText
                val alternate = if (value) disabledText else enabledText
                Custom(
                    switch = it,
                    label = current,
                    icon = 0,
                    currentState = current,
                    alternateState = alternate,
                    isActive = value,
                    isMultiOption = false,
                )
            } else {
                val options = it.options
                if (options.size != labels.size) return null
                var index = -1
                for (i in options.indices) {
                    if (api.getRuntimeOption(options[i])) {
                        index = i
                        break
                    }
                }
                val current = labels[if (index >= 0) index else 0]
                Custom(
                    switch = it,
                    label = current,
                    icon = 0,
                    currentState = current,
                    alternateState = null,
                    isActive = false,
                    isMultiOption = true,
                )
            }
        }

        fun fromSwitch(rime: RimeConnection, it: RimeSchema.Switch): Custom? = rime.run {
            fromSwitch(this, it)
        }
    }
}
