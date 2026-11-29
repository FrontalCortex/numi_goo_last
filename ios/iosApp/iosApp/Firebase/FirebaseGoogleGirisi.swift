import FirebaseCore
import Foundation
import GoogleSignIn
import Shared
import UIKit

// Google ile girişin cihaz tarafı, Aşama F (ios/docs/FIREBASE_BAGLANTI_PLANI.md, 4.5). Yalnızca Firebase kipinde
// (`-ortam firebase`) kullanılır; sahte ve galeri kiplerinde hiçbir yöntemi çağrılmaz.
//
// Android karşılığı (app/src/main/java/com/example/app/):
//   auth/AuthManager.initialize        GoogleSignInOptions.requestIdToken(default_web_client_id) — iOS'ta istemci
//                                      kimliği GoogleService-Info.plist'in CLIENT_ID'si (FirebaseApp seçenekleri)
//   LoginActivity / RegisterActivity   GoogleSignIn.getClient(...).signOut() ve signInIntent → hesap seçimi
//   AuthManager.handleGoogleSignInResult  iptal (12501) → AuthRules.MESSAGE_GOOGLE_CANCELLED
//   AuthManager.signInWithGoogle       idToken yoksa "Google hesap bilgisi alınamadı" (Firebase'e çevirme
//                                      FirebaseKimlikServisi.googleIleGiris'te)
//
// URL şeması: GoogleSignIn, REVERSED_CLIENT_ID şeması Info.plist'te kayıtlı değilse NSException atar (uygulama
// çöker). Şema project.yml'deki `info:` ile eklenir; burada çağrıdan önce denetlenir, eksikse hata metni döner.
// Günlüğe e-posta, ad ya da jeton yazılmaz.
@MainActor
enum FirebaseGoogleGirisi {
    /// Hesap seçiminin sonucu (jetonlar yalnızca bellekte, Firebase kimlik bilgisine çevrilmek için).
    struct Hesap {
        let kimlikJetonu: String
        let erisimJetonu: String
    }

    /// GoogleService-Info.plist'teki CLIENT_ID (FirebaseApp.configure sonrası).
    static var istemciKimligi: String? {
        let kimlik: String? = FirebaseApp.app()?.options.clientID
        guard let deger = kimlik, !deger.isEmpty else { return nil }
        return deger
    }

    /// REVERSED_CLIENT_ID: CLIENT_ID'nin noktalı parçaları ters sırada
    /// ("123-abc.apps.googleusercontent.com" → "com.googleusercontent.apps.123-abc").
    static var tersIstemciKimligi: String? {
        guard let kimlik = istemciKimligi else { return nil }
        return kimlik.split(separator: ".").reversed().joined(separator: ".")
    }

    /// Info.plist'in CFBundleURLTypes listesinde REVERSED_CLIENT_ID şeması var mı.
    static var urlSemasiKayitli: Bool {
        guard let beklenen = tersIstemciKimligi else { return false }
        let turler: [[String: Any]] = (Bundle.main.object(forInfoDictionaryKey: "CFBundleURLTypes") as? [[String: Any]]) ?? []
        for tur in turler {
            let semalar: [String] = (tur["CFBundleURLSchemes"] as? [String]) ?? []
            if semalar.contains(beklenen) {
                return true
            }
        }
        return false
    }

