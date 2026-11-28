package com.sorobit.shared.sobisohbet

// Sobi sekmesi sohbetinin (Android SobiChatFragment) sunucu verisi ve çözümü.
// Kaynak: app/src/main/java/com/example/app/ServerSobi.kt (Action, Reply, SessionInfo, SessionMessage,
// Balance, parseAction, sendGeneral, listSessions, loadSession). Sunucu: functions/sobi/callable.js
// (`sobiChat`), functions/sobi/sessions.js (`sobiSessions`), functions/sobi/wallet.js (`sobiBalance`).
//
// Uygulama Firebase'e bağlandığında iOS tarafı callable yanıtının `data` sözlüğünü bu nesnelerle çözer;
// sahte servis de aynı nesneleri döndürür.

/**
 * Sunucunun ekranda yapılmasını istediği iş (Android ServerSobi.Action). Sobi sekmesinde sohbete düğme
 * olarak düşer: test / kredi / Pro (sayı alanları 0), ders bölümü ([part]), abaküste göster / çöz.
 */
data class SobiSohbetEylemi(
    val kind: String,
    val base: Int,
    val op: String,
    val number: Int,
    val result: Int,
    /** "isaret": parlatılacak sütun (0 = birler); Sobi sekmesinde kullanılmaz. */
    val column: Int?,
    /** "ders": açılacak ders bölümü (1–6). */
    val part: Int?,
)

/** `sobiChat` yanıtı (Android ServerSobi.Reply). */
data class SobiSohbetYaniti(
    val sessionId: String,
    /** Çocuğa gösterilecek metin (denetimden geçmiş ya da yedek metin). */
    val text: String?,
    val actions: List<SobiSohbetEylemi>,
    val suggestions: List<String>,
    /** Bu sohbette çocuk mesaj sınırına geldi; sunucu modele hiç gitmedi. */
    val turnLimitReached: Boolean,
    /** Model şu an çağrılamadı; [text] yedek metin. */
    val unavailable: Boolean,
    /** Bugün kalan ücretsiz mesaj. */
    val remainingToday: Int?,
    /** Kalan Sobi kredisi. */
    val credits: Int?,
    /** Cevabın sunucudaki sohbet kaydında sırası; beğen / beğenme buna bağlanır. */
    val messageIndex: Int?,
)

/** Sohbet listesindeki satır (Android ServerSobi.SessionInfo; `sobiSessions` action "list"). */
data class SobiSohbetOturumu(val id: String, val title: String, val updatedAt: Long)

/** Yeniden açılan sohbetin satırı (Android ServerSobi.SessionMessage; `sobiSessions` action "get"). */
data class SobiSohbetKaydi(
    val fromChild: Boolean,
    val text: String,
    val index: Int,
    val rating: Int,
    val reported: Boolean,
    val buttons: List<SobiSohbetEylemi>,
)

/** Sobi bakiyesi (Android ServerSobi.Balance; `sobiBalance`). */
data class SobiSohbetBakiyesi(
    val plan: String,
    val freeLimit: Int,
    val freeLeft: Int,
    val credits: Int,
    val monthCount: Int,
    val monthCreditsUsed: Int,
    val extraTestKeys: Int,
)

/** Sunucu yanıtlarının çözümü (Android ServerSobi'nin ayrıştırma kısmı). Geçersiz alanlar atlanır. */
object SobiSohbetCozucu {

    private fun sayi(v: Any?): Int? = (v as? Number)?.toInt()

