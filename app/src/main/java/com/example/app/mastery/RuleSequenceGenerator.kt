package com.example.app.mastery

import com.example.app.abacus.StepExplainer
import com.example.app.homework.AbacusRule
import com.example.app.homework.HomeworkOp
import kotlin.math.abs
import kotlin.random.Random

/**
 * Bir ünitenin soru kuralı: yalnız [target] ve kuralsız. Önceki ünitelerin kuralları gelmez
 * (10'luk ünitesinde 5'lik yok, boncuk ünitesinde ayrı 5'lik / 10'luk yok).
 *
 * Çıkarmada ([op] = SUB; Bölüm 2) dizi derslerdeki gibi: ilk sayı abaküse yazılır, sonrakilerin
 * HEPSİ çıkarılır (araya toplama girmez). Dizide çıkarılanlar eksi: [742, -315, -26].
 * Kuralsız çıkarmada ([target] = DIRECT) hedef pay yok: bütün hareketler zaten kuralsız.
 *
 * @param allowed  Bir sütun hareketinde (elde zinciri dahil, [StepExplainer.rulesUsed]) izinli kurallar.
 * @param tenRange 10'luk ünitelerinde, eldesiz 10'luk hareketin eklenen rakamı bu aralıkta olmalı
 *                 (i21: 1–5, i27: 6–9). Eldenin sola gönderdiği +1 bu sınıra girmiyor: elde zinciri
 *                 ("9'un üstüne 1") iki 10'luk ünitesinde de öğretiliyor. Çıkarmada kullanılmıyor.
 * @param op       Toplama ya da çıkarma.
 * @param maxFirstDigits Çıkarmada ilk sayının basamak tavanı; null: tavan yok. Körleme çıkarmada 2
 *                 (Bölüm 5 dersleri: ilk sayı 80–99, çıkarılanlar 2 basamak, yalnız birler ödünç alır;
 *                 MathOperationGenerator.generateSequenceExtraction*Rules).
 */
data class RuleSpec(
    val target: AbacusRule,
    val allowed: Set<AbacusRule>,
    val tenRange: IntRange? = null,
    val op: HomeworkOp = HomeworkOp.ADD,
    val maxFirstDigits: Int? = null,
) {
    /** Hedef pay gözetiliyor mu (kuralsız ünitede hayır: bütün hareketler zaten kuralsız). */
    val scored: Boolean get() = target != AbacusRule.DIRECT

    /** Elde ya da ödünç taşan kural (10'luk, boncuk): cevap / ilk sayı bir basamak fazla olabilir; abaküste en çok 4 basamak ([MasteryLadder.levelsFourDigits]). */
    val spills: Boolean get() = target == AbacusRule.TEN || target == AbacusRule.BEAD

    /** Ödünçlü çıkarma kuralı (10'luk ya da boncuk): soldaki sütundan 1 alınıyor. */
    val borrows: Boolean
        get() = op == HomeworkOp.SUB && (target == AbacusRule.TEN || target == AbacusRule.BEAD)

    /**
     * İlk sayının basamağı. Çıkarmada ödünçlü kurallar (10'luk, boncuk) bir basamak fazlası istiyor:
     * çıkarılanın en büyük basamağı da soldaki sütundan ödünç alabilsin (dersler de öyle: 2−1, 3−2,
     * 4−3 basamak; MathOperationGenerator.extractionGenerateMathOperation* / extractionBeadRules*).
     * [maxFirstDigits] varsa 1–2 basamakta onu geçmez (körlemede 2 basamakta ilk sayı da 2 basamak).
     */
    fun firstDigits(digits: Int): Int {
        val wanted = if (borrows) digits + 1 else digits
        // Tavan yalnız derslerdeki basamaklarda (≤ tavan); uzman körlemede (3 basamak) ilk sayı da bir fazla.
        return maxFirstDigits?.let { if (digits > it) wanted else minOf(wanted, maxOf(it, digits)) } ?: wanted
    }

    /**
     * Hedef pay bu sütundaki hareket üzerinden sayılır mı. Ödünçlü çıkarmada yalnız soldan ödünç
     * alabilen sütunlar (ilk sayının en büyük basamağının sağı): ilk sayı tavanlıyken (körleme, 2
     * basamak) onlar sütunu ödünç alamaz, payı yalnız birler sütunu taşır. Tavansızken (Bölüm 2)
     * çıkarılanın bütün sütunları sayılır, davranış aynı.
     */
    fun sharesMove(col: Int, digits: Int): Boolean = !borrows || col < firstDigits(digits) - 1

    companion object {
        val FIVE = RuleSpec(AbacusRule.FIVE, setOf(AbacusRule.DIRECT, AbacusRule.FIVE))
        val TEN_SMALL = RuleSpec(AbacusRule.TEN, setOf(AbacusRule.DIRECT, AbacusRule.TEN), 1..5)
        val TEN_BIG = RuleSpec(AbacusRule.TEN, setOf(AbacusRule.DIRECT, AbacusRule.TEN), 6..9)
        val BEAD = RuleSpec(AbacusRule.BEAD, setOf(AbacusRule.DIRECT, AbacusRule.BEAD))

        val SUB_DIRECT = RuleSpec(AbacusRule.DIRECT, setOf(AbacusRule.DIRECT), op = HomeworkOp.SUB)
        val SUB_FIVE = RuleSpec(AbacusRule.FIVE, setOf(AbacusRule.DIRECT, AbacusRule.FIVE), op = HomeworkOp.SUB)
        val SUB_TEN = RuleSpec(AbacusRule.TEN, setOf(AbacusRule.DIRECT, AbacusRule.TEN), op = HomeworkOp.SUB)
        val SUB_BEAD = RuleSpec(AbacusRule.BEAD, setOf(AbacusRule.DIRECT, AbacusRule.BEAD), op = HomeworkOp.SUB)

        /** Körleme çıkarma (Bölüm 5): ilk sayı en çok 2 basamak, derslerdeki gibi. */
        val BLIND_SUB_DIRECT = SUB_DIRECT.copy(maxFirstDigits = 2)
        val BLIND_SUB_FIVE = SUB_FIVE.copy(maxFirstDigits = 2)
        val BLIND_SUB_TEN = SUB_TEN.copy(maxFirstDigits = 2)
        val BLIND_SUB_BEAD = SUB_BEAD.copy(maxFirstDigits = 2)
    }
}

