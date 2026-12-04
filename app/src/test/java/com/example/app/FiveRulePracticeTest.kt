package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "5'lik Toplama Pekiştirme" (1200, 1201) ve yumuşatılan i14 (16-18) soruları. */
class FiveRulePracticeTest {

    private class Column(val a: Int, val b: Int) {
        val needsFive = a % 5 + b % 5 >= 5
    }

    /** İki sayının ortak basamaklarındaki sütunlar. */
    private fun columns(op: MathOperation): List<Column> {
        val x = op.firstNumber.toString().reversed()
        val y = op.secondNumber.toString().reversed()
        return (0 until minOf(x.length, y.length)).map { Column(x[it] - '0', y[it] - '0') }
    }

    private fun digits(op: MathOperation) =
        op.firstNumber.toString().length to op.secondNumber.toString().length

    private fun check(id: Int, shapes: List<Pair<Int, Int>>, rate: Double) {
        repeat(500) {
            val ops = MapFragment.getLessonOperations(id)
            assertEquals(shapes, ops.map(::digits))
            val all = ops.flatMap(::columns)
            // Hiçbir sütun 9'u geçmiyor: 10'luk kural ve elde yok.
            assertTrue("$id: $ops", all.all { it.a + it.b <= 9 })
            val rules = all.filter { it.needsFive }
            assertEquals("$id: yoğunluk", rate, rules.size.toDouble() / all.size, 0.07)
            // Kural sütununda 5'lik kural gerçekten uygulanabiliyor (iki rakam da 1-4).
            assertTrue("$id: $ops", rules.all { it.a in 1..4 && it.b in 1..4 })
            assertEquals("$id: dört kardeş", setOf(1, 2, 3, 4), rules.map { it.b }.toSet())
        }
    }

    @Test
    fun pekistirmeBirinciAdim() = check(1200, List(4) { 1 to 1 } + List(4) { 2 to 2 }, 0.5)

    @Test
    fun pekistirmeBirinciAdimdaIkiGrupAyriAyriYariYariya() = repeat(500) {
        val ops = MapFragment.getLessonOperations(1200)
        assertEquals(2, ops.take(4).flatMap(::columns).count { it.needsFive })
        assertEquals(4, ops.drop(4).flatMap(::columns).count { it.needsFive })
    }

    @Test
    fun pekistirmeIkinciAdim() = check(
        1201,
        List(4) { 3 to 3 } + listOf(3 to 4, 4 to 3, 3 to 4, 4 to 3),
        0.5,
    )

    @Test
    fun i14Adimlari() {
        check(16, List(7) { 4 to 4 }, 0.5)
        check(17, listOf(4 to 4, 5 to 4, 4 to 4, 4 to 5, 4 to 4, 5 to 4), 0.5)
        check(18, listOf(4 to 4, 4 to 5, 5 to 4, 5 to 5, 4 to 4, 5 to 5), 0.5)
    }
}