    /// `onOpenURL` (UygulamaKokGorunumu). Firebase kipi dışında URL'ye dokunulmaz.
    @discardableResult
    static func urlIsle(_ url: URL) -> Bool {
        guard UygulamaOrtami.secili == .firebase else { return false }
        let islendi: Bool = GIDSignIn.sharedInstance.handle(url)
        FirebaseVeri.yaz("google URL geri dönüşü \(islendi ? "işlendi" : "Google'a ait değil")")
        return islendi
    }

    /// Google oturumunu kapatır (Android: GoogleSignIn.getClient(...).signOut()). Hesap seçimi her seferinde açılsın
    /// diye girişten önce ve uygulama çıkışında çağrılır.
    static func cikis() {
        GIDSignIn.sharedInstance.signOut()
    }

    /// Hesap seçimi. Hatalar `GirisHatasi` olarak döner: vazgeçme MESSAGE_GOOGLE_CANCELLED (ekran sessiz kalır),
    /// kimlik jetonu yoksa MESSAGE_GOOGLE_NO_TOKEN, yapılandırma eksikse açıklayıcı metin.
    static func hesapSec() async throws -> Hesap {
        let kurallar = AuthRules.shared
        guard let kimlik = istemciKimligi else {
            FirebaseVeri.yaz("google HATA: istemci kimliği (CLIENT_ID) yok")
            throw GirisHatasi(Metin.al("ui_google_girisi_basarisiz"))
        }
        guard urlSemasiKayitli else {
            // GoogleSignIn burada çökerdi; Info.plist eki (project.yml `info:`) derlemeye girmemiş demektir.
            FirebaseVeri.yaz("google HATA: REVERSED_CLIENT_ID URL şeması Info.plist'te yok")
            throw GirisHatasi(Metin.al("ui_google_girisi_basarisiz"))
        }
        guard let sunan = FirebaseGoogleGirisi.ustDenetleyici() else {
            FirebaseVeri.yaz("google HATA: sunulacak ekran bulunamadı")
            throw GirisHatasi(Metin.al("ui_google_girisi_basarisiz"))
        }
        GIDSignIn.sharedInstance.configuration = GIDConfiguration(clientID: kimlik)
        // Android: her girişten önce signOut (hesap seçici yeniden açılsın).
        cikis()
        let baslangic: Date = Date()
        let sonuc: GIDSignInResult
        do {
            sonuc = try await GIDSignIn.sharedInstance.signIn(withPresenting: sunan)
        } catch {
            if let googleHatasi = error as? GIDSignInError, googleHatasi.code == .canceled {
                FirebaseVeri.yaz("google hesap seçimi iptal \(FirebaseVeri.ms(baslangic)) ms")
                throw GirisHatasi(kurallar.MESSAGE_GOOGLE_CANCELLED)
            }
            let ns: NSError = error as NSError
            FirebaseVeri.yaz("google hesap seçimi HATA \(ns.domain) \(ns.code) \(FirebaseVeri.ms(baslangic)) ms")
            // Android: "Google girişi başarısız (Hata: <kod>): <ayrıntı>" (ui_google_girisi_basarisiz_hata_x_x).
            throw GirisHatasi(Metin.al("ui_google_girisi_basarisiz_hata_x_x", String(ns.code), ns.localizedDescription))
        }
        guard let kimlikJetonu = sonuc.user.idToken?.tokenString, !kimlikJetonu.isEmpty else {
            FirebaseVeri.yaz("google HATA: kimlik jetonu yok")
            throw GirisHatasi(Metin.al("ui_google_hesap_bilgisi_alinamadi_lutfen_tekrar"))
        }
        FirebaseVeri.yaz("google hesap seçildi \(FirebaseVeri.ms(baslangic)) ms")
        return Hesap(kimlikJetonu: kimlikJetonu, erisimJetonu: sonuc.user.accessToken.tokenString)
    }

    /// Ön plandaki pencerenin en üstte sunulan denetleyicisi (GoogleSignIn sayfası bunun üstünde açılır).
    private static func ustDenetleyici() -> UIViewController? {
        let sahneler: [UIWindowScene] = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let pencereler: [UIWindow] = sahneler.flatMap { $0.windows }
        let pencere: UIWindow? = pencereler.first(where: { $0.isKeyWindow }) ?? pencereler.first
        var ust: UIViewController? = pencere?.rootViewController
        while let sunulan = ust?.presentedViewController {
            ust = sunulan
        }
        return ust
    }
}
