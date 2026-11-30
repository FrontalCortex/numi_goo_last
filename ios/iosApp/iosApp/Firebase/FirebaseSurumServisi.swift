import FirebaseRemoteConfig
import Foundation

// Zorunlu güncelleme (sürüm kilidi), Firebase kipi (`UygulamaOrtami.secili == .firebase`). `GirisSurumServisi`'nin gerçek
// uygulaması; Android karşılığı ForceUpdateManager.kt (startFetch:73-76, isBlocked:79-82, runIfAllowed:89-113).
//
// iOS'a AYRI anahtar: Remote Config `ios_min_build` (sayı; uygulama içi varsayılan 0). Bu derlemenin `CFBundleVersion`'ı
// ile karşılaştırılır; yalnızca `ios_min_build > derleme` ise kilit. Android'in `min_version_code` anahtarı iOS'ta ASLA
// okunmaz (Android versionCode'u iOS derleme numarasından çok büyük; iOS kilide düşerdi; plan bölüm 9, madde 1).
//
// Kilit YOK durumları: anahtar konsolda yok (varsayılan 0), `CFBundleVersion` tamsayı değil, değer ≤ derleme.
// Getirme hatası ya da zaman aşımında Android gibi SON ETKİNLEŞEN değerle karar verilir (ForceUpdateManager.runIfAllowed:
// süre dolunca isBlocked() o anki etkin değeri okur). Bu cihazda hiç başarılı getirme olmadıysa etkin değer varsayılan
// 0'dır → kilit yok; daha önce konsoldan gelmiş bir değer etkinse (ör. çevrimdışı açılış) o değer geçerlidir.
//
// Getirme aralığı Android ile aynı: DEBUG 0 sn (her açılışta), Release 15 dk (ForceUpdateManager.kt:53). Getirme zaman
// aşımı Android'de de verilmiyor (SDK varsayılanı); açılış en fazla SplashRules.FORCE_UPDATE_MAX_WAIT_AFTER_SPLASH_MS bekler
// (GirisModeli.acilisBasladi). Android'in öne dönüşte yeniden denetimi (checkOnResume:119-127)
// iOS'ta `oneDonusKilitliMi` (çağrı: UygulamaYoneticisi.surumKilidiniOneDonusteDenetle).
//
// "Güncelle" düğmesi App Store sayfasını henüz açmıyor (uygulama kimliği yok; Giris/GirisAkisi.swift GirisSurumKilidiGorunumu).
// Günlük: "sürüm kilidi: ios_min_build N, derleme M, zorunlu evet/hayır, kaynak remote/default/static".
@MainActor
final class FirebaseSurumServisi: GirisSurumServisi {
    static let ortak: FirebaseSurumServisi = FirebaseSurumServisi()

    /// Remote Config anahtarı (yalnızca iOS).
    static let anahtar: String = "ios_min_build"

    #if DEBUG
    static let cekmeAraligi: TimeInterval = 0
    #else
    static let cekmeAraligi: TimeInterval = 15 * 60
    #endif

    private var kuruldu: Bool = false
    private var cekmeSuruyor: Bool = false

    nonisolated init() {}

    /// Giriş akışına verilecek servis: Firebase kipinde gerçek; sahte kipte ve galeride sahte (kilit yok).
    static func secili() -> GirisSurumServisi {
        if UygulamaOrtami.secili == .firebase {
            return FirebaseSurumServisi.ortak
        }
        return SahteGirisSurumServisi()
    }

    /// Android `remoteConfig by lazy`: ayarlar ve varsayılan bir kez.
    private func yapilandirma() -> RemoteConfig {
        let rc: RemoteConfig = RemoteConfig.remoteConfig()
        if !kuruldu {
            kuruldu = true
            let ayar: RemoteConfigSettings = RemoteConfigSettings()
            ayar.minimumFetchInterval = FirebaseSurumServisi.cekmeAraligi
            rc.configSettings = ayar
            rc.setDefaults([FirebaseSurumServisi.anahtar: NSNumber(value: 0)])
        }
        return rc
    }