/**
 * Kurallı ünitelerin ustalık dizileri: sayılar sırayla gösterilir, çocuk abaküste 0'dan başlayarak
 * toplar. Her aday sayı [StepExplainer.explain] ile o anki toplamın üstüne konup sınıflandırılıyor;
 * izinsiz kural içeren aday atılıyor. Hedef kuralın payı seviyeyle artıyor ([targetShare]); ilk
 * sayı 0'a yazıldığı için kural içeremez, pay 2. sayıdan itibaren sayılıyor.
 *
 * Çıkarmada aday o anki toplamdan çıkarılıyor; sonuç 0 ya da eksi olamaz. İlk sayının rakamları
 * kurala yer açacak gibi seçiliyor ([firstNumber]).
 *
 * Tıkanırsa (hiç aday kalmazsa) dizi baştan kuruluyor. Saf mantık; birim testi
 * RuleSequenceGeneratorTest (ünite × seviye, binlerce örnek).
 */
object RuleSequenceGenerator {

    private const val ATTEMPTS = 60
    private const val CANDIDATES = 60
    /** Kaç tam dizi kurulup hedefe en yakını seçilir. */
    private const val CHOICES = 20
    private const val UNIQUE_ATTEMPTS = 20
    /** Baş olmayan basamağın 0 olma olasılığı (o sütunda hareket yok). */
    private const val ZERO_DIGIT = 0.12

    /** Çıkarmada ödünç veren fazladan baş basamak: 5 değil (5'ten 1 almak 5'lik kural). */
    private val BORROW_LEAD = listOf(1, 2, 3, 4, 6, 7, 8, 9)

    /**
     * İlk sayı tavanlıyken (körleme çıkarma, 2 basamakta ilk sayı da 2 basamak) baş basamak: hem
     * çıkarılanların onlar basamağına hem birlerin ödüncüne yer kalsın (Bölüm 5 dersleri 80–99).
     */
    private val LENDER_LEAD = listOf(6, 7, 8, 9, 9)

    /** Çıkarmanın ilk sayısında kurala bakmadan seçilen rakam payı: cevaplar tek kalıba oturmasın. */
    private const val FREE_DIGIT = 0.15

    /** Seviye 1'de %40, 14'te %60; uzman seviyelerde (15+) %60'ta kalır. */
    fun targetShare(level: Int): Double =
        0.4 + 0.2 * (level.coerceIn(1, MasteryLadder.BASE_TOP) - 1) / (MasteryLadder.BASE_TOP - 1)

    fun round(spec: RuleSpec, questions: Int, count: Int, digits: Int, level: Int, random: Random = Random.Default): List<List<Int>> {
        val out = ArrayList<List<Int>>(questions)
        repeat(questions) {
            var next = sequence(spec, count, digits, level, random)
            var attempt = 1
            while (next in out && attempt < UNIQUE_ATTEMPTS) {
                next = sequence(spec, count, digits, level, random)
                attempt++
            }
            out += next
        }
        return out
    }

