// StreakRepository ölçüm kuyruğunun Android (StreakRepository.kt AnalyticsLogger.logStreak*) ile aynı anda, aynı
// ad ve Long parametrelerle olay ürettiğini doğrular.
package com.sorobit.shared.seri

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreakAnalyticsTest {

    @Test
    fun gunTutturulunceBirKezGunOlayi() {
        val d = SeriDuzenek()
        d.repo.bindToUser("uid-1")
        d.calis(5)
        d.repo.refresh()
        assertEquals(
            listOf(StreakAnalyticsEvent("streak_day_done", mapOf("streak_days" to 1L, "goal_minutes" to 5L))),
            d.repo.takeAnalyticsEvents(),
        )
        // Kuyruk alınınca boşalır; aynı gün ikinci tazeleme olay üretmez.
        assertTrue(d.repo.takeAnalyticsEvents().isEmpty())
        d.calis(5)
        d.repo.refresh()
        assertTrue(d.repo.takeAnalyticsEvents().isEmpty())
    }

    @Test
    fun hesapYokkenOlayYok() {
        val d = SeriDuzenek()
        d.calis(6)
        d.repo.refresh()
        assertTrue(d.repo.takeAnalyticsEvents().isEmpty())
    }

    @Test
    fun kirilmaBirKezVeKacanGunSayisiyla() {
        val d = SeriDuzenek()
        d.repo.bindToUser("uid-1")
        d.calis(5); d.repo.refresh()
        d.saat.gunAtla(); d.calis(5); d.repo.refresh()
        d.repo.takeAnalyticsEvents()
        d.saat.gunAtla(3)
        d.repo.refresh()
        assertEquals(
            listOf(StreakAnalyticsEvent("streak_broken", mapOf("streak_days" to 2L, "missed_days" to 3L))),
            d.repo.takeAnalyticsEvents(),
        )
        // Kırılma yazıldı: yeniden okuma ikinci olay üretmez.
        d.repo.refresh()
        assertTrue(d.repo.takeAnalyticsEvents().isEmpty())
    }

    @Test
    fun cokEskiSonGun31Sayilir() {
        val d = SeriDuzenek()
        d.repo.bindToUser("uid-1")
        d.calis(5); d.repo.refresh()
        d.repo.takeAnalyticsEvents()
        d.saat.gunAtla(40)
        d.repo.refresh()
        val olaylar = d.repo.takeAnalyticsEvents()
        assertEquals(1, olaylar.size)
        assertEquals(31L, olaylar[0].longParams["missed_days"])
    }

    @Test
    fun dondurmaKurtarinca() {
        val d = SeriDuzenek()
        d.repo.bindToUser("uid-1")
        d.calis(5); d.repo.refresh()
        d.saat.gunAtla(); d.calis(5); d.repo.refresh()
        d.repo.markFreezePurchased(1, d.gun(0))
        d.repo.takeAnalyticsEvents()
        d.saat.gunAtla(2)
        d.repo.refresh()
        assertEquals(
            listOf(StreakAnalyticsEvent("streak_freeze_used", mapOf("streak_days" to 2L, "streak_saved" to 1L))),
            d.repo.takeAnalyticsEvents(),
        )
    }

    @Test
    fun meydanOkumaBitinceBirKez() {
        val d = SeriDuzenek()
        d.repo.bindToUser("uid-1")
        d.repo.setChallengeDays(3)
        for (gun in 0 until 4) {
            if (gun > 0) d.saat.gunAtla()
            d.calis(5)
            d.repo.refresh()
        }
        val tamamlananlar = d.repo.takeAnalyticsEvents().filter { it.name == "streak_challenge_done" }
        assertEquals(listOf(StreakAnalyticsEvent("streak_challenge_done", mapOf("challenge_days" to 3L))), tamamlananlar)
    }

    @Test
    fun dondurmaYetmeyinceSeriKirilir() {
        val d = SeriDuzenek()
        d.repo.bindToUser("uid-1")
        d.calis(5); d.repo.refresh()
        d.repo.markFreezePurchased(1, d.gun(0))
        d.repo.takeAnalyticsEvents()
        d.saat.gunAtla(3)
        d.repo.refresh()
        val adlar = d.repo.takeAnalyticsEvents().map { it.name }
        assertEquals(listOf("streak_freeze_used", "streak_broken"), adlar)
    }
}
