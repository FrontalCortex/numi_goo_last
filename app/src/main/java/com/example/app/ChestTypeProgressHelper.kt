package com.example.app

import android.util.Log
import com.example.app.GlobalLessonData.globalPartId
import com.example.app.GlobalValues.mapFragmentStepIndex
import com.example.app.model.LessonItem

/**
 * TYPE_CHEST satırında kayıt skoruna göre kupa görseli ve yıldız sayısı.
 */
object ChestTypeProgressHelper {

    /**
     * Maratonu geçme ve 1. yıldız barajı.
     *
     * Puan = başarı% × 5 × süre çarpanı (çarpan en az 1), yani 375 süreye yetişemeyen çocuktan
     * tam %75 doğruluk ister; normal derslerin geçme eşiğiyle aynı. Eskiden 500'dü ve süreye
     * yetişemeyen için %100 anlamına geliyordu (GA4'te i10'da kalanlar ortalama %86 doğru yapıyordu).
     */
    const val PASS_SCORE = 375

    fun resolvedChestIcon(item: LessonItem, recordValue: Int): Int {
        if(item.isBlinding == true && globalPartId != 6){
            Log.d("guguk","work")
            return R.drawable.star_on_ic
        }
        
        val record = recordValue.coerceAtLeast(0)
        val p1 = item.cupPoint1
        val p2 = item.cupPoint2
        return when {
            p1 != null && record >= p1 -> R.drawable.chest_stars_tier3
            p2 != null && record >= p2 -> R.drawable.chest_stars_tier2
            record >= PASS_SCORE -> R.drawable.chest_stars_tier1
            else -> R.drawable.chest_stars_tier0
        }

    }

    fun starCountForChestIcon(iconResId: Int): Int = when (iconResId) {
        R.drawable.chest_stars_tier3 -> 3
        R.drawable.chest_stars_tier2 -> 2
        R.drawable.chest_stars_tier1 -> 1
        R.drawable.chest_stars_tier0 -> 0
        R.drawable.star_on_ic -> 0
        else -> 0
    }

    /**
     * Bu oyun sonunda (recordScoreThisRun ile) ilk kez 3 yıldıza ulaşılıyor mu?
     * [item] tıklanmadan önceki harita durumu; [recordScoreThisRun] bu seferki ChestResult/ChestFragment skoru.
     */
    fun shouldIncrementKarateForFirstThreeStars(
        item: LessonItem,
        recordScoreThisRun: Int,
    ): Boolean {
        if (item.type != LessonItem.TYPE_CHEST) return false
        val oldStars = starCountForChestIcon(item.stepCupIcon)
        val mergedRecord = maxOf(item.record ?: 0, recordScoreThisRun)
        val newIcon = resolvedChestIcon(item, mergedRecord)
        val newStars = starCountForChestIcon(newIcon)
        return oldStars < 3 && newStars >= 3
    }
}
