package com.example.app.mastery

/**
 * Ustalık döngüsünün ilerlemesi. Çocuk yalnızca [cups] görür; kupa yalnızca artar, tavanı yoktur ve
 * kupa yolu puanıyla (`cupWayProgress`) ilgisi yok. Seviyeler gizli: [playLevel] soruların üretildiği
 * seviye, [topLevel] ulaşılan en yüksek; zorlanınca [playLevel] ondan en çok [MasteryRules.MAX_BEHIND]
 * aşağı iner.
 *
 * @param streak       Üst üste doğru cevap (turlar arasında sürer, yanlışta sıfırlanır). Yalnız kupa
 *                     çarpanı; seviyeyi tek başına artırmıyor (bölüm 24).
 * @param passedLevels En az bir kez turu geçilmiş seviyeler (ölçüm).
 * @param levelFails   Seviye → o seviyede geçilemeyen tur sayısı (ölçüm: `fail_streak`).
 * @param opened       Madalyon en az bir kez açıldı mı (parıltı bundan sonra durur).
 * @param fastRounds   Üst üste hatasız + hızlı tur sayısı ([MasteryRules.applyRound]); hızlı olmayan turda 0.
 * @param recent       Son cevaplar penceresi: '1' doğru, '0' yanlış, en yenisi sonda; en çok
 *                     [Adaptation.window] karakter. Seviye uyarlaması buna bakıyor ([MasteryRules.applyAnswer]).
 * @param sinceChange  Son gizli seviye değişikliğinden beri verilen cevap (salınım freni).
 * @param calibrated   Pencere bir kez seviye indirdi (çocuk zorlandığı yere ulaştı): hızlandırıcılar
 *                     ([Adaptation.runMin], [Adaptation.cleanRoundBonus]) kapanır. Kayıtta `calibrated`.
 */
data class MasteryState(
    val topLevel: Int = 1,
    val playLevel: Int = 1,
    val cups: Int = 0,
    val streak: Int = 0,
    val passedLevels: Set<Int> = emptySet(),
    val levelFails: Map<Int, Int> = emptyMap(),
    val roundsPlayed: Int = 0,
    /** Üst üste hatasız ve hızlı tur (hızlı tırmanış: 1. tur +2, 2. ve sonrası +3 seviye). */
    val fastRounds: Int = 0,
    val recent: String = "",
    val sinceChange: Int = 0,
    val calibrated: Boolean = false,
    val opened: Boolean = false,
    /** Ustalık tanıtım balonu gösterildi (hesap başına bir kez; yalnız kuralsız toplamanın belgesinde). */
    val introShown: Boolean = false,
    /** Tanıtım balonu kaç kez gösterildi (en çok 3; eski `introShown` = true en az 1 sayılır). Paylaşılan belgede. */
    val introShows: Int = 0,
    /** Herhangi bir ünitede en az bir ustalık turu tamamlandı (balon artık çıkmaz). Paylaşılan belgede. */
    val roundCompleted: Boolean = false,
    val updatedAtMs: Long = 0L,
)

/** Bir cevabın sonucu. */
data class MasteryAnswerResult(
    val state: MasteryState,
    /** Bu cevapla kazanılan kupa (yanlışta 0). */
    val gained: Int,
    /** Pencere yeterince iyi: tur beklenmeden gizli seviye arttı. */
    val boosted: Boolean,
    /** Pencere zayıf: gizli seviye tur beklenmeden bir indi (ulaşılanın en çok [MasteryRules.MAX_BEHIND] altına). */
    val eased: Boolean = false,
) {
    /** Seviye değişti: turun kalan soruları yeni seviyeden üretilmeli. */
    val levelChanged: Boolean get() = boosted || eased
}

/** Bir turun sonu. */
data class MasteryRoundResult(
    val state: MasteryState,
    /** Turda en az [MasteryRules.PASS_CORRECT] doğru (sonuç paneli ve ölçüm; seviyeyi artık pencere belirliyor). */
    val passed: Boolean,
    /** Turun başladığı seviye ilk kez geçildiyse önceki başarısız tur sayısı, yoksa null. */
    val firstPassFails: Int?,
)

/**
 * Seviye uyarlamasının ayarları (bölüm 24; benzetimle seçildi: MasteryAdaptationSimulationTest).
 *
 * @param window          Pencere: son kaç cevap.
 * @param upRate          Pencerede doğru oranı en az bu kadarsa +1.
 * @param downRate        Pencerede doğru oranı bunun altındaysa −1.
 * @param minGap          İki değişiklik arasında en az bu kadar cevap; pencerede de en az bu kadar cevap.
 * @param keepAfterChange Değişiklikten sonra pencerede kalan son cevap sayısı (0: sıfırlanır).
 * @param runMin          Kesintisiz doğru serisi en az bu kadarsa ([MasteryState.streak]) pencere beklenmeden
 *                        +1 (0: kapalı). Güçlü çocuk hızlı tırmansın; hatalı çocukta seri kırılır.
 * @param runGap          Seri artışında iki değişiklik arası en az cevap ([minGap] yerine).
 * @param cleanRoundBonus Tur sonu: 5/5 turda (seri turun tamamını kapsıyorsa) ek artış; hızlı tırmanışla
 *                        büyük olan geçerli (0: kapalı).
 */
