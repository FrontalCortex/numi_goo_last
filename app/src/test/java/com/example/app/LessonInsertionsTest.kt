package com.example.app

import com.example.app.model.LessonItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Araya giren "5'lik Toplama Pekiştirme" dersi: mevcut kullanıcı ilerlemesi. */
class LessonInsertionsTest {

    private val i13 = "p1_i13_5_lik_toplama_kuralsiz_topla"
    private val i14 = "p1_i14_5_lik_toplama_3_4_basamakli"
    private val i15 = "p1_i15_unite_maratonu"

    private fun item(id: String, open: Boolean = false, done: Boolean = false) = LessonItem(
        stableId = id,
        type = LessonItem.TYPE_LESSON,
        title = id,
        offset = 0,
        isCompleted = open,
        stepCount = 2,
        currentStep = if (done) 2 else 1,
        stepIsFinish = done,
    )

    private fun list(vararg rest: LessonItem) =
        listOf(rest[0], item(LessonInsertions.FIVE_PRACTICE), rest[1], rest[2])

    private fun adapt(items: List<LessonItem>) =
        LessonInsertions.adaptExistingProgress(1, items, items.map { it.stableId }.toSet() - LessonInsertions.FIVE_PRACTICE)!!

    @Test
    fun i13eGelmemisKullanicidaSablonHali() {
        val r = adapt(list(item(i13, open = true), item(i14), item(i15)))
        assertFalse(r.items[1].isCompleted)
        assertFalse(r.items[2].isCompleted)
        // Yine de yazılıyor: uyarlama bir daha çalışmasın.
        assertEquals(listOf(LessonInsertions.FIVE_PRACTICE), r.changed.map { it.stableId })
    }

    @Test
    fun i14tekiKullanicidaYeniDersAcikI14AcikKalir() {
        // i14 yalnızca türetilmiş açık (kayıtta false) olsa da açık kalmalı.
        val r = adapt(list(item(i13, open = true, done = true), item(i14), item(i15)))
        assertTrue(r.items[1].isCompleted)
        assertFalse(r.items[1].stepIsFinish)
        assertTrue(r.items[2].isCompleted)
        assertEquals(listOf(LessonInsertions.FIVE_PRACTICE, i14), r.changed.map { it.stableId })
    }

    @Test
    fun i14uBitirmisKullanicidaYeniDersBitmis() {
        val r = adapt(list(item(i13, open = true, done = true), item(i14, open = true, done = true), item(i15, open = true)))
        assertTrue(r.items[1].stepIsFinish)
        assertEquals(listOf(true, true), r.items[1].stepCompletionStatus)
        assertEquals(2, r.items[1].currentStep)
    }

    @Test
    fun ogretmenGibiHerSeyiAcikHesaptaYeniDersAcik() {
        val r = adapt(list(item(i13, open = true), item(i14, open = true), item(i15, open = true)))
        assertTrue(r.items[1].isCompleted)
        assertFalse(r.items[1].stepIsFinish)
    }

    @Test
    fun dokumaniOlanKullaniciyaDokunulmaz() {
        val items = list(item(i13, open = true, done = true), item(i14), item(i15))
        assertNull(LessonInsertions.adaptExistingProgress(1, items, setOf(LessonInsertions.FIVE_PRACTICE)))
        assertNull(LessonInsertions.adaptExistingProgress(2, items, emptySet()))
    }

    @Test
    fun eskiSayisalAnahtarlarYeniDersiSaymaz() {
        val positions = LessonInsertions.legacyPositions(list(item(i13), item(i14), item(i15)))
        assertEquals(mapOf(i13 to 0, i14 to 1, i15 to 2), positions)
    }
}
