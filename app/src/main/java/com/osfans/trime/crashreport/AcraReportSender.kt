/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.crashreport

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import org.acra.ReportField
import org.acra.data.CrashReportData
import org.acra.sender.ReportSender

class AcraReportSender : ReportSender {
    @SuppressLint("LogNotTimber")
    override fun send(
        context: Context,
        errorContent: CrashReportData,
    ) {
        try {
            // AcraReportSender runs inside the separate ':acra' process, so Process.myPid()
            // is not the crashed IME/app process. Pass 0 so CrashReportActivity resolves
            // the recorded crashed PID via TrimeApplication.getLastPid().
            CrashReport.deliver(
                context,
                errorContent.getString(ReportField.STACK_TRACE).orEmpty(),
                0,
            )
        } catch (e: Exception) {
            Log.w("AcraReportSender", "Failed to deliver crash report", e)
        }
    }

    override fun requiresForeground(): Boolean = true
}
