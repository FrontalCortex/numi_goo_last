package com.example.app

/**
 * Seri kilometre taşları ve ödülleri.
 *
 * ## DİKKAT: bu tablonun ikizi sunucuda
 * Ödülü gerçekten veren taraf `functions/index.js` içindeki `streakRewardFor`. Buradaki
 * tablo YALNIZCA gösterim için: kullanıcı "3 gün → 3 anahtar" yazısını toplamadan önce
 * görebilsin diye. İkisi birbirinden ayrılırsa kullanıcı bir şey görüp başka bir şey alır,
 * o yüzden biri değişirse diğeri de değişmeli.
 *
 * Sunucu tek yetkili olduğu için buradaki bir hata ödülü DEĞİŞTİRMEZ, yalnızca yanlış
 * gösterir — bu bilinçli bir tercih.
 */
object StreakMilestones {

    /** Sabit basamaklar. Sonrası [REPEAT_STEP] günde bir devam ediyor. */
    private val FIXED = listOf(2, 3, 7, 14, 30)

    /**
     * 2. gün: "boncuklu sandık" — ENDER başlayan sandık + garantili boncuk (sunucuda
     * `STREAK_FIXED_REWARDS[2]`, `STREAK_BEAD_CHEST_*`). Çocukların ~%78'i hiç 2 ardışık güne
     * varamıyordu; ilk ödül 3. günde kalınca ikinci gün için somut bir sebep yoktu.
     */
    const val BEAD_CHEST_MILESTONE = 2

    /** Sandık ekranının başlangıç nadirliği; sunucudaki `STREAK_BEAD_CHEST_START_RARITY`. */
    const val BEAD_CHEST_START_RARITY = "RARE"

    /**
     * Boncuklu sandık hesap başına en fazla 7 günde bir: "yeni seri yeni merdiven" kuralıyla
     * seriyi bilerek kırıp her üç günde bir sandık toplanmasın. Sunucudaki
     * `STREAK_BEAD_CHEST_COOLDOWN_MS` ile aynı; yetkili olan orası, buradaki yalnızca gösterim.
     */
    const val BEAD_CHEST_COOLDOWN_MS = 7L * 24 * 60 * 60 * 1000

    /** Bütün boncuklara sahipse boncuk yerine eklenen altın (`STREAK_BEAD_CHEST_FALLBACK_GOLD`). */
    const val BEAD_CHEST_FALLBACK_GOLD = 500

    /** Boncuklu sandık [nowMs] anında açılabilir mi; [lastAtMs] <= 0 = hiç açılmadı. Saf. */
    fun beadChestReady(lastAtMs: Long, nowMs: Long): Boolean =
        lastAtMs <= 0L || nowMs - lastAtMs >= BEAD_CHEST_COOLDOWN_MS

    /**
     * Ders sonu kutlamasında "Yarın gelirsen 🔥2 + boncuklu sandık" yazsın mı: seri 1 gün ve
     * sandık YARIN açılabilecek. Bekleme sürerken söz verilmiyor; ertesi gün satır görünmeyecek. Saf.
     */
    fun showTomorrowBeadChestTeaser(streak: Int, lastBeadChestAtMs: Long, nowMs: Long): Boolean =
        streak == 1 && beadChestReady(lastBeadChestAtMs, nowMs + DAY_MS)

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Ölçüm (`streak_reward_claimed` outcome): toplanan anahtar/altına göre tür. Saf. */
    fun claimedRewardType(keys: Int, gold: Int): String = when {
        keys > 0 && gold > 0 -> AnalyticsLogger.STREAK_REWARD_KEYS_GOLD
        keys > 0 -> AnalyticsLogger.STREAK_REWARD_KEYS
        else -> AnalyticsLogger.STREAK_REWARD_GOLD
    }

    /** Ölçüm: boncuklu sandığın türü — boncuk mu, hepsine sahip olduğu için altın mı. Saf. */
    fun beadChestRewardType(rewardBead: String): String =
        if (rewardBead.isNotEmpty()) AnalyticsLogger.STREAK_REWARD_BEAD else AnalyticsLogger.STREAK_REWARD_BEAD_FALLBACK

    private const val REPEAT_STEP = 30

