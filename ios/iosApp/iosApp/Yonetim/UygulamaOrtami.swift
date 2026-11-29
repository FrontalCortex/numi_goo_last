import FirebaseCore
import Foundation

// Uygulamanın hangi servislerle çalıştığının çalışma anı seçimi
// (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 5.2, Aşama A ve B).
//
// Seçim sırası:
//   1) `-ekran <ad>`      → ekran galerisi; Firebase HİÇ yapılandırılmaz (canlı veriye istek gitmez).
//   2) `-ortam sahte`     → sahte ortam (Yonetim/SahteOrtam.swift; `-oturum acik` yalnızca burada geçerli).
//   3) diğer her durum    → gerçek Firebase: FirebaseApp.configure() + gerçek servisler (Firebase/FirebaseOrtam.swift).
//      Argümansız açılış da budur (Aşama E, 29.11.2026); `-ortam firebase` aynı sonucu verir.
//      Bu kipte hâlâ sahte kalanlar: satın alma ve reklam (ios/README.md "Firebase"). Öğretici sonu anketinin metni
//      gerçek (Firebase/FirebaseOgreticiAnketServisi.swift). Aşama E: sürüm kilidi Remote Config `ios_min_build`
//      (Firebase/FirebaseSurumServisi.swift); ölçüm Firebase Analytics (Firebase/FirebaseOlcum.swift; DEBUG'da yalnızca
//      `-olcumAcik` ile ve test argümanı yokken, Release'de hep); lider tablosu gönderimi açık (DEBUG test açılışlarında
//      kapalı; Firebase/FirebaseYazim.swift FirebaseAyar).
//
// Firebase kipi (Aşama B): giriş, `users/{uid}` (yoksa oluşturma), tek cihaz alanları, cüzdan dinleyicisi,
// ders ilerlemesi, seri, kupa ve rozet belgeleri, `getSeasonInfo` gerçek. Aşama C: can (`spendEnergy`), ders sonu
// yazımları, sandık, seri gönderimi, kupa sonucu, cüzdan, özelleştirme ve görevler gerçek (Firebase/FirebaseOrtam.swift
// başlığı); geri kalanlar bellekte (ios/README.md "Firebase"). Yalnızca DEBUG derlemesinde:
//   `-testEposta <e> -testSifre <s>` → giriş ekranı atlanır, bu hesapla girilip kabuk açılır
//                                       (UygulamaYoneticisi.testHesabiylaGir).
//   `-testSenaryo ders1`              → okumalardan sonra ilk dersin sonuç akışı kendiliğinden çalışır
//                                       (Firebase/FirebaseTestSenaryosu.swift).
//   `-testSenaryo sobiOku`            → Aşama D: yalnızca ücretsiz, yazmayan Sobi okumaları (sobiBalance kapalı).
//   `-testSenaryo sobiMesaj`          → Aşama D: tek Sobi mesajı (kredi harcar; yalnızca kullanıcı onayıyla).
//   `-testSenaryo oku2`               → Aşama C2: yalnızca okuyan yeni yollar (kupa geçmişi, lider tablosu, günlük soru,
//                                       publicProfiles, avatar); C2'nin yazan yolları her senaryo açılışında kapalı.
//   `-testSenaryo yaz2`               → Aşama C2: yazan yollar birer kez (günlük soru, anahtarla can, seri, avatar, rozet).
//   `-ekranSekme sobi` / `profil`     → kabuk Sobi / profil sekmesiyle açılır (Kabuk/AnaKabuk.swift).
//   `-testSenaryo girisOku`           → Aşama F: test hesabı OLMADAN; oturumsuz öğrenci giriş ekranı + yazmayan
//                                       checkEmailRegistered (e-posta kodu ve Google girişi otomatik çağrılmaz).
// Aşama F: e-posta kodu (OTP) ile giriş/kayıt, veli onayı, öğretmen şifre sıfırlama, Google ile giriş ve tek cihaz
// yoklaması bu kipte gerçek (Firebase/FirebaseKimlikServisi.swift, FirebaseGoogleGirisi.swift, FirebaseTekCihaz.swift).
// Aşama D: Sobi sohbeti, Sobi testi (recordSobiLevels, startSobiExtraTest), Sobi analizi (recordRuleTally,
// startSobiExample) ve Sobi bakiyesi bu kipte gerçek (Firebase/FirebaseSobiServisleri.swift).
//   `-firebaseDeneme`                → ayrıca Aşama A denemesi (giriş → belge okuma → getSeasonInfo → ÇIKIŞ);
//                                       otomatik girişle birlikte verilmemeli (çıkış oturumu kapatır).

/// Çalışma anı ortamı.
enum UygulamaOrtami {
    /// `-ekran <ad>`: ekran galerisi, kendi örnek verileriyle.
    case galeri
    /// Sahte servisler (Yonetim/SahteOrtam.swift).
    case sahte
    /// Gerçek Firebase (`numigo-new`).
    case firebase

    /// Açılışta bir kez hesaplanan seçim.
    static let secili: UygulamaOrtami = hesapla()

    private static func hesapla() -> UygulamaOrtami {
        if EkranGalerisi.istenenAd != nil {
            return .galeri
        }
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        if let i = argumanlar.firstIndex(of: "-ortam"), i + 1 < argumanlar.count {
            let deger: String = argumanlar[i + 1].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if deger == "sahte" {
                return .sahte
            }
            if deger == "firebase" {
                return .firebase
            }
        }
        // Aşama E (29.11.2026): argümansız açılış gerçek Firebase. Sahte ortam yalnızca `-ortam sahte` ile.
        return .firebase
    }

    /// `SorobitApp.init()` içinden bir kez çağrılır. Firebase ortamı dışında hiçbir şey yapmaz.
    static func baslat() {
        guard secili == .firebase else { return }
        let baslangic: Date = Date()
        FirebaseApp.configure()
        // Aşama E: Analytics toplama kararı configure'dan HEMEN sonra (Info.plist'te varsayılan kapalı; Firebase/FirebaseOlcum.swift).
        FirebaseOlcum.acilistaAyarla()
        let sure: Int = Int(Date().timeIntervalSince(baslangic) * 1000)
        let proje: String = FirebaseApp.app()?.options.projectID ?? "?"
        YonetimGunlugu.yaz("firebase yapılandırıldı (\(proje)) \(sure) ms")
        // Lider tablosuna skor gönderimi: Release'de açık, DEBUG test açılışlarında kapalı (Firebase/FirebaseYazim.swift).
        FirebaseAyar.gunlugeYaz()
        #if DEBUG
        // Aşama F: `-testSenaryo girisOku` oturumsuz çalışır (kalıcı oturum yalnızca yerelde kapatılır).
        FirebaseTestSenaryosu.acilistaHazirla()
        // Aşama A denemesi yalnızca `-firebaseDeneme` ile (giriş → users belgesi okuma → getSeasonInfo → çıkış).
        if ProcessInfo.processInfo.arguments.contains("-firebaseDeneme") {
            let hesap: YonetimFirebaseDenemesi.TestHesabi? = YonetimFirebaseDenemesi.argumanlardanHesap()
            Task {
                await YonetimFirebaseDenemesi.calistir(hesap: hesap)
            }
        }
        #endif
    }
}