data class Adaptation(
    val window: Int = 10,
    val upRate: Double = 0.9,
    val downRate: Double = 0.75,
    val minGap: Int = 6,
    val keepAfterChange: Int = 0,
    val runMin: Int = 5,
    val runGap: Int = 2,
    val cleanRoundBonus: Int = 0,
)

/** Uyarlama ve ödül kuralları. Saf mantık; birim testi: MasteryRulesTest. */
object MasteryRules {

    const val ROUND_QUESTIONS = 5
    const val PASS_CORRECT = 4
    const val CUPS_PER_CORRECT = 10
    /** Bu kadar art arda doğruyla seri başlar. */
    const val STREAK_START = 3
    private const val STREAK_BONUS_STEP = 5
    const val MAX_CUPS_PER_CORRECT = 30
    const val MAX_BEHIND = 2
    /** Yanlıştan sonraki soruda sayılar arası süreye gizlice eklenen. */
    const val SLOWDOWN_MS = 300L
    /** Hızlı tırmanış: hatasız ve hızlı turda +2, üst üste ikinci (ve sonraki) böyle turda +3 seviye. */
    const val FAST_CLIMB = 2
    const val FAST_CLIMB_AGAIN = 3
    /** Dizide hızlı cevap sınırı (gösterim bittikten sonra): taban + basamak başına. */
    const val FAST_BASE_MS = 2000L
    const val FAST_PER_DIGIT_MS = 1000L

    /** Uygulamadaki uyarlama ayarı (hedef: ~%80 başarı). */
    val ADAPT = Adaptation()

    /**
     * Cevap hızlı mı sayılır: dizide sayılar bittikten sonra `2000 + 1000 × basamak` ms içinde;
     * çarpmada soru göründükten sonra seviyenin hedef süresi ([MasteryLadder.Level.answerTargetMs]).
     */
    fun fastLimitMs(level: MasteryLadder.Level, multiplication: Boolean): Long =
        if (multiplication && level.answerTargetMs > 0) level.answerTargetMs
        else FAST_BASE_MS + FAST_PER_DIGIT_MS * level.digits

    /** Serinin [streak]. doğrusu kaç kupa: 10, 10, 15, 20, 25, 30, 30… */
    fun cupsFor(streak: Int): Int =
        if (streak < STREAK_START) CUPS_PER_CORRECT
        else minOf(MAX_CUPS_PER_CORRECT, CUPS_PER_CORRECT + STREAK_BONUS_STEP * (streak - STREAK_START + 1))

    /**
     * Her cevapta hemen: kupa ve seri (yarıda bırakılan turda kazanılan kupa kalsın; yanlışta kupa
     * kaybı yok) ve kayan pencereyle gizli seviye ([levelStep]). Seviye değişince pencere
     * [Adaptation.keepAfterChange]'e kısalır, salınım freni sıfırlanır.
     *
     * [allowBoost] false: doğru ama yavaş (çarpmada 15+ hedef süre aşıldı); kupa, seri ve pencere
     * sayılır, yalnız bu cevapla seviye artmaz.
     */
    fun applyAnswer(
        state: MasteryState,
        correct: Boolean,
        allowBoost: Boolean = true,
        adapt: Adaptation = ADAPT,
    ): MasteryAnswerResult {
        val streak = if (correct) state.streak + 1 else 0
        val gained = if (correct) cupsFor(streak) else 0
        val recent = (state.recent + if (correct) '1' else '0').takeLast(adapt.window)
        val since = state.sinceChange + 1
        val top = state.topLevel.coerceIn(1, MasteryLadder.TOP)
        val play = state.playLevel.coerceIn(lowest(top), top)
        // Hızlandırıcı yalnız çocuk henüz zorlandığı seviyeye inmemişken (yeteneğinin çok altında).
        val runUp = !state.calibrated && adapt.runMin > 0 && streak >= adapt.runMin && since >= adapt.runGap
        val step = levelStep(recent, since, adapt).let { if (it == 0 && runUp) 1 else it }
        val up = step > 0 && allowBoost && play < MasteryLadder.TOP
        val down = step < 0 && play > lowest(top)
        val newPlay = when {
            up -> play + 1
            down -> play - 1
            else -> play
        }
        val changed = newPlay != play
        return MasteryAnswerResult(
            state.copy(
                cups = state.cups + gained,
                streak = streak,
                playLevel = newPlay,
                topLevel = maxOf(top, newPlay),
                recent = if (changed) recent.takeLast(adapt.keepAfterChange) else recent,
                sinceChange = if (changed) 0 else since,
                calibrated = state.calibrated || step < 0,
            ),
            gained,
            boosted = up,
            eased = down,
        )
    }