    /** Android ServerSobi.parseAction. */
    fun action(raw: Any?): SobiSohbetEylemi? {
        val m = raw as? Map<*, *> ?: return null
        val kind = m["tur"] as? String ?: return null
        val k = SobiSohbetKurallari
        if (kind == k.ACTION_TEST || kind == k.ACTION_CREDITS || kind == k.ACTION_PRO) {
            return SobiSohbetEylemi(kind, 0, "", 0, 0, null, null)
        }
        if (kind == k.ACTION_LESSON) {
            val part = sayi(m["bolum"])?.takeIf { it in 1..6 } ?: return null
            return SobiSohbetEylemi(kind, 0, "", 0, 0, null, part)
        }
        if (kind == k.ACTION_POINT) {
            val col = sayi(m["sutun"])?.takeIf { it in 0..4 } ?: return null
            return SobiSohbetEylemi(kind, 0, "", 0, 0, col, null)
        }
        val base = sayi(m["baslangic"]) ?: return null
        val op = m["islem"] as? String ?: return null
        val number = sayi(m["sayi"]) ?: return null
        val result = sayi(m["sonuc"]) ?: return null
        return SobiSohbetEylemi(kind, base, op, number, result, null, null)
    }

    /** `sobiChat` yanıtı; `sessionId` yoksa null (Android: "sobiChat geçersiz yanıt döndü" → hata). */
    fun reply(data: Map<String, Any?>?): SobiSohbetYaniti? {
        val d = data ?: return null
        val id = d["sessionId"] as? String
        if (id.isNullOrBlank()) return null
        return SobiSohbetYaniti(
            sessionId = id,
            text = d["reply"] as? String,
            actions = (d["actions"] as? List<*>).orEmpty().mapNotNull(::action),
            suggestions = (d["suggestions"] as? List<*>).orEmpty().filterIsInstance<String>(),
            turnLimitReached = d["turnLimitReached"] == true,
            unavailable = d["unavailable"] == true,
            remainingToday = sayi(d["remainingToday"]),
            credits = sayi(d["credits"]),
            messageIndex = sayi(d["messageIndex"]),
        )
    }

    /** `sobiSessions` {action: "list"} yanıtı. */
    fun sessions(data: Map<String, Any?>?): List<SobiSohbetOturumu> =
        (data?.get("sessions") as? List<*>).orEmpty().mapNotNull { raw ->
            val m = raw as? Map<*, *> ?: return@mapNotNull null
            val id = m["id"] as? String ?: return@mapNotNull null
            SobiSohbetOturumu(id, m["title"] as? String ?: "", (m["updatedAt"] as? Number)?.toLong() ?: 0L)
        }

    /** `sobiSessions` {action: "get"} yanıtı. */
    fun messages(data: Map<String, Any?>?): List<SobiSohbetKaydi> =
        (data?.get("messages") as? List<*>).orEmpty().mapNotNull { raw ->
            val m = raw as? Map<*, *> ?: return@mapNotNull null
            SobiSohbetKaydi(
                fromChild = m["from"] != "sobi",
                text = m["text"] as? String ?: "",
                index = sayi(m["index"]) ?: return@mapNotNull null,
                rating = sayi(m["rating"]) ?: 0,
                reported = m["reported"] == true,
                buttons = (m["buttons"] as? List<*>).orEmpty().mapNotNull(::action),
            )
        }

    /** `sobiBalance` yanıtı (Android ServerSobi.balance). */
    fun balance(data: Map<String, Any?>?): SobiSohbetBakiyesi {
        fun n(k: String) = sayi(data?.get(k)) ?: 0
        return SobiSohbetBakiyesi(
            data?.get("plan") as? String ?: "Free", n("freeLimit"), n("freeLeft"), n("credits"),
            n("monthCount"), n("monthCreditsUsed"), n("extraTestKeys"),
        )
    }

    /**
     * Genel sohbet isteği (Android ServerSobi.sendGeneral + call): `message`, `mode: "genel"`, varsa
     * `sessionId` ve `suggestion`, uygulamanın dili `lang`.
     */
    fun generalPayload(sessionId: String?, message: String, suggestion: String?, lang: String): Map<String, Any> {
        val p = LinkedHashMap<String, Any>()
        p["message"] = message
        p["mode"] = "genel"
        if (!sessionId.isNullOrBlank()) p["sessionId"] = sessionId
        if (suggestion != null) p["suggestion"] = suggestion
        p["lang"] = lang
        return p
    }
}
