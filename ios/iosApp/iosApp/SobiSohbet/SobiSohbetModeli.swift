import Foundation
import Shared
import SwiftUI

// Sobi sekmesi sohbetinin görünüm modeli. Android karşılığı: SobiChatFragment (+ SobiBalanceBar, SobiMessageViews'un
// oy/bildirim kısmı). Sohbet durumu (satırlar, gönderiliyor, akarak yazma, oylar) ortak koddaki SobiSohbetDurumu'nda;
// burada ağ çağrısı (SobiSohbetServisi), akarak yazmanın zamanlayıcısı, bakiye satırı, sohbet listesi ve pencereler.
//
// Android'deki gibi son açılan sohbet sekmeden çıkıp dönünce kalır (yalnızca bu süreçte) ve hesaba bağlıdır
// (`oturumModeli(uid:...)`; Android SobiChatFragment.lastState).

/// Sohbetin dışarıya açtığı geçişler (Android: MainActivity / SobiTestSheet / MistakeReviewDialog çağrıları).
struct SobiSohbetGecisleri {
    /// Sobi kredisi paketleri (Android openShopFragment(focusSobiCredits = true)).
    var krediAl: () -> Void = {}
    /// Pro, deneme sunulamıyorsa: mağaza (Android openShopFragment(); Pro kartı orada).
    var magazaAc: () -> Void = {}
    /// Pro denemesi tanıtımı (Android SobiProTrialFragment; iOS'ta plan karşılaştırma ekranı).
    var proDenemesiAc: () -> Void = {}
    /// Sobi'nin günlük testi paneli (Android SobiTestSheet).
    var testAc: () -> Void = {}
    /// Ders bölümünün haritası, 1–6 (Android MainActivity.openLessonPart).
    var dersAc: (Int) -> Void = { _ in }
    /// Abaküslü "Sobi ile analiz et" (Android MistakeReviewDialog.newInstance(sayılar, sonuç, [], null)).
    var abakusteGoster: (_ sayilar: [Int], _ sonuc: Int) -> Void = { _, _ in }
}

/// Bakiye satırının verisi (bugün kalan ücretsiz mesaj ve kredi).
struct SobiSohbetBakiyeDurumu: Equatable {
    let serbest: Int
    let kredi: Int
}

/// Bir satırın çizim verisi (ortak durumdan bir kerede okunur).
struct SobiSohbetSatirVerisi: Identifiable {
    let id: Int
    let cocuk: Bool
    let metin: String
    /// Oy satırı ve düğmeler gösterilsin mi (yazı bitti).
    let ekler: Bool
    let oylanabilir: Bool
    let oy: Int
    let bildirildi: Bool
    let yorumlandi: Bool
    let dugmeler: [SobiSohbetEylemi]
}

final class SobiSohbetModeli: ObservableObject {
    let durum: SobiSohbetDurumu
    let servis: SobiSohbetServisi
    /// Oturum açık mı (Android: FirebaseAuth.currentUser != null). Değilse yazma satırı yerine sobi_tab_login.
    let girisVar: Bool
    /// Galeri: sunucudan bakiye/liste okunmaz, örnek değerler kalır.
    private let ornekKipi: Bool

    /// Ortak durum her değiştiğinde artar (görünüm yeniden çizilir).
    @Published private(set) var surum: Int = 0
    @Published var girdi: String = ""
    @Published private(set) var bakiye: SobiSohbetBakiyeDurumu? = nil
    @Published private(set) var tumOturumlar: [SobiSohbetOturumu] = []
    @Published var arama: String = ""
    @Published var cekmeceAcik: Bool = false
    /// Boş sohbete her geçişte artar: Sobi bir kez el sallar (Android mascot.greet()).
    @Published private(set) var selamSayaci: Int = 0
    /// Kısa bildirim (Android Toast: sobi_tab_load_error).
    @Published private(set) var bildirim: String? = nil
    /// Silme onayı beklenen sohbet (Android confirmDelete).
    @Published var silinecek: SobiSohbetOturumu? = nil
    /// Yorum ("Bize daha fazla bilgi ver") ya da bildirim penceresi açık satır.
    @Published var yorumSatiri: Int? = nil
    @Published var bildirimSatiri: Int? = nil

    private var bosGosterildi: Bool? = nil
    private var yaziKusagi: Int = 0
    private var bildirimKusagi: Int = 0

