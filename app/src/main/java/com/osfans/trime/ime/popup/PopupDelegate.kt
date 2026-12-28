/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.ime.popup

import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.TrimeInputMethodService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.kodein.di.DI
import org.kodein.di.DIAware
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import java.util.LinkedList

class PopupDelegate(override val di: DI) : DIAware {
    private val context: ContextThemeWrapper by instance()
    private val scope: ThemeScope by instance()
    private val theme: Theme get() = scope.theme
    private val service: TrimeInputMethodService by instance()

    private val showingEntryUi = HashMap<Int, PopupEntryUi>()
    private val dismissJobs = HashMap<Int, Job>()
    private val freeEntryUi = LinkedList<PopupEntryUi>()

    private val showingContainerUi = HashMap<Int, PopupContainerUi>()

    private val popupBottomMargin by lazy {
        context.dp(theme.style.popupBottomMargin)
    }
    private val popupWidth by lazy {
        context.dp(theme.style.popupWidth)
    }
    private val popupHeight by lazy {
        context.dp(theme.style.popupHeight)
    }
    private val popupKeyHeight by lazy {
        context.dp(theme.style.popupKeyHeight)
    }
    private val popupRadius by lazy {
        context.dp(theme.style.roundCorner)
    }
    private val hideThreshold = 100L

    private val rootLocation = intArrayOf(0, 0)
    private val visibleBoundsLocation = intArrayOf(0, 0)
    private val rootBounds: Rect = Rect()

    /** Popup views are pooled, so layout listeners must be removed on dismiss. */
    private val insetUpdateListeners = mutableMapOf<View, View.OnLayoutChangeListener>()

    private fun notifyInsetsIfFloating() {
        if (service.isFloatingKeyboardActive) {
            service.requestInputViewInsetsUpdate()
        }
    }

