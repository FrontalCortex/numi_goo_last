package com.example.app.mastery

import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Kuralsız toplama ustalık döngüsünün sayı dizisi üreticisi: sayılar sırayla gösterilir, çocuk
 * abaküste (0'dan başlayarak) toplar. Hiçbir sütunda kural (5'lik, 10'luk, boncuk) ya da elde
 * gerekmez: her sayı yalnızca boncuk EKLER.
 *
 * Bir sütunun durumu iki sayı: 5'lik boncuk (0/1) ve alt boncuklar (0..4). Bu yüzden bir sütunda
 * bütün dizinin toplamı 9'u geçemez. Rakamları sırayla seçmek toplamı hep 9'a itiyordu (1 basamakta
 * cevapların dörtte üçü 9); onun için her sütunda ÖNCE toplam seçiliyor (9'un payı [NINE_SHARE]),
 * sonra o toplamı veren kuralsız rakam sıralarından biri.
 *
 * Neden [com.example.app.MathOperationGenerator.generateSequence1Digits] değil: o yalnızca 1-2-5
 * ekliyor ve sütun 9 olunca ekrana "0" sayısı koyabiliyor.
 *
 * Saf mantık (Android yok); birim testi: MasterySequenceGeneratorTest.
 */
object MasterySequenceGenerator {

    /**
     * Bir dizide en çok bu kadar sayı olabilir: baş basamakta her sayı en az 1 olmalı, bu da 5'i
     * (1,1,1,1,5) geçince imkânsız.
     */
    const val MAX_COUNT = 5

    /** Aynı turda aynı dizi çıkmasın diye en çok bu kadar yeniden denenir. */
    private const val UNIQUE_ATTEMPTS = 20

    /** Baş olmayan sütunda sayılardan birine 0 koyma olasılığı (bir sayıda en çok bir 0). */
    private const val COLUMN_ZERO_CHANCE = 0.2

    /** Bir sütunun toplamının 9 olma payı; cevaplar 9 / 99 / 999'a yığılmasın. */
    private const val NINE_SHARE = 0.1

    /** Sayı adedi → sütun toplamı → o toplamı veren kuralsız rakam sıraları (hepsi 1..9). */
    private val columnsByCount = HashMap<Int, Map<Int, List<List<Int>>>>()

    /** [questions] adet birbirinden farklı dizi; her dizide [count] adet [digits] basamaklı sayı. */
    fun round(questions: Int, count: Int, digits: Int, random: Random = Random.Default): List<List<Int>> {
        val out = ArrayList<List<Int>>(questions)
        repeat(questions) {
            var next = sequence(count, digits, random)
            var attempt = 1
            while (next in out && attempt < UNIQUE_ATTEMPTS) {
                next = sequence(count, digits, random)
                attempt++
            }
            out += next
        }
        return out
    }

    fun sequence(count: Int, digits: Int, random: Random = Random.Default): List<Int> {
        require(count in 1..MAX_COUNT) { "count=$count" }
        require(digits in 1..6) { "digits=$digits" }
        val numbers = IntArray(count)
        val hasZero = BooleanArray(count)
        for (col in 0 until digits) { // 0 = en büyük basamak
            var zeroAt = -1
            if (col > 0 && count > 1 && random.nextDouble() < COLUMN_ZERO_CHANCE) {
                val free = (0 until count).filter { !hasZero[it] }
                if (free.isNotEmpty()) zeroAt = free.random(random)
            }
            val column = pickColumn(if (zeroAt >= 0) count - 1 else count, random).toMutableList()
            if (zeroAt >= 0) {
                column.add(zeroAt, 0)
                hasZero[zeroAt] = true
            }
            for (i in 0 until count) numbers[i] = numbers[i] * 10 + column[i]
        }
        return numbers.toList()
    }

    private fun pickColumn(count: Int, random: Random): List<Int> {
        val bySum = synchronized(columnsByCount) { columnsByCount.getOrPut(count) { columns(count) } }
        val nines = bySum[9]
        val others = bySum.filterKeys { it != 9 }.values.toList()
        if (others.isEmpty() || (nines != null && random.nextDouble() < NINE_SHARE)) {
            return nines!!.random(random)
        }
        // Karekök ağırlık: tek sırası olan toplam (1+1+1) sık tekrarlanmasın, kalabalık olan da boğmasın.
        var r = random.nextDouble() * others.sumOf { sqrt(it.size.toDouble()) }
        for (group in others) {
            r -= sqrt(group.size.toDouble())
            if (r < 0) return group.random(random)
        }
        return others.last().random(random)
    }

    private fun columns(count: Int): Map<Int, List<List<Int>>> {
        val out = HashMap<Int, MutableList<List<Int>>>()
        val digits = ArrayList<Int>(count)
        fun extend(upper: Int, lower: Int) {
            if (digits.size == count) {
                out.getOrPut(upper * 5 + lower) { ArrayList() }.add(digits.toList())
                return
            }
            for (d in 1..9) {
                val u = upper + d / 5
                val l = lower + d % 5
                if (u > 1 || l > 4) continue
                digits.add(d)
                extend(u, l)
                digits.removeAt(digits.lastIndex)
            }
        }
        extend(0, 0)
        return out
    }
}