    /**
     * Pencerenin önerisi: +1, −1 ya da 0. Son değişiklikten beri ve pencerede en az
     * [Adaptation.minGap] cevap yoksa 0 (salınım freni).
     */
    fun levelStep(recent: String, sinceChange: Int, adapt: Adaptation = ADAPT): Int {
        if (sinceChange < adapt.minGap || recent.length < adapt.minGap) return 0
        val rate = recent.count { it == '1' }.toDouble() / recent.length
        return when {
            rate >= adapt.upRate - 1e-9 -> 1
            rate < adapt.downRate - 1e-9 -> -1
            else -> 0
        }
    }

    fun intervalFor(level: MasteryLadder.Level, previousWrong: Boolean): Long =
        level.intervalMs + if (previousWrong) SLOWDOWN_MS else 0L

    /**
     * Tamamlanan turu işler. Kupa, seri ve pencere burada değişmez ([applyAnswer] işledi); geçme
     * ([PASS_CORRECT]) yalnız sonuç paneli ve ölçüm için.
     *
     * Hızlı tırmanış: tur hatasız VE her cevap hızlıysa ([fast], [fastLimitMs]) seviye [FAST_CLIMB]
     * (+2) artar; üst üste ikinci ve sonraki böyle turda [FAST_CLIMB_AGAIN] (+3). Tur içinde pencerenin
     * verdiği artışa eklenir. Hızlı olmayan, hatalı tur sayacı sıfırlar.
     *
     * @param startLevel Turun başladığı gizli seviye.
     * @param fast       Turdaki her cevap hız sınırının içinde.
     */
    fun applyRound(
        state: MasteryState,
        startLevel: Int,
        correct: Int,
        fast: Boolean = false,
        adapt: Adaptation = ADAPT,
    ): MasteryRoundResult {
        val top = state.topLevel.coerceIn(1, MasteryLadder.TOP)
        val play = state.playLevel.coerceIn(lowest(top), top)
        val passed = correct >= PASS_CORRECT
        val cleanFast = fast && correct >= ROUND_QUESTIONS
        val fastRounds = if (cleanFast) state.fastRounds + 1 else 0
        val climb = when {
            !cleanFast -> 0
            fastRounds >= 2 -> FAST_CLIMB_AGAIN
            else -> FAST_CLIMB
        }
        // 5/5 tur (seri turun tamamı): ek artış; hızlı tırmanışla büyük olan.
        val clean = !state.calibrated && correct >= ROUND_QUESTIONS && state.streak >= ROUND_QUESTIONS
        val bonus = maxOf(climb, if (clean) adapt.cleanRoundBonus else 0)
        val newPlay = (play + bonus).coerceAtMost(MasteryLadder.TOP)
        val changed = newPlay != play
        val firstPass = passed && startLevel !in state.passedLevels
        val next = state.copy(
            topLevel = maxOf(top, newPlay),
            playLevel = newPlay,
            passedLevels = if (passed) state.passedLevels + startLevel else state.passedLevels,
            levelFails = if (passed) state.levelFails else {
                state.levelFails + (startLevel to (state.levelFails[startLevel] ?: 0) + 1)
            },
            roundsPlayed = state.roundsPlayed + 1,
            fastRounds = fastRounds,
            recent = if (changed) state.recent.takeLast(adapt.keepAfterChange) else state.recent,
            sinceChange = if (changed) 0 else state.sinceChange,
        )
        return MasteryRoundResult(next, passed, if (firstPass) state.levelFails[startLevel] ?: 0 else null)
    }

    /**
     * Cihazdaki ve buluttaki kaydı birleştirir: kazanılanlar (ulaşılan seviye, kupa, geçilen
     * seviyeler, tur) hiçbir zaman geri gitmez; gizli seviye, seri ve pencere daha yeni olan kayıttan
     * (iki cihazın cevapları zaman damgasız sıralanamıyor; pencere en son oynanan cihazı anlatıyor).
     */
    fun merge(a: MasteryState, b: MasteryState): MasteryState {
        val newer = if (b.updatedAtMs > a.updatedAtMs) b else a
        val top = maxOf(a.topLevel, b.topLevel).coerceIn(1, MasteryLadder.TOP)
        return MasteryState(
            topLevel = top,
            playLevel = newer.playLevel.coerceIn(lowest(top), top),
            cups = maxOf(a.cups, b.cups),
            streak = newer.streak,
            passedLevels = a.passedLevels + b.passedLevels,
            levelFails = maxPerKey(a.levelFails, b.levelFails),
            roundsPlayed = maxOf(a.roundsPlayed, b.roundsPlayed),
            fastRounds = newer.fastRounds,
            recent = newer.recent,
            sinceChange = newer.sinceChange,
            calibrated = a.calibrated || b.calibrated,
            opened = a.opened || b.opened,
            introShown = a.introShown || b.introShown,
            introShows = maxOf(a.introShows, b.introShows),
            roundCompleted = a.roundCompleted || b.roundCompleted,
            updatedAtMs = newer.updatedAtMs,
        )
    }

    private fun lowest(top: Int) = (top - MAX_BEHIND).coerceAtLeast(1)

    private fun maxPerKey(a: Map<Int, Int>, b: Map<Int, Int>): Map<Int, Int> =
        (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }
}
