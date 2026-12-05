package com.example.app

import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryRules
import com.example.app.mastery.MasteryState
import com.example.app.mastery.MasteryUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ustalık döngüsünün seri, uyarlama ve kupa kuralları. */
class MasteryRulesTest {

    private fun answers(start: MasteryState, vararg correct: Boolean): MasteryState =
        correct.fold(start) { state, c -> MasteryRules.applyAnswer(state, c).state }

    @Test
    fun ladderGetsHarderAndAdditionCapsAtThreeNumbers() {
        assertEquals((1..MasteryLadder.TOP).toList(), MasteryLadder.levels.map { it.number })
        val unit = MasteryUnit.ADDITION_DIRECT
        assertTrue(MasteryLadder.levels.all { unit.countFor(it) == 3 })
        MasteryLadder.levels.zipWithNext().forEach { (a, b) ->
            assertTrue("seviye ${b.number}", b.digits > a.digits || b.intervalMs < a.intervalMs)
        }
    }

    @Test
    fun cupsGrowWithStreakUpToCap() {
        assertEquals(listOf(10, 10, 15, 20, 25, 30, 30), (1..7).map { MasteryRules.cupsFor(it) })
        val state = answers(MasteryState(), true, true, true, true)
        assertEquals(55, state.cups)
        assertEquals(4, state.streak)
    }

    @Test
    fun wrongResetsStreakWithoutLosingCups() {
        val r = MasteryRules.applyAnswer(MasteryState(cups = 90, streak = 6), false)
        assertEquals(90, r.state.cups)
        assertEquals(0, r.state.streak)
        assertEquals(0, r.gained)
    }

    @Test
    fun cupsHaveNoCeiling() {
        val top = MasteryState(topLevel = MasteryLadder.TOP, playLevel = MasteryLadder.TOP, cups = 1_000_000, streak = 50)
        val r = MasteryRules.applyAnswer(top, true)
        assertEquals(1_000_030, r.state.cups)
        assertEquals(false, r.boosted)
        assertEquals(MasteryLadder.TOP, r.state.playLevel)
    }

    @Test
    fun streakRaisesLevelOnThirdFifthSeventh() {
        var state = MasteryState()
        val boosted = (1..7).filter {
            val r = MasteryRules.applyAnswer(state, true)
            state = r.state
            r.boosted
        }
        assertEquals(listOf(3, 5, 7), boosted)
        assertEquals(4, state.playLevel)
        assertEquals(4, state.topLevel)
    }

    @Test
    fun passingRoundRaisesLevelUnlessLastAnswerAlreadyDid() {
        assertEquals(2, MasteryRules.applyRound(MasteryState(), 1, 4, false).state.playLevel)
        assertEquals(3, MasteryRules.applyRound(MasteryState(topLevel = 3, playLevel = 3), 1, 5, true).state.playLevel)
    }

    @Test
    fun strugglingEasesAtMostTwoBelowTop() {
        var state = MasteryState(topLevel = 5, playLevel = 5)
        repeat(4) { state = MasteryRules.applyRound(state, state.playLevel, 1, false).state }
        assertEquals(listOf(5, 3), listOf(state.topLevel, state.playLevel))
        assertEquals(3, MasteryRules.applyRound(state, 3, 3, false).state.playLevel)
    }

    @Test
    fun topLevelRepeats() {
        val top = MasteryState(topLevel = MasteryLadder.TOP, playLevel = MasteryLadder.TOP)
        assertEquals(MasteryLadder.TOP, MasteryRules.applyRound(top, MasteryLadder.TOP, 5, false).state.playLevel)
    }

    @Test
    fun firstPassReportsEarlierFailsOnce() {
        var state = MasteryRules.applyRound(MasteryState(), 1, 1, false).state
        state = MasteryRules.applyRound(state, 1, 3, false).state
        val pass = MasteryRules.applyRound(state, 1, 4, false)
        assertEquals(2, pass.firstPassFails)
        assertNull(MasteryRules.applyRound(pass.state, 1, 5, false).firstPassFails)
    }

    @Test
    fun slowdownOnlyAfterWrong() {
        val level = MasteryLadder.level(1)
        assertEquals(3000L, MasteryRules.intervalFor(level, previousWrong = false))
        assertEquals(3300L, MasteryRules.intervalFor(level, previousWrong = true))
    }

    @Test
    fun mergeNeverLosesEarnings() {
        val device = MasteryState(topLevel = 6, playLevel = 6, cups = 200, passedLevels = setOf(1), opened = true, updatedAtMs = 10)
        val cloud = MasteryState(topLevel = 3, playLevel = 2, cups = 260, streak = 4, passedLevels = setOf(2), updatedAtMs = 20)
        val merged = MasteryRules.merge(device, cloud)
        assertEquals(6, merged.topLevel)
        assertEquals(4, merged.playLevel) // daha yeni kaydın 2'si, ulaşılan seviyenin en çok 2 altına çekildi
        assertEquals(260, merged.cups)
        assertEquals(4, merged.streak)
        assertEquals(setOf(1, 2), merged.passedLevels)
        assertEquals(true, merged.opened)
    }

