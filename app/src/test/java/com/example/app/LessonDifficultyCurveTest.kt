package com.example.app

import com.example.app.abacus.StepExplainer
import com.example.app.homework.AbacusMoves
import com.example.app.homework.AbacusRule
import com.example.app.homework.HomeworkOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ana yolun "testere dişi" zorluk eğrisi (04.12.2026): i08, i09, i12, i13, i17, i18, i18b, i19 soru
 * setlerinde basamak sayısı, kural yoğunluğu ve yalnızca öğrenilmiş kuralların çıkması.
 */
class LessonDifficultyCurveTest {

    private val direct = setOf(AbacusRule.DIRECT)
    private val upToFive = setOf(AbacusRule.DIRECT, AbacusRule.FIVE)
    private val upToTen = setOf(AbacusRule.DIRECT, AbacusRule.FIVE, AbacusRule.TEN)

    private fun digits(op: MathOperation) =
        op.firstNumber.toString().length to op.secondNumber.toString().length

    /** İki sayının ortak basamaklarındaki sütunların kuralı (eldeler hariç). */
    private fun columnRules(op: MathOperation): List<AbacusRule> {
        val x = op.firstNumber.toString().reversed()
        val y = op.secondNumber.toString().reversed()
        return (0 until minOf(x.length, y.length))
            .filter { y[it] != '0' }
            .map { AbacusMoves.classifyAdd(x[it] - '0', y[it] - '0') }
    }

    /** Sorunun abaküste istediği bütün kurallar, elde zinciri dahil. */
    private fun allRules(op: MathOperation): Set<AbacusRule> {
        val explanation = StepExplainer.explain(
            op.firstNumber!!.toLong(), HomeworkOp.ADD, op.secondNumber!!.toLong(),
        )!!
        return explanation.moves.flatMap { StepExplainer.rulesUsed(it) }.toSet()
    }

    private fun check(
        id: Int,
        shapes: List<Pair<Int, Int>>,
        allowed: Set<AbacusRule>,
        rule: AbacusRule? = null,
        rate: Double = 0.0,
    ) {
        repeat(300) {
            val ops = MapFragment.getLessonOperations(id)
            assertEquals("$id: $ops", shapes, ops.map(::digits))
            ops.forEach { assertTrue("$id: $it ${allRules(it)}", allowed.containsAll(allRules(it))) }
            if (rule != null) {
                val columns = ops.flatMap(::columnRules)
                val actual = columns.count { it == rule }.toDouble() / columns.size
                assertEquals("$id: yoğunluk $ops", rate, actual, 0.03)
            }
        }
    }

    @Test
    fun i08IkiIsinmaSonraUcBasamak() =
        check(1010, List(2) { 3 to 2 } + List(6) { 3 to 3 }, direct)

    @Test
    fun i09UzunlukKademeli() {
        check(1013, List(4) { 4 to 3 } + List(4) { 4 to 4 }, direct)
        check(1014, List(3) { 4 to 4 } + List(3) { 5 to 4 } + List(2) { 5 to 5 }, direct)
    }

    @Test
    fun i12IkinciVeUcuncuAdim() {
        check(9, List(4) { 1 to 1 } + List(6) { 2 to 1 }, upToFive, AbacusRule.FIVE, 0.5)
        check(10, List(10) { 2 to 2 }, upToFive, AbacusRule.FIVE, 0.5)
    }

    @Test
    fun i13IkidenUcBasamaga() {
        check(12, List(8) { 2 to 2 }, upToFive, AbacusRule.FIVE, 0.5)
        check(
            13,
            listOf(2 to 2, 2 to 2, 3 to 2, 2 to 3, 3 to 2, 2 to 3, 3 to 3, 3 to 3),
            upToFive, AbacusRule.FIVE, 0.5,
        )
        check(14, List(8) { 3 to 3 }, upToFive, AbacusRule.FIVE, 0.5)
    }

