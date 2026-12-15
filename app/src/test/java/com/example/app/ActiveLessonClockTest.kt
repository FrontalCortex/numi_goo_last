package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveLessonClockTest {

    @Test
    fun durmadanOnceSayilmaz() {
        val c = ActiveLessonClock(idleCapMs = 60_000)
        assertEquals(0L, c.touch(5_000))
        assertEquals(0L, c.stop(10_000))
        assertFalse(c.isRunning)
    }

    @Test
    fun dokunuslarArasiSureToplanir() {
        val c = ActiveLessonClock(idleCapMs = 60_000)
        c.start(0)
        var total = c.touch(10_000)
        total += c.touch(25_000)
        total += c.stop(40_000)
        assertEquals(40_000L, total)
    }

    @Test
    fun uzunBoslukTavanlaKirpilir() {
        val c = ActiveLessonClock(idleCapMs = 60_000)
        c.start(0)
        var total = c.touch(30_000)
        // Telefon 10 dakika ders ekranında bırakıldı.
        total += c.stop(630_000)
        assertEquals(90_000L, total)
    }

    @Test
    fun ikinciBaslamaSaatiSifirlamaz() {
        val c = ActiveLessonClock(idleCapMs = 60_000)
        c.start(0)
        c.start(20_000) // iç içe ders fragment'ı
        assertTrue(c.isRunning)
        assertEquals(30_000L, c.stop(30_000))
    }

    @Test
    fun geriGidenSaatEksiSaymaz() {
        val c = ActiveLessonClock(idleCapMs = 60_000)
        c.start(50_000)
        assertEquals(0L, c.stop(40_000))
    }
}
