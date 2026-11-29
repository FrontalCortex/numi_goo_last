import Foundation
import Shared

// Sobi sekmesi sohbetinin sunucu kapısı (Android: ServerSobi.sendGeneral / listSessions / loadSession /
// deleteSession / balance / sendFeedback / sendReport) ve Sobi ekranının ders içi sohbeti (ServerSobi.send:
// "Sobi ile analiz et" ve öğreticinin "Sobi'ye sor"u; SobiAnaliz/SobiAnalizModeli.swift).
//
// Gerçek uygulama: FirebaseSobiSohbetServisi (Firebase/FirebaseSobiServisleri.swift; yalnızca `-ortam firebase`,
// SahteOrtam.sobiSohbetServisi seçer). Sahte kip ve galeri aşağıdaki SahteSobiSohbetServisi'ni kullanır.
//
// GERÇEK SÖZLEŞME (Firebase Functions, callable; bölge varsayılan; hepsi oturum ister, yoksa `unauthenticated`)
//
//   sobiChat  (functions/sobi/callable.js; index.js `exports.sobiChat`)
//     İstek:  { message: String, mode: "genel", sessionId?: String (8–64 [A-Za-z0-9_-]; yeni sohbette yok),
//               suggestion?: String ([a-z_]{1,30}; başlangıç balonu, "krediler" sunucuda hazır ücretsiz cevap),
//               lang: "tr" | "en" | "id" | "ar" }
//             (SobiSohbetCozucu.generalPayload kurar.)
//     Yanıt:  { sessionId, reply?: String, actions?: [{ tur, baslangic?, islem?, sayi?, sonuc?, sutun?, bolum? }],
//               suggestions?: [String], turnLimitReached?: Bool (20 çocuk mesajı; reply yok), unavailable?: Bool
//               (model ulaşılamadı, yedek metin, ücretsiz), fellBack?: Bool, turnsLeft: Int,
//               remainingToday: Int, freeLimit: Int, credits: Int, messageIndex?: Int, source: "hazir"|"model" }
//             (SobiSohbetCozucu.reply çözer; sessionId yoksa hata sayılır.)
//     Hatalar: resource-exhausted → günlük hak + kredi bitti (SobiSohbetHatasi.dailyLimit),
//              permission-denied → hesap kısıtlı (.restricted), diğerleri (not-found, ağ) → .network.
//     Bedel (functions/sobi/wallet.js): model cevabı önce günlük ücretsiz haktan (Free 2, Lite 5, Pro/Premium 20;
//     Türkiye günü), sonra 1 Sobi kredisinden; hazır cevap ve yedek metin ücretsiz. Kredi `sobiChats/{uid}.credits`,
//     gösterim kopyası `users/{uid}.sobiCredits`. Yeni genel sohbet açılınca en eski genel sohbetler 20'nin üstündeyse
//     silinir; sohbet 30 gün sonra TTL ile silinir.
//
//   sobiChat — DERS İÇİ (Sobi ekranı: "Sobi ile analiz et" ve öğreticinin "Sobi'ye sor"u; Android ServerSobi.send)
//     İstek:  { message: String, context: {…}, sessionId?: String, suggestion?: String, lang }; `mode` YOK
//             (sunucu `mode !== "genel"` ise ders içi sayar). (SobiDersIciBaglami.payload kurar.)
//     context (SobiDersIciBaglami.toPayload; sunucu chat.sanitizeContext ile süzer):
//             stepId? ([a-z0-9_]…), stepText? (≤400), questionText? (≤200), base?, target?, current? (0..99999),
//             attempts (0..99), valueLog: [Int] (son 200), practice: Bool (Sobi ekranında true: alistirma_ver açık),
//             lessonTitle? (≤80), recentSteps?: [String] (her biri ≤300), taughtRules?: [String] (SobiCurriculum),
//             tutorialNumber?, stepIndex? (öğreticide: sunucu adımın hazır açıklamasını explanations.js'te bulur;
//             "Bunu anlamadım" / "Neden böyle?" o zaman modelsiz ve ücretsiz döner), practiceResults?: [{ question,
//             wrong, done }] (son 5), ruleStats?: [{ key, correct, wrong }].
//             Öğreticinin bilgi (anlatım) sayfasında base/target/current gönderilmez, attempts 0, valueLog boş.
//     Yanıt ve hatalar genel sohbetle aynı. Eylemler: goster (abaküste oynat), alistirma (Sobi örnek açar: ekran
//     sayfa sayfa çözdürür), isaret (sutun parlar). Ders içi sohbetler listede görünmez (kind yok); bedel aynı.
//
//   sobiSessions  (functions/sobi/sessions.js)
//     { action: "list" }                    → { sessions: [{ id, title, updatedAt (ms), turns }] } (yeniden eskiye, ≤50)
//     { action: "get", sessionId }          → { id, title, turns, messages: [{ from: "cocuk"|"sobi", text, index,
//                                               rating (1|-1|0), reported, buttons: [eylem] }] }
//     { action: "delete", sessionId }       → { deleted: true }
//     Yalnızca `kind: "genel"` sohbetler; başkası `not-found`. (SobiSohbetCozucu.sessions / .messages çözer.)
//
//   sobiBalance  (functions/sobi/wallet.js) → { plan, freeLimit, freeLeft, credits, monthCount, monthCreditsUsed,
//                                               extraTestKeys } (SobiSohbetCozucu.balance)
//
//   sobiFeedback  (functions/sobi/feedback.js)
//     Oy:     { sessionId, messageIndex, value: 1 | -1 | 0, comment? }
//     Bildir: { sessionId, messageIndex, report: true, comment? }
//     Sonuç çocuğa gösterilmez; başarısızlık yalnızca günlüğe yazılır.
//
// Pro denemesi (Android SobiProTrialFragment.canOfferTrial): tanıtıma uygunluk + mağazada bu kullanıcıya deneme
// teklifi. iOS'ta StoreKit henüz yok; sahte servis teklif yok der (nil).

