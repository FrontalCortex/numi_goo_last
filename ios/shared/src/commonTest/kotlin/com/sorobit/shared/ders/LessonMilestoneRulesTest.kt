package com.sorobit.shared.ders

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LessonMilestoneRulesTest {

    @Test
    fun ilkGecerliKosuIlkVeEnIyiSureyiYazar() {
        val sonuc = LessonMilestoneRules.chestUpdate(null, 52, 90f, 1_000L)
        assertEquals(LessonMilestoneRules.ChestTimes(52, 1_000L, 52, 1_000L), sonuc)
    }

    @Test
    fun esikAltiVeGecersizSureSayilmaz() {
        assertNull(LessonMilestoneRules.chestUpdate(null, 52, 79.9f, 1L))
        assertNull(LessonMilestoneRules.chestUpdate(null, 0, 100f, 1L))
        assertFalse(LessonMilestoneRules.isCountableRun(null, 100f))
        assertFalse(LessonMilestoneRules.isCountableRun(40, 70f))
        assertTrue(LessonMilestoneRules.isCountableRun(40, 80f))
    }

    @Test
    fun yalnizcaDahaIyiSureEnIyiyiGunceller() {
        val onceki = LessonMilestoneRules.ChestTimes(80, 10L, 60, 20L)
        assertNull(LessonMilestoneRules.chestUpdate(onceki, 60, 100f, 30L))
        assertNull(LessonMilestoneRules.chestUpdate(onceki, 75, 100f, 30L))
        assertEquals(
            LessonMilestoneRules.ChestTimes(80, 10L, 45, 30L),
            LessonMilestoneRules.chestUpdate(onceki, 45, 85f, 30L),
        )
    }

    @Test
    fun haritaGidisDonusu() {
        val kayit = LessonMilestoneRules.ChestTimes(80, 10L, 60, 20L)
        assertEquals(kayit, LessonMilestoneRules.ChestTimes.fromMap(kayit.toMap()))
        assertNull(LessonMilestoneRules.ChestTimes.fromMap(null))
        assertNull(LessonMilestoneRules.ChestTimes.fromMap(mapOf("firstSec" to 3)))
        // Firestore sayıları Long gelir.
        val uzun = mapOf<String, Any?>("firstSec" to 80L, "bestSec" to 60L)
        assertEquals(LessonMilestoneRules.ChestTimes(80, 0L, 60, 0L), LessonMilestoneRules.ChestTimes.fromMap(uzun))
    }

    @Test
    fun yamaVeParcaKurallari() {
        val yama = LessonMilestoneRules.chestPatch(2, "p2_c01", LessonMilestoneRules.ChestTimes(5, 1L, 5, 1L))
        assertEquals(setOf("partId", "stableId", "chest"), yama.keys)
        assertEquals("2_p2_c01", LessonMilestoneRules.documentId(2, "p2_c01"))
        assertTrue(LessonMilestoneRules.isTrackedPart(6))
        assertFalse(LessonMilestoneRules.isTrackedPart(7))
    }
}
