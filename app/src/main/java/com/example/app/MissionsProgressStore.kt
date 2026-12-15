package com.example.app

import android.content.Context
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.util.Calendar

/** Günlük / haftalık görev sayaçları ve görev seçimi yönetimi. */
object MissionsProgressStore {

    private const val PREFS = "missions_progress"
    private const val KEY_DAY_ID = "day_id"
    private const val KEY_WEEK_ID = "week_id"
    private const val KEY_DAILY_STEP_FINISH_COUNT = "daily_step_finish_count"
    private const val KEY_WEEKLY_STEP_FINISH_COUNT = "weekly_step_finish_count"
    private const val KEY_DAILY_STEP_INCREMENT_COUNT = "daily_step_increment_count"
    private const val KEY_WEEKLY_STEP_INCREMENT_COUNT = "weekly_step_increment_count"
    private const val KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT = "daily_perfect_step_increment_count"
    private const val KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT = "weekly_perfect_step_increment_count"
    private const val KEY_DAILY_CHEST_RECORD_BREAK_COUNT = "daily_chest_record_break_count"
    private const val KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT = "weekly_chest_record_break_count"
    private const val KEY_DAILY_CHEST_STAR_GAIN_COUNT = "daily_chest_star_gain_count"
    private const val KEY_WEEKLY_CHEST_STAR_GAIN_COUNT = "weekly_chest_star_gain_count"
    private const val KEY_DAILY_LEARN_MINUTES_COUNT = "daily_learn_minutes_count"
    private const val KEY_WEEKLY_LEARN_MINUTES_COUNT = "weekly_learn_minutes_count"
    private const val KEY_DAILY_LEARN_REMAINDER_MS = "daily_learn_remainder_ms"
    private const val KEY_WEEKLY_LEARN_REMAINDER_MS = "weekly_learn_remainder_ms"
    /** Bitirilen Sobi testi ("Sobi testini bitir" görevi; 07.12.2026). */
    private const val KEY_DAILY_SOBI_TEST_COUNT = "daily_sobi_test_count"
    private const val KEY_WEEKLY_SOBI_TEST_COUNT = "weekly_sobi_test_count"
    private const val KEY_DAILY_SELECTION_NONCE = "daily_selection_nonce"
    private const val KEY_WEEKLY_SELECTION_NONCE = "weekly_selection_nonce"
    private const val KEY_DAILY_SELECTED_MISSION_IDS = "daily_selected_mission_ids"
    private const val KEY_WEEKLY_SELECTED_MISSION_IDS = "weekly_selected_mission_ids"
    /** Yalnız yerel (buluta yazılmaz): bkz. [hasMarathonPassed]. */
    private const val KEY_HAS_MARATHON_PASSED = "has_marathon_passed"
    private const val FIRESTORE_COLLECTION = "missionProgress"
    private const val FIRESTORE_DOC_STATE = "state"
    private const val FIELD_REWARD_CLAIMED_KEYS = "rewardClaimedKeys"
    private const val KEY_TRUSTED_NOW_MS = "trusted_now_ms"
    private const val KEY_TRUSTED_ANCHOR_ELAPSED_MS = "trusted_anchor_elapsed_ms"
    private const val CLOCK_TOLERANCE_MS = 5 * 60 * 1000L
    @Volatile private var cloudSyncRequestedForUid: String? = null
    @Volatile private var cloudStateAppliedForUid: String? = null
    @Volatile private var lastSeenUid: String? = null
    @Volatile private var marathonSignalRefreshedForUid: String? = null
    @Volatile private var applyingCloudState = false
    private var missionRealtimeListener: ListenerRegistration? = null
    private var missionRealtimeUid: String? = null
    private val firestore by lazy { FirebaseFirestore.getInstance() }

    data class Snapshot(
        val dailyStepFinishCount: Int,
        val weeklyStepFinishCount: Int,
        val dailyStepIncrementCount: Int,
        val weeklyStepIncrementCount: Int,
        val dailyPerfectStepIncrementCount: Int,
        val weeklyPerfectStepIncrementCount: Int,
        val dailyChestRecordBreakCount: Int,
        val weeklyChestRecordBreakCount: Int,
        val dailyChestStarGainCount: Int,
        val weeklyChestStarGainCount: Int,
        val dailyLearnMinutesCount: Int,
        val weeklyLearnMinutesCount: Int,
        // Varsayılanlı: ders sonu ekranı (MissionChestRewardFragment) Snapshot'ı kendi argümanlarından
        // kuruyor; ders Sobi testi sayacını değiştirmediği için orada 0 kalması doğru.
        val dailySobiTestCount: Int = 0,
        val weeklySobiTestCount: Int = 0,
    )

    private fun prefs(ctx: Context): android.content.SharedPreferences {
        val uid = currentUid() ?: "guest"
        return ctx.applicationContext.getSharedPreferences("${PREFS}_$uid", Context.MODE_PRIVATE)
    }

    /**
     * Offline desteği kullanılmadığında local görev cache'ini temizler.
     * Sonraki okumada state cloud'dan tekrar hydrate edilir.
     */
    fun clearLocalCache(context: Context) {
        val appCtx = context.applicationContext
        val uid = currentUid()
        appCtx.getSharedPreferences("${PREFS}_guest", Context.MODE_PRIVATE).edit().clear().apply()
        if (!uid.isNullOrBlank()) {
            appCtx.getSharedPreferences("${PREFS}_$uid", Context.MODE_PRIVATE).edit().clear().apply()
        }
        cloudSyncRequestedForUid = null
        cloudStateAppliedForUid = null
        applyingCloudState = false
    }

