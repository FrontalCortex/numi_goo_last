package com.example.app.mastery

import android.content.Context
import android.util.Log
import com.example.app.AnalyticsLogger
import com.example.app.TrustedClock
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Ustalık liginin kaydı. Her ünitenin AYRI ligi var: `users/{uid}/masteryProgress/{unitId}`
 * belgesinin `unitLeague` alanı (tek JSON metni) ve cihazda kopyası (`mastery_league_v3`, anahtar
 * `{uid ya da local}:{unitId}`). Aynı belge ünitenin ilerlemesini de taşıyor;
 * [MasteryProgressRepository] kendi alanlarını `merge` ile yazdığı için birbirini ezmiyorlar.
 * Rules / functions değişmedi (sahibine yazma açık alt koleksiyon).
 *
 * Geçiş: eski tek lig (`p1_addition_direct` belgesinin `league` alanı, `mastery_league_v2`) artık
 * okunmuyor ve hiçbir üniteye kopyalanmıyor; her ünite Bronz'dan başlar. Toplam ustalık kupası
 * ayrı kayıtta ([MasteryProgressRepository.totalCups]) ve değişmedi.
 *
 * Saat [TrustedClock.nowMs] (sunucu çapalı). Çevrimdışı: cihaz kopyası esas, bulut yazımı kuyrukta.
 * Hesapsız açılışta kayıt "local" anahtarında tutulur, hesap gelince ünite ünite ona birleştirilir.
 * Hesap silinince `masteryProgress` koleksiyonuyla birlikte siliniyor (AccountDeletionHelper).
 *
 * Bu belgeyi istemci yazıyor: lige altın / sandık BAĞLANMAMALI.
 */
object MasteryLeagueRepository {

    private const val TAG = "MasteryLeague"
    private const val PREFS = "mastery_league_v3"
    private const val FIELD = "unitLeague"
    private const val NO_ACCOUNT = "local"

    /** Bir ünitenin ligi değişince (terfi, buluttan gelen) o ünitenin madalyonu yeniden çizilsin. */
    var onTierChanged: ((MasteryUnit) -> Unit)? = null

    /** Bu oturumda buluttan okunmuş (ya da okunmakta olan) kayıtlar: `uid:unitId`. */
    private val synced = ConcurrentHashMap.newKeySet<String>()
    /**
     * Buluttaki kaydı okunup birleştirilmiş kayıtlar (`uid:unitId`). Okunmadan buluta yazılmaz: yeni
     * cihazda boş Bronz kaydı, buluttaki ileri ligi ezmesin.
     */
    private val cloudReady = ConcurrentHashMap.newKeySet<String>()

    /**
     * Cihaz kaydının çözülmüş hali (`{uid ya da local}:{unitId}` → durum): harita madalyonu ve profil
     * her seferinde JSON çözmesin. Bu kayıt yalnız bu nesneden yazılıyor; [commit] ve silme güncelliyor.
     */
    private val cache = ConcurrentHashMap<String, LeagueState>()

    /** Ünitenin şu anki durumu; ilk açılışta lig başlatılır. */
    fun current(context: Context, unit: MasteryUnit): LeagueState {
        val key = userKey()
        val before = local(context, key, unit)
        val after = MasteryLeague.start(before, now())
        if (after != before) commit(context, key, unit, after, cloud = before.joinedAtMs <= 0L)
        return after
    }

    /** Madalyon ve sayaç için: yalnız cihaz kaydını okur, yazmaz. */
    fun tier(context: Context, unit: MasteryUnit): LeagueTier = local(context, userKey(), unit).tier

    /** Profil göstergesi için: bütün ünitelerin cihaz kaydı (yazmaz). */
    fun allLocal(context: Context): Map<MasteryUnit, LeagueState> {
        val key = userKey()
        return MasteryUnit.all.associateWith { local(context, key, it) }
    }

    /** Bu ünitede ustalık kupası kazanıldı. Terfi olduysa ölçülür. */
    fun onCupsGained(context: Context, unit: MasteryUnit, gained: Int) {
        if (gained <= 0) return
        val key = userKey()
        val before = local(context, key, unit)
        val after = MasteryLeague.addCups(before, gained, now(), seedKey(unit))
        commit(context, key, unit, after, cloud = true)
        if (after.tier != before.tier) {
            AnalyticsLogger.logMasteryLeagueUp(
                unit.analyticsId, "${before.tier.key}>${after.tier.key}", before.rounds, hoursIn(before),
                before.points + gained, top = false,
            )
            onTierChanged?.invoke(unit)
        } else if (after.topReached && !before.topReached) {
            AnalyticsLogger.logMasteryLeagueUp(
                unit.analyticsId, "diamond_top", after.rounds, hoursIn(after), after.points, top = true,
            )
        }
    }