/// Gönderim hatası.
struct SobiSohbetServisHatasi: Error {
    let tur: SobiSohbetHatasi
}

protocol SobiSohbetServisi: AnyObject {
    /// `sobiChat` (mode "genel"). Ana iş parçacığında döner.
    func gonder(
        oturumKimligi: String?,
        mesaj: String,
        oneri: String?,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    )
    /// `sobiChat` ders içi (bağlamlı, `mode` yok; Sobi ekranı). Ana iş parçacığında döner.
    func dersIciGonder(
        oturumKimligi: String?,
        mesaj: String,
        oneri: String?,
        baglam: SobiDersIciBaglami,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    )
    /// `sobiSessions` list; hata → nil (Android: sessiz geçer).
    func oturumlar(tamam: @escaping ([SobiSohbetOturumu]?) -> Void)
    /// `sobiSessions` get; hata → nil (Android: sobi_tab_load_error bildirimi).
    func oturumuYukle(_ kimlik: String, tamam: @escaping ([SobiSohbetKaydi]?) -> Void)
    /// `sobiSessions` delete; başarılıysa true.
    func oturumuSil(_ kimlik: String, tamam: @escaping (Bool) -> Void)
    /// `sobiBalance`; hata → nil.
    func bakiye(tamam: @escaping (SobiSohbetBakiyesi?) -> Void)
    /// `sobiFeedback` oy (`deger` 1, -1, 0) ve isteğe bağlı yorum.
    func oyla(oturumKimligi: String, mesajSirasi: Int, deger: Int, yorum: String?)
    /// `sobiFeedback` bildirim.
    func bildir(oturumKimligi: String, mesajSirasi: Int, yorum: String?)
    /// Bu kullanıcıya sunulabilen Pro deneme günü; deneme sunulamıyorsa nil.
    var proDenemesiGunu: Int? { get }
}

// MARK: - Sahte uygulama

