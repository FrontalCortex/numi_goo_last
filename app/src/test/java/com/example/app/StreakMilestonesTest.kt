package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Seri merdiveni: 2. gün boncuklu sandık ve 7 günlük bekleme (sunucudaki ikizle aynı kural). */
class StreakMilestonesTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test
    fun ikinciGunBoncukluSandik() {
        assertEquals(StreakMilestones.Reward(0, 0, beadChest = true), StreakMilestones.rewardFor(2))
        assertEquals(StreakMilestones.Reward(3, 0), StreakMilestones.rewardFor(3))
        assertNull(StreakMilestones.rewardFor(1))
    }

    @Test
    fun ilkSeridaIkinciGunSiradaki() {
        assertEquals(listOf(2, 3, 7), StreakMilestones.visible(streak = 1, claimed = emptySet()))
        assertEquals(listOf(2), StreakMilestones.claimable(streak = 2, claimed = emptySet()))
        assertEquals(listOf(3, 7, 14), StreakMilestones.visible(streak = 2, claimed = setOf(2)))
    }

    @Test
    fun beklemeSurerkenIkinciGunGizli() {
        assertEquals(listOf(3, 7, 14), StreakMilestones.visible(1, emptySet(), beadChestReady = false))
        assertEquals(emptyList<Int>(), StreakMilestones.claimable(2, emptySet(), beadChestReady = false))
        assertEquals(listOf(3), StreakMilestones.claimable(3, emptySet(), beadChestReady = false))
    }

    @Test
    fun yediGunlukBekleme() {
        assertTrue(StreakMilestones.beadChestReady(0L, now))
        assertFalse(StreakMilestones.beadChestReady(now - 6 * day, now))
        assertTrue(StreakMilestones.beadChestReady(now - 7 * day, now))
    }

    @Test
    fun olcumOdulTuru() {
        assertEquals("keys", StreakMilestones.claimedRewardType(3, 0))
        assertEquals("gold", StreakMilestones.claimedRewardType(0, 2000))
        assertEquals("keys_gold", StreakMilestones.claimedRewardType(1, 1))
        assertEquals("bead", StreakMilestones.beadChestRewardType("SOROBAN2"))
        assertEquals("bead_fallback_gold", StreakMilestones.beadChestRewardType(""))
    }

    @Test
    fun yarinTeaseriYalnizBirinciGundeVeSandikYarinAcilabilecekse() {
        assertTrue(StreakMilestones.showTomorrowBeadChestTeaser(1, 0L, now))
        assertFalse(StreakMilestones.showTomorrowBeadChestTeaser(2, 0L, now))
        assertFalse(StreakMilestones.showTomorrowBeadChestTeaser(0, 0L, now))
        // 6 gün önce açıldı: yarın 7. gün dolmuş olacak.
        assertTrue(StreakMilestones.showTomorrowBeadChestTeaser(1, now - 6 * day, now))
        assertFalse(StreakMilestones.showTomorrowBeadChestTeaser(1, now - 5 * day, now))
    }
}
