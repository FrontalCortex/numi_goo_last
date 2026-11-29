import FirebaseAnalytics
import Foundation
import Shared

// Firebase Analytics, Aşama E (ios/docs/FIREBASE_BAGLANTI_PLANI.md bölüm 7; Android AnalyticsLogger.kt).
//
// Toplama kuralı (yalnızca `UygulamaOrtami.secili == .firebase`; galeri ve sahte ortamda Firebase hiç yapılandırılmaz):
//   - Info.plist `FIREBASE_ANALYTICS_COLLECTION_ENABLED = false` (project.yml): SDK açılışta hiçbir olay toplamaz;
//     karar `FirebaseApp.configure()`'dan hemen sonra `acilistaAyarla()` ile verilir (ilk olaylar sızmasın).
//   - Release (TestFlight / App Store): hep AÇIK (Android: manifest collection_enabled = true, herkeste açık).
//   - DEBUG: varsayılan KAPALI (Codemagic'in oturumsuz ilk açılışı ve misafir öğretici olayları gitmesin). Yalnızca
//     `-olcumAcik` argümanıyla açılır; `-testEposta` ya da `-testSenaryo` varsa `-olcumAcik` olsa da KAPALI.
//     DebugView için ayrıca `-FIRDebugEnabled`.
//   `setAnalyticsCollectionEnabled` cihazda kalıcıdır; bu yüzden her açılışta iki yönde de açıkça yazılır.
//
// Rıza (Android AgeConsentManager.kt:76-87, AndroidManifest.xml:51-65): Android Analytics toplamayı yaşa göre KAPATMIYOR
// (ANALYTICS_STORAGE'a dokunulmuyor); yalnızca reklam izinleri (AD_STORAGE, AD_USER_DATA, AD_PERSONALIZATION) varsayılan
// DENIED, AdMob açılınca yaşı rıza yaşının üstündeki kullanıcıda GRANTED. iOS'ta reklam yok: bu üç izin Info.plist'te
// (GOOGLE_ANALYTICS_DEFAULT_ALLOW_*) hep kapalı; reklam kimliği toplanmaz (paket ürünü FirebaseAnalyticsCore, IDFA yok).
//
// Kullanıcı kimliği: Android `setUserId` hiç çağırmıyor (AnalyticsLogger.kt:27); iOS da çağırmaz.
// Kullanıcı özellikleri (Android ile aynı ad ve METİN değerler):
//   build_type   "debug" / "release"         NumiGooApplication.kt:280 → AnalyticsLogger.setBuildType:783
//   user_role    student / teacher / teacher_pending   MainActivity.kt:2726-2732 (users belgesi okununca)
//   tester       "true" / "false"            MainActivity.kt:2734 (`isTester`)
//   age_group    "0-3" … "18+" ya da temizlenir         MainActivity.kt:2737 → AnalyticsLogger.setAgeGroup:822-842
// Henüz yok (iOS'ta karşılık akışı yok ya da bağlanmadı): soroban_level, acquisition_source, ref_source,
// energy_wall_hit, key_unlocker.
enum FirebaseOlcum {
    /// Bu açılışta toplama açık mı ve neden (açılışta bir kez hesaplanır).
    struct Karar {
        let acik: Bool
        let neden: String
    }

    static let karar: Karar = hesapla()

    /// Firebase ortamında ve toplama açıkken true; gerçek servis yalnızca o zaman kullanılır.
    static var toplamaAcik: Bool {
        return UygulamaOrtami.secili == .firebase && karar.acik
    }

    private static func hesapla() -> Karar {
        #if DEBUG
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        if argumanlar.contains("-testEposta") {
            return Karar(acik: false, neden: "DEBUG test hesabı argümanı (-testEposta)")
        }
        if argumanlar.contains("-testSenaryo") {
            return Karar(acik: false, neden: "DEBUG test senaryosu (-testSenaryo)")
        }
        if argumanlar.contains("-olcumAcik") {
            return Karar(acik: true, neden: "DEBUG -olcumAcik")
        }
        return Karar(acik: false, neden: "DEBUG derlemesi, -olcumAcik yok")
        #else
        return Karar(acik: true, neden: "Release")
        #endif
    }