/// Sunucuyu bellekte taklit eder: gecikmeli hazır cevaplar, sohbet kaydı, günlük ücretsiz hak ve kredi düşümü.
/// Kredi uygulamanın tek sahte cüzdanındadır (`MagazaSahteCuzdanServisi`, mağaza ve üst çubukla ortak); sohbetler
/// ve günlük sayaç hesap başına bu nesnede (uygulamada `SahteOrtam.ortak.sobiSohbet`). Kurallar sunucunun kopyası
/// (ortak koddaki SobiCuzdanKurallari).
final class SahteSobiSohbetServisi: SobiSohbetServisi {

    /// Saklanan bir sohbet (sunucu: `sobiChats/{uid}/sessions/{id}`).
    private final class Kayit {
        let kimlik: String
        let baslik: String
        var guncelleme: Int64
        var tur: Int = 0
        var satirlar: [SobiSohbetKaydi] = []
        /// Genel sohbet (Sobi sekmesi; listede görünür). Ders içi sohbetlerde false (sunucuda `kind` yok).
        var genel: Bool = true

        init(kimlik: String, baslik: String, guncelleme: Int64) {
            self.kimlik = kimlik
            self.baslik = baslik
            self.guncelleme = guncelleme
        }
    }

    /// Hesap başına veri (anahtar uid; hesapsız "misafir").
    private final class Hesap {
        var kayitlar: [Kayit] = []
        var gun: String = ""
        var gunlukKullanim: Int = 0
    }

    private let cuzdan: MagazaSahteCuzdanServisi
    private let hesapAnahtari: () -> String?
    private var hesaplar: [String: Hesap] = [:]

    /// Ağ gecikmesi (saniye); galeri 0 verir.
    var gecikme: Double = 1.1
    /// true: her gönderim bu hatayla düşer (galeri / deneme).
    var zorunluHata: SobiSohbetHatasi? = nil
    var proDenemesiGunu: Int? = nil

    init(cuzdan: MagazaSahteCuzdanServisi, hesapAnahtari: @escaping () -> String?) {
        self.cuzdan = cuzdan
        self.hesapAnahtari = hesapAnahtari
    }

    private var hesap: Hesap {
        let anahtar: String = hesapAnahtari() ?? "misafir"
        if let mevcut = hesaplar[anahtar] {
            return mevcut
        }
        let yeni = Hesap()
        hesaplar[anahtar] = yeni
        return yeni
    }

