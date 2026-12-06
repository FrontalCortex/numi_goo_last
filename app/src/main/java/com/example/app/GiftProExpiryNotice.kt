package com.example.app

import android.content.Context

/**
 * Hediye Pro bitiş uyarısı (06.12.2026): yayın hediyesi (ilk 100 öğrenciye 30 gün Pro,
 * functions/launchGift.js) ve davet ödülü `giftProUntil` ile geliyor. Bitince kullanıcı Free'ye
 * düşüyor (5 can, 10 dk/can, reklam); habersiz düşmesin diye son 3 günde haritaya girişte günde
 * en çok bir kez "hediye Pro'n N gün sonra bitiyor", bittikten sonra da bir kez "bitti" deniyor.
 *
 * Kimlere ÇIKMAZ: öğretmen, ücretli abonesi olan (deneme dahil; bitince Free'ye düşmüyor), kurs
 * Pro'su (`giftProSource = course`, sınıftayken kayarak uzuyor; bitişi hediye bitişi değil).
 *
 * Kayıt cihazda, hesap (uid) başına: günlük sınır yerel takvim günü; "bitti" uyarısı aynı
 * `giftProUntil` değeri için bir kez. Hediye uzarsa (davet) yeni değer yeni döngü sayılır.
 */
object GiftProExpiryRules {

    /** Bitişe bu kadar takvim günü (ve daha az) kala uyarılır. */
    const val WARN_DAYS = 3

    /** "Bitti" uyarısı bitişten sonra en çok bu kadar süre gösterilebilir (eski hediyeler çıkmasın). */
    const val ENDED_WINDOW_MS = 7L * DAY_MS_CONST

    const val SOURCE_COURSE = "course"

    sealed class Notice {
        /** Hediye sürüyor; [daysLeft] takvim günü kaldı (0 = bugün, 1 = yarın). */
        data class Ending(val daysLeft: Int) : Notice()
        /** Hediye bitti; ilk kez söyleniyor. */
        object Ended : Notice()
    }

    /** GA4 `outcome` değeri: d3 / d2 / d1 / d0 / ended (kayıtlı metin boyutu; yeni parametre yok). */
    fun outcome(notice: Notice): String = when (notice) {
        is Notice.Ending -> "d${notice.daysLeft}"
        Notice.Ended -> "ended"
    }

    /** Yerel takvim günü (epoch'tan beri gün); [offsetMs] o anki saat dilimi farkı. */
    fun epochDay(ms: Long, offsetMs: Long): Long = Math.floorDiv(ms + offsetMs, DAY_MS_CONST)

    /**
     * Saf karar. [lastShownDay]: bu hesapta son uyarının yerel günü; [endedSeenUntil]: "bitti"
     * uyarısının gösterildiği `giftProUntil` değeri. Gösterilecek bir şey yoksa null.
     */
    fun decide(
        giftUntil: Long?,
        giftSource: String?,
        hasPaidSubscription: Boolean,
        isTeacher: Boolean,
        nowMs: Long,
        nowOffsetMs: Long,
        untilOffsetMs: Long,
        lastShownDay: Long?,
        endedSeenUntil: Long?,
    ): Notice? {
        val until = giftUntil?.takeIf { it > 0L } ?: return null
        if (isTeacher || hasPaidSubscription || giftSource == SOURCE_COURSE) return null
        val today = epochDay(nowMs, nowOffsetMs)
        if (lastShownDay == today) return null
        if (until > nowMs) {
            val daysLeft = (epochDay(until, untilOffsetMs) - today).coerceAtLeast(0L)
            if (daysLeft > WARN_DAYS) return null
            return Notice.Ending(daysLeft.toInt())
        }
        if (nowMs - until > ENDED_WINDOW_MS) return null
        if (endedSeenUntil == until) return null
        return Notice.Ended
    }
}

private const val DAY_MS_CONST = 24L * 60 * 60 * 1000

/** Cihazdaki kayıt ([GiftProExpiryRules] başlığı). */
object GiftProExpiryStore {
    private const val PREFS = "gift_pro_notice"

    fun lastShownDay(context: Context, uid: String): Long? =
        prefs(context).getLong("day_$uid", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }

    fun endedSeenUntil(context: Context, uid: String): Long? =
        prefs(context).getLong("ended_$uid", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }

    fun markShown(context: Context, uid: String, day: Long, notice: GiftProExpiryRules.Notice, giftUntil: Long) {
        val edit = prefs(context).edit().putLong("day_$uid", day)
        if (notice == GiftProExpiryRules.Notice.Ended) edit.putLong("ended_$uid", giftUntil)
        edit.apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
