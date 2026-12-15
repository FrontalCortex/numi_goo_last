package com.example.app

import com.example.app.mastery.Adaptation
import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryRules
import com.example.app.mastery.MasteryState
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.random.Random

/**
 * Seviye uyarlamasının benzetimi (docs/UNITE_SONU_DONGUSU_TASARIM.md bölüm 24). Sanal oyuncu her
 * soruyu `p = 1 / (1 + e^(−K·(beceri − seviye)))` olasılıkla bilir; beceri her cevapta öğrenme hızı
 * kadar artar. Dört grup: hiç öğrenmeyen, yavaş, normal, uzman (uzman çoğunlukla hızlı cevaplar,
 * hızlı tırmanış işler).
 *
 * Normal koşu: 1000 oyuncu, yeni kurallarla ortalama başarı %78–82 (CI hızlı). Tam koşu (10 000 oyuncu,
 * eski ↔ yeni tablo, ayar taraması): `MASTERY_SIM=1 ./gradlew :app:testDebugUnitTest --tests
 * "*MasteryAdaptationSimulationTest*"`, çıktı test raporunda (stdout).
 */
class MasteryAdaptationSimulationTest {

    private enum class Group(val label: String, val skill: ClosedFloatingPointRange<Double>, val learn: Double, val fastShare: Double) {
        NEVER("hiç öğrenmeyen", 3.0..7.0, 0.0, 0.1),
        SLOW("yavaş", 2.0..5.0, 0.015, 0.1),
        NORMAL("normal", 2.0..5.0, 0.04, 0.3),
        EXPERT("uzman", 6.0..10.0, 0.1, 0.9),
    }

    /** Kural seti: eski (seri + tur sonu) ya da yeni (pencere). */
    private interface Rules {
        fun answer(correct: Boolean)
        fun round(start: Int, correct: Int, fast: Boolean)
        val level: Int
    }

    private class NewRules(private val adapt: Adaptation) : Rules {
        var s = MasteryState()
        override val level get() = s.playLevel
        override fun answer(correct: Boolean) { s = MasteryRules.applyAnswer(s, correct, true, adapt).state }
        override fun round(start: Int, correct: Int, fast: Boolean) {
            s = MasteryRules.applyRound(s, start, correct, fast, adapt).state
        }
    }

    /** Önceki kuralların kopyası (bf01364e): seri 3, 5, 7… +1; tur 4/5 +1 (hızlıda +2/+3), ≤2/5 −1. */
    private class OldRules : Rules {
        var top = 1
        var play = 1
        var streak = 0
        var fastRounds = 0
        var lastBoosted = false
        override val level get() = play
        override fun answer(correct: Boolean) {
            if (!correct) { streak = 0; lastBoosted = false; return }
            streak++
            lastBoosted = streak >= 3 && (streak - 3) % 2 == 0 && play < MasteryLadder.TOP
            if (lastBoosted) { play++; top = maxOf(top, play) }
        }
        override fun round(start: Int, correct: Int, fast: Boolean) {
            val low = (top - 2).coerceAtLeast(1)
            val cleanFast = fast && correct >= 5
            fastRounds = if (cleanFast) fastRounds + 1 else 0
            val climb = if (!cleanFast) 1 else if (fastRounds >= 2) 3 else 2
            play = when {
                correct >= 4 -> (play + climb - if (lastBoosted) 1 else 0).coerceAtMost(MasteryLadder.TOP)
                correct <= 2 -> (play - 1).coerceAtLeast(low)
                else -> play
            }
            top = maxOf(top, play)
            lastBoosted = false
        }
    }

    private class PlayerResult(
        val group: Group,
        val rate: Double,
        val changesPer100: Double,
        val reversalsPer100: Double,
        val answersTo14: Int?,
        val answersToTop: Int?,
    )