    fun sequence(spec: RuleSpec, count: Int, digits: Int, level: Int, random: Random = Random.Default): List<Int> {
        require(count in 2..6) { "count=$count" }
        require(digits in 1..5) { "digits=$digits" }
        val share = targetShare(level)
        // Birkaç tam dizi kurulup hedef paya en yakın olan seçiliyor: ilk sayı sonraki kuralları
        // engelleyebiliyor (5'likte 5 boncuğu inik sütunda 5'lik artık çıkamaz), adım adım seçim yetmiyor.
        val aimDither = random.nextDouble()
        val bests = ArrayList<Built>()
        var bestScore = Double.MAX_VALUE
        var tries = 0
        var built = 0
        // Hiç dizi kurulamadıysa (uzman 4–5 basamakta seyrek) beş katına kadar denemeye devam.
        while ((tries < ATTEMPTS || (built == 0 && tries < ATTEMPTS * 5)) && built < CHOICES) {
            tries++
            val b = build(spec, count, digits, share, random) ?: continue
            built++
            val score = if (spec.scored) abs(b.targets - kotlin.math.floor(share * b.moves + aimDither)) else 0.0
            if (score < bestScore - 1e-9) {
                bests.clear()
                bestScore = score
            }
            if (abs(score - bestScore) < 1e-9) bests += b
        }
        // Eşit iyilerde önce cevap, sonra dizi seçiliyor: kurallar bazı cevapları çok sık üretiyor
        // (boncukta 14 / 19, 5'likte 9); her farklı cevaba eşit şans yığılmayı azaltıyor.
        if (bests.isNotEmpty()) return bests.groupBy { it.numbers.sum() }.values.random(random).random(random).numbers
        error("Ustalık dizisi kurulamadı: $spec count=$count digits=$digits")
    }

    /**
     * Bir sayının hareket özeti: payda sayılan hareket adedi ([RuleSpec.sharesMove]), hedef kurallı
     * hareket adedi ve hiç hareket var mı; izinsizse null.
     */
    internal data class Fit(val moves: Int, val targets: Int, val anyMove: Boolean)

    /** [number] pozitif, [digits] basamaklı; çıkarmada [total]'dan çıkarılır ([RuleSpec.op]). */
    internal fun fit(spec: RuleSpec, total: Long, number: Long, digits: Int): Fit? {
        val explanation = StepExplainer.explain(total, spec.op, number) ?: return null
        // Çıkarmada cevap 0 olmasın: boş abaküs cevap sayılmasın, sonraki çıkarma da imkânsız olur.
        if (explanation.result <= 0) return null
        var targets = 0
        var shared = 0
        for (move in explanation.moves) {
            if (!spec.allowed.containsAll(StepExplainer.rulesUsed(move))) return null
            if (move.rule == AbacusRule.TEN && spec.tenRange != null && move.x !in spec.tenRange) return null
            if (!spec.sharesMove(move.col, digits)) continue
            shared++
            if (move.rule == spec.target) targets++
        }
        return Fit(shared, targets, explanation.moves.isNotEmpty())
    }

    private class Built(val numbers: List<Int>, val moves: Int, val targets: Int)

    private fun build(spec: RuleSpec, count: Int, digits: Int, share: Double, random: Random): Built? {
        val numbers = ArrayList<Int>(count)
        numbers += firstNumber(spec, digits, random)
        val sign = if (spec.op == HomeworkOp.SUB) -1 else 1
        var total = numbers[0].toLong()
        var moves = 0
        var targets = 0
        for (i in 1 until count) {
            val pool = candidates(spec, digits, random)
            // Titreşimli yuvarlama: bu sayıda kaç hedef hareket istendiği, beklenen değeri pay olacak şekilde
            // rastgele tam sayıya yuvarlanıyor (en yakını seçmek kısa dizilerde hedefi hiç seçmiyordu).
            val dither = random.nextDouble()
            var best = Double.MAX_VALUE
            val bestOnes = ArrayList<Pair<Int, Fit>>()
            for (n in pool) {
                val f = fit(spec, total, n.toLong(), digits) ?: continue
                if (!f.anyMove) continue
                val aim = kotlin.math.floor(share * (moves + f.moves) - targets + dither)
                val score = if (spec.scored) abs(f.targets - aim) else 0.0
                when {
                    score < best - 1e-9 -> {
                        best = score
                        bestOnes.clear()
                        bestOnes += n to f
                    }
                    abs(score - best) < 1e-9 -> bestOnes += n to f
                }
            }
            if (bestOnes.isEmpty()) return null
            val (n, f) = bestOnes.random(random)
            numbers += sign * n
            total += sign * n
            moves += f.moves
            targets += f.targets
        }
        return Built(numbers, moves, targets)
    }

