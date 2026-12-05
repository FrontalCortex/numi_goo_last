package com.example.app.mastery

import com.example.app.abacus.LessonRulesPanel

/**
 * Ustalık turunda sihirli değnek ve kural kitabı: ünitenin maratonunda ne varsa o. Saf mantık;
 * birim testi MasteryRulesTableTest. Tasarım: docs/UNITE_SONU_DONGUSU_TASARIM.md 22.
 *
 * - Bölüm 1 / 2 maratonları abaküslü ders ekranında ([com.example.app.AbacusFragment]): sabit tablo,
 *   eşikler oradaki `updateActiveRulesPanelTable` ile aynı (liste konumu, `mapFragmentIndex`). Ustalığın
 *   geçici ders kaydında konum yok; ünitenin maratonunun (çapası) konumu kullanılıyor. Kuralsızda düğme yok.
 * - Bölüm 3 (AbacusFragment, `globalPartId == 3`) ve 4–6 (BlindingLessonFragment `usesRulesTablePicker`):
 *   değnek + kural kitabı seçicisi; çocuk tabloyu kitaptan seçer, başlangıçta tablo yok.
 */
object MasteryRulesTable {

    /** Abaküslü dersin tablosu (AbacusFragment eşikleri); Bölüm 1 / 2 dışında yok. */
    fun forLesson(partId: Int, index: Int): LessonRulesPanel.Table = when {
        index > 30 && partId == 1 -> LessonRulesPanel.Table.BEAD
        index > 24 && partId == 1 -> LessonRulesPanel.Table.TEN
        index > 17 && partId == 1 -> LessonRulesPanel.Table.TEN_FIVE
        index >= 12 && partId == 1 -> LessonRulesPanel.Table.FIVE
        index > 15 && partId == 2 -> LessonRulesPanel.Table.BEAD_EXTRACTION
        index > 10 && partId == 2 -> LessonRulesPanel.Table.TEN_EXTRACTION
        index > 5 && partId == 2 -> LessonRulesPanel.Table.FIVE
        else -> LessonRulesPanel.Table.NONE
    }

    /** Maratonda değnek kitap seçicisiyle mi (Bölüm 3–6). */
    fun usesPicker(unit: MasteryUnit): Boolean = unit.partId in 3..6

    /**
     * Ünitenin sabit tablosu; [anchorIndex] maratonun haritadaki konumu. Seçicili ünitelerde NONE
     * (tablo kitaptan seçilir).
     */
    fun forUnit(unit: MasteryUnit, anchorIndex: Int): LessonRulesPanel.Table =
        if (usesPicker(unit) || anchorIndex < 0) LessonRulesPanel.Table.NONE else forLesson(unit.partId, anchorIndex)

    /** Değnek görünür mü: seçicili ünitede her zaman, diğerlerinde tablo varsa. */
    fun hasWand(unit: MasteryUnit, anchorIndex: Int): Boolean =
        usesPicker(unit) || forUnit(unit, anchorIndex) != LessonRulesPanel.Table.NONE

    /** 5'li tablonun başlığı çıkarma diliyle mi (Bölüm 2 / 5). */
    fun fiveIsSubtraction(unit: MasteryUnit): Boolean = unit.partId == 2 || unit.partId == 5
}
