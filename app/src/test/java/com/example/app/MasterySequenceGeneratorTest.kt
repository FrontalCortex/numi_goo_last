package com.example.app

import com.example.app.abacus.StepExplainer
import com.example.app.homework.AbacusRule
import com.example.app.homework.HomeworkOp
import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryRules
import com.example.app.mastery.MasterySequenceGenerator
import com.example.app.mastery.MasteryUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Ustalık döngüsünün üreticisi: her seviyede yalnız kuralsız hareket, doğru adet ve basamak. */
class MasterySequenceGeneratorTest {

    /** Dizi 0'dan toplanırken her sütun hareketi doğrudan mı (kural ve elde yok)? */
    private fun assertDirectOnly(sequence: List<Int>) {
        var total = 0L
        for (number in sequence) {
            val explanation = StepExplainer.explain(total, HomeworkOp.ADD, number.toLong())!!
            explanation.moves.forEach { move ->
                assertEquals("$sequence içinde $total + $number", setOf(AbacusRule.DIRECT), StepExplainer.rulesUsed(move))
                assertTrue("$sequence içinde elde var", move.steps.none { it.carry != null })
            }
            total = explanation.result
        }
    }

    @Test
    fun everyLevelProducesOnlyDirectMoves() {
        val random = Random(7)
        for (level in MasteryLadder.levels) {
            repeat(3000) {
                val count = MasteryUnit.ADDITION_DIRECT.countFor(level)
                val sequence = MasterySequenceGenerator.sequence(count, level.digits, random)
                assertEquals(count, sequence.size)
                sequence.forEach { assertEquals("seviye ${level.number}: $sequence", level.digits, it.toString().length) }
                assertTrue(sequence.all { it > 0 })
                assertDirectOnly(sequence)
            }
        }
    }

    @Test
    fun longestAllowedSequenceStillWorks() {
        val random = Random(11)
        repeat(2000) {
            val sequence = MasterySequenceGenerator.sequence(MasterySequenceGenerator.MAX_COUNT, 3, random)
            assertTrue(sequence.all { it >= 100 })
            assertDirectOnly(sequence)
        }
    }

    /** Sütun toplamı 9'u geçemiyor; cevaplar 9 / 99 / 999'a yığılmamalı. */
    @Test
    fun answersDoNotPileUpAtAllNines() {
        val random = Random(13)
        val unit = MasteryUnit.ADDITION_DIRECT
        for (level in MasteryLadder.levels) {
            val samples = 4000
            val nines = (0 until samples).count {
                MasterySequenceGenerator.sequence(unit.countFor(level), level.digits, random)
                    .sum().toString().all { c -> c == '9' }
            }
            val ratio = nines.toDouble() / samples
            println("seviye ${level.number}: tamamı 9 oranı = $ratio")
            assertTrue("seviye ${level.number}: $ratio", ratio < 0.15)
        }
    }

    @Test
    fun atMostOneZeroPerNumber() {
        val random = Random(3)
        repeat(3000) {
            MasterySequenceGenerator.sequence(3, 3, random).forEach { n ->
                assertTrue("$n", n.toString().count { it == '0' } <= 1)
            }
        }
    }

    @Test
    fun roundQuestionsAreDistinct() {
        val random = Random(5)
        for (level in MasteryLadder.levels) {
            repeat(200) {
                val round = MasterySequenceGenerator.round(
                    MasteryRules.ROUND_QUESTIONS, MasteryUnit.ADDITION_DIRECT.countFor(level), level.digits, random,
                )
                assertEquals(MasteryRules.ROUND_QUESTIONS, round.size)
                assertEquals("seviye ${level.number}: $round", round.size, round.toSet().size)
            }
        }
    }

    // Tek sütunda 3 sayı: toplam en çok 9 olduğundan 8 ve 9 çıkamaz. 4 de çıkamaz: dört alt
    // boncuğun hepsini alır, kalan iki sayıya yalnızca tek bir 5'lik boncuk kalır.
    @Test
    fun largeDigitsAppear() {
        val random = Random(9)
        val seen = (0 until 2000).flatMap { MasterySequenceGenerator.sequence(3, 1, random) }.toSet()
        assertEquals(setOf(1, 2, 3, 5, 6, 7), seen)
    }
}
