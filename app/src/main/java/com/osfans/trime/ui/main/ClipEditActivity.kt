/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import com.osfans.trime.data.clip.ClipboardHelper
import com.osfans.trime.data.clip.FavoriteHelper
import com.osfans.trime.databinding.ActivityClipEditBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.systemservices.inputMethodManager
import timber.log.Timber

class ClipEditActivity : AppCompatActivity() {
    private val scope: CoroutineScope = MainScope()
    private var entityId: Int = -1
    private lateinit var editText: EditText
    private var clipType: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.attributes.gravity = Gravity.TOP
        val binding =
            ActivityClipEditBinding.inflate(layoutInflater).apply {
                editText = clipEditText.apply {
                    imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
                clipEditCancel.setOnClickListener { finish() }
                clipEditOk.setOnClickListener { finishEditing() }
            }
        setContentView(binding.root)
        editText.post {
            inputMethodManager.showSoftInput(editText, 0)
        }
        processIntent(intent)
    }

    private fun finishEditing() {
        val str = editText.editableText.toString()
        val id = entityId
        val type = clipType
        if (id > 0 && str.isNotBlank()) {
            scope.launch {
                withContext(NonCancellable) {
                    when (type) {
                        FROM_CLIPBOARD -> ClipboardHelper.updateText(id, str)
                        FROM_COLLECTION -> FavoriteHelper.updateText(id, str)
                        else -> {}
                    }
                }
                finish()
            }
        } else {
            finish()
        }
    }

    private fun setEntity(
        id: Int,
        text: String,
    ) {
        entityId = id
        editText.setText(text)
        editText.setSelection(text.length)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processIntent(intent)
    }

    private fun processIntent(intent: Intent) {
        scope.launch {
            intent.run {
                val clipType = intent.getStringExtra(CLIP_TYPE) ?: return@launch
                val entityId = getIntExtra(ENTITY_ID, -1)
                Timber.d("processIntent: id=$entityId, type=$clipType")
                when (clipType) {
                    FROM_CLIPBOARD ->
                        ClipboardHelper.get(entityId)?.let {
                            if (it.sensitive) {
                                finish()
                                return@launch
                            }
                            this@ClipEditActivity.clipType = clipType
                            setEntity(it.id, it.text)
                        }

                    FROM_COLLECTION ->
                        FavoriteHelper.get(entityId)?.let {
                            this@ClipEditActivity.clipType = clipType
                            setEntity(it.id, it.text)
                        }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    companion object {
        const val ENTITY_ID = "id"
        const val CLIP_TYPE = "clip_type"
        const val FROM_CLIPBOARD = "from_clipboard"
        const val FROM_COLLECTION = "from_collection"
    }
}
