package com.example.app

import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryRules
import com.example.app.mastery.MasteryUnit
import com.example.app.mastery.NumberRecognitionGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Sayı tanıma ustalığı (Bölüm 1 Ünite 1): her seviyede tek sayı, basamak doğru, abaküse sığar. */
class NumberRecognitionGeneratorTest {

    private val unit = MasteryUnit.NUMBER_RECOGNITION

    @Test
    fun herSeviyeTekSayiDogruBasamakTekrarsiz() {
        val random = Random(5)
        assertEquals(MasteryLadder.TOP, unit.ladder.size)
        for (level in unit.ladder) {
            assertEquals(1, unit.countFor(level))
            repeat(100) {
                val round = unit.sequences(level, MasteryRules.ROUND_QUESTIONS, random)
                assertEquals(MasteryRules.ROUND_QUESTIONS, round.size)
                round.forEach { seq ->
                    assertEquals(1, seq.size)
                    val n = seq.single()
                    assertEquals("s${level.number} $n", level.digits, n.toString().length)
                    assertTrue(n in 1..99_999)
                }
                // 1 basamakta 9 sayı var; 5 soru yine farklı olabilmeli.
                assertEquals(round.size, round.toSet().size)
            }
        }
    }

    @Test
    fun basamakArtiyorSifirPayiArtiyor() {
        unit.ladder.zipWithNext().forEach { (a, b) -> assertTrue(b.digits >= a.digits) }
        assertEquals(listOf(1, 2, 3, 4, 5), unit.ladder.map { it.digits }.distinct())
        assertTrue(NumberRecognitionGenerator.zeroShare(30) > NumberRecognitionGenerator.zeroShare(1))
        val random = Random(9)
        val zeros = (1..2000).sumOf { NumberRecognitionGenerator.number(5, 30, random).toString().drop(1).count { c -> c == '0' } }
        assertTrue("üst seviyede sıfırlı basamak $zeros", zeros > 2000 * 4 * 0.25)
    }
}
