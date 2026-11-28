import SwiftUI

// Öğreticinin Sobi, "ne zorladı?" ve öğretici sonu anketi durumları için ekran galerisi adları
// (`-ekran <ad>`; Yonetim/EkranGalerisi.swift bu listeyi ekler). Hepsi 1. öğreticide, oturum açık
// (Sobi düğmesi görünür), örnek ders kimliğiyle; Sobi'ye dokununca bir şey açılmaz.
//
//   ogretici-sobi           4. adım (0'dan; "Her sütun bir basamağı…" metni + abaküs): sağda Sobi düğmesi
//   ogretici-sobi-durtme    4. adım: "Anlamadığın yeri bana sor!" balonu
//   (Eskiden 6. adımdı: orada metin yalnızca odak etiketi "Onlar", açıklama metni yok.)
//   ogretici-yanlis-sobi    24. adım (abaküslü soru): yanlış paneli, ipucu, "Sobi'ye sor", "Birlikte bakalım mı?"
//   ogretici-zorladi        24. adım: doğru paneli ve "Bu adım zor muydu? Ne zorladı?"
//   ogretici-anket          öğretici sonu anketi (seçimsiz: "Atla")
//   ogretici-anket-zor      öğretici sonu anketi, 😕 seçili: "Neresi zor geldi?" kutusu ve "Devam"

/// Galerinin hazır durumu (OgreticiBaslangici.galeri).
enum OgreticiGaleriDurumu: Equatable {
    case sobiDurtmesi
    case yanlisSobi
    case zorladi
    case anket
    case anketZor
}

enum OgreticiGaleri {
    static let adlar: [String] = [
        "ogretici-sobi",
        "ogretici-sobi-durtme",
        "ogretici-yanlis-sobi",
        "ogretici-zorladi",
        "ogretici-anket",
        "ogretici-anket-zor",
    ]

    /// 1. öğreticinin ilk dersi (Android p1_i01; anket ünite başında çıkar).
    static let ornekDersKimligi: String = "p1_i01_sayilari_abakuste_tanima"

    static func baslangic(_ ad: String) -> OgreticiBaslangici {
        var adim: Int = 4
        var durum: OgreticiGaleriDurumu? = nil
        switch ad {
        case "ogretici-sobi-durtme":
            durum = .sobiDurtmesi
        case "ogretici-yanlis-sobi":
            adim = 24
            durum = .yanlisSobi
        case "ogretici-zorladi":
            adim = 24
            durum = .zorladi
        case "ogretici-anket":
            adim = 29
            durum = .anket
        case "ogretici-anket-zor":
            adim = 29
            durum = .anketZor
        default:
            break
        }
        return OgreticiBaslangici(
            ogreticiNo: 1, ilkAcilis: false, baslangicAdimi: adim, baslik: "Sayıları Abaküste Tanıma",
            partId: 1, dersKimligi: ornekDersKimligi, sobiAcik: true, galeri: durum
        )
    }
}

struct OgreticiGaleriEkrani: View {
    let ad: String

    var body: some View {
        OgreticiEkrani(
            baslangic: OgreticiGaleri.baslangic(ad),
            sobiAc: { _, kapandi in
                kapandi()
            },
            bitti: { _ in },
            kapat: {}
        )
    }
}
