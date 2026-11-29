import Foundation
import Shared

// Öğretici ölçümü (Android AnalyticsLogger + TutorialStepAnalytics) ve öğretici sonu anketinin
// kararı (TutorialSurveyPolicy). Ortak koda (ios/shared/.../ogretici/OgreticiOlcum.kt) yapılan
// çağrılar yalnızca bu dosyadadır (OgreticiKoprusu.swift ile birlikte Ogretici/'nin Shared'a
// dokunan iki dosyası).
//
// Olaylar `OgreticiOlcumServisi`'ne gider. Sahte servis günlüğe yazar; gerçek servis (Firebase kipinde ve toplama
// açıkken) Firebase/FirebaseOlcum.swift `FirebaseOgreticiOlcumServisi`:
//   Analytics.logEvent(ad, parameters: metinler + sayilar)   // sayilar NSNumber (Int64)
// Cihaz defterleri (ilk ulaşma, deneme sayısı, anketin gösterildiği öğreticiler) UserDefaults'ta,
// Android SharedPreferences dosya adlarıyla aynı adlı suite'lerde kalıcıdır.

/// Ölçüm olayı gönderen servis (Android: FirebaseAnalytics.logEvent).
protocol OgreticiOlcumServisi: AnyObject {
    /// - Parameters:
    ///   - ad: olay adı ("tutorial_step_answer" …).
    ///   - metinler: metin parametreleri (GA4'te boyut; sayılar da metin olarak, Android'deki gibi).
    ///   - sayilar: sayısal parametreler (yalnızca `attempt_no`).
    func olayGonder(ad: String, metinler: [String: String], sayilar: [String: Int64])
}

/// Sahte ölçüm: Firebase yok; olaylar birleşik günlüğe yazılır ve bellekte tutulur.
final class SahteOgreticiOlcumServisi: OgreticiOlcumServisi {
    static let ortak: SahteOgreticiOlcumServisi = SahteOgreticiOlcumServisi()

    /// Gönderilen olayların özeti (sırayla).
    private(set) var gonderilenler: [String] = []

    func olayGonder(ad: String, metinler: [String: String], sayilar: [String: Int64]) {
        var parcalar: [String] = []
        for anahtar in metinler.keys.sorted() {
            parcalar.append("\(anahtar)=\(metinler[anahtar] ?? "")")
        }
        for anahtar in sayilar.keys.sorted() {
            parcalar.append("\(anahtar)=\(sayilar[anahtar] ?? 0)")
        }
        let ozet: String = "\(ad) " + parcalar.joined(separator: " ")
        gonderilenler.append(ozet)
        YonetimGunlugu.yaz("olcum \(ozet)")
    }
}

/// Ortak koddaki `OyunKeyValueStore`'un UserDefaults ile uygulanması (Android SharedPreferences dosyası).
final class OgreticiKaliciDepo: NSObject, OyunKeyValueStore {
    private let ad: String
    private let depo: UserDefaults

    init(ad: String) {
        self.ad = ad
        self.depo = UserDefaults(suiteName: ad) ?? UserDefaults.standard
        super.init()
    }

    func clear() {
        let kayitlar: [String: Any] = depo.persistentDomain(forName: ad) ?? [:]
        for anahtar in kayitlar.keys {
            depo.removeObject(forKey: anahtar)
        }
    }

    func contains(key: String) -> Bool {
        return depo.object(forKey: key) != nil
    }

    func getBoolean(key: String, defaultValue: Bool) -> Bool {
        guard let deger = depo.object(forKey: key) as? Bool else { return defaultValue }
        return deger
    }

    func getInt(key: String, defaultValue: Int32) -> Int32 {
        guard let sayi = depo.object(forKey: key) as? NSNumber else { return defaultValue }
        return sayi.int32Value
    }

    func getLong(key: String, defaultValue: Int64) -> Int64 {
        guard let sayi = depo.object(forKey: key) as? NSNumber else { return defaultValue }
        return sayi.int64Value
    }

    func getString(key: String) -> String? {
        return depo.object(forKey: key) as? String
    }

    func keys() -> Set<String> {
        let kayitlar: [String: Any] = depo.persistentDomain(forName: ad) ?? [:]
        return Set(kayitlar.keys)
    }

    func putBoolean(key: String, value: Bool) {
        depo.set(value, forKey: key)
    }

    func putInt(key: String, value: Int32) {
        depo.set(NSNumber(value: value), forKey: key)
    }

    func putLong(key: String, value: Int64) {
        depo.set(NSNumber(value: value), forKey: key)
    }

    func putString(key: String, value: String) {
        depo.set(value, forKey: key)
    }

    func remove(key: String) {
        depo.removeObject(forKey: key)
    }
}

/// "Ne zorladı?" cevapları (AnalyticsLogger.STUCK_REASON_*), panelde soldan sağa.
enum OgreticiZorlanmaNedeni: CaseIterable {
    case anlamadim
    case kural
    case yanlisBasti

