import FirebaseAuth
import FirebaseFunctions
import Foundation
import Shared

// `KimlikServisi`'nin Firebase uygulaması, Aşama B kapsamı (ios/docs/FIREBASE_BAGLANTI_PLANI.md, 3.1 ve 7):
//   mevcutOturum, cikisYap, epostaKayitliMi, sifreIleGiris, tekCihazVerisi, oturumuBuCihazaAl.
// OTP, Google, Apple, veli onayı ve şifre sıfırlama Aşama F'dedir: bu kipte HİÇBİR şey yazmadan
// hata verirler (giriş ekranı "Kod gönderilemedi" gibi kendi varsayılan metnini gösterir).
//
// Android karşılıkları (app/src/main/java/com/example/app/):
//   mevcutOturum       FirebaseAuth.currentUser + `users/{uid}` (auth/AuthManager.kt cacheBasicUser:185-192)
//   cikisYap           AuthManager.logout:1228-1231 (auth.signOut). FCM jetonu iOS'ta henüz yok.
//   epostaKayitliMi    AuthManager.isEmailRegistered:276-303 (`checkEmailRegistered`)
//   sifreIleGiris      AuthManager.loginTeacher:758-786 (signInWithEmailAndPassword → rol TEACHER)
//   tekCihazVerisi     SessionDeviceManager.requireLoggedInAndSingleDevice:114-153 (okuma kısmı)
//   oturumuBuCihazaAl  SessionDeviceManager.claimActiveSessionIfLoggedIn:35-47
//
// Okunan `users/{uid}` belgesi önbellekte tutulur ve sahte ortamın bellek modeline yansıtılır
// (FirebaseOrtam.belgeyiYansit): profil, seri ve can kuralı belgeyi oradan okur.
@MainActor
final class FirebaseKimlikServisi: KimlikServisi {
    let kayit: FirebaseKullaniciKayitServisi
    /// Son okunan `users/{uid}` belgesi (zamanlar epoch ms) ve sahibi.
    private(set) var belge: [String: Any]? = nil
    private var belgeSahibi: String? = nil

    nonisolated init(kayit: FirebaseKullaniciKayitServisi) {
        self.kayit = kayit
    }

    /// Belge önbelleğini günceller ve bellek modeline yansıtır.
    func belgeyiAyarla(uid: String, belge yeni: [String: Any]) {
        belge = yeni
        belgeSahibi = uid
        if let oturum = mevcutOturum {
            FirebaseOrtam.belgeyiYansit(oturum: oturum, belge: yeni)
        }
    }

    // MARK: Oturum durumu

    var mevcutOturum: GirisOturumu? {
        guard let kullanici = Auth.auth().currentUser else {
            return nil
        }
        let kurallar = AuthRules.shared
        let alanlar: [String: Any]? = belgeSahibi == kullanici.uid ? belge : nil
        let eposta: String = kullanici.email ?? ((alanlar?[kurallar.FIELD_EMAIL] as? String) ?? "")
        let ad: String = (alanlar?[kurallar.FIELD_NAME] as? String) ?? (kullanici.displayName ?? "")
        let rol: String = (alanlar?[kurallar.FIELD_ROLE] as? String) ?? kurallar.ROLE_STUDENT
        let kimlik: String = (alanlar?[kurallar.FIELD_USER_ID] as? String) ?? ""
        return GirisOturumu(uid: kullanici.uid, eposta: eposta, ad: ad, rol: rol, kullaniciKimligi: kimlik)
    }

    func cikisYap() async {
        oturumuKapat()
    }

