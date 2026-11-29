import FirebaseAuth
import FirebaseFunctions
import Foundation
import Shared

// `KimlikServisi`'nin Firebase uygulaması (ios/docs/FIREBASE_BAGLANTI_PLANI.md, 3.1 ve 7).
//   Aşama B: mevcutOturum, cikisYap, epostaKayitliMi, sifreIleGiris, tekCihazVerisi, oturumuBuCihazaAl.
//   Aşama F: öğrenci e-posta kodu (OTP) ile giriş ve kayıt, 13 yaş altı veli onayı, yarım kaydın temizliği,
//            öğretmen şifre sıfırlama, Google ile giriş/kayıt.
// Apple ile giriş Apple Developer hesabı gerektirir (plan bölüm 8): bu kipte hiçbir şey yazmadan hata verir
// (ekran "Apple ile giriş başarısız" metnini gösterir). `sifreIleKayit` arayüzde kullanılmıyor; canlı Auth'ta
// hesap açmamak için bağlanmadı.
//
// Android karşılıkları (app/src/main/java/com/example/app/):
//   mevcutOturum                 FirebaseAuth.currentUser + `users/{uid}` (auth/AuthManager.kt cacheBasicUser:185-192)
//   cikisYap                     AuthManager.logout:1228-1231 (auth.signOut) + Google oturumu. FCM jetonu iOS'ta henüz yok.
//   epostaKayitliMi              AuthManager.isEmailRegistered:276-296 (`checkEmailRegistered`)
//   dogrulamaKoduGonder          AuthManager.sendStudentVerificationCode:976-1015 (`sendStudentVerificationCode`)
//   girisKodunuDogrula           AuthManager.verifyLoginWithOTP:378-418 (`verifyLoginCode` → signInWithCustomToken)
//   kayitKodunuDogrula           AuthManager.verifyStudentCode(autoLogin = true):1167-1226 (`verifyRegistrationCode`)
//   veliKayitKoduGonder          AuthManager.sendParentalRegistrationCode:1035-1053
//   cocukEpostasiniDogrula       AuthManager.verifyChildEmailForParentalConsent:1061-1083
//   saglayiciVeliOnayiIste       AuthManager.requestGoogleParentalConsent:1089-1110
//   saglayiciVeliOnayiniDogrula  AuthManager.confirmGoogleParentalConsent:1117-1153 (`confirmParentalConsent`)
//   yarimKaydiSil                RegisterActivity.deleteIncompleteAuthUser:131-153
//   sifreIleGiris                AuthManager.loginTeacher:758-786 (signInWithEmailAndPassword → rol TEACHER)
//   sifreSifirlamaKodunuDogrula  AuthManager.verifyTeacherPasswordResetCode:151-165
//   sifreyiSifirla               AuthManager.resetTeacherPassword:168-183
//   sifreSifirlamaEpostasiGonder AuthManager.sendPasswordResetEmail:118-130 (arayüzde kullanılmıyor)
//   googleIleGiris               AuthManager.signInWithGoogle:420-665 (hesap seçimi Firebase/FirebaseGoogleGirisi.swift)
//   tekCihazVerisi               SessionDeviceManager.requireLoggedInAndSingleDevice:114-153 (okuma kısmı)
//   oturumuBuCihazaAl            SessionDeviceManager.claimActiveSessionIfLoggedIn:35-47
// Yoklama (60 sn) ve başka cihaz dinleyicisi: Firebase/FirebaseTekCihaz.swift.
//
// Callable gövdeleri ortak koddan (AuthRules.*Payload; Android'in birebir kopyası), dil alanı `lang` Android gibi
// her kod gönderiminde eklenir. Sunucu hatası Android `serverErrorText` kuralıyla metne çevrilir (Türkçede sunucunun
// mesajı, diğer dillerde koddan genel metin). Günlüğe e-posta, kod, şifre ya da jeton YAZILMAZ: callable adı, istek ve
// yanıt ALAN ADLARI, hata kodu ve süre (FirebaseCagri.cagir).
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
        // Aşama E: Analytics kullanıcı özellikleri (user_role, tester, age_group; Android MainActivity.kt:2726-2737).
        FirebaseOlcum.kullaniciBelgesi(yeni)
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

    /// Beklemeden oturumu kapatır (Auth.signOut eşzamanlıdır); belge önbelleği boşalır. Google oturumu da
    /// kapanır (plan 3.1; bir sonraki Google girişinde hesap seçici yeniden açılır).
    func oturumuKapat() {
        do {
            try Auth.auth().signOut()
            FirebaseVeri.yaz("çıkış tamam")
        } catch {
            FirebaseVeri.yaz("çıkış HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
        }
        FirebaseGoogleGirisi.cikis()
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
                .httpsCallable(kurallar.FN_CHECK_EMAIL_REGISTERED)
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

    /// `sendStudentVerificationCode {email, purpose, lang}` → `{emailed}`. GERÇEK e-posta gönderir; yalnızca
    /// kullanıcının düğmesiyle çağrılır (otomatik denemede hiçbir yerden çağrılmaz).
    func dogrulamaKoduGonder(eposta: String, amac: String) async throws {
        let kurallar = AuthRules.shared
        var govde: [String: Any] = kurallar.sendVerificationCodePayload(email: eposta, purpose: amac)
        govde["lang"] = Metin.dil
        try await kodGonder(govde, amac: amac)
    }

    /// `verifyLoginCode {email, code}` → `{token}` → signIn(withCustomToken:) → `users/{uid}` (rol öğrenci olmalı).
    func girisKodunuDogrula(eposta: String, kod: String) async throws -> GirisOturumu {
        let kurallar = AuthRules.shared
        let yanit: [String: Any]
        do {
            yanit = try await FirebaseCagri.cagir(kurallar.FN_VERIFY_LOGIN_CODE, kurallar.verifyLoginCodePayload(email: eposta, code: kod))
        } catch {
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_kod_dogrulanamadi")))
        }
        let uid: String = try await ozelJetonlaGir(yanit)
        let okunan: [String: Any]?
        do {
            okunan = try await kayit.belgeOku(uid: uid)
        } catch {
            // Android: belge okunamazsa giriş yine başarılı sayılır (tek cihaz denetimi belgeyi yeniden okur).
            FirebaseVeri.yaz("users belgesi HATA \(FirebaseVeri.hataKodu(error, ayrinti: true)); giriş sürüyor")
            return try acikOturum()
        }
        let rol: String? = okunan?[kurallar.FIELD_ROLE] as? String
        if !kurallar.isOtpLoginAllowed(roleField: rol) {
            oturumuKapat()
            throw GirisHatasi(Metin.al("ui_bu_hesap_ogretmen_hesabi_ogrenci_giris"))
        }
        if let alanlar = okunan {
            belgeyiAyarla(uid: uid, belge: alanlar)
        }
        return try acikOturum()
    }

    /// `verifyRegistrationCode {email, code, [name], [password], [role], [birthYear], [acquisitionSource]}` → `{token}`.
    /// Hesabı ve `users/{uid}` belgesini SUNUCU açar (veli koduyla gelen 13 yaş altı kayıt da). Ardından
    /// signIn(withCustomToken:) ve belge okuması (Android autoLogin = true).
    func kayitKodunuDogrula(
        eposta: String,
        kod: String,
        bekleyen: GirisBekleyenKayit?,
        dogumYili: Int?,
        kaynak: String?
    ) async throws -> GirisOturumu {
        let kurallar = AuthRules.shared
        let bekleyenKayit: AuthRules.PendingRegistration? = bekleyen.map {
            AuthRules.PendingRegistration(name: $0.ad, password: $0.sifre, role: $0.rol)
        }
        let kutuluYil: KotlinInt? = dogumYili.map { KotlinInt(int: Int32($0)) }
        let govde: [String: Any] = kurallar.verifyRegistrationCodePayload(
            email: eposta,
            code: kod,
            pending: bekleyenKayit,
            birthYear: kutuluYil,
            acquisitionSource: kaynak
        )
        let yanit: [String: Any]
        do {
            yanit = try await FirebaseCagri.cagir(kurallar.FN_VERIFY_REGISTRATION_CODE, govde)
        } catch {
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_kod_dogrulanamadi")))
        }
        let uid: String = try await ozelJetonlaGir(yanit)
        do {
            if let alanlar = try await kayit.belgeOku(uid: uid) {
                FirebaseVeri.yaz("kayıt: users belgesi okundu, \(FirebaseVeri.alanAdlari(alanlar))")
                belgeyiAyarla(uid: uid, belge: alanlar)
            } else {
                FirebaseVeri.yaz("kayıt: users belgesi henüz yok")
            }
        } catch {
            // Android: okuma hatasında da başarı.
            FirebaseVeri.yaz("kayıt: users belgesi HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }
        return try acikOturum()
    }

    // MARK: 13 yaş altı: veli onayı

    /// `sendStudentVerificationCode {email, purpose: register_parental, lang, parentEmail, birthYear, [acquisitionSource]}`.
    /// Veli adresi farklı ve çocuğun adresi doğrulanmamışsa sunucu `details.reason = child_email_unverified` döner.
    func veliKayitKoduGonder(cocukEposta: String, veliEposta: String, dogumYili: Int, kaynak: String?) async throws {
        let kurallar = AuthRules.shared
        let govde: [String: Any] = kurallar.sendParentalRegistrationCodePayload(
            childEmail: cocukEposta,
            parentEmail: veliEposta,
            birthYear: Int32(dogumYili),
            acquisitionSource: kaynak,
            lang: Metin.dil
        )
        try await kodGonder(govde, amac: kurallar.OTP_PURPOSE_REGISTER_PARENTAL)
    }

    /// `verifyRegistrationCode {email, code, birthYear, parentalStep: true}` → `{emailVerified}`. Hesap AÇILMAZ; sunucu
    /// adresin doğrulandığını 30 dk kaydeder (`verifiedChildEmails`).
    func cocukEpostasiniDogrula(eposta: String, kod: String, dogumYili: Int) async throws {
        let kurallar = AuthRules.shared
        let govde: [String: Any] = kurallar.verifyChildEmailForParentalConsentPayload(
            email: eposta,
            code: kod,
            birthYear: Int32(dogumYili)
        )
        let yanit: [String: Any]
        do {
            yanit = try await FirebaseCagri.cagir(kurallar.FN_VERIFY_REGISTRATION_CODE, govde)
        } catch {
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_kod_dogrulanamadi")))
        }
        let dogrulandi: Bool = (yanit["emailVerified"] as? NSNumber)?.boolValue ?? false
        if !dogrulandi {
            throw GirisHatasi(Metin.al("ui_kod_dogrulanamadi"))
        }
    }

    /// Google ile kayıt (13 yaş altı): `sendStudentVerificationCode {…, google: true}`. Çocuğun adresini sunucu açık
    /// oturumdan alır; `email` yalnızca alan zorunlu olduğu için gider.
    func saglayiciVeliOnayiIste(veliEposta: String, dogumYili: Int, kaynak: String?) async throws {
        let kurallar = AuthRules.shared
        let cocuk: String = kurallar.normalizeEmail(email: Auth.auth().currentUser?.email ?? "")
        if cocuk.isEmpty {
            throw GirisHatasi(Metin.al("ui_oturum_acilamadi"))
        }
        let govde: [String: Any] = kurallar.requestGoogleParentalConsentPayload(
            childEmail: cocuk,
            parentEmail: veliEposta,
            birthYear: Int32(dogumYili),
            acquisitionSource: kaynak,
            lang: Metin.dil
        )
        try await kodGonder(govde, amac: kurallar.OTP_PURPOSE_REGISTER_PARENTAL)
    }

    /// `confirmParentalConsent {code, firstTutorialShown}` → `{ok}`. `users/{uid}` ve `parentalConsents/{uid}` belgelerini
    /// SUNUCU yazar; burada yalnızca okunur.
    func saglayiciVeliOnayiniDogrula(kod: String) async throws -> GirisOturumu {
        let kurallar = AuthRules.shared
        let govde: [String: Any] = kurallar.confirmParentalConsentPayload(
            code: kod,
            firstTutorialShown: FirebaseKimlikServisi.yereldeIlkOgreticiGosterildi()
        )
        do {
            _ = try await FirebaseCagri.cagir(kurallar.FN_CONFIRM_PARENTAL_CONSENT, govde)
        } catch {
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_kod_dogrulanamadi")))
        }
        guard let kullanici = Auth.auth().currentUser else {
            throw GirisHatasi(Metin.al("ui_oturum_acilamadi"))
        }
        // Android: StreakRepository.markAccountCreated — iOS'ta bu işaret yok (Giris/GirisYerelDepo.swift).
        if let alanlar = try? await kayit.belgeOku(uid: kullanici.uid) {
            belgeyiAyarla(uid: kullanici.uid, belge: alanlar)
        }
        return try acikOturum()
    }

    /// Android RegisterActivity.deleteIncompleteAuthUser: açık oturumun `users` belgesi yoksa (ya da e-posta/rol boşsa)
    /// Auth kaydı SİLİNİR ve oturum kapanır. Belge okunamazsa hiçbir şey yapılmaz. Sunucunun saatlik temizliği
    /// (cleanupExpiredVerificationCodes) ikinci emniyet.
    func yarimKaydiSil() async {
        guard let kullanici = Auth.auth().currentUser else { return }
        let kurallar = AuthRules.shared
        let okunan: [String: Any]?
        do {
            okunan = try await kayit.belgeOku(uid: kullanici.uid)
        } catch {
            FirebaseVeri.yaz("yarım kayıt: belge okunamadı, silinmedi \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            return
        }
        let eposta: String = (okunan?[kurallar.FIELD_EMAIL] as? String) ?? ""
        let rol: String = (okunan?[kurallar.FIELD_ROLE] as? String) ?? ""
        let yarim: Bool = okunan == nil
            || eposta.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || rol.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        guard yarim else { return }
        await yarimAuthKaydiniSil(kullanici)
    }

    /// Belgesiz Auth kaydını siler (sonuç ne olursa olsun oturum kapanır; Android delete → addOnCompleteListener → signOut).
    private func yarimAuthKaydiniSil(_ kullanici: User) async {
        let uid: String = kullanici.uid
        do {
            try await kullanici.delete()
            FirebaseVeri.yaz("yarım Auth kaydı silindi uid=\(FirebaseVeri.kisaUid(uid))")
        } catch {
            FirebaseVeri.yaz("yarım Auth kaydı silinemedi \(FirebaseVeri.hataKodu(error, ayrinti: false))")
        }
        oturumuKapat()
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
        // Arayüzde kullanılmıyor (Android'de de öğrenciler kodla kayıt olur); canlı Auth'ta hesap açmaz.
        throw baglanmadi("sifreIleKayit", neden: "arayüzde kullanılmıyor")
    }

    // MARK: Şifre sıfırlama (yalnızca öğretmen)

    /// `verifyTeacherPasswordResetCode {email, code}` → `{valid}`; kod kullanılmış sayılmaz.
    func sifreSifirlamaKodunuDogrula(eposta: String, kod: String) async throws {
        let kurallar = AuthRules.shared
        do {
            _ = try await FirebaseCagri.cagir(
                kurallar.FN_VERIFY_TEACHER_PASSWORD_RESET_CODE,
                kurallar.verifyTeacherPasswordResetCodePayload(email: eposta, code: kod)
            )
        } catch {
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_kod_dogrulanamadi")))
        }
    }

    /// `resetTeacherPassword {email, code, newPassword}` → `{success}`; şifreyi sunucu (Admin SDK) günceller.
    func sifreyiSifirla(eposta: String, kod: String, yeniSifre: String) async throws {
        let kurallar = AuthRules.shared
        do {
            _ = try await FirebaseCagri.cagir(
                kurallar.FN_RESET_TEACHER_PASSWORD,
                kurallar.resetTeacherPasswordPayload(email: eposta, code: kod, newPassword: yeniSifre)
            )
        } catch {
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_sifre_guncellenemedi")))
        }
    }

    /// Firebase Auth'un kendi sıfırlama e-postası (Android sendPasswordResetEmail; arayüzde kullanılmıyor).
    func sifreSifirlamaEpostasiGonder(eposta: String) async throws {
        let duzgun: String = eposta.trimmingCharacters(in: .whitespaces)
        if duzgun.isEmpty {
            throw GirisHatasi(Metin.al("ui_e_posta_adresi_girin"))
        }
        do {
            try await Auth.auth().sendPasswordReset(withEmail: duzgun)
            FirebaseVeri.yaz("şifre sıfırlama e-postası istendi")
        } catch {
            FirebaseVeri.yaz("şifre sıfırlama e-postası HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
            let metin: String = (error as NSError).localizedDescription
            throw GirisHatasi(metin.isEmpty ? Metin.al("ui_e_posta_gonderilemedi") : metin)
        }
    }

    // MARK: Üçüncü taraf girişleri

    /// Android signInWithGoogle: hesap seçimi → GoogleAuthProvider kimlik bilgisi → signIn(with:) → `users/{uid}`.
    ///   belge var:  öğretmense çıkış + MESSAGE_CREDENTIALS_NOT_VERIFIED; `userId` yoksa üretilip yazılır, `verified`
    ///               değilse true yapılır (hatalar yutulur).
    ///   belge yok, otomatik kayıt, 13 yaş altı: belge YAZILMAZ, oturum açık kalır → ERROR_PARENTAL_CONSENT_REQUIRED.
    ///   belge yok, otomatik kayıt: AuthRules.googleStudentUserData + registrationWalletFields İSTEMCİDEN yazılır
    ///               (FirebaseKullaniciKayitServisi.belgeOlustur; kurallar firestore.rules users create).
    ///   belge yok, giriş ekranı: Auth kaydı silinir + çıkış → ERROR_ACCOUNT_NOT_REGISTERED (kayıt ekranına).
    func googleIleGiris(otomatikKayit: Bool, dogumYili: Int?, kaynak: String?) async throws -> GirisOturumu {
        let kurallar = AuthRules.shared
        let hesap: FirebaseGoogleGirisi.Hesap = try await FirebaseGoogleGirisi.hesapSec()
        let kimlikBilgisi: AuthCredential = GoogleAuthProvider.credential(
            withIDToken: hesap.kimlikJetonu,
            accessToken: hesap.erisimJetonu
        )
        let baslangic: Date = Date()
        let kullanici: User
        do {
            let sonuc: AuthDataResult = try await Auth.auth().signIn(with: kimlikBilgisi)
            kullanici = sonuc.user
            FirebaseVeri.yaz("google Firebase girişi tamam uid=\(FirebaseVeri.kisaUid(kullanici.uid)) \(FirebaseVeri.ms(baslangic)) ms")
        } catch {
            FirebaseVeri.yaz("google Firebase girişi HATA \(FirebaseVeri.hataKodu(error, ayrinti: false)) \(FirebaseVeri.ms(baslangic)) ms")
            let ns: NSError = error as NSError
            throw GirisHatasi(kurallar.googleFirebaseAuthErrorMessage(
                errorCode: FirebaseKimlikServisi.androidAuthHataKodu(ns),
                errorMessageFull: ns.localizedDescription
            ))
        }
        let uid: String = kullanici.uid
        let hesapEposta: String = kullanici.email ?? ""
        let hesapAd: String = kullanici.displayName ?? ""

        let okunan: [String: Any]?
        do {
            okunan = try await kayit.belgeOku(uid: uid)
        } catch {
            FirebaseVeri.yaz("google: users belgesi HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw GirisHatasi((error as NSError).localizedDescription)
        }

        if var mevcut = okunan {
            let rol: String? = mevcut[kurallar.FIELD_ROLE] as? String
            if !kurallar.isGoogleLoginAllowed(roleField: rol) {
                oturumuKapat()
                throw GirisHatasi(Metin.al("ui_giris_bilgileri_dogrulanamadi"))
            }
            // Eski hesaplar: userId yoksa üretilir; verified değilse true yapılır (Android'de hatalar yutulur).
            var guncelleme: [String: Any] = [:]
            let mevcutKimlik: String = (mevcut[kurallar.FIELD_USER_ID] as? String) ?? ""
            if mevcutKimlik.isEmpty {
                guncelleme[kurallar.FIELD_USER_ID] = await benzersizKullaniciKimligi()
                guncelleme[kurallar.FIELD_VERIFIED] = true
            } else if !((mevcut[kurallar.FIELD_VERIFIED] as? NSNumber)?.boolValue ?? false) {
                guncelleme[kurallar.FIELD_VERIFIED] = true
            }
            if !guncelleme.isEmpty {
                do {
                    try await kayit.alanlariGuncelle(uid: uid, alanlar: guncelleme)
                    FirebaseVeri.yaz("google: users güncellendi \(FirebaseVeri.yazilanAlanlar(guncelleme))")
                    for (anahtar, deger) in guncelleme {
                        mevcut[anahtar] = deger
                    }
                } catch {
                    FirebaseVeri.yaz("google: users güncelleme HATA (yutuldu) \(FirebaseVeri.hataKodu(error, ayrinti: true))")
                }
            }
            belgeyiAyarla(uid: uid, belge: mevcut)
            return try acikOturum()
        }

        if otomatikKayit && FirebaseKimlikServisi.veliOnayiGerekir(dogumYili) {
            // 13 yaş altı: hesap burada AÇILMAZ; belge veli onayından sonra sunucuda yazılır. Oturum açık kalır,
            // çünkü veli onayı çağrıları çocuğun kimliğini oradan alır.
            FirebaseVeri.yaz("google: users belgesi yok, 13 yaş altı → veli onayı bekleniyor (oturum açık)")
            throw GirisHatasi(kurallar.ERROR_PARENTAL_CONSENT_REQUIRED, hesapEposta: hesapEposta, hesapAd: hesapAd)
        }

        if otomatikKayit {
            let kullaniciKimligi: String = await benzersizKullaniciKimligi()
            let kutuluYil: KotlinInt? = dogumYili.map { KotlinInt(int: Int32($0)) }
            let alanlar: [String: Any] = kurallar.googleStudentUserData(
                uid: uid,
                userId: kullaniciKimligi,
                email: kullanici.email,
                displayName: kullanici.displayName,
                firstTutorialShown: FirebaseKimlikServisi.yereldeIlkOgreticiGosterildi(),
                nowMs: GirisYerelDepo.simdiMs(),
                birthYear: kutuluYil,
                acquisitionSource: kaynak,
                walletFields: UserWalletFirestore.shared.registrationWalletFields()
            )
            do {
                try await kayit.belgeOlustur(uid: uid, alanlar: alanlar)
                FirebaseVeri.yaz("google: users belgesi oluşturuldu, \(FirebaseVeri.alanAdlari(alanlar))")
            } catch {
                FirebaseVeri.yaz("google: users oluşturma HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
                throw GirisHatasi((error as NSError).localizedDescription)
            }
            let yeni: [String: Any] = (try? await kayit.belgeOku(uid: uid)) ?? alanlar
            belgeyiAyarla(uid: uid, belge: yeni)
            return try acikOturum()
        }

        // Giriş ekranından: Google girişi Auth kaydını kendiliğinden açtı ama hesap yok. Kayıt silinip çıkılır
        // (çocuğun Google e-postası ve adı hesap hiç açılmadan süresiz kalmasın); kayıt ekranına yönlendirilir.
        FirebaseVeri.yaz("google: users belgesi yok (giriş ekranı) → Auth kaydı silinip kayda yönlendiriliyor")
        await yarimAuthKaydiniSil(kullanici)
        throw GirisHatasi(kurallar.ERROR_ACCOUNT_NOT_REGISTERED, hesapEposta: hesapEposta, hesapAd: hesapAd)
    }

    /// Apple Developer hesabı yok (plan bölüm 8): hiçbir şey yazmadan hata; ekran kendi metnini gösterir.
    func appleIleGiris(otomatikKayit: Bool, dogumYili: Int?, kaynak: String?) async throws -> GirisOturumu {
        throw baglanmadi("appleIleGiris", neden: "Apple Developer hesabı gerekir (Aşama G)")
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

    // MARK: Kullanıcı kimliği

    /// Android generateUniqueUserId: en çok USER_ID_MAX_ATTEMPTS aday; sorgu hata verirse (öğrencide kurallar
    /// `userId ==` sorgusunu reddeder) zaman damgalı yedek. Google kaydı ve DEBUG test hesabı belgesi kullanır.
    func benzersizKullaniciKimligi() async -> String {
        let azami: Int = Int(AuthRules.shared.USER_ID_MAX_ATTEMPTS)
        var deneme: Int = 0
        while deneme < azami {
            deneme += 1
            let aday: String = UserIdRules.shared.generateCandidate()
            do {
                let kullaniliyor: Bool = try await kayit.kullaniciKimligiKullaniliyorMu(aday)
                if !kullaniliyor {
                    FirebaseVeri.yaz("userId benzersiz (deneme \(deneme))")
                    return aday
                }
            } catch {
                FirebaseVeri.yaz("userId sorgusu HATA \(FirebaseVeri.hataKodu(error, ayrinti: false)); yedek kimlik")
                break
            }
        }
        return UserIdRules.shared.generateFallback(nowMs: GirisYerelDepo.simdiMs())
    }

    // MARK: Yardımcılar

    /// Kod gönderen callable (`sendStudentVerificationCode`). `details.reason = child_email_unverified` →
    /// ERROR_CHILD_EMAIL_NOT_VERIFIED (Android sendStudentVerificationCode hata dalı); diğerleri serverErrorText.
    private func kodGonder(_ govde: [String: Any], amac: String) async throws {
        let kurallar = AuthRules.shared
        do {
            let yanit: [String: Any] = try await FirebaseCagri.cagir(kurallar.FN_SEND_STUDENT_VERIFICATION_CODE, govde)
            let gitti: Bool = (yanit["emailed"] as? NSNumber)?.boolValue ?? false
            FirebaseVeri.yaz("doğrulama kodu istendi (amaç \(amac), emailed \(gitti))")
        } catch {
            let ns: NSError = error as NSError
            let ayrinti: [String: Any]? = ns.userInfo[FunctionsErrorDetailsKey] as? [String: Any]
            if (ayrinti?["reason"] as? String) == kurallar.SERVER_REASON_CHILD_EMAIL_UNVERIFIED {
                throw GirisHatasi(kurallar.ERROR_CHILD_EMAIL_NOT_VERIFIED)
            }
            throw GirisHatasi(FirebaseKimlikServisi.sunucuHataMetni(error, yedek: Metin.al("ui_kod_gonderilemedi")))
        }
    }

    /// Yanıttaki özel jetonla oturum açar; uid döner. Jeton yoksa "Token alınamadı", Auth hatası Android gibi
    /// `localizedMessage` (günlüğe yalnızca kod).
    private func ozelJetonlaGir(_ yanit: [String: Any]) async throws -> String {
        guard let jeton = AuthRules.shared.parseToken(data: yanit as [AnyHashable: Any]) else {
            FirebaseVeri.yaz("özel jeton yanıtta yok")
            throw GirisHatasi(Metin.al("ui_token_alinamadi"))
        }
        let baslangic: Date = Date()
        do {
            let sonuc: AuthDataResult = try await Auth.auth().signIn(withCustomToken: jeton)
            FirebaseVeri.yaz("özel jetonla giriş tamam uid=\(FirebaseVeri.kisaUid(sonuc.user.uid)) \(FirebaseVeri.ms(baslangic)) ms")
            return sonuc.user.uid
        } catch {
            FirebaseVeri.yaz("özel jetonla giriş HATA \(FirebaseVeri.hataKodu(error, ayrinti: false)) \(FirebaseVeri.ms(baslangic)) ms")
            throw GirisHatasi((error as NSError).localizedDescription)
        }
    }

    /// Açık oturum; yoksa "Oturum açılamadı".
    private func acikOturum() throws -> GirisOturumu {
        guard let oturum = mevcutOturum else {
            throw GirisHatasi(Metin.al("ui_oturum_acilamadi"))
        }
        return oturum
    }

    /// Android ServerErrors.serverErrorText: Türkçede sunucunun mesajı (yoksa yerel açıklama), diğer dillerde
    /// koddan genel metin, kod bir şey söylemiyorsa `yedek`. Bilinçli tek fark: "Kullanıcı bulunamadı" her dilde
    /// aynen döner; giriş ekranı bu metne bakıp kayıt sorularına yönlendirir (Android'de yalnızca Türkçede çalışıyor).
    static func sunucuHataMetni(_ hata: Error, yedek: String) -> String {
        let ns: NSError = hata as NSError
        let fonksiyonHatasi: Bool = ns.domain == FunctionsErrorDomain
        let mesaj: String = ns.localizedDescription
        if fonksiyonHatasi && mesaj == AuthRules.shared.MESSAGE_USER_NOT_FOUND {
            return mesaj
        }
        if Metin.dil == Metin.varsayilanDil {
            return mesaj.isEmpty ? yedek : mesaj
        }
        guard fonksiyonHatasi else { return yedek }
        switch ns.code {
        case FunctionsErrorCode.resourceExhausted.rawValue:
            return Metin.al("ui_server_too_many")
        case FunctionsErrorCode.unauthenticated.rawValue:
            return Metin.al("ui_oturum_acik_degil")
        case FunctionsErrorCode.unavailable.rawValue, FunctionsErrorCode.deadlineExceeded.rawValue:
            return Metin.al("ui_sunucuya_su_an_ulasilamiyor_birazdan_tekrar")
        default:
            return yedek
        }
    }

    /// iOS Auth hata kodu → Android FirebaseAuthException.errorCode (AuthRules.googleFirebaseAuthErrorMessage için).
    /// Sayılar FIRAuthErrorCode değerleri (SDK sürümleri arasında AuthErrorCode türünün biçimi değiştiği için sayıyla).
    private static func androidAuthHataKodu(_ ns: NSError) -> String {
        switch ns.code {
        case 17020:
            return "ERROR_NETWORK_REQUEST_FAILED"
        case 17004:
            return "ERROR_INVALID_CREDENTIAL"
        case 17006:
            return "ERROR_OPERATION_NOT_ALLOWED"
        default:
            return "ERROR_\(ns.code)"
        }
    }

    /// AuthRules.requiresParentalConsent; yıl UTC (sunucu ve kurallar da UTC yılı kullanır).
    private static func veliOnayiGerekir(_ dogumYili: Int?) -> Bool {
        var takvim = Calendar(identifier: .gregorian)
        takvim.timeZone = TimeZone(identifier: "UTC") ?? TimeZone.current
        let utcYili = Int32(takvim.component(.year, from: Date()))
        let kutulu: KotlinInt? = dogumYili.map { KotlinInt(int: Int32($0)) }
        return AuthRules.shared.requiresParentalConsent(birthYear: kutulu, utcYear: utcYili)
    }

    /// Android currentLocalFirstTutorialShown: AppPrefs "first_tutorial_shown" (iOS'ta aynı anahtar, UserDefaults).
    private static func yereldeIlkOgreticiGosterildi() -> Bool {
        return GirisYerelDepo().eskiOgreticiBayragi
    }

    /// Bu kipte bağlanmayan yöntem: hiçbir şey yazmaz, ekran kendi varsayılan hata metnini gösterir.
    private func baglanmadi(_ ad: String, neden: String) -> GirisHatasi {
        FirebaseVeri.yaz("\(ad) bağlı değil: \(neden)")
        return GirisHatasi(nil)
    }
}
