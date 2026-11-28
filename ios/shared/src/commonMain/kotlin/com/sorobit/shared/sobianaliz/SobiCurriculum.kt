package com.sorobit.shared.sobianaliz

// Kaynak: app/src/main/java/com/example/app/SobiContext.kt (SobiCurriculum) — birebir kopya.

/**
 * Öğretici numarasından çocuğun o ana kadar öğrendiği kurallar. Sobi henüz öğretilmemiş bir kuralı
 * anlatıp kafa karıştırmasın diye. Anahtarlar sunucudaki `chat.RULE_LABELS` ile ve ödevdeki kural
 * anahtarlarıyla aynı. Sıra derslerin sırası: o öğreticinin kendi kuralı da listede.
 */
object SobiCurriculum {

    private val ADD_DIRECT = listOf("add_direct")
    private val ADD_FIVE = ADD_DIRECT + "add_five"
    private val ADD_TEN = ADD_FIVE + "add_ten"
    private val ADD_BEAD = ADD_TEN + "add_bead"
    private val SUB_DIRECT = ADD_BEAD + "sub_direct"
    private val SUB_FIVE = SUB_DIRECT + "sub_five"
    private val SUB_TEN = SUB_FIVE + "sub_ten"
    private val SUB_BEAD = SUB_TEN + "sub_bead"

    fun taughtRules(tutorialNumber: Int): List<String> = when (tutorialNumber) {
        1, 100, 101 -> emptyList()            // sayıları abaküse yazmak
        2, 102, 103 -> ADD_DIRECT
        3, 4 -> ADD_FIVE
        5, 6, 104, 7, 105 -> ADD_TEN
        8, 9 -> ADD_BEAD
        10 -> SUB_DIRECT
        11, 1100 -> SUB_FIVE
        12, 13, 14, 999, 15 -> SUB_TEN
        16, 17 -> SUB_BEAD
        in 18..26 -> SUB_BEAD                 // çarpma dersleri: toplama ve çıkarma kuralları biliniyor
        else -> emptyList()
    }

    /**
     * "Bir örnek ver"in kuralı: öğreticinin kendi kuralı (listenin sonuncusu). Sayı yazma ve çarpma
     * derslerinde yok: orada toplama/çıkarma örneği dersle ilgisiz olurdu.
     */
    fun exampleRule(tutorialNumber: Int): String? =
        if (tutorialNumber in 18..26) null else taughtRules(tutorialNumber).lastOrNull()
}