    /// Olaya giden değer ("unclear", "rule", "mistap").
    var deger: String {
        let s = OgreticiOlcumSabit.shared
        switch self {
        case .anlamadim:
            return s.STUCK_REASON_UNCLEAR
        case .kural:
            return s.STUCK_REASON_RULE
        case .yanlisBasti:
            return s.STUCK_REASON_MISTAP
        }
    }

    /// strings.xml anahtarı.
    var metinAnahtari: String {
        switch self {
        case .anlamadim:
            return "tutorial_stuck_option_unclear"
        case .kural:
            return "tutorial_stuck_option_rule"
        case .yanlisBasti:
            return "tutorial_stuck_option_mistap"
        }
    }
}

/// Öğretici sonu anketinin ifadeleri (TutorialQuestionPanelFragment.CHOICE_*), panelde soldan sağa.
enum OgreticiAnketSecimi: CaseIterable {
    case anladim
    case biraz
    case anlamadim

    /// Olaya giden sayı: 3 anladım, 2 biraz, 1 anlamadım.
    var deger: Int {
        let s = OgreticiOlcumSabit.shared
        switch self {
        case .anladim:
            return Int(s.CHOICE_YES)
        case .biraz:
            return Int(s.CHOICE_SOME)
        case .anlamadim:
            return Int(s.CHOICE_NO)
        }
    }

    var emoji: String {
        switch self {
        case .anladim:
            return "\u{1F60A}"
        case .biraz:
            return "\u{1F610}"
        case .anlamadim:
            return "\u{1F615}"
        }
    }

    var metinAnahtari: String {
        switch self {
        case .anladim:
            return "tutorial_quick_survey_yes"
        case .biraz:
            return "tutorial_quick_survey_some"
        case .anlamadim:
            return "tutorial_quick_survey_no"
        }
    }
}

/// Bir öğreticinin ölçümü (Android TutorialFragment: buildStepAnalyticsInfo,
/// logTutorialStepReachedIfFirstTime, recordTutorialStepAnswer, bindStuckSurvey'deki olay).
final class OgreticiOlcumcu {
    private let numara: Int
    private let dersKimligi: String?
    private let servis: OgreticiOlcumServisi
    private let defter: OgreticiAdimDefteri
    /// Soru adımlarının sırası → ölçüm kimliği.
    private var bilgiler: [Int: OgreticiAdimOlcumBilgisi] = [:]

    /// - Parameter kalici: false ise defter bellekte tutulur (ekran galerisi; cihazdaki defter bozulmasın).
    init(numara: Int, dersKimligi: String?, servis: OgreticiOlcumServisi, kalici: Bool) {
        self.numara = numara
        self.dersKimligi = dersKimligi
        self.servis = servis
        let depo: OyunKeyValueStore
        if kalici {
            depo = OgreticiKaliciDepo(ad: "tutorial_step_analytics")
        } else {
            depo = InMemoryKeyValueStore()
        }
        self.defter = OgreticiAdimDefteri(depo: depo)
        guard let icerik = OgreticiKatalogu.shared.icerik(numara: Int32(numara)) else { return }
        let liste: [OgreticiAdimOlcumBilgisi] = OgreticiOlcumKurallari.shared.adimBilgileri(
            icerik: icerik,
            metinCoz: { (anahtar: String) -> String in
                return Metin.al(anahtar)
            }
        )
        for b in liste {
            bilgiler[Int(b.sira)] = b
            if let sorun = b.kimlikSorunu {
                // Android release: Crashlytics'e bildirilir (recordNonFatal).
                YonetimGunlugu.yaz("ogretici adim kimligi: ogretici \(numara), adim \(b.sira + 1): \(sorun)")
            }
        }
    }

    /// Android onCreate → logTutorialStarted (ilk adım gösterilmeden önce).
    func basladi() {
        let ilk: Bool = defter.ilkKezBasladi(numara: Int32(numara))
        gonder(OgreticiOlcumOlaylari.shared.ogreticiBasladi(numara: Int32(numara), dersKimligi: dersKimligi, ilkKez: ilk))
    }

    /// Android showStep → logTutorialStepReachedIfFirstTime.
    func adimGosterildi(sira: Int) {
        guard let b = bilgiler[sira] else { return }
        if !defter.ilkKezUlasildi(adimAnahtari: b.anahtar) { return }
        gonder(OgreticiOlcumOlaylari.shared.adimaUlasildi(numara: Int32(numara), bilgi: b, dersKimligi: dersKimligi))
    }

    /// Android recordTutorialStepAnswer. - Returns: deneme numarası; ölçülmediyse 0.
    func cevapVerildi(sira: Int, dogru: Bool, verilen: String?) -> Int {
        guard let b = bilgiler[sira] else { return 0 }
        let deneme: Int32 = defter.denemeYaz(adimAnahtari: b.anahtar, dogru: dogru)
        if deneme == OgreticiOlcumSabit.shared.OLCULMEZ { return 0 }
        gonder(OgreticiOlcumOlaylari.shared.cevapVerildi(
            numara: Int32(numara), bilgi: b, dersKimligi: dersKimligi, deneme: deneme, dogru: dogru, verilenCevap: verilen
        ))
        return Int(deneme)
    }