    /** Ünitedeki lig ve sıra (ölçüm: tur başı / sonu sıra değişimi). */
    fun rank(context: Context, unit: MasteryUnit): Pair<LeagueTier, Int> {
        val s = current(context, unit)
        return s.tier to MasteryLeague.userRank(s, seedKey(unit), now())
    }

    /** Ünitede bir tur oynandı (bitti ya da en az bir cevapla bırakıldı): ligde oynanan tur sayacı. */
    fun onRoundPlayed(context: Context, unit: MasteryUnit) {
        val key = userKey()
        val s = local(context, key, unit)
        commit(context, key, unit, s.copy(rounds = s.rounds + 1), cloud = true)
    }

    /** Ünitenin gösterilmemiş terfisi ya da Elmas liderliği; gösterildi diye işaretler. */
    fun takePending(context: Context, unit: MasteryUnit): Pending? {
        val key = userKey()
        val s = local(context, key, unit)
        val pending = when {
            s.hasPendingPromotion -> Pending(s.shownTier, s.tier, top = false)
            s.hasPendingTop -> Pending(s.tier, s.tier, top = true)
            else -> return null
        }
        commit(context, key, unit, s.copy(shownTier = s.tier, topShown = s.topShown || s.topReached), cloud = true)
        return pending
    }

    data class Pending(val from: LeagueTier, val to: LeagueTier, val top: Boolean)

    /**
     * Yalnız debug derlemesinde (lig ekranında lig adına uzun basma): bu ünitede lidere yetecek kupa
     * eklenir, anında terfi (Elmas'ta liderlik). [cups] verilirse o kadar (terfisiz tırmanış denemesi).
     * Toplam ustalık kupası değişmez.
     */
    fun debugLead(context: Context, unit: MasteryUnit, cups: Int? = null) {
        val s = current(context, unit)
        onCupsGained(context, unit, cups ?: MasteryLeague.cupsToLead(s, seedKey(unit), now()).coerceAtLeast(5))
    }

    fun userKey(): String = uid() ?: NO_ACCOUNT

    /** Botların tohum anahtarı: kullanıcı + ünite ([MasteryLeague.leagueKey]). */
    fun seedKey(unit: MasteryUnit): String = MasteryLeague.leagueKey(userKey(), unit.id)

    fun now(): Long = TrustedClock.nowMs()

    /** Profil: bütün ünitelerin bulut kaydı arka planda (her biri oturumda bir kez). */
    fun syncAll(context: Context) = MasteryUnit.all.forEach { syncOnce(context, it) }

    /**
     * Ünitenin buluttaki kaydını oturumda bir kez okuyup birleştirir; hesapsız tutulan kayıt da
     * hesaba katılır. Birleşen sonuç buluta geri yazılır (iki cihaz çakışınca ileri olan kalsın).
     */
    fun syncOnce(context: Context, unit: MasteryUnit) {
        val uid = uid() ?: return
        val slot = "$uid:${unit.id}"
        if (!synced.add(slot)) return
        val app = context.applicationContext
        document(uid, unit).get()
            .addOnSuccessListener { doc ->
                if (uid() != uid) return@addOnSuccessListener
                val remote = doc.getString(FIELD)?.let { raw ->
                    runCatching { decode(JSONObject(raw)) }
                        .onFailure { Log.w(TAG, "Buluttaki lig kaydı okunamadı", it) }
                        .getOrNull()
                }
                if (remote == null && doc.metadata.isFromCache) {
                    // Sunucu görülmedi: yazmadan sonra yeniden dene.
                    synced.remove(slot)
                    return@addOnSuccessListener
                }
                cloudReady.add(slot)
                val mine = local(app, uid, unit)
                val anon = local(app, NO_ACCOUNT, unit)
                var merged = MasteryLeague.merge(mine, anon)
                if (remote != null) merged = MasteryLeague.merge(merged, remote)
                if (anon.joinedAtMs > 0) {
                    cache[prefKey(NO_ACCOUNT, unit)] = LeagueState()
                    prefs(app).edit().remove(prefKey(NO_ACCOUNT, unit)).apply()
                }
                val tierChanged = merged.tier != mine.tier
                // Hata ayıklama: birleştirme cihazdaki kaydı değiştirdiyse ne değişti (ünite kodlu).
                if (merged.copy(updatedAtMs = 0, seenMs = 0) != mine.copy(updatedAtMs = 0, seenMs = 0)) {
                    val what = when {
                        anon.joinedAtMs > 0 -> "anon"
                        tierChanged -> "tier_${mine.tier.key}>${merged.tier.key}"
                        merged.points != mine.points -> "points"
                        else -> "flags"
                    }
                    AnalyticsLogger.logMasterySyncMerge("league", "${unit.code}_$what")
                }
                // Hiç başlamamış lig buluta yazılmıyor (yalnız bakılan ünitelerde boş kayıt oluşmasın).
                val write = merged != remote && merged.joinedAtMs > 0
                commit(app, uid, unit, merged, cloud = write, stamp = false)
                if (tierChanged) onTierChanged?.invoke(unit)
            }
            .addOnFailureListener {
                synced.remove(slot)
                Log.w(TAG, "Lig kaydı okunamadı", it)
                MasteryProgressRepository.reportFailure("mastery_league_read ${unit.id}", it)
            }
    }

