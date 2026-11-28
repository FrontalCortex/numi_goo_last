// Kaynak: app/src/main/java/com/example/app/TutorialStepAnalytics.kt (tamamı),
// TutorialSurveyPolicy.kt (tamamı), AnalyticsLogger.kt (öğretici ve anket olayları:
// logTutorialStarted, logTutorialStepReached, logTutorialStepAnswer, logTutorialStuckReason,
// logSurveyChoice, logSurveyText, logSurveySkip, sanitize), TutorialFragment.kt
// (buildStepAnalyticsInfo, answerStepKind, describeSelectedOptions) ve
// TutorialQuestionPanelFragment.kt (CHOICE_*).
//
// Android'den bilinçli farklar:
//  - SharedPreferences yerine [OyunKeyValueStore] (iOS: UserDefaults). Anahtar önekleri aynı.
//  - Firebase Analytics çağrısı yok: olay [OgreticiOlcumOlayi] olarak kurulur, gönderimi Swift'teki
//    ölçüm servisi yapar (Firebase bağlanınca `Analytics.logEvent(ad, parameters:)`).
//  - `recordAttempt`'in `null` dönüşü burada [OgreticiOlcumSabit.OLCULMEZ] (0): Swift'e kutulu Int
//    yerine düz sayı gitsin.
//  - Hatalı adım kimliği Android debug derlemesinde çökertir; burada her zaman yedek anahtara düşer
//    (kimlik biçimi zaten OgreticiOynaticiTest'te denetleniyor) ve sorun [OgreticiAdimOlcumBilgisi.kimlikSorunu]
//    ile bildirilir.
package com.sorobit.shared.ogretici

import com.sorobit.shared.ders.GlobalLessonData
import com.sorobit.shared.ders.LessonItem
import com.sorobit.shared.oyun.OyunKeyValueStore

/** Sabitler. Swift: `OgreticiOlcumSabit.shared.STEP_KIND_ABACUS`. */
object OgreticiOlcumSabit {
    /** AnalyticsLogger.STEP_KIND_ABACUS: abaküse sayı yazıp "Kontrol Et". */
    const val STEP_KIND_ABACUS = "abacus"
    /** AnalyticsLogger.STEP_KIND_OPTIONS: çoktan seçmeli. */
    const val STEP_KIND_OPTIONS = "options"

    /** "Ne zorladı?" cevapları (AnalyticsLogger.STUCK_REASON_*). */
    const val STUCK_REASON_UNCLEAR = "unclear"
    const val STUCK_REASON_RULE = "rule"
    const val STUCK_REASON_MISTAP = "mistap"

    /** AnalyticsLogger.SURVEY_TUTORIAL_QUICK: öğretici sonu kısa anketi. */
    const val SURVEY_TUTORIAL_QUICK = "tutorial_quick"

    /** TutorialQuestionPanelFragment: 1 anlamadım, 2 biraz, 3 anladım. */
    const val CHOICE_NO = 1
    const val CHOICE_SOME = 2
    const val CHOICE_YES = 3

    /** TutorialSurveyPolicy.STUCK_MIN_ATTEMPT: bu denemede (ya da sonra) doğru gelirse "ne zorladı?". */
    const val STUCK_MIN_ATTEMPT = 3

    /** AnalyticsLogger.PARAM_VALUE_MAX: GA4 metin parametresi üst sınırı. */
    const val PARAM_VALUE_MAX = 100

    /** [OgreticiAdimDefteri.denemeYaz] "bu cevabı ölçme" dönüşü (Android `null`). */
    const val OLCULMEZ = 0
}

/**
 * Gönderilecek tek ölçüm olayı (Firebase Analytics `logEvent(ad) { param(...) }`). Parametreler
 * Android'deki sırayla. [sayilar]: Android'in `param(x, Long)` ile gönderdikleri (yalnızca `attempt_no`).
 */
class OgreticiOlcumOlayi(
    val ad: String,
    val metinler: Map<String, String>,
    val sayilar: Map<String, Long>,
)