    private fun play(group: Group, rules: Rules, random: Random): PlayerResult {
        var skill = group.skill.start + random.nextDouble() * (group.skill.endInclusive - group.skill.start)
        var correctAfterWarmup = 0
        var changes = 0
        var reversals = 0
        var lastDir = 0
        var to14: Int? = null
        var toTop: Int? = null
        var n = 0
        while (n < ANSWERS) {
            val start = rules.level
            var correct = 0
            var allFast = true
            repeat(MasteryRules.ROUND_QUESTIONS) {
                if (n >= ANSWERS) return@repeat
                val before = rules.level
                val p = 1.0 / (1.0 + exp(-K * (skill - before)))
                val ok = random.nextDouble() < p
                val fast = random.nextDouble() < group.fastShare
                if (!ok || !fast) allFast = false
                if (ok) correct++
                n++
                if (n > WARMUP && ok) correctAfterWarmup++
                rules.answer(ok)
                skill += group.learn
                val after = rules.level
                if (after != before) {
                    changes++
                    val dir = if (after > before) 1 else -1
                    if (lastDir != 0 && dir != lastDir) reversals++
                    lastDir = dir
                }
                if (to14 == null && after >= 14) to14 = n
                if (toTop == null && after >= MasteryLadder.TOP) toTop = n
            }
            val before = rules.level
            rules.round(start, correct, allFast)
            val after = rules.level
            if (after != before) {
                changes++
                val dir = if (after > before) 1 else -1
                if (lastDir != 0 && dir != lastDir) reversals++
                lastDir = dir
            }
            if (to14 == null && after >= 14) to14 = n
            if (toTop == null && after >= MasteryLadder.TOP) toTop = n
        }
        return PlayerResult(
            group,
            correctAfterWarmup.toDouble() / (ANSWERS - WARMUP),
            changes * 100.0 / ANSWERS,
            reversals * 100.0 / ANSWERS,
            to14,
            toTop,
        )
    }

