package com.example.app.mastery

import com.example.app.MathOperation
import kotlin.math.exp
import kotlin.random.Random

/**
 * Bir çarpanın biçimi: basamak başına izinli rakamlar (baştaki basamak ilk). Derslerin üreticilerindeki
 * aralıkların aynısı ([com.example.app.MathOperationGenerator.multiplication*]); o üreticiler
 * `kotlin.random`'un varsayılanını kullanıyor ve tohum almıyor, bu yüzden burada yeniden yazıldı.
 */
data class NumberShape(val positions: List<IntRange>) {
    val digits: Int get() = positions.size

    fun contains(n: Int): Boolean {
        val s = n.toString()
        return s.length == digits && s.indices.all { s[it] - '0' in positions[it] }
    }
}

/** Bir ders üreticisinin çarpma biçimi: a × b. */
data class MulStage(val name: String, val a: NumberShape, val b: NumberShape) {
    fun contains(op: MathOperation): Boolean =
        op.operator == "x" && op.firstNumber?.let(a::contains) == true && op.secondNumber?.let(b::contains) == true

    companion object {
        private fun shape(vararg r: IntRange) = NumberShape(r.toList())

        /** multiplicationLessFive: onlar 1–5, birler 0–5 × 2–5. */
        val LESS_FIVE = MulStage("less_five", shape(1..5, 0..5), shape(2..5))
        /** multiplicationLessFiveFull: rakamlar 5–9 × 5–9. */
        val LESS_FIVE_FULL = MulStage("less_five_full", shape(5..9, 5..9), shape(5..9))
        /** multiplicationFull: 10–99 × 2–9. */
        val FULL = MulStage("full", shape(1..9, 0..9), shape(2..9))
        /** multiplicationTwo: onlar 1–4, birler 0–4 × onlar 2–4, birler 0–4. */
        val TWO = MulStage("two", shape(1..4, 0..4), shape(2..4, 0..4))
        /** multiplicationTwoFull: 10–99 × 10–99. */
        val TWO_FULL = MulStage("two_full", shape(1..9, 0..9), shape(1..9, 0..9))
        /** multiplicationThreeFull: 100–999 × 2–9. */
        val THREE_FULL = MulStage("three_full", shape(1..9, 0..9, 0..9), shape(2..9))
        /** multiplicationThreeTwoFive: rakamlar ≤5 (yüzler 1–5) × 10–55. */
        val THREE_TWO_FIVE = MulStage("three_two_five", shape(1..5, 0..5, 0..5), shape(1..5, 0..5))
        /** multiplicationThreeTwoFull: 100–999 × 10–99. */
        val THREE_TWO_FULL = MulStage("three_two_full", shape(1..9, 0..9, 0..9), shape(1..9, 0..9))
    }
}

/**
 * Çarpma ünitesinin soru kuralı: derslerdeki üretici sırası ([stages], kolaydan zora). Gizli seviye
 * bantlara bölünüyor: 1 biçim → tek bant (1–14); 2 biçim → 1–7, 8–14; 3 biçim → 1–4, 5–9, 10–14
 * (toplama merdivenindeki bantlarla aynı). Bant içinde rakamlar seviyeyle büyüyor ve 0 seyreliyor
 * ([MultiplicationMasteryGenerator.tilt]); tek biçimli (kolay) ünitelerin ilerlemesi yalnız bundan.
 */
data class MulSpec(val stages: List<MulStage>) {
    init {
        require(stages.size in 1..3) { "stages=${stages.size}" }
    }

    /** [level] seviyesinin bandı ve bant içindeki konumu (0 = bant başı, 1 = bant sonu). */
    fun band(level: Int): Pair<Int, Double> {
        // Biçim bantları 14'te biter; uzman seviyeler (15+) son bantta, zorluk hedef süreden ([targetMs]).
        val l = level.coerceIn(1, MasteryLadder.BASE_TOP)
        val starts = when (stages.size) {
            1 -> listOf(1)
            2 -> listOf(1, 8)
            else -> listOf(1, 5, 10)
        }
        val i = starts.indexOfLast { l >= it }
        val start = starts[i]
        val end = (starts.getOrNull(i + 1) ?: (MasteryLadder.BASE_TOP + 1)) - 1
        return i to if (end == start) 1.0 else (l - start).toDouble() / (end - start)
    }

    fun stageAt(level: Int): MulStage = stages[band(level).first]

