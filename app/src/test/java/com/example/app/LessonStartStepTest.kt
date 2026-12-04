package com.example.app

import com.example.app.model.LessonItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Buluttan okunan ilerlemede sıradaki adımın soru seti id'si ([LessonItem.withStartStepResumed]). */
class LessonStartStepTest {

    private fun item(count: Int, current: Int, start: Int?, finish: Int? = start?.plus(count - 1)) = LessonItem(
        stableId = "x",
        type = LessonItem.TYPE_LESSON,
        title = "x",
        offset = 0,
        isCompleted = true,
        stepCount = count,
        currentStep = current,
        startStepNumber = start,
        finishStepNumber = finish,
    )

    @Test
    fun ilkAdimdaSablonDegeri() {
        assertEquals(8, item(3, 1, 8).withStartStepResumed(8).startStepNumber)
    }

    @Test
    fun sonrakiAdimlardaIlerler() {
        assertEquals(9, item(3, 2, 8).withStartStepResumed(8).startStepNumber)
        assertEquals(1201, item(2, 2, 1200).withStartStepResumed(1200).startStepNumber)
    }

    @Test
    fun tekrarCagirmakCiftArtisYapmaz() {
        val once = item(3, 3, 8).withStartStepResumed(8)
        assertEquals(10, once.withStartStepResumed(8).startStepNumber)
    }

    @Test
    fun adimSayisiniAsmaz() {
        assertEquals(10, item(3, 7, 8).withStartStepResumed(8).startStepNumber)
        assertEquals(8, item(3, 0, 8).withStartStepResumed(8).startStepNumber)
    }

    @Test
    fun finishStartaEsitOlsaDaAdimIlerler() {
        assertEquals(23, item(4, 2, 22, finish = 22).withStartStepResumed(22).startStepNumber)
    }

    @Test
    fun startStepNumberYoksaDokunmaz() {
        assertNull(item(3, 2, null).withStartStepResumed(null).startStepNumber)
    }
}