    /// Sobi'nin mesajlarını sesli okuma (Android SobiChatFragment.speaker). Galeride sahte (düğmeler gizli).
    let seslendirici: SobiAnalizSeslendirici
    /// Üst çubuktaki 🔊 aç/kapat (Android speakToggle; kapalıyken 0,4 saydam).
    @Published private(set) var otomatikOku: Bool

    init(
        servis: SobiSohbetServisi,
        girisVar: Bool,
        ornekKipi: Bool = false,
        durum: SobiSohbetDurumu = SobiSohbetDurumu(),
        seslendirici: SobiAnalizSeslendirici = SahteSobiAnalizSeslendirici()
    ) {
        self.servis = servis
        self.girisVar = girisVar
        self.ornekKipi = ornekKipi
        self.durum = durum
        self.seslendirici = seslendirici
        self.otomatikOku = seslendirici.otomatikOku
    }

    // MARK: Açılış

    /// Android onViewCreated: bakiye ve sohbet listesi okunur (oturum varsa).
    func acildi() {
        UygulamaOlcumu.sobiSekmesi() // Android SobiChatFragment.onViewCreated → logSobiTabOpen.
        if girisVar && !ornekKipi {
            servis.bakiye { [weak self] b in
                guard let self = self, let deger = b else { return }
                self.bakiye = SobiSohbetBakiyeDurumu(serbest: Int(deger.freeLeft), kredi: Int(deger.credits))
            }
            listeyiYenile()
        }
        // Android: shownEmpty görünümle birlikte sıfırlanır; sekmeye her dönüşte boş sohbette Sobi yine el sallar.
        bosGosterildi = nil
        yenile()
    }

    /// Android onDestroyView → stopTyping: yarıda kalan yazı bütün görünür.
    func kayboldu() {
        yaziKusagi += 1
        durum.stopTyping()
        // Android onDestroyView → speaker.shutdown: sekmeden çıkınca okuma susar.
        seslendirici.durdur()
        yenile()
    }

    func yenile() {
        let bos: Bool = durum.isEmpty
        if bos && bosGosterildi != true {
            selamSayaci += 1
        }
        bosGosterildi = bos
        surum += 1
    }

    // MARK: Ekran verisi

    var satirlar: [SobiSohbetSatirVerisi] {
        var sonuc: [SobiSohbetSatirVerisi] = []
        let adet: Int = Int(durum.count)
        for i in 0..<adet {
            let sira = Int32(i)
            guard let oge = durum.item(index: sira) else { continue }
            sonuc.append(SobiSohbetSatirVerisi(
                id: i,
                cocuk: oge.fromChild,
                metin: durum.visibleText(index: sira),
                ekler: durum.showsExtras(index: sira),
                oylanabilir: durum.canRate(index: sira),
                oy: Int(oge.rating),
                bildirildi: oge.reported,
                yorumlandi: oge.commented,
                dugmeler: oge.buttons
            ))
        }
        return sonuc
    }

    var gonderiliyor: Bool { durum.sending }
    var bos: Bool { durum.isEmpty }

    /// Pro denemesi sunulabiliyor mu (Android SobiProTrialFragment.canOfferTrial).
    var denemeSunulur: Bool { servis.proDenemesiGunu != nil }

    /// Bakiye satırının metni ve "ikisi de bitti" (mavi, dokununca Kredi al). Bakiye okunmadıysa nil.
    var bakiyeSatiri: (metin: String, bos: Bool)? {
        guard let b = bakiye else { return nil }
        let satir = SobiSohbetKurallari.shared.balanceLine(freeLeft: Int32(clamping: b.serbest), credits: Int32(clamping: b.kredi))
        return (SobiSohbetModeli.bicimle(satir.key, satir.args), satir.empty)
    }

    /// Bakiye satırının altındaki "1 hafta Pro'yu ücretsiz dene ›" (yalnızca hak ve kredi bitince).
    var denemeSatiri: String? {
        guard let b = bakiye else { return nil }
        let k = SobiSohbetKurallari.shared
        if !k.showsTrialLink(freeLeft: Int32(clamping: b.serbest), credits: Int32(clamping: b.kredi), trialOffered: denemeSunulur) {
            return nil
        }
        let gun: KotlinInt? = servis.proDenemesiGunu.map { KotlinInt(int: Int32(clamping: $0)) }
        let istek = k.trialTitle(trialDays: gun)
        return SobiSohbetModeli.bicimle(istek.key, istek.args) + " ›"
    }

    var gorunenOturumlar: [SobiSohbetOturumu] {
        return SobiSohbetKurallari.shared.filterSessions(list: tumOturumlar, query: arama, turkish: Metin.dil == "tr")
    }

