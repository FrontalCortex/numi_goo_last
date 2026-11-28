import SwiftUI

// Ekran galerisi (Yonetim/EkranGalerisi.swift) için "Sobi ile analiz et" örnekleri:
//   sobi-analiz    248 + 223 = 461 (doğrusu 471): birlerde "10 gelir" unutulmuş (toplama, 10'luk kural).
//   sobi-analiz-2  41 − 3 = 31 (doğrusu 38): 10 gitti ama kardeşi 7 gelmedi (çıkarma, 10'luk kural).
//   ogretici-sobi-sohbet  öğreticinin "Sobi'ye sor"u (Android forTutorial): 5. öğreticide 8 + 6 soru adımı,
//                  abaküste 8; oturum açık, yazma satırı ve öneri balonları (sahte sohbet servisi, gecikmesiz).
// Kayıtlar çocuğun boncukları tek tek oynatırken abaküste görünen değerlerdir (ortak koddaki
// MistakeAnalyzerTest / SobiAnalizOturumuTest örnekleriyle aynı).
enum SobiAnalizGaleri {
    static let ogreticiAdi: String = "ogretici-sobi-sohbet"
    static let adlar: [String] = ["sobi-analiz", "sobi-analiz-2", ogreticiAdi]

    static func istek(_ ad: String) -> AbakusSobiAnalizIstegi {
        if ad == "sobi-analiz-2" {
            return AbakusSobiAnalizIstegi(
                sayilar: [41, -3],
                cevap: 31,
                kayit: [0, 10, 20, 30, 40, 41, 31],
                isaretler: [],
                dersBasligi: "10'luk Çıkarma",
                kapandi: {}
            )
        }
        let yazma: [Int] = [0, 100, 200, 210, 220, 230, 240, 245, 246, 247, 248]
        let islem: [Int] = [348, 448, 498, 488, 478, 468, 463, 462, 461]
        return AbakusSobiAnalizIstegi(
            sayilar: [248, 223],
            cevap: 461,
            kayit: yazma + islem,
            isaretler: [],
            dersBasligi: "10'luk Toplama",
            kapandi: {}
        )
    }

    /// Öğreticinin soru adımı: abaküste 8, beklenen 14 (10'luk toplama öğreticisi).
    static func ogreticiBaglami() -> OgreticiSobiBaglami {
        return OgreticiSobiBaglami(
            adimMetni: "Şimdi sen dene: abaküste 8 var, 6 ekle.",
            adimKimligi: "t5_s12",
            soru: "8 + 6",
            dersBasligi: "10'luk Toplama",
            oncekiAdimlar: ["Birler sütununda yer yoksa onlar sütununa 1 onluk ekleriz."],
            ogreticiNo: 5,
            adimSirasi: 12,
            deger: 8,
            baslangicDegeri: 8,
            hedef: 14
        )
    }

    /// Gecikmesiz sahte sohbet; oturum açık sayılır.
    static func ogreticiHizmetleri() -> SobiAnalizHizmetleri {
        let servis = SahteSobiSohbetServisi(cuzdan: MagazaSahteCuzdanServisi(), hesapAnahtari: { "galeri" })
        servis.gecikme = 0
        var hizmetler: SobiAnalizHizmetleri = SobiAnalizHizmetleri.sahte()
        hizmetler.sohbet = servis
        hizmetler.girisVar = true
        return hizmetler
    }
}

struct SobiAnalizGaleriEkrani: View {
    let ad: String

    var body: some View {
        if ad == SobiAnalizGaleri.ogreticiAdi {
            SobiAnalizEkrani(
                ogretici: SobiAnalizGaleri.ogreticiBaglami(),
                hizmetler: SobiAnalizGaleri.ogreticiHizmetleri(),
                kapat: {}
            )
        } else {
            SobiAnalizEkrani(istek: SobiAnalizGaleri.istek(ad), kapat: {})
        }
    }
}
