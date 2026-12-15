package com.example.app

/**
 * Mağaza hunisinin (shop_opened → rewarded_ad_tap → shop_closed) saf kuralları ve değerleri.
 *
 * ## Neden gerekli
 * Can bitince (`energy_blocked`) çocuk doğrudan mağazaya gönderiliyor ama sonrasında ne olduğu
 * görünmüyordu: reklam mı izledi, reklam hazır değil mi dedi, anahtar mı harcadı, bir şey mi
 * aldı, yoksa eli boş mu çıktı. Bu nesne o soruların cevabını taşıyan değerleri ve tek bir
 * mağaza ziyaretini tek bir sonuca indirgeme kuralını tutuyor.
 *
 * Android'e bağımlı değil; birim testi [ShopFunnelTest].
 *
 * ## GA4 boyutları
 * Olay kapsamlı boyut kotası dolmak üzere (46/50); bu yüzden yeni parametre adı YOK. Giriş
 * kaynağı `trigger`, sonuç `outcome`, süre kovası `dwell_bucket`, reklam düğmesinin yeri
 * `source` parametresinde gidiyor — hepsi zaten kayıtlı.
 */
object ShopFunnel {

    // ── Mağazanın giriş kaynağı (`trigger`) ───────────────────────────────
    /** Ders ya da kupa başlatılmak istendi, can 0: mağaza kendiliğinden açıldı (`energy_blocked` sonrası). */
    const val ENTRY_ENERGY_EMPTY = "energy_empty"
    /** Üst bardaki can/altın/anahtar göstergesine dokunuldu. */
    const val ENTRY_TOP_BAR = "top_bar"
    /** Kupa yolu panelindeki can göstergesine dokunuldu (can bitmeden, isteyerek). */
    const val ENTRY_CUP_ENERGY = "cup_energy"
    /** Ders kilidini anahtarla açmaya çalıştı, anahtarı yetmedi. */
    const val ENTRY_NO_KEYS = "no_keys"
    /** Seri ekranındaki "Seri dondurma: Yok" satırı. */
    const val ENTRY_STREAK = "streak"
    /** Sobi kredisi bitti / "Kredi al" / üst bardaki kredi göstergesi. */
    const val ENTRY_SOBI_CREDITS = "sobi_credits"
    /** Pro istendi ama deneme teklifine uygun değil; Pro kartı mağazada. */
    const val ENTRY_PRO = "pro"
    /** Öğretmene soru tanıtımındaki "Kredi al". */
    const val ENTRY_ASK_QUESTION = "ask_question"
    /** Abaküs özelleştirme ekranındaki bakiye. */
    const val ENTRY_CUSTOMIZATION = "customization"
    /** Kaynağı bildirmeyen eski/yeni bir çağrı yeri; tabloda görünür ki bağlanmayı unutan fark edilsin. */
    const val ENTRY_OTHER = "other"

    // ── Ziyaretin sonucu (`shop_closed` → `outcome`) ──────────────────────
    /** Play'den gerçek parayla bir ürün alındı (sunucu onayladı). */
    const val OUTCOME_PURCHASE = "purchase"
    /** Ödüllü reklamla can alındı (sunucu SSV ile onayladı). */
    const val OUTCOME_AD_REFILL = "ad_refill"
    /** Anahtarla can alındı. */
    const val OUTCOME_KEY_REFILL = "key_refill"
    /** Ödüllü reklamla ücretsiz sandık açıldı. */
    const val OUTCOME_AD_CHEST = "ad_chest"
    /** Altınla seri dondurma alındı. */
    const val OUTCOME_STREAK_FREEZE = "streak_freeze"
    /** Pro kartına dokunuldu (abonelik alındıysa `purchase` olayı pro_entry_point=shop ile ayrıca gelir). */
    const val OUTCOME_PRO_TAP = "pro_tap"
    /** Hiçbir şey yapmadan kapattı. Can duvarından gelende bu, "beklemeyi seçti" demek. */
    const val OUTCOME_NONE = "none"

    // ── Ödüllü reklam düğmesinin yeri (`rewarded_ad_tap` → `source`) ────────
    const val AD_PLACEMENT_ENERGY = "energy"
    const val AD_PLACEMENT_CHEST = "chest"

    /**
     * Bir ziyarette birden çok şey olabilir (önce reklam, sonra anahtar). Olay tek sonuç
     * taşıyor; en "değerli" olan kalıyor ki huni payları toplamı %100 olsun. Sıra: gerçek para >
     * reklamla can > anahtarla can > diğer eylemler > hiçbir şey. Eşit ağırlıkta ilk olan kalır.
     */
    fun mergeOutcome(current: String, new: String): String =
        if (priority(new) > priority(current)) new else current

    private fun priority(outcome: String): Int = when (outcome) {
        OUTCOME_PURCHASE -> 4
        OUTCOME_AD_REFILL -> 3
        OUTCOME_KEY_REFILL -> 2
        OUTCOME_AD_CHEST, OUTCOME_STREAK_FREEZE, OUTCOME_PRO_TAP -> 1
        else -> 0
    }

    /**
     * Mağazada kalma süresinin kovası. AdSkip panelinin kovaları (0-2…10+) burada işe yaramıyor:
     * reklam izlemek tek başına 15-30 sn sürüyor, yani mağaza ziyaretlerinin çoğu "10+" olurdu.
     * `0-5` kovası "içeriğe bakmadan kapattı" demek.
     */
    fun dwellBucket(dwellMs: Long): String = when {
        dwellMs < 5_000L -> "0-5"
        dwellMs < 15_000L -> "5-15"
        dwellMs < 60_000L -> "15-60"
        else -> "60+"
    }
}
