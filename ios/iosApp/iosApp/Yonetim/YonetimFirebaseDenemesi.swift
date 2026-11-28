#if DEBUG
import FirebaseAuth
import FirebaseFirestore
import FirebaseFunctions
import Foundation

// Firebase bağlantısının Aşama A denemesi (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 7).
// Yalnızca DEBUG derlemesinde, `-ortam firebase -firebaseDeneme` ile açılınca çalışır (UygulamaOrtami.baslat).
// Aşama B'den beri `-testEposta/-testSifre` tek başına otomatik girişi açar (UygulamaYoneticisi); bu deneme
// sonunda ÇIKIŞ yaptığı için yalnızca ayrı argümanla çalışır. `TestHesabi` ikisinde de kullanılır.
//
// Sıra: e-posta/şifre ile giriş → `users/{uid}` belgesini okuma → `getSeasonInfo` callable'ı → çıkış.
// Canlı veriye HİÇBİR ŞEY yazmaz. `getSeasonInfo` sunucuda yalnızca saat/sezon hesaplar
// (functions/index.js:2165) ve oturum ister; bölge varsayılan (us-central1, Android gibi).
//
// Günlük kuralı: e-posta ve şifre hiçbir satıra yazılmaz; belgeden yalnızca alan ADLARI ve sayısı,
// callable yanıtından yalnızca anahtar adları yazılır. uid'nin yalnızca ilk 6 karakteri yazılır.
// Her satır "[sorobit] firebase …" biçimindedir (YonetimGunlugu).
//
// Anahtar zinciri: imzasız ya da hak (entitlement) dosyasız simülatör uygulamasında Firebase Auth
// oturumu kaydedemeyebilir (-34018 → Auth hata kodu 17995 `keychainError`). Bu durumda hata
// günlüğe yazılır ve sonraki adımlar yine denenir (beklenen sonuçları: izin/oturum hatası).
enum YonetimFirebaseDenemesi {
    /// Başlatma argümanlarından gelen test hesabı (`-testEposta <e> -testSifre <s>`).
    struct TestHesabi {
        let eposta: String
        let sifre: String
    }

    /// İkisi de verilmiş ve boş değilse test hesabı; yoksa nil.
    static func argumanlardanHesap() -> TestHesabi? {
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        guard let eposta = deger(argumanlar, "-testEposta"),
              let sifre = deger(argumanlar, "-testSifre") else {
            return nil
        }
        return TestHesabi(eposta: eposta, sifre: sifre)
    }

    private static func deger(_ argumanlar: [String], _ ad: String) -> String? {
        guard let i = argumanlar.firstIndex(of: ad), i + 1 < argumanlar.count else { return nil }
        let deger: String = argumanlar[i + 1].trimmingCharacters(in: .whitespacesAndNewlines)
        return deger.isEmpty ? nil : deger
    }

    /// Denemenin tamamı. Hata hiçbir adımda uygulamayı durdurmaz; yalnızca günlüğe yazılır.
    static func calistir(hesap: TestHesabi?) async {
        yaz("deneme basladi (test hesabi \(hesap == nil ? "yok" : "var"))")
        guard let hesap = hesap else {
            yaz("test hesabı verilmedi; giriş ve belge okuma atlandı")
            // getSeasonInfo oturum ister: oturumsuz çağrı `unauthenticated` dönmeli. Bu da
            // bölgenin ve işlevin bulunduğunu kanıtlar (yanlış bölgede `not-found` gelir).
            await sezonBilgisi(oturumlu: false)
            yaz("deneme bitti")
            return
        }

        // 1) Giriş.
        var uid: String? = nil
        let girisBaslangic: Date = Date()
        do {
            let sonuc: AuthDataResult = try await Auth.auth().signIn(withEmail: hesap.eposta, password: hesap.sifre)
            uid = sonuc.user.uid
            yaz("giriş tamam uid=\(String(sonuc.user.uid.prefix(6)))… \(ms(girisBaslangic)) ms")
        } catch {
            yaz("giriş HATA \(hataKodu(error, ayrinti: false)) \(ms(girisBaslangic)) ms")
            // Oturum anahtar zincirine kaydedilemese de kullanıcı bazen bellekte kurulur; devam edilir.
            uid = Auth.auth().currentUser?.uid
            if let uid = uid {
                yaz("giriş hatasına rağmen currentUser var uid=\(String(uid.prefix(6)))…")
            }
        }

        // 2) users/{uid} belgesi (yalnızca okuma).
        if let uid = uid {
            await kullaniciBelgesi(uid: uid)
        } else {
            yaz("users belgesi atlandı (oturum yok)")
        }

        // 3) getSeasonInfo.
        await sezonBilgisi(oturumlu: uid != nil)

        // 4) Çıkış.
        do {
            try Auth.auth().signOut()
            yaz("çıkış tamam")
        } catch {
            yaz("çıkış HATA \(hataKodu(error, ayrinti: false))")
        }
        yaz("deneme bitti")
    }

