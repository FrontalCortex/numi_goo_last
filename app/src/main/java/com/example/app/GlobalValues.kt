package com.example.app

import android.content.Context
import com.example.app.model.QuestionMessage
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlin.math.pow
import java.io.File

object GlobalValues {
    var lessonStep: Int = 1
    var mapFragmentStepIndex: Int = 1
    var stepIndex = 0
    var tutorialIsWorked = false
    /**
     * Kullanıcının öğretmen tarafından onaylanıp onaylanmadığını tutar.
     * True ise kullanıcının karşısına ders aralarında geçiş (interstitial) reklamı çıkarılmaz.
     */
    var isTeacherApproved: Boolean = false

    /**
     * Derse girilince true; haritaya dönüşte geçiş reklamı sorulur
     * ([MainActivity.checkAndShowInterstitialAdIfAllowed]).
     *
     * true'ya çekildiği an [onAdReturnArmed] çağrılıyor: geçiş reklamı artık açılışta herkese
     * değil, ders başlarken ve yalnızca gösterilebilecek kullanıcıya yükleniyor; ders sürerken
     * hazır olsun diye.
     */
    var shouldShowAdOnReturn = false
        set(value) {
            field = value
            if (value) onAdReturnArmed?.invoke()
        }

    /** [MainActivity] onCreate'te kurar, onDestroy'da kaldırır. */
    var onAdReturnArmed: (() -> Unit)? = null
    var lastInterstitialAdShownTime: Long = 0L
    var scrollPosition = 0  // Scroll pozisyonunu global olarak tutacak değişken
    /** Tutorial 1 akışındayken 1; login gösterildikten veya başka tutorial'a geçildikten sonra 0. */
    var currentTutorialNumber: Int = 0

    /** Bu açılışta (session) tutorial 1 claim'de login zaten gösterildi mi? Process yeniden başlayınca false olur. */
    fun randomNumberChangeToString(digitCount: Int): String {
        return randomUniqueNumberStrings(digitCount, 1).single()
    }

    /**
     * [digitCount] basamaklı aralıktan [count] adet sayı string'i üretir.
     * Havuz yeterliyse hepsi birbirinden farklı; [count] havuzdan büyükse önce tüm değerler
     * bir kez (karışık), kalanlar rastgele (tekrarlı olabilir).
     */
    fun randomUniqueNumberStrings(digitCount: Int, count: Int): List<String> {
        if (count <= 0) return emptyList()
        val min = digitRangeMin(digitCount)
        val max = digitRangeMax(digitCount)
        val pool = (min..max).toMutableList()
        if (count <= pool.size) {
            pool.shuffle()
            return pool.take(count).map { it.toString() }
        }
        pool.shuffle()
        val result = pool.map { it.toString() }.toMutableList()
        while (result.size < count) {
            result.add((min..max).random().toString())
        }
        result.shuffle()
        return result
    }

    private fun digitRangeMin(digitCount: Int): Int =
        10.0.pow((digitCount - 1).coerceAtLeast(0)).toInt()

    private fun digitRangeMax(digitCount: Int): Int =
        10.0.pow(digitCount).toInt() - 1

    fun generateRandomNumber(digitCount: Int): Int {
        if (digitCount < 1) return 0
        return (digitRangeMin(digitCount)..digitRangeMax(digitCount)).random()
    }

    /**
     * Aynı process içinde, sohbete gir-çık yapsan bile pending upload'ları ve
     * medya görünürlük/iptal durumlarını korumak için hafıza içi buffer.
     */
    val pendingQuestionMessages: MutableMap<String, MutableList<QuestionMessage>> = mutableMapOf()

    /** Hangi questionId altında hangi mesajların medyası (blur kalkmış) göründü. */
    val revealedMediaIdsByQuestion: MutableMap<String, MutableSet<String>> = mutableMapOf()

    /** Hangi questionId altında hangi pending clientId'ler için upload iptal edildi. */
    val canceledUploadIdsByQuestion: MutableMap<String, MutableSet<String>> = mutableMapOf()

    /** Her pending clientId için tekrar upload edebilmek üzere meta bilgiler. */
    val uploadMetaByClientId: MutableMap<String, PendingUploadMeta> = mutableMapOf()