    @Test
    fun uzmanMerdiveniDahaZorVeBaslangicDegismedi() {
        assertEquals(30, MasteryLadder.TOP)
        assertEquals(14, MasteryLadder.BASE_TOP)
        // 1–14 iki merdivende de aynı; taşan ünitelerde (onluk, boncuk) en çok 4 basamak.
        assertEquals(MasteryLadder.levels.take(14), MasteryLadder.levelsFourDigits.take(14))
        assertTrue(MasteryLadder.levelsFourDigits.all { it.digits <= 4 })
        assertEquals(5, MasteryLadder.levels.last().digits)
        for (unit in listOf(MasteryUnit.ADDITION_BEAD, MasteryUnit.ADDITION_TEN_BIG)) {
            unit.ladder.zipWithNext().forEach { (a, b) ->
                val harder = b.digits > a.digits || unit.countFor(b) > unit.countFor(a) || b.intervalMs < a.intervalMs
                assertTrue("${unit.id} s${b.number}", harder)
            }
            assertEquals(1000L, unit.ladder.last().intervalMs)
        }
    }

    @Test
    fun hizliTirmanisIkiSonraUc() {
        val s = MasteryState(topLevel = 3, playLevel = 3)
        val first = MasteryRules.applyRound(s, 3, 5, false, fast = true)
        assertEquals(5, first.state.playLevel)
        assertEquals(1, first.state.fastRounds)
        val second = MasteryRules.applyRound(first.state, 5, 5, false, fast = true)
        assertEquals(8, second.state.playLevel)
        assertEquals(2, second.state.fastRounds)
        // Yavaş tur sayacı sıfırlar: eski kural (+1).
        val slow = MasteryRules.applyRound(second.state, 8, 5, false, fast = false)
        assertEquals(9, slow.state.playLevel)
        assertEquals(0, slow.state.fastRounds)
        // Hızlı ama bir hata: hızlı tırmanış yok.
        val oneWrong = MasteryRules.applyRound(first.state, 5, 4, false, fast = true)
        assertEquals(6, oneWrong.state.playLevel)
        assertEquals(0, oneWrong.state.fastRounds)
        // Tavanı aşmaz.
        val nearTop = MasteryState(topLevel = MasteryLadder.TOP - 1, playLevel = MasteryLadder.TOP - 1, fastRounds = 3)
        assertEquals(MasteryLadder.TOP, MasteryRules.applyRound(nearTop, MasteryLadder.TOP - 1, 5, false, true).state.playLevel)
    }

    @Test
    fun yavasCarpmaSeriAtlamasiVermez() {
        val s = MasteryState(streak = 2, playLevel = 16, topLevel = 16)
        val blocked = MasteryRules.applyAnswer(s, true, allowBoost = false)
        assertEquals(16, blocked.state.playLevel)
        assertEquals(3, blocked.state.streak)
        assertEquals(MasteryRules.cupsFor(3), blocked.gained)
        assertEquals(17, MasteryRules.applyAnswer(s, true).state.playLevel)
        // Hız sınırı: dizide 2 sn + basamak başına 1 sn; çarpmada seviyenin hedef süresi.
        assertEquals(5000L, MasteryRules.fastLimitMs(MasteryLadder.level(10), false))
        val mul = MasteryUnit.all.first { it.multiplication != null }
        assertEquals(mul.level(20).answerTargetMs, MasteryRules.fastLimitMs(mul.level(20), true))
    }

    /** Her zaman doğru cevaplayan çocuğun 14'e ve tavana kaç turda vardığı (seri atlaması dahil). */
    private fun roundsTo(target: Int, fast: Boolean): Int {
        var state = MasteryState()
        var rounds = 0
        while (state.playLevel < target) {
            val start = state.playLevel
            var boosted = false
            repeat(MasteryRules.ROUND_QUESTIONS) {
                val r = MasteryRules.applyAnswer(state, true)
                state = r.state
                boosted = r.boosted
            }
            state = MasteryRules.applyRound(state, start, MasteryRules.ROUND_QUESTIONS, boosted, fast).state
            rounds++
            check(rounds < 100)
        }
        return rounds
    }

    @Test
    fun uzmanKacTurdaTirmaniyor() {
        val slow14 = roundsTo(14, fast = false)
        val slowTop = roundsTo(MasteryLadder.TOP, fast = false)
        val fast14 = roundsTo(14, fast = true)
        val fastTop = roundsTo(MasteryLadder.TOP, fast = true)
        println("UZMAN_SIM 14: eski=$slow14 hizli=$fast14; ${MasteryLadder.TOP}: eski=$slowTop hizli=$fastTop")
        assertTrue(fast14 < slow14)
        assertTrue(fastTop < slowTop)
    }
}