    /// `UygulamaOrtami.baslat` çağırır: `FirebaseApp.configure()`'dan HEMEN sonra, başka hiçbir Firebase çağrısından önce.
    static func acilistaAyarla() {
        guard UygulamaOrtami.secili == .firebase else { return }
        Analytics.setAnalyticsCollectionEnabled(karar.acik)
        if karar.acik {
            // Android setBuildType: ilk olaylardan önce.
            #if DEBUG
            Analytics.setUserProperty("debug", forName: "build_type")
            #else
            Analytics.setUserProperty("release", forName: "build_type")
            #endif
        }
        YonetimGunlugu.yaz("olcum analytics toplama \(karar.acik ? "AÇIK" : "KAPALI") (\(karar.neden))")
    }

    /// `users/{uid}` belgesi okununca (FirebaseKimlikServisi.belgeyiAyarla): Android MainActivity.kt:2726-2737.
    /// Değer günlüğe yazılmaz.
    static func kullaniciBelgesi(_ belge: [String: Any]) {
        guard toplamaAcik else { return }
        let kurallar = AuthRules.shared
        let rol: String = (belge[kurallar.FIELD_ROLE] as? String) ?? ""
        let onayli: Bool = (belge[kurallar.FIELD_TEACHER_APPROVED] as? Bool) == true
        let rolDegeri: String
        if rol != kurallar.ROLE_TEACHER {
            rolDegeri = "student"
        } else if onayli {
            rolDegeri = "teacher"
        } else {
            rolDegeri = "teacher_pending"
        }
        Analytics.setUserProperty(rolDegeri, forName: "user_role")
        let testci: Bool = (belge["isTester"] as? Bool) == true
        Analytics.setUserProperty(testci ? "true" : "false", forName: "tester")
        let yil: Int? = FirebaseVeri.tamSayi(belge[kurallar.FIELD_BIRTH_YEAR])
        Analytics.setUserProperty(yil.map { yasGrubu(dogumYili: $0) }, forName: "age_group")
    }

    /// Android AnalyticsLogger.ageGroupFor (UTC yılı − doğum yılı).
    static func yasGrubu(dogumYili: Int) -> String {
        var takvim: Calendar = Calendar(identifier: .gregorian)
        takvim.timeZone = TimeZone(identifier: "UTC") ?? TimeZone.current
        let yas: Int = takvim.component(.year, from: Date()) - dogumYili
        if yas <= 3 { return "0-3" }
        if yas <= 6 { return "4-6" }
        if yas <= 8 { return "7-8" }
        if yas <= 10 { return "9-10" }
        if yas <= 14 { return "11-14" }
        if yas <= 17 { return "15-17" }
        return "18+"
    }
}

/// Öğretici ölçümünün gerçek uygulaması (Android AnalyticsLogger.logTutorialStarted:1049, logTutorialStepReached:1072,
/// logTutorialStepAnswer:1115, logTutorialStuckReason:929, logSurveyChoice:872, logSurveyText:895, logSurveySkip:916).
/// Olay ve parametre adları ortak koddan (OgreticiOlcumOlaylari) gelir: metinler String, yalnızca `attempt_no` sayı
/// (Android `param(P_ATTEMPT_NO, attemptNo.toLong())`); GA4'te yeni boyut açılmaz.
final class FirebaseOgreticiOlcumServisi: OgreticiOlcumServisi {
    static let ortak: FirebaseOgreticiOlcumServisi = FirebaseOgreticiOlcumServisi()

    /// Öğretici ekranına verilecek servis: Firebase kipinde ve toplama açıkken gerçek; diğer her durumda sahte
    /// (yalnızca günlüğe yazar).
    static func secili() -> OgreticiOlcumServisi {
        if FirebaseOlcum.toplamaAcik {
            return FirebaseOgreticiOlcumServisi.ortak
        }
        return SahteOgreticiOlcumServisi.ortak
    }

    func olayGonder(ad: String, metinler: [String: String], sayilar: [String: Int64]) {
        var parametreler: [String: Any] = [:]
        for (anahtar, deger) in metinler {
            parametreler[anahtar] = deger
        }
        for (anahtar, deger) in sayilar {
            parametreler[anahtar] = NSNumber(value: deger)
        }
        Analytics.logEvent(ad, parameters: parametreler)
        // Değer yazılmaz (soru metni, yanlış cevap): yalnızca olay ve parametre adları.
        let adlar: String = parametreler.keys.sorted().joined(separator: ", ")
        YonetimGunlugu.yaz("olcum analytics \(ad) [\(adlar)]")
    }
}
