package com.sorobit.shared.sobisohbet

// Sobi ekonomisinin ve genel sohbet kaydının SUNUCU kuralları; iOS'taki sahte sohbet servisi
// (SahteSobiSohbetServisi) sunucuyu bunlarla taklit eder. Gerçek uygulamada bu kararları sunucu verir.
// Kaynaklar: functions/sobi/wallet.js (FREE_DAILY, freeLimitOf, chargeMessage, canSend),
// functions/sobi/callable.js (MAX_TURNS, titleOf, TITLE_MAX, EMPTY_TITLE),
// functions/sobi/sessions.js (MAX_LIST, MAX_GENERAL), functions/sobi/chat.js (creditsText).

/** Bir model mesajının nasıl ödendiği (wallet.chargeMessage paidWith). */
enum class SobiOdeme { FREE, CREDIT, UNPAID }

object SobiCuzdanKurallari {
    /** Bir sohbette en fazla çocuk mesajı; sonra sobi_turn_limit. */
    const val MAX_TURNS = 20
    /** Listede en çok gösterilen sohbet. */
    const val MAX_LIST = 50
    /** Saklanan en çok genel sohbet (yenisi açılınca en eskiler silinir). */
    const val MAX_GENERAL = 20
    /** Başlığın en çok uzunluğu. */
    const val TITLE_MAX = 40

    /** Plana göre günlük ücretsiz mesaj: Free 2, Lite 5, Pro 20, Premium 20 (bilinmeyen plan Free). */
    fun freeLimitOf(plan: String): Int = when (plan) {
        "Lite" -> 5
        "Pro", "Premium" -> 20
        else -> 2
    }

    /** Bugün kalan ücretsiz hak. */
    fun freeLeft(plan: String, usedToday: Int): Int = maxOf(0, freeLimitOf(plan) - usedToday)

    fun canSend(freeLeft: Int, credits: Int): Boolean = freeLeft > 0 || credits > 0

    /** Önce günlük hak, sonra kredi; ikisi de yoksa UNPAID. */
    fun charge(freeLeft: Int, credits: Int): SobiOdeme = when {
        freeLeft > 0 -> SobiOdeme.FREE
        credits > 0 -> SobiOdeme.CREDIT
        else -> SobiOdeme.UNPAID
    }

    /** Listedeki başlık: çocuğun ilk mesajından, 40 harfte kelime sınırından kesilmiş (callable.titleOf). */
    fun titleOf(text: String, lang: String): String {
        val t = text.trim()
        if (t.length <= TITLE_MAX) return if (t.isEmpty()) emptyTitle(lang) else t
        val cut = t.substring(0, TITLE_MAX)
        val space = cut.lastIndexOf(' ')
        return (if (space > 20) cut.substring(0, space) else cut).trim() + "…"
    }

    private fun emptyTitle(lang: String): String = when (lang) {
        "en" -> "Chat"
        "id" -> "Obrolan"
        "ar" -> "محادثة"
        else -> "Sohbet"
    }

    /** "Krediler nasıl çalışır?" balonunun hazır cevabı (chat.creditsText); Türkçe ve İngilizce. */
    fun creditsText(lang: String): String {
        val free = freeLimitOf("Free")
        val lite = freeLimitOf("Lite")
        val pro = freeLimitOf("Pro")
        if (lang == "en") {
            return "You get free messages every day: $free on the Free plan, $lite on Lite and $pro on Pro. " +
                "When they run out, each message costs 1 Sobi credit. Every new example you solve with me on the abacus also counts as 1 message. " +
                "Credits come from the shop and never expire; your mom or dad approves the purchase. " +
                "Ready-made answers and messages I couldn't answer don't cost anything."
        }
        return "Her gün ücretsiz mesaj hakkın var: Free planda $free, Lite'ta $lite, Pro'da $pro. " +
            "Hakkın bitince her mesaj 1 Sobi kredisi harcar. Benimle abaküste çözdüğün her yeni örnek de 1 mesaj sayılır. " +
            "Krediler mağazadan alınır, süresizdir; satın almayı annen ya da baban onaylar. " +
            "Hazır cevaplar ve benim cevap veremediğim mesajlar hiçbir şey harcamaz."
    }
}
