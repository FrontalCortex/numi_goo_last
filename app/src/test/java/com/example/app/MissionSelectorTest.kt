package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Görev seçimi kuralı ([MissionSelector]).
 *
 * Çalıştırma: `.\gradlew testDebugUnitTest --tests "*MissionSelectorTest"`
 */
class MissionSelectorTest {

    private val byId = MissionQuestCatalog.all.associateBy { it.id }
    private val uids = (1..200).map { "uid_$it" }
    private val days = (1..60).map { "2026-$it" }

    private fun isMarathon(id: String) = MissionSelector.isMarathonMission(byId.getValue(id))

    @Test
    fun daily_has_easy_medium_progress_structure() {
        for (uid in uids) for (day in days.take(10)) for (passed in listOf(true, false)) {
            val ids = MissionSelector.selectDaily(uid, day, 0, passed)
            assertEquals(3, ids.size)
            assertEquals(3, ids.distinct().size)
            assertTrue(ids.all { byId[it]?.availableWindows?.contains(MissionWindow.DAILY) == true })
            assertTrue(ids[0] in MissionSelector.DAILY_EASY_IDS)
            assertTrue(ids[1] in MissionSelector.DAILY_MEDIUM_IDS)
            if (passed) assertTrue("$uid $day $ids", isMarathon(ids[2]))
        }
    }

    @Test
    fun daily_no_marathon_missions_without_marathon() {
        for (uid in uids) for (day in days) {
            val ids = MissionSelector.selectDaily(uid, day, 0, hasMarathonPassed = false)
            assertFalse("$uid $day $ids", ids.any(::isMarathon))
        }
    }

    @Test
    fun daily_marathon_user_sees_both_star_and_record_missions_over_time() {
        val progress = days.map { MissionSelector.selectDaily("uid_1", it, 0, true)[2] }.toSet()
        assertEquals(setOf("chest_star_gain_2_daily", "chest_record_break_1_daily"), progress)
    }

    @Test
    fun weekly_marathon_missions_only_for_marathon_passers() {
        val weeks = (1..52).map { "2026-w$it" }
        var sawMarathon = false
        for (uid in uids.take(50)) for (week in weeks) {
            val without = MissionSelector.selectWeekly(uid, week, 0, hasMarathonPassed = false)
            assertEquals(3, without.size)
            assertFalse(without.any(::isMarathon))
            val with = MissionSelector.selectWeekly(uid, week, 0, hasMarathonPassed = true)
            assertEquals(3, with.distinct().size)
            if (with.any(::isMarathon)) sawMarathon = true
        }
        assertTrue(sawMarathon)
    }

    @Test
    fun same_uid_and_day_is_deterministic() {
        for (uid in uids.take(20)) for (day in days.take(20)) {
            assertEquals(
                MissionSelector.selectDaily(uid, day, 0, true),
                MissionSelector.selectDaily(uid, day, 0, true),
            )
            assertEquals(
                MissionSelector.selectWeekly(uid, day, 0, false),
                MissionSelector.selectWeekly(uid, day, 0, false),
            )
        }
    }

    @Test
    fun different_uids_get_different_sets_on_the_same_day() {
        for (day in days.take(10)) {
            val sets = uids.map { MissionSelector.selectDaily(it, day, 0, false) }.toSet()
            // Eski kuralda aynı gün herkes tek set görüyordu; artık kullanıcılara dağılmalı.
            assertTrue("$day: ${sets.size}", sets.size >= 5)
        }
    }

    @Test
    fun consecutive_days_are_not_stuck_on_one_mission() {
        // Eski tohumda ardışık günler aynı görevde takılıyordu (10 gün üst üste "2 yıldız").
        val easy = days.map { MissionSelector.selectDaily("uid_7", it, 0, false)[0] }
        assertTrue(easy.toSet().size == MissionSelector.DAILY_EASY_IDS.size)
        val longestRun = easy.zipWithNext().fold(1 to 1) { (run, best), (a, b) ->
            val r = if (a == b) run + 1 else 1
            r to maxOf(best, r)
        }.second
        assertTrue("longest run $longestRun", longestRun < 15)
    }

    @Test
    fun seed_differs_by_uid_day_nonce_and_window() {
        val base = MissionSelector.seed("a", "2026-1", 0, MissionWindow.DAILY)
        assertTrue(base != MissionSelector.seed("b", "2026-1", 0, MissionWindow.DAILY))
        assertTrue(base != MissionSelector.seed("a", "2026-2", 0, MissionWindow.DAILY))
        assertTrue(base != MissionSelector.seed("a", "2026-1", 1, MissionWindow.DAILY))
        assertTrue(base != MissionSelector.seed("a", "2026-1", 0, MissionWindow.WEEKLY))
    }

    // ── "Sobi testini bitir" (07.12.2026) ─────────────────────────────────

    private val sobi = MissionSelector.SOBI_TEST_MISSION_ID

    @Test
    fun sobi_test_mission_never_for_locked_users() {
        for (uid in uids) for (day in days) for (passed in listOf(true, false)) {
            val ids = MissionSelector.selectDaily(uid, day, 0, passed, sobiTestUnlocked = false)
            assertFalse("$uid $day $ids", sobi in ids)
        }
    }

    @Test
    fun locked_users_selection_is_unchanged_by_the_new_mission() {
        // Yeni görev kilitli çocuğun seçimini hiç değiştirmemeli (bugün seçilmiş görevler aynı kalsın).
        val old = MissionQuestCatalog.all.filter { it.id != sobi }
        for (uid in uids.take(50)) for (day in days.take(20)) for (passed in listOf(true, false)) {
            assertEquals(
                MissionSelector.selectDaily(uid, day, 0, passed, catalog = old),
                MissionSelector.selectDaily(uid, day, 0, passed, sobiTestUnlocked = false),
            )
        }
    }

    @Test
    fun sobi_test_mission_is_easy_for_unlocked_users() {
        var seen = 0
        for (uid in uids) for (day in days.take(10)) for (passed in listOf(true, false)) {
            val ids = MissionSelector.selectDaily(uid, day, 0, passed, sobiTestUnlocked = true)
            assertEquals(3, ids.distinct().size)
            assertTrue(ids[0] in MissionSelector.DAILY_EASY_IDS + sobi)
            assertTrue(ids[1] in MissionSelector.DAILY_MEDIUM_IDS)
            if (passed) assertTrue("$uid $day $ids", isMarathon(ids[2]))
            if (ids[0] == sobi) seen++
        }
        // KOLAY havuzunda 3 görevden biri: kabaca üçte bir.
        val total = uids.size * 10 * 2
        assertTrue("sobi $seen / $total", seen in (total / 5)..(total / 2))
    }

    @Test
    fun all_pool_ids_exist_in_catalog() {
        assertTrue(byId[sobi]?.availableWindows == setOf(MissionWindow.DAILY))
        (MissionSelector.DAILY_EASY_IDS + MissionSelector.DAILY_MEDIUM_IDS).forEach {
            assertTrue(it, byId[it]?.availableWindows?.contains(MissionWindow.DAILY) == true)
        }
    }
}
