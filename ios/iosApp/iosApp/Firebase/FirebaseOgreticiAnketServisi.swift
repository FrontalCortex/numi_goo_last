import FirebaseAuth
import FirebaseFirestore
import Foundation

// Öğretici sonu anketinin metni, Firebase kipi (`UygulamaOrtami.secili == .firebase`). `OgreticiAnketServisi`'nin
// gerçek uygulaması; Android karşılığı TutorialQuestionPanelFragment.submitAndProceed (TutorialQuestionPanelFragment.kt:143-162):
//
//   questionPanelTutorial/{globalPartId}/{lessonId}/question3/text/{uid}  ← set {uid, text, choice}  (merge YOK)
//
// Kural: firestore.rules:758-761 (`create, update: if isSelf(uid)`; okuma ve silme kapalı). Yalnızca 😕 seçilip metin
// yazıldığında ve oturum varken çağrılır (OgreticiAnketModeli.gonderVeGec; misafirde `kullaniciKimligi` nil → yazılmaz,
// Android `uid == null` dalı). Seçim/atlama ölçüm olayları (lesson_survey_*) Analytics'e gider
// (OgreticiAnketOlcumu → Firebase/FirebaseOlcum.swift; toplama kapalıyken sahte). Hiçbir otomatik senaryo bu servisi çağırmaz; DEBUG test senaryosu açılışında yazım yapılmaz.
// Günlüğe metin, uid ve ders kimliği yazılmaz: yalnızca kısım, alan adları, süre, hata kodu.
final class FirebaseOgreticiAnketServisi: OgreticiAnketServisi {
    static let ortak: FirebaseOgreticiAnketServisi = FirebaseOgreticiAnketServisi()

    /// Öğretici ekranına verilecek servis: Firebase kipinde gerçek, sahte kipte ve galeride sahte.
    static func secili() -> OgreticiAnketServisi {
        if UygulamaOrtami.secili == .firebase {
            return FirebaseOgreticiAnketServisi.ortak
        }
        return SahteOgreticiAnketServisi.ortak
    }

    /// Android `auth.currentUser?.uid`.
    var kullaniciKimligi: String? {
        return Auth.auth().currentUser?.uid
    }

    /// Android `.set(mapOf("uid" to uid, "text" to text, "choice" to selectedChoice)).addOnCompleteListener`:
    /// `tamam` başarıda da hatada da bir kez, ana kuyrukta çağrılır.
    func metinGonder(partId: Int, dersKimligi: String, uid: String, metin: String, secim: Int, tamam: @escaping () -> Void) {
        #if DEBUG
        if let senaryo = FirebaseTestSenaryosu.istenen {
            FirebaseVeri.yaz("anket metni atlandı: test senaryosu (\(senaryo)) açılışında questionPanelTutorial yazılmaz")
            DispatchQueue.main.async { tamam() }
            return
        }
        #endif
        let ref: DocumentReference = Firestore.firestore()
            .collection("questionPanelTutorial")
            .document(String(partId))
            .collection(dersKimligi)
            .document("question3")
            .collection("text")
            .document(uid)
        let alanlar: [String: Any] = ["uid": uid, "text": metin, "choice": secim]
        let baslangic: Date = Date()
        ref.setData(alanlar) { hata in
            DispatchQueue.main.async {
                if let h = hata {
                    FirebaseVeri.yaz("anket metni HATA questionPanelTutorial/\(partId)/…/question3/text/{uid} \(FirebaseVeri.hataKodu(h, ayrinti: true)) \(FirebaseVeri.ms(baslangic)) ms")
                } else {
                    FirebaseVeri.yaz("anket metni yazıldı questionPanelTutorial/\(partId)/…/question3/text/{uid} (set) alanlar: \(FirebaseVeri.yazilanAlanlar(alanlar)) \(FirebaseVeri.ms(baslangic)) ms")
                }
                tamam()
            }
        }
    }
}
