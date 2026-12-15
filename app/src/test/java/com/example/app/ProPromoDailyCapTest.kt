package com.example.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProPromoDailyCapTest {
    private val today = "2026-12-06"

    @Test fun `kayit yoksa gosterilebilir`() {
        assertTrue(ProPromoDailyCap.canShow(today, null, 0))
    }

    @Test fun `ayni gun 3 gosterimden sonra kapali`() {
        assertTrue(ProPromoDailyCap.canShow(today, today, 2))
        assertFalse(ProPromoDailyCap.canShow(today, today, 3))
        assertFalse(ProPromoDailyCap.canShow(today, today, 5))
    }

    @Test fun `gun degisince sayac sifirlanmis sayilir`() {
        assertTrue(ProPromoDailyCap.canShow(today, "2026-12-05", 3))
    }

    @Test fun `ozel ust sinir uygulanir`() {
        assertFalse(ProPromoDailyCap.canShow(today, today, 1, max = 1))
    }

    @Test fun `nextCount ayni gunde artar yeni gunde 1 olur`() {
        assertEquals(3, ProPromoDailyCap.nextCount(today, today, 2))
        assertEquals(1, ProPromoDailyCap.nextCount(today, "2026-12-05", 3))
        assertEquals(1, ProPromoDailyCap.nextCount(today, null, 0))
    }
}
