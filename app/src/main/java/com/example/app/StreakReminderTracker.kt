package com.example.app

import android.content.Context

/**
 * Seri hatırlatmasının GERÇEK etkisini ölçmek için günlük kayıt.
 *
 * NEDEN
 *   `notification_opened` yalnızca bildirime DOKUNANI sayıyor (%2,3). Bildirimi görüp
 *   uygulamayı kendi açan çocuk ölçülmüyordu; yani hatırlatmanın etkisi olduğundan düşük
 *   görünüyordu ya da hiç etkisi olmadığı anlaşılamıyordu. Burada o gün hangi hatırlatmanın
 *   gösterildiği ve dokunulup dokunulmadığı yerel tarihle saklanıyor; günlük hedef
 *   tamamlandığında `streak_day_done` olayına `trigger` / `outcome` olarak ekleniyor.
 *
 * Gün anahtarı [StudyTimeTracker.dayId] (cihazın yerel günü): hedef de aynı güne göre
 * tamamlanıyor, yani karşılaştırma tutarlı.
 */
object StreakReminderTracker {
    private const val PREFS = "streak_reminder_tracker"
    private const val KEY_SHOWN_DAY = "shown_day"
    private const val KEY_SHOWN_TOPIC = "shown_topic"
    private const val KEY_TAPPED_DAY = "tapped_day"

    /** Sunucu konu etiketleri (functions/streakReminder.js → STREAK_REMINDER_PASSES). */
    const val TOPIC_REMINDER = "streak_reminder"
    const val TOPIC_SECOND_CHANCE = "streak_second_chance"

    const val TRIGGER_NONE = "none"
    const val TRIGGER_REMINDER = "reminder"
    const val TRIGGER_SECOND_CHANCE = "second_chance"
    const val OUTCOME_TAPPED = "tapped"
    const val OUTCOME_SELF = "self"

    /** Konu seri hatırlatması mı (varyant `source` etiketi yalnızca bunlarda gönderiliyor). */
    fun isStreakTopic(topic: String): Boolean =
        topic == TOPIC_REMINDER || topic == TOPIC_SECOND_CHANCE

    /** Seri hatırlatması GÖSTERİLDİ. İkisi de gösterildiyse ikinci şans kazanır. */
    fun recordShown(context: Context, topic: String) {
        if (!isStreakTopic(topic)) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = StudyTimeTracker.dayId()
        val sameDay = prefs.getString(KEY_SHOWN_DAY, null) == today
        val previous = prefs.getString(KEY_SHOWN_TOPIC, null)
        // Aynı gün ikinci şans gösterildiyse sonradan gelen birinci hatırlatma onu ezmesin.
        val topicToKeep = if (sameDay && previous == TOPIC_SECOND_CHANCE) TOPIC_SECOND_CHANCE else topic
        prefs.edit().putString(KEY_SHOWN_DAY, today).putString(KEY_SHOWN_TOPIC, topicToKeep).apply()
    }

    /** Kullanıcı seri hatırlatmasına DOKUNDU. */
    fun recordTapped(context: Context, topic: String) {
        if (!isStreakTopic(topic)) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TAPPED_DAY, StudyTimeTracker.dayId()).apply()
    }

    /** Bugün için `(trigger, outcome)`. Hatırlatma saatinden önce tamamlanan gün "none"dır. */
    fun todayAttribution(context: Context): Pair<String, String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = StudyTimeTracker.dayId()
        val trigger = if (prefs.getString(KEY_SHOWN_DAY, null) == today) {
            if (prefs.getString(KEY_SHOWN_TOPIC, null) == TOPIC_SECOND_CHANCE) TRIGGER_SECOND_CHANCE else TRIGGER_REMINDER
        } else TRIGGER_NONE
        val outcome = if (prefs.getString(KEY_TAPPED_DAY, null) == today) OUTCOME_TAPPED else OUTCOME_SELF
        return trigger to outcome
    }
}