    companion object {
        val P3_2X1 = MulSpec(listOf(MulStage.LESS_FIVE, MulStage.LESS_FIVE_FULL, MulStage.FULL))
        val P3_2X2 = MulSpec(listOf(MulStage.TWO, MulStage.TWO_FULL))
        val P3_3X1 = MulSpec(listOf(MulStage.THREE_FULL))
        val P3_3X2 = MulSpec(listOf(MulStage.THREE_TWO_FIVE, MulStage.THREE_TWO_FULL))
        val P6_2X1_EASY = MulSpec(listOf(MulStage.LESS_FIVE))
        val P6_2X1_HARD = MulSpec(listOf(MulStage.LESS_FIVE_FULL, MulStage.FULL))
        val P6_2X2_EASY = MulSpec(listOf(MulStage.TWO))
        val P6_2X2_HARD = MulSpec(listOf(MulStage.TWO_FULL))
    }
}

/**
 * Çarpma ustalığının soruları: tur 5 [MathOperation] (a "x" b), dizi değil. Zorluk derslerdeki biçimden
 * (bant) ve bant içinde rakam ağırlığından geliyor; süre yok (docs/UNITE_SONU_DONGUSU_TASARIM.md 18).
 * Saf mantık; birim testi MultiplicationMasteryGeneratorTest.
 */
object MultiplicationMasteryGenerator {

    private const val UNIQUE_ATTEMPTS = 50

    /** Bant başında küçük rakam ağırlıklı, bant sonunda büyük rakam ağırlıklı (0 en küçük, seyreliyor). */
    private const val TILT_START = -0.6
    private const val TILT_END = 1.0

    /**
     * Çarpma merdiveni: [MasteryLadder.TOP] seviye, adet 1 (tek soru), aralık yok (flaş değil). [MasteryLadder.Level.digits]
     * yalnız ölçüm metni için: o seviyedeki biçimin ilk çarpanının basamağı.
     */
    fun ladder(spec: MulSpec): List<MasteryLadder.Level> =
        (1..MasteryLadder.TOP).map { MasteryLadder.Level(it, 1, spec.stageAt(it).a.digits, 0L, targetMs(spec, it)) }

    /** Basamak çarpımı başına hedef süre: 1–14'te 4000 ms, 15–30'da 4000 → 2000 ms. */
    private const val TARGET_PER_PRODUCT_MS = 4000L
    private const val TARGET_PER_PRODUCT_TOP_MS = 2000L

    /**
     * Soru başına hedef süre: biçimin basamak çarpımı sayısı (a basamak × b basamak) × basamak başına
     * süre. 14'e kadar yalnız hızlı tırmanış ölçüsü (kurallar değişmedi); 15+'da seviyeyle kısalıyor ve
     * yavaş cevap seviye artışını durduruyor ([MasteryRules.applyAnswer]).
     */
    fun targetMs(spec: MulSpec, level: Int): Long {
        val stage = spec.stageAt(level)
        val products = stage.a.digits * stage.b.digits
        val over = (level - MasteryLadder.BASE_TOP).coerceIn(0, MasteryLadder.TOP - MasteryLadder.BASE_TOP)
        val perProduct = TARGET_PER_PRODUCT_MS -
            (TARGET_PER_PRODUCT_MS - TARGET_PER_PRODUCT_TOP_MS) * over / (MasteryLadder.TOP - MasteryLadder.BASE_TOP)
        return products * perProduct
    }

    /** Rakam ağırlığının eğimi: bant içinde [TILT_START] → [TILT_END]. */
    fun tilt(spec: MulSpec, level: Int): Double {
        val t = spec.band(level).second
        return TILT_START + (TILT_END - TILT_START) * t
    }

    /** Birbirinden farklı [questions] soru. */
    fun round(spec: MulSpec, level: Int, questions: Int, random: Random = Random.Default): List<MathOperation> {
        val out = ArrayList<MathOperation>(questions)
        repeat(questions) {
            var next = question(spec, level, random)
            var attempt = 1
            while (next in out && attempt < UNIQUE_ATTEMPTS) {
                next = question(spec, level, random)
                attempt++
            }
            out += next
        }
        return out
    }

    fun question(spec: MulSpec, level: Int, random: Random = Random.Default): MathOperation {
        val stage = spec.stageAt(level)
        val tilt = tilt(spec, level)
        return MathOperation(number(stage.a, tilt, random), "x", number(stage.b, tilt, random))
    }

    private fun number(shape: NumberShape, tilt: Double, random: Random): Int =
        shape.positions.fold(0) { acc, range -> acc * 10 + digit(range, tilt, random) }

    /** [range] içinden ağırlıklı rakam: ağırlık exp(eğim × konum), konum 0 (en küçük) … 1 (en büyük). */
    private fun digit(range: IntRange, tilt: Double, random: Random): Int {
        if (range.first == range.last) return range.first
        val span = (range.last - range.first).toDouble()
        val weights = range.map { exp(tilt * (it - range.first) / span) }
        var r = random.nextDouble() * weights.sum()
        for ((i, w) in weights.withIndex()) {
            r -= w
            if (r < 0) return range.first + i
        }
        return range.last
    }
}