    /**
     * Local state'i hiçbir hydrate/defer beklemeden direkt cloud'a yazar.
     * Reset sonrası eski cloud state'in geri basmasını engellemek için kullanılır.
     */
    fun forceUploadStateToCloud(context: Context) {
        ensureMissionRealtimeSync(context)
        val uid = currentUid() ?: return
        val p = prefs(context)
        val payload = hashMapOf<String, Any>(
            KEY_DAY_ID to (p.getString(KEY_DAY_ID, todayId(context)) ?: todayId(context)),
            KEY_WEEK_ID to (p.getString(KEY_WEEK_ID, weekIdNow(context)) ?: weekIdNow(context)),
            KEY_DAILY_STEP_FINISH_COUNT to p.getInt(KEY_DAILY_STEP_FINISH_COUNT, 0),
            KEY_WEEKLY_STEP_FINISH_COUNT to p.getInt(KEY_WEEKLY_STEP_FINISH_COUNT, 0),
            KEY_DAILY_STEP_INCREMENT_COUNT to p.getInt(KEY_DAILY_STEP_INCREMENT_COUNT, 0),
            KEY_WEEKLY_STEP_INCREMENT_COUNT to p.getInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, 0),
            KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT to p.getInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, 0),
            KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT to p.getInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, 0),
            KEY_DAILY_CHEST_RECORD_BREAK_COUNT to p.getInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, 0),
            KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT to p.getInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, 0),
            KEY_DAILY_CHEST_STAR_GAIN_COUNT to p.getInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, 0),
            KEY_WEEKLY_CHEST_STAR_GAIN_COUNT to p.getInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, 0),
            KEY_DAILY_LEARN_MINUTES_COUNT to p.getInt(KEY_DAILY_LEARN_MINUTES_COUNT, 0),
            KEY_WEEKLY_LEARN_MINUTES_COUNT to p.getInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, 0),
            KEY_DAILY_SOBI_TEST_COUNT to p.getInt(KEY_DAILY_SOBI_TEST_COUNT, 0),
            KEY_WEEKLY_SOBI_TEST_COUNT to p.getInt(KEY_WEEKLY_SOBI_TEST_COUNT, 0),
            KEY_DAILY_LEARN_REMAINDER_MS to p.getLong(KEY_DAILY_LEARN_REMAINDER_MS, 0L),
            KEY_WEEKLY_LEARN_REMAINDER_MS to p.getLong(KEY_WEEKLY_LEARN_REMAINDER_MS, 0L),
            KEY_DAILY_SELECTION_NONCE to p.getInt(KEY_DAILY_SELECTION_NONCE, 0),
            KEY_WEEKLY_SELECTION_NONCE to p.getInt(KEY_WEEKLY_SELECTION_NONCE, 0),
            KEY_DAILY_SELECTED_MISSION_IDS to (p.getString(KEY_DAILY_SELECTED_MISSION_IDS, "") ?: ""),
            KEY_WEEKLY_SELECTED_MISSION_IDS to (p.getString(KEY_WEEKLY_SELECTED_MISSION_IDS, "") ?: ""),
            FIELD_REWARD_CLAIMED_KEYS to rewardClaimKeys(p),
        )
        stateDoc(uid).set(payload)
        cloudStateAppliedForUid = uid
    }

    private fun ensureSyncStateForCurrentUid() {
        val uid = currentUid()
        if (uid != lastSeenUid) {
            lastSeenUid = uid
            cloudSyncRequestedForUid = null
            cloudStateAppliedForUid = null
            applyingCloudState = false
            missionRealtimeListener?.remove()
            missionRealtimeListener = null
            missionRealtimeUid = null
        }
    }

    private fun currentUid(): String? = FirebaseAuth.getInstance().currentUser?.uid

    private fun stateDoc(uid: String) =
        firestore.collection("users").document(uid)
            .collection(FIRESTORE_COLLECTION).document(FIRESTORE_DOC_STATE)

    private fun ensureMissionRealtimeSync(context: Context) {
        ensureSyncStateForCurrentUid()
        val uid = currentUid() ?: return
        if (missionRealtimeListener != null && missionRealtimeUid == uid) return
        missionRealtimeListener?.remove()
        missionRealtimeListener = null
        missionRealtimeUid = uid
        missionRealtimeListener = stateDoc(uid).addSnapshotListener { snapshot, error ->
            if (error != null) return@addSnapshotListener
            applyCloudDocument(context, uid, snapshot?.data)
        }
    }

    /** Yerel takvim günü anahtarı (günlük görevler ve roket günlük sayacı ile aynı). */
    fun calendarDayId(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    /**
     * Cihaz saatinin elle ileri/geri alınmasına karşı dayanıklı "şimdi" değeri.
     * `SystemClock.elapsedRealtime()` cihaz saati değiştirilse de (uyku dahil) monotonik akar;
     * duvar saati bu değerden makul bir tolerans (±5dk) dışına sapıyorsa duvar saati yerine
     * son bilinen güvenilir zaman + geçen gerçek süre kullanılır. Böylece kullanıcı tarihi
     * ileri/geri alarak günlük/haftalık görev ve ödülleri birden fazla kez tetikleyemez.
     */
    private fun trustedNowMs(context: Context): Long {
        val p = prefs(context)
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val lastTrusted = p.getLong(KEY_TRUSTED_NOW_MS, 0L)
        val lastElapsed = p.getLong(KEY_TRUSTED_ANCHOR_ELAPSED_MS, 0L)

        val trusted: Long = when {
            lastTrusted == 0L -> nowWall
            nowElapsed < lastElapsed -> {
                // Cihaz yeniden başlatılmış (elapsedRealtime sıfırlandı); monotonik karşılaştırma
                // güvenilir değil. Duvar saatine güven ama geriye gitmesine izin verme.
                maxOf(nowWall, lastTrusted)
            }
            else -> {
                val monotonicNow = lastTrusted + (nowElapsed - lastElapsed)
                if (kotlin.math.abs(nowWall - monotonicNow) <= CLOCK_TOLERANCE_MS) nowWall else monotonicNow
            }
        }

        p.edit()
            .putLong(KEY_TRUSTED_NOW_MS, trusted)
            .putLong(KEY_TRUSTED_ANCHOR_ELAPSED_MS, nowElapsed)
            .apply()
        return trusted
    }

    private fun todayId(context: Context): String {
        val c = Calendar.getInstance().apply { timeInMillis = trustedNowMs(context) }
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    /** Bu haftanın Pazartesi tarihini (yerel) benzersiz anahtar olarak kullanır */
    private fun weekIdNow(context: Context): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = trustedNowMs(context)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        while (cal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.MONTH)}-${cal.get(Calendar.DAY_OF_MONTH)}"
    }

    private fun rewardClaimKey(context: Context, window: MissionWindow, missionId: String): String {
        val periodId = when (window) {
            MissionWindow.DAILY -> todayId(context)
            MissionWindow.WEEKLY -> weekIdNow(context)
        }
        val prefix = when (window) {
            MissionWindow.DAILY -> "reward_claimed_daily"
            MissionWindow.WEEKLY -> "reward_claimed_weekly"
        }
        return "${prefix}_${periodId}_$missionId"
    }

    private fun clearRewardClaimFlags(editor: android.content.SharedPreferences.Editor, p: android.content.SharedPreferences) {
        val keysToRemove = p.all.keys.filter { key ->
            key.startsWith("reward_claimed_daily_") || key.startsWith("reward_claimed_weekly_")
        }
        keysToRemove.forEach { editor.remove(it) }
    }

    private fun rewardClaimKeys(p: android.content.SharedPreferences): List<String> =
        p.all.keys.filter { it.startsWith("reward_claimed_daily_") || it.startsWith("reward_claimed_weekly_") }

    private fun parseMissionIdsCsv(csv: String?): List<String> =
        csv?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    private fun missionIdsCsv(ids: List<String>): String = ids.joinToString(",")

    private fun missionIdsKeyForWindow(window: MissionWindow): String = when (window) {
        MissionWindow.DAILY -> KEY_DAILY_SELECTED_MISSION_IDS
        MissionWindow.WEEKLY -> KEY_WEEKLY_SELECTED_MISSION_IDS
    }

    private fun uploadStateToCloud(context: Context) {
        ensureMissionRealtimeSync(context)
        ensureSyncStateForCurrentUid()
        if (applyingCloudState) return
        val uid = currentUid() ?: return
        if (cloudStateAppliedForUid != uid) {
            requestCloudSync(context)
            return
        }
        val p = prefs(context)
        val payload = hashMapOf<String, Any>(
            KEY_DAY_ID to (p.getString(KEY_DAY_ID, todayId(context)) ?: todayId(context)),
            KEY_WEEK_ID to (p.getString(KEY_WEEK_ID, weekIdNow(context)) ?: weekIdNow(context)),
            KEY_DAILY_STEP_FINISH_COUNT to p.getInt(KEY_DAILY_STEP_FINISH_COUNT, 0),
            KEY_WEEKLY_STEP_FINISH_COUNT to p.getInt(KEY_WEEKLY_STEP_FINISH_COUNT, 0),
            KEY_DAILY_STEP_INCREMENT_COUNT to p.getInt(KEY_DAILY_STEP_INCREMENT_COUNT, 0),
            KEY_WEEKLY_STEP_INCREMENT_COUNT to p.getInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, 0),
            KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT to p.getInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, 0),
            KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT to p.getInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, 0),
            KEY_DAILY_CHEST_RECORD_BREAK_COUNT to p.getInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, 0),
            KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT to p.getInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, 0),
            KEY_DAILY_CHEST_STAR_GAIN_COUNT to p.getInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, 0),
            KEY_WEEKLY_CHEST_STAR_GAIN_COUNT to p.getInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, 0),
            KEY_DAILY_LEARN_MINUTES_COUNT to p.getInt(KEY_DAILY_LEARN_MINUTES_COUNT, 0),
            KEY_WEEKLY_LEARN_MINUTES_COUNT to p.getInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, 0),
            KEY_DAILY_SOBI_TEST_COUNT to p.getInt(KEY_DAILY_SOBI_TEST_COUNT, 0),
            KEY_WEEKLY_SOBI_TEST_COUNT to p.getInt(KEY_WEEKLY_SOBI_TEST_COUNT, 0),
            KEY_DAILY_LEARN_REMAINDER_MS to p.getLong(KEY_DAILY_LEARN_REMAINDER_MS, 0L),
            KEY_WEEKLY_LEARN_REMAINDER_MS to p.getLong(KEY_WEEKLY_LEARN_REMAINDER_MS, 0L),
            KEY_DAILY_SELECTION_NONCE to p.getInt(KEY_DAILY_SELECTION_NONCE, 0),
            KEY_WEEKLY_SELECTION_NONCE to p.getInt(KEY_WEEKLY_SELECTION_NONCE, 0),
            KEY_DAILY_SELECTED_MISSION_IDS to (p.getString(KEY_DAILY_SELECTED_MISSION_IDS, "") ?: ""),
            KEY_WEEKLY_SELECTED_MISSION_IDS to (p.getString(KEY_WEEKLY_SELECTED_MISSION_IDS, "") ?: ""),
            FIELD_REWARD_CLAIMED_KEYS to rewardClaimKeys(p),
        )
        stateDoc(uid).set(payload)
    }

    /**
     * UI okumalarından önce cloud state'i prefs'e işler.
     * Aksi halde `getSnapshot()` gibi fonksiyonlar `requestCloudSync()`'i tetikleyip
     * hemen ardından hâlâ eski local değerleri döndürebiliyor.
     */
    private fun hydrateFromServerIfNeededBlocking(context: Context) {
        ensureMissionRealtimeSync(context)
        val uid = currentUid() ?: return
        if (cloudStateAppliedForUid == uid) return
        try {
            val snap = Tasks.await(stateDoc(uid).get())
            applyCloudDocument(context, uid, snap.data)
        } catch (_: Exception) {
            // Ağ/izin hatasında local devam eder; async `requestCloudSync` yine denenebilir.
        }
    }

    private fun applyCloudDocument(context: Context, uid: String, data: Map<String, Any>?) {
        if (data == null) {
            cloudStateAppliedForUid = uid
            cloudSyncRequestedForUid = null
            uploadStateToCloud(context)
            return
        }

        applyingCloudState = true
        val p = prefs(context)
        val editor = p.edit()
        clearRewardClaimFlags(editor, p)
        fun intOf(key: String) = (data[key] as? Number)?.toInt() ?: p.getInt(key, 0)
        fun longOf(key: String) = (data[key] as? Number)?.toLong() ?: p.getLong(key, 0L)
        fun strOf(key: String, fallback: String) = data[key] as? String ?: fallback
        editor
            .putString(KEY_DAY_ID, strOf(KEY_DAY_ID, todayId(context)))
            .putString(KEY_WEEK_ID, strOf(KEY_WEEK_ID, weekIdNow(context)))
            .putInt(KEY_DAILY_STEP_FINISH_COUNT, intOf(KEY_DAILY_STEP_FINISH_COUNT))
            .putInt(KEY_WEEKLY_STEP_FINISH_COUNT, intOf(KEY_WEEKLY_STEP_FINISH_COUNT))
            .putInt(KEY_DAILY_STEP_INCREMENT_COUNT, intOf(KEY_DAILY_STEP_INCREMENT_COUNT))
            .putInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, intOf(KEY_WEEKLY_STEP_INCREMENT_COUNT))
            .putInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, intOf(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT))
            .putInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, intOf(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT))
            .putInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, intOf(KEY_DAILY_CHEST_RECORD_BREAK_COUNT))
            .putInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, intOf(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT))
            .putInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, intOf(KEY_DAILY_CHEST_STAR_GAIN_COUNT))
            .putInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, intOf(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT))
            .putInt(KEY_DAILY_LEARN_MINUTES_COUNT, intOf(KEY_DAILY_LEARN_MINUTES_COUNT))
            .putInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, intOf(KEY_WEEKLY_LEARN_MINUTES_COUNT))
            .putInt(KEY_DAILY_SOBI_TEST_COUNT, intOf(KEY_DAILY_SOBI_TEST_COUNT))
            .putInt(KEY_WEEKLY_SOBI_TEST_COUNT, intOf(KEY_WEEKLY_SOBI_TEST_COUNT))
            .putLong(KEY_DAILY_LEARN_REMAINDER_MS, longOf(KEY_DAILY_LEARN_REMAINDER_MS))
            .putLong(KEY_WEEKLY_LEARN_REMAINDER_MS, longOf(KEY_WEEKLY_LEARN_REMAINDER_MS))
            .putInt(KEY_DAILY_SELECTION_NONCE, intOf(KEY_DAILY_SELECTION_NONCE))
            .putInt(KEY_WEEKLY_SELECTION_NONCE, intOf(KEY_WEEKLY_SELECTION_NONCE))
            .putString(KEY_DAILY_SELECTED_MISSION_IDS, data[KEY_DAILY_SELECTED_MISSION_IDS] as? String ?: "")
            .putString(KEY_WEEKLY_SELECTED_MISSION_IDS, data[KEY_WEEKLY_SELECTED_MISSION_IDS] as? String ?: "")
        @Suppress("UNCHECKED_CAST")
        val claimedKeys = (data[FIELD_REWARD_CLAIMED_KEYS] as? List<Any?>)
            ?.mapNotNull { it as? String }
            ?: emptyList()
        claimedKeys.forEach { editor.putBoolean(it, true) }
        editor.apply()
        applyingCloudState = false
        cloudStateAppliedForUid = uid
        cloudSyncRequestedForUid = null
        ensureResets(context)
    }

    private fun requestCloudSync(context: Context) {
        ensureMissionRealtimeSync(context)
        ensureSyncStateForCurrentUid()
        val uid = currentUid() ?: return
        if (cloudStateAppliedForUid == uid || cloudSyncRequestedForUid == uid) return
        cloudSyncRequestedForUid = uid
        stateDoc(uid).get()
            .addOnSuccessListener { doc ->
                applyCloudDocument(context, uid, doc.data)
            }
            .addOnFailureListener {
                cloudSyncRequestedForUid = null
                applyingCloudState = false
            }
    }

    private fun readCounter(snapshot: Snapshot, window: MissionWindow, counterType: MissionCounterType): Int {
        return when (window) {
            MissionWindow.DAILY -> when (counterType) {
                MissionCounterType.STEP_FINISH -> snapshot.dailyStepFinishCount
                MissionCounterType.STEP_INCREMENT -> snapshot.dailyStepIncrementCount
                MissionCounterType.PERFECT_STEP_INCREMENT -> snapshot.dailyPerfectStepIncrementCount
                MissionCounterType.CHEST_RECORD_BREAK -> snapshot.dailyChestRecordBreakCount
                MissionCounterType.CHEST_STAR_GAIN -> snapshot.dailyChestStarGainCount
                MissionCounterType.LEARN_MINUTES -> snapshot.dailyLearnMinutesCount
                MissionCounterType.SOBI_TEST_FINISH -> snapshot.dailySobiTestCount
            }
            MissionWindow.WEEKLY -> when (counterType) {
                MissionCounterType.STEP_FINISH -> snapshot.weeklyStepFinishCount
                MissionCounterType.STEP_INCREMENT -> snapshot.weeklyStepIncrementCount
                MissionCounterType.PERFECT_STEP_INCREMENT -> snapshot.weeklyPerfectStepIncrementCount
                MissionCounterType.CHEST_RECORD_BREAK -> snapshot.weeklyChestRecordBreakCount
                MissionCounterType.CHEST_STAR_GAIN -> snapshot.weeklyChestStarGainCount
                MissionCounterType.LEARN_MINUTES -> snapshot.weeklyLearnMinutesCount
                MissionCounterType.SOBI_TEST_FINISH -> snapshot.weeklySobiTestCount
            }
        }
    }

    private fun selectedMissionIdsForWindow(context: Context, window: MissionWindow): List<String> {
        val p = prefs(context)
        val keyForStoredIds = missionIdsKeyForWindow(window)
        val allowedMissionIds = MissionQuestCatalog.all
            .filter { window in it.availableWindows }
            .map { it.id }
            .toSet()
        val stored = parseMissionIdsCsv(p.getString(keyForStoredIds, null))
            .filter { it in allowedMissionIds }
            .distinct()
            .take(3)
        if (stored.size == 3) return stored

        // Seçim kullanıcıya özel ve maraton durumuna bağlı (bkz. MissionSelector). Kayıtlı seçim
        // varsa yukarıda döndü: gün/hafta içinde görevler sabit kalır, sinyal değişse bile.
        val userKey = selectionUserKey(context)
        val marathonPassed = hasMarathonPassed(context)
        val generated = when (window) {
            MissionWindow.DAILY -> MissionSelector.selectDaily(
                userKey = userKey,
                dayId = todayId(context),
                nonce = p.getInt(KEY_DAILY_SELECTION_NONCE, 0),
                hasMarathonPassed = marathonPassed,
                // Haritadaki Sobi düğmesiyle aynı şart; seçim kaydedildiği için gün içinde açılsa da
                // bugünkü görevler değişmez, ertesi gün havuza girer.
                sobiTestUnlocked = SobiDailyTest.isUnlockedNow(context),
            )
            MissionWindow.WEEKLY -> MissionSelector.selectWeekly(
                userKey = userKey,
                weekId = weekIdNow(context),
                nonce = p.getInt(KEY_WEEKLY_SELECTION_NONCE, 0),
                hasMarathonPassed = marathonPassed,
            )
        }
        p.edit().putString(keyForStoredIds, missionIdsCsv(generated)).apply()
        uploadStateToCloud(context)
        // Payda ölçümü: seçim periyotta bir kez üretildiği için görev başına bir kez düşer.
        val trigger = window.name.lowercase()
        generated.forEach { AnalyticsLogger.logMissionShown("${trigger}_$it", trigger) }
        return generated
    }

    /**
     * Seçim tohumunun kullanıcı parçası. Girişliyse uid, değilse cihaz kimliği: ikisi de yalnız
     * cihazda tohum olarak kullanılır, analitiğe/sunucuya gitmez.
     */
    private fun selectionUserKey(context: Context): String {
        currentUid()?.let { return it }
        val androidId = try {
            android.provider.Settings.Secure.getString(
                context.applicationContext.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            )
        } catch (_: Exception) {
            null
        }
        return "device_${androidId ?: "guest"}"
    }

    /**
     * Kullanıcı en az bir ünite maratonunu (TYPE_CHEST) geçti mi. Maraton görevleri (yıldız, rekor)
     * ancak maraton oynanınca ilerlediği için yalnız bunlara verilir.
     *
     * Kaynaklar (biri yeterli; bayrak bir kez true olunca kalıcı, çünkü geçilmiş maraton geri alınmaz):
     * 1. Kalıcı bayrak: [markMarathonPassed] (ChestFragment maraton ilk bitişinde çağırır).
     * 2. Bellekteki açık bölümün dersleri ([GlobalLessonData.lessonItems]) — senkron, ucuz.
     * 3. [refreshMarathonSignalAsync]: 1. bölümün ilerlemesini Firestore'dan okur (ilk maraton orada).
     */
    fun hasMarathonPassed(context: Context): Boolean {
        if (prefs(context).getBoolean(KEY_HAS_MARATHON_PASSED, false)) return true
        val inMemory = try {
            GlobalLessonData.lessonItems.any {
                it.type == com.example.app.model.LessonItem.TYPE_CHEST && it.stepIsFinish
            }
        } catch (_: Exception) {
            false
        }
        if (inMemory) {
            markMarathonPassed(context)
            return true
        }
        refreshMarathonSignalAsync(context)
        return false
    }

    fun markMarathonPassed(context: Context) {
        val p = prefs(context)
        if (!p.getBoolean(KEY_HAS_MARATHON_PASSED, false)) {
            p.edit().putBoolean(KEY_HAS_MARATHON_PASSED, true).apply()
        }
        AnalyticsLogger.setHasMarathonPassed(true)
    }

    /**
     * Bayrak yoksa 1. bölümü bir kez (süreç + kullanıcı başına) okur. Sonuç bu günün kayıtlı seçimini
     * değiştirmez; bir sonraki seçimde ve kullanıcı özelliğinde kullanılır. Tüm bölümler (8 okuma)
     * yerine yalnız 1. bölüm: maratona varmamış kullanıcı pratikte hep oradadır, başka bölümdeki
     * kullanıcıyı da bellekteki liste yakalar.
     */
    private fun refreshMarathonSignalAsync(context: Context) {
        val uid = currentUid() ?: return
        if (marathonSignalRefreshedForUid == uid) return
        marathonSignalRefreshedForUid = uid
        val appCtx = context.applicationContext
        try {
            GlobalLessonData.loadLessonItemsForPart(appCtx, 1) { items ->
                if (currentUid() != uid) return@loadLessonItemsForPart
                val passed = items.any {
                    it.type == com.example.app.model.LessonItem.TYPE_CHEST && it.stepIsFinish
                }
                if (passed) markMarathonPassed(appCtx) else AnalyticsLogger.setHasMarathonPassed(false)
            }
        } catch (_: Exception) {
            marathonSignalRefreshedForUid = null
        }
    }

    /** Sayaç artışıyla hedefe ulaşan seçili görevler için `mission_completed`. */
    private fun logMissionCompletions(context: Context, before: Snapshot) {
        val after = getSnapshot(context, applyCloudHydrate = false)
        val byId = MissionQuestCatalog.all.associateBy { it.id }
        val p = prefs(context)
        MissionWindow.values().forEach { window ->
            parseMissionIdsCsv(p.getString(missionIdsKeyForWindow(window), null))
                .mapNotNull { byId[it] }
                .forEach { mission ->
                    val b = readCounter(before, window, mission.counterType)
                    val a = readCounter(after, window, mission.counterType)
                    if (b < mission.target && a >= mission.target) {
                        val trigger = window.name.lowercase()
                        AnalyticsLogger.logMissionCompleted("${trigger}_${mission.id}", trigger)
                    }
                }
        }
    }

    fun selectedMissionsForWindow(context: Context, window: MissionWindow): List<MissionQuestDefinition> {
        ensureResets(context)
        hydrateFromServerIfNeededBlocking(context)
        requestCloudSync(context)
        val missionById = MissionQuestCatalog.all.associateBy { it.id }
        return selectedMissionIdsForWindow(context, window).mapNotNull { missionById[it] }
    }

    fun selectedMissionsForDaily(context: Context): List<MissionQuestDefinition> =
        selectedMissionsForWindow(context, MissionWindow.DAILY)

    fun selectedMissionsForWeekly(context: Context): List<MissionQuestDefinition> =
        selectedMissionsForWindow(context, MissionWindow.WEEKLY)

    fun missionProgress(snapshot: Snapshot, window: MissionWindow, mission: MissionQuestDefinition): Int {
        return readCounter(snapshot, window, mission.counterType)
    }

    fun isMissionRewardClaimed(context: Context, window: MissionWindow, missionId: String): Boolean {
        ensureResets(context)
        hydrateFromServerIfNeededBlocking(context)
        requestCloudSync(context)
        return prefs(context).getBoolean(rewardClaimKey(context, window, missionId), false)
    }

    fun markMissionRewardClaimed(context: Context, window: MissionWindow, missionId: String) {
        ensureResets(context)
        val key = rewardClaimKey(context, window, missionId)
        // Ölçüm iki çağrı yerine değil buraya kondu: hem görev listesi hem sandık ekranı
        // buradan geçiyor. Bayrak kontrolü, aynı görevin aynı periyotta iki kez sayılmasını
        // engelliyor — üstteki çağrılar da kontrol ediyor ama tek kaynak burası olmalı.
        if (!prefs(context).getBoolean(key, false)) {
            AnalyticsLogger.logMissionClaimed("${window.name.lowercase()}_$missionId")
        }
        prefs(context).edit()
            .putBoolean(key, true)
            .apply()
        uploadStateToCloud(context)
    }

    fun ensureResets(context: Context) {
        val p = prefs(context)
        val ed = p.edit()
        val t = todayId(context)
        if (p.getString(KEY_DAY_ID, null) != t) {
            ed.putString(KEY_DAY_ID, t)
            ed.putInt(KEY_DAILY_STEP_FINISH_COUNT, 0)
            ed.putInt(KEY_DAILY_STEP_INCREMENT_COUNT, 0)
            ed.putInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, 0)
            ed.putInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, 0)
            ed.putInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, 0)
            ed.putInt(KEY_DAILY_LEARN_MINUTES_COUNT, 0)
            ed.putInt(KEY_DAILY_SOBI_TEST_COUNT, 0)
            ed.putLong(KEY_DAILY_LEARN_REMAINDER_MS, 0L)
            ed.remove(KEY_DAILY_SELECTED_MISSION_IDS)
        }
        val w = weekIdNow(context)
        if (p.getString(KEY_WEEK_ID, null) != w) {
            ed.putString(KEY_WEEK_ID, w)
            ed.putInt(KEY_WEEKLY_STEP_FINISH_COUNT, 0)
            ed.putInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, 0)
            ed.putInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, 0)
            ed.putInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, 0)
            ed.putInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, 0)
            ed.putInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, 0)
            ed.putInt(KEY_WEEKLY_SOBI_TEST_COUNT, 0)
            ed.putLong(KEY_WEEKLY_LEARN_REMAINDER_MS, 0L)
            ed.remove(KEY_WEEKLY_SELECTED_MISSION_IDS)
        }
        ed.apply()
    }

    /**
     * @param applyCloudHydrate false: claim sırasında az önce yazılan local sayaçları Firestore hydrate ile ezme.
     */
    fun getSnapshot(context: Context, applyCloudHydrate: Boolean = true): Snapshot {
        ensureResets(context)
        if (applyCloudHydrate) {
            hydrateFromServerIfNeededBlocking(context)
            requestCloudSync(context)
        }
        val p = prefs(context)
        return Snapshot(
            dailyStepFinishCount = p.getInt(KEY_DAILY_STEP_FINISH_COUNT, 0),
            weeklyStepFinishCount = p.getInt(KEY_WEEKLY_STEP_FINISH_COUNT, 0),
            dailyStepIncrementCount = p.getInt(KEY_DAILY_STEP_INCREMENT_COUNT, 0),
            weeklyStepIncrementCount = p.getInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, 0),
            dailyPerfectStepIncrementCount = p.getInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, 0),
            weeklyPerfectStepIncrementCount = p.getInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, 0),
            dailyChestRecordBreakCount = p.getInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, 0),
            weeklyChestRecordBreakCount = p.getInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, 0),
            dailyChestStarGainCount = p.getInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, 0),
            weeklyChestStarGainCount = p.getInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, 0),
            dailyLearnMinutesCount = p.getInt(KEY_DAILY_LEARN_MINUTES_COUNT, 0),
            weeklyLearnMinutesCount = p.getInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, 0),
            dailySobiTestCount = p.getInt(KEY_DAILY_SOBI_TEST_COUNT, 0),
            weeklySobiTestCount = p.getInt(KEY_WEEKLY_SOBI_TEST_COUNT, 0),
        )
    }

    /** Sandık talebinden sonra çubukta görünür bir değişim oldu mu (tam dolu sayaçlarda artış görünmez). */
    fun hasVisibleMissionProgress(context: Context, before: Snapshot, after: Snapshot): Boolean {
        val visibleDaily = selectedMissionsForDaily(context).any { mission ->
            val beforeValue = missionProgress(before, MissionWindow.DAILY, mission).coerceAtMost(mission.target)
            val afterValue = missionProgress(after, MissionWindow.DAILY, mission).coerceAtMost(mission.target)
            beforeValue != afterValue
        }
        if (visibleDaily) return true
        return selectedMissionsForWeekly(context).any { mission ->
            val beforeValue = missionProgress(before, MissionWindow.WEEKLY, mission).coerceAtMost(mission.target)
            val afterValue = missionProgress(after, MissionWindow.WEEKLY, mission).coerceAtMost(mission.target)
            beforeValue != afterValue
        }
    }

    fun forceReselectMissions(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        p.edit()
            .putInt(KEY_DAILY_SELECTION_NONCE, p.getInt(KEY_DAILY_SELECTION_NONCE, 0) + 1)
            .putInt(KEY_WEEKLY_SELECTION_NONCE, p.getInt(KEY_WEEKLY_SELECTION_NONCE, 0) + 1)
            .remove(KEY_DAILY_SELECTED_MISSION_IDS)
            .remove(KEY_WEEKLY_SELECTED_MISSION_IDS)
            .apply()
        uploadStateToCloud(context)
    }

    fun recordStepFinishProgress(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        p.edit()
            .putInt(KEY_DAILY_STEP_FINISH_COUNT, p.getInt(KEY_DAILY_STEP_FINISH_COUNT, 0) + 1)
            .putInt(KEY_WEEKLY_STEP_FINISH_COUNT, p.getInt(KEY_WEEKLY_STEP_FINISH_COUNT, 0) + 1)
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    fun recordStepIncrementProgress(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        p.edit()
            .putInt(KEY_DAILY_STEP_INCREMENT_COUNT, p.getInt(KEY_DAILY_STEP_INCREMENT_COUNT, 0) + 1)
            .putInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, p.getInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, 0) + 1)
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    /**
     * Bir Sobi testi SONUNA kadar çözüldü ("Sobi testini bitir" görevi). Yalnızca test özetinden
     * (HomeworkPlayerFragment.finishSobiTest) çağrılır: yarıda bırakılan test özete varmadığı için sayılmaz.
     */
    fun recordSobiTestFinishProgress(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        p.edit()
            .putInt(KEY_DAILY_SOBI_TEST_COUNT, p.getInt(KEY_DAILY_SOBI_TEST_COUNT, 0) + 1)
            .putInt(KEY_WEEKLY_SOBI_TEST_COUNT, p.getInt(KEY_WEEKLY_SOBI_TEST_COUNT, 0) + 1)
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    fun recordPerfectStepIncrementProgress(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        p.edit()
            .putInt(
                KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT,
                p.getInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, 0) + 1,
            )
            .putInt(
                KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT,
                p.getInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, 0) + 1,
            )
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    fun recordChestRecordBreakProgress(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        p.edit()
            .putInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, p.getInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, 0) + 1)
            .putInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, p.getInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, 0) + 1)
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    fun recordChestStarGainProgress(context: Context, amount: Int = 1) {
        if (amount <= 0) return
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        p.edit()
            .putInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, p.getInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, 0) + amount)
            .putInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, p.getInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, 0) + amount)
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    fun recordLearningDurationMs(context: Context, elapsedMs: Long) {
        if (elapsedMs <= 0L) return
        ensureResets(context)
        val p = prefs(context)
        p.edit()
            .putLong(KEY_DAILY_LEARN_REMAINDER_MS, p.getLong(KEY_DAILY_LEARN_REMAINDER_MS, 0L) + elapsedMs)
            .putLong(KEY_WEEKLY_LEARN_REMAINDER_MS, p.getLong(KEY_WEEKLY_LEARN_REMAINDER_MS, 0L) + elapsedMs)
            .apply()
        uploadStateToCloud(context)
    }

    /**
     * Öğrenme süresi birikimini dakikaya çevirip görev sayaçlarına işler.
     * Bu fonksiyon ChestFragment ödül akışı sırasında çağrılarak ilerlemenin
     * görev ekranında toplu görünmesini sağlar.
     */
    fun applyPendingLearningMinutes(context: Context) {
        ensureResets(context)
        val p = prefs(context)
        val before = getSnapshot(context, applyCloudHydrate = false)
        val dailyTotalMs = p.getLong(KEY_DAILY_LEARN_REMAINDER_MS, 0L)
        val weeklyTotalMs = p.getLong(KEY_WEEKLY_LEARN_REMAINDER_MS, 0L)
        val dailyMinuteGain = (dailyTotalMs / 60_000L).toInt()
        val weeklyMinuteGain = (weeklyTotalMs / 60_000L).toInt()
        if (dailyMinuteGain <= 0 && weeklyMinuteGain <= 0) return
        p.edit()
            .putInt(KEY_DAILY_LEARN_MINUTES_COUNT, p.getInt(KEY_DAILY_LEARN_MINUTES_COUNT, 0) + dailyMinuteGain)
            .putInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, p.getInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, 0) + weeklyMinuteGain)
            .putLong(KEY_DAILY_LEARN_REMAINDER_MS, dailyTotalMs % 60_000L)
            .putLong(KEY_WEEKLY_LEARN_REMAINDER_MS, weeklyTotalMs % 60_000L)
            .apply()
        logMissionCompletions(context, before)
        uploadStateToCloud(context)
    }

    /** Günlük ve haftalık görev sayaçlarını sıfırlar. */
    fun resetAllProgress(context: Context) {
        val p = prefs(context)
        val editor = p.edit()
        clearRewardClaimFlags(editor, p)
        editor
            .putString(KEY_DAY_ID, todayId(context))
            .putString(KEY_WEEK_ID, weekIdNow(context))
            .putInt(KEY_DAILY_STEP_FINISH_COUNT, 0)
            .putInt(KEY_WEEKLY_STEP_FINISH_COUNT, 0)
            .putInt(KEY_DAILY_STEP_INCREMENT_COUNT, 0)
            .putInt(KEY_WEEKLY_STEP_INCREMENT_COUNT, 0)
            .putInt(KEY_DAILY_PERFECT_STEP_INCREMENT_COUNT, 0)
            .putInt(KEY_WEEKLY_PERFECT_STEP_INCREMENT_COUNT, 0)
            .putInt(KEY_DAILY_CHEST_RECORD_BREAK_COUNT, 0)
            .putInt(KEY_WEEKLY_CHEST_RECORD_BREAK_COUNT, 0)
            .putInt(KEY_DAILY_CHEST_STAR_GAIN_COUNT, 0)
            .putInt(KEY_WEEKLY_CHEST_STAR_GAIN_COUNT, 0)
            .putInt(KEY_DAILY_LEARN_MINUTES_COUNT, 0)
            .putInt(KEY_WEEKLY_LEARN_MINUTES_COUNT, 0)
            .putInt(KEY_DAILY_SOBI_TEST_COUNT, 0)
            .putInt(KEY_WEEKLY_SOBI_TEST_COUNT, 0)
            .putLong(KEY_DAILY_LEARN_REMAINDER_MS, 0L)
            .putLong(KEY_WEEKLY_LEARN_REMAINDER_MS, 0L)
            .remove(KEY_DAILY_SELECTED_MISSION_IDS)
            .remove(KEY_WEEKLY_SELECTED_MISSION_IDS)
            .apply()
        uploadStateToCloud(context)
    }

    /** Bir sonraki yerel gece yarısına kalan tam saat (en az 1) */
    fun hoursUntilDailyReset(context: Context): Int {
        val now = trustedNowMs(context)
        val next = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val diff = next.timeInMillis - now
        return (diff / (1000 * 60 * 60)).toInt().coerceAtLeast(1)
    }

    /**
     * Haftalık pencere sonu: bu haftanın Pazartesi 00:00 + 7 gün.
     * Kalan süre 24 saatten fazlaysa gün, değilse saat metni için kullanılır.
     */
    fun millisUntilWeeklyReset(context: Context): Long {
        val now = trustedNowMs(context)
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        while (cal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        cal.add(Calendar.DAY_OF_YEAR, 7)
        return (cal.timeInMillis - now).coerceAtLeast(0L)
    }
}

enum class MissionWindow {
    DAILY,
    WEEKLY,
}
