package com.example.app

import com.example.app.abacus.StepExplainer
import com.example.app.homework.AbacusRule
import com.example.app.homework.HomeworkOp
import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Ünite listesi ve merdivenler: kimlikler tekil, madalyon bulunuyor, Bölüm 1 değişmedi. */
class MasteryUnitTest {

    private val anchors = mapOf(
        "p1_number_recognition" to "p1_i04_unite_maratonu",
        "p1_addition_direct" to "p1_i10_unite_maratonu",
        "p1_addition_five" to "p1_i15_unite_maratonu",
        "p1_addition_ten_small" to "p1_i21_unite_maratonu",
        "p1_addition_ten_big" to "p1_i27_unite_maratonu",
        "p1_addition_bead" to "p1_i32_unite_maratonu",
        "p2_subtraction_direct" to "p2_i03_unite_maratonu",
        "p2_subtraction_five" to "p2_i08_unite_maratonu",
        "p2_subtraction_ten" to "p2_i14_unite_maratonu",
        "p2_subtraction_bead" to "p2_i19_unite_maratonu",
        "p4_blind_addition_direct" to "p4_i04_unite_maratonu",
        "p4_blind_addition_five" to "p4_i09_unite_maratonu",
        "p4_blind_addition_ten_small" to "p4_i14_unite_maratonu",
        "p4_blind_addition_ten_big" to "p4_i19_unite_maratonu",
        "p4_blind_addition_bead" to "p4_i24_unite_maratonu",
        "p5_blind_subtraction_direct" to "p5_i04_unite_maratonu",
        "p5_blind_subtraction_five" to "p5_i09_unite_maratonu",
        "p5_blind_subtraction_ten" to "p5_i14_unite_maratonu",
        "p5_blind_subtraction_bead" to "p5_i19_unite_maratonu",
        "p3_multiplication_2x1" to "p3_i04_unite_maratonu",
        "p3_multiplication_2x2" to "p3_i09_unite_maratonu",
        "p3_multiplication_3x1" to "p3_i14_unite_maratonu",
        "p3_multiplication_3x2" to "p3_i19_unite_maratonu",
        "p6_blind_multiplication_2x1_easy" to "p6_i04_unite_maratonu",
        "p6_blind_multiplication_2x1_hard" to "p6_i09_unite_maratonu",
        "p6_blind_multiplication_2x2_easy" to "p6_i14_unite_maratonu",
        "p6_blind_multiplication_2x2_hard" to "p6_i19_unite_maratonu",
    )

    @Test
    fun kimliklerTekilVeMadalyonBulunuyor() {
        val all = MasteryUnit.all
        assertEquals(anchors.keys.toList(), all.map { it.id })
        for (field in listOf<(MasteryUnit) -> String>({ it.id }, { it.analyticsId }, { it.code }, { it.anchorId })) {
            assertEquals(all.size, all.map(field).toSet().size)
        }
        for (unit in all) {
            assertEquals(anchors[unit.id], unit.anchorId)
            assertTrue(unit.anchorId, unit.anchorId.startsWith("p${unit.partId}_"))
            assertEquals(unit.anchorId.removeSuffix("_unite_maratonu") + "_ustalik", unit.analyticsId)
            assertSame(unit, MasteryUnit.forAnchor(unit.partId, unit.anchorId))
            assertSame(unit, MasteryUnit.byId(unit.id))
            assertNull(MasteryUnit.forAnchor(unit.partId + 10, unit.anchorId))
        }
        assertSame(MasteryUnit.NUMBER_RECOGNITION, MasteryUnit.forAnchor(1, "p1_i04_unite_maratonu"))
        assertNull(MasteryUnit.forAnchor(1, "p1_i03_3_4_5_basamakli_sayilar"))
        // Madalyonun durduğu maraton derslerde gerçekten var (kaynak ucuzca okunabiliyorsa).
        val source = listOf(
            File("src/main/java/com/example/app/GlobalLessonData.kt"),
            File("app/src/main/java/com/example/app/GlobalLessonData.kt"),
        ).firstOrNull { it.exists() }?.readText()
        if (source != null) for (unit in all) {
            assertTrue(unit.anchorId, source.contains("stableId = \"${unit.anchorId}\""))
        }
    }

