package com.example.app

/**
 * Otomatik Pro deneme tanıtımının (her 3 ders dönüşünde bir) günlük üst sınırı.
 *
 * NEDEN: kullanıcı kısa sürede çok ders çözünce tanıtım aynı gün defalarca çıkıp bıkkınlık
 * yaratıyordu. Sınır yalnızca otomatik yolu kapsar; mağaza/Sobi ekranındaki kullanıcı
 * kaynaklı paneller buna tabi değil. Kural saf tutuldu ki birim testi Android'siz çalışsın.
 */
object ProPromoDailyCap {
    const val MAX_PER_DAY = 3

    /**
     * Bugün (cihazın yerel takvim günü, [todayKey] örn. "2026-12-06") otomatik tanıtım
     * gösterilebilir mi. Saklı gün bugünden farklıysa sayaç yeni güne taşınmış sayılır (0).
     */
    fun canShow(todayKey: String, storedDay: String?, storedCount: Int, max: Int = MAX_PER_DAY): Boolean {
        val countToday = if (storedDay == todayKey) storedCount else 0
        return countToday < max
    }

    /** Bir gösterim sonrası yazılacak yeni sayı: gün değiştiyse 1'den, aynı günse +1. */
    fun nextCount(todayKey: String, storedDay: String?, storedCount: Int): Int =
        if (storedDay == todayKey) storedCount + 1 else 1
}