/** Olay kurucuları (AnalyticsLogger'daki adlar ve parametreler birebir). */
object OgreticiOlcumOlaylari {
    private const val EV_TUTORIAL_STARTED = "tutorial_started"
    private const val EV_TUTORIAL_STEP_REACHED = "tutorial_step_reached"
    private const val EV_TUTORIAL_STEP_ANSWER = "tutorial_step_answer"
    private const val EV_TUTORIAL_STUCK_REASON = "tutorial_stuck_reason"
    private const val EV_SURVEY_CHOICE = "lesson_survey_choice"
    private const val EV_SURVEY_TEXT = "lesson_survey_text"
    private const val EV_SURVEY_SKIP = "lesson_survey_skip"

    private const val P_TUTORIAL_NO = "tutorial_no"
    private const val P_STEP_KEY = "step_key"
    private const val P_STEP_TITLE = "step_title"
    private const val P_STEP_KIND = "step_kind"
    private const val P_QUESTION_TEXT = "question_text"
    private const val P_ATTEMPT_NO = "attempt_no"
    private const val P_ATTEMPT_BUCKET = "attempt_bucket"
    private const val P_IS_CORRECT = "is_correct"
    private const val P_WRONG_ANSWER = "wrong_answer"
    private const val P_FIRST_TIME = "first_time"
    private const val P_LESSON_ID = "lesson_id"
    private const val P_PART_ID = "part_id"
    private const val P_SURVEY_TYPE = "survey_type"
    private const val P_QUESTION_NO = "question_no"
    private const val P_CHOICE = "choice"

    private fun temiz(deger: String): String = OgreticiOlcumKurallari.temizle(deger)

