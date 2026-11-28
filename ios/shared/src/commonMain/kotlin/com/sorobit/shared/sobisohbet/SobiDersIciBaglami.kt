package com.sorobit.shared.sobisohbet

import com.sorobit.shared.sobianaliz.SobiRuleStatEntry

// Sobi ekranındaki (abaküslü "Sobi ile analiz et" ve öğreticinin "Sobi'ye sor"u) yapay zekâ sohbetinin
// sunucuya giden bağlamı ve öneri balonları.
// Kaynaklar: app/src/main/java/com/example/app/SobiContext.kt (SobiContext.toPayload, SobiCurriculum),
// ServerSobi.kt (send: `message`, `context`, `sessionId?`, `suggestion?`, `lang`), SobiSuggestions.kt,
// functions/sobi/chat.js (sanitizeContext: sunucunun kabul ettiği alanlar ve sınırları).

/** Açılan örneğin sonucu (Android SobiContext.PracticeResult): [question] "146 + 9", [wrong] yanlış Kontrol Et. */
data class SobiOrnekSonucu(val question: String, val wrong: Int, val done: Boolean)

/**
 * Android SobiContext (ders içi sohbet; genel sohbette bağlam gönderilmez). Sunucu (chat.sanitizeContext)
 * metinleri kırpar (stepText 400, questionText 200, lessonTitle 80, recentSteps her biri 300), sayıları
 * 0..99999 aralığına, deneme sayısını 0..99'a sınırlar; bilinmeyen kural anahtarlarını atar.
 */
data class SobiDersIciBaglami(
    val stepId: String?,
    val stepText: String?,
    val questionText: String?,
    /** Adımın başında abaküste yazan değer (anlatım adımında null). */
    val base: Int?,
    /** Beklenen cevap; null ise anlatım adımı. */
    val target: Int?,
    val current: Int?,
    /** Bu adımda "Kontrol Et"e kaç kez basıldı. */
    val attempts: Int,
    /** Abaküsün bu adımdaki değerleri, sırayla (ilk kayıt adımın başı). */
    val valueLog: List<Int>,
    val lessonTitle: String?,
    /** Bu adımdan önceki adımların metni, eskiden yeniye. */
    val recentSteps: List<String>,
    /** Çocuğun o ana kadar öğrendiği kurallar ([SobiCurriculum]). */
    val taughtRules: List<String>,
    /** Öğretici numarası ve adım sırası (sunucu hazır açıklamayı bulsun); analizde null. */
    val tutorialNumber: Int?,
    val stepIndex: Int?,
    /** Sobi bu ekranda örnek açabilir (alistirma_ver); Sobi ekranında her zaman true. */
    val practice: Boolean,
    val practiceResults: List<SobiOrnekSonucu>,
    val ruleStats: List<SobiRuleStatEntry>,
) {
    /** Android SobiContext.toPayload: boş alanlar gönderilmez, örnek sonuçlarının son 5'i. */
    fun toPayload(): Map<String, Any> {
        val p = LinkedHashMap<String, Any>()
        stepId?.let { p["stepId"] = it }
        stepText?.takeIf { it.isNotBlank() }?.let { p["stepText"] = it }
        questionText?.takeIf { it.isNotBlank() }?.let { p["questionText"] = it }
        base?.let { p["base"] = it }
        target?.let { p["target"] = it }
        current?.let { p["current"] = it }
        p["attempts"] = attempts
        p["valueLog"] = valueLog
        p["practice"] = practice
        if (practiceResults.isNotEmpty()) {
            p["practiceResults"] = practiceResults.takeLast(5).map {
                mapOf("question" to it.question, "wrong" to it.wrong, "done" to it.done)
            }
        }
        if (ruleStats.isNotEmpty()) {
            p["ruleStats"] = ruleStats.map { mapOf("key" to it.key, "correct" to it.correct, "wrong" to it.wrong) }
        }
        lessonTitle?.takeIf { it.isNotBlank() }?.let { p["lessonTitle"] = it }
        if (recentSteps.isNotEmpty()) p["recentSteps"] = recentSteps
        if (taughtRules.isNotEmpty()) p["taughtRules"] = taughtRules
        tutorialNumber?.let { p["tutorialNumber"] = it }
        stepIndex?.let { p["stepIndex"] = it }
        return p
    }

    companion object {
        /**
         * Ders içi istek (Android ServerSobi.send + call): `message`, `context`, varsa `sessionId` ve
         * `suggestion`, uygulamanın dili `lang`. `mode` YOK (sunucu: `mode !== 'genel'` ders içi sohbet).
         */
        fun payload(sessionId: String?, message: String, suggestion: String?, context: SobiDersIciBaglami, lang: String): Map<String, Any> {
            val p = LinkedHashMap<String, Any>()
            p["message"] = message
            p["context"] = context.toPayload()
            if (!sessionId.isNullOrBlank()) p["sessionId"] = sessionId
            if (suggestion != null) p["suggestion"] = suggestion
            p["lang"] = lang
            return p
        }
    }
}

/**
 * Android SobiSuggestions + MistakeReviewDialog'un yerel anahtarları. Etiketler strings.xml anahtarı
 * olarak döner ([labelKey]); çevirmek platformun işi.
 */
object SobiDersIciOneriler {
    const val KEY_DONT_KNOW = "ne_yapacagim"
    const val KEY_WHY = "neden_boyle"
    const val KEY_SHOW = "bana_goster"
    const val KEY_SHOW_AGAIN = "bir_daha_goster"
    const val KEY_GOT_IT = "anladim"
    const val KEY_DIDNT_GET = "bunu_anlamadim"
    const val KEY_EXAMPLE = "ornek_ver"

    /** Yerel balon: Sobi'nin son cevabındaki gösterimi oynatır (sunucuya gitmez). */
    const val KEY_WATCH = "abakuste_izle"

    /** Yerel balon: Sobi'den sıradaki soruyu ister (Sobi'nin açtığı örneğin sonunda). */
    const val KEY_NEXT = "siradaki_soru"

    /** Adımda henüz soru sorulmadıysa. */
    val INITIAL: List<String> = listOf(KEY_WHY, KEY_DIDNT_GET)

    /** Balonun metin anahtarı; bilinmeyen anahtarda null (Android labelOf → continue). */
    fun labelKey(key: String): String? = when (key) {
        KEY_DONT_KNOW -> "sobi_suggest_dont_know"
        KEY_WHY -> "sobi_suggest_why"
        KEY_SHOW -> "sobi_suggest_show"
        KEY_SHOW_AGAIN -> "sobi_suggest_show_again"
        KEY_GOT_IT -> "sobi_suggest_got_it"
        KEY_DIDNT_GET -> "sobi_suggest_didnt_get"
        KEY_EXAMPLE -> "sobi_suggest_example"
        KEY_WATCH -> "sobi_suggest_show_again"
        KEY_NEXT -> "sobi_next_question"
        else -> null
    }

    /** Ücretsiz (gri) balon: yerelde oynayan gösterimler. Gerisi yapay zekâya gider (yeşil). */
    fun isFree(key: String): Boolean = key == KEY_WATCH || key == KEY_SHOW || key == KEY_SHOW_AGAIN
}
