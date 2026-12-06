package com.example.app.mastery

import android.content.Context
import android.os.SystemClock
import com.example.app.AnalyticsLogger
import com.example.app.GlobalLessonData

/**
 * Ekranda oynanan tek tur: sayaçlar, süreler, kayıt ve ölçüm. Ders ekranı
 * ([com.example.app.BlindingLessonFragment]) yalnızca olayları bildiriyor; ustalığa özgü mantık
 * burada, ders ilerlemesine hiçbir şey yazılmıyor.
 *
 * Ölçüm yeni özel boyut açmadan (docs/UNITE_SONU_DONGUSU_TASARIM.md 7): `lesson_question_entry`,
 * `lesson_answer`, `cup_race_result` (`cup_mode=mastery`), `lesson_step_pass`; ustalığa özgü
 * `mastery_round_start` / `mastery_round_end` / `mastery_streak` / `mastery_rank_change` (tablo: 15).
 *
 * @param startLevel Turun başladığı gizli seviye.
 * @param source     Ölçüm: "panel" (madalyon paneli) ya da "continue" (tur sonundaki Devam).
 */
class MasteryRoundSession(
    val unit: MasteryUnit,
    private val startLevel: MasteryLadder.Level,
    private val source: String = "panel",
) {

    /** Sıradaki sorunun gizli seviyesi; son cevaplar penceresiyle tur içinde değişebilir. */
    var level = startLevel
        private set
    var answered = 0
        private set
    var correctCount = 0
        private set
    /** Bu turda kazanılan kupa. */
    var gainedCups = 0
        private set
    /** Bu turda görülen en uzun seri (önceki turdan süren dahil). */
    var bestStreak = 0
        private set
    private var previousWrong = false
    private var startedAtMs: Long? = null
    /** Tur başındaki lig ve sıra (tur sonunda sıra değişimi ölçülür). */
    private var startRank: Pair<LeagueTier, Int>? = null
    /** Tur başındaki lig kaydı ve anı: tur sonu ilerleme ekranı ([leagueClimb]) bununla hesaplanır. */
    private var startLeague: LeagueState? = null
    private var startLeagueMs = 0L
    /** Sorunun cevaplanabilir olduğu an (dizi gösterimi bitti / çarpma sorusu göründü); cevap süresi buradan. */
    private var promptAt: Long? = null
    /** Turdaki her cevap doğru ve hızlı mı (hızlı tırmanış, [MasteryRules.applyRound]). */
    private var allFast = true
    /** Tur sonuçlandı ya da bırakıldı; ikinci kez işlenmesin. */
    var isClosed = false
        private set

    private val position: Int by lazy {
        GlobalLessonData.createLessonItems(unit.partId).indexOfFirst { it.stableId == unit.anchorId }
    }

    fun start(context: Context) {
        startedAtMs = SystemClock.elapsedRealtime()
        AnalyticsLogger.logLessonQuestionEntry(unit.partId, position, unit.analyticsId, startLevel.number)
        val rank = runCatching { MasteryLeagueRepository.rank(context, unit) }.getOrNull()
        startRank = rank
        runCatching {
            startLeagueMs = MasteryLeagueRepository.now()
            startLeague = MasteryLeagueRepository.current(context, unit)
        }
        AnalyticsLogger.logMasteryRoundStart(unit.analyticsId, startLevel.number, source, rank?.first?.key ?: "")
        AnalyticsLogger.setMasteryCrashKeys(unit.analyticsId, startLevel.number, rank?.first?.key)
    }

    /** Soru cevaplanabilir oldu (dizide son sayı gösterildi / çarpma sorusu ekranda). Tekrarda ilki geçerli. */
    fun onPromptShown() {
        if (promptAt == null) promptAt = SystemClock.elapsedRealtime()
    }

    /**
     * Tur sonu sıralama ilerlemesi (tur başı ↔ şimdi). Sıra yükselmediyse ve terfi / ilk Elmas
     * liderliği yoksa null. [finish]'ten sonra çağrılır.
     */
    fun leagueClimb(context: Context): LeagueClimb? {
        val start = startLeague ?: return null
        return runCatching {
            LeagueClimb.of(
                start, startLeagueMs, MasteryLeagueRepository.current(context, unit),
                MasteryLeagueRepository.now(), MasteryLeagueRepository.seedKey(unit),
            )
        }.getOrNull()
    }

    /** Sıradaki soru gösterilmeden: sayılar arası süre (yanlıştan sonra gizlice biraz yavaş). */
    fun beginQuestion(): Long = MasteryRules.intervalFor(level, previousWrong)

    /** Cevabı işler: kupa ve seri hemen kaydedilir. Tur kapalıysa null. */
    fun onAnswer(context: Context, isCorrect: Boolean, expected: Int, given: Int?): MasteryAnswerResult? {
        if (isClosed) return null
        answered++
        if (isCorrect) correctCount++
        previousWrong = !isCorrect
        // Cevap hızı: süre bilinmiyorsa (gösterim olayı gelmedi) hızlı sayılmaz ama ceza da yok.
        val multiplication = unit.multiplication != null
        val fast = promptAt?.let {
            SystemClock.elapsedRealtime() - it <= MasteryRules.fastLimitMs(level, multiplication)
        }
        promptAt = null
        if (!isCorrect || fast != true) allFast = false
        // Çarpmada 15+ seviyede hedef süreyi aşan doğru seviye artırmaz (kupa/seri/pencere yine sayılır).
        val allowBoost = !(multiplication && level.number > MasteryLadder.BASE_TOP && fast == false)
        // Seviye oturumdan: tur sürerken buluttan gelen kayıt gizli seviyeyi değiştirmiş olabilir.
        val state = MasteryProgressRepository.local(context, unit).copy(playLevel = level.number)
        val answer = MasteryRules.applyAnswer(state, isCorrect, allowBoost)
        MasteryProgressRepository.save(context, unit, answer.state)
        MasteryProgressRepository.addToTotal(context, unit, answer.gained)
        // Bu ünitenin lig puanı (her ünitenin ayrı ligi); terfi anında olabilir.
        MasteryLeagueRepository.onCupsGained(context, unit, answer.gained)
        AnalyticsLogger.logLessonAnswer(
            lessonId = unit.analyticsId,
            step = level.number,
            questionNo = answered,
            isCorrect = isCorrect,
            expected = expected,
            given = given,
            cupMode = startRank?.first?.key,
        )
        gainedCups += answer.gained
        bestStreak = maxOf(bestStreak, answer.state.streak)
        MasteryAnalytics.streak(context, unit, answer.state.streak)
        level = unit.level(answer.state.playLevel)
        AnalyticsLogger.setMasteryCrashKeys(unit.analyticsId, level.number, startRank?.first?.key)
        return answer
    }

    /** Bütün sorular cevaplandı: tur sonucu işlenir. İkinci çağrıda null. */
    fun finish(context: Context): MasteryRoundResult? {
        if (isClosed) return null
        isClosed = true
        val state = MasteryProgressRepository.local(context, unit).copy(playLevel = level.number)
        val fast = allFast && answered >= MasteryRules.ROUND_QUESTIONS
        val result = MasteryRules.applyRound(state, startLevel.number, correctCount, fast)
        MasteryProgressRepository.save(context, unit, result.state)
        // Bir tur tamamlandı: tanıtım balonu artık çıkmaz (paylaşılan belgede, cihazlar arası).
        val shared = MasteryProgressRepository.local(context, MasteryUnit.ADDITION_DIRECT)
        if (!shared.roundCompleted) {
            MasteryProgressRepository.save(context, MasteryUnit.ADDITION_DIRECT, shared.copy(roundCompleted = true))
        }
        logResult(if (result.passed) AnalyticsLogger.CUP_RESULT_WIN else AnalyticsLogger.CUP_RESULT_LOSS)
        logRoundEnd(context, if (result.passed) "pass" else "fail")
        result.firstPassFails?.let { fails ->
            AnalyticsLogger.logLessonStepPass(
                partId = unit.partId,
                position = position,
                lessonId = unit.analyticsId,
                step = startLevel.number,
                failStreak = fails.toLong(),
                elapsedMs = startedAtMs?.let { SystemClock.elapsedRealtime() - it },
            )
        }
        return result
    }

    /** Yarıda bırakma: kazanılan kupa zaten kayıtlı, seviye değişmiyor, can harcanmıyor. */
    fun quit(context: Context) {
        if (isClosed || startedAtMs == null) return
        isClosed = true
        logResult(AnalyticsLogger.CUP_RESULT_QUIT)
        logRoundEnd(context, "quit")
    }

    /**
     * Tur sonu ölçümü: `mastery_round_end`; en az bir cevap verildiyse ligde oynanan tur sayılır ve
     * sıra değişimi (`mastery_rank_change`, terfide sonraki "up") atılır.
     */
    private fun logRoundEnd(context: Context, outcome: String) {
        AnalyticsLogger.setMasteryCrashKeys(null, null, null)
        val tierKey = startRank?.first?.key ?: ""
        // Ligde oynanan tur bu turla birlikte sayılsın: önce işlenir, sonra ölçülür.
        val playedInLeague = answered > 0 &&
            runCatching { MasteryLeagueRepository.onRoundPlayed(context, unit) }.isSuccess
        val endLevel = runCatching { MasteryProgressRepository.local(context, unit).playLevel }.getOrNull()
        val leagueRounds = if (playedInLeague) {
            runCatching { MasteryLeagueRepository.current(context, unit).rounds }.getOrNull()
        } else null
        AnalyticsLogger.logMasteryRoundEnd(
            lessonId = unit.analyticsId,
            step = startLevel.number,
            outcome = outcome,
            correct = correctCount,
            answered = answered,
            gained = gainedCups,
            bestStreak = bestStreak,
            elapsedMs = startedAtMs?.let { SystemClock.elapsedRealtime() - it },
            cupMode = tierKey,
            endLevel = endLevel,
            leagueRounds = leagueRounds,
        )
        if (!playedInLeague) return
        runCatching {
            val before = startRank ?: return@runCatching
            val after = MasteryLeagueRepository.rank(context, unit)
            val next = if (after.first != before.first) "up" else after.second.toString()
            AnalyticsLogger.logMasteryRankChange(unit.analyticsId, before.first.key, before.second, next)
        }
    }

    private fun logResult(result: String) {
        AnalyticsLogger.logCupRaceResult(
            result,
            CUP_MODE,
            "${unit.code}_l${startLevel.number}_d${startLevel.digits}_n${unit.countFor(startLevel)}" +
                "_i${startLevel.intervalMs}_c$correctCount",
        )
    }

    private companion object {
        const val CUP_MODE = "mastery"
    }
}