    /** logTutorialStarted: öğretici açıldı (ilk adım gösterilmeden önce). */
    fun ogreticiBasladi(numara: Int, dersKimligi: String?, ilkKez: Boolean): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_TUTORIAL_NO] = numara.toString()
        m[P_FIRST_TIME] = if (ilkKez) "true" else "false"
        if (!dersKimligi.isNullOrBlank()) m[P_LESSON_ID] = temiz(dersKimligi)
        return OgreticiOlcumOlayi(EV_TUTORIAL_STARTED, m, emptyMap())
    }

    /** logTutorialStepReached: soru adımına bu cihazda ilk kez ulaşıldı. */
    fun adimaUlasildi(numara: Int, bilgi: OgreticiAdimOlcumBilgisi, dersKimligi: String?): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_TUTORIAL_NO] = numara.toString()
        m[P_STEP_KEY] = temiz(bilgi.anahtar)
        m[P_STEP_TITLE] = temiz(bilgi.baslik)
        m[P_STEP_KIND] = temiz(bilgi.tur)
        if (!dersKimligi.isNullOrBlank()) m[P_LESSON_ID] = temiz(dersKimligi)
        return OgreticiOlcumOlayi(EV_TUTORIAL_STEP_REACHED, m, emptyMap())
    }

    /**
     * logTutorialStepAnswer: soru adımında bir cevap. [verilenCevap] yalnızca yanlışta gönderilir.
     */
    fun cevapVerildi(
        numara: Int,
        bilgi: OgreticiAdimOlcumBilgisi,
        dersKimligi: String?,
        deneme: Int,
        dogru: Boolean,
        verilenCevap: String?,
    ): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_TUTORIAL_NO] = numara.toString()
        m[P_STEP_KEY] = temiz(bilgi.anahtar)
        m[P_STEP_TITLE] = temiz(bilgi.baslik)
        m[P_STEP_KIND] = temiz(bilgi.tur)
        m[P_ATTEMPT_BUCKET] = OgreticiOlcumKurallari.kova(deneme)
        m[P_IS_CORRECT] = if (dogru) "true" else "false"
        val soru = bilgi.soru
        if (!soru.isNullOrBlank()) m[P_QUESTION_TEXT] = temiz(soru)
        if (!dersKimligi.isNullOrBlank()) m[P_LESSON_ID] = temiz(dersKimligi)
        if (!dogru && !verilenCevap.isNullOrBlank()) m[P_WRONG_ANSWER] = temiz(verilenCevap)
        val s = LinkedHashMap<String, Long>()
        s[P_ATTEMPT_NO] = deneme.toLong()
        return OgreticiOlcumOlayi(EV_TUTORIAL_STEP_ANSWER, m, s)
    }

    /** logTutorialStuckReason: doğru panelindeki "ne zorladı?" cevabı. */
    fun zorlanmaNedeni(numara: Int, adimAnahtari: String, dersKimligi: String?, deneme: Int, neden: String): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_TUTORIAL_NO] = numara.toString()
        m[P_STEP_KEY] = temiz(adimAnahtari)
        if (!dersKimligi.isNullOrBlank()) m[P_LESSON_ID] = temiz(dersKimligi)
        m[P_ATTEMPT_BUCKET] = OgreticiOlcumKurallari.kova(deneme)
        m[P_CHOICE] = temiz(neden)
        return OgreticiOlcumOlayi(EV_TUTORIAL_STUCK_REASON, m, emptyMap())
    }

    /** logSurveyChoice (unitTitle'sız; öğretici anketi göndermez). */
    fun anketSecimi(anketTuru: String, partId: Int, dersKimligi: String, soruNo: Int, secim: Int): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_SURVEY_TYPE] = temiz(anketTuru)
        m[P_PART_ID] = partId.toString()
        m[P_LESSON_ID] = temiz(dersKimligi)
        m[P_QUESTION_NO] = soruNo.toString()
        m[P_CHOICE] = secim.toString()
        return OgreticiOlcumOlayi(EV_SURVEY_CHOICE, m, emptyMap())
    }

    /** logSurveyText: metin yazıldı (metnin kendisi gönderilmez). */
    fun anketMetni(anketTuru: String, partId: Int, dersKimligi: String, soruNo: Int): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_SURVEY_TYPE] = temiz(anketTuru)
        m[P_PART_ID] = partId.toString()
        m[P_LESSON_ID] = temiz(dersKimligi)
        m[P_QUESTION_NO] = soruNo.toString()
        return OgreticiOlcumOlayi(EV_SURVEY_TEXT, m, emptyMap())
    }

    /** logSurveySkip: hiçbir şey seçilmeden Atla / geri. */
    fun anketAtlandi(anketTuru: String, partId: Int, dersKimligi: String): OgreticiOlcumOlayi {
        val m = LinkedHashMap<String, String>()
        m[P_SURVEY_TYPE] = temiz(anketTuru)
        m[P_PART_ID] = partId.toString()
        m[P_LESSON_ID] = temiz(dersKimligi)
        return OgreticiOlcumOlayi(EV_SURVEY_SKIP, m, emptyMap())
    }
}

/**
 * Bir soru adımının ölçüm kimliği (TutorialFragment.StepAnalyticsInfo). [sira] adımın dizideki yeri,
 * [baslik] adım metni (çözülmüş), [tur] [OgreticiOlcumSabit.STEP_KIND_ABACUS] ya da `_OPTIONS`.
 * [kimlikSorunu] doluysa adımın `id`'si eksik/hatalı, [anahtar] yedek anahtardır.
 */
class OgreticiAdimOlcumBilgisi(
    val sira: Int,
    val anahtar: String,
    val baslik: String,
    val tur: String,
    val soru: String?,
    val kimlikSorunu: String?,
)

/** Saf kurallar. */
object OgreticiOlcumKurallari {
    private const val SLUG_MAX = 40

    private val TURKCE_INDIRGEME = mapOf(
        'ı' to 'i', 'İ' to 'I', 'ş' to 's', 'Ş' to 'S', 'ğ' to 'g', 'Ğ' to 'G',
        'ü' to 'u', 'Ü' to 'U', 'ö' to 'o', 'Ö' to 'O', 'ç' to 'c', 'Ç' to 'C',
        'â' to 'a', 'Â' to 'A', 'î' to 'i', 'Î' to 'I', 'û' to 'u', 'Û' to 'U',
    )

