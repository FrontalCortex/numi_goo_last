package com.example.app

import com.example.app.R

enum class MissionCounterType {
    STEP_FINISH,
    STEP_INCREMENT,
    PERFECT_STEP_INCREMENT,
    CHEST_RECORD_BREAK,
    CHEST_STAR_GAIN,
    LEARN_MINUTES,
    /** Bitirilen Sobi testi (günlük ya da ek; yarıda bırakılan sayılmaz): HomeworkPlayerFragment.finishSobiTest. */
    SOBI_TEST_FINISH,
}

data class MissionQuestDefinition(
    val id: String,
    val titleResId: Int,
    val target: Int,
    val counterType: MissionCounterType,
    val availableWindows: Set<MissionWindow> = setOf(MissionWindow.DAILY, MissionWindow.WEEKLY),
)

object MissionQuestCatalog {
    val all: List<MissionQuestDefinition> = listOf(
        MissionQuestDefinition(
            id = "finish_step_2",
            titleResId = R.string.mission_finish_two_lessons,
            target = 2,
            counterType = MissionCounterType.STEP_FINISH,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        // Kimlik eski kaldı (bugünkü seçim/ödül bayrakları bozulmasın); sayaç ders ADIMI sayıyor,
        // metin de artık "5 ders adımı bitir".
        MissionQuestDefinition(
            id = "finish_lessons_5",
            titleResId = R.string.mission_finish_five_steps,
            target = 5,
            counterType = MissionCounterType.STEP_INCREMENT,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        // ORTA havuzu için: 3 tam ders (bkz. MissionSelector).
        MissionQuestDefinition(
            id = "finish_step_3",
            titleResId = R.string.mission_finish_three_lessons,
            target = 3,
            counterType = MissionCounterType.STEP_FINISH,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        MissionQuestDefinition(
            id = "finish_lessons_perfect_2",
            titleResId = R.string.mission_finish_two_lessons_perfect,
            target = 2,
            counterType = MissionCounterType.PERFECT_STEP_INCREMENT,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        MissionQuestDefinition(
            id = "chest_record_break_1",
            titleResId = R.string.mission_break_chest_record,
            target = 1,
            counterType = MissionCounterType.CHEST_RECORD_BREAK,
            availableWindows = setOf(MissionWindow.WEEKLY),
        ),
        MissionQuestDefinition(
            id = "chest_star_gain_1",
            titleResId = R.string.mission_gain_one_star_in_unit_eval,
            target = 5,
            counterType = MissionCounterType.CHEST_STAR_GAIN,
            availableWindows = setOf(MissionWindow.WEEKLY),
        ),
        MissionQuestDefinition(
            id = "chest_star_gain_2_daily",
            titleResId = R.string.mission_gain_two_stars,
            target = 2,
            counterType = MissionCounterType.CHEST_STAR_GAIN,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        // Maraton geçmiş kullanıcının günlük İLERLEME görevi; günlük rekor sayacı zaten tutuluyordu.
        MissionQuestDefinition(
            id = "chest_record_break_1_daily",
            titleResId = R.string.mission_break_chest_record,
            target = 1,
            counterType = MissionCounterType.CHEST_RECORD_BREAK,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        MissionQuestDefinition(
            id = "learn_for_10_minutes",
            titleResId = R.string.mission_learn_for_10_minutes,
            target = 10,
            counterType = MissionCounterType.LEARN_MINUTES,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
        MissionQuestDefinition(
            id = "finish_lessons_20",
            titleResId = R.string.mission_finish_twenty_lessons,
            target = 20,
            counterType = MissionCounterType.STEP_INCREMENT,
            availableWindows = setOf(MissionWindow.WEEKLY),
        ),
        // STEP_FINISH tam dersi sayıyor: metin "5 ders bitir" (kimlik eski adıyla kaldı).
        MissionQuestDefinition(
            id = "finish_step_5_weekly",
            titleResId = R.string.mission_finish_five_lessons,
            target = 5,
            counterType = MissionCounterType.STEP_FINISH,
            availableWindows = setOf(MissionWindow.WEEKLY),
        ),
        MissionQuestDefinition(
            id = "finish_lessons_perfect_10_weekly",
            titleResId = R.string.mission_finish_ten_lessons_perfect,
            target = 10,
            counterType = MissionCounterType.PERFECT_STEP_INCREMENT,
            availableWindows = setOf(MissionWindow.WEEKLY),
        ),
        // KOLAY havuzunda, yalnızca Sobi testi açılmış çocuğa (MissionSelector.SOBI_TEST_MISSION_ID;
        // 07.12.2026). Listenin sonunda: öbür görevlerin seçim sırası (ve bugünkü seçimler) değişmesin.
        MissionQuestDefinition(
            id = MissionSelector.SOBI_TEST_MISSION_ID,
            titleResId = R.string.mission_finish_sobi_test,
            target = 1,
            counterType = MissionCounterType.SOBI_TEST_FINISH,
            availableWindows = setOf(MissionWindow.DAILY),
        ),
    )
}
