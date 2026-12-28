/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ime.feedback.InputFeedbackManager
import kotlinx.coroutines.launch

class KeyboardSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().keyboard) {
    private val keyboardPrefs = AppPrefs.defaultInstance().keyboard

    @field:Keep
    private val onVibrateToggle = PreferenceDelegate.OnChangeListener<Boolean> { _, enabled ->
        if (enabled) {
            view?.let(InputFeedbackManager::previewVibrate)
        }
    }

    @field:Keep
    private val onVibrateTuningChange = PreferenceDelegate.OnChangeListener<Int> { _, _ ->
        view?.let(InputFeedbackManager::previewVibrate)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keyboardPrefs.vibrateOnKeyPress.registerOnChangeListener(onVibrateToggle)
        keyboardPrefs.vibrationDuration.registerOnChangeListener(onVibrateTuningChange)
        keyboardPrefs.vibrationAmplitude.registerOnChangeListener(onVibrateTuningChange)
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        screen.findPreference<Preference>("custom_sound_effect_name")?.apply {
            setOnPreferenceClickListener {
                lifecycleScope.launch {
                    SoundEffectPickerDialog.build(lifecycleScope, requireContext())
                        .show()
                }
                true
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        keyboardPrefs.vibrateOnKeyPress.unregisterOnChangeListener(onVibrateToggle)
        keyboardPrefs.vibrationDuration.unregisterOnChangeListener(onVibrateTuningChange)
        keyboardPrefs.vibrationAmplitude.unregisterOnChangeListener(onVibrateTuningChange)
    }
}
