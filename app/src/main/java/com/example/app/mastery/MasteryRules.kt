package com.example.app.mastery

/**
 * Ustalık döngüsünün ilerlemesi. Çocuk yalnızca [cups] görür; kupa yalnızca artar, tavanı yoktur ve
 * kupa yolu puanıyla (`cupWayProgress`) ilgisi yok. Seviyeler gizli: [playLevel] soruların üretildiği
 * seviye, [topLevel] ulaşılan en yüksek; zorlanınca [playLevel] ondan en çok [MasteryRules.MAX_BEHIND]
 * aşağı iner.
 *
 * @param streak       Üst üste doğru cevap (turlar arasında sürer, yanlışta sıfırlanır).
 * @param passedLevels En az bir kez turu geçilmiş seviyeler (ölçüm).
 * @param levelFails   Seviye → o seviyede geçilemeyen tur sayısı (ölçüm: `fail_streak`).
 * @param opened       Madalyon en az bir kez açıldı mı (parıltı bundan sonra durur).
 * @param fastRounds   Üst üste hatasız + hızlı tur sayısı ([MasteryRules.applyRound]); hızlı olmayan turda 0.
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
    val opened: Boolean = false,
    val updatedAtMs: Long = 0L,
)

/** Bir cevabın sonucu. */
data class MasteryAnswerResult(
    val state: MasteryState,
    /** Bu cevapla kazanılan kupa (yanlışta 0). */
    val gained: Int,
    /** Seri sürdüğü için tur beklenmeden gizli seviye arttı. */
    val boosted: Boolean,
)

/** Bir turun sonu. */
data class MasteryRoundResult(
    val state: MasteryState,
    val passed: Boolean,
    /** Turun başladığı seviye ilk kez geçildiyse önceki başarısız tur sayısı, yoksa null. */
    val firstPassFails: Int?,
)

/** Uyarlama ve ödül kuralları. Saf mantık; birim testi: MasteryRulesTest. */
object MasteryRules {

    const val ROUND_QUESTIONS = 5
    const val PASS_CORRECT = 4
    /** Bu kadar ya da daha az doğruda gizli seviye bir iner. */
    private const val EASE_CORRECT = 2
    const val CUPS_PER_CORRECT = 10
    /** Bu kadar art arda doğruyla seri başlar. */
    const val STREAK_START = 3
    private const val STREAK_BONUS_STEP = 5
    const val MAX_CUPS_PER_CORRECT = 30
    /** Seri sürerken kaç doğruda bir gizli seviye artar (seri 3, 5, 7…). */
    private const val BOOST_EVERY = 2
    const val MAX_BEHIND = 2
    /** Yanlıştan sonraki soruda sayılar arası süreye gizlice eklenen. */
    const val SLOWDOWN_MS = 300L
    /** Hızlı tırmanış: hatasız ve hızlı turda +2, üst üste ikinci (ve sonraki) böyle turda +3 seviye. */
    const val FAST_CLIMB = 2
    const val FAST_CLIMB_AGAIN = 3
    /** Dizide hızlı cevap sınırı (gösterim bittikten sonra): taban + basamak başına. */
    const val FAST_BASE_MS = 2000L
    const val FAST_PER_DIGIT_MS = 1000L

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
     * Her cevapta hemen: yarıda bırakılan turda kazanılan kupa kalsın. Yanlışta kupa kaybı yok.
     * [allowBoost] false: doğru ama yavaş (çarpmada 15+ hedef süre aşıldı); kupa ve seri sayılır, seri
     * atlaması (gizli seviye artışı) yok.
     */
    fun applyAnswer(state: MasteryState, correct: Boolean, allowBoost: Boolean = true): MasteryAnswerResult {
        if (!correct) return MasteryAnswerResult(state.copy(streak = 0), 0, false)
        val streak = state.streak + 1
        val gained = cupsFor(streak)
        val boost = allowBoost && streak >= STREAK_START && (streak - STREAK_START) % BOOST_EVERY == 0 &&
            state.playLevel < MasteryLadder.TOP
        val play = if (boost) state.playLevel + 1 else state.playLevel
        return MasteryAnswerResult(
            state.copy(
                cups = state.cups + gained,
                streak = streak,
                playLevel = play,
                topLevel = maxOf(state.topLevel, play),
            ),
            gained,
            boost,
        )
    }

    fun intervalFor(level: MasteryLadder.Level, previousWrong: Boolean): Long =
        level.intervalMs + if (previousWrong) SLOWDOWN_MS else 0L

    /**
     * Tamamlanan turu işler. Kupa ve seri burada değişmez ([applyAnswer] işledi).
     *
     * Hızlı tırmanış: tur hatasız VE her cevap hızlıysa ([fast], [fastLimitMs]) geçme artışı +1 yerine
     * [FAST_CLIMB] (+2); üst üste ikinci ve sonraki böyle turda [FAST_CLIMB_AGAIN] (+3). Hızlı olmayan,
     * hatalı ya da geçilemeyen tur sayacı sıfırlar. Hızlı değilse kurallar eskisi gibi.
     *
     * @param startLevel    Turun başladığı gizli seviye.
     * @param endedBoosted  Son cevap zaten seviye artırdıysa tur sonu o artışı bir eksik verir.
     * @param fast          Turdaki her cevap hız sınırının içinde.
     */
    fun applyRound(
        state: MasteryState,
        startLevel: Int,
        correct: Int,
        endedBoosted: Boolean,
        fast: Boolean = false,
    ): MasteryRoundResult {
        val top = state.topLevel.coerceIn(1, MasteryLadder.TOP)
        val play = state.playLevel.coerceIn(lowest(top), top)
        val passed = correct >= PASS_CORRECT
        val cleanFast = fast && correct >= ROUND_QUESTIONS
        val fastRounds = if (cleanFast) state.fastRounds + 1 else 0
        val climb = when {
            !cleanFast -> 1
            fastRounds >= 2 -> FAST_CLIMB_AGAIN
            else -> FAST_CLIMB
        }
        val newPlay = when {
            passed -> (play + climb - if (endedBoosted) 1 else 0).coerceAtMost(MasteryLadder.TOP)
            correct <= EASE_CORRECT -> (play - 1).coerceAtLeast(lowest(top))
            else -> play
        }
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
        )
        return MasteryRoundResult(next, passed, if (firstPass) state.levelFails[startLevel] ?: 0 else null)
    }

    /**
     * Cihazdaki ve buluttaki kaydı birleştirir: kazanılanlar (ulaşılan seviye, kupa, geçilen
     * seviyeler, tur) hiçbir zaman geri gitmez; gizli seviye ve seri daha yeni olan kayıttan.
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
            opened = a.opened || b.opened,
            updatedAtMs = newer.updatedAtMs,
        )
    }

    private fun lowest(top: Int) = (top - MAX_BEHIND).coerceAtLeast(1)

    private fun maxPerKey(a: Map<Int, Int>, b: Map<Int, Int>): Map<Int, Int> =
        (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }
}