    /// `users/{uid}` belgesini okur; yalnızca var/yok, alan sayısı ve alan adları yazılır.
    private static func kullaniciBelgesi(uid: String) async {
        let baslangic: Date = Date()
        do {
            let belge: DocumentSnapshot = try await Firestore.firestore()
                .collection("users").document(uid).getDocument()
            let alanlar: [String] = (belge.data() ?? [:]).keys.sorted()
            let kaynak: String = belge.metadata.isFromCache ? "önbellek" : "sunucu"
            yaz("users belgesi: \(belge.exists ? "var" : "yok") (\(kaynak)), \(alanlar.count) alan: [\(alanlar.joined(separator: ", "))] \(ms(baslangic)) ms")
        } catch {
            yaz("users belgesi HATA \(hataKodu(error, ayrinti: true)) \(ms(baslangic)) ms")
        }
    }

    /// `getSeasonInfo` callable'ı; yalnızca yanıtın anahtar adları yazılır.
    private static func sezonBilgisi(oturumlu: Bool) async {
        let etiket: String = oturumlu ? "oturumlu" : "oturumsuz"
        let baslangic: Date = Date()
        do {
            let islev: HTTPSCallable = Functions.functions().httpsCallable("getSeasonInfo")
            let sonuc: HTTPSCallableResult = try await islev.call()
            let anahtarlar: [String] = ((sonuc.data as? [String: Any]) ?? [:]).keys.sorted()
            yaz("getSeasonInfo (\(etiket)) tamam, anahtarlar: [\(anahtarlar.joined(separator: ", "))] \(ms(baslangic)) ms")
        } catch {
            yaz("getSeasonInfo (\(etiket)) HATA \(hataKodu(error, ayrinti: true)) \(ms(baslangic)) ms")
        }
    }

    // MARK: - Yardımcılar

    private static func yaz(_ mesaj: String) {
        YonetimGunlugu.yaz("firebase \(mesaj)")
    }

    private static func ms(_ baslangic: Date) -> Int {
        return Int(Date().timeIntervalSince(baslangic) * 1000)
    }

    /// Hata alanı + kodu (+ bilinen adı). `ayrinti` yalnızca Firestore/Functions için açılır:
    /// Auth hata metinleri bu denemede yazılmaz (kimlik bilgisi içermesin diye).
    private static func hataKodu(_ hata: Error, ayrinti: Bool) -> String {
        let ns: NSError = hata as NSError
        var metin: String = "\(ns.domain) \(ns.code)"
        if let ad = bilinenAd(ns) {
            metin += " (\(ad))"
        }
        if ayrinti {
            let aciklama: String = String(ns.localizedDescription.prefix(160))
            metin += ": \(aciklama)"
        }
        return metin
    }

    private static func bilinenAd(_ ns: NSError) -> String? {
        if ns.domain == "FIRAuthErrorDomain" {
            switch ns.code {
            case 17995: return "keychainError: anahtar zinciri, imza/hak dosyasına bak"
            case 17009: return "wrongPassword"
            case 17004: return "invalidCredential"
            case 17011: return "userNotFound"
            case 17008: return "invalidEmail"
            case 17020: return "networkError"
            case 17010: return "tooManyRequests"
            case 17005: return "userDisabled"
            case 17999: return "internalError"
            default: return nil
            }
        }
        if ns.domain == "com.firebase.functions" {
            switch ns.code {
            case 16: return "unauthenticated"
            case 5: return "not-found"
            case 7: return "permission-denied"
            case 13: return "internal"
            case 14: return "unavailable"
            case 4: return "deadline-exceeded"
            default: return nil
            }
        }
        if ns.domain == "FIRFirestoreErrorDomain" {
            switch ns.code {
            case 7: return "permission-denied"
            case 14: return "unavailable"
            case 16: return "unauthenticated"
            default: return nil
            }
        }
        return nil
    }
}
#endif