    /// Anahtar + tamsayı argümanlar (0–2 argüman).
    static func bicimle(_ anahtar: String, _ argumanlar: [KotlinInt]) -> String {
        let sayilar: [Int] = argumanlar.map { Int($0.intValue) }
        switch sayilar.count {
        case 0:
            return Metin.al(anahtar)
        case 1:
            return Metin.al(anahtar, sayilar[0])
        default:
            return Metin.al(anahtar, sayilar[0], sayilar[1])
        }
    }

    /// Sohbet düğmesinin etiketi; gösterilemeyen düğmede nil (Android buttonLabel).
    static func dugmeEtiketi(_ eylem: SobiSohbetEylemi) -> String? {
        guard let etiket = SobiSohbetKurallari.shared.buttonLabel(a: eylem) else { return nil }
        if let adAnahtari = etiket.argKey {
            return Metin.al(etiket.key, Metin.al(adAnahtari))
        }
        if let metin = etiket.argText {
            return Metin.al(etiket.key, metin)
        }
        return Metin.al(etiket.key)
    }

    // MARK: Gönderim

    /// Yazma kutusundan (Android sendFromInput): boşsa ya da gönderim sürüyorsa hiçbir şey olmaz.
    func girdidenGonder() {
        let metin: String = girdi.trimmingCharacters(in: .whitespacesAndNewlines)
        if metin.isEmpty || durum.sending {
            return
        }
        girdi = ""
        gonder(metin, oneri: nil)
    }

    /// Mesaj ya da başlangıç balonu ([oneri]: balonun anahtarı; "krediler" sunucuda hazır cevap).
    func gonder(_ metin: String, oneri: String?) {
        let onceki: String? = durum.sessionId
        if !durum.startSend(text: metin, loggedIn: girisVar) {
            return
        }
        UygulamaOlcumu.sobiMesaji(ekran: "tab") // Android send → logSobiMessage(SOBI_SCREEN_TAB).
        yaziKusagi += 1
        yenile()
        let gonderilen: String = metin.trimmingCharacters(in: .whitespacesAndNewlines)
        servis.gonder(oturumKimligi: onceki, mesaj: gonderilen, oneri: oneri) { [weak self] sonuc in
            self?.sonucGeldi(sonuc, onceki: onceki)
        }
    }

    private func sonucGeldi(_ sonuc: Result<SobiSohbetYaniti, SobiSohbetServisHatasi>, onceki: String?) {
        let oncekiSayi: Int32 = durum.count
        // Android addSobi → speakIfAuto: sohbete yeni Sobi mesajı düştüyse (cevap ya da hata) okunur.
        defer { yeniSobiMesajiniOku(oncekiSayi: oncekiSayi) }
        switch sonuc {
        case .success(let yanit):
            // Bu arada başka bir sohbete geçildiyse cevap o sohbete düşmez (sunucuda kayıtlı).
            let uygulandi: Bool = durum.applyReply(forSession: onceki, reply: yanit, turnLimitText: Metin.al("sobi_turn_limit"))
            if uygulandi, let kalan = yanit.remainingToday, let kredi = yanit.credits {
                bakiye = SobiSohbetBakiyeDurumu(serbest: Int(kalan.intValue), kredi: Int(kredi.intValue))
            }
            if durum.isTyping {
                yaziyiBaslat()
            }
            yenile()
            // Yeni sohbet listede görünsün (başlığı ilk mesajdan).
            if uygulandi && onceki == nil {
                listeyiYenile()
            }
        case .failure(let hata):
            var metin: String = ""
            if durum.sessionId == onceki {
                if hata.tur == SobiSohbetHatasi.dailyLimit {
                    UygulamaOlcumu.sobiSiniri(ekran: "tab") // Android isDailyLimit → logSobiLimit(SOBI_SCREEN_TAB).
                    bakiye = SobiSohbetBakiyeDurumu(serbest: 0, kredi: 0)
                }
                metin = Metin.al(SobiSohbetKurallari.shared.errorKey(error: hata.tur, trialOffered: denemeSunulur))
            }
            _ = durum.applyFailure(forSession: onceki, text: metin)
            yenile()
        }
    }

    // MARK: Akarak yazma (Android typingTick: 30 ms'de bir, ~1 saniyede biter)

    private func yaziyiBaslat() {
        yaziKusagi += 1
        yaziAdiminiPlanla(yaziKusagi)
    }

