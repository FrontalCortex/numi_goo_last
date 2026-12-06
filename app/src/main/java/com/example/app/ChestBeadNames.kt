package com.example.app

import androidx.annotation.StringRes
import com.example.app.abacus.AbacusPreferences.BeadType

/**
 * Boncuğun görünen adı (sandıktan boncuk çıkınca başlığın altında: "Mors", "Bowling"...).
 *
 * NEDEN BURADA: adlar abaküs özelleştirme ekranının kartlarında (layout_tab1_bead_options)
 * zaten 4 dilde var; yeni çeviri açmak yerine aynı metinler kullanılıyor. Kart sırası
 * AbacusCustomizationFragment.PAID_BEAD_INFO ile aynı değil (ör. ANIMAL9 → 21), o yüzden
 * eşleme elle. `when` bütün BeadType'ları kapsıyor: yeni boncuk eklenirse derleme burada düşer.
 */
object ChestBeadNames {
    @StringRes
    fun nameRes(bead: BeadType): Int = when (bead) {
        BeadType.SOROBAN -> R.string.layout_tab1_bead_options_text_2
        BeadType.SOROBAN2 -> R.string.layout_tab1_bead_options_text_3
        BeadType.SOROBAN6 -> R.string.layout_tab1_bead_options_text_4
        BeadType.BOWLING -> R.string.layout_tab1_bead_options_text_5
        BeadType.BALL1 -> R.string.layout_tab1_bead_options_text_6
        BeadType.BALL3 -> R.string.layout_tab1_bead_options_text_7
        BeadType.BALL4 -> R.string.layout_tab1_bead_options_text_8
        BeadType.BALL5 -> R.string.layout_tab1_bead_options_text_9
        BeadType.BALL6 -> R.string.layout_tab1_bead_options_text_10
        BeadType.BALL7 -> R.string.layout_tab1_bead_options_text_11
        BeadType.BALL8 -> R.string.layout_tab1_bead_options_text_12
        BeadType.BALL9 -> R.string.layout_tab1_bead_options_text_13
        BeadType.BALL10 -> R.string.layout_tab1_bead_options_text_14
        BeadType.BALL11 -> R.string.layout_tab1_bead_options_text_15
        BeadType.BALL12 -> R.string.layout_tab1_bead_options_text_16
        BeadType.BALL13 -> R.string.layout_tab1_bead_options_text_17
        BeadType.BALL14 -> R.string.layout_tab1_bead_options_text_18
        BeadType.ANIMAL -> R.string.layout_tab1_bead_options_text_19
        BeadType.ANIMAL2 -> R.string.layout_tab1_bead_options_text_20
        BeadType.ANIMAL9 -> R.string.layout_tab1_bead_options_text_21
        BeadType.ANIMAL4 -> R.string.layout_tab1_bead_options_text_22
        BeadType.ANIMAL5 -> R.string.layout_tab1_bead_options_text_23
        BeadType.ANIMAL6 -> R.string.layout_tab1_bead_options_text_24
        BeadType.ANIMAL7 -> R.string.layout_tab1_bead_options_text_25
        BeadType.ANIMAL8 -> R.string.layout_tab1_bead_options_text_26
        BeadType.ANIMAL3 -> R.string.layout_tab1_bead_options_text_27
    }
}