    /// Doğru panelinde "ne zorladı?" sorulsun mu (adım ölçülüyor ve en az 3. denemede geçildi).
    func zorladiSorulsunMu(sira: Int, deneme: Int) -> Bool {
        if bilgiler[sira] == nil { return false }
        return OgreticiOlcumKurallari.shared.zorladiSorulsunMu(deneme: Int32(deneme))
    }

    /// Android bindStuckSurvey'deki logTutorialStuckReason.
    func zorlanmaNedeni(sira: Int, deneme: Int, neden: OgreticiZorlanmaNedeni) {
        guard let b = bilgiler[sira] else { return }
        gonder(OgreticiOlcumOlaylari.shared.zorlanmaNedeni(
            numara: Int32(numara), adimAnahtari: b.anahtar, dersKimligi: dersKimligi, deneme: Int32(deneme), neden: neden.deger
        ))
    }

    /// Android describeSelectedOptions: "0,2 · Şık + Şık".
    static func secimMetni(secilenler: [Int], secenekler: [String]) -> String {
        let kutulu: [KotlinInt] = secilenler.map { KotlinInt(int: Int32($0)) }
        return OgreticiOlcumKurallari.shared.secimMetni(secilenler: kutulu, secenekler: secenekler)
    }

    private func gonder(_ olay: OgreticiOlcumOlayi) {
        OgreticiOlcumcu.gonder(olay, servis: servis)
    }

    fileprivate static func gonder(_ olay: OgreticiOlcumOlayi, servis: OgreticiOlcumServisi) {
        var sayilar: [String: Int64] = [:]
        for (anahtar, deger) in olay.sayilar {
            sayilar[anahtar] = deger.int64Value
        }
        servis.olayGonder(ad: olay.ad, metinler: olay.metinler, sayilar: sayilar)
    }
}

/// Öğretici sonu anketinin kararı ve olayları (TutorialSurveyPolicy.takeEndSurveySlot,
/// AnalyticsLogger.logSurveyChoice / logSurveyText / logSurveySkip, `survey_type = tutorial_quick`).
final class OgreticiAnketOlcumu {
    let partId: Int
    let dersKimligi: String
    private let servis: OgreticiOlcumServisi

    init(partId: Int, dersKimligi: String, servis: OgreticiOlcumServisi) {
        self.partId = partId
        self.dersKimligi = dersKimligi
        self.servis = servis
    }

    /// Haritadaki sıradaki dersin değişmez kimliği (Android TutorialFragment.lessonItem.stableId;
    /// LessonManager.getLessonItem(mapFragmentStepIndex)). Bulunamazsa "" (anket çıkmaz).
    static func dersKimligi(haritaSirasi: Int32) -> String {
        return LessonManager.shared.getLessonItem(position: haritaSirasi)?.stableId ?? ""
    }

    /// Bu öğreticide anket gösterilsin mi; gösterilecekse cihazda işaretler (öğretici başına bir kez,
    /// yalnızca ünite başlarında).
    static func yerAl(partId: Int, dersKimligi: String) -> Bool {
        let defter = OgreticiAnketDefteri(depo: OgreticiKaliciDepo(ad: "tutorial_survey_policy"))
        return defter.sonAnketYeriAl(partId: Int32(partId), stableId: dersKimligi)
    }

    func secimYapildi(_ secim: OgreticiAnketSecimi) {
        let olay: OgreticiOlcumOlayi = OgreticiOlcumOlaylari.shared.anketSecimi(
            anketTuru: OgreticiOlcumSabit.shared.SURVEY_TUTORIAL_QUICK, partId: Int32(partId),
            dersKimligi: dersKimligi, soruNo: 1, secim: Int32(secim.deger)
        )
        OgreticiOlcumcu.gonder(olay, servis: servis)
    }

    func metinYazildi() {
        let olay: OgreticiOlcumOlayi = OgreticiOlcumOlaylari.shared.anketMetni(
            anketTuru: OgreticiOlcumSabit.shared.SURVEY_TUTORIAL_QUICK, partId: Int32(partId),
            dersKimligi: dersKimligi, soruNo: 1
        )
        OgreticiOlcumcu.gonder(olay, servis: servis)
    }

    func atlandi() {
        let olay: OgreticiOlcumOlayi = OgreticiOlcumOlaylari.shared.anketAtlandi(
            anketTuru: OgreticiOlcumSabit.shared.SURVEY_TUTORIAL_QUICK, partId: Int32(partId),
            dersKimligi: dersKimligi
        )
        OgreticiOlcumcu.gonder(olay, servis: servis)
    }
}
