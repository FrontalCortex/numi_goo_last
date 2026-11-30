import FirebaseAuth
import FirebaseFirestore
import FirebaseFunctions
import Foundation
import Shared

// Firebase kipinin (`-ortam firebase`) YAZAN işlemleri, Aşama C (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 7).
// Bu dosya: ayar bayrakları, callable yardımcısı, ders ilerlemesi yazıcısı (LessonProgressSink) ve ders sonu
// kayıtları (lessonSuccessRateState, lessonMilestones). Diğer yazanlar Firebase/FirebaseOyunServisleri.swift'te.
//
// Kurallar (Android ile birebir; app/ yalnızca okundu):
//   - Alan adları, belge yolları ve istek gövdeleri ortak koddan (Android'in kopyası) gelir; Swift yalnızca G/Ç yapar.
//   - Kotlin kutuları yazmadan önce Swift türlerine çevrilir (FirebaseVeri.yazimIcin): boolean alanlar Firestore'a
//     ve Cloud Functions'a gerçekten boolean gider.
//   - Günlüğe değer yazılmaz: belge yolu kalıbı (uid yerine "{uid}"), alan adları, sayılar, hata kodu, süre.

/// Aşama C'nin açma/kapama bayrakları.
enum FirebaseAyar {
    /// Bayrağın değeri ve nedeni (günlük satırı için).
    struct Karar {
        let acik: Bool
        let neden: String
    }

    /// `submitLeaderboardScore` (Android LessonLeaderboardRepository.submitBestIfNeeded). Kullanıcı onayıyla (29.11.2026)
    /// AÇIK: Release'de hep; DEBUG'da test hesabı argümanıyla (`-testEposta`) ya da herhangi bir `-testSenaryo` ile
    /// açılışta KAPALI (test hesabının skoru gerçek kullanıcıların gördüğü sezon tablosuna satır eklemesin; plan bölüm 6,
    /// madde 4). Argüman yalnızca VAR MI diye bakılır (değeri boş olsa da kapalı).
    static let liderTablosuGonder: Bool = liderTablosuKarari.acik

    static let liderTablosuKarari: Karar = {
        #if DEBUG
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        if argumanlar.contains("-testEposta") {
            return Karar(acik: false, neden: "DEBUG test hesabı argümanı (-testEposta)")
        }
        if argumanlar.contains("-testSenaryo") {
            return Karar(acik: false, neden: "DEBUG test senaryosu (-testSenaryo)")
        }
        return Karar(acik: true, neden: "DEBUG, test argümanı yok")
        #else
        return Karar(acik: true, neden: "Release")
        #endif
    }()

    /// UygulamaOrtami.baslat (Firebase kipi) bir kez yazar.
    static func gunlugeYaz() {
        let k: Karar = liderTablosuKarari
        FirebaseVeri.yaz("lider tablosu \(k.acik ? "açık" : "kapalı") (\(k.neden))")
    }
}

// MARK: - Yardımcılar

extension FirebaseVeri {
    /// Günlük için belge yolu kalıbı: oturumdaki uid "{uid}" olur.
    static func yolKalibi(_ yol: String) -> String {
        guard let uid = Auth.auth().currentUser?.uid, !uid.isEmpty else { return yol }
        return yol.replacingOccurrences(of: uid, with: "{uid}")
    }

    /// Yazılan alan adları (sıralı). Değer yazılmaz.
    static func yazilanAlanlar(_ veri: [String: Any]) -> String {
        return "[" + veri.keys.sorted().joined(separator: ", ") + "]"
    }
}

/// Callable çağrıları (bölge varsayılan us-central1; plan 0, madde 2).
enum FirebaseCagri {
    /// Gövde Kotlin kutularından arındırılır; yanıt sözlüğü döner. Günlüğe ad, istek/yanıt alan adları, sonuç
    /// kodu ve süre yazılır. `zamanAsimi` (sn) verilmezse SDK varsayılanı (70 sn; Android de varsayılanı kullanır).
    @MainActor
    static func cagir(_ ad: String, _ govde: [String: Any], zamanAsimi: TimeInterval? = nil) async throws -> [String: Any] {
        let baslangic: Date = Date()
        let veri: [String: Any] = FirebaseVeri.yazimIcin(govde, zamanAlanlari: [])
        let istekAlanlari: String = FirebaseVeri.yazilanAlanlar(veri)
        let cagri: HTTPSCallable = Functions.functions().httpsCallable(ad)
        if let sure = zamanAsimi {
            cagri.timeoutInterval = sure
        }
        do {
            let sonuc: HTTPSCallableResult = try await cagri.call(veri)
            let yanit: [String: Any] = (sonuc.data as? [String: Any]) ?? [:]
            FirebaseVeri.yaz("callable \(ad) tamam istek: \(istekAlanlari) yanıt: \(FirebaseVeri.yazilanAlanlar(yanit)) \(FirebaseVeri.ms(baslangic)) ms")
            return yanit
        } catch {
            FirebaseVeri.yaz("callable \(ad) HATA istek: \(istekAlanlari) \(FirebaseVeri.hataKodu(error, ayrinti: true)) \(FirebaseVeri.ms(baslangic)) ms")
            throw error
        }
    }
}