    private func yaziAdiminiPlanla(_ kusak: Int) {
        let saniye: Double = Double(SobiSohbetKurallari.shared.TYPING_TICK_MS) / 1000.0
        DispatchQueue.main.asyncAfter(deadline: .now() + saniye) { [weak self] in
            guard let self = self, self.yaziKusagi == kusak, self.durum.isTyping else { return }
            let devam: Bool = self.durum.tick()
            self.yenile()
            if devam {
                self.yaziAdiminiPlanla(kusak)
            }
        }
    }

    // MARK: Sohbet listesi

    func listeyiYenile() {
        if !girisVar || ornekKipi {
            return
        }
        servis.oturumlar { [weak self] liste in
            guard let self = self, let deger = liste else { return }
            self.tumOturumlar = deger
        }
    }

    func cekmeceyiAc() {
        listeyiYenile()
        cekmeceAcik = true
    }

    /// Android newChat.
    func yeniSohbet() {
        yaziKusagi += 1
        cekmeceAcik = false
        // Android newChat: gönderim sürerken hiçbir şey olmaz; yoksa okuma da susar.
        if durum.doNewChat() {
            seslendirici.durdur()
        }
        yenile()
    }

    /// Android openSession.
    func sohbetiAc(_ oturum: SobiSohbetOturumu) {
        cekmeceAcik = false
        if !durum.canOpenSession(id: oturum.id) {
            return
        }
        // Android openSession: speaker.stop.
        seslendirici.durdur()
        let kimlik: String = oturum.id
        servis.oturumuYukle(kimlik) { [weak self] kayitlar in
            guard let self = self else { return }
            guard let liste = kayitlar else {
                self.bildirimGoster(Metin.al("sobi_tab_load_error"))
                return
            }
            self.yaziKusagi += 1
            self.durum.loadSession(id: kimlik, records: liste)
            self.yenile()
        }
    }

    /// Onaylanan silme (Android confirmDelete → deleteSession).
    func sil(_ oturum: SobiSohbetOturumu) {
        let kimlik: String = oturum.id
        servis.oturumuSil(kimlik) { [weak self] tamam in
            guard let self = self else { return }
            if tamam && self.durum.sessionDeleted(id: kimlik) {
                self.yaziKusagi += 1
                self.yenile()
            }
            self.listeyiYenile()
        }
    }

