package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** PlanStatus.effectivePlan: abonelik süresi ve yayın hediyesi (giftProUntil). */
class PlanStatusTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun plan(stored: String?, expires: Long? = null, gift: Long? = null) =
        PlanStatus.effectivePlan(stored, expires, gift, now)

    @Test fun alanYoksaFree() = assertEquals("Free", plan(null))

    @Test fun suresiGecenAbonelikFree() = assertEquals("Free", plan("Pro", now - 1))

    @Test fun hediyeSuruyorsaPro() = assertEquals("Pro", plan("Free", gift = now + day))

    @Test fun hediyeBittiyseFree() = assertEquals("Free", plan("Free", gift = now - 1))

    @Test fun hediyeLiteyiProYapar() = assertEquals("Pro", plan("Lite", now + day, now + day))

    @Test fun hediyeBitinceLiteKalir() = assertEquals("Lite", plan("Lite", now + day, now - 1))

    @Test fun premiumHediyedenEtkilenmez() = assertEquals("Premium", plan("Premium", gift = now + day))

    private fun label(stored: String?, expires: Long? = null, gift: Long? = null, teacher: Boolean = false) =
        PlanStatus.analyticsLabel(stored, expires, gift, teacher, now)

    @Test fun etiketFree() = assertEquals("free", label(null))
    @Test fun etiketHediye() = assertEquals("gift", label("Free", gift = now + day))
    @Test fun etiketHediyeBitti() = assertEquals("free", label("Free", gift = now - 1))
    @Test fun etiketLite() = assertEquals("lite", label("Lite", now + day))
    @Test fun etiketHediyeliLite() = assertEquals("gift", label("Lite", now + day, now + day))
    @Test fun etiketPro() = assertEquals("pro", label("Pro", now + day, now + day))
    @Test fun etiketPremium() = assertEquals("pro", label("Premium"))
    @Test fun etiketSuresiGecenPro() = assertEquals("free", label("Pro", now - 1))
    @Test fun etiketOgretmen() = assertEquals("teacher", label("Pro", gift = now + day, teacher = true))

    @Test fun hediyeliKullaniciProSayilir() =
        assertEquals(true, PlanStatus.isProPlan(plan(null, gift = now + day)))
}
