import FirebaseCore
import Foundation

// Uygulamanın hangi servislerle çalıştığının çalışma anı seçimi
// (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 5.2 ve Aşama A).
//
// Seçim sırası:
//   1) `-ekran <ad>`      → ekran galerisi; Firebase HİÇ yapılandırılmaz (canlı veriye istek gitmez).
//   2) `-ortam firebase`  → FirebaseApp.configure() + (yalnızca DEBUG) Aşama A denemesi.
//   3) diğer her durum    → sahte ortam (bugünkü davranış; `-oturum acik` burada geçerli).
//
// Aşama A'da ekranlar `-ortam firebase` ile de SahteOrtam'ı kullanır; yalnızca bağlantı denenir.
// Varsayılanın Firebase'e çevrilmesi Aşama E'de (`hesapla` içindeki son satır).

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
            if deger == "firebase" {
                return .firebase
            }
        }
        return .sahte
    }

    /// `SorobitApp.init()` içinden bir kez çağrılır. Firebase ortamı dışında hiçbir şey yapmaz.
    static func baslat() {
        guard secili == .firebase else { return }
        let baslangic: Date = Date()
        FirebaseApp.configure()
        let sure: Int = Int(Date().timeIntervalSince(baslangic) * 1000)
        let proje: String = FirebaseApp.app()?.options.projectID ?? "?"
        YonetimGunlugu.yaz("firebase yapılandırıldı (\(proje)) \(sure) ms")
        #if DEBUG
        // Aşama A denemesi: giriş → users belgesi okuma → getSeasonInfo → çıkış. Hiçbir şey yazmaz.
        let hesap: YonetimFirebaseDenemesi.TestHesabi? = YonetimFirebaseDenemesi.argumanlardanHesap()
        Task {
            await YonetimFirebaseDenemesi.calistir(hesap: hesap)
        }
        #endif
    }
}
