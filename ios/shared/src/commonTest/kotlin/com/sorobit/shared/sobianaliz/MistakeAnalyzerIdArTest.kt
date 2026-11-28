// MistakeAnalyzer'ın Endonezce ve Arapça dalları (Android app/.../abacus/MistakeAnalyzer.kt, `ID ->` / `AR ->`
// dalları). Beklenen cümleler Android kodundan elle türetildi; Android'de bu dalların testi yok. Örnekler
// MistakeAnalyzerEnTest'teki kayıtlarla aynı.
package com.sorobit.shared.sobianaliz

import com.sorobit.shared.sobianaliz.MistakeAnalyzer.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MistakeAnalyzerIdArTest {

    private val write248 = listOf(0, 100, 200, 210, 220, 230, 240, 245, 246, 247, 248)

    /** [SobiAnalizDili.language] nesne düzeyinde; her test sonunda Türkçe'ye geri alınır. */
    private fun <T> dilde(dil: String, blok: () -> T): T {
        SobiAnalizDili.language = dil
        try {
            return blok()
        } finally {
            SobiAnalizDili.language = "tr"
        }
    }

    // ── Endonezce ───────────────────────────────────────────────────────────

    @Test
    fun id_skipped_add_10_248_plus_223() = dilde("id") {
        val log = write248 + listOf(348, 448, 498, 488, 478, 468, 463, 462, 461)
        val d = MistakeAnalyzer.analyze(248, "+", 223, log, 461)!!
        assertEquals(Kind.MISSING_STEP, d.kind)
        assertEquals(
            "Di kolom satuan, untuk menambah 3 dipakai rumus teman besar: tambah 10, kurangi teman besarnya 7. " +
                "Kamu melewatkan langkah \"tambah 10\". Seharusnya 1 manik masuk ke kolom puluhan.",
            d.text,
        )
    }

    @Test
    fun id_skipped_take_away_10_carry_23_minus_6() = dilde("id") {
        val d = MistakeAnalyzer.analyze(23, "-", 6, listOf(0, 10, 20, 21, 22, 23, 28, 27), 27)!!
        assertEquals(Kind.MISSING_STEP, d.kind)
        assertTrue(d.text.contains("Kamu melewatkan langkah \"kurangi 10\". Seharusnya 1 manik keluar dari kolom puluhan."), d.text)
    }

    @Test
    fun id_wrong_column() = dilde("id") {
        val d = MistakeAnalyzer.analyze(21, "+", 13, listOf(0, 10, 20, 21, 31, 32, 33), 33)!!
        assertEquals(Kind.WRONG_COLUMN, d.kind)
        assertEquals(
            "Di kolom satuan, untuk menambah 3 dipakai langsung: tambah 3. Kolom satuan seharusnya 4, tetapi punyamu jadi 3.",
            d.text,
        )
    }

    @Test
    fun id_wrong_first_number() = dilde("id") {
        val log = listOf(0, 100, 200, 210, 220, 230, 235, 236, 237, 238, 338, 438, 448, 458, 461)
        val d = MistakeAnalyzer.analyze(248, "+", 223, log, 461)!!
        assertEquals(Kind.WRONG_FIRST_NUMBER, d.kind)
        assertEquals(
            "Saat menulis angka pertama, kolom puluhan seharusnya 4, tetapi punyamu jadi 3. " +
                "Angka kedua sudah kamu kerjakan dengan benar!",
            d.text,
        )
        assertNull(d.move)
    }

    @Test
    fun id_at_move_ve_diagnose_write() = dilde("id") {
        val log = write248 + listOf(348, 448, 458, 468, 463, 563)
        val d = MistakeAnalyzer.analyze(248, "+", 223, log, 563)!!
        assertEquals(Kind.AT_MOVE, d.kind)
        assertEquals(
            "Kesalahannya di sini: Di kolom satuan, untuk menambah 3 dipakai rumus teman besar: tambah 10, kurangi teman besarnya 7.",
            d.text,
        )
        assertEquals("Kolom puluhan seharusnya 4, tetapi punyamu 3.", MistakeAnalyzer.diagnoseWrite(248, 238))
    }

    @Test
    fun id_step_phrases_and_names() = dilde("id") {
        val m = StepExplainer.explain(8, HomeworkOp.ADD, 6)!!.moves.single()
        assertEquals(listOf("tambah 1 manik", "kurangi 5", "tambah 10"), m.steps.map { MistakeAnalyzer.stepPhrase(it, m) })
        val s = StepExplainer.explain(10, HomeworkOp.SUB, 1)!!.moves.single()
        assertEquals(listOf("kurangi 10", "tambah temannya 9"), s.steps.map { MistakeAnalyzer.stepPhrase(it, s) })
        assertEquals("puluh ribuan", MistakeAnalyzer.columnName(4))
        assertEquals("kolom 6", MistakeAnalyzer.columnName(5))
        assertEquals(
            listOf("langsung", "rumus teman kecil", "rumus teman besar", "rumus gabungan"),
            listOf(AbacusRule.DIRECT, AbacusRule.FIVE, AbacusRule.TEN, AbacusRule.BEAD).map { MistakeAnalyzer.ruleName(it) },
        )
    }

    @Test
    fun id_rule_summary() = dilde("id") {
        fun m(rule: AbacusRule?) = MistakeAnalyzer.SequenceMistake(1, 0, 1, 2, rule, null)
        assertEquals(
            "2 kesalahan pada rumus teman besar dan 1 kesalahan pada rumus gabungan",
            MistakeAnalyzer.ruleSummary(listOf(m(AbacusRule.BEAD), m(AbacusRule.TEN), m(AbacusRule.TEN))),
        )
        assertEquals(
            "1 kesalahan saat menulis angka pertama, 1 kesalahan pada langkah langsung dan 1 kesalahan pada rumus teman kecil",
            MistakeAnalyzer.ruleSummary(listOf(m(AbacusRule.FIVE), m(null), m(AbacusRule.DIRECT))),
        )
    }

    @Test
    fun in_kodu_endonezce_sayilir() = dilde("in") {
        assertEquals("satuan", MistakeAnalyzer.columnName(0))
    }

    // ── Arapça ──────────────────────────────────────────────────────────────

    @Test
    fun ar_skipped_add_10_248_plus_223() = dilde("ar") {
        val log = write248 + listOf(348, 448, 498, 488, 478, 468, 463, 462, 461)
        val d = MistakeAnalyzer.analyze(248, "+", 223, log, 461)!!
        assertEquals(Kind.MISSING_STEP, d.kind)
        assertEquals(
            "في خانة الآحاد، لإضافة 3 نحتاج إلى قاعدة الأصدقاء الكبار: أضِف 10، اطرح صديقه الكبير 7. " +
                "لقد تخطّيت خطوة «أضِف 10». كان يجب أن تُضاف خرزة واحدة إلى عمود العشرات.",
            d.text,
        )
    }

    @Test
    fun ar_skipped_take_away_10_carry_23_minus_6() = dilde("ar") {
        val d = MistakeAnalyzer.analyze(23, "-", 6, listOf(0, 10, 20, 21, 22, 23, 28, 27), 27)!!
        assertEquals(Kind.MISSING_STEP, d.kind)
        assertTrue(d.text.contains("لقد تخطّيت خطوة «اطرح 10». كان يجب أن تُطرح خرزة واحدة من عمود العشرات."), d.text)
    }

    @Test
    fun ar_wrong_column() = dilde("ar") {
        val d = MistakeAnalyzer.analyze(21, "+", 13, listOf(0, 10, 20, 21, 31, 32, 33), 33)!!
        assertEquals(Kind.WRONG_COLUMN, d.kind)
        assertEquals(
            "في خانة الآحاد، لإضافة 3 نحتاج إلى الطريقة المباشرة: أضِف 3. كان يجب أن يكون عمود الآحاد 4، لكنه صار عندك 3.",
            d.text,
        )
    }

    @Test
    fun ar_wrong_first_number() = dilde("ar") {
        val log = listOf(0, 100, 200, 210, 220, 230, 235, 236, 237, 238, 338, 438, 448, 458, 461)
        val d = MistakeAnalyzer.analyze(248, "+", 223, log, 461)!!
        assertEquals(Kind.WRONG_FIRST_NUMBER, d.kind)
        assertEquals(
            "عند كتابة العدد الأول، كان يجب أن تكون خانة العشرات 4، لكنها صارت عندك 3. أما العدد الثاني فقد أنجزته بشكل صحيح!",
            d.text,
        )
    }

    @Test
    fun ar_at_move_ve_diagnose_write() = dilde("ar") {
        val log = write248 + listOf(348, 448, 458, 468, 463, 563)
        val d = MistakeAnalyzer.analyze(248, "+", 223, log, 563)!!
        assertEquals(Kind.AT_MOVE, d.kind)
        assertEquals("الخطأ هنا: في خانة الآحاد، لإضافة 3 نحتاج إلى قاعدة الأصدقاء الكبار: أضِف 10، اطرح صديقه الكبير 7.", d.text)
        assertEquals("يجب أن تكون خانة العشرات 4، لكن عندك 3.", MistakeAnalyzer.diagnoseWrite(248, 238))
    }

    @Test
    fun ar_step_phrases_and_names() = dilde("ar") {
        val m = StepExplainer.explain(8, HomeworkOp.ADD, 6)!!.moves.single()
        assertEquals(listOf("أضِف خرزة واحدة", "اطرح 5", "أضِف 10"), m.steps.map { MistakeAnalyzer.stepPhrase(it, m) })
        val s = StepExplainer.explain(10, HomeworkOp.SUB, 1)!!.moves.single()
        assertEquals(listOf("اطرح 10", "أضِف صديقه 9"), s.steps.map { MistakeAnalyzer.stepPhrase(it, s) })
        assertEquals("عشرات الآلاف", MistakeAnalyzer.columnName(4))
        assertEquals("العمود 6", MistakeAnalyzer.columnName(5))
        assertEquals(
            listOf("الطريقة المباشرة", "قاعدة الأصدقاء الصغار", "قاعدة الأصدقاء الكبار", "القاعدة المركّبة"),
            listOf(AbacusRule.DIRECT, AbacusRule.FIVE, AbacusRule.TEN, AbacusRule.BEAD).map { MistakeAnalyzer.ruleName(it) },
        )
    }

    @Test
    fun ar_rule_summary_ve_sayi_uyumu() = dilde("ar") {
        fun m(rule: AbacusRule?) = MistakeAnalyzer.SequenceMistake(1, 0, 1, 2, rule, null)
        assertEquals(
            "خطآن في قاعدة الأصدقاء الكبار وخطأ واحد في القاعدة المركّبة",
            MistakeAnalyzer.ruleSummary(listOf(m(AbacusRule.BEAD), m(AbacusRule.TEN), m(AbacusRule.TEN))),
        )
        assertEquals(
            "خطأ واحد عند كتابة العدد الأول، خطأ واحد في الخطوات المباشرة وخطأ واحد في قاعدة الأصدقاء الصغار",
            MistakeAnalyzer.ruleSummary(listOf(m(AbacusRule.FIVE), m(null), m(AbacusRule.DIRECT))),
        )
        assertEquals(listOf("3 أخطاء", "10 أخطاء", "11 خطأ", "103 أخطاء"), listOf(3, 10, 11, 103).map { MistakeAnalyzer.mistakesAr(it) })
        assertEquals(listOf("خرزة واحدة", "خرزتين", "4 خرزات", "12 خرزة"), listOf(1, 2, 4, 12).map { MistakeAnalyzer.beadsAr(it) })
    }

    @Test
    fun taninmayan_dil_turkce_kalir() = dilde("de") {
        assertEquals("birler", MistakeAnalyzer.columnName(0))
        assertEquals("10'luk kural", MistakeAnalyzer.ruleName(AbacusRule.TEN))
    }
}