// MARK: - Ders ilerlemesi (users/{uid}/lessonProgress/{partId}/items/{stableId})

/// Ortak koddaki `GlobalLessonData.sink`'in gerçek uygulaması (Android GlobalLessonData.kt: updateLessonItem →
/// items/{stableId}.set(progressFieldsOf), saveToPreferences → batch; LessonLeaderboardRepository.submitBestIfNeeded).
///
/// Android'den bilinçli iki fark (ios/README.md "Firebase", Aşama C):
///   1) `stepCupIcon` YAZILMAZ. Android bu alana derlemeye özgü bir R.drawable tam sayısı yazıyor (README açık nokta 1);
///      iOS'un String'i Android'de okunamaz. Alan hiç gönderilmez ve yazım `merge` ile yapılır: Android'in daha önce
///      yazdığı sayı korunur, diğer bütün ilerleme alanları Android'in yazdığı adlar ve türlerle aynıdır.
///      (Android `set()` merge'süz yazar; iOS'un yazdığı alan kümesi, alan silme gerektirmediği için aynı sonucu verir.)
///   2) Yalnızca bu oturumda buluttan BAŞARIYLA okunan kısımlara yazılır (`yazilabilirPartlar`): okuma hatası olan
///      kısımda bellekteki şablon canlı ilerlemenin üstüne yazılmasın.
final class FirebaseIlerlemeYazici: NSObject, LessonProgressSink {
    /// Okuması başarıyla biten kısımlar (Firebase/FirebaseOrtam.swift doldurur).
    var yazilabilirPartlar: Set<Int32> = []

    private func izinliUid(partId: Int32, islem ad: String) -> String? {
        guard let uid = Auth.auth().currentUser?.uid else {
            FirebaseVeri.yaz("lessonProgress \(ad) atlandı: oturum yok")
            return nil
        }
        guard yazilabilirPartlar.contains(partId) else {
            FirebaseVeri.yaz("lessonProgress \(ad) atlandı: kısım \(partId) buluttan okunmadı")
            return nil
        }
        return uid
    }

    /// İlerleme alanları: Kotlin kutuları Swift türlerine; `stepCupIcon` çıkarılır (yukarıdaki fark 1).
    static func ilerlemeAlanlari(_ ham: [String: Any]) -> [String: Any] {
        var veri: [String: Any] = FirebaseVeri.yazimIcin(ham, zamanAlanlari: [])
        veri.removeValue(forKey: "stepCupIcon")
        return veri
    }

