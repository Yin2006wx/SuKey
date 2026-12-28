/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Lightweight translucent activity used by the IME to request [Manifest.permission.RECORD_AUDIO]
 * without leaving the keyboard experience.
 */
class VoicePermissionActivity : ComponentActivity() {
    private var hadRationaleBeforeRequest = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted &&
                !hadRationaleBeforeRequest &&
                !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            ) {
                // Permanently denied ("Don't ask again"): guide the user to app settings.
                runCatching {
                    val settingsIntent =
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", packageName, null),
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    startActivity(settingsIntent)
                }
            }
            _permissionResults.tryEmit(granted)
            isRequestInProgress = false
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isRequestInProgress = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            _permissionResults.tryEmit(true)
            isRequestInProgress = false
            finish()
            return
        }
        if (savedInstanceState == null) {
            hadRationaleBeforeRequest =
                shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            hadRationaleBeforeRequest = savedInstanceState.getBoolean(KEY_HAD_RATIONALE, false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_HAD_RATIONALE, hadRationaleBeforeRequest)
    }

    override fun onDestroy() {
        if (isFinishing) {
            isRequestInProgress = false
        }
        super.onDestroy()
    }

    companion object {
        private const val KEY_HAD_RATIONALE = "had_rationale"

        @Volatile
        var isRequestInProgress: Boolean = false
            private set

        private val _permissionResults = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
        val permissionResults: SharedFlow<Boolean> = _permissionResults.asSharedFlow()

        fun launch(context: Context) {
            isRequestInProgress = true
            val intent =
                Intent(context, VoicePermissionActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
            runCatching {
                context.startActivity(intent)
            }.onFailure {
                isRequestInProgress = false
            }
        }
    }
}
