package com.example.app.mastery

import java.util.Random
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Ustalık ligi: 6 lig, kullanıcı + 19 bot. Her ünitenin kendi ligi var: ayrı kayıt, ayrı tohumlu
 * botlar ([MasteryLeague.leagueKey]); bir ünitedeki terfi diğerlerini etkilemiyor. Hafta / sezon
 * yok: kullanıcı ligdeki 19 botun hepsini
 * geçip lider olduğu an bir üst lige çıkar; yeni ligde yeni tohumlu botlarla, lig puanı 0'dan
 * başlar. Düşme yok. Elmas'ta liderlik tepe (bir kez kutlama), oynamaya ve sıralamaya devam.
 *
 * Saf mantık (Android'e dokunmuyor); birim testi MasteryLeagueTest. Kayıt [MasteryLeagueRepository],
 * ekran [MasteryLeagueDialogs]. Tasarım: docs/UNITE_SONU_DONGUSU_TASARIM.md 13 ve 19 (ünite başına lig).
 *
 * @param leaderStartRounds Lige girildiği an liderin puanı, tur cinsinden ([MasteryLeague.CUPS_PER_ROUND]).
 * @param growthRounds      Liderin zamanla en çok ekleyebileceği (tavan): uzun aradan dönen çocuk
 *                          lidere en çok `leaderStartRounds + growthRounds` tur uzakta olur.
 */
enum class LeagueTier(val key: String, val leaderStartRounds: Double, val growthRounds: Double) {
    BRONZE("bronze", 2.2, 1.0),
    SILVER("silver", 3.8, 1.8),
    GOLD("gold", 6.5, 3.0),
    SAPPHIRE("sapphire", 11.0, 5.0),
    RUBY("ruby", 18.0, 8.0),
    DIAMOND("diamond", 30.0, 14.0);

    val isTop: Boolean get() = this == DIAMOND
    fun up(): LeagueTier = entries.getOrElse(ordinal + 1) { this }

    companion object {
        fun fromKey(key: String?): LeagueTier = entries.firstOrNull { it.key == key } ?: BRONZE
    }
}

/**
 * Bir bot. Puanı lige girişten beri geçen gerçek zamanla `start → start + growth` arasında yavaşça
 * artar (doygunluk eğrisi, zaman sabiti [tauMs]); tavanı aşmaz, kullanıcının oynamasına bağlı değil.
 */
data class LeagueBot(
    val id: Int,
    val girl: Boolean,
    /** Ad havuzunda sıra ([LeagueNames]). */
    val nameIndex: Int,
    val nameStyle: Int,
    /** Avatar seçenek sıraları; ekran bunları paketteki seçeneklere çeviriyor. */
    val avatarPicks: List<Int>,
    val start: Int,
    val growth: Int,
    val tauMs: Long,
) {
    fun score(elapsedMs: Long): Int {
        val t = elapsedMs.coerceAtLeast(0L).toDouble()
        return LeagueBots.roundTo5(start + growth * (1.0 - exp(-t / tauMs)))
    }

    val ceiling: Int get() = LeagueBots.roundTo5((start + growth).toDouble())
}

object LeagueBots {
    const val BOT_COUNT = 19
    /** Avatarın kaç seçimi var: saç, saç rengi, ten, göz, burun, ağız, kıyafet, renk, zemin. */
    const val AVATAR_SLOTS = 9
    private const val DAY_MS = 86_400_000L

    /** Aynı tohum = aynı botlar (adlar, avatarlar, puan eğrileri); cihazdan bağımsız. */
    fun generate(seed: Long, tier: LeagueTier): List<LeagueBot> {
        val rnd = Random(seed)
        val perRound = MasteryLeague.CUPS_PER_ROUND
        return (0 until BOT_COUNT).map { k ->
            // k = 0 lider. Alttakiler sıfıra yakın başlıyor: yeni gelen çocuk bir turda ortaya çıkar.
            val share = if (k == 0) 1.0 else (1.0 - k / BOT_COUNT.toDouble()).pow(1.4) * (0.9 + 0.08 * rnd.nextDouble())
            val leaderJitter = 0.97 + 0.06 * rnd.nextDouble()
            val start = tier.leaderStartRounds * perRound * share * leaderJitter
            val growth = tier.growthRounds * perRound * share * (0.8 + 0.4 * rnd.nextDouble())
            val tau = (1.5 + 1.5 * rnd.nextDouble()) * DAY_MS
            LeagueBot(
                id = k,
                girl = rnd.nextBoolean(),
                nameIndex = rnd.nextInt(1 shl 20),
                nameStyle = rnd.nextInt(100),
                avatarPicks = List(AVATAR_SLOTS) { rnd.nextInt(1 shl 16) },
                start = start.roundToInt(),
                growth = growth.roundToInt(),
                tauMs = tau.toLong(),
            )
        }
    }

    internal fun roundTo5(v: Double): Int = (v / 5.0).roundToInt() * 5
}

/** Sıralamada bir satır. Bot için [bot] dolu, kullanıcı için null. */
data class LeagueRow(val rank: Int, val bot: LeagueBot?, val cups: Int) {
    val isUser: Boolean get() = bot == null
}

/**
 * Kullanıcının bir ünitedeki lig kaydı (her ünitenin ayrı ligi).
 *
 * @param points     Bu ligde kazanılan kupa (lig puanı); terfide sıfırlanır. Toplam ustalık kupası ayrı
 *                   ([MasteryState.cups]) ve hiç sıfırlanmaz.
 * @param joinedAtMs Bu lige giriş anı (0: henüz başlamadı). Botların zamanı buradan sayılır.
 * @param shownTier  Terfi animasyonu gösterilmiş en yüksek lig: [tier] bundan büyükse gösterilecek terfi var.
 * @param topReached Elmas'ta liderliğe çıkıldı; [topShown] kutlaması gösterildi.
 * @param seenMs     Gösterilen en geç an (cihaz saati geri alınsa da botlar geri gitmesin).
 * @param rounds     Bu ligde oynanan tur (ölçüm: terfi süresi); terfide sıfırlanır.
 */
data class LeagueState(
    val tier: LeagueTier = LeagueTier.BRONZE,
    val points: Int = 0,
    val joinedAtMs: Long = 0L,
    val shownTier: LeagueTier = LeagueTier.BRONZE,
    val topReached: Boolean = false,
    val topShown: Boolean = false,
    val seenMs: Long = 0L,
    val rounds: Int = 0,
    val updatedAtMs: Long = 0L,
) {
    val hasPendingPromotion: Boolean get() = tier.ordinal > shownTier.ordinal
    val hasPendingTop: Boolean get() = topReached && !topShown
}

/** [MasteryLeague.nextOvertake] sonucu: [atMs]'de [rival] kullanıcıyı geçer, kullanıcı [rankAfter]. sıraya düşer. */
data class LeagueOvertake(val atMs: Long, val rival: LeagueBot, val rankAfter: Int)

object MasteryLeague {
    const val GROUP_SIZE = LeagueBots.BOT_COUNT + 1
    /** Bir turun kabaca kupası (5 soru, kısa seri): 10 + 10 + 15 + 15 + 15. */
    const val CUPS_PER_ROUND = 65

    /**
     * Ünitenin lig anahtarı: tohum bununla kuruluyor, böylece her ünitenin botları farklı. Aşağıdaki
     * `userKey` parametreleri bu anahtarı bekliyor (kullanıcı + ünite).
     */
    fun leagueKey(userKey: String, unitId: String): String = "$userKey|$unitId"

    /** Hiç oynanmamış lig: Bronz, puan ve tur yok. */
    fun isUntouched(state: LeagueState): Boolean =
        state.tier == LeagueTier.BRONZE && state.points == 0 && state.rounds == 0 && !state.topReached

    /** Ünitelerin en yüksek ligi (profil göstergesi); boşsa Bronz. */
    fun highestTier(states: Collection<LeagueState>): LeagueTier =
        states.maxOfOrNull { it.tier } ?: LeagueTier.BRONZE

    /** Aynı kullanıcı, ünite ([leagueKey]) ve lig her cihazda aynı botları görür. */
    fun seedFor(userKey: String, tier: LeagueTier): Long {
        var h = 1125899906842597L
        for (c in "$userKey|league|${tier.key}") h = 31 * h + c.code
        return h
    }

    /** İlk açılışta ligi başlatır; yoksa olduğu gibi. Görülen an ileri alınır. */
    fun start(state: LeagueState, nowMs: Long): LeagueState {
        val s = if (state.joinedAtMs <= 0L) state.copy(joinedAtMs = nowMs) else state
        return s.copy(seenMs = maxOf(s.seenMs, nowMs))
    }

    /** Ekranda kullanılacak zaman: saat geri alınsa da geri gitmez. */
    fun elapsed(state: LeagueState, nowMs: Long): Long = maxOf(nowMs, state.seenMs) - state.joinedAtMs

    fun bots(state: LeagueState, userKey: String): List<LeagueBot> =
        LeagueBots.generate(seedFor(userKey, state.tier), state.tier)

    fun standings(state: LeagueState, userKey: String, nowMs: Long): List<LeagueRow> {
        val t = elapsed(state, nowMs)
        val rows = bots(state, userKey).map { it to it.score(t) } + (null to state.points)
        // Eşitlikte kullanıcı arkada: lider olmak için hepsini GEÇMEK gerekiyor. Botlar kimlikle.
        val sorted = rows.sortedWith(
            compareByDescending<Pair<LeagueBot?, Int>> { it.second }
                .thenBy { it.first?.id ?: Int.MAX_VALUE },
        )
        return sorted.mapIndexed { i, (bot, cups) -> LeagueRow(i + 1, bot, cups) }
    }

    fun userRank(state: LeagueState, userKey: String, nowMs: Long): Int =
        standings(state, userKey, nowMs).first { it.isUser }.rank

    /** Lidere kaç kupa kaldı (geçmek için; 0: lider). */
    fun cupsToLead(state: LeagueState, userKey: String, nowMs: Long): Int {
        val t = elapsed(state, nowMs)
        val best = bots(state, userKey).maxOf { it.score(t) }
        return (best + 1 - state.points).coerceAtLeast(0)
    }

    /**
     * Kullanıcıyı bırakılan puanıyla [horizonMs] içinde İLK geçecek rakip ve an (bildirim ipucu:
     * [MasteryNudge]). Kullanıcı oynamazsa puanı sabit, rakiplerin puanı zamanla [LeagueBot.score]
     * ile artıyor ve monoton; o yüzden geçiş anı ikili aramayla bulunuyor (dakika hassasiyeti).
     * Eşitlikte kullanıcı arkada ([standings]): rakip puanı >= kullanıcı puanı olunca geçmiş sayılır.
     *
     * @return null: lig başlamamış ya da pencerede kimse geçmiyor.
     */
    fun nextOvertake(state: LeagueState, userKey: String, nowMs: Long, horizonMs: Long): LeagueOvertake? {
        if (state.joinedAtMs <= 0L) return null
        val t0 = elapsed(state, nowMs)
        val t1 = t0 + horizonMs
        val bots = bots(state, userKey)
        var first: Pair<LeagueBot, Long>? = null
        for (bot in bots) {
            if (bot.score(t0) >= state.points) continue
            if (bot.score(t1) < state.points) continue
            var lo = t0
            var hi = t1
            while (hi - lo > 60_000L) {
                val mid = lo + (hi - lo) / 2
                if (bot.score(mid) >= state.points) hi = mid else lo = mid
            }
            if (first == null || hi < first.second) first = bot to hi
        }
        val (rival, t) = first ?: return null
        val rankAfter = 1 + bots.count { it.score(t) >= state.points }
        return LeagueOvertake(state.joinedAtMs + t, rival, rankAfter)
    }

    /**
     * Kupa eklendi. Lig puanı bütün botları geçtiyse anında terfi: bir üst lig, puan 0, yeni giriş
     * anı (yeni tohum). Elmas'ta terfi yok; ilk liderlik [LeagueState.topReached].
     */
    fun addCups(state: LeagueState, gained: Int, nowMs: Long, userKey: String): LeagueState {
        if (gained <= 0) return state
        val s = start(state, nowMs).let { it.copy(points = it.points + gained) }
        if (cupsToLead(s, userKey, nowMs) > 0) return s
        return if (s.tier.isTop) {
            s.copy(topReached = true)
        } else {
            s.copy(tier = s.tier.up(), points = 0, rounds = 0, joinedAtMs = maxOf(nowMs, s.seenMs), seenMs = maxOf(nowMs, s.seenMs))
        }
    }

    /**
     * İki cihazın (ya da cihaz ve bulutun) kaydını birleştirir. Lig geri gitmez: yüksek ligdeki kayıt
     * kazanır. Aynı ligde lig puanı büyük olandan, giriş anı erken olandan (aynı tohum + aynı giriş =
     * her cihazda aynı botlar). Gösterim işaretleri ileri olandan.
     */
    fun merge(a: LeagueState, b: LeagueState): LeagueState {
        val base = when {
            a.tier != b.tier -> if (a.tier.ordinal > b.tier.ordinal) a else b
            else -> {
                val joined = listOf(a.joinedAtMs, b.joinedAtMs).filter { it > 0 }.minOrNull() ?: 0L
                a.copy(points = maxOf(a.points, b.points), joinedAtMs = joined, rounds = maxOf(a.rounds, b.rounds))
            }
        }
        return base.copy(
            shownTier = maxOf(a.shownTier, b.shownTier),
            topReached = a.topReached || b.topReached,
            topShown = a.topShown || b.topShown,
            seenMs = maxOf(a.seenMs, b.seenMs),
            updatedAtMs = maxOf(a.updatedAtMs, b.updatedAtMs),
        )
    }
}