    private func bildirimGoster(_ metin: String) {
        bildirimKusagi += 1
        let kusak: Int = bildirimKusagi
        bildirim = metin
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) { [weak self] in
            guard let self = self, self.bildirimKusagi == kusak else { return }
            self.bildirim = nil
        }
    }

    // MARK: Oy, yorum, bildirim (Android SobiMessageViews)

    /// 👍 / 👎; aynı oya yeniden dokunmak geri alır.
    func oyla(_ sira: Int, _ deger: Int) {
        let i = Int32(clamping: sira)
        guard let yeni = durum.rate(index: i, value: Int32(clamping: deger)),
              let oturum = durum.sessionId,
              let oge = durum.item(index: i),
              let sunucuSirasi = oge.serverIndex else { return }
        servis.oyla(oturumKimligi: oturum, mesajSirasi: Int(sunucuSirasi.intValue), deger: Int(yeni.intValue), yorum: nil)
        yenile()
    }

    /// "Bize daha fazla bilgi ver" penceresinin Gönder'i: boş yorum ya da oysuz satırda hiçbir şey olmaz.
    func yorumGonder(_ sira: Int, _ yorum: String) {
        let i = Int32(clamping: sira)
        let metin: String = yorum.trimmingCharacters(in: .whitespacesAndNewlines)
        guard durum.canComment(index: i, comment: metin),
              let oturum = durum.sessionId,
              let oge = durum.item(index: i),
              let sunucuSirasi = oge.serverIndex else { return }
        servis.oyla(oturumKimligi: oturum, mesajSirasi: Int(sunucuSirasi.intValue), deger: Int(oge.rating), yorum: metin)
        durum.markCommented(index: i)
        yenile()
    }

    /// Bildir penceresinin Bildir'i (yorum şart değil); ardından "Bildirdin, teşekkürler!" balonu.
    func bildir(_ sira: Int, _ yorum: String) {
        let i = Int32(clamping: sira)
        guard let oturum = durum.sessionId,
              let oge = durum.item(index: i),
              let sunucuSirasi = oge.serverIndex else { return }
        let metin: String = yorum.trimmingCharacters(in: .whitespacesAndNewlines)
        servis.bildir(oturumKimligi: oturum, mesajSirasi: Int(sunucuSirasi.intValue), yorum: metin.isEmpty ? nil : metin)
        durum.markReported(index: i)
        let tesekkur: String = Metin.al("sobi_report_done")
        durum.addSobi(text: tesekkur, serverIndex: nil, buttons: [], animate: false)
        yenile()
        // Android onReported → addSobi → speakIfAuto.
        seslendirici.otomatikseOku(tesekkur)
    }

    // MARK: Sesli okuma (Android SobiChatFragment.speaker / speakToggle)

    /// Sesli okuma kullanılabilir mi (cihazda uygulama dilinin sesi var mı); değilse 🔊 düğmeleri gizli.
    var sesliOkumaVar: Bool {
        return seslendirici.kullanilabilir
    }

    /// Üst çubuktaki 🔊: otomatik okumayı açar / kapatır (kapatınca süren okuma susar).
    func otomatikOkumayiDegistir() {
        let yeni: Bool = !seslendirici.otomatikOku
        seslendirici.otomatikOku = yeni
        if !yeni {
            seslendirici.durdur()
        }
        otomatikOku = yeni
    }

    /// Balonun altındaki 🔊: o satırın bütün metni okunur (ayar ne olursa olsun).
    func satiriOku(_ sira: Int) {
        guard let oge = durum.item(index: Int32(clamping: sira)), !oge.fromChild else { return }
        seslendirici.oku(oge.text)
    }

    /// Sohbete yeni bir Sobi mesajı eklendiyse (son satır) otomatik okunur.
    private func yeniSobiMesajiniOku(oncekiSayi: Int32) {
        let sayi: Int32 = durum.count
        if sayi <= oncekiSayi {
            return
        }
        guard let oge = durum.item(index: sayi - 1), !oge.fromChild else { return }
        seslendirici.otomatikseOku(oge.text)
    }

    // MARK: Düğmeler (Android onButton)

    func dugmeyeBasildi(_ eylem: SobiSohbetEylemi, _ gecisler: SobiSohbetGecisleri) {
        UygulamaOlcumu.sobiDugmesi(tur: eylem.kind) // Android onButton → logSobiButton(a.kind).
        let k = SobiSohbetKurallari.shared
        switch eylem.kind {
        case k.ACTION_TEST:
            gecisler.testAc()
        case k.ACTION_CREDITS:
            gecisler.krediAl()
        case k.ACTION_PRO:
            proAc(gecisler)
        case k.ACTION_LESSON:
            if let bolum = eylem.part {
                gecisler.dersAc(Int(bolum.intValue))
            }
        case k.ACTION_SHOW, k.ACTION_PRACTICE:
            guard let sayilar = k.operationNumbers(a: eylem) else { return }
            gecisler.abakusteGoster(sayilar.map { Int($0.intValue) }, Int(eylem.result))
        default:
            break
        }
    }

    /// Pro: denemeye uygunsa deneme tanıtımı, değilse mağaza (Android openPro).
    func proAc(_ gecisler: SobiSohbetGecisleri) {
        if denemeSunulur {
            gecisler.proDenemesiAc()
        } else {
            gecisler.magazaAc()
        }
    }

    // MARK: Galeri

    /// Galerinin örnek bakiyesi ve sohbet listesi.
    func ornekDegerler(bakiye yeniBakiye: SobiSohbetBakiyeDurumu?, oturumlar: [SobiSohbetOturumu]) {
        bakiye = yeniBakiye
        tumOturumlar = oturumlar
        yenile()
    }
}

// MARK: - Oturum ömürlü model (Android SobiChatFragment.lastState)

extension SobiSohbetModeli {
    private static var sonModel: SobiSohbetModeli? = nil
    private static var sonAnahtar: String? = nil

    /// Hesaba bağlı tek model: sekmeden çıkıp dönünce aynı sohbet görünür; hesap değişince yenisi kurulur.
    static func oturumModeli(uid: String?, girisVar: Bool, servis: SobiSohbetServisi) -> SobiSohbetModeli {
        let anahtar: String = (uid ?? "-") + (girisVar ? "+" : "")
        if let model = sonModel, sonAnahtar == anahtar {
            return model
        }
        let yeni = SobiSohbetModeli(
            servis: servis, girisVar: girisVar, seslendirici: SobiAnalizHizmetleri.gercekSeslendirici()
        )
        sonModel = yeni
        sonAnahtar = anahtar
        return yeni
    }
}