    /// Android startFetch: sürüyorsa yenisini başlatmaz.
    func cekmeyiBaslat() {
        if cekmeSuruyor { return }
        cekmeSuruyor = true
        let rc: RemoteConfig = yapilandirma()
        let baslangic: Date = Date()
        rc.fetchAndActivate { (durum: RemoteConfigFetchAndActivateStatus, hata: Error?) in
            // durum: 0 uzaktan getirildi, 1 önceden getirilmiş veri etkinleşti, 2 hata.
            let ham: Int = durum.rawValue
            let hataMetni: String? = hata.map { FirebaseVeri.hataKodu($0, ayrinti: false) }
            Task { @MainActor in
                FirebaseSurumServisi.ortak.cekmeBitti(durum: ham, hata: hataMetni, baslangic: baslangic)
            }
        }
    }

    private func cekmeBitti(durum: Int, hata: String?, baslangic: Date) {
        cekmeSuruyor = false
        if let h = hata {
            FirebaseVeri.yaz("remote config fetchAndActivate HATA \(h) \(FirebaseVeri.ms(baslangic)) ms (son etkin değerle karar)")
        } else {
            FirebaseVeri.yaz("remote config fetchAndActivate durum \(durum) \(FirebaseVeri.ms(baslangic)) ms")
        }
    }

    /// Android runIfAllowed → isBlocked: getirme bitene ya da süre dolana kadar bekler, sonra etkin değerle karar.
    func kilitliMi(azamiBeklemeMs: Int64) async -> Bool {
        let son: Date = Date().addingTimeInterval(Double(max(azamiBeklemeMs, 0)) / 1000.0)
        while cekmeSuruyor && Date() < son {
            try? await Task.sleep(nanoseconds: 50_000_000)
        }
        let zamanAsimi: Bool = cekmeSuruyor
        return karar(zamanAsimi: zamanAsimi)
    }

    /// Android checkOnResume (ForceUpdateManager.kt:119-127): uygulama arka plandan öne gelince ÇAĞIRANI BEKLETMEDEN çalışır.
    /// Önce son etkin değere bakar (kilitliyse hemen true); değilse getirmeyi başlatır, bitince etkinleşen değere yeniden bakar.
    /// Android yalnızca başarılı getirmede yeniden bakar; hatada etkin değer değişmediği için burada da sonuç aynı kalır.
    func oneDonusKilitliMi() async -> Bool {
        if karar(zamanAsimi: false, sessiz: true) {
            FirebaseVeri.yaz("sürüm kilidi öne dönüşte: zorunlu evet")
            return true
        }
        cekmeyiBaslat()
        while cekmeSuruyor {
            try? await Task.sleep(nanoseconds: 50_000_000)
        }
        let zorunlu: Bool = karar(zamanAsimi: false, sessiz: true)
        FirebaseVeri.yaz("sürüm kilidi öne dönüşte: zorunlu \(zorunlu ? "evet" : "hayır")")
        return zorunlu
    }

    private func karar(zamanAsimi: Bool, sessiz: Bool = false) -> Bool {
        let rc: RemoteConfig = yapilandirma()
        let deger: RemoteConfigValue = rc.configValue(forKey: FirebaseSurumServisi.anahtar)
        let enAz: Int64 = deger.numberValue.int64Value
        let kaynak: String
        switch deger.source {
        case .remote:
            kaynak = "remote"
        case .`default`:
            kaynak = "default"
        case .`static`:
            kaynak = "static"
        @unknown default:
            kaynak = "?"
        }
        let hamDerleme: String = (Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String) ?? ""
        let derleme: Int64? = Int64(hamDerleme.trimmingCharacters(in: .whitespacesAndNewlines))
        let zorunlu: Bool
        if let d = derleme {
            zorunlu = enAz > d
        } else {
            // Tamsayıya çevrilemeyen derleme numarası: güvenli taraf, kilit yok.
            zorunlu = false
        }
        let derlemeMetni: String = derleme.map { String($0) } ?? "çevrilemedi (0 sayıldı, kilit yok)"
        let ek: String = zamanAsimi ? ", getirme sürüyordu (zaman aşımı; son etkin değer)" : ""
        if !sessiz {
            FirebaseVeri.yaz("sürüm kilidi: \(FirebaseSurumServisi.anahtar) \(enAz), derleme \(derlemeMetni), zorunlu \(zorunlu ? "evet" : "hayır"), kaynak \(kaynak)\(ek)")
        }
        return zorunlu
    }
}