    /** Hangi questionId altında hangi pending clientId'lerin upload'ı gerçekten başladı. */
    val activeUploadIdsByQuestion: MutableMap<String, MutableSet<String>> = mutableMapOf()

    /** Hangi questionId altında hangi mesajların indirilmesi devam ediyor (alıcı taraf). */
    val activeDownloadIdsByQuestion: MutableMap<String, MutableSet<String>> = mutableMapOf()

    data class PendingLessonProgressAnimation(
        val fromFilledSegments: Int,
        val toFilledSegments: Int,
    )

    /** Map görünür olduğunda tüketilecek progress artış animasyonları. */
    val pendingLessonProgressAnimations: MutableMap<String, PendingLessonProgressAnimation> = mutableMapOf()
    var canConsumePendingLessonProgressAnimations: Boolean = false

    /**
     * Chest ödül akışı (Chest → Görev → Rozet) tamamlandıktan sonra
     * TasksFragment'te panel_cup_path'i otomatik açmak için set edilir.
     * 1, 2 veya 3 (globalPartId). TasksFragment onResume/onHiddenChanged'de tüketilir.
     */
    var pendingCupPathRevealPartId: Int? = null

    /**
     * Badge Firestore işlemi (incrementBadgeProgressAndDetectLevelUp) devam ederken true.
     * Bu flag true iken tryShowPendingMarathonGuideOnMap kupa yolu navigasyonunu başlatmaz;
     * işlem bitince (onDone callback) flag sıfırlanır ve kupa yolu yeniden denenir.
     */
    var pendingBadgeFirestoreOperation: Boolean = false

    /**
     * Reklam vs. yüzünden ekrana hemen basılamayan rozet payload'larını sıraya alır.
     * MainActivity.onResume'da işlenir.
     */
    var pendingBadgePayloads: List<com.example.app.BadgeLevelUpPayload>? = null

    /**
     * Kupa modu dersi (globalPartId == 9) tamamlandığında burada delta bırakılır.
     * +[AbacusCupRepository.CUP_STEP] (doğru) veya -[AbacusCupRepository.CUP_STEP] (yanlış).
     * TasksFragment onResume / onHiddenChanged'de tüketilir.
     */
    var pendingCupDelta: Int? = null

    /**
     * Rozet kontrolü için asenkron Firestore işleminden dönen rozet bilgileri.
     */
    var pendingCupBadgePayloads: List<com.example.app.BadgeLevelUpPayload>? = null

    /**
     * Derse girerken bilinen mevcut kupa skoru (Rozet pre-calculation için).
     */
    var currentLessonOldCupScore: Int? = null

    /**
     * Blinding kupa modu (card4View) dersi tamamlandığında burada delta bırakılır.
     * TasksFragment onResume / onHiddenChanged'de tüketilir.
     */
    var pendingBlindingCupDelta: Int? = null

    /**
     * Extraction kupa modu (card2View) dersi tamamlandığında burada delta bırakılır.
     * TasksFragment onResume / onHiddenChanged'de tüketilir.
     */
    var pendingExtractionCupDelta: Int? = null

    /**
     * Blinding Extraction kupa modu (card5View) dersi tamamlandığında burada delta bırakılır.
     * TasksFragment onResume / onHiddenChanged'de tüketilir.
     */
    var pendingBlindingExtractionCupDelta: Int? = null

    /**
     * Çarpma kupa modu (card3View) dersi tamamlandığında burada delta bırakılır.
     * TasksFragment onResume / onHiddenChanged'de tüketilir.
     */
    var pendingImpactCupDelta: Int? = null

    /**
     * Körleme Çarpma kupa modu (card6View) dersi tamamlandığında burada delta bırakılır.
     */
    var pendingBlindingImpactCupDelta: Int? = null

    /**
     * panel_cup_path dialog'unun zayıf referansı.
     * Kupa güncellemesi sonrası card1CupValue'nin anlık güncellenmesi için kullanılır.
     */
    var cupPathDialogRef: java.lang.ref.WeakReference<android.app.Dialog>? = null

    /**
     * Karşıdan gelen mesajlar için, medya dosyasının cihazda nereye indirildiğini tutar.
     * key: messageId, value: absolute local file path.
     */
    val downloadedMediaByMessageId: MutableMap<String, String> = mutableMapOf()

