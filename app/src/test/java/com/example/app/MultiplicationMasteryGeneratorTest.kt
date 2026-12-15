package com.example.app

import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryRules
import com.example.app.mastery.MasteryUnit
import com.example.app.mastery.MulSpec
import com.example.app.mastery.MulStage
import com.example.app.mastery.MultiplicationMasteryGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Çarpma ustalığı: her ünite × 14 seviye; biçim, çarpım Int'e sığıyor, tur içinde tekrar yok, yığılma yok. */
class MultiplicationMasteryGeneratorTest {

    private val units = MasteryUnit.all.filter { it.multiplication != null }

    @Test
    fun sekizUniteVeDersSirasi() {
        assertEquals(
            listOf("p3u1", "p3u2", "p3u3", "p3u4", "p6u1", "p6u2", "p6u3", "p6u4"),
            units.map { it.code },
        )
        units.forEach {
            assertEquals(it.partId == 6, it.blind)
            assertEquals(null, it.rule)
            assertEquals(MasteryLadder.TOP, it.ladder.size)
            assertTrue(it.ladder.all { l -> it.countFor(l) == 1 })
        }
        assertEquals(listOf(MulStage.LESS_FIVE), MulSpec.P6_2X1_EASY.stages)
        assertEquals(listOf(MulStage.TWO), MulSpec.P6_2X2_EASY.stages)
    }

    @Test
    fun bantlarKolaydanZora() {
        // 3 biçim: 1–4, 5–9, 10–14; 2 biçim: 1–7, 8–14; 1 biçim: hepsi.
        assertEquals(listOf(0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2), (1..14).map { MulSpec.P3_2X1.band(it).first })
        assertEquals((1..14).map { if (it <= 7) 0 else 1 }, (1..14).map { MulSpec.P3_2X2.band(it).first })
        assertTrue((1..14).all { MulSpec.P6_2X1_EASY.band(it).first == 0 })
        // Bant içinde rakam ağırlığı artıyor (büyük rakam, seyrek 0).
        for (spec in units.map { it.multiplication!! }) {
            (1 until 14).forEach { l ->
                if (spec.band(l).first == spec.band(l + 1).first) {
                    assertTrue(MultiplicationMasteryGenerator.tilt(spec, l + 1) > MultiplicationMasteryGenerator.tilt(spec, l))
                }
            }
        }
    }

    @Test
    fun herSeviyeBicimdeTekrarsizVeYiginYok() {
        val random = Random(17)
        val failures = ArrayList<String>()
        for (unit in units) for (level in unit.ladder) {
            val spec = unit.multiplication!!
            val stage = spec.stageAt(level.number)
            val answers = HashMap<Int, Int>()
            var n = 0
            var zeros = 0
            var digits = 0
            repeat(200) {
                val round = unit.round(level, MasteryRules.ROUND_QUESTIONS, random)
                assertEquals(MasteryRules.ROUND_QUESTIONS, round.size)
                assertEquals("${unit.id} s${level.number} tekrar: $round", round.size, round.toSet().size)
                for (q in round) {
                    val op = q as MathOperation
                    assertTrue("${unit.id} s${level.number} ${stage.name}: $op", stage.contains(op))
                    val product = op.firstNumber!!.toLong() * op.secondNumber!!
                    assertTrue(product in 1..Int.MAX_VALUE.toLong())
                    answers.merge(product.toInt(), 1, Int::plus)
                    n++
                    val text = "${op.firstNumber}${op.secondNumber}"
                    zeros += text.count { it == '0' }
                    digits += text.length
                }
            }
            val top = answers.values.max().toDouble() / n
            println(
                "ÇARPMA ${unit.id} s${level.number} ${stage.name}: en sık cevap %.3f (%s), farklı cevap %d, sıfır rakam %.2f"
                    .format(top, answers.maxByOrNull { it.value }?.key, answers.size, zeros.toDouble() / digits),
            )
            // Kolay biçimlerde (onlar 1–5 × 2–5; 5–9 × 5–9) yalnız ~90–110 farklı çarpım var ve bazıları iki
            // yoldan çıkıyor (55×4 = 44×5): eşit dağılımda bile en sık cevap ~%2–4. Sınır %7.
            if (top > 0.07) failures += "${unit.id} s${level.number} yığılma $top"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    /** Basamaklar 14'te bitti; üstünde zorluk hedef süreden: 15–30'da kısalıyor, hiç uzamıyor. */
    @Test
    fun uzmanHedefSuresiKisaliyor() {
        for (unit in units) {
            val spec = unit.multiplication!!
            val ladder = unit.ladder
            assertTrue(ladder.all { it.answerTargetMs > 0 })
            // 15+ biçim 14'teki son biçim (bantlar 14'te bitti).
            (15..MasteryLadder.TOP).forEach { assertEquals(spec.stageAt(14), spec.stageAt(it)) }
            ladder.zipWithNext().filter { it.second.number > MasteryLadder.BASE_TOP }.forEach { (a, b) ->
                assertTrue("${unit.code} s${b.number}", b.answerTargetMs < a.answerTargetMs)
            }
            assertEquals(ladder[MasteryLadder.BASE_TOP - 1].answerTargetMs / 2, ladder.last().answerTargetMs)
        }
    }
}