    /** Üst sınır: sonsuz döngüye karşı. Sunucudaki karşılığıyla aynı. */
    private const val MAX_MILESTONE = 3600

    /**
     * Bir kilometre taşının ödülü.
     *
     * İkisi birden dolu olabilir diye duruyor: şu anki merdivende her basamak tek tür
     * veriyor ama tablo değiştiğinde çizim tarafını da değiştirmek zorunda kalmayalım
     * (bkz. [StreakViews.buildMilestoneRows]).
     */
    data class Reward(val keys: Int, val gold: Int, val beadChest: Boolean = false)

    /**
     * Meydan okuma ödülleri (altın).
     *
     * Kilometre taşlarından ayrı: taşlar herkese aynı, meydan okuma kullanıcının kayıt
     * sırasında kendi verdiği söz. Beş günlük söz hiçbir taşa denk gelmiyordu ve tutulan
     * bir taahhüt karşılıksız kalıyordu.
     *
     * DİKKAT: ikizi sunucuda (`STREAK_CHALLENGE_REWARDS`). Buradaki yalnızca gösterim.
     */
    fun challengeReward(days: Int): Int = when (days) {
        3 -> 500
        5 -> 1000
        7 -> 1500
        else -> 0
    }

    fun rewardFor(milestone: Int): Reward? = when {
        milestone == BEAD_CHEST_MILESTONE -> Reward(keys = 0, gold = 0, beadChest = true)
        milestone == 3 -> Reward(keys = 3, gold = 0)
        milestone == 7 -> Reward(keys = 0, gold = 2000)
        milestone == 14 -> Reward(keys = 5, gold = 0)
        milestone <= 0 || milestone > MAX_MILESTONE -> null
        milestone % REPEAT_STEP != 0 -> null
        // 30 altın, 60 anahtar, 90 altın, 120 anahtar… Merdiven 30'da bitseydi altmışıncı
        // günündeki çocuk için serinin bir karşılığı kalmazdı.
        (milestone / REPEAT_STEP) % 2 == 0 -> Reward(keys = 10, gold = 0)
        else -> Reward(keys = 0, gold = 5000)
    }

    /** [milestone]'dan sonraki taş; üst sınırı aşarsa null. */
    fun next(milestone: Int): Int? {
        val nextFixed = FIXED.firstOrNull { it > milestone }
        val value = nextFixed ?: (milestone / REPEAT_STEP + 1) * REPEAT_STEP
        return if (value > MAX_MILESTONE) null else value
    }

    private fun first(): Int = FIXED.first()

    /**
     * Ekranda gösterilecek taşlar: önce hak edilip toplanmamış olanlar, sonra sıradakiler.
     *
     * Toplanmışlar listelenmiyor — ekranda yer kaplayıp ilgiyi asıl işten (toplanacak ödül
     * ve sıradaki hedef) uzaklaştırırlardı.
     */
    /**
     * @param beadChestReady Boncuklu sandığın 7 günlük beklemesi bitti mi ([beadChestReady]).
     *   Bitmediyse 2. gün satırı hiç gösterilmiyor: sunucu reddedeceği için basılabilen ama
     *   hata veren bir "Topla" olurdu.
     */
    fun visible(streak: Int, claimed: Set<Int>, count: Int = 3, beadChestReady: Boolean = true): List<Int> {
        val result = mutableListOf<Int>()
        var m: Int? = first()
        while (m != null && m <= streak) {
            if (m !in claimed && shown(m, beadChestReady)) result += m
            m = next(m)
        }
        while (m != null && result.size < count) {
            if (shown(m, beadChestReady)) result += m
            m = next(m)
        }
        return result
    }

    private fun shown(milestone: Int, beadChestReady: Boolean) =
        beadChestReady || milestone != BEAD_CHEST_MILESTONE

    /** Hak edilmiş ama toplanmamış taşlar — seri ekranındaki uyarı noktası için. */
    fun claimable(streak: Int, claimed: Set<Int>, beadChestReady: Boolean = true): List<Int> {
        val result = mutableListOf<Int>()
        var m: Int? = first()
        while (m != null && m <= streak) {
            if (m !in claimed && shown(m, beadChestReady)) result += m
            m = next(m)
        }
        return result
    }
}
