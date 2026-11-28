package com.sorobit.shared.sobisohbet

import com.sorobit.shared.sobianaliz.SobiAnalizAdimlari

// Sobi sekmesi sohbetinin ekran kuralları (metin anahtarı seçimi, düğmeler, akarak yazma, arama).
// Kaynaklar: app/src/main/java/com/example/app/SobiChatFragment.kt (setupStarters, buttonLabel, partName,
// operationNumbers, typingTick, applyFilter, send/onFailure), SobiBalanceBar.kt (show),
// SobiProTrialFragment.kt (titleText). Metinler Android strings.xml anahtarı olarak döner; dile
// çevirmek platformun işi.

/** Başlangıç balonu (boş sohbet): metin anahtarı ve sunucuya giden öneri anahtarı. */
data class SobiBaslangicBalonu(val labelKey: String, val suggestion: String?)

/** Bakiye satırı: metin anahtarı, biçim argümanları ve "ikisi de bitti" (mavi, dokununca kredi al). */
data class SobiBakiyeSatiri(val key: String, val args: List<Int>, val empty: Boolean)

/**
 * Sohbet düğmesinin etiketi: [key] biçim anahtarı; [argKey] varsa önce çevrilip argüman olur (ders adı),
 * [argText] varsa olduğu gibi argüman olur (işlem metni "8 + 6"). İkisi de yoksa argümansız.
 */
data class SobiDugmeEtiketi(val key: String, val argKey: String?, val argText: String?)

/** Biçimli metin isteği (anahtar + tamsayı argümanlar). */
data class SobiMetinIstegi(val key: String, val args: List<Int>)

/** Gönderim hatasının türü (Android ServerSobi.isDailyLimit / isRestricted; gerisi ağ hatası). */
enum class SobiSohbetHatasi {
    /** `resource-exhausted`: günlük ücretsiz hak da kredi de bitti. */
    DAILY_LIMIT,
    /** `permission-denied`: hesap kısıtlı. */
    RESTRICTED,
    /** Diğer her şey (bağlantı, geçersiz yanıt). */
    NETWORK,
}

object SobiSohbetKurallari {
    const val ACTION_SHOW = "goster"
    const val ACTION_PRACTICE = "alistirma"
    const val ACTION_POINT = "isaret"
    const val ACTION_TEST = "test"
    const val ACTION_CREDITS = "kredi"
    const val ACTION_PRO = "pro"
    const val ACTION_LESSON = "ders"
    /** "Krediler nasıl çalışır?" balonu: sunucu modelsiz, ücretsiz cevaplıyor. */
    const val KEY_CREDITS = "krediler"

    /** Yazma kutusunun en çok harf sayısı (sobi_chat_main.xml maxLength). */
    const val MAX_INPUT_LENGTH = 300
    /** Akarak yazmanın adım aralığı (ms). */
    const val TYPING_TICK_MS = 30L
    /** Yazının bölündüğü adım sayısı: her cevap ~1 saniyede açılır. */
    const val TYPING_STEPS = 40

    /** Sohbete düğme olarak düşen işler (Android SobiChatFragment.BUTTON_KINDS). */
    val BUTTON_KINDS: Set<String> = setOf(
        ACTION_TEST, ACTION_CREDITS, ACTION_PRO, ACTION_SHOW, ACTION_PRACTICE, ACTION_LESSON,
    )

    fun isButtonKind(kind: String): Boolean = kind in BUTTON_KINDS

    fun buttonsOf(actions: List<SobiSohbetEylemi>): List<SobiSohbetEylemi> = actions.filter { isButtonKind(it.kind) }

    /** Boş sohbetin başlangıç balonları, sırayla (Android setupStarters). */
    val starters: List<SobiBaslangicBalonu> = listOf(
        SobiBaslangicBalonu("sobi_tab_starter_today", null),
        SobiBaslangicBalonu("sobi_tab_starter_ten", null),
        SobiBaslangicBalonu("sobi_tab_starter_test", null),
        SobiBaslangicBalonu("sobi_tab_starter_credits", KEY_CREDITS),
    )

    /** Akarak yazmanın bir adımı: görünen harf sayısı (Android typingTick). */
    fun nextTypedChars(length: Int, typed: Int): Int = minOf(length, typed + maxOf(2, length / TYPING_STEPS))

