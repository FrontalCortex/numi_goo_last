package com.example.app.mastery

import kotlin.random.Random

/**
 * Sayı tanıma ustalığının soruları (Bölüm 1 Ünite 1; maraton p1_i04: sayıyı abaküse kur). Her soru tek
 * sayılık "dizi" (`listOf(n)`); ders ekranı sayıyı gösterir, cevap abaküsteki değer. Saf mantık; test:
 * NumberRecognitionGeneratorTest.
 *
 * Baş olmayan basamağın 0 olma payı seviyeyle artar (%10 → %35): 405, 30 070 gibi boş çubuklu sayılar
 * tanımanın zor kısmı.
 */
object NumberRecognitionGenerator {

    private const val ZERO_START = 0.10
    private const val ZERO_END = 0.35
    private const val UNIQUE_ATTEMPTS = 30

    fun zeroShare(level: Int): Double =
        ZERO_START + (ZERO_END - ZERO_START) * (level.coerceIn(1, MasteryLadder.TOP) - 1) / (MasteryLadder.TOP - 1)

    /** [questions] adet birbirinden farklı (mümkünse) tek sayılık soru. */
    fun round(questions: Int, digits: Int, level: Int, random: Random = Random.Default): List<List<Int>> {
        val out = ArrayList<List<Int>>(questions)
        repeat(questions) {
            var next = number(digits, level, random)
            var attempt = 1
            while (listOf(next) in out && attempt < UNIQUE_ATTEMPTS) {
                next = number(digits, level, random)
                attempt++
            }
            out += listOf(next)
        }
        return out
    }

    fun number(digits: Int, level: Int, random: Random = Random.Default): Int {
        require(digits in 1..5) { "digits=$digits" }
        val zero = zeroShare(level)
        var n = random.nextInt(1, 10)
        repeat(digits - 1) { n = n * 10 + if (random.nextDouble() < zero) 0 else random.nextInt(1, 10) }
        return n
    }
}
