package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Mağaza hunisinin tek-sonuç kuralı ve süre kovaları ([ShopFunnel]).
 *
 * Sıra önemli: bir ziyarette reklam + anahtar olursa olay tek sonuç taşıyor; sıra bozulursa
 * GA4'teki huni payları sessizce kayar.
 *
 * Çalıştırma: `.\gradlew testDebugUnitTest --tests "*ShopFunnelTest"`
 */
class ShopFunnelTest {

    @Test
    fun `hicbir eylem yoksa none kalir`() {
        assertEquals(ShopFunnel.OUTCOME_NONE, ShopFunnel.mergeOutcome(ShopFunnel.OUTCOME_NONE, ShopFunnel.OUTCOME_NONE))
    }

    @Test
    fun `herhangi bir eylem none yerine gecer`() {
        listOf(
            ShopFunnel.OUTCOME_PURCHASE,
            ShopFunnel.OUTCOME_AD_REFILL,
            ShopFunnel.OUTCOME_KEY_REFILL,
            ShopFunnel.OUTCOME_AD_CHEST,
            ShopFunnel.OUTCOME_STREAK_FREEZE,
            ShopFunnel.OUTCOME_PRO_TAP,
        ).forEach { action ->
            assertEquals(action, ShopFunnel.mergeOutcome(ShopFunnel.OUTCOME_NONE, action))
        }
    }

    @Test
    fun `satin alma her seyi ezer, sonra reklamla can, sonra anahtarla can`() {
        var o = ShopFunnel.OUTCOME_NONE
        o = ShopFunnel.mergeOutcome(o, ShopFunnel.OUTCOME_PRO_TAP)
        o = ShopFunnel.mergeOutcome(o, ShopFunnel.OUTCOME_KEY_REFILL)
        assertEquals(ShopFunnel.OUTCOME_KEY_REFILL, o)
        o = ShopFunnel.mergeOutcome(o, ShopFunnel.OUTCOME_AD_REFILL)
        assertEquals(ShopFunnel.OUTCOME_AD_REFILL, o)
        o = ShopFunnel.mergeOutcome(o, ShopFunnel.OUTCOME_KEY_REFILL)
        assertEquals(ShopFunnel.OUTCOME_AD_REFILL, o)
        o = ShopFunnel.mergeOutcome(o, ShopFunnel.OUTCOME_PURCHASE)
        assertEquals(ShopFunnel.OUTCOME_PURCHASE, o)
        o = ShopFunnel.mergeOutcome(o, ShopFunnel.OUTCOME_AD_REFILL)
        assertEquals(ShopFunnel.OUTCOME_PURCHASE, o)
    }

    @Test
    fun `esit agirlikta ilk eylem kalir`() {
        assertEquals(
            ShopFunnel.OUTCOME_AD_CHEST,
            ShopFunnel.mergeOutcome(ShopFunnel.OUTCOME_AD_CHEST, ShopFunnel.OUTCOME_PRO_TAP),
        )
    }

    @Test
    fun `sure kovalari sinirlarda dogru`() {
        assertEquals("0-5", ShopFunnel.dwellBucket(-1L))
        assertEquals("0-5", ShopFunnel.dwellBucket(4_999L))
        assertEquals("5-15", ShopFunnel.dwellBucket(5_000L))
        assertEquals("5-15", ShopFunnel.dwellBucket(14_999L))
        assertEquals("15-60", ShopFunnel.dwellBucket(15_000L))
        assertEquals("15-60", ShopFunnel.dwellBucket(59_999L))
        assertEquals("60+", ShopFunnel.dwellBucket(60_000L))
    }
}