    private fun simulate(players: Int, seed: Int, rules: () -> Rules): List<PlayerResult> {
        val random = Random(seed)
        val groups = Group.values()
        return List(players) { play(groups[it % groups.size], rules(), random) }
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return Double.NaN
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    private fun summary(name: String, results: List<PlayerResult>): String {
        val sb = StringBuilder()
        fun row(label: String, r: List<PlayerResult>) {
            val rates = r.map { it.rate }
            val reached14 = r.mapNotNull { it.answersTo14 }
            val reachedTop = r.mapNotNull { it.answersToTop }
            sb.append(
                "SIM %-7s %-15s başarı ort %.3f medyan %.3f | değişim/100 %.1f, yön dönüşü/100 %.1f | 14'e: %%%d, medyan %s cevap | 30'a: %%%d, medyan %s cevap\n".format(
                    name, label, rates.average(), median(rates),
                    r.map { it.changesPer100 }.average(), r.map { it.reversalsPer100 }.average(),
                    reached14.size * 100 / r.size, median(reached14.map { it.toDouble() }).let { if (it.isNaN()) "-" else "%.0f".format(it) },
                    reachedTop.size * 100 / r.size, median(reachedTop.map { it.toDouble() }).let { if (it.isNaN()) "-" else "%.0f".format(it) },
                ),
            )
        }
        row("hepsi", results)
        for (g in Group.values()) row(g.label, results.filter { it.group == g })
        return sb.toString()
    }

    /** Her cevabı doğru oyuncu: 14'e ve tavana kaç turda (hızlı / hızlı değil). */
    private fun roundsTo(target: Int, fast: Boolean, rules: Rules): Int {
        var rounds = 0
        while (rules.level < target) {
            val start = rules.level
            repeat(MasteryRules.ROUND_QUESTIONS) { rules.answer(true) }
            rules.round(start, MasteryRules.ROUND_QUESTIONS, fast)
            rounds++
            check(rounds < 200)
        }
        return rounds
    }

    @Test
    fun yeniKurallarYuzdeSeksenCivari() {
        val results = simulate(1000, SEED) { NewRules(MasteryRules.ADAPT) }
        val mean = results.map { it.rate }.average()
        println(summary("yeni", results))
        assertTrue("ortalama başarı $mean", mean in 0.78..0.82)
        // Hatalı başlayan çocuk fazla itilmesin: öğrenmeyen ve yavaş grup ~%74 altına düşmesin.
        for (g in listOf(Group.NEVER, Group.SLOW)) {
            val rate = results.filter { it.group == g }.map { it.rate }.average()
            assertTrue("${g.label} $rate", rate >= 0.74)
        }
        // Salınım: 100 cevapta yön dönüşü eski kurallardan (~11) az; dengede yön dönüşü kaçınılmaz.
        assertTrue(results.map { it.reversalsPer100 }.average() < 9.0)
    }

    @Test
    fun hepsiDogruOyuncununTirmanisi() {
        val a = MasteryRules.ADAPT
        val fast14 = roundsTo(14, true, NewRules(a))
        val fastTop = roundsTo(MasteryLadder.TOP, true, NewRules(a))
        val slow14 = roundsTo(14, false, NewRules(a))
        val slowTop = roundsTo(MasteryLadder.TOP, false, NewRules(a))
        println(
            "TIRMANIS yeni: hızlı 14'e $fast14 / 30'a $fastTop, yavaş $slow14 / $slowTop | " +
                "mevcut: hızlı ${roundsTo(14, true, NewRules(CURRENT))} / ${roundsTo(MasteryLadder.TOP, true, NewRules(CURRENT))}, " +
                "yavaş ${roundsTo(14, false, NewRules(CURRENT))} / ${roundsTo(MasteryLadder.TOP, false, NewRules(CURRENT))} | " +
                "eski: hızlı ${roundsTo(14, true, OldRules())} / ${roundsTo(MasteryLadder.TOP, true, OldRules())}, " +
                "yavaş ${roundsTo(14, false, OldRules())} / ${roundsTo(MasteryLadder.TOP, false, OldRules())}",
        )
        // Hedef: hep doğru yavaş çocuk 14'e 5–7 turda, hızlı 3–4 turda.
        assertTrue("yavaş $slow14", slow14 in 5..7)
        assertTrue("hızlı $fast14", fast14 in 3..4)
    }

    /** Tam koşu: 10 000 oyuncu, eski ↔ mevcut ↔ yeni ve ayar taraması. Yalnız MASTERY_SIM ortam değişkeniyle. */
    @Test
    fun tamBenzetimVeAyarTaramasi() {
        assumeTrue(System.getenv("MASTERY_SIM") != null)
        val t0 = System.currentTimeMillis()
        println(summary("eski", simulate(10_000, SEED) { OldRules() }))
        println(summary("mevcut", simulate(10_000, SEED) { NewRules(CURRENT) }))
        println(summary("yeni", simulate(10_000, SEED) { NewRules(MasteryRules.ADAPT) }))
        println("SIM süre ${System.currentTimeMillis() - t0} ms")
        for (down in listOf(0.7, 0.75)) for (gap in listOf(5, 6)) for (runMin in listOf(0, 3, 4, 5, 6)) {
            for (runGap in listOf(2, 3)) for (bonus in listOf(0, 1)) {
                if (runMin == 0 && runGap == 3) continue
                val adapt = Adaptation(10, 0.9, down, gap, 0, runMin, runGap, bonus)
                val r = simulate(2000, SEED) { NewRules(adapt) }
                fun g(group: Group) = r.filter { it.group == group }.map { it.rate }.average()
                println(
                    "TARAMA down=$down gap=$gap run=$runMin/$runGap bonus=$bonus: başarı %.3f (hiç %.3f, yavaş %.3f, normal %.3f, uzman %.3f), değişim/100 %.1f, dönüş/100 %.1f, hep doğru 14'e yavaş %d hızlı %d".format(
                        r.map { it.rate }.average(), g(Group.NEVER), g(Group.SLOW), g(Group.NORMAL), g(Group.EXPERT),
                        r.map { it.changesPer100 }.average(), r.map { it.reversalsPer100 }.average(),
                        roundsTo(14, false, NewRules(adapt)), roundsTo(14, true, NewRules(adapt)),
                    ),
                )
            }
        }
    }

    private companion object {
        const val SEED = 2026
        const val ANSWERS = 200
        const val WARMUP = 20
        /** Mantıksal eğrinin dikliği: beceri − seviye = 1,4 iken p ≈ %80. */
        const val K = 1.0
        /** Önceki sürüm (pencere 10 / aralık 6, seri ve temiz tur artışı yok): karşılaştırma için. */
        val CURRENT = Adaptation(10, 0.9, 0.7, 6, 0, runMin = 0, cleanRoundBonus = 0)
    }
}
