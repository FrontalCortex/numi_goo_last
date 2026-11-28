// Kaynak: Android app/src/main/java/com/example/app/AppLanguage.kt — textLanguage() karşılığı.
// Android cümleyi kodda kuran yerler (MistakeAnalyzer, SubStepExplainer) dili Locale.getDefault()'tan
// okuyor; ortak kodda uygulama dili yok, onun yerine bu tek ayar var. iOS: Metin.diliAyarla atar.
package com.sorobit.shared.sobianaliz

import com.sorobit.shared.OrtakDil

/**
 * Sobi hata analizinin metin dili: [MistakeAnalyzer] (teşhis, sütun ve kural adları) ile
 * [SubStepExplainer] (alt adım açıklamaları) buna bakar.
 *
 * Dört dil Android'den birebir: Türkçe, İngilizce ([SubStepExplainerEn]), Endonezce
 * ([SubStepExplainerId]) ve Arapça ([SubStepExplainerAr]). Endonezcenin eski kodu "in" "id" sayılır
 * (Android: AppLanguage.normalize). Tanınmayan değer Türkçe metin verir (Android'de İngilizce;
 * iOS'ta Metin.diliAyarla yalnızca açık dillerden birini atadığı için fark doğmaz).
 */
object SobiAnalizDili {
    const val TURKISH = "tr"
    const val ENGLISH = "en"
    const val INDONESIAN = "id"
    const val ARABIC = "ar"

    /** Dil kodu ("tr", "en", "id", "ar"; Android: AppLanguage.textLanguage()). Genel ayar [OrtakDil]'dedir; bu ad ona bağlıdır. */
    var language: String
        get() = OrtakDil.language
        set(value) {
            OrtakDil.language = value
        }

    /** Metin dalı: [TURKISH], [ENGLISH], [INDONESIAN] ya da [ARABIC]. */
    internal fun current(): String = when (val l = language) {
        ENGLISH, INDONESIAN, ARABIC -> l
        "in" -> INDONESIAN
        else -> TURKISH
    }

    internal fun english(): Boolean = current() == ENGLISH
}