    /**
     * Aday sayılar. Uzman (4–5 basamak) taşmayan ünitelerde (kuralsız, 5'lik) elde / ödünç olmadığı için
     * her sütun ayrı ayrı sığmalı; tamamen rastgele adayların çok azı sığıyor. Adayların yarısı küçük
     * rakamlı (0–4, baş 1–4), yarısı yine rastgele. 1–14 (en çok 3 basamak) değişmedi.
     */
    private fun candidates(spec: RuleSpec, digits: Int, random: Random): List<Int> = when {
        digits == 1 -> (1..9).toList()
        digits >= 4 && !spec.spills -> List(CANDIDATES) {
            if (it % 2 == 0) smallNumber(digits, random) else randomNumber(digits, random)
        }.distinct()
        else -> List(CANDIDATES) { randomNumber(digits, random) }.distinct()
    }

    private fun smallNumber(digits: Int, random: Random): Int {
        var n = 0
        for (i in 0 until digits) n = n * 10 + random.nextInt(if (i == 0) 1 else 0, 5)
        return n
    }

    /**
     * Dizinin ilk sayısı. Toplamada sıradan rastgele sayı (0'a yazılıyor, kural yok). Çıkarmada sütun
     * rakamları kurala yer açacak gibi (derslerin üreticileriyle aynı fikir):
     * - kuralsız: 1–9, baş basamak 3–9 (iki-üç çıkarmaya yer kalsın);
     * - 5'lik: çoğunlukla 5–9 ("5 gider, kardeş gelir" ancak beşlik inikken; 9 tek basamakta cevabı çeşitlendiriyor);
     * - 10'luk: 0–8 (9'dan çıkarmak ödünç istemez), fazladan baş basamak 1–4 / 6–9;
     * - boncuk: çoğunlukla 1–4 (6–9 çıkarılırken kardeş 5'likle gelir), fazladan baş basamak 10'luktaki gibi.
     * Kurallı ünitelerde [FREE_DIGIT] payında rakam serbest.
     */
    private fun firstNumber(spec: RuleSpec, digits: Int, random: Random): Int {
        // Uzman (4–5 basamak) taşmayan toplama: elde yok, her sütun 9'u aşamaz; rastgele ilk sayı sonraki
        // sayılara yer bırakmıyor. Rakamlar 0–4 (baş 1–4): 5'lik geçişe de yer kalır.
        if (spec.op == HomeworkOp.ADD && digits >= 4 && !spec.spills) return smallNumber(digits, random)
        // Uzman boncuk toplama (4 basamak): boncuk kuralı beşliği inik sütunda çıkıyor; rastgele ilk
        // sayıyla pay 0,60'a yetişmiyordu. Baş olmayan rakamlar çoğunlukla 5–7 (%30 serbest).
        if (spec.op == HomeworkOp.ADD && digits >= 4 && spec.target == AbacusRule.BEAD) {
            var n = random.nextInt(1, 10)
            repeat(digits - 1) { n = n * 10 + if (random.nextDouble() < 0.3) random.nextInt(0, 10) else random.nextInt(5, 8) }
            return n
        }
        if (spec.op == HomeworkOp.ADD) return randomNumber(digits, random)
        val extra = spec.firstDigits(digits) > digits
        var n = if (extra) BORROW_LEAD.random(random) else 0
        for (i in 0 until digits) {
            val lead = i == 0 && !extra
            val digit = when {
                // İlk sayı tavanlı (körleme): baş basamak ödünç veren sütun, yüksek olsun; dersler 80–99.
                lead && spec.borrows -> LENDER_LEAD.random(random)
                spec.target == AbacusRule.DIRECT -> if (lead) random.nextInt(3, 10) else random.nextInt(1, 10)
                random.nextDouble() < FREE_DIGIT -> random.nextInt(if (lead) 1 else 0, 10)
                spec.target == AbacusRule.FIVE -> random.nextInt(5, 10)
                spec.target == AbacusRule.TEN -> random.nextInt(if (lead) 1 else 0, 9)
                else -> random.nextInt(1, 5)
            }
            n = n * 10 + digit
        }
        return n
    }

    private fun randomNumber(digits: Int, random: Random): Int {
        var n = random.nextInt(1, 10)
        repeat(digits - 1) { n = n * 10 + if (random.nextDouble() < ZERO_DIGIT) 0 else random.nextInt(1, 10) }
        return n
    }
}
