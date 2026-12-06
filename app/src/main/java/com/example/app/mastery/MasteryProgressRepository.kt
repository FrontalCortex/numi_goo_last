package com.example.app.mastery

import android.content.Context
import android.util.Log
import com.example.app.AnalyticsLogger
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Ustalık döngüsünün ilerlemesi: `users/{uid}/masteryProgress/{unitId}` ve cihazda kopyası.
 *
 * Bilerek ders ilerlemesinden (`lessonProgress`) ve kupa yolundan (`cupWayProgress`) ayrı: ana yolu
 * etkilemesin. Belgeyi istemci yazıyor (kullanıcının kendi alt koleksiyonu kuralı), bu yüzden bu
 * kupaya altın / anahtar / sandık BAĞLANMAMALI; ödül istenirse yazma sunucuya taşınmalı.
 *
 * Okuma önce cihazdan (harita madalyonu beklemesin), sonra buluttan; ikisi [MasteryRules.merge] ile
 * birleşiyor.
 */
object MasteryProgressRepository {

    private const val TAG = "MasteryProgress"
    private const val PREFS = "mastery_progress"
    const val COLLECTION = "masteryProgress"

    /** Harita madalyonu kayıt değişince yeniden çizsin; harita listesi bağlıyken ayarlanır. */
    var onChanged: ((MasteryUnit) -> Unit)? = null

    /** Bu oturumda buluttan okunmuş kayıtlar (`uid:unitId`). Arka plandan da çağrılıyor ([MasteryWork]). */
    private val synced = ConcurrentHashMap.newKeySet<String>()

    /**
     * Bulut cevabı bu oturumda gelmiş kayıtlar (belge var ya da sunucuda yok). Tanıtım balonu bunu
     * bekliyor: silip kurunca bulutta "gösterildi" yazıyorsa yeniden çıkmasın.
     */
    private val checked = ConcurrentHashMap.newKeySet<String>()

    /** Bir ünitenin bulut cevabı ilk kez geldi (değişiklik olmasa da); ana iş parçacığında. */
    var onChecked: ((MasteryUnit) -> Unit)? = null

    fun cloudChecked(unit: MasteryUnit): Boolean {
        val uid = uid() ?: return false
        return checked.contains(key(uid, unit))
    }

    /**
     * Cihaz kaydının çözülmüş hali (`uid:unitId` → durum). Harita her madalyonda JSON çözmesin;
     * yazılınca ([writeLocal]) güncelleniyor. Kayıt yalnız bu nesneden yazıldığı için bayatlamıyor.
     */
    private val cache = ConcurrentHashMap<String, MasteryState>()

    /**
     * Firestore hatası Crashlytics'e (ölümcül olmayan). Çevrimdışı okuma (`UNAVAILABLE`) beklenen
     * durum, bildirilmiyor; yalnız günlükte kalıyor.
     */
    internal fun reportFailure(where: String, error: Exception) {
        val code = (error as? com.google.firebase.firestore.FirebaseFirestoreException)?.code
        if (code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE) return
        AnalyticsLogger.recordNonFatal(where, error)
    }

    fun local(context: Context, unit: MasteryUnit): MasteryState {
        val uid = uid() ?: return MasteryState()
        val key = key(uid, unit)
        cache[key]?.let { return it }
        val raw = prefs(context).getString(key, null)
        val state = if (raw == null) {
            MasteryState()
        } else {
            try {
                decode(JSONObject(raw))
            } catch (e: Exception) {
                Log.w(TAG, "Yerel kayıt okunamadı", e)
                MasteryState()
            }
        }
        // Arka planda okunurken araya yazma girdiyse yazılan kalsın.
        return cache.putIfAbsent(key, state) ?: state
    }

    /**
     * Bütün ünitelerin ortak toplam ustalık kupası. Kuralsız toplamanın belgesindeki `cups` alanı
     * (ilk ünite; eski hesapların kupası olduğu gibi kalıyor). Diğer ünitelerin belgelerindeki `cups`
     * gösterilmiyor; gizli seviye ve seri ünite başına.
     */
    fun totalCups(context: Context): Int = local(context, MasteryUnit.ADDITION_DIRECT).cups

    /** Kuralsız toplama dışındaki ünitede kazanılan kupa ortak toplama eklenir. */
    fun addToTotal(context: Context, unit: MasteryUnit, gained: Int) {
        if (gained <= 0 || unit == MasteryUnit.ADDITION_DIRECT) return
        val shared = local(context, MasteryUnit.ADDITION_DIRECT)
        save(context, MasteryUnit.ADDITION_DIRECT, shared.copy(cups = shared.cups + gained))
    }

    fun save(context: Context, unit: MasteryUnit, state: MasteryState) {
        val uid = uid() ?: return
        val stamped = state.copy(updatedAtMs = System.currentTimeMillis())
        writeLocal(context, uid, unit, stamped)
        // Çevrimdışıyken Firestore kuyruğa alıyor; cihaz kopyası zaten güncel.
        document(uid, unit).set(toMap(stamped), SetOptions.merge())
            .addOnFailureListener {
                Log.w(TAG, "Ustalık kaydı yazılamadı", it)
                MasteryProgressRepository.reportFailure("mastery_progress_write ${unit.id}", it)
            }
    }