    /** Android SobiBalanceBar.show: hangi metin, hangi argümanlarla. */
    fun balanceLine(freeLeft: Int, credits: Int): SobiBakiyeSatiri {
        val empty = freeLeft <= 0 && credits <= 0
        return when {
            empty -> SobiBakiyeSatiri("sobi_balance_empty", emptyList(), true)
            freeLeft > 0 && credits > 0 -> SobiBakiyeSatiri("sobi_balance_free_credits", listOf(freeLeft, credits), false)
            freeLeft > 0 -> SobiBakiyeSatiri("sobi_balance_free", listOf(freeLeft), false)
            else -> SobiBakiyeSatiri("sobi_balance_credits", listOf(credits), false)
        }
    }

    /** Bakiye satırının altındaki Pro denemesi bağlantısı yalnızca hak ve kredi bitince ve deneme sunulabiliyorsa. */
    fun showsTrialLink(freeLeft: Int, credits: Int, trialOffered: Boolean): Boolean =
        freeLeft <= 0 && credits <= 0 && trialOffered

    /** Android SobiProTrialFragment.titleText (bağlantıda sonuna " ›" eklenir). */
    fun trialTitle(trialDays: Int?): SobiMetinIstegi = when {
        trialDays == null -> SobiMetinIstegi("sobi_trial_title_no_trial", emptyList())
        trialDays % 7 == 0 -> SobiMetinIstegi("sobi_trial_title_weeks", listOf(trialDays / 7))
        else -> SobiMetinIstegi("sobi_trial_title_days", listOf(trialDays))
    }

    /** Gönderim hatasında Sobi'nin balonuna yazılan metin (Android send → onFailure). */
    fun errorKey(error: SobiSohbetHatasi, trialOffered: Boolean): String = when (error) {
        SobiSohbetHatasi.DAILY_LIMIT -> if (trialOffered) "sobi_error_daily_limit_trial" else "sobi_error_daily_limit"
        SobiSohbetHatasi.RESTRICTED -> "sobi_error_restricted"
        SobiSohbetHatasi.NETWORK -> "sobi_error_network"
    }

    /** Ana ekrandaki bölüm kartının adı (Android partName; PartCardAdapter ile aynı). */
    fun partNameKey(part: Int?): String? = when (part) {
        1 -> "ui_abakusun_temeli_ve_toplama"
        2 -> "ui_abakuste_cikarma"
        3 -> "ui_abakuste_carpma"
        4 -> "ui_korleme_toplama"
        5 -> "ui_korleme_cikarma"
        6 -> "ui_korleme_carpma"
        else -> null
    }

    /** "8 + 6" → [8, 6]; başlangıç 0 ise yalnızca eklenen sayı (abaküs boş başlıyor). Analize uygun değilse null. */
    fun operationNumbers(a: SobiSohbetEylemi): List<Int>? {
        val second = if (a.op == "sub") -a.number else a.number
        val nums = if (a.base == 0) listOf(second) else listOf(a.base, second)
        return nums.takeIf { SobiAnalizAdimlari.canReview(it) }
    }

    /** Düğmenin etiketi; gösterilemeyen düğmede null (Android buttonLabel). */
    fun buttonLabel(a: SobiSohbetEylemi): SobiDugmeEtiketi? = when (a.kind) {
        ACTION_TEST -> SobiDugmeEtiketi("sobi_tab_button_test", null, null)
        ACTION_CREDITS -> SobiDugmeEtiketi("sobi_tab_button_credits", null, null)
        ACTION_PRO -> SobiDugmeEtiketi("sobi_tab_button_pro", null, null)
        ACTION_LESSON -> partNameKey(a.part)?.let { SobiDugmeEtiketi("sobi_tab_button_lesson", it, null) }
        ACTION_SHOW -> operationNumbers(a)?.let {
            SobiDugmeEtiketi("sobi_tab_button_show", null, SobiAnalizAdimlari.questionText(it))
        }
        ACTION_PRACTICE -> operationNumbers(a)?.let {
            SobiDugmeEtiketi("sobi_tab_button_practice", null, SobiAnalizAdimlari.questionText(it))
        }
        else -> null
    }

    /**
     * Arama için küçük harfe çevirme (Android: `lowercase(Locale.getDefault())`). Türkçede "I" → "ı",
     * "İ" → "i" (Türkçe yerel ayarın davranışı); diğer dillerde düz küçük harf.
     */
    fun fold(text: String, turkish: Boolean): String {
        if (!turkish) return text.lowercase()
        val sb = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                'I' -> sb.append('ı')
                'İ' -> sb.append('i')
                else -> sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }

    /** Sohbet listesinin başlık araması (Android applyFilter). */
    fun filterSessions(list: List<SobiSohbetOturumu>, query: String, turkish: Boolean): List<SobiSohbetOturumu> {
        val q = fold(query.trim(), turkish)
        if (q.isEmpty()) return list
        return list.filter { fold(it.title, turkish).contains(q) }
    }
}