    private fun requestInsetsAfterLayout(view: View) {
        if (!service.isFloatingKeyboardActive) return
        clearInsetsAfterLayout(view)
        val listener =
            object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View,
                    left: Int,
                    top: Int,
                    right: Int,
                    bottom: Int,
                    oldLeft: Int,
                    oldTop: Int,
                    oldRight: Int,
                    oldBottom: Int,
                ) {
                    v.removeOnLayoutChangeListener(this)
                    insetUpdateListeners.remove(v)
                    notifyInsetsIfFloating()
                }
            }
        insetUpdateListeners[view] = listener
        view.addOnLayoutChangeListener(listener)
    }

    private fun clearInsetsAfterLayout(view: View) {
        insetUpdateListeners.remove(view)?.let { view.removeOnLayoutChangeListener(it) }
    }

    val root by lazy {
        context.frameLayout {
            // we want (0, 0) at top left
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            isClickable = false
            isFocusable = false
            // Never cast a full-screen shadow when lifted above the floating keyboard card.
            outlineProvider = null

            addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
                val (x, y) = rootLocation.also { v.getLocationInWindow(it) }
                val width = right - left
                val height = bottom - top
                rootBounds.set(x, y, x + width, y + height)
            }
        }
    }

    private fun showPopup(viewId: Int, content: String, bounds: Rect) {
        showingEntryUi[viewId]?.apply {
            dismissJobs.remove(viewId)?.cancel()
            lastShowTime = System.currentTimeMillis()
            setText(content)
            placePopup(this, bounds)
            requestInsetsAfterLayout(this.root)
            return
        }
        val popup = (
            freeEntryUi.poll()
                ?: PopupEntryUi(context, scope, popupKeyHeight, popupRadius)
            ).apply {
            lastShowTime = System.currentTimeMillis()
            setText(content)
        }
        placePopup(popup, bounds)
        showingEntryUi[viewId] = popup
        requestInsetsAfterLayout(popup.root)
    }

    private fun ensureRootBounds() {
        if (rootBounds.isEmpty && root.width > 0 && root.height > 0) {
            val (x, y) = rootLocation.also { root.getLocationInWindow(it) }
            rootBounds.set(x, y, x + root.width, y + root.height)
        }
    }

    private fun clampToRootX(desiredLeft: Int, targetWidth: Int): Int {
        ensureRootBounds()
        val maxLeft = (rootBounds.width() - targetWidth).coerceAtLeast(0)
        return if (rootBounds.width() > 0) {
            desiredLeft.coerceIn(0, maxLeft)
        } else {
            desiredLeft.coerceAtLeast(0)
        }
    }

    private fun clampToRootY(desiredTop: Int, targetHeight: Int): Int {
        ensureRootBounds()
        val maxTop = (rootBounds.height() - targetHeight).coerceAtLeast(0)
        return if (rootBounds.height() > 0) {
            desiredTop.coerceIn(0, maxTop)
        } else {
            desiredTop.coerceAtLeast(0)
        }
    }

    private fun placePopup(ui: PopupEntryUi, bounds: Rect) {
        ensureRootBounds()
        val v = ui.root
        val desiredLeft = (bounds.left + bounds.right - popupWidth) / 2 - rootBounds.left
        // Align popup bottom above key with configured bottom margin, clamped inside rootBounds
        val desiredTop = bounds.bottom - popupHeight - popupBottomMargin - rootBounds.top
        val clampedLeft = clampToRootX(desiredLeft, popupWidth)
        val clampedTop = clampToRootY(desiredTop, popupHeight)
        if (v.parent == root) {
            v.updateLayoutParams<FrameLayout.LayoutParams> {
                topMargin = clampedTop
                leftMargin = clampedLeft
            }
            return
        }
        (v.parent as? ViewGroup)?.removeView(v)
        root.apply {
            add(
                v,
                lParams(popupWidth, popupHeight) {
                    topMargin = clampedTop
                    leftMargin = clampedLeft
                },
            )
        }
    }

    private fun updatePopup(viewId: Int, content: String) {
        showingEntryUi[viewId]?.setText(content)
    }

    private fun showKeyboard(viewId: Int, keys: List<String>, bounds: Rect) {
        // clear popup preview text         OR create empty popup preview
        showingEntryUi[viewId]?.setText("") ?: showPopup(viewId, "", bounds)
        reallyShowKeyboard(viewId, keys, bounds)
    }

    private fun reallyShowKeyboard(viewId: Int, keys: List<String>, bounds: Rect) {
        val labels = keys
        val keyboardUi = PopupKeyboardUi(
            context,
            scope,
            rootBounds,
            bounds,
            { dismissPopup(viewId) },
            popupRadius,
            popupWidth,
            popupKeyHeight,
            // position popup keyboard higher, because of [^1]
            popupHeight + popupBottomMargin,
            keys,
            labels,
        )
        showPopupContainer(viewId, keyboardUi)
    }

    private fun showPopupContainer(viewId: Int, ui: PopupContainerUi) {
        ensureRootBounds()
        ui.root.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val containerWidth = ui.root.measuredWidth
        val containerHeight = ui.root.measuredHeight
        val desiredLeft = ui.triggerBounds.left + ui.offsetX - rootBounds.left
        val desiredTop = ui.triggerBounds.top + ui.offsetY - rootBounds.top
        val clampedLeft = clampToRootX(desiredLeft, containerWidth)
        val clampedTop = clampToRootY(desiredTop, containerHeight)
        root.apply {
            add(
                ui.root,
                lParams {
                    leftMargin = clampedLeft
                    topMargin = clampedTop
                },
            )
        }
        showingContainerUi[viewId] = ui
        requestInsetsAfterLayout(ui.root)
    }

    private fun changeFocus(viewId: Int, x: Float, y: Float): Boolean = showingContainerUi[viewId]?.changeFocus(x, y) ?: false

    private fun triggerFocused(viewId: Int): String? = showingContainerUi[viewId]?.onTrigger()

    private fun dismissPopup(viewId: Int) {
        dismissPopupContainer(viewId)
        showingEntryUi[viewId]?.also { popup ->
            dismissJobs.remove(viewId)?.cancel()
            val timeLeft = popup.lastShowTime + hideThreshold - System.currentTimeMillis()
            if (timeLeft <= 0L) {
                dismissPopupEntry(viewId, popup)
            } else {
                dismissJobs[viewId] = service.lifecycleScope.launch {
                    delay(timeLeft)
                    dismissJobs.remove(viewId)
                    dismissPopupEntry(viewId, popup)
                }
            }
        }
    }

    private fun dismissPopupContainer(viewId: Int) {
        showingContainerUi[viewId]?.also {
            showingContainerUi.remove(viewId)
            clearInsetsAfterLayout(it.root)
            root.removeView(it.root)
            notifyInsetsIfFloating()
        }
    }

    private fun dismissPopupEntry(viewId: Int, popup: PopupEntryUi) {
        if (showingEntryUi[viewId] !== popup) return
        showingEntryUi.remove(viewId)
        clearInsetsAfterLayout(popup.root)
        root.removeView(popup.root)
        freeEntryUi.add(popup)
        notifyInsetsIfFloating()
    }

    fun dismissAll() {
        // avoid modifying collection while iterating
        dismissJobs.forEach { (_, job) ->
            job.cancel()
        }
        dismissJobs.clear()
        // too
        showingContainerUi.forEach { (_, container) ->
            clearInsetsAfterLayout(container.root)
            root.removeView(container.root)
        }
        showingContainerUi.clear()
        // too too
        showingEntryUi.forEach { (_, entry) ->
            clearInsetsAfterLayout(entry.root)
            root.removeView(entry.root)
            freeEntryUi.add(entry)
        }
        showingEntryUi.clear()
        notifyInsetsIfFloating()
    }

    /**
     * The union of the currently visible popups in window coordinates.
     * Returns false when no popup is shown.
     */
    fun getVisibleBounds(out: Rect): Boolean {
        var hasBounds = false

        fun union(view: View) {
            if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return
            view.getLocationInWindow(visibleBoundsLocation)
            val left = visibleBoundsLocation[0]
            val top = visibleBoundsLocation[1]
            if (hasBounds) {
                out.union(left, top, left + view.width, top + view.height)
            } else {
                out.set(left, top, left + view.width, top + view.height)
                hasBounds = true
            }
        }

        showingEntryUi.values.forEach { union(it.root) }
        showingContainerUi.values.forEach { union(it.root) }
        return hasBounds
    }

    /** Re-applies the scheme colors to all popups, pooled or showing. */
    fun refreshColors() {
        freeEntryUi.forEach { it.refreshColors() }
        showingEntryUi.values.forEach { it.refreshColors() }
        showingContainerUi.values.forEach { it.refreshColors() }
    }

    val listener = PopupActionListener { action ->
        with(action) {
            when (this) {
                is PopupAction.ChangeFocusAction -> outResult = changeFocus(viewId, x, y)
                is PopupAction.DismissAction -> dismissPopup(viewId)
                is PopupAction.PreviewAction -> showPopup(viewId, content, bounds)
                is PopupAction.PreviewUpdateAction -> updatePopup(viewId, content)
                is PopupAction.ShowKeyboardAction -> showKeyboard(viewId, keys, bounds)
                is PopupAction.TriggerAction -> outAction = triggerFocused(viewId)
            }
        }
    }
}