    /** AnalyticsLogger.sanitize: boşluklar teke iner, kırpılır, 100 karakterde kesilir. */
    fun temizle(deger: String): String =
        deger.replace(Regex("\\s+"), " ").trim().take(OgreticiOlcumSabit.PARAM_VALUE_MAX)

    /** TutorialStepAnalytics.bucketOf: "1", "2", "3", "4", "5+". */
    fun kova(deneme: Int): String = when {
        deneme <= 1 -> "1"
        deneme >= 5 -> "5+"
        else -> deneme.toString()
    }

    /** TutorialStepAnalytics.legacyStepKey: "t{no}_{sıra}_{slug}". */
    fun eskiAdimAnahtari(numara: Int, tekrar: Int, baslik: String): String {
        val s = slug(baslik).ifEmpty { "adim" }
        return "t${numara}_${tekrar}_$s"
    }

    private fun slug(baslik: String): String {
        val indirgenmis = StringBuilder(baslik.length)
        for (ch in baslik) indirgenmis.append(TURKCE_INDIRGEME[ch] ?: ch)
        val kucuk = indirgenmis.toString().lowercase()
        val cikti = StringBuilder(kucuk.length)
        for (ch in kucuk) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> cikti.append(ch)
                cikti.isNotEmpty() && cikti.last() != '_' -> cikti.append('_')
            }
        }
        return cikti.toString().trim('_').take(SLUG_MAX).trim('_')
    }

    /** TutorialSurveyPolicy.shouldAskStuck; [deneme] 0 = ölçülmedi (Android null). */
    fun zorladiSorulsunMu(deneme: Int): Boolean = deneme > 0 && deneme >= OgreticiOlcumSabit.STUCK_MIN_ATTEMPT

    /** TutorialSurveyPolicy.isUnitOpener: [stableId] bir başlıktan sonraki ilk ders mi. */
    fun uniteBasiMi(ogeler: List<LessonItem>, stableId: String): Boolean {
        var ilkDersBekleniyor = true
        for (oge in ogeler) {
            when (oge.type) {
                LessonItem.TYPE_HEADER -> ilkDersBekleniyor = true
                LessonItem.TYPE_LESSON -> {
                    if (oge.stableId == stableId) return ilkDersBekleniyor
                    ilkDersBekleniyor = false
                }
            }
        }
        return false
    }

    /** TutorialFragment.describeSelectedOptions: "0,2 · Şık + Şık" (index önde; GA4 100'de keser). */
    fun secimMetni(secilenler: List<Int>, secenekler: List<String>): String {
        val sirali = secilenler.sorted()
        val indeksler = sirali.joinToString(",")
        val metinler = sirali.mapNotNull { secenekler.getOrNull(it) }.joinToString(" + ")
        return if (metinler.isBlank()) indeksler else "$indeksler · $metinler"
    }

    /** TutorialFragment.answerStepKind: cevap bekleyen adımın türü, beklemiyorsa null. */
    fun adimTuru(adim: OgreticiAdimi): String? = when {
        adim.abakusTiklanabilir -> OgreticiOlcumSabit.STEP_KIND_ABACUS
        adim.gecerliSecenekVar() -> OgreticiOlcumSabit.STEP_KIND_OPTIONS
        else -> null
    }

    /**
     * TutorialFragment.buildStepAnalyticsInfo: soru adımlarının ölçüm kimlikleri. [metinCoz] metin
     * anahtarını gösterilen metne çevirir (Swift: `Metin.al`); Android'de başlık adımın metnidir.
     */
    fun adimBilgileri(icerik: OgreticiIcerigi, metinCoz: (String) -> String): List<OgreticiAdimOlcumBilgisi> {
        val tekrarlar = HashMap<String, Int>()
        val gorulenler = HashSet<String>()
        val kalip = Regex("t${icerik.numara}_[a-z0-9_]+")
        val sonuc = ArrayList<OgreticiAdimOlcumBilgisi>()
        icerik.adimlar.forEachIndexed { sira, adim ->
            val tur = adimTuru(adim) ?: return@forEachIndexed
            val baslik = metinCoz(adim.metin)
            val tekrar = (tekrarlar[baslik] ?: 0) + 1
            tekrarlar[baslik] = tekrar
            val kimlik = adim.kimlik
            val sorun = when {
                kimlik == null -> "kimliği yok"
                !kalip.matches(kimlik) || kimlik.length > 40 ->
                    "kimlik biçimi hatalı: '$kimlik' (t${icerik.numara}_ ile başlamalı, a-z 0-9 _, en fazla 40)"
                !gorulenler.add(kimlik) -> "kimlik bu öğreticide iki kez kullanılmış: '$kimlik'"
                else -> null
            }
            val anahtar = if (sorun == null && kimlik != null) kimlik else eskiAdimAnahtari(icerik.numara, tekrar, baslik)
            sonuc.add(OgreticiAdimOlcumBilgisi(sira, anahtar, baslik, tur, adim.soru, sorun))
        }
        return sonuc
    }
}

