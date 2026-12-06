package com.example.app

import com.example.app.abacus.LessonRulesPanel.Table
import com.example.app.mastery.MasteryRulesTable
import com.example.app.mastery.MasteryUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ustalıkta sihirli değneğin tablosu ünitenin maratonundakiyle aynı mı. Maratonun haritadaki konumu
 * (`mapFragmentIndex`) ders şablonundan; şablon metinleri Android kaynağı istediği için konum,
 * `GlobalLessonData.createLessonItems` kaynağındaki `stableId` sırasından okunuyor.
 */
class MasteryRulesTableTest {

    /** Bölüm → o bölümün `stableId` listesi (şablondaki sırayla = `mapFragmentIndex`). */
    private val ids: Map<Int, List<String>> by lazy {
        val file = listOf("src/main/java/com/example/app/GlobalLessonData.kt", "app/src/main/java/com/example/app/GlobalLessonData.kt")
            .map(::File).first { it.exists() }
        val lines = file.readLines()
        val start = lines.indexOfFirst { it.contains("fun createLessonItems(partId : Int)") }
        check(start >= 0) { "createLessonItems bulunamadı" }
        val partHeader = Regex("""^\s{12}(\d+) -> listOf\(""")
        val stable = Regex("""stableId = "([^"]+)"""")
        val out = LinkedHashMap<Int, MutableList<String>>()
        var part = -1
        for (line in lines.drop(start)) {
            if (line.contains("else -> emptyList()")) break
            partHeader.find(line)?.let { part = it.groupValues[1].toInt(); out[part] = ArrayList() }
            if (part > 0) stable.find(line)?.let { out.getValue(part) += it.groupValues[1] }
        }
        out
    }

    private fun anchorIndex(unit: MasteryUnit): Int = ids.getValue(unit.partId).indexOf(unit.anchorId)

    private val expected: Map<MasteryUnit, Table> = mapOf(
        MasteryUnit.NUMBER_RECOGNITION to Table.NONE,
        MasteryUnit.ADDITION_DIRECT to Table.NONE,
        MasteryUnit.ADDITION_FIVE to Table.FIVE,
        MasteryUnit.ADDITION_TEN_SMALL to Table.TEN_FIVE,
        MasteryUnit.ADDITION_TEN_BIG to Table.TEN,
        MasteryUnit.ADDITION_BEAD to Table.BEAD,
        MasteryUnit.SUBTRACTION_DIRECT to Table.NONE,
        MasteryUnit.SUBTRACTION_FIVE to Table.FIVE,
        MasteryUnit.SUBTRACTION_TEN to Table.TEN_EXTRACTION,
        MasteryUnit.SUBTRACTION_BEAD to Table.BEAD_EXTRACTION,
    )

    @Test
    fun herUniteninTablosuMaratonunki() {
        for (unit in MasteryUnit.all) {
            val index = anchorIndex(unit)
            assertTrue("${unit.id}: çapa ${unit.anchorId} şablonda yok", index >= 0)
            val want = expected[unit] ?: Table.NONE // p3–p6: başlangıçta tablo yok, kitaptan seçilir
            assertEquals("${unit.id} (konum $index)", want, MasteryRulesTable.forUnit(unit, index))
            // Maratonda ne varsa: p3–p6 değnek + kitap seçicisi; p1 / p2 tablo varsa değnek (kuralsızda yok).
            val picker = unit.partId in 3..6
            assertEquals("${unit.id} seçici", picker, MasteryRulesTable.usesPicker(unit))
            assertEquals("${unit.id} değnek", picker || want != Table.NONE, MasteryRulesTable.hasWand(unit, index))
        }
        // Kuralsız p1 / p2: değnek yok.
        assertFalse(MasteryRulesTable.hasWand(MasteryUnit.ADDITION_DIRECT, anchorIndex(MasteryUnit.ADDITION_DIRECT)))
        assertFalse(MasteryRulesTable.hasWand(MasteryUnit.SUBTRACTION_DIRECT, anchorIndex(MasteryUnit.SUBTRACTION_DIRECT)))
    }

    @Test
    fun kurallarCikarmaBasligi() {
        assertTrue(MasteryRulesTable.fiveIsSubtraction(MasteryUnit.SUBTRACTION_FIVE))
        assertFalse(MasteryRulesTable.fiveIsSubtraction(MasteryUnit.ADDITION_FIVE))
        assertEquals(Table.NONE, MasteryRulesTable.forUnit(MasteryUnit.ADDITION_FIVE, -1))
    }
}
