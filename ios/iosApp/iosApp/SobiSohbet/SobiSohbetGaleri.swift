import Shared
import SwiftUI

// Ekran galerisi (Yonetim/EkranGalerisi.swift) için Sobi sekmesi sohbeti örnekleri:
//   sobi-sohbet         iki soru-cevaplık sohbet; cevapların altında düğmeler (abaküste gör / çöz, ders, test),
//                       oy satırı; bakiye "Bugün 1 ücretsiz mesaj · 7 kredi"
//   sobi-sohbet-bos     boş sohbet: selam veren Sobi + dört başlangıç balonu; bakiye 2 ücretsiz · 7 kredi
//   sobi-sohbet-limit   hak ve kredi bitti: mavi "Ücretsiz mesajların bitti · Kredi al ›", Pro denemesi bağlantısı,
//                       Sobi'nin sobi_error_daily_limit_trial balonu
//   sobi-sohbet-liste   sohbet listesi çekmecesi açık (üç sohbet, açık olan vurgulu)
//   sobi-sohbet-giris   oturum yok: yazma satırı yerine sobi_tab_login
// Ekran galeride de çalışır (sahte servis kendi örnek cüzdanıyla; gönderilen mesaja hazır cevap gelir).
// Örnek sohbet metinleri galeri verisidir (Türkçe; `-dil en`de İngilizce).
enum SobiSohbetGaleri {
    static let adlar: [String] = ["sobi-sohbet", "sobi-sohbet-bos", "sobi-sohbet-limit", "sobi-sohbet-liste", "sobi-sohbet-giris"]

    /// Galeri kipindeki kabuğun ("-ekran kabuk") Sobi sekmesi: oturum boyunca tek örnek model.
    static let kabukModeli: SobiSohbetModeli = model("sobi-sohbet")

    private static var ingilizce: Bool { Metin.dil == "en" }

    static func model(_ ad: String) -> SobiSohbetModeli {
        let cuzdan = MagazaSahteCuzdanServisi()
        let servis = SahteSobiSohbetServisi(cuzdan: cuzdan, hesapAnahtari: { "galeri" })
        let model = SobiSohbetModeli(servis: servis, girisVar: ad != "sobi-sohbet-giris", ornekKipi: true)
        switch ad {
        case "sobi-sohbet-bos":
            model.ornekDegerler(bakiye: SobiSohbetBakiyeDurumu(serbest: 2, kredi: 7), oturumlar: [])
        case "sobi-sohbet-limit":
            // Kredi 7 → 0; gönderim hak bitti hatasıyla düşer; denemesi sunulabilen kullanıcı (1 hafta).
            cuzdan.sunucuDegistirdi(altinFarki: 0, anahtarFarki: 0, sobiFarki: -7)
            servis.zorunluHata = SobiSohbetHatasi.dailyLimit
            servis.proDenemesiGunu = 7
            let soru: String = Metin.al("sobi_tab_starter_test")
            let ornek = servis.ornekSohbetEkle(baslik: soru, satirlar: [(true, soru, [])], dakikaOnce: 1)
            model.durum.loadSession(id: ornek.oturum.id, records: ornek.kayitlar)
            model.durum.addSobi(text: Metin.al("sobi_error_daily_limit_trial"), serverIndex: nil, buttons: [], animate: false)
            model.ornekDegerler(bakiye: SobiSohbetBakiyeDurumu(serbest: 0, kredi: 0), oturumlar: [ornek.oturum])
        case "sobi-sohbet-giris":
            model.ornekDegerler(bakiye: nil, oturumlar: [])
        default:
            let oturumlar = ornekSohbetler(servis)
            model.ornekDegerler(bakiye: SobiSohbetBakiyeDurumu(serbest: 1, kredi: 7), oturumlar: oturumlar.liste)
            model.durum.loadSession(id: oturumlar.acik.id, records: oturumlar.kayitlar)
            model.yenile()
            if ad == "sobi-sohbet-liste" {
                model.cekmeceAcik = true
            }
        }
        return model
    }

    /// Üç örnek sohbet (yeniden eskiye); ilki açık olan.
    private static func ornekSohbetler(_ servis: SahteSobiSohbetServisi)
        -> (liste: [SobiSohbetOturumu], acik: SobiSohbetOturumu, kayitlar: [SobiSohbetKaydi]) {
        let en: Bool = ingilizce
        let goster = SahteSobiSohbetServisi.eylem(SobiSohbetKurallari.shared.ACTION_SHOW, baslangic: 8, islem: "add", sayi: 6, sonuc: 14)
        let coz = SahteSobiSohbetServisi.eylem(SobiSohbetKurallari.shared.ACTION_PRACTICE, baslangic: 7, islem: "add", sayi: 5, sonuc: 12)
        let ders = SahteSobiSohbetServisi.eylem(SobiSohbetKurallari.shared.ACTION_LESSON, bolum: 1)
        let test = SahteSobiSohbetServisi.eylem(SobiSohbetKurallari.shared.ACTION_TEST)
        let soru1: String = Metin.al("sobi_tab_starter_ten")
        let cevap1: String = en
            ? "In 10s addition, when a column has no room, you add 10 to the next column and take away what's left over. For 8 + 6: add 1 ten, then take away 4 from the ones."
            : "10'luk toplamada sütunda yer yoksa bir soldaki sütuna 10 ekler, fazlasını çıkarırsın. 8 + 6 için onlar sütununa 1 onluk ekle, birler sütunundan 4 çıkar."
        let soru2: String = Metin.al("sobi_tab_starter_today")
        let cevap2: String = en
            ? "You did really well in addition lately! Today you could continue with the lessons, then take my short test."
            : "Son günlerde toplamada çok iyiydin! Bugün derslerine devam edip sonra benim kısa testimi çözebilirsin."
        let eski1 = servis.ornekSohbetEkle(
            baslik: en ? "How do I move the beads?" : "Boncukları nasıl oynatırım?",
            satirlar: [(true, en ? "How do I move the beads?" : "Boncukları nasıl oynatırım?", [])],
            dakikaOnce: 60 * 26
        )
        let eski2 = servis.ornekSohbetEkle(
            baslik: Metin.al("sobi_tab_starter_credits"),
            satirlar: [(true, Metin.al("sobi_tab_starter_credits"), [])],
            dakikaOnce: 90
        )
        let acik = servis.ornekSohbetEkle(
            baslik: soru1,
            satirlar: [
                (true, soru1, []),
                (false, cevap1, [goster, coz]),
                (true, soru2, []),
                (false, cevap2, [ders, test]),
            ],
            dakikaOnce: 2
        )
        return ([acik.oturum, eski2.oturum, eski1.oturum], acik.oturum, acik.kayitlar)
    }
}

struct SobiSohbetGaleriEkrani: View {
    @StateObject private var model: SobiSohbetModeli

    init(ad: String) {
        _model = StateObject(wrappedValue: SobiSohbetGaleri.model(ad))
    }

    var body: some View {
        SobiSohbetEkrani(model: model, gecisler: SobiSohbetGecisleri())
    }
}