    @Test
    fun bolumBirDegismedi() {
        val p1 = MasteryUnit.all.filter { it.partId == 1 }
        // u0: sonradan eklenen sayı tanıma (Ünite 1); u1–u5 kayıtlarda, yeniden numaralanmadı.
        assertEquals(listOf("u0", "u1", "u2", "u3", "u4", "u5"), p1.map { it.code })
        assertEquals(listOf(1, 3, 3, 5, 5, 3), p1.map { it.maxCount })
        assertSame(MasteryLadder.recognitionLevels, MasteryUnit.NUMBER_RECOGNITION.ladder)
        assertNull(MasteryUnit.ADDITION_DIRECT.rule)
        p1.filter { !it.recognition }.forEach {
            assertFalse(it.blind)
            // Elde/ödünç taşan ünitelerde (onluk, boncuk) uzman tavanı 4 basamak: abaküste 5 çubuk var.
            assertSame(if (it.rule?.spills == true) MasteryLadder.levelsFourDigits else MasteryLadder.levels, it.ladder)
            assertEquals(MasteryLadder.levels.take(MasteryLadder.BASE_TOP), it.ladder.take(MasteryLadder.BASE_TOP))
            assertEquals(MasteryLadder.level(7), it.level(7))
        }
        MasteryUnit.all.filter { it.partId == 2 }.forEach {
            assertFalse(it.blind)
            assertEquals(HomeworkOp.SUB, it.rule!!.op)
        }
        MasteryUnit.all.filter { it.partId == 4 }.forEach {
            assertTrue(it.blind)
            assertEquals(HomeworkOp.ADD, it.rule?.op ?: HomeworkOp.ADD)
        }
        // Bölüm 5 körleme çıkarma: 1–14'te ilk sayı da en çok 2 basamak (dersler 80–99); uzmanda ödünçlüde 4.
        val p5 = MasteryUnit.all.filter { it.partId == 5 }
        assertEquals(listOf("p5u1", "p5u2", "p5u3", "p5u4"), p5.map { it.code })
        p5.forEach { unit ->
            assertTrue(unit.blind)
            assertEquals(HomeworkOp.SUB, unit.rule!!.op)
            unit.ladder.forEach {
                val cap = if (it.number <= MasteryLadder.BASE_TOP) 2 else 4
                assertTrue(unit.id, unit.rule!!.firstDigits(it.digits) <= cap)
            }
        }
    }

    @Test
    fun merdivenlerAyniBoydaVeKorlemeIkiBasamak() {
        for (unit in MasteryUnit.all) {
            val ladder = unit.ladder
            assertEquals(MasteryLadder.TOP, ladder.size)
            assertEquals((1..MasteryLadder.TOP).toList(), ladder.map { it.number })
            assertEquals(ladder.first(), unit.level(0))
            assertEquals(ladder.last(), unit.level(99))
            if (!unit.blind || unit.multiplication != null) continue
            // Körlemede 1–14 aralık derslerdeki gibi 3000 → 2000 ms, en çok 2 basamak; uzman (15+) 3 basamak,
            // 2400 → 1200 ms.
            ladder.forEach {
                if (it.number <= MasteryLadder.BASE_TOP) assertTrue(it.digits <= 2 && it.intervalMs in 2000L..3000L)
                else assertTrue(it.digits <= 3 && it.intervalMs in 1200L..2400L)
            }
            // Bant içinde her seviye ya daha hızlı ya daha çok basamak / sayı; bant başında gevşeme serbest.
            ladder.zipWithNext().forEach { (a, b) ->
                val bandStart = b.number == 5 || b.number == 10 || b.number == 15 || b.number == 23
                val harder = b.digits > a.digits || unit.countFor(b) > unit.countFor(a) || b.intervalMs < a.intervalMs
                assertTrue("${unit.id} s${b.number}", bandStart || harder)
                if (bandStart && unit.countFor(b) == unit.countFor(a) && b.digits == a.digits) {
                    assertTrue("${unit.id} s${b.number} geriliyor", b.intervalMs < a.intervalMs)
                }
            }
        }
    }

    /** Körleme kuralsız toplama: kendi merdiveniyle yalnız doğrudan hareket, yığılma sınırları. */
    @Test
    fun korlemeKuralsizToplama() {
        val unit = MasteryUnit.BLIND_ADDITION_DIRECT
        assertNull(unit.rule)
        val random = Random(11)
        for (level in unit.ladder) {
            val answers = HashMap<Int, Int>()
            repeat(200) {
                for (seq in unit.sequences(level, 5, random)) {
                    assertEquals(unit.countFor(level), seq.size)
                    var total = 0L
                    for (n in seq) {
                        assertEquals("$seq", level.digits, n.toString().length)
                        val e = StepExplainer.explain(total, HomeworkOp.ADD, n.toLong())!!
                        e.moves.forEach { assertEquals("$seq", setOf(AbacusRule.DIRECT), StepExplainer.rulesUsed(it)) }
                        total = e.result
                    }
                    answers.merge(total.toInt(), 1, Int::plus)
                }
            }
            val top = answers.values.max().toDouble() / answers.values.sum()
            // Tek basamakta 3 sayıyla kuralsız toplamanın olası cevabı çok az (Bölüm 1'deki üreticinin
            // aynısı, ~%40); kurallı ünitelerin %38 sınırı burada değil, 2 basamakta yine %18.
            val limit = if (level.digits == 1) 0.45 else 0.18
            assertTrue("s${level.number} yığılma $top", top <= limit)
        }
    }
}
