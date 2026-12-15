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

    /** "10'luk Toplama Pekiştirme": p1_i18 ile p1_i19 arasında (04.12.2026). */
    const val TEN_PRACTICE = "p1_i18b_10_luk_pekistirme"

    private class Insertion(val added: String, val before: String, val after: String)

    /** Hepsi part 1'de. Müfredattaki sırayla. */
    private val insertions = listOf(
        Insertion(
            added = FIVE_PRACTICE,
            before = "p1_i13_5_lik_toplama_kuralsiz_topla",
            after = "p1_i14_5_lik_toplama_3_4_basamakli",
        ),
        Insertion(
            added = TEN_PRACTICE,
            before = "p1_i18_10_luk_toplama_elde_mantigi",
            after = "p1_i19_10_luk_toplama_3_basamakli",
        ),
    )

    /** Anahtarlar stableId'ye geçtikten sonra eklenen dersler: eski sayısal anahtarları hiç olmadı. */
    val ADDED: Set<String> = insertions.map { it.added }.toSet()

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
     * Araya giren her ders için, dokümanı bulutta YOKSA ([storedIds]) çalışır; null = yapılacak bir şey
     * yok. Yalnızca açar ve bitirir, hiçbir ilerlemeyi geri almaz. "Önceki" = araya girilen yerin
     * öncesi (i13 / i18), "sonraki" = sonrası (i14 / i19):
     *
     *  - sonrakini ya da daha ilerideki bir dersi bitirmiş: yeni ders BİTMİŞ sayılır. Açık ama bitmemiş
     *    bıraksaydık bölümü tamamlamış çocuğun haritasının ortasında yarım bir kart ve %100'ün altında bir
     *    yüzde çıkardı.
     *  - öncekini bitirmiş, sonrakinde: yeni ders açık ama zorunlu değil; sonraki de açık KALIR. Onun
     *    açıklığı yalnızca türetilmiş olabilir (kayıtta `isCompleted = false`), o yüzden burada yazılıyor —
     *    yoksa zincir araya giren bitmemiş derste kopar ve ders kilitlenirdi.
     *  - sonraki başka yoldan açık (onaylı öğretmen): yeni ders de açık.
     *  - daha gerideki: şablon hâli; sıra önceki → yeni ders → sonraki.
     */
    fun adaptExistingProgress(partId: Int, items: List<LessonItem>, storedIds: Set<String>): Result? {
        if (partId != 1) return null
        val out = items.toMutableList()
        val changed = mutableListOf<LessonItem>()
        for (insertion in insertions) {
            if (insertion.added in storedIds) continue
            val at = out.indexOfFirst { it.stableId == insertion.added }
            val before = out.indexOfFirst { it.stableId == insertion.before }
            val after = out.indexOfFirst { it.stableId == insertion.after }
            if (at < 0 || before < 0 || after < 0) continue

            val previousFinished = out[before].stepIsFinish
            val next = out[after]
            val added = out[at]
            out[at] = when {
                out.drop(at + 1).any { it.stepIsFinish } -> added.copy(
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
            changed += out[at]
            if (previousFinished && !next.isCompleted) {
                out[after] = next.copy(isCompleted = true)
                changed += out[after]
            }
        }
        return if (changed.isEmpty()) null else Result(out, changed)
    }
}
