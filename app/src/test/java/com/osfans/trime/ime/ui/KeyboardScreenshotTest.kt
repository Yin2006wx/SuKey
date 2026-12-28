/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import com.osfans.trime.R
import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.data.theme.ThemeTestSupport
import com.osfans.trime.ime.bar.ui.AlwaysUi
import com.osfans.trime.ime.bar.ui.CandidateUi
import com.osfans.trime.ime.broadcast.EnterKeyDisplayDelegate
import com.osfans.trime.ime.broadcast.InputBroadcaster
import com.osfans.trime.ime.candidates.compact.CompactCandidateViewAdapter
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyAction
import com.osfans.trime.ime.keyboard.KeyView
import com.osfans.trime.ime.keyboard.Keyboard
import com.osfans.trime.ime.keyboard.KeyboardActionListener
import com.osfans.trime.ime.keyboard.KeyboardPage
import com.osfans.trime.ime.keyboard.KeyboardView
import com.osfans.trime.ime.keyboard.isIconFont
import com.osfans.trime.ime.popup.PopupDelegate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.model.FrameworkMethod
import org.kodein.di.DI
import org.kodein.di.bindInstance
import org.kodein.di.bindSingleton
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

class Jdk25SafeRobolectricRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun finallyAfterTest(method: FrameworkMethod?) {
        try {
            super.finallyAfterTest(method)
        } catch (e: IllegalArgumentException) {
            if (e.message?.contains("Unsupported class file major version") != true) {
                throw e
            }
        }
    }
}