    private fun commit(
        context: Context,
        key: String,
        unit: MasteryUnit,
        state: LeagueState,
        cloud: Boolean,
        stamp: Boolean = true,
    ) {
        val stamped = if (stamp) state.copy(updatedAtMs = System.currentTimeMillis()) else state
        cache[prefKey(key, unit)] = stamped
        prefs(context).edit().putString(prefKey(key, unit), encode(stamped).toString()).apply()
        if (!cloud || key == NO_ACCOUNT || "$key:${unit.id}" !in cloudReady) return
        document(key, unit).set(mapOf(FIELD to encode(stamped).toString()), SetOptions.merge())
            .addOnFailureListener {
                Log.w(TAG, "Lig kaydı yazılamadı", it)
                MasteryProgressRepository.reportFailure("mastery_league_write ${unit.id}", it)
            }
    }

    private fun hoursIn(s: LeagueState): Long =
        if (s.joinedAtMs <= 0L) 0L else ((now() - s.joinedAtMs) / 3_600_000L).coerceAtLeast(0L)

    private fun local(context: Context, key: String, unit: MasteryUnit): LeagueState {
        val slot = prefKey(key, unit)
        cache[slot]?.let { return it }
        val raw = prefs(context).getString(slot, null)
        val state = if (raw == null) {
            LeagueState()
        } else {
            runCatching { decode(JSONObject(raw)) }
                .onFailure { Log.w(TAG, "Yerel lig kaydı okunamadı", it) }
                .getOrDefault(LeagueState())
        }
        // Arka planda okunurken araya yazma girdiyse yazılan kalsın.
        return cache.putIfAbsent(slot, state) ?: state
    }

    private fun prefKey(key: String, unit: MasteryUnit) = "$key:${unit.id}"

    private fun encode(s: LeagueState): JSONObject = JSONObject().apply {
        put("tier", s.tier.key)
        put("points", s.points)
        put("joinedAtMs", s.joinedAtMs)
        put("shownTier", s.shownTier.key)
        put("topReached", s.topReached)
        put("topShown", s.topShown)
        put("seenMs", s.seenMs)
        put("rounds", s.rounds)
        put("updatedAtMs", s.updatedAtMs)
    }

    private fun decode(j: JSONObject): LeagueState = LeagueState(
        tier = LeagueTier.fromKey(j.optString("tier")),
        points = j.optInt("points"),
        joinedAtMs = j.optLong("joinedAtMs"),
        shownTier = LeagueTier.fromKey(j.optString("shownTier")),
        topReached = j.optBoolean("topReached"),
        topShown = j.optBoolean("topShown"),
        seenMs = j.optLong("seenMs"),
        rounds = j.optInt("rounds"),
        updatedAtMs = j.optLong("updatedAtMs"),
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun document(uid: String, unit: MasteryUnit) =
        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection(MasteryProgressRepository.COLLECTION).document(unit.id)

    private fun uid(): String? = FirebaseAuth.getInstance().currentUser?.uid
}