    @Test
    fun i17BirinciAdimYalnizTekBasamakOnluk() {
        val ops = MapFragment.getLessonOperations(20)
        assertEquals(10, ops.size)
        assertEquals(ops.size, ops.distinct().size)
        ops.forEach {
            assertEquals(1 to 1, digits(it))
            assertEquals("$it", listOf(AbacusRule.TEN), columnRules(it))
            assertTrue("$it: 1-5 eklenir", it.secondNumber!! in 1..5)
        }
    }

    @Test
    fun i17IkinciAdimIkiBasamakli() = repeat(300) {
        val ops = MapFragment.getLessonOperations(21)
        assertEquals(9, ops.size)
        ops.forEach {
            assertEquals(2, it.firstNumber.toString().length)
            assertTrue("$it ${allRules(it)}", upToTen.containsAll(allRules(it)))
            assertTrue("$it", AbacusRule.TEN in allRules(it))
        }
        listOf(80 to 50, 29 to 3).forEach { (a, b) -> assertTrue(MathOperation(a, "+", b) in ops) }
    }

    private fun carrySet(id: Int, tens: Int, carryRule: AbacusRule) = repeat(300) {
        val ops = MapFragment.getLessonOperations(id)
        assertEquals(8, ops.size)
        assertEquals(8, ops.distinct().size)
        ops.forEach {
            assertEquals("$it", tens, it.firstNumber!! / 10)
            assertEquals("$it", listOf(AbacusRule.TEN), columnRules(it))
            // Elde onlar sütununda: 4'e 5'lik, 9'a yeniden 10'luk.
            assertTrue("$it ${allRules(it)}", carryRule in allRules(it))
            assertTrue("$it", upToTen.containsAll(allRules(it)))
        }
    }

    @Test
    fun i18BirinciAdimEldeBeslik() = carrySet(24, 4, AbacusRule.FIVE)

    @Test
    fun i18IkinciAdimZincirOnluk() {
        carrySet(25, 9, AbacusRule.TEN)
        repeat(100) {
            MapFragment.getLessonOperations(25).forEach { assertTrue(AbacusRule.FIVE !in allRules(it)) }
        }
    }

    @Test
    fun i18UcuncuAdimKarisikVeIkiKolay() = repeat(300) {
        val ops = MapFragment.getLessonOperations(26)
        assertEquals(8, ops.size)
        val tens = ops.map { it.firstNumber!! / 10 }
        assertEquals(3, tens.count { it == 4 })
        assertEquals(3, tens.count { it == 9 })
        assertTrue("ilk soru kolay: $ops", tens.first() !in listOf(4, 9))
        ops.forEach { assertTrue("$it", upToTen.containsAll(allRules(it))) }
    }

    @Test
    fun onlukPekistirme() {
        check(1202, List(8) { 2 to 2 }, upToTen, AbacusRule.TEN, 0.5)
        check(1203, List(8) { 3 to 3 }, upToTen, AbacusRule.TEN, 0.5)
    }

    @Test
    fun i19YogunlukAdimAdimYukselir() {
        check(28, List(8) { 3 to 3 }, upToTen, AbacusRule.TEN, 13.0 / 24)
        check(29, List(8) { 3 to 3 }, upToTen, AbacusRule.TEN, 0.75)
        check(30, List(8) { 3 to 3 }, upToTen, AbacusRule.TEN, 1.0)
    }

    @Test
    fun onlukKarisimdaYalnizBirBesEklenirVeButunKardeslerGelir() = repeat(300) {
        val added = MapFragment.getLessonOperations(1203).flatMap { op ->
            val x = op.firstNumber.toString().reversed()
            val y = op.secondNumber.toString().reversed()
            x.indices.filter { AbacusMoves.classifyAdd(x[it] - '0', y[it] - '0') == AbacusRule.TEN }
                .map { y[it] - '0' }
        }
        assertEquals(setOf(1, 2, 3, 4, 5), added.toSet())
    }
}
