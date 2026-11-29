package com.sorobit.shared.ders

/**
 * Android `LessonMilestoneRules`'ın (app/src/main/java/com/example/app/LessonMilestones.kt) sandık süresi
 * kısmı: `users/{uid}/lessonMilestones/{partId}_{stableId}.chest` alanının yan etkisiz kararı.
 *
 * Android `LessonMilestones.recordChestRun`: Part 1–3 ve 6'da ChestResult.record, Part 4–5'te
 * BlindingLessonFragment'ın geçiş dalı; transaction içinde önceki `chest` okunur, [chestUpdate] null değilse
 * `{partId, stableId, chest}` merge ile yazılır. Firestore G/Ç platformdadır (iOS: Firebase/FirebaseC2Servisleri.swift).
 *
 * `sampleOp` (örnek işlem) kısmı taşınmadı: iOS ders ekranları `noteCorrect` kaydını tutmuyor.
 */
object LessonMilestoneRules {

    /** Sandık süresinin sayılması için en az başarı (Android: CHEST_MIN_SUCCESS_PCT, kullanıcı kararı 08.11.2026). */
    const val CHEST_MIN_SUCCESS_PCT = 80f

    /** Alan adları (Android ChestTimes.toMap ile aynı). */
    const val FIELD_CHEST = "chest"
    const val FIELD_PART_ID = "partId"
    const val FIELD_STABLE_ID = "stableId"
    const val COLLECTION = "lessonMilestones"

    /** Kilometre taşı kaydı yalnızca ders bölümlerinde (Android: `partId !in 1..6` → dönülür). */
    fun isTrackedPart(partId: Int): Boolean = partId in 1..6

    /** Belge kimliği `{partId}_{stableId}`. */
    fun documentId(partId: Int, stableId: String): String = "${partId}_$stableId"

    /** Sandık dersinin ilk ve en iyi süresi. */
    data class ChestTimes(val firstSec: Int, val firstAtMs: Long, val bestSec: Int, val bestAtMs: Long) {
        fun toMap(): Map<String, Any> = mapOf(
            "firstSec" to firstSec, "firstAtMs" to firstAtMs,
            "bestSec" to bestSec, "bestAtMs" to bestAtMs,
        )

        companion object {
            fun fromMap(m: Map<String, Any?>?): ChestTimes? {
                if (m == null) return null
                val firstSec = (m["firstSec"] as? Number)?.toInt() ?: return null
                val bestSec = (m["bestSec"] as? Number)?.toInt() ?: return null
                return ChestTimes(
                    firstSec, (m["firstAtMs"] as? Number)?.toLong() ?: 0L,
                    bestSec, (m["bestAtMs"] as? Number)?.toLong() ?: 0L,
                )
            }
        }
    }

    /**
     * Yeni koşudan sonraki kayıt; değişiklik yoksa null (yazma yapılmasın).
     * 0 sn ve altı geçersiz (süre okunamamış); eşik altı başarı sayılmaz.
     */
    fun chestUpdate(prev: ChestTimes?, timeSec: Int, successPct: Float, nowMs: Long): ChestTimes? {
        if (timeSec <= 0 || successPct < CHEST_MIN_SUCCESS_PCT) return null
        if (prev == null) return ChestTimes(timeSec, nowMs, timeSec, nowMs)
        if (timeSec >= prev.bestSec) return null
        return prev.copy(bestSec = timeSec, bestAtMs = nowMs)
    }

    /** Ağ turu gerekmeden elenen koşu (Android: `chestUpdate(null, timeSec, successPct, 0L) == null` → dönülür). */
    fun isCountableRun(timeSec: Int?, successPct: Float): Boolean =
        timeSec != null && chestUpdate(null, timeSec, successPct, 0L) != null

    /** Yazılacak merge yaması: `{partId, stableId, chest}` (Android recordChestRun'daki mapOf). */
    fun chestPatch(partId: Int, stableId: String, next: ChestTimes): Map<String, Any> = mapOf(
        FIELD_PART_ID to partId,
        FIELD_STABLE_ID to stableId,
        FIELD_CHEST to next.toMap(),
    )
}