    /// Beklemeden oturumu kapatır (Auth.signOut eşzamanlıdır); belge önbelleği boşalır.
    func oturumuKapat() {
        do {
            try Auth.auth().signOut()
            FirebaseVeri.yaz("çıkış tamam")
        } catch {
            FirebaseVeri.yaz("çıkış HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
        }
        belge = nil
        belgeSahibi = nil
    }

    // MARK: E-posta + doğrulama kodu

    func epostaKayitliMi(eposta: String) async -> GirisEpostaKaydi {
        let kurallar = AuthRules.shared
        let govde: [String: Any] = kurallar.checkEmailRegisteredPayload(email: eposta)
        let baslangic: Date = Date()
        do {
            let sonuc: HTTPSCallableResult = try await Functions.functions()
                .httpsCallable("checkEmailRegistered")
                .call(govde)
            let veri: [AnyHashable: Any]? = sonuc.data as? [AnyHashable: Any]
            let ayrik = kurallar.parseEmailRegisteredResult(data: veri)
            let kayitli: Bool = ayrik.first?.boolValue ?? false
            let uid: String? = ayrik.second as String?
            let rol: String? = ayrik.third as String?
            FirebaseVeri.yaz("checkEmailRegistered tamam (kayıtlı \(kayitli)) \(FirebaseVeri.ms(baslangic)) ms")
            return GirisEpostaKaydi(kayitli: kayitli, uid: uid, rol: rol)
        } catch {
            // Android: hata dalında (false, null, null).
            FirebaseVeri.yaz("checkEmailRegistered HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            return GirisEpostaKaydi(kayitli: false, uid: nil, rol: nil)
        }
    }

    func dogrulamaKoduGonder(eposta: String, amac: String) async throws {
        throw sonrakiAsama("dogrulamaKoduGonder")
    }

    func girisKodunuDogrula(eposta: String, kod: String) async throws -> GirisOturumu {
        throw sonrakiAsama("girisKodunuDogrula")
    }

    func kayitKodunuDogrula(
        eposta: String,
        kod: String,
        bekleyen: GirisBekleyenKayit?,
        dogumYili: Int?,
        kaynak: String?
    ) async throws -> GirisOturumu {
        throw sonrakiAsama("kayitKodunuDogrula")
    }

    // MARK: 13 yaş altı (Aşama F)

    func veliKayitKoduGonder(cocukEposta: String, veliEposta: String, dogumYili: Int, kaynak: String?) async throws {
        throw sonrakiAsama("veliKayitKoduGonder")
    }

    func cocukEpostasiniDogrula(eposta: String, kod: String, dogumYili: Int) async throws {
        throw sonrakiAsama("cocukEpostasiniDogrula")
    }

    func saglayiciVeliOnayiIste(veliEposta: String, dogumYili: Int, kaynak: String?) async throws {
        throw sonrakiAsama("saglayiciVeliOnayiIste")
    }

    func saglayiciVeliOnayiniDogrula(kod: String) async throws -> GirisOturumu {
        throw sonrakiAsama("saglayiciVeliOnayiniDogrula")
    }

    /// Android'de yarım Auth kaydını SİLER; bu aşamada canlı hesaba dokunulmaz (yalnızca günlük).
    func yarimKaydiSil() async {
        FirebaseVeri.yaz("yarimKaydiSil atlandı (Aşama F; canlı hesap silinmez)")
    }

    // MARK: E-posta + şifre

    /// Android loginTeacher: her Auth hatasında aynı metin; belge okunamazsa da aynı metin; rol öğretmen
    /// değilse MESSAGE_NOT_TEACHER (Android oturumu açık bırakır; burada kapatılır, belge yazılmaz).
    func sifreIleGiris(eposta: String, sifre: String) async throws -> GirisOturumu {
        let kurallar = AuthRules.shared
        let uid: String
        do {
            uid = try await sifreIleOturumAc(eposta: eposta, sifre: sifre)
        } catch {
            throw GirisHatasi(kurallar.MESSAGE_WRONG_PASSWORD_OR_EMAIL)
        }
        let okunan: [String: Any]?
        do {
            okunan = try await kayit.belgeOku(uid: uid)
        } catch {
            FirebaseVeri.yaz("users belgesi HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            await cikisYap()
            throw GirisHatasi(kurallar.MESSAGE_WRONG_PASSWORD_OR_EMAIL)
        }
        let rol: String = (okunan?[kurallar.FIELD_ROLE] as? String) ?? ""
        guard rol == kurallar.ROLE_TEACHER, let alanlar = okunan else {
            await cikisYap()
            throw GirisHatasi(kurallar.MESSAGE_NOT_TEACHER)
        }
        belgeyiAyarla(uid: uid, belge: alanlar)
        guard let oturum = mevcutOturum else {
            throw GirisHatasi(kurallar.MESSAGE_WRONG_PASSWORD_OR_EMAIL)
        }
        return oturum
    }

    /// Yalnızca Auth girişi (rol denetimi yok); uid döner. DEBUG test hesabı girişi ve `sifreIleGiris`
    /// bunu kullanır. Auth hata metni günlüğe yazılmaz (yalnızca alan + kod).
    func sifreIleOturumAc(eposta: String, sifre: String) async throws -> String {
        let baslangic: Date = Date()
        do {
            let sonuc: AuthDataResult = try await Auth.auth().signIn(withEmail: eposta, password: sifre)
            FirebaseVeri.yaz("giriş tamam uid=\(FirebaseVeri.kisaUid(sonuc.user.uid)) \(FirebaseVeri.ms(baslangic)) ms")
            return sonuc.user.uid
        } catch {
            FirebaseVeri.yaz("giriş HATA \(FirebaseVeri.hataKodu(error, ayrinti: false)) \(FirebaseVeri.ms(baslangic)) ms")
            throw error
        }
    }

    func sifreIleKayit(eposta: String, ad: String, sifre: String) async throws -> GirisOturumu {
        // Arayüzde kullanılmıyor; canlı Auth'ta hesap açmaz.
        throw sonrakiAsama("sifreIleKayit")
    }

    // MARK: Şifre sıfırlama (Aşama F)

    func sifreSifirlamaKodunuDogrula(eposta: String, kod: String) async throws {
        throw sonrakiAsama("sifreSifirlamaKodunuDogrula")
    }

    func sifreyiSifirla(eposta: String, kod: String, yeniSifre: String) async throws {
        throw sonrakiAsama("sifreyiSifirla")
    }

    func sifreSifirlamaEpostasiGonder(eposta: String) async throws {
        throw sonrakiAsama("sifreSifirlamaEpostasiGonder")
    }

    // MARK: Üçüncü taraf girişleri (Aşama F / G)

    func googleIleGiris(otomatikKayit: Bool, dogumYili: Int?, kaynak: String?) async throws -> GirisOturumu {
        throw sonrakiAsama("googleIleGiris")
    }

    func appleIleGiris(otomatikKayit: Bool, dogumYili: Int?, kaynak: String?) async throws -> GirisOturumu {
        throw sonrakiAsama("appleIleGiris")
    }

    // MARK: Tek cihaz oturumu

    /// Android requireLoggedInAndSingleDevice'ın okuma kısmı: belge yoksa `belgeVar = false`
    /// (karar: çıkış + giriş ekranı); okuma hatası fırlatılır (karar: giriş ekranı).
    func tekCihazVerisi() async throws -> GirisTekCihazVerisi {
        guard let kullanici = Auth.auth().currentUser else {
            return GirisTekCihazVerisi(belgeVar: false, aktifCihazKimligi: nil, sonGuncellemeMs: nil)
        }
        let okunan: [String: Any]?
        do {
            okunan = try await kayit.belgeOku(uid: kullanici.uid)
        } catch {
            FirebaseVeri.yaz("tek cihaz okuma HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw error
        }
        guard let alanlar = okunan else {
            FirebaseVeri.yaz("tek cihaz: users belgesi yok")
            return GirisTekCihazVerisi(belgeVar: false, aktifCihazKimligi: nil, sonGuncellemeMs: nil)
        }
        belgeyiAyarla(uid: kullanici.uid, belge: alanlar)
        let kurallar = SessionDeviceRules.shared
        let cihaz: String? = alanlar[kurallar.FIELD_ACTIVE_DEVICE_ID] as? String
        let zaman: Int64? = FirebaseVeri.uzunSayi(alanlar[kurallar.FIELD_ACTIVE_SESSION_UPDATED_AT])
        return GirisTekCihazVerisi(belgeVar: true, aktifCihazKimligi: cihaz, sonGuncellemeMs: zaman)
    }

    /// SessionDeviceRules.claimUpdate alanları (`activeDeviceId`, `activeSessionUpdatedAt` → Timestamp)
    /// `users/{uid}` belgesine `update` ile yazılır. Hata yutulur (Android'de dinleyici yok).
    func oturumuBuCihazaAl(cihazKimligi: String) async {
        guard let kullanici = Auth.auth().currentUser else { return }
        let alanlar: [String: Any] = SessionDeviceRules.shared.claimUpdate(
            deviceId: cihazKimligi,
            nowMs: GirisYerelDepo.simdiMs()
        )
        let baslangic: Date = Date()
        do {
            try await kayit.alanlariGuncelle(uid: kullanici.uid, alanlar: alanlar)
            FirebaseVeri.yaz("tek cihaz alanları yazıldı: [\(alanlar.keys.sorted().joined(separator: ", "))] \(FirebaseVeri.ms(baslangic)) ms")
            if var yeni = belge, belgeSahibi == kullanici.uid {
                for (anahtar, deger) in alanlar {
                    yeni[anahtar] = deger
                }
                belgeyiAyarla(uid: kullanici.uid, belge: yeni)
            }
        } catch {
            FirebaseVeri.yaz("tek cihaz yazımı HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }
    }

    // MARK: Yardımcı

    /// Bu aşamada bağlanmayan yöntem: hiçbir şey yazmaz, ekran kendi varsayılan hata metnini gösterir.
    private func sonrakiAsama(_ ad: String) -> GirisHatasi {
        FirebaseVeri.yaz("\(ad) henüz bağlı değil (Aşama F)")
        return GirisHatasi(nil)
    }
}