@RunWith(Jdk25SafeRobolectricRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardScreenshotTest {
    private data class ScreenshotConfig(
        val id: String,
        val fileName: String,
        val qualifiers: String,
        val widthDp: Int,
        val heightDp: Int,
        val isNight: Boolean,
        val schemeId: String,
    )

    private val configs =
        listOf(
            ScreenshotConfig(
                id = "portrait_light",
                fileName = "portrait_light.png",
                qualifiers = "w412dp-h915dp-port-notnight-xxhdpi",
                widthDp = 412,
                heightDp = 915,
                isNight = false,
                schemeId = "default",
            ),
            ScreenshotConfig(
                id = "portrait_dark",
                fileName = "portrait_dark.png",
                qualifiers = "w412dp-h915dp-port-night-xxhdpi",
                widthDp = 412,
                heightDp = 915,
                isNight = true,
                schemeId = "modern_dark",
            ),
            ScreenshotConfig(
                id = "landscape_light",
                fileName = "landscape_light.png",
                qualifiers = "w915dp-h412dp-land-notnight-xxhdpi",
                widthDp = 915,
                heightDp = 412,
                isNight = false,
                schemeId = "default",
            ),
            ScreenshotConfig(
                id = "landscape_dark",
                fileName = "landscape_dark.png",
                qualifiers = "w915dp-h412dp-land-night-xxhdpi",
                widthDp = 915,
                heightDp = 412,
                isNight = true,
                schemeId = "modern_dark",
            ),
        )

    @Test
    fun renderAndAuditAllFourConfigurations() {
        val outputDir = File("build/outputs/keyboard-screenshots").apply { mkdirs() }
        val theme = ThemeTestSupport.decodeBuiltinTheme("modern.trime.yaml")
        val auditResults = JSONArray()

        for (cfg in configs) {
            val audit = renderAndAudit(cfg, theme, outputDir)
            auditResults.put(audit)
        }

        val rootReport =
            JSONObject().apply {
                put("theme", "modern.trime.yaml")
                put("keyboard", "double_pinyin")
                put("configurations", auditResults)
            }
        File(outputDir, "layout-audit.json").writeText(rootReport.toString(2) + "\n")
    }

    private fun renderAndAudit(
        cfg: ScreenshotConfig,
        theme: Theme,
        outputDir: File,
    ): JSONObject {
        RuntimeEnvironment.setQualifiers(cfg.qualifiers)
        val app = RuntimeEnvironment.getApplication()
        ensureAppPrefs(app)
        AppPrefs.defaultInstance().keyboard.landscapeMode.setValue(AppPrefs.Keyboard.LandscapeMode.LANDSCAPE)
        AppPrefs.defaultInstance().keyboard.splitSpacePercent.setValue(0)
        ThemeManager.prefs.followSystemDayNight.setValue(true)
        ThemeManager.prefs.normalModeColor.setValue("default")

        val themedContext = ContextThemeWrapper(app, R.style.Theme_TrimeAppTheme)
        ColorManager.attachTheme(theme)
        ColorManager.init(themedContext.resources.configuration)
        ColorManager.onSystemNightModeChange(cfg.isNight)
        ColorManager.setColorScheme(cfg.schemeId)
        val scope = requireNotNull(ColorManager.currentScope()) { "ThemeScope was not initialized" }

        val service = Robolectric.buildService(TrimeInputMethodService::class.java).get()
        val di =
            DI {
                bindInstance<ContextThemeWrapper> { themedContext }
                bindInstance<ThemeScope> { scope }
                bindInstance<Theme> { theme }
                bindInstance<TrimeInputMethodService> { service }
                bindSingleton { InputBroadcaster() }
            }
        val popupDelegate = PopupDelegate(di)
        val enterKeyDisplay = EnterKeyDisplayDelegate(di)

        val sidePaddingDp = if (cfg.widthDp > cfg.heightDp) theme.style.keyboardPaddingLand else theme.style.keyboardPadding
        val sidePaddingPx = themedContext.dp(sidePaddingDp)
        val bottomPaddingDp = if (cfg.widthDp > cfg.heightDp) theme.style.keyboardPaddingLandBottom else theme.style.keyboardPaddingBottom
        val bottomPaddingPx = themedContext.dp(bottomPaddingDp)

        val totalWidthPx = themedContext.dp(cfg.widthDp)
        val allowedKeyboardWidthPx = (totalWidthPx - 2 * sidePaddingPx).coerceAtLeast(1)

        val keyboardConfig =
            requireNotNull(theme.presetKeyboards["double_pinyin"] ?: theme.presetKeyboards["default"]) {
                "Expected double_pinyin or default keyboard in modern.trime.yaml"
            }
        val keyboard = Keyboard(themedContext, theme, allowedKeyboardWidthPx, keyboardConfig)
        KeyboardPage.currentKeyboard = keyboard

        val noopListener =
            object : KeyboardActionListener {
                override fun onPress(keyEventCode: Int) = Unit

                override fun onAction(action: KeyAction, keyboard: Keyboard?) = Unit

                override fun onKey(keyEventCode: Int, metaState: Int) = Unit

                override fun onText(input: String) = Unit
            }

        val keyboardView =
            KeyboardView(
                context = themedContext,
                theme = theme,
                keyboard = keyboard,
                popup = popupDelegate,
                service = service,
                keyboardActionListener = noopListener,
                enterKeyDisplay = enterKeyDisplay,
            )

        val alwaysUi = AlwaysUi(themedContext, scope)
        val candidateAdapter = CompactCandidateViewAdapter(scope)
        val sampleCandidates =
            arrayOf(
                CandidateProto("自然码", "v", "1"),
                CandidateProto("输入法", "", "2"),
                CandidateProto("双拼", "", "3"),
                CandidateProto("测试", "", "4"),
                CandidateProto("同文", "", "5"),
                CandidateProto("键盘", "", "6"),
                CandidateProto("优化", "", "7"),
            )
        val candidateRecycler =
            RecyclerView(themedContext).apply {
                itemAnimator = null
                adapter = candidateAdapter
                layoutManager =
                    object : FlexboxLayoutManager(themedContext) {
                        override fun canScrollHorizontally(): Boolean = false

                        override fun canScrollVertically(): Boolean = false
                    }
            }
        candidateAdapter.updateLayoutParams(minWidth = 0, flexGrow = 0f)
        candidateAdapter.updateCandidates(sampleCandidates, sampleCandidates.size, highlightedIndex = 0)
        val candidateUi = CandidateUi(themedContext, scope, candidateRecycler)

        val barHeightPx = themedContext.dp(theme.style.candidateViewHeight + theme.style.commentHeight)
        val barBackground =
            scope.decorDrawable(
                "candidate_background",
                "candidate_border_color",
                themedContext.dp(theme.style.candidateBorder),
                themedContext.dp(theme.style.candidateBorderRound),
            )
        alwaysUi.root.background = barBackground?.constantState?.newDrawable()?.mutate() ?: barBackground
        candidateUi.root.background = barBackground

        val rootContainer =
            LinearLayout(themedContext).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(scope.colors.keyboardBackground)
                addView(alwaysUi.root, LinearLayout.LayoutParams(matchParent, barHeightPx))
                addView(candidateUi.root, LinearLayout.LayoutParams(matchParent, barHeightPx))
                addView(
                    keyboardView,
                    LinearLayout.LayoutParams(allowedKeyboardWidthPx, keyboard.keyboardHeight).apply {
                        leftMargin = sidePaddingPx
                        rightMargin = sidePaddingPx
                        bottomMargin = bottomPaddingPx
                    },
                )
            }

        val totalHeightPx = barHeightPx * 2 + keyboard.keyboardHeight + bottomPaddingPx
        rootContainer.measure(
            MeasureSpec.makeMeasureSpec(totalWidthPx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(totalHeightPx, MeasureSpec.EXACTLY),
        )
        rootContainer.layout(0, 0, totalWidthPx, totalHeightPx)

        val bitmap = Bitmap.createBitmap(totalWidthPx, totalHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        rootContainer.draw(canvas)

        val pngFile = File(outputDir, cfg.fileName)
        FileOutputStream(pngFile).use { out ->
            assertTrue("Failed to compress PNG ${pngFile.absolutePath}", bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
        bitmap.recycle()

        val keyAudit = auditKeyboardView(cfg.id, themedContext, theme, keyboard, keyboardView)
        val toolbarAudit = auditBarChildren(cfg.id, "alwaysUi", alwaysUi.root)
        val toolbarButtonsAudit = auditBarChildren(cfg.id, "alwaysUi.buttons", alwaysUi.buttonsUi.root)
        val candidateAudit = auditBarChildren(cfg.id, "candidateUi", candidateUi.root)
        val candidateItemsAudit = auditBarChildren(cfg.id, "candidateRecycler", candidateRecycler)
        val contrastAudit = auditWcagContrast(cfg.id, scope)

        assertTrue(
            "${cfg.id}: Expected rendered candidates in RecyclerView, got ${candidateRecycler.childCount}",
            candidateRecycler.childCount > 0,
        )

        return JSONObject().apply {
            put("id", cfg.id)
            put("pngPath", pngFile.absolutePath)
            put("widthPx", totalWidthPx)
            put("heightPx", totalHeightPx)
            put("keyboardHeightPx", keyboard.keyboardHeight)
            put("keyCount", keyboard.keys.size)
            put("keyOverlaps", keyAudit.getInt("overlaps"))
            put("keyOverflows", keyAudit.getInt("overflows"))
            put("textTruncations", keyAudit.getInt("truncations"))
            put("bandOverlaps", keyAudit.getInt("bandOverlaps"))
            put("toolbarIssues", toolbarAudit.getInt("issues") + toolbarButtonsAudit.getInt("issues"))
            put("candidateBarIssues", candidateAudit.getInt("issues") + candidateItemsAudit.getInt("issues"))
            put("renderedCandidates", candidateRecycler.childCount)
            put("contrast", contrastAudit)
        }
    }

    private fun auditKeyboardView(
        configId: String,
        context: Context,
        theme: Theme,
        keyboard: Keyboard,
        keyboardView: KeyboardView,
    ): JSONObject {
        val keyContainer = keyboardView.getChildAt(0) as android.view.ViewGroup
        val rects = ArrayList<Rect>(keyContainer.childCount)
        var overlaps = 0
        var overflows = 0
        var truncations = 0
        var bandOverlaps = 0

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val auxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val metrics = Paint.FontMetrics()
        val auxMetrics = Paint.FontMetrics()
        val density = context.resources.displayMetrics.density
        val scaledDensity = context.resources.displayMetrics.scaledDensity
        val hInsetPx = 2f * density
        val vInsetPx = 2f * density
        val bandGapPx = 1.5f * density

        for (i in 0 until keyContainer.childCount) {
            val child = keyContainer.getChildAt(i) as KeyView
            val outerRect = Rect(child.left, child.top, child.right, child.bottom)
            if (outerRect.left < 0 || outerRect.top < 0 || outerRect.right > keyboardView.width || outerRect.bottom > keyboardView.height) {
                overflows++
            }
            rects.add(outerRect)

            val innerWidth = (child.width - child.paddingLeft - child.paddingRight).toFloat()
            val innerHeight = (child.height - child.paddingTop - child.paddingBottom).toFloat()
            assertTrue("$configId: Key #$i has non-positive inner size ${innerWidth}x$innerHeight", innerWidth > 0f && innerHeight > 0f)

            val key = keyboard.keys[i]
            val label = key.getLabel().let { if (it == "enter_labels") theme.style.enterLabels.default else it }
            val symbol = key.symbolLabel
            val hint = key.hint

            val horizontalInset = min(hInsetPx, innerWidth * 0.1f)
            val verticalEdgeInset = min(vInsetPx, innerHeight * 0.08f)
            val bandGap = min(bandGapPx, innerHeight * 0.05f)
            val maxTextWidth = max(1f, innerWidth - horizontalInset * 2f)
            val availableTotalHeight = max(1f, innerHeight - verticalEdgeInset * 2f)

            val hasLabel = label.isNotEmpty()
            val hasTop = symbol.isNotEmpty()
            val hasBottom = hint.isNotEmpty()

            val auxMaxFraction =
                when {
                    hasLabel && hasTop && hasBottom -> 0.24f
                    hasLabel && (hasTop || hasBottom) -> 0.28f
                    hasTop && hasBottom -> 0.45f
                    else -> 0.90f
                }
            val auxMaxHeight = max(1f, availableTotalHeight * auxMaxFraction)

            var topBandHeight = 0f
            if (hasTop && !symbol.isIconFont) {
                val desiredSp = key.symbolTextSize.takeIf { it > 0f } ?: theme.style.symbolTextSize
                auxPaint.typeface = theme.fonts.symbol
                auxPaint.textSize = desiredSp * scaledDensity
                val lines = symbol.split('\n')
                val widest = lines.maxOf { auxPaint.measureText(it) }
                if (widest > maxTextWidth) {
                    auxPaint.textSize *= (maxTextWidth / widest)
                }
                auxPaint.getFontMetrics(auxMetrics)
                val totalH = (auxMetrics.descent - auxMetrics.ascent) * lines.size
                if (totalH > auxMaxHeight) {
                    auxPaint.textSize *= (auxMaxHeight / totalH)
                    auxPaint.getFontMetrics(auxMetrics)
                }
                topBandHeight = (auxMetrics.descent - auxMetrics.ascent) * lines.size
                if (auxPaint.textSize < 4f * density) truncations++
            } else if (hasTop) {
                topBandHeight = min(auxMaxHeight, maxTextWidth)
            }

            var bottomBandHeight = 0f
            if (hasBottom && !hint.isIconFont) {
                val desiredSp = key.symbolTextSize.takeIf { it > 0f } ?: theme.style.symbolTextSize
                auxPaint.typeface = theme.fonts.symbol
                auxPaint.textSize = desiredSp * scaledDensity
                val lines = hint.split('\n')
                val widest = lines.maxOf { auxPaint.measureText(it) }
                if (widest > maxTextWidth) {
                    auxPaint.textSize *= (maxTextWidth / widest)
                }
                auxPaint.getFontMetrics(auxMetrics)
                val totalH = (auxMetrics.descent - auxMetrics.ascent) * lines.size
                if (totalH > auxMaxHeight) {
                    auxPaint.textSize *= (auxMaxHeight / totalH)
                    auxPaint.getFontMetrics(auxMetrics)
                }
                bottomBandHeight = (auxMetrics.descent - auxMetrics.ascent) * lines.size
                if (auxPaint.textSize < 4f * density) truncations++
            } else if (hasBottom) {
                bottomBandHeight = min(auxMaxHeight, maxTextWidth)
            }

            val labelTopBound = verticalEdgeInset + if (hasTop) topBandHeight + bandGap else 0f
            val labelBottomBound = innerHeight - verticalEdgeInset - if (hasBottom) bottomBandHeight + bandGap else 0f
            if (labelTopBound >= labelBottomBound) {
                bandOverlaps++
            }

            if (hasLabel && !label.isIconFont) {
                val desiredSp =
                    key.keyTextSize.takeIf { it > 0f }
                        ?: if (label.length > 1) theme.style.keyLongTextSize else theme.style.keyTextSize
                textPaint.typeface = theme.fonts.key
                textPaint.textSize = desiredSp * scaledDensity
                val w = textPaint.measureText(label)
                if (w > maxTextWidth) {
                    textPaint.textSize *= (maxTextWidth / w)
                }
                textPaint.getFontMetrics(metrics)
                val h = metrics.descent - metrics.ascent
                val availH = max(1f, labelBottomBound - labelTopBound)
                if (h > availH) {
                    textPaint.textSize *= (availH / h)
                }
                if (ceil(textPaint.measureText(label).toDouble()) > ceil(maxTextWidth.toDouble()) + 1.0) {
                    truncations++
                }
            }
        }

        for (i in 0 until rects.size) {
            for (j in i + 1 until rects.size) {
                if (Rect.intersects(rects[i], rects[j])) {
                    overlaps++
                }
            }
        }

        assertTrue("$configId: Expected 0 key overlaps, found $overlaps", overlaps == 0)
        assertTrue("$configId: Expected 0 key boundary overflows, found $overflows", overflows == 0)
        assertTrue("$configId: Expected 0 text truncations, found $truncations", truncations == 0)
        assertTrue("$configId: Expected 0 label/symbol/hint band overlaps, found $bandOverlaps", bandOverlaps == 0)

        return JSONObject().apply {
            put("overlaps", overlaps)
            put("overflows", overflows)
            put("truncations", truncations)
            put("bandOverlaps", bandOverlaps)
        }
    }

    private fun auditBarChildren(
        configId: String,
        barName: String,
        barRoot: android.view.ViewGroup,
    ): JSONObject {
        var issues = 0
        for (i in 0 until barRoot.childCount) {
            val child = barRoot.getChildAt(i)
            if (child.visibility == View.GONE) continue
            if (child.left < 0 || child.top < 0 || child.right > barRoot.width || child.bottom > barRoot.height) {
                issues++
            }
        }
        assertTrue("$configId: $barName had $issues child boundary overflows", issues == 0)
        return JSONObject().put("issues", issues)
    }

    private fun auditWcagContrast(
        configId: String,
        scope: ThemeScope,
    ): JSONObject {
        val colors = scope.colors
        val keyContrast = ColorUtils.calculateContrast(colors.keyTextColor, colors.keyBackColor)
        val offKeyContrast = ColorUtils.calculateContrast(colors.offKeyTextColor, colors.offKeyBackColor)
        val enterContrast = ColorUtils.calculateContrast(scope.color("tenter"), scope.color("benter"))
        val candidateContrast = ColorUtils.calculateContrast(colors.candidateTextColor, colors.candidateBackground)
        val hlCandidateContrast = ColorUtils.calculateContrast(colors.hilitedCandidateTextColor, colors.hilitedCandidateBackColor)
        val symbolContrast = ColorUtils.calculateContrast(colors.keySymbolColor, colors.keyBackColor)

        assertFalse("$configId: keyContrast NaN", keyContrast.isNaN())
        assertTrue("$configId: keyContrast $keyContrast < 4.5", keyContrast >= 4.5)
        assertTrue("$configId: offKeyContrast $offKeyContrast < 4.5", offKeyContrast >= 4.5)
        assertTrue("$configId: enterContrast $enterContrast < 4.5", enterContrast >= 4.5)
        assertTrue("$configId: candidateContrast $candidateContrast < 4.5", candidateContrast >= 4.5)
        assertTrue("$configId: hlCandidateContrast $hlCandidateContrast < 4.5", hlCandidateContrast >= 4.5)
        assertTrue("$configId: symbolContrast $symbolContrast < 4.5", symbolContrast >= 4.5)

        return JSONObject().apply {
            put("keyText", round2(keyContrast))
            put("offKeyText", round2(offKeyContrast))
            put("enterKeyText", round2(enterContrast))
            put("candidateText", round2(candidateContrast))
            put("highlightedCandidateText", round2(hlCandidateContrast))
            put("keySymbolText", round2(symbolContrast))
        }
    }

    private fun ensureAppPrefs(context: Application) {
        val trimeApp = TrimeApplication()
        val attachMethod = Application::class.java.getDeclaredMethod("attach", Context::class.java)
        attachMethod.isAccessible = true
        attachMethod.invoke(trimeApp, context.baseContext)
        val instanceField = TrimeApplication::class.java.getDeclaredField("instance")
        instanceField.isAccessible = true
        instanceField.set(null, trimeApp)

        try {
            AppPrefs.defaultInstance()
        } catch (_: UninitializedPropertyAccessException) {
            AppPrefs.initDefault(PreferenceManager.getDefaultSharedPreferences(context))
        }
    }

    private fun round2(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0
}
