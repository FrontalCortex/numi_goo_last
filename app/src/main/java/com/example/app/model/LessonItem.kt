package com.example.app.model

import androidx.fragment.app.Fragment
import com.example.app.R
import java.io.Serializable

data class LessonItem(
    /**
     * Bu dersin DEĞİŞMEZ kimliği. Firestore'da ilerleme ve istatistik dokümanları bu anahtarla
     * saklanır; liste sırası artık kimlik DEĞİLDİR.
     *
     * Kurallar:
     * - Bir kez verildikten sonra ASLA değiştirilmez (değişirse o dersin tüm kullanıcı verisi kopar).
     * - ASLA yeniden kullanılmaz; ders silinse bile id emekliye ayrılır.
     * - Müfredata yeni ders eklemek artık güvenlidir: araya eklenen ders sonrakilerin kimliğini
     *   kaydırmaz. Eskiden kimlik liste sırasıydı ve araya ekleme tüm kullanıcıların ilerlemesini
     *   bir önceki derse bağlıyordu.
     *
     * Varsayılanı bilerek YOKTUR: yeni bir [LessonItem] eklendiğinde derleyici kimlik vermeye zorlar.
     * Kalıcı olmayan (geçici/fallback) item'lar `transient_` önekiyle işaretlenir.
     */
    val stableId: String,
    val id: Int? = null,
    val type: Int,
    val title: String,
    var partId:Int? = null,
    var offset: Int, // -50 sol, 0 orta, 50 sağ
    var isCompleted: Boolean,
    var progressBarLevel: Int = 0,
    var stepCount: Int,      // toplam adım sayısı
    var currentStep: Int = 0,     // mevcut adım (0'dan başlar)
    @Transient var fragment: (() -> Fragment?)? = null, // Fragment oluşturma fonksiyonu
    val color: Int? = null,    // Renk değeri, varsayılanı null
    var LESSON_ID: Int? = null,
    var isBlinding: Boolean? = null,
    var isExtraction: Boolean? = null,
    var isMultiplication: Boolean? = null,
    var stepCompletionStatus: List<Boolean> = List(stepCount) { false },// Her adımın tamamlanma durumu
    var finishStepNumber: Int? = null,
    var startStepNumber: Int? = null,
    /**
     * Dersin liste içindeki 0-tabanlı konumu. **Elle verilmez** — [GlobalLessonData.createLessonItems]
     * dönerken her item'a konumunu atar, şablonda yazılan bir değer sessizce ezilir.
     *
     * Kalıcı kimlik için [stableId] kullanın: bu alan araya ders eklendiğinde kayar.
     */
    var mapFragmentIndex: Int? = null,
    var stepIsFinish: Boolean = false,
    var finalGoldVisualUnlocked: Boolean = false,
    var tutorialNumber: Int = 0,
    var tutorialIsFinish: Boolean = false,
    var lessonHint: String? = null,
    var stepCupIcon: Int = R.drawable.chest_stars_tier0,
    var cupPoint1: Int? = null,
    var cupPoint2: Int? = null,
    var worstCupTime: Int? = null,
    var sectionTitle: String? = null,
    var backPart: Boolean? = null,
    var sectionDescription: String? = null,
    var timePeriod: Long? = null,
    var blindingMultiplication: Boolean? = null,
    var racePartId: Int? = null,  // Race item'ının hangi partId'den veri göstereceği
    var backRaceId: Int? = null,
    var raceBusyLevel: Int? = null,
    
    // --- Kupa Modu Dinamik Zorluk ---
    var cupDifficultyLevel: Int? = null, // 0-4
    var cupWinDelta: Int? = null,        // Doğru cevapta kazanılacak kupa
    var cupLossDelta: Int? = null,       // Yanlış cevapta kaybedilecek kupa
    
    /** Tüm zamanların en yüksek kupa skoru (harita / bottom sheet "Rekor"). */
    var record: Int? = null,
    /**
     * Yalnızca [leaderboardSeasonId] sezonunda oynanan koşuların en iyi skoru; mevcut sezon liderlik tablosuna
     * [LessonLeaderboardRepository.submitBestIfNeeded] ile yalnızca bu değer yazılır. Sezon değişince bucket sıfırlanır.
     */
    var leaderboardSeasonBest: Int? = null,
    var leaderboardSeasonId: Int? = null,
    var abacusGuideNumber: Int? = null,
    var titleUnit: String? = null,
    var raceTitle: String? = null,
    /** Kupa modunda (globalPartId == 9) seçilen basamak sayısı (1, 2 veya 3). */
    var cupDigitSize: Int? = null,
    /** Kupa modunda kullanıcıya gösterilecek sayı adedi. */
    var cupNumberCount: Int? = null,
) : Serializable {
    /** [season] ile eşleşen sezon en iyi skoru; yoksa liderliğe eski [record] yazılmaz. */
    /** [MapFragment.getLessonOperations] yoksa geri adım alt sınırı (dersin ilk adım id'si). */
    fun minLessonOperationsId(): Int {
        val finish = finishStepNumber ?: startStepNumber ?: 1
        return finish - stepCount + 1
    }

    /**
     * [startStepNumber]'ı (sıradaki adımın soru seti id'si) [currentStep]'ten yeniden hesaplar.
     *
     * `startStepNumber` buluta yazılmıyor, yalnızca adım bitince bellekte bir artıyor; buluttan okunan
     * item'da şablondaki 1. adımın değeri kalıyordu. [firstStepNumber] 1. adımın id'sidir ve sonuç ondan
     * mutlak hesaplanır, yani tekrar çağırmak çift artış yapmaz. [currentStep] 1 tabanlıdır.
     *
     * Sınır [finishStepNumber] değil [stepCount]: bazı derslerde (p4_i11, p6_i08) `finish == start`
     * yazılı ve finish ile sınırlamak onları hep 1. adımın setinde tutardı. Karşılığı olmayan id'yi
     * MapFragment.resolveLessonOperationsId zaten bir alttaki dolu sete indiriyor.
     */
    fun withStartStepResumed(firstStepNumber: Int?): LessonItem {
        val first = firstStepNumber ?: return this
        val completedSteps = currentStep.coerceIn(1, stepCount.coerceAtLeast(1)) - 1
        return copy(startStepNumber = first + completedSteps)
    }

    fun leaderboardSubmitScore(season: Int): Int? {
        if (type != TYPE_CHEST) return null
        val sid = leaderboardSeasonId ?: return null
        if (sid != season) return null
        val b = leaderboardSeasonBest ?: return null
        return b.takeIf { it > 0 }
    }

    companion object {
        const val TYPE_LESSON = 0
        const val TYPE_HEADER = 1
        const val TYPE_CHEST = 2
        const val TYPE_RACE = 3
        // Fragment ID sabitleri

        /**
         * Kupa koşusu [runScore] ile bittiğinde: [record] tüm zamanların max'ı;
         * sezon alanları yalnızca [currentSeason] tahtası için (önceki sezon skoru taşınmaz).
         */
        fun mergeChestRun(item: LessonItem, runScore: Int, currentSeason: Int): LessonItem {
            require(item.type == TYPE_CHEST)
            val prevRecord = item.record
            val newAllTime = when {
                prevRecord == null -> runScore
                runScore > prevRecord -> runScore
                else -> prevRecord
            }
            val prevSeasonId = item.leaderboardSeasonId
            val prevSeasonBest = item.leaderboardSeasonBest
            val newSeasonBest = when {
                prevSeasonId == null || prevSeasonId != currentSeason ->
                    runScore
                else ->
                    kotlin.math.max(prevSeasonBest ?: 0, runScore)
            }
            return item.copy(
                record = newAllTime,
                leaderboardSeasonId = currentSeason,
                leaderboardSeasonBest = newSeasonBest,
            )
        }
    }

} //global part ıd değiştirilecek adapter'da