    /** Buluttaki kaydı oturum başına bir kez okuyup cihazdakiyle birleştirir (yeni cihaz, silip kurma). */
    fun syncOnce(context: Context, unit: MasteryUnit) {
        val uid = uid() ?: return
        val key = key(uid, unit)
        if (!synced.add(key)) return
        val app = context.applicationContext
        document(uid, unit).get()
            .addOnSuccessListener { doc ->
                val data = doc.data
                // Belge yoksa ve cevap önbellektense sunucu henüz görülmedi: sonra yeniden denensin.
                if (data == null) {
                    if (doc.metadata.isFromCache) synced.remove(key)
                    else if (checked.add(key)) onChecked?.invoke(unit)
                    return@addOnSuccessListener
                }
                if (uid() != uid) return@addOnSuccessListener
                val firstCheck = checked.add(key)
                val before = local(app, unit)
                val merged = MasteryRules.merge(before, fromMap(data))
                if (merged != before) {
                    // Hata ayıklama (düşük hacim): başka cihazdan gelen kayıt bu cihazdakini değiştirdi.
                    if (merged.copy(updatedAtMs = 0) != before.copy(updatedAtMs = 0)) {
                        val what = when {
                            merged.cups != before.cups -> "cups"
                            merged.topLevel != before.topLevel || merged.playLevel != before.playLevel -> "level"
                            else -> "other"
                        }
                        AnalyticsLogger.logMasterySyncMerge("progress", "${unit.code}_$what")
                    }
                    writeLocal(app, uid, unit, merged)
                } else if (firstCheck) {
                    onChecked?.invoke(unit)
                }
            }
            .addOnFailureListener {
                synced.remove(key)
                Log.w(TAG, "Ustalık kaydı okunamadı", it)
                MasteryProgressRepository.reportFailure("mastery_progress_read ${unit.id}", it)
            }
    }

    private fun writeLocal(context: Context, uid: String, unit: MasteryUnit, state: MasteryState) {
        cache[key(uid, unit)] = state
        prefs(context).edit().putString(key(uid, unit), JSONObject(toMap(state)).toString()).apply()
        onChanged?.invoke(unit)
    }

    private fun toMap(s: MasteryState): Map<String, Any> = mapOf(
        "topLevel" to s.topLevel,
        "playLevel" to s.playLevel,
        "cups" to s.cups,
        "streak" to s.streak,
        "passedLevels" to s.passedLevels.associate { it.toString() to 1 },
        "levelFails" to s.levelFails.mapKeys { it.key.toString() },
        "roundsPlayed" to s.roundsPlayed,
        "fastRounds" to s.fastRounds,
        "recent" to s.recent,
        "sinceChange" to s.sinceChange,
        "calibrated" to s.calibrated,
        "opened" to s.opened,
        "introShown" to s.introShown,
        "introShows" to s.introShows,
        "roundCompleted" to s.roundCompleted,
        "updatedAtMs" to s.updatedAtMs,
    )

    private fun fromMap(data: Map<String, Any?>): MasteryState {
        fun int(name: String, default: Int) = (data[name] as? Number)?.toInt() ?: default
        fun levels(name: String): Map<Int, Int> =
            (data[name] as? Map<*, *>).orEmpty().entries.mapNotNull { (k, v) ->
                val level = k?.toString()?.toIntOrNull() ?: return@mapNotNull null
                level to ((v as? Number)?.toInt() ?: return@mapNotNull null)
            }.toMap()
        return MasteryState(
            topLevel = int("topLevel", 1),
            playLevel = int("playLevel", 1),
            cups = int("cups", 0),
            streak = int("streak", 0),
            passedLevels = levels("passedLevels").keys,
            levelFails = levels("levelFails"),
            roundsPlayed = int("roundsPlayed", 0),
            fastRounds = int("fastRounds", 0),
            // Eski kayıtta pencere yok: boş pencereyle başlar (ilk değişiklik en az 6 cevap sonra).
            recent = (data["recent"] as? String).orEmpty().filter { it == '0' || it == '1' }.takeLast(MasteryRules.ADAPT.window),
            sinceChange = int("sinceChange", 0),
            calibrated = data["calibrated"] as? Boolean ?: false,
            opened = data["opened"] as? Boolean ?: false,
            introShown = data["introShown"] as? Boolean ?: false,
            introShows = int("introShows", 0),
            roundCompleted = data["roundCompleted"] as? Boolean ?: false,
            updatedAtMs = (data["updatedAtMs"] as? Number)?.toLong() ?: 0L,
        )
    }

    private fun decode(json: JSONObject): MasteryState = fromMap(
        json.keys().asSequence().associateWith { name ->
            when (val value = json.get(name)) {
                is JSONObject -> value.keys().asSequence().associateWith { value.get(it) }
                else -> value
            }
        },
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(uid: String, unit: MasteryUnit) = "$uid:${unit.id}"

    private fun document(uid: String, unit: MasteryUnit) =
        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection(COLLECTION).document(unit.id)

    private fun uid(): String? = FirebaseAuth.getInstance().currentUser?.uid
}
