import Foundation

// Sağdan sola dillerde (Arapça) aynalanan yön bildiren görseller. Android'de bu çizimlerin vektörlerinde
// android:autoMirrored="true" vardır (app/src/main/res/drawable*/); iOS'ta karşılığı görüntüye
// `.flipsForRightToLeftLayoutDirection(true)` vermektir. Bu değiştirici ortamdaki layoutDirection'a
// bakar: abaküs, sayı ve işlem alanları `.leftToRight`'a sabitlendiği için onların içindeki oklar çevrilmez.
//
// Görsel adı sabitse doğrudan `.flipsForRightToLeftLayoutDirection(true)` yazılır; ad değişkenden
// geliyorsa (ör. ProfilUstCubuk.simge, harita kartının durum simgesi) `YonluGorsel.aynalanir(ad)` kullanılır.
enum YonluGorsel {
    /// Android autoMirrored="true" olan çizimlerin adları.
    static let aynalananlar: Set<String> = [
        "back_button",
        "back_circle_button",
        "dualingo_arrow_ic",
        "forward_button",
        "ic_arrow_back",
        "ic_back_arrow",
        "ic_lesson_card_chevron",
        "ic_review_chevron_left",
        "ic_tutorial_back_arrow",
        "send_ic",
    ]

    static func aynalanir(_ ad: String) -> Bool {
        return aynalananlar.contains(ad)
    }
}
