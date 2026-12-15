package com.example.app

import com.example.app.GiftProExpiryRules.Notice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Hediye Pro bitiş uyarısı: gün sayısı, günde bir kez, "bitti" bir kez. */
class GiftProExpiryRulesTest {

    private val day = 24L * 60 * 60 * 1000
    private val hour = 60L * 60 * 1000
    private val tr = 3 * hour // Türkiye UTC+3

    // 06.12.2026 12:00 Türkiye saati
    private val now = java.time.Instant.parse("2026-12-06T09:00:00Z").toEpochMilli()
    private val today = GiftProExpiryRules.epochDay(now, tr)

    private fun decide(
        until: Long?,
        source: String? = "launch_2026_11",
        paid: Boolean = false,
        teacher: Boolean = false,
        lastDay: Long? = null,
        endedSeen: Long? = null,
        at: Long = now,
    ) = GiftProExpiryRules.decide(until, source, paid, teacher, at, tr, tr, lastDay, endedSeen)

    @Test fun hediyeYoksaYok() = assertNull(decide(null))

    @Test fun dortGunKalaYok() = assertNull(decide(now + 4 * day))

    @Test fun ucGunKala() = assertEquals(Notice.Ending(3), decide(now + 3 * day))

    @Test fun yarin() = assertEquals(Notice.Ending(1), decide(now + day))

    @Test fun bugunGeceyarisindanOnce() = assertEquals(Notice.Ending(0), decide(now + 5 * hour))

    /** 12:00'de 13 saat sonrası ertesi gün 01:00: takvimde "yarın". */
    @Test fun geceyarisiniGecenYarinSayilir() = assertEquals(Notice.Ending(1), decide(now + 13 * hour))

    @Test fun ayniGunIkinciKezYok() = assertNull(decide(now + day, lastDay = today))

    /** Dün uyarıldı, bugün (ertesi gün 01:00) yeniden: bitiş bugün 12:00. */
    @Test fun ertesiGunTekrar() = assertEquals(Notice.Ending(0), decide(now + day, lastDay = today, at = now + 13 * hour))

    @Test fun ogretmeneYok() = assertNull(decide(now + day, teacher = true))

    @Test fun ucretliAboneyeYok() = assertNull(decide(now + day, paid = true))

    @Test fun kursProsunaYok() = assertNull(decide(now + day, source = "course"))

    @Test fun davetHediyesindeVar() = assertEquals(Notice.Ending(2), decide(now + 2 * day, source = "referral"))

    @Test fun bittiBirKez() = assertEquals(Notice.Ended, decide(now - hour))

    @Test fun bittiGorulduyseYok() = assertNull(decide(now - hour, endedSeen = now - hour))

    @Test fun bittiYeniHediyeYeniDongu() = assertEquals(Notice.Ended, decide(now - hour, endedSeen = now - 20 * day))

    @Test fun cokEskiBitisYok() = assertNull(decide(now - 8 * day))

    @Test fun bittiAmaBugunUyarildiysaYarin() = assertNull(decide(now - hour, lastDay = today))

    @Test fun olcumDegerleri() {
        assertEquals("d3", GiftProExpiryRules.outcome(Notice.Ending(3)))
        assertEquals("d0", GiftProExpiryRules.outcome(Notice.Ending(0)))
        assertEquals("ended", GiftProExpiryRules.outcome(Notice.Ended))
    }
}
