package com.example.app.mastery

import android.content.Context
import com.example.app.AnalyticsLogger
import com.google.firebase.auth.FirebaseAuth

/**
 * Ustalık ölçümünün "ilk kez mi" ve tekilleştirme kısmı; olaylar [AnalyticsLogger]'da.
 * Tablo: docs/UNITE_SONU_DONGUSU_TASARIM.md 15.
 *
 * "İlk kez" cihazda ve hesap başına tutuluyor (yeniden kurulumda yeniden "ilk" sayılabilir; analizde
 * kullanıcı kimliğiyle tekilleştirilebilir).
 */
object MasteryAnalytics {

    private const val PREFS = "mastery_analytics"
    private val STREAK_STAGES = setOf(3, 5, 7)

    /** Bu uygulama açılışında görüldü diye ölçülmüş madalyonlar (kaydırınca tekrar atılmasın). */
    private val viewedThisRun = HashSet<String>()

    fun medalViewed(context: Context, unit: MasteryUnit, locked: Boolean) {
        if (!viewedThisRun.add("${uid()}:${unit.id}:$locked")) return
        // Harita bağlarken çağrılıyor: tercih dosyası okuma / yazma ana iş parçacığını bekletmesin.
        val app = context.applicationContext
        MasteryWork.run {
            AnalyticsLogger.logMasteryMedalView(unit.analyticsId, locked, firstTime(app, "view_${unit.id}"))
        }
    }

    fun medalTapped(context: Context, unit: MasteryUnit, locked: Boolean) {
        AnalyticsLogger.logMasteryMedalTap(unit.analyticsId, locked, firstTime(context, "tap_${unit.id}"))
    }

    /** Seri tam 3, 5 ya da 7 olduğunda; ilk kez bilgisi bütün ünitelerde ortak. */
    fun streak(context: Context, unit: MasteryUnit, streak: Int) {
        if (streak !in STREAK_STAGES) return
        AnalyticsLogger.logMasteryStreak(unit.analyticsId, streak, firstTime(context, "streak_$streak"))
    }

    /** İlk çağrıda true döner ve işaretler. */
    private fun firstTime(context: Context, key: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val full = "${uid()}:$key"
        if (prefs.getBoolean(full, false)) return false
        prefs.edit().putBoolean(full, true).apply()
        return true
    }

    private fun uid(): String = FirebaseAuth.getInstance().currentUser?.uid ?: "local"
}
