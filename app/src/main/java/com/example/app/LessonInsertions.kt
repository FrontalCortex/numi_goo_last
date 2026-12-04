package com.example.app

import com.example.app.model.LessonItem

/**
 * Müfredatın ortasına SONRADAN eklenen dersler ve mevcut kullanıcıların ilerlemesinin onlara uyarlanması.
 *
 * İlerleme [LessonItem.stableId] ile saklanıyor, bu yüzden araya ders girmesi sonrakileri kaydırmaz.
 * İki şey yine de ele alınmalı:
 *  - eski, liste sırasıyla anahtarlanmış dokümanlar ([legacyPositions]);
 *  - kilit zinciri: bir ders öncekisi bitince açılıyor, yani i14'e gelmiş ya da geçmiş kullanıcının
 *    arkasında bitmemiş bir ders belirirdi ([adaptExistingProgress]).
 *
 * Saf mantık (Firebase ve Context yok), birim testi: LessonInsertionsTest.
 */
object LessonInsertions {

    /** "5'lik Toplama Pekiştirme": p1_i13 ile p1_i14 arasında (04.12.2026). */
    const val FIVE_PRACTICE = "p1_i13b_5_lik_pekistirme"
    private const val BEFORE_FIVE_PRACTICE = "p1_i13_5_lik_toplama_kuralsiz_topla"
    private const val AFTER_FIVE_PRACTICE = "p1_i14_5_lik_toplama_3_4_basamakli"

    /** Anahtarlar stableId'ye geçtikten sonra eklenen dersler: eski sayısal anahtarları hiç olmadı. */
    val ADDED = setOf(FIVE_PRACTICE)

    /** stableId → dersin eski (sıra tabanlı) anahtarlar yazılırken listede durduğu konum. */
    fun legacyPositions(template: List<LessonItem>): Map<String, Int> =
        template.map { it.stableId }
            .filterNot { it in ADDED }
            .withIndex()
            .associate { (index, id) -> id to index }

    class Result(
        val items: List<LessonItem>,
        /** Buluta yazılacak satırlar; yeni dersin satırı her zaman içinde (uyarlama bir kez çalışsın). */
        val changed: List<LessonItem>,
    )

    /**
     * Yeni dersin dokümanı bulutta YOKSA ([storedIds]) çalışır; null = yapılacak bir şey yok.
     * Yalnızca açar ve bitirir, hiçbir ilerlemeyi geri almaz.
     *
     *  - i14'ü ya da sonraki bir dersi bitirmiş: yeni ders BİTMİŞ sayılır. Açık ama bitmemiş bıraksaydık
     *    bölümü tamamlamış çocuğun haritasının ortasında yarım bir kart ve %100'ün altında bir yüzde çıkardı.
     *  - i13'ü bitirmiş, i14'te: yeni ders açık ama zorunlu değil; i14 de açık KALIR. i14'ün açıklığı
     *    yalnızca türetilmiş olabilir (kayıtta `isCompleted = false`), o yüzden burada yazılıyor —
     *    yoksa zincir araya giren bitmemiş derste kopar ve i14 kilitlenirdi.
     *  - i14 başka yoldan açık (onaylı öğretmen): yeni ders de açık.
     *  - daha gerideki: şablon hâli; sıra i13 → yeni ders → i14.
     */
    fun adaptExistingProgress(partId: Int, items: List<LessonItem>, storedIds: Set<String>): Result? {
        if (partId != 1 || FIVE_PRACTICE in storedIds) return null
        val at = items.indexOfFirst { it.stableId == FIVE_PRACTICE }
        val before = items.indexOfFirst { it.stableId == BEFORE_FIVE_PRACTICE }
        val after = items.indexOfFirst { it.stableId == AFTER_FIVE_PRACTICE }
        if (at < 0 || before < 0 || after < 0) return null

        val out = items.toMutableList()
        val previousFinished = items[before].stepIsFinish
        val next = items[after]
        val added = items[at]
        out[at] = when {
            items.drop(at + 1).any { it.stepIsFinish } -> added.copy(
                isCompleted = true,
                stepIsFinish = true,
                currentStep = added.stepCount,
                stepCompletionStatus = List(added.stepCount) { true },
                // Altın kart doğrudan gelsin; oynanmamış bir ders için bitiş animasyonu oynamasın.
                finalGoldVisualUnlocked = true,
            )
            previousFinished || next.isCompleted -> added.copy(isCompleted = true)
            else -> added
        }
        val changed = mutableListOf(out[at])
        if (previousFinished && !next.isCompleted) {
            out[after] = next.copy(isCompleted = true)
            changed += out[after]
        }
        return Result(out, changed)
    }
}