    func writeSingleItem(partId: Int32, stableId: String, fields: [String: Any]) {
        guard let uid = izinliUid(partId: partId, islem: "tek belge") else { return }
        let yol: String = GlobalLessonData.shared.itemDocumentPath(uid: uid, partId: partId, stableId: stableId)
        let veri: [String: Any] = FirebaseIlerlemeYazici.ilerlemeAlanlari(fields)
        let kalip: String = FirebaseVeri.yolKalibi(yol)
        let baslangic: Date = Date()
        Firestore.firestore().document(yol).setData(veri, merge: true) { hata in
            if let hata = hata {
                FirebaseVeri.yaz("lessonProgress yazım HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("lessonProgress yazıldı \(kalip) (merge) alanlar: \(FirebaseVeri.yazilanAlanlar(veri)) \(FirebaseVeri.ms(baslangic)) ms")
            }
        }
    }

    func writeAllItems(partId: Int32, stableIds: [String], itemsFields: [[String: Any]]) {
        guard let uid = izinliUid(partId: partId, islem: "toplu") else { return }
        let db: Firestore = Firestore.firestore()
        let toplu: WriteBatch = db.batch()
        let adet: Int = min(stableIds.count, itemsFields.count)
        if adet == 0 { return }
        for i in 0..<adet {
            let yol: String = GlobalLessonData.shared.itemDocumentPath(uid: uid, partId: partId, stableId: stableIds[i])
            toplu.setData(FirebaseIlerlemeYazici.ilerlemeAlanlari(itemsFields[i]), forDocument: db.document(yol), merge: true)
        }
        let kalip: String = FirebaseVeri.yolKalibi(GlobalLessonData.shared.itemsCollectionPath(uid: uid, partId: partId))
        let baslangic: Date = Date()
        toplu.commit { hata in
            if let hata = hata {
                FirebaseVeri.yaz("lessonProgress toplu yazım HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("lessonProgress toplu yazıldı \(kalip)/{stableId} \(adet) belge (merge) \(FirebaseVeri.ms(baslangic)) ms")
            }
        }
    }

    /// Android migrateLegacyItemKeys: yeni anahtarlı belgeler yazılır, eski sıra anahtarlı belgeler aynı batch'te
    /// silinir. (Aşama B okuması göçü başlatmıyor; ortak kod çağırırsa diye eksiksiz.)
    func migrateLegacyItemKeys(partId: Int32, stableIds: [String], itemsFields: [[String: Any]], legacyDocIds: [String]) {
        guard let uid = izinliUid(partId: partId, islem: "göç") else { return }
        let db: Firestore = Firestore.firestore()
        let toplu: WriteBatch = db.batch()
        let koleksiyon: String = GlobalLessonData.shared.itemsCollectionPath(uid: uid, partId: partId)
        let adet: Int = min(stableIds.count, itemsFields.count)
        for i in 0..<adet {
            let yol: String = GlobalLessonData.shared.itemDocumentPath(uid: uid, partId: partId, stableId: stableIds[i])
            toplu.setData(FirebaseIlerlemeYazici.ilerlemeAlanlari(itemsFields[i]), forDocument: db.document(yol), merge: true)
        }
        for eski in legacyDocIds {
            toplu.deleteDocument(db.document(koleksiyon + "/" + eski))
        }
        let kalip: String = FirebaseVeri.yolKalibi(koleksiyon)
        toplu.commit { hata in
            if let hata = hata {
                FirebaseVeri.yaz("lessonProgress göç HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("lessonProgress göç \(kalip): \(adet) yazıldı, \(legacyDocIds.count) eski silindi")
            }
        }
    }

    /// Android LessonLeaderboardRepository.submitBestIfNeeded → `submitLeaderboardScore` (functions/index.js:2185).
    /// `FirebaseAyar.liderTablosuGonder` kapalıyken çağrılmaz, yalnızca günlüğe yazılır. Gövde ortak koddan
    /// (`buildSubmitData`: partId, lessonKey, recordScore, [titleUnit]; Android LessonLeaderboardRepository.kt:124-132);
    /// sezonu sunucu belirler, `season` gönderilmez (Android de göndermiyor).
    func submitBestIfNeeded(partId: Int32, lessonKey: String, score: Int32, season: Int32, titleUnit: String?) {
        if !FirebaseAyar.liderTablosuGonder {
            FirebaseVeri.yaz("submitLeaderboardScore KAPALI (\(FirebaseAyar.liderTablosuKarari.neden)); gönderilmedi kısım \(partId) puan \(score)")
            return
        }
        let oturumVar: Bool = Auth.auth().currentUser != nil
        guard let govde = LessonLeaderboardRepository.shared.buildSubmitData(
            hasUser: oturumVar,
            partId: partId,
            lessonKey: lessonKey,
            recordScore: score,
            titleUnit: titleUnit
        ) else { return }
        Task { @MainActor in
            _ = try? await FirebaseCagri.cagir("submitLeaderboardScore", govde)
        }
    }
}

// MARK: - Ders sonu kayıtları

/// Android ChestFragment / LessonResultFalse'un ders sonu yan etkileri (ortak kodun kararlarıyla).
enum FirebaseDersSonuKayitlari {
    /// Android ChestFragment.claim + updateMapProgress (ChestFragment.kt:216-226, 620-705, 791-799): yıldız kazancı
    /// görevi, başarı oranı olayları (recordPass / recordItemFirstFinish → LessonMilestones.recordFinish) ve görev
    /// sayaçları. Ölçüm: lesson_item_finish burada, lesson_step_pass / lesson_step_fail transaction bitince
    /// (basariDurumunuYaz; Firebase/FirebaseOlcumOlaylari.swift).
    static func ilerlemeIslendi(_ sonuc: ChestFragmentLogic.MapProgressResult, yildizKazanci: Int32) {
        let gorevler: FirebaseGorevlerVeriKaynagi = FirebaseOrtam.ortak.gorevler
        // Aşama C2: ChestFragment.kt:218 → MissionsProgressStore.applyPendingLearningMinutes (öğrenme süresi görevi).
        bekleyenOgrenmeDakikalari()
        if yildizKazanci > 0 {
            gorevler.kaydet("yıldız kazancı") { $0.recordChestStarGainProgress(amount: yildizKazanci) }
        }
        for olay in sonuc.successRateEvents {
            if let gecis = olay as? ChestFragmentLogic.SuccessRateEventPass {
                basariDurumunuYaz(
                    partId: gecis.partId,
                    position: gecis.position,
                    step: gecis.step,
                    gecti: true,
                    gecenMs: gecis.elapsedMs?.int64Value
                )
            } else if let bitis = olay as? ChestFragmentLogic.SuccessRateEventItemFirstFinish {
                // Android recordItemFirstFinish → AnalyticsLogger.logLessonItemFinish (sonra LessonMilestones).
                UygulamaOlcumu.dersBitti(partId: bitis.partId, sira: bitis.position, sandikYildizi: bitis.chestStars?.intValue)
                kilometreTasiniYaz(partId: bitis.partId, position: bitis.position)
            }
        }
        if sonuc.shouldIncrementStepFinishMission {
            gorevler.kaydet("adım bitişi") { $0.recordStepFinishProgress() }
        }
        if sonuc.shouldIncrementStepCountMission {
            gorevler.kaydet("adım artışı") { $0.recordStepIncrementProgress() }
        }
        if sonuc.shouldIncrementPerfectStepCountMission {
            gorevler.kaydet("kusursuz adım") { $0.recordPerfectStepIncrementProgress() }
        }
    }

    /// Android LessonResultFalse.kt:138 → LessonSuccessRateRepository.recordFail.
    static func basarisizlik(_ kayit: LessonResultFalseLogic.FailRecord) {
        let oran: Float? = LessonSuccessRateRepository.shared.answerSuccessRateForAnalytics(
            partId: kayit.partId,
            answerSuccessRatePercent: kayit.answerSuccessRatePercent
        )?.floatValue
        basariDurumunuYaz(
            partId: kayit.partId,
            position: kayit.position,
            step: kayit.step,
            gecti: false,
            basariOrani: oran
        )
    }

    /// `users/{uid}/lessonSuccessRateState/{partId}_{stableId}_{step}` (Android LessonSuccessRateRepository.recordPass /
    /// recordFail): transaction içinde hedef (yoksa eski sıra anahtarlı) belge okunur, ortak kod yazılacak alanları
    /// verir (`attempted`, `passed` / `failStreak`), `merge` ile yazılır, eski belge varsa silinir.
    /// Transaction BAŞARIYLA bitip "ilk kez" dediyse (yazım yapıldıysa) lesson_step_pass / lesson_step_fail ölçümü
    /// gönderilir (Android: addOnSuccessListener; transaction yeniden denenebildiği için gövdede değil).
    /// `gecenMs`: yalnızca geçişte (Android elapsedMs); `basariOrani`: yalnızca başarısızlıkta (part 1–6).
    static func basariDurumunuYaz(
        partId: Int32,
        position: Int32,
        step: Int32,
        gecti: Bool,
        gecenMs: Int64? = nil,
        basariOrani: Float? = nil
    ) {
        let kurallar = LessonSuccessRateRepository.shared
        guard kurallar.isTrackedPart(partId: partId) else { return }
        guard let uid = Auth.auth().currentUser?.uid else { return }
        let refs = kurallar.stateRefs(uid: uid, partId: partId, position: position, step: step)
        let db: Firestore = Firestore.firestore()
        let hedef: DocumentReference = db.document(refs.targetPath)
        let eski: DocumentReference? = refs.legacyPath.map { (yol: String) -> DocumentReference in db.document(yol) }
        let kalip: String = FirebaseVeri.yolKalibi(refs.targetPath)
        let tur: String = gecti ? "recordPass" : "recordFail"
        let baslangic: Date = Date()
        db.runTransaction({ (islem, hataIsaretcisi) -> Any? in
            do {
                let hedefAnlik: DocumentSnapshot = try islem.getDocument(hedef)
                var hedefVeri: [String: Any]? = nil
                var eskiVeri: [String: Any]? = nil
                if hedefAnlik.exists {
                    hedefVeri = FirebaseVeri.duzlestir(hedefAnlik.data() ?? [:])
                } else if let eskiRef = eski {
                    let eskiAnlik: DocumentSnapshot = try islem.getDocument(eskiRef)
                    if eskiAnlik.exists {
                        eskiVeri = FirebaseVeri.duzlestir(eskiAnlik.data() ?? [:])
                    }
                }
                let yazim: LessonSuccessRateRepository.StepWrite? = gecti
                    ? kurallar.recordPass(target: hedefVeri, legacy: eskiVeri)
                    : kurallar.recordFail(target: hedefVeri, legacy: eskiVeri)
                guard let yaz = yazim else {
                    return "değişiklik yok (adım daha önce geçilmiş)"
                }
                let alanlar: [String: Any] = FirebaseVeri.yazimIcin(yaz.userState, zamanAlanlari: [])
                islem.setData(alanlar, forDocument: hedef, merge: true)
                if yaz.deleteLegacy, let eskiRef = eski {
                    islem.deleteDocument(eskiRef)
                }
                let metin: String = "yazıldı alanlar: \(FirebaseVeri.yazilanAlanlar(alanlar))" + (yaz.deleteLegacy ? ", eski anahtar silindi" : "")
                // Yazım yapıldı: ölçüm için failStreak de döner (olay transaction bittikten sonra gider).
                let donus: [String: Any] = ["metin": metin, "failStreak": NSNumber(value: yaz.failStreak)]
                return donus
            } catch {
                hataIsaretcisi?.pointee = error as NSError
                return nil
            }
        }) { (sonuc: Any?, hata: Error?) in
            if let hata = hata {
                FirebaseVeri.yaz("lessonSuccessRateState \(tur) HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                let sozluk: [String: Any]? = sonuc as? [String: Any]
                let metin: String = (sozluk?["metin"] as? String) ?? ((sonuc as? String) ?? "")
                FirebaseVeri.yaz("lessonSuccessRateState \(tur) \(kalip) \(metin) \(FirebaseVeri.ms(baslangic)) ms")
                if let seri = sozluk?["failStreak"] as? NSNumber {
                    UygulamaOlcumu.dersAdimSonucu(
                        gecti: gecti,
                        partId: partId,
                        sira: position,
                        adim: step,
                        dersKimligi: refs.stableId,
                        failStreak: seri.int64Value,
                        gecenMs: gecenMs,
                        basariOrani: basariOrani
                    )
                }
            }
        }
    }

    /// `users/{uid}/lessonMilestones/{partId}_{stableId}` (Android LessonMilestones.recordFinish, LessonMilestones.kt:60-95):
    /// yalnızca kısım 1–6; `partId`, `stableId` ve ilk yazımda `finishedAtMs` (ms, sayı) `merge` ile. `sampleOp`
    /// (dersten örnek işlem) YAZILMAZ: Android onu ders ekranının `noteCorrect` kayıtlarından alıyor, iOS ders
    /// ekranları bu kaydı henüz tutmuyor (Android de örnek yoksa alanı yazmıyor).
    static func kilometreTasiniYaz(partId: Int32, position: Int32) {
        guard partId >= 1 && partId <= 6 else { return }
        guard let stableId = LessonSuccessRateRepository.shared.stableIdOf(partId: partId, position: position),
              !stableId.isEmpty else { return }
        guard let uid = Auth.auth().currentUser?.uid else { return }
        let db: Firestore = Firestore.firestore()
        let ref: DocumentReference = db.collection("users").document(uid)
            .collection("lessonMilestones").document("\(partId)_\(stableId)")
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        let simdi: Int64 = GirisYerelDepo.simdiMs()
        let kisim: Int = Int(partId)
        let baslangic: Date = Date()
        db.runTransaction({ (islem, hataIsaretcisi) -> Any? in
            do {
                let anlik: DocumentSnapshot = try islem.getDocument(ref)
                var yama: [String: Any] = ["partId": kisim, "stableId": stableId]
                if !(anlik.get("finishedAtMs") is NSNumber) {
                    yama["finishedAtMs"] = NSNumber(value: simdi)
                }
                islem.setData(yama, forDocument: ref, merge: true)
                return FirebaseVeri.yazilanAlanlar(yama)
            } catch {
                hataIsaretcisi?.pointee = error as NSError
                return nil
            }
        }) { (sonuc: Any?, hata: Error?) in
            if let hata = hata {
                FirebaseVeri.yaz("lessonMilestones HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("lessonMilestones yazıldı \(kalip) (merge) alanlar: \((sonuc as? String) ?? "") \(FirebaseVeri.ms(baslangic)) ms")
            }
        }
    }
}
