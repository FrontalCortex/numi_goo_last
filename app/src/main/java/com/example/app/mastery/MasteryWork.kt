package com.example.app.mastery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Ustalığın ana iş parçacığını bekletmemesi gereken işleri: cihaz kayıtlarının ilk okunması (disk +
 * JSON), bulut eşitlemesinin başlatılması, ölçüm ve lig rozetlerinin küçültülerek çözülmesi.
 *
 * Tek iş parçacığı: işler sırayla çalışıyor (aynı ünitenin eşitlemesi ve okuması yarışmıyor).
 * Firestore dinleyicileri yine ana iş parçacığında çalışıyor (onChanged / onTierChanged oradan).
 */
object MasteryWork {

    private const val TAG = "MasteryWork"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mastery-work").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val main = Handler(Looper.getMainLooper())

    /** Rozet kaynağı → harita madalyonu boyutuna küçültülmüş bitmap (512 px PNG her bağlamada çözülmesin). */
    private val badges = ConcurrentHashMap<Int, Bitmap>()

    fun run(block: () -> Unit) {
        executor.execute {
            try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "Arka plan işi başarısız", e)
            }
        }
    }

    /** [work] arka planda, [then] sonucu ana iş parçacığında. */
    fun <T> load(work: () -> T, then: (T) -> Unit) {
        run {
            val result = work()
            main.post { then(result) }
        }
    }

    /**
     * Haritanın madalyonları için önden hazırlık: ünite listesi, cihaz kayıtları (ilerleme, lig,
     * toplam kupa) ve rozetler. Bittiğinde [done] ana iş parçacığında; bağlama artık diske inmiyor.
     */
    fun prewarmMap(context: Context, partId: Int, badgePx: Int, done: () -> Unit) {
        val app = context.applicationContext
        load({
            val units = MasteryUnit.all.filter { it.partId == partId }
            units.forEach { unit ->
                MasteryProgressRepository.local(app, unit)
                MasteryLeagueRepository.tier(app, unit)
            }
            MasteryProgressRepository.totalCups(app)
            LeagueTier.values().forEach { decodeBadge(app, MasteryLeagueDialogs.badgeRes(it), badgePx) }
        }) { done() }
    }

    /** Hazırsa küçültülmüş rozet; yoksa null (çağıran kaynaktan çizer). */
    fun badge(res: Int): Bitmap? = badges[res]

    private fun decodeBadge(context: Context, res: Int, targetPx: Int) {
        if (badges.containsKey(res)) return
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, res, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) sample *= 2
        val bitmap = BitmapFactory.decodeResource(
            context.resources, res, BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return
        badges[res] = bitmap
    }
}