/**
 * TutorialStepAnalytics'in cihaz defteri ("tutorial_step_analytics" SharedPreferences): ilk ulaşma,
 * ilk başlama ve ilk geçişin deneme sayısı. Gizlilik: yalnızca adım anahtarı ve sayı.
 */
class OgreticiAdimDefteri(private val depo: OyunKeyValueStore) {
    private companion object {
        const val ON_DENEME = "a:"
        const val ON_KAPANDI = "d:"
        const val ON_ULASILDI = "r:"
        const val ON_BASLADI = "s:"
    }

    /** markReachedOnce: ilk kezse true döner ve işaretler. */
    fun ilkKezUlasildi(adimAnahtari: String): Boolean {
        val k = ON_ULASILDI + adimAnahtari
        if (depo.getBoolean(k, false)) return false
        depo.putBoolean(k, true)
        return true
    }

    /** markStartedOnce: öğretici bu cihazda ilk kez başlıyorsa true döner ve işaretler. */
    fun ilkKezBasladi(numara: Int): Boolean {
        val k = "${ON_BASLADI}t$numara"
        if (depo.getBoolean(k, false)) return false
        depo.putBoolean(k, true)
        return true
    }

    /**
     * recordAttempt: cevabın deneme numarası (1'den), adım zaten ilk kez doğru geçildiyse
     * [OgreticiOlcumSabit.OLCULMEZ].
     */
    fun denemeYaz(adimAnahtari: String, dogru: Boolean): Int {
        if (depo.getBoolean(ON_KAPANDI + adimAnahtari, false)) return OgreticiOlcumSabit.OLCULMEZ
        val deneme = depo.getInt(ON_DENEME + adimAnahtari, 0) + 1
        depo.putInt(ON_DENEME + adimAnahtari, deneme)
        if (dogru) depo.putBoolean(ON_KAPANDI + adimAnahtari, true)
        return deneme
    }
}

/** TutorialSurveyPolicy'nin cihaz defteri ("tutorial_survey_policy"). */
class OgreticiAnketDefteri(private val depo: OyunKeyValueStore) {
    private companion object {
        const val ON_GOSTERILDI = "end_survey_shown_"
    }

    /**
     * takeEndSurveySlot: öğretici sonu anketi gösterilsin mi (ünite başı ve öğretici başına bir kez).
     * Gösterilecekse işaretler. Bölüm listesi haritanın varsayılan listesidir (createLessonItems).
     */
    fun sonAnketYeriAl(partId: Int, stableId: String): Boolean {
        if (stableId.isBlank()) return false
        val ogeler = try {
            GlobalLessonData.createLessonItems(partId)
        } catch (e: Throwable) {
            return false
        }
        return yerAl(ogeler, stableId)
    }

    /** [sonAnketYeriAl]'ın listeyi dışarıdan alan hâli (test). */
    fun yerAl(ogeler: List<LessonItem>, stableId: String): Boolean {
        if (stableId.isBlank()) return false
        if (!OgreticiOlcumKurallari.uniteBasiMi(ogeler, stableId)) return false
        val k = ON_GOSTERILDI + stableId
        if (depo.getBoolean(k, false)) return false
        depo.putBoolean(k, true)
        return true
    }
}