    private static func simdiMs() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000)
    }

    /// Türkiye günü (sunucu: wallet.trDay).
    private static func bugun() -> String {
        let bicim = DateFormatter()
        bicim.locale = Locale(identifier: "en_US_POSIX")
        bicim.timeZone = TimeZone(secondsFromGMT: 3 * 3600)
        bicim.dateFormat = "yyyy-MM-dd"
        return bicim.string(from: Date())
    }

    private func kullanilan(_ h: Hesap) -> Int {
        return h.gun == SahteSobiSohbetServisi.bugun() ? h.gunlukKullanim : 0
    }

    private func gecerliBakiye() -> (serbest: Int, kredi: Int, sinir: Int, plan: String) {
        let plan: String = cuzdan.cuzdan.plan
        let kurallar = SobiCuzdanKurallari.shared
        let serbest: Int = Int(kurallar.freeLeft(plan: plan, usedToday: Int32(clamping: kullanilan(hesap))))
        let kredi: Int = cuzdan.cuzdan.sobiKredisi ?? 0
        let sinir: Int = Int(kurallar.freeLimitOf(plan: plan))
        return (serbest, kredi, sinir, plan)
    }

    private func sonra(_ blok: @escaping () -> Void) {
        DispatchQueue.main.asyncAfter(deadline: .now() + gecikme, execute: blok)
    }

    // MARK: sobiChat

    func gonder(
        oturumKimligi: String?,
        mesaj: String,
        oneri: String?,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    ) {
        sonra { [weak self] in
            guard let self = self else { return }
            tamam(self.isle(oturumKimligi: oturumKimligi, mesaj: mesaj, oneri: oneri, baglam: nil))
        }
    }

    func dersIciGonder(
        oturumKimligi: String?,
        mesaj: String,
        oneri: String?,
        baglam: SobiDersIciBaglami,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    ) {
        sonra { [weak self] in
            guard let self = self else { return }
            tamam(self.isle(oturumKimligi: oturumKimligi, mesaj: mesaj, oneri: oneri, baglam: baglam))
        }
    }

    private func isle(
        oturumKimligi: String?, mesaj: String, oneri: String?, baglam: SobiDersIciBaglami?
    ) -> Result<SobiSohbetYaniti, SobiSohbetServisHatasi> {
        if let hata = zorunluHata {
            return .failure(SobiSohbetServisHatasi(tur: hata))
        }
        let dil: String = Metin.dil
        let kurallar = SobiCuzdanKurallari.shared
        // Ücretsiz hazır cevap: genelde "Krediler nasıl çalışır?", ders içinde öğreticinin anlatım adımına
        // "Bunu anlamadım" / "Neden böyle?" (sunucu: explanations.find).
        var hazir: Bool = oneri == SobiSohbetKurallari.shared.KEY_CREDITS
        if let b = baglam {
            hazir = SahteSobiSohbetServisi.hazirAciklamaVar(b, oneri: oneri)
        }
        let once = gecerliBakiye()
        if !hazir && !kurallar.canSend(freeLeft: Int32(clamping: once.serbest), credits: Int32(clamping: once.kredi)) {
            return .failure(SobiSohbetServisHatasi(tur: .dailyLimit))
        }
        let h: Hesap = hesap
        let simdi: Int64 = SahteSobiSohbetServisi.simdiMs()
        var kayit: Kayit? = nil
        if let kimlik = oturumKimligi {
            kayit = h.kayitlar.first(where: { $0.kimlik == kimlik })
        }
        if let mevcut = kayit, mevcut.tur >= Int(kurallar.MAX_TURNS) {
            return .success(SahteSobiSohbetServisi.yanit(
                kimlik: mevcut.kimlik, metin: nil, eylemler: [], sinir: true,
                serbest: once.serbest, kredi: once.kredi, sira: nil
            ))
        }
        let oturum: Kayit
        if let mevcut = kayit {
            oturum = mevcut
        } else {
            let ham: String = UUID().uuidString.replacingOccurrences(of: "-", with: "")
            let kimlik: String = "sahte" + String(ham.prefix(16))
            oturum = Kayit(kimlik: kimlik, baslik: kurallar.titleOf(text: mesaj, lang: dil), guncelleme: simdi)
            oturum.genel = baglam == nil
            h.kayitlar.append(oturum)
            // Sunucu: en yeni 20 genel sohbet kalır (sessions.pruneGeneral); ders içi sohbetler sayılmaz.
            let azami: Int = Int(kurallar.MAX_GENERAL)
            let genelSayisi: Int = h.kayitlar.filter { $0.genel }.count
            if oturum.genel && genelSayisi > azami {
                let genelYeniler: [Kayit] = Array(h.kayitlar.filter { $0.genel }
                    .sorted { $0.guncelleme > $1.guncelleme }
                    .prefix(azami))
                h.kayitlar = genelYeniler + h.kayitlar.filter { !$0.genel }
            }
        }

        var cevapMetni: String = ""
        var cevapEylemleri: [SobiSohbetEylemi] = []
        var cevapOnerileri: [String] = []
        if let b = baglam {
            let hazirlanan = SahteSobiSohbetServisi.dersIciCevap(b, mesaj: mesaj, oneri: oneri, ingilizce: dil == "en")
            cevapMetni = hazirlanan.metin
            cevapEylemleri = hazirlanan.eylemler
            cevapOnerileri = hazirlanan.oneriler
        } else if hazir {
            cevapMetni = kurallar.creditsText(lang: dil)
        } else {
            let hazirlanan = SahteSobiSohbetServisi.hazirCevap(mesaj, ingilizce: dil == "en")
            cevapMetni = hazirlanan.metin
            cevapEylemleri = hazirlanan.eylemler
        }
        let cevap: (metin: String, eylemler: [SobiSohbetEylemi]) = (cevapMetni, cevapEylemleri)

        // Bedel: hazır cevap ücretsiz, model cevabı önce günlük hak sonra 1 kredi (wallet.chargeMessage).
        var sonrasi = once
        if !hazir {
            let odeme: SobiOdeme = kurallar.charge(freeLeft: Int32(clamping: once.serbest), credits: Int32(clamping: once.kredi))
            if odeme == SobiOdeme.free {
                let bugun: String = SahteSobiSohbetServisi.bugun()
                h.gunlukKullanim = kullanilan(h) + 1
                h.gun = bugun
                sonrasi.serbest = once.serbest - 1
            } else if odeme == SobiOdeme.credit {
                cuzdan.sunucuDegistirdi(altinFarki: 0, anahtarFarki: 0, sobiFarki: -1)
                sonrasi.kredi = once.kredi - 1
            }
        }

        let cocukSira: Int32 = Int32(clamping: oturum.satirlar.count)
        oturum.satirlar.append(SobiSohbetKaydi(fromChild: true, text: mesaj, index: cocukSira, rating: 0, reported: false, buttons: []))
        let sobiSira: Int32 = cocukSira + 1
        let dugmeler: [SobiSohbetEylemi] = SobiSohbetKurallari.shared.buttonsOf(actions: cevap.eylemler)
        oturum.satirlar.append(SobiSohbetKaydi(fromChild: false, text: cevap.metin, index: sobiSira, rating: 0, reported: false, buttons: dugmeler))
        oturum.tur += 1
        oturum.guncelleme = simdi
        return .success(SahteSobiSohbetServisi.yanit(
            kimlik: oturum.kimlik, metin: cevap.metin, eylemler: cevap.eylemler, sinir: false,
            serbest: sonrasi.serbest, kredi: sonrasi.kredi, sira: Int(sobiSira), oneriler: cevapOnerileri
        ))
    }

    private static func yanit(
        kimlik: String, metin: String?, eylemler: [SobiSohbetEylemi], sinir: Bool,
        serbest: Int, kredi: Int, sira: Int?, oneriler: [String] = []
    ) -> SobiSohbetYaniti {
        let kutuluSira: KotlinInt? = sira.map { KotlinInt(int: Int32(clamping: $0)) }
        return SobiSohbetYaniti(
            sessionId: kimlik,
            text: metin,
            actions: eylemler,
            suggestions: oneriler,
            turnLimitReached: sinir,
            unavailable: false,
            remainingToday: KotlinInt(int: Int32(clamping: serbest)),
            credits: KotlinInt(int: Int32(clamping: kredi)),
            messageIndex: kutuluSira
        )
    }

    /// Sunucunun eylem nesnesi (sayı alanları 0 olanlar: test / kredi / pro; ders bölümü; abaküste göster / çöz).
    static func eylem(_ tur: String, baslangic: Int32 = 0, islem: String = "", sayi: Int32 = 0, sonuc: Int32 = 0, bolum: Int32? = nil) -> SobiSohbetEylemi {
        let kutuluBolum: KotlinInt? = bolum.map { KotlinInt(int: $0) }
        return SobiSohbetEylemi(kind: tur, base: baslangic, op: islem, number: sayi, result: sonuc, column: nil, part: kutuluBolum)
    }

    /// Yapay zekâ yerine birkaç hazır cevap (anahtar sözcüğe göre).
    private static func hazirCevap(_ mesaj: String, ingilizce: Bool) -> (metin: String, eylemler: [SobiSohbetEylemi]) {
        let k = SobiSohbetKurallari.shared
        let m: String = mesaj.lowercased()
        if m.contains("test") {
            let metin: String = ingilizce
                ? "Great idea! I prepared a short test based on the rules you practiced most. Ready?"
                : "Harika fikir! En çok çalıştığın kurallardan kısa bir test hazırladım. Hazır mısın?"
            return (metin, [eylem(k.ACTION_TEST)])
        }
        if m.contains("10") || m.contains("onluk") || m.contains("ten") {
            let metin: String = ingilizce
                ? "In 10s addition, when a column has no room, you add 10 to the next column and take away what's left over. For 8 + 6: add 1 ten to the tens column, then take away 4 from the ones."
                : "10'luk toplamada sütunda yer yoksa bir soldaki sütuna 10 ekler, fazlasını çıkarırsın. 8 + 6 için onlar sütununa 1 onluk ekle, birler sütunundan 4 çıkar."
            return (metin, [
                eylem(k.ACTION_SHOW, baslangic: 8, islem: "add", sayi: 6, sonuc: 14),
                eylem(k.ACTION_PRACTICE, baslangic: 7, islem: "add", sayi: 5, sonuc: 12),
            ])
        }
        if m.contains("bugün") || m.contains("bugun") || m.contains("today") || m.contains("çalış") {
            let metin: String = ingilizce
                ? "You did really well in addition lately! Today you could continue with the lessons, then take my short test."
                : "Son günlerde toplamada çok iyiydin! Bugün derslerine devam edip sonra benim kısa testimi çözebilirsin."
            return (metin, [eylem(k.ACTION_LESSON, bolum: 1), eylem(k.ACTION_TEST)])
        }
        if m.contains("kredi") || m.contains("credit") || m.contains("pro") {
            let metin: String = ingilizce
                ? "You can get Sobi credits from the shop. With Pro you get 20 free messages every day."
                : "Sobi kredisini mağazadan alabilirsin. Pro'da her gün 20 ücretsiz mesajın olur."
            return (metin, [eylem(k.ACTION_CREDITS), eylem(k.ACTION_PRO)])
        }
        let metin: String = ingilizce
            ? "Good question! On the abacus, every bead has a value: the lower beads are 1 each, the upper bead is 5. Want me to show you an example?"
            : "Güzel soru! Abaküste her boncuğun bir değeri var: alt boncuklar birer, üst boncuk 5. İstersen bir örnek göstereyim mi?"
        return (metin, [eylem(k.ACTION_SHOW, baslangic: 3, islem: "add", sayi: 4, sonuc: 7)])
    }

    // MARK: Ders içi hazır cevaplar

    /// Sunucu: öğreticinin anlatım adımında (hedef yok, öğretici numarası var) "Bunu anlamadım" ve "Neden böyle?"
    /// hazır açıklamayla, modelsiz ve ücretsiz cevaplanır (explanations.find). Sahte: her anlatım adımında var sayılır.
    static func hazirAciklamaVar(_ b: SobiDersIciBaglami, oneri: String?) -> Bool {
        let o = SobiDersIciOneriler.shared
        guard let anahtar = oneri, anahtar == o.KEY_DIDNT_GET || anahtar == o.KEY_WHY else { return false }
        return b.target == nil && b.tutorialNumber != nil
    }

    /// Yapay zekâ yerine bağlama göre birkaç hazır cevap: anlatım adımında adımın metni, soru adımında
    /// beklenen cevap ve "abaküste göster", "örnek" isteyene dersin kuralından bir örnek (alistirma).
    private static func dersIciCevap(
        _ b: SobiDersIciBaglami, mesaj: String, oneri: String?, ingilizce: Bool
    ) -> (metin: String, eylemler: [SobiSohbetEylemi], oneriler: [String]) {
        let k = SobiSohbetKurallari.shared
        let o = SobiDersIciOneriler.shared
        let m: String = mesaj.lowercased()
        let adim: String = b.stepText ?? ""
        let ornekIstegi: Bool = oneri == nil &&
            (m.contains("örnek") || m.contains("ornek") || m.contains("zor") || m.contains("example") || m.contains("harder")
                || m.contains("sıradaki") || m.contains("next"))
        if ornekIstegi && b.practice {
            let kural: String = b.taughtRules.last ?? "add_direct"
            let tohum: Int32 = Int32(clamping: b.practiceResults.count * 5 + 11)
            let duzey: Int32 = Int32(clamping: min(b.practiceResults.count + 2, Int(ExamplePicker.shared.MAX_LEVEL)))
            let izinli: [String]? = b.taughtRules.isEmpty ? nil : b.taughtRules
            if let cift = ExamplePicker.shared.pick(ruleKey: kural, seed: tohum, level: duzey, allowed: izinli),
               let ilk = cift.first?.int32Value, let ikinci = cift.second?.int32Value {
                let cikarma: Bool = ikinci < 0
                let sayi: Int32 = cikarma ? -ikinci : ikinci
                let metin: String = ingilizce
                    ? "Here's one for you! Let's solve it on the abacus step by step."
                    : "İşte sana bir tane! Abaküste adım adım birlikte çözelim."
                return (metin, [eylem(k.ACTION_PRACTICE, baslangic: ilk, islem: cikarma ? "sub" : "add", sayi: sayi, sonuc: ilk + ikinci)], [])
            }
        }
        // Anlatım adımı (abaküs alanları boş): adımın kendi sözleriyle.
        guard let hedef = b.target?.int32Value else {
            let metin: String = ingilizce
                ? "In this step the lesson says: \"\(adim)\" Look at the beads while you read it again. If you like, tap \"Give me an example\" and we'll try it together."
                : "Bu adımda ders şunu anlatıyor: \"\(adim)\" Boncuklara bakarak bir kez daha oku. İstersen \"Bir örnek ver\"e dokun, birlikte deneyelim."
            return (metin, [], [o.KEY_GOT_IT, o.KEY_DIDNT_GET])
        }
        let baslangic: Int32 = b.base?.int32Value ?? 0
        let fark: Int32 = hedef - baslangic
        let goster: SobiSohbetEylemi = eylem(
            k.ACTION_SHOW, baslangic: baslangic, islem: fark < 0 ? "sub" : "add", sayi: fark < 0 ? -fark : fark, sonuc: hedef
        )
        if oneri == o.KEY_DIDNT_GET || oneri == o.KEY_WHY {
            let metin: String = ingilizce
                ? "Let's go slowly. Your abacus starts at \(baslangic) and we want \(hedef). Watch, I'll show you on the abacus, then you try."
                : "Yavaş yavaş gidelim. Abaküsün \(baslangic) ile başlıyor, \(hedef) yapmak istiyoruz. İzle, abaküste göstereyim; sonra sen dene."
            return (metin, [goster], [o.KEY_SHOW_AGAIN, o.KEY_GOT_IT])
        }
        let metin: String = ingilizce
            ? "Good question! Read the step once more: \(adim) Your answer should be \(hedef). Want me to show it?"
            : "Güzel soru! Adımı bir kez daha oku: \(adim) Cevabın \(hedef) olmalı. Göstermemi ister misin?"
        return (metin, [], [o.KEY_SHOW, o.KEY_DIDNT_GET])
    }

    // MARK: sobiSessions

    func oturumlar(tamam: @escaping ([SobiSohbetOturumu]?) -> Void) {
        let azami: Int = Int(SobiCuzdanKurallari.shared.MAX_LIST)
        let liste: [SobiSohbetOturumu] = hesap.kayitlar
            .filter { $0.genel }
            .sorted { $0.guncelleme > $1.guncelleme }
            .prefix(azami)
            .map { SobiSohbetOturumu(id: $0.kimlik, title: $0.baslik, updatedAt: $0.guncelleme) }
        DispatchQueue.main.asyncAfter(deadline: .now() + min(gecikme, 0.3)) {
            tamam(liste)
        }
    }

    func oturumuYukle(_ kimlik: String, tamam: @escaping ([SobiSohbetKaydi]?) -> Void) {
        let satirlar: [SobiSohbetKaydi]? = hesap.kayitlar.first(where: { $0.kimlik == kimlik })?.satirlar
        DispatchQueue.main.asyncAfter(deadline: .now() + min(gecikme, 0.4)) {
            tamam(satirlar)
        }
    }

    func oturumuSil(_ kimlik: String, tamam: @escaping (Bool) -> Void) {
        let h: Hesap = hesap
        let vardi: Bool = h.kayitlar.contains(where: { $0.kimlik == kimlik })
        h.kayitlar.removeAll(where: { $0.kimlik == kimlik })
        DispatchQueue.main.asyncAfter(deadline: .now() + min(gecikme, 0.3)) {
            tamam(vardi)
        }
    }

    // MARK: sobiBalance, sobiFeedback

    func bakiye(tamam: @escaping (SobiSohbetBakiyesi?) -> Void) {
        let b = gecerliBakiye()
        let sonuc = SobiSohbetBakiyesi(
            plan: b.plan,
            freeLimit: Int32(clamping: b.sinir),
            freeLeft: Int32(clamping: b.serbest),
            credits: Int32(clamping: b.kredi),
            monthCount: 0,
            monthCreditsUsed: 0,
            extraTestKeys: 0
        )
        DispatchQueue.main.asyncAfter(deadline: .now() + min(gecikme, 0.3)) {
            tamam(sonuc)
        }
    }

    /// Sahte: oy sunucuya gitmez (gerçekte `sobiFeedback`; sonuç çocuğa gösterilmez).
    func oyla(oturumKimligi: String, mesajSirasi: Int, deger: Int, yorum: String?) {
        if let kayit = hesap.kayitlar.first(where: { $0.kimlik == oturumKimligi }),
           mesajSirasi >= 0, mesajSirasi < kayit.satirlar.count {
            let eski: SobiSohbetKaydi = kayit.satirlar[mesajSirasi]
            kayit.satirlar[mesajSirasi] = SobiSohbetKaydi(
                fromChild: eski.fromChild, text: eski.text, index: eski.index,
                rating: Int32(clamping: deger), reported: eski.reported, buttons: eski.buttons
            )
        }
    }

    func bildir(oturumKimligi: String, mesajSirasi: Int, yorum: String?) {
        if let kayit = hesap.kayitlar.first(where: { $0.kimlik == oturumKimligi }),
           mesajSirasi >= 0, mesajSirasi < kayit.satirlar.count {
            let eski: SobiSohbetKaydi = kayit.satirlar[mesajSirasi]
            kayit.satirlar[mesajSirasi] = SobiSohbetKaydi(
                fromChild: eski.fromChild, text: eski.text, index: eski.index,
                rating: eski.rating, reported: true, buttons: eski.buttons
            )
        }
    }

    // MARK: Galeri

    /// Galerinin örnek sohbetini doğrudan kayda yazar (gecikmesiz); listedeki satırı ve kayıtları döner.
    func ornekSohbetEkle(
        baslik: String,
        satirlar: [(cocuk: Bool, metin: String, dugmeler: [SobiSohbetEylemi])],
        dakikaOnce: Int
    ) -> (oturum: SobiSohbetOturumu, kayitlar: [SobiSohbetKaydi]) {
        let kimlik: String = "ornek" + String(hesap.kayitlar.count + 1) + "abcdef"
        let zaman: Int64 = SahteSobiSohbetServisi.simdiMs() - Int64(dakikaOnce) * 60_000
        let kayit = Kayit(kimlik: kimlik, baslik: baslik, guncelleme: zaman)
        for (i, s) in satirlar.enumerated() {
            kayit.satirlar.append(SobiSohbetKaydi(
                fromChild: s.cocuk, text: s.metin, index: Int32(i), rating: 0, reported: false, buttons: s.dugmeler
            ))
        }
        kayit.tur = satirlar.filter { $0.cocuk }.count
        hesap.kayitlar.append(kayit)
        return (SobiSohbetOturumu(id: kimlik, title: baslik, updatedAt: zaman), kayit.satirlar)
    }
}
