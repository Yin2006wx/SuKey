/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import android.provider.DocumentsContract
import com.osfans.trime.BuildConfig

inline fun <reified T : Parcelable> Intent.parcelable(key: String): T? {
    // https://issuetracker.google.com/issues/240585930#comment6
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        getParcelableExtra(key, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(key) as? T
    }
}

private const val ANDROID_INTENT_ACTION_PREFIX = "android.intent.action"

fun buildIntentFromArgument(argument: String): Intent? {
    val intent =
        (
            if (argument.contains(':')) { // URI
                runCatching { Intent.parseUri(argument, Intent.URI_INTENT_SCHEME) }.getOrNull()
            } else if (argument.contains('/')) {
                Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName.unflattenFromString(argument)
                }
            } else {
                appContext.packageManager.getLaunchIntentForPackage(argument) // Package name
            }
            ) ?: return null

    // Prevent untrusted theme YAML from hijacking non-exported internal components
    // or granting internal URI permissions.
    intent.selector = null
    intent.removeFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
    )
    val ownPkg = appContext.packageName
    if (intent.component?.packageName == ownPkg || intent.`package` == ownPkg) {
        return null
    }
    return intent
}

fun buildIntentFromAction(
    action: String,
    argument: String = "",
): Intent? = when (val fullAction = "$ANDROID_INTENT_ACTION_PREFIX.${action.uppercase()}") {
    Intent.ACTION_WEB_SEARCH, Intent.ACTION_SEARCH -> {
        buildIntentFromArgument(argument)
    }

    Intent.ACTION_SEND -> {
        Intent(fullAction).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, argument)
        }
    }

    else -> Intent(fullAction, Uri.parse(argument))
}

fun buildDocumentsProviderIntent(): Intent {
    val uri = DocumentsContract.buildRootUri("${BuildConfig.APPLICATION_ID}.provider", "files")
    return Intent(Intent.ACTION_VIEW, uri)
}
