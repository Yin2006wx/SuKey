/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.shuangpin

import com.charleskorn.kaml.YamlNode
import com.osfans.trime.data.theme.ThemeTestSupport
import com.osfans.trime.data.theme.model.KeyActionToken
import com.osfans.trime.util.get
import com.osfans.trime.util.mapping
import com.osfans.trime.util.sequence
import com.osfans.trime.util.string
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.File

class ZiranmaAlgebraUnitTest :
    FunSpec({
        fun parseSchemaNode(path: String): YamlNode {
            val file = File(path)
            check(file.isFile) { "Schema file not found: $path (cwd=${File(".").absolutePath})" }
            return ThemeTestSupport.yaml.parseToYamlNode(file.readText()).mapping
                ?: error("$path root is not a YAML mapping")
        }

        fun applyRimeAlgebra(syllable: String, rules: List<String>): List<String> {
            var forms = listOf(syllable)
            for (rule in rules) {
                val slash1 = rule.indexOf('/')
                require(slash1 > 0) { "Invalid algebra rule: $rule" }
                val op = rule.substring(0, slash1)
                val rest = rule.substring(slash1 + 1)
                when (op) {
                    "erase" -> {
                        val pattern = Regex(rest.removeSuffix("/"))
                        forms = forms.filterNot { pattern.containsMatchIn(it) }
                    }

                    "derive", "xform" -> {
                        val slash2 = rest.indexOf('/')
                        require(slash2 >= 0) { "Invalid $op rule: $rule" }
                        val pattern = Regex(rest.substring(0, slash2))
                        val replacementRaw = rest.substring(slash2 + 1).removeSuffix("/")
                        val next = ArrayList<String>(forms.size * 2)
                        for (form in forms) {
                            val match = pattern.find(form)
                            if (match != null) {
                                val replaced =
                                    pattern.replace(form) { m ->
                                        replacementRaw.replace(Regex("""\$(\d)""")) { g ->
                                            m.groupValues[g.groupValues[1].toInt()]
                                        }
                                    }
                                if (op == "derive" && replaced != form) {
                                    next.add(form)
                                }
                                next.add(replaced)
                            } else {
                                next.add(form)
                            }
                        }
                        forms = next.distinct()
                    }

                    "xlit" -> {
                        val slash2 = rest.indexOf('/')
                        require(slash2 >= 0) { "Invalid xlit rule: $rule" }
                        val from = rest.substring(0, slash2)
                        val to = rest.substring(slash2 + 1).removeSuffix("/")
                        require(from.length == to.length) { "xlit length mismatch: $rule" }
                        val map = from.indices.associate { from[it] to to[it] }
                        forms = forms.map { form ->
                            buildString(form.length) {
                                for (c in form) append(map[c] ?: c)
                            }
                        }.distinct()
                    }

                    else -> error("Unsupported algebra op '$op' in rule: $rule")
                }
            }
            return forms
        }

        val schemaRoot = parseSchemaNode("src/main/assets/shared/double_pinyin.schema.yaml")
        val algebraRules =
            schemaRoot["speller"]
                ?.get("algebra")
                ?.sequence
                ?.items
                ?.mapNotNull { it.string }
                .orEmpty()

        test("double_pinyin.schema.yaml metadata, translator, and menu settings match spec") {
            algebraRules.isNotEmpty() shouldBe true
            val schemaMeta: YamlNode = schemaRoot["schema"]!!
            schemaMeta["schema_id"]?.string shouldBe "double_pinyin"
            schemaMeta["name"]?.string shouldBe "自然码双拼"

            val translator: YamlNode = schemaRoot["translator"]!!
            translator["dictionary"]?.string shouldBe "pinyin_simp"

            val menu: YamlNode = schemaRoot["menu"]!!
            menu["page_size"]?.string shouldBe "7"
        }

        test("every syllable in pinyin_simp.dict.yaml encodes into valid 2-letter Ziranma codes") {
            val dictFile = File("src/main/assets/shared/pinyin_simp.dict.yaml")
            check(dictFile.isFile) { "Missing pinyin_simp.dict.yaml" }

            var inEntries = false
            val syllables = LinkedHashSet<String>()
            dictFile.useLines { lines ->
                lines.forEach { line ->
                    if (!inEntries) {
                        if (line.trim() == "...") inEntries = true
                        return@forEach
                    }
                    if (line.isBlank() || line.startsWith('#')) return@forEach
                    val parts = line.split('\t')
                    if (parts.size >= 2) {
                        parts[1].trim().split(' ').forEach { s ->
                            if (s.isNotEmpty()) syllables.add(s)
                        }
                    }
                }
            }
            syllables.isNotEmpty() shouldBe true

            val erased = setOf("hm", "m", "n", "ng")
            val invalid = mutableListOf<Pair<String, List<String>>>()
            for (syllable in syllables) {
                val encoded = applyRimeAlgebra(syllable, algebraRules)
                if (syllable in erased) {
                    encoded shouldBe emptyList()
                    continue
                }
                val hasTwoLetterCode = encoded.any { it.length == 2 && it.all { ch -> ch in 'a'..'z' } }
                if (!hasTwoLetterCode) {
                    invalid.add(syllable to encoded)
                }
            }
            invalid shouldBe emptyList()
        }

        test("canonical Ziranma initials, finals, and zero-initials map accurately") {
            val cases =
                mapOf(
                    // zh / ch / sh initials
                    "zha" to listOf("va"),
                    "cha" to listOf("ia"),
                    "sha" to listOf("ua"),
                    "zhuang" to listOf("vd"),
                    "chuang" to listOf("id"),
                    "shuang" to listOf("ud"),
                    "zhong" to listOf("vs"),
                    "chong" to listOf("is"),
                    "shui" to listOf("uv"),
                    // 26-key finals
                    "qiu" to listOf("qq"),
                    "jia" to listOf("jw"),
                    "gua" to listOf("gw"),
                    "luan" to listOf("lr"),
                    "yue" to listOf("yt"),
                    "ling" to listOf("ly"),
                    "kuai" to listOf("ky"),
                    "guo" to listOf("go"),
                    "kun" to listOf("kp"),
                    "xiong" to listOf("xs"),
                    "liang" to listOf("ld"),
                    "huang" to listOf("hd"),
                    "zhen" to listOf("vf"),
                    "cheng" to listOf("ig"),
                    "shang" to listOf("uh"),
                    "mian" to listOf("mm"),
                    "tian" to listOf("tm"),
                    "nan" to listOf("nj"),
                    "miao" to listOf("mc"),
                    "hao" to listOf("hk"),
                    "kai" to listOf("kl"),
                    "mei" to listOf("mz"),
                    "xie" to listOf("xx"),
                    "sui" to listOf("sv"),
                    "zou" to listOf("zb"),
                    "pin" to listOf("pn"),
                    // j/q/x/y + u -> v derive
                    "ju" to listOf("ju", "jv"),
                    "qu" to listOf("qu", "qv"),
                    "xu" to listOf("xu", "xv"),
                    "yu" to listOf("yu", "yv"),
                    // Zero-initials
                    "a" to listOf("aa"),
                    "ai" to listOf("ai", "al"),
                    "an" to listOf("an", "aj"),
                    "ang" to listOf("ah"),
                    "ao" to listOf("ao", "ak"),
                    "e" to listOf("ee"),
                    "ei" to listOf("ei", "ez"),
                    "en" to listOf("en", "ef"),
                    "eng" to listOf("eg"),
                    "er" to listOf("er"),
                    "o" to listOf("oo"),
                    "ou" to listOf("ou", "ob"),
                )

            for ((syllable, expected) in cases) {
                applyRimeAlgebra(syllable, algebraRules) shouldContainAll expected
            }
        }

        test("default.yaml registers double_pinyin schema") {
            val defaultRoot = parseSchemaNode("src/main/assets/shared/default.yaml")
            val schemaList =
                defaultRoot["schema_list"]
                    ?.sequence
                    ?.items
                    ?.mapNotNull { (it as YamlNode)["schema"]?.string }
                    .orEmpty()
            schemaList shouldContain "double_pinyin"
        }

        test("modern.trime.yaml defines double_pinyin keyboard with all 26 Ziranma hints and OfflineVoice") {
            val theme = ThemeTestSupport.decodeBuiltinTheme("modern.trime.yaml")
            theme.presetKeyboards shouldContainKey "double_pinyin"
            val keyboard = theme.presetKeyboards.getValue("double_pinyin")

            val expectedHints =
                mapOf(
                    "q" to "iu",
                    "w" to "ia ua",
                    "e" to "e",
                    "r" to "uan",
                    "t" to "ue ve",
                    "y" to "uai ing",
                    "u" to "sh u",
                    "i" to "ch i",
                    "o" to "o uo",
                    "p" to "un",
                    "a" to "a",
                    "s" to "ong",
                    "d" to "iang uang",
                    "f" to "en",
                    "g" to "eng",
                    "h" to "ang",
                    "j" to "an",
                    "k" to "ao",
                    "l" to "ai",
                    "z" to "ei",
                    "x" to "ie",
                    "c" to "iao",
                    "v" to "zh ui",
                    "b" to "ou",
                    "n" to "in",
                    "m" to "ian",
                )

            val keysByClick = keyboard.keys.mapNotNull { key ->
                val token = (key.click as? KeyActionToken.Plain)?.token ?: return@mapNotNull null
                token to key
            }.toMap()

            for ((letter, expectedHint) in expectedHints) {
                val keyDef = keysByClick[letter]
                keyDef shouldNotBe null
                keyDef!!.hint shouldBe expectedHint
            }

            keysByClick shouldContainKey "OfflineVoice"
            val offlineVoicePreset = theme.presetKeys["OfflineVoice"]
            offlineVoicePreset shouldNotBe null
            offlineVoicePreset!!.send shouldBe "FUNCTION"
            offlineVoicePreset.command shouldBe "offline_voice"
        }

        test("modern.trime.yaml toolbar emoji action, number rows, and symbols ascii_mode are valid") {
            val theme = ThemeTestSupport.decodeBuiltinTheme("modern.trime.yaml")

            val emojiPreset = theme.presetKeys["liquid_keyboard_emoji"]
            emojiPreset shouldNotBe null
            val emojiIndex = theme.liquidKeyboard.findIndexByArg(emojiPreset!!.option)
            (emojiIndex >= 0) shouldBe true
            (theme.liquidKeyboard.getDataByIndex(emojiIndex).size >= 30) shouldBe true

            val morePreset = theme.presetKeys["liquid_keyboard_switch"]
            morePreset shouldNotBe null
            (theme.liquidKeyboard.findIndexByArg(morePreset!!.option) >= 0) shouldBe true

            val numberKb = theme.presetKeyboards.getValue("number")
            numberKb.width shouldBe 15f
            val rowChunks = numberKb.keys.chunked(5)
            rowChunks.size shouldBe 4
            for (row in rowChunks) {
                val sum = row.sumOf { (if (it.width > 0f) it.width else numberKb.width).toDouble() }
                (sum <= 100.1) shouldBe true
            }

            val symbolsKb = theme.presetKeyboards.getValue("symbols")
            symbolsKb.asciiMode shouldBe 0

            val qwertyKb = theme.presetKeyboards.getValue("qwerty")
            qwertyKb.lock shouldBe false

            val defaultKb = theme.presetKeyboards.getValue("default")
            defaultKb.asciiKeyboard shouldBe "qwerty"

            val cnIndex = theme.liquidKeyboard.findIndexByArg("cn")
            (cnIndex >= 0) shouldBe true
            val cnItems = theme.liquidKeyboard.getDataByIndex(cnIndex).map { it.text }
            cnItems shouldContain "……"
            cnItems shouldContain "——"

            val emojiFullIndex = theme.liquidKeyboard.findIndexByArg("emoji_full")
            (emojiFullIndex >= 0) shouldBe true
            val emojiFullItems = theme.liquidKeyboard.getDataByIndex(emojiFullIndex).map { it.text }
            emojiFullItems.size shouldBe emojiFullItems.toSet().size
        }
    })
