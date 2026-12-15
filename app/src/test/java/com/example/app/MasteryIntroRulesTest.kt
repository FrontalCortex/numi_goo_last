package com.example.app

import com.example.app.mastery.MasteryIntroRules
import com.example.app.mastery.MasteryIntroRules.Result
import com.example.app.mastery.MasteryRules
import com.example.app.mastery.MasteryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ustalık tanıtım balonunun zamanlaması ve madalyonu (bölüm 25). */
class MasteryIntroRulesTest {

    private fun decide(
        rowFinished: Boolean = true,
        rowNoticed: Boolean = true,
        isTarget: Boolean = true,
        shows: Int = 0,
        roundCompleted: Boolean = false,
        cloudChecked: Boolean = true,
        guidePending: Boolean = false,
        mapCovered: Boolean = false,
        processDisplay: Boolean = false,
        marathonPending: Boolean = false,
    ) = MasteryIntroRules.decide(
        rowFinished, rowNoticed, isTarget, shows, roundCompleted, cloudChecked, guidePending, mapCovered,
        processDisplay, marathonPending,
    )

    @Test
    fun tetikYoksaYadaDurduruculardaYok() {
        assertEquals(Result(), decide(rowFinished = false, processDisplay = true))
        assertEquals(Result(), decide()) // tetik yok
        assertEquals(Result(show = true), decide(processDisplay = true))
        assertEquals(Result(show = true), decide(marathonPending = true))
        // Tur tamamlandıysa hiç; 3 gösterimden sonra hiç.
        assertEquals(Result(), decide(processDisplay = true, roundCompleted = true))
        assertEquals(Result(show = true), decide(processDisplay = true, shows = 2))
        assertEquals(Result(), decide(processDisplay = true, shows = MasteryIntroRules.MAX_SHOWS))
        // Bulut, örtülü harita, rekor rehberi, hedef olmayan madalyon.
        assertEquals(Result(waitCloud = true), decide(processDisplay = true, cloudChecked = false))
        assertEquals(Result(), decide(processDisplay = true, mapCovered = true))
        assertEquals(Result(), decide(processDisplay = true, guidePending = true))
        assertEquals(Result(), decide(processDisplay = true, isTarget = false))
        // Fark edilmemiş satır: kaydedilir (hedefse aynı anda gösterilebilir).
        assertEquals(Result(note = true), decide(rowNoticed = false))
        assertEquals(Result(note = true, show = true), decide(rowNoticed = false, processDisplay = true))
    }

    @Test
    fun maratonTetigiSonrakiDersDonusunde() {
        val t = 100_000L
        assertFalse(MasteryIntroRules.marathonReady(true, false, t, null))
        assertFalse(MasteryIntroRules.marathonReady(true, false, t, t - 800))
        assertFalse(MasteryIntroRules.marathonReady(true, false, t, t + 1_500))
        assertTrue(MasteryIntroRules.marathonReady(true, false, t, t + 120_000))
        // Önceki süreçte fark edildi: hazır; tüketildiyse ya da fark edilmediyse değil.
        assertTrue(MasteryIntroRules.marathonReady(true, false, null, null))
        assertFalse(MasteryIntroRules.marathonReady(true, true, null, null))
        assertFalse(MasteryIntroRules.marathonReady(false, false, null, null))
    }

    @Test
    fun eskiIntroShownBirSayilirBirlestirmeBuyukOlan() {
        assertEquals(1, MasteryIntroRules.effectiveShows(0, legacyIntroShown = true))
        assertEquals(2, MasteryIntroRules.effectiveShows(2, legacyIntroShown = true))
        assertEquals(0, MasteryIntroRules.effectiveShows(0, legacyIntroShown = false))
        val merged = MasteryRules.merge(
            MasteryState(introShows = 2, updatedAtMs = 1),
            MasteryState(introShows = 1, roundCompleted = true, updatedAtMs = 2),
        )
        assertEquals(2, merged.introShows)
        assertTrue(merged.roundCompleted)
    }

    @Test
    fun enYakinBitmisMadalyon() {
        assertNull(MasteryIntroRules.pickClosest(emptyList(), 10))
        assertEquals(9, MasteryIntroRules.pickClosest(listOf(3, 9, 14), 11))
        assertEquals(14, MasteryIntroRules.pickClosest(listOf(3, 9, 14), 13))
        // Eşitlikte öndeki.
        assertEquals(9, MasteryIntroRules.pickClosest(listOf(9, 13), 11))
    }

    /**
     * Uçtan uca: yeni hesap → maraton biter (sonuç ekranı örter) → ilk harita gösterimi (fark edilir,
     * rekor rehberi; balon yok) → ders → harita (balon 1) → ustalığa girip turu bitirmeden çıkar →
     * uygulama yeniden açılır (balon 2) → tekrar (balon 3) → 4. açılışta yok. Tur tamamlanınca hiç.
     */
    @Test
    fun yeniHesapAkisiVeSayac() {
        var shows = 0
        var noticed = false
        var noticedAt: Long? = null
        var consumed = false
        var lastReturn: Long? = null
        var process = true
        var roundCompleted = false
        fun bind(now: Long, cloud: Boolean = true, guide: Boolean = false, covered: Boolean = false): Result {
            val pending = MasteryIntroRules.marathonReady(noticed, consumed, noticedAt, lastReturn)
            val r = MasteryIntroRules.decide(
                true, noticed, true, shows, roundCompleted, cloud, guide, covered, process, pending,
            )
            if (r.note) { noticed = true; noticedAt = now }
            if (r.show) { shows++; if (pending) consumed = true }
            return r
        }
        fun lessonReturn(now: Long) { lastReturn = now; process = false }

        // Süreç başında maraton henüz bitmemişti; ilk ders dönüşü sürecin ilk gösterimini bitirir.
        lessonReturn(1_000)
        // Maraton bitti: sonuç ekranı örterken bulut yok / örtülü.
        assertEquals(Result(waitCloud = true), bind(2_000, cloud = false, covered = true))
        assertEquals(Result(), bind(2_500, covered = true))
        lessonReturn(3_000)
        // Harita göründü, rekor rehberi bekliyor: yalnız fark edilir.
        assertEquals(Result(note = true), bind(3_500, guide = true))
        // Rehber gösterildi; aynı gösterimde yeniden bağlansa da yok.
        assertEquals(Result(), bind(20_000))
        // Sonraki ders → harita: balon 1.
        lessonReturn(300_000)
        assertEquals(Result(show = true), bind(300_500))
        assertEquals(1, shows)
        // Ustalığa girildi ama tur bitmedi: durdurmaz. Sonraki ders dönüşünde tetik yok (tüketildi).
        lessonReturn(400_000)
        assertEquals(Result(), bind(400_500))
        // Uygulama yeniden açıldı (yeni süreç): balon 2, sonra 3; 4. açılışta yok.
        process = true; noticedAt = null; lastReturn = null
        assertEquals(Result(show = true), bind(10))
        process = true
        assertEquals(Result(show = true), bind(20))
        process = true
        assertEquals(Result(), bind(30))
        assertEquals(MasteryIntroRules.MAX_SHOWS, shows)
        // Tur tamamlandıysa sayaç dolmasa da hiç.
        shows = 0; roundCompleted = true; process = true
        assertEquals(Result(), bind(40))
    }
}
