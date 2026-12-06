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
    fun ayarlanmisCocuktaSeriTekBasinaSeviyeArtirmaz() {
        // Kupa çarpanı aynı; çocuk bir kez zorlandıysa (calibrated) seviye yalnız pencereden: 6/6'da +1.
        var state = MasteryState(calibrated = true)
        val ups = (1..7).filter {
            val r = MasteryRules.applyAnswer(state, true)
            state = r.state
            r.boosted
        }
        assertEquals(listOf(6), ups)
        assertEquals(2, state.playLevel)
        assertEquals("1", state.recent) // değişiklikte pencere sıfırlandı, sonra 1 cevap
        assertEquals(1, state.sinceChange)
    }

    @Test
    fun hizlandiriciZorlanmayanCocuktaSeriyleTirmanir() {
        // Henüz hiç inmemiş çocuk: 5 doğru seride +1, sonra seri sürdükçe her 2 doğruda +1.
        var state = MasteryState()
        val ups = (1..9).filter {
            val r = MasteryRules.applyAnswer(state, true)
            state = r.state
            r.boosted
        }
        assertEquals(listOf(5, 7, 9), ups)
        // Pencere bir kez indirince hızlandırıcı kapanır (kayıtta calibrated).
        var s = MasteryState(topLevel = 5, playLevel = 5)
        repeat(6) { s = MasteryRules.applyAnswer(s, false).state }
        assertTrue(s.calibrated)
        assertEquals(4, s.playLevel)
        val after = (1..5).filter {
            val r = MasteryRules.applyAnswer(s, true)
            s = r.state
            r.boosted
        }
        assertEquals(emptyList<Int>(), after)
    }

    @Test
    fun pencereEsikleriVeSalinimFreni() {
        val a = MasteryRules.ADAPT
        // En az 6 cevap ve son değişiklikten beri en az 6 cevap.
        assertEquals(0, MasteryRules.levelStep("11111", 5, a))
        assertEquals(1, MasteryRules.levelStep("111111", 6, a))
        assertEquals(0, MasteryRules.levelStep("111111", 5, a))
        // 10'luk pencerede 9/10 artış, 8/10 kalır, 7/10 iniş (eşik %75).
        assertEquals(1, MasteryRules.levelStep("1111111110", 10, a))
        assertEquals(0, MasteryRules.levelStep("1111111100", 10, a))
        assertEquals(-1, MasteryRules.levelStep("1111111000", 10, a))
        assertEquals(-1, MasteryRules.levelStep("1111110000", 10, a))
        assertEquals(-1, MasteryRules.levelStep("110000", 6, a))
    }

    @Test
    fun zorlanincaUlasilaninEnCokIkiAltina() {
        var state = MasteryState(topLevel = 5, playLevel = 5)
        val downs = (1..20).filter {
            val r = MasteryRules.applyAnswer(state, false)
            state = r.state
            r.eased
        }
        // Her 6 yanlışta bir iniş, 3'te durur (görünen hiçbir şey düşmüyor: topLevel 5).
        assertEquals(listOf(6, 12), downs)
        assertEquals(listOf(5, 3), listOf(state.topLevel, state.playLevel))
    }

    @Test
    fun turSonuSeviyeyiYalnizHizliTirmanisDegistirir() {
        val s = MasteryState(topLevel = 3, playLevel = 3, recent = "11", sinceChange = 2)
        val pass = MasteryRules.applyRound(s, 3, 4)
        assertTrue(pass.passed)
        assertEquals(3, pass.state.playLevel)
        assertEquals("11", pass.state.recent)
        val fail = MasteryRules.applyRound(s, 3, 1)
        assertEquals(false, fail.passed)
        assertEquals(3, fail.state.playLevel)
        val top = MasteryState(topLevel = MasteryLadder.TOP, playLevel = MasteryLadder.TOP)
        assertEquals(MasteryLadder.TOP, MasteryRules.applyRound(top, MasteryLadder.TOP, 5, true).state.playLevel)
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
        val s = MasteryState(topLevel = 3, playLevel = 3, recent = "111", sinceChange = 3)
        val first = MasteryRules.applyRound(s, 3, 5, fast = true)
        assertEquals(5, first.state.playLevel)
        assertEquals(1, first.state.fastRounds)
        assertEquals("", first.state.recent) // seviye değişti: pencere sıfırlandı
        assertEquals(0, first.state.sinceChange)
        val second = MasteryRules.applyRound(first.state, 5, 5, fast = true)
        assertEquals(8, second.state.playLevel)
        assertEquals(2, second.state.fastRounds)
        // Yavaş tur sayacı sıfırlar, seviye değişmez.
        val slow = MasteryRules.applyRound(second.state, 8, 5, fast = false)
        assertEquals(8, slow.state.playLevel)
        assertEquals(0, slow.state.fastRounds)
        // Hızlı ama bir hata: hızlı tırmanış yok.
        val oneWrong = MasteryRules.applyRound(first.state, 5, 4, fast = true)
        assertEquals(5, oneWrong.state.playLevel)
        assertEquals(0, oneWrong.state.fastRounds)
        // Tavanı aşmaz.
        val nearTop = MasteryState(topLevel = MasteryLadder.TOP - 1, playLevel = MasteryLadder.TOP - 1, fastRounds = 3)
        assertEquals(MasteryLadder.TOP, MasteryRules.applyRound(nearTop, MasteryLadder.TOP - 1, 5, true).state.playLevel)
    }

    @Test
    fun yavasCarpmaSeviyeArtirmaz() {
        val s = MasteryState(streak = 4, playLevel = 16, topLevel = 16, recent = "11111", sinceChange = 5)
        val blocked = MasteryRules.applyAnswer(s, true, allowBoost = false)
        assertEquals(16, blocked.state.playLevel)
        assertEquals(5, blocked.state.streak)
        assertEquals("111111", blocked.state.recent)
        assertEquals(MasteryRules.cupsFor(5), blocked.gained)
        assertEquals(17, MasteryRules.applyAnswer(s, true).state.playLevel)
        // Hız sınırı: dizide 2 sn + basamak başına 1 sn; çarpmada seviyenin hedef süresi.
        assertEquals(5000L, MasteryRules.fastLimitMs(MasteryLadder.level(10), false))
        val mul = MasteryUnit.all.first { it.multiplication != null }
        assertEquals(mul.level(20).answerTargetMs, MasteryRules.fastLimitMs(mul.level(20), true))
    }

    @Test
    fun birlestirmePencereyiYenidenAlir() {
        val device = MasteryState(recent = "10101", sinceChange = 3, updatedAtMs = 10)
        val cloud = MasteryState(recent = "11111", sinceChange = 7, updatedAtMs = 20)
        val merged = MasteryRules.merge(device, cloud)
        assertEquals("11111", merged.recent)
        assertEquals(7, merged.sinceChange)
    }
}