    private const val PREFS_NAME = "GlobalValuesPrefs"
    private const val KEY_DOWNLOADED_MEDIA = "downloaded_media_by_message"
    private const val KEY_ASK_QUESTION_PROMO_COUNT = "ask_question_promo_lesson_return_count"

    /**
     * Pro olmayan/öğretmen olmayan kullanıcıya AskQuestionOpenFragment'ı otomatik göstermek için:
     * türü LESSON olan (chest hariç) bir item'dan haritaya her dönüşte 1 artırılır.
     * MainActivity.maybeShowAskQuestionPromo bu sayaç 3'e ulaşınca göstermeyi dener; harita o an
     * başka bir overlay ile doluysa sayaç sıfırlanmaz — sonraki lesson dönüşünde tekrar denenir.
     * Süreç yeniden başlasa bile sayı kaybolmasın diye SharedPreferences'ta saklanır.
     */
    /** Sayacı artırmadan okur — dönüş daha başlarken "bu dönüşte promo çıkacak mı" kararı için. */
    fun peekAskQuestionPromoLessonReturnCount(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_ASK_QUESTION_PROMO_COUNT, 0)

    fun incrementAskQuestionPromoLessonReturnCount(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = prefs.getInt(KEY_ASK_QUESTION_PROMO_COUNT, 0) + 1
        prefs.edit().putInt(KEY_ASK_QUESTION_PROMO_COUNT, next).apply()
        return next
    }

    fun resetAskQuestionPromoLessonReturnCount(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_ASK_QUESTION_PROMO_COUNT, 0).apply()
    }

    private const val KEY_PRO_PROMO_DAY = "pro_promo_auto_day"
    private const val KEY_PRO_PROMO_DAY_COUNT = "pro_promo_auto_day_count"

    /** Cihazın yerel takvim günü (yyyy-MM-dd); günlük sınır gece yarısı yerel saatte sıfırlanır. */
    private fun proPromoTodayKey(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    /**
     * Otomatik Pro tanıtımı bugün hâlâ gösterilebilir mi ([ProPromoDailyCap]).
     * Cihaz başına tutulur: uid'e bağlamak hesap değiştirerek sınırı aşmayı kolaylaştırırdı.
     */
    fun canShowAutoProPromoToday(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ProPromoDailyCap.canShow(
            proPromoTodayKey(),
            prefs.getString(KEY_PRO_PROMO_DAY, null),
            prefs.getInt(KEY_PRO_PROMO_DAY_COUNT, 0),
        )
    }

    /** Otomatik tanıtım gerçekten açıldığında çağrılır; günlük sayacı artırır. */
    fun recordAutoProPromoShown(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = proPromoTodayKey()
        val next = ProPromoDailyCap.nextCount(
            today,
            prefs.getString(KEY_PRO_PROMO_DAY, null),
            prefs.getInt(KEY_PRO_PROMO_DAY_COUNT, 0),
        )
        prefs.edit().putString(KEY_PRO_PROMO_DAY, today).putInt(KEY_PRO_PROMO_DAY_COUNT, next).apply()
    }

    fun loadDownloadedMediaCache(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_DOWNLOADED_MEDIA, null) ?: return
        val type = object : TypeToken<Map<String, String>>() {}.type
        val rawMap: Map<String, String> = try {
            Gson().fromJson<Map<String, String>>(json, type) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

        downloadedMediaByMessageId.clear()
        for ((messageId, path) in rawMap) {
            if (path.isNullOrBlank()) continue
            val file = File(path)
            if (file.exists()) {
                downloadedMediaByMessageId[messageId] = file.absolutePath
            }
        }
    }

    fun persistDownloadedMediaCache(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // Sadece gerçekten var olan dosyaları yaz.
        val filtered = downloadedMediaByMessageId.filterValues { path ->
            !path.isNullOrBlank() && File(path).exists()
        }
        val json = Gson().toJson(filtered)
        prefs.edit().putString(KEY_DOWNLOADED_MEDIA, json).apply()
    }
}

data class PendingUploadMeta(
    val questionId: String,
    val type: String,
    val filePath: String?,
    val textContent: String?,
    val caption: String?
)

