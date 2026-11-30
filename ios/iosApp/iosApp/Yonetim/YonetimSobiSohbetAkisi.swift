import Foundation
import Shared
import SwiftUI

// Sobi sekmesi sohbetinin (SobiSohbet/) uygulamaya bağlandığı yerler.
//
// Android karşılıkları (SobiChatFragment):
//   openCredits → MainActivity.openShopFragment(focusSobiCredits = true) → sobiKredisiMagazasiAc (.magazaOdakli(.sobiKredisi))
//   openPro     → SobiProTrialFragment (deneme sunulabiliyorsa) / openShopFragment()
//                                          → planKarsilastirmaAc / magazaAc (iOS'ta deneme penceresi yok; plan ekranı)
//   ACTION_TEST → SobiTestSheet(this).show()  → sobiTestSayfasiniAc
//   ACTION_LESSON → MainActivity.openLessonPart(part): harita sekmesi + PartSelectionFragment.openingPart
//                                          → kabuk harita sekmesine geçer + sobiSohbettenDersAc (kilitliyse haritanın uyarısı)
//   ACTION_SHOW / ACTION_PRACTICE → MistakeReviewDialog.newInstance(sayılar, sonuç, [], null)
//                                          → .sobiAnaliz (abaküslü "Sobi ile analiz et" penceresi)
// Öğretmende bu sekme Sınıflarım'dır (Android applySobiTab); iOS'ta o ekran henüz yer tutucu.

extension UygulamaYoneticisi {

    /// Sekmenin modeli: hesaba bağlı, sekmeden çıkıp dönünce aynı sohbet (Android lastState). Galeri kipinde örnek sohbet.
    var sobiSohbetModeli: SobiSohbetModeli {
        if ornekKipi {
            return SobiSohbetGaleri.kabukModeli
        }
        let uid: String? = SahteOrtam.ortak.aktifUid
        return SobiSohbetModeli.oturumModeli(uid: uid, girisVar: !misafirMi, servis: SahteOrtam.ortak.sobiSohbetServisi)
    }

    /// - Parameter haritayaGec: kabuğun harita sekmesini seçer (ders düğmesi).
    func sobiSohbetGecisleri(haritayaGec: @escaping () -> Void) -> SobiSohbetGecisleri {
        var g = SobiSohbetGecisleri()
        g.krediAl = { [weak self] in self?.sobiKredisiMagazasiAc() }
        g.magazaAc = { [weak self] in self?.magazaAc() }
        g.proDenemesiAc = { [weak self] in self?.planKarsilastirmaAc(kapi: "sobi_trial") }
        g.testAc = { [weak self] in self?.sobiTestSayfasiniAc() }
        g.dersAc = { [weak self] bolum in
            haritayaGec()
            self?.sobiSohbettenDersAc(bolum)
        }
        g.abakusteGoster = { [weak self] sayilar, sonuc in
            let istek = AbakusSobiAnalizIstegi(
                sayilar: sayilar, cevap: sonuc, kayit: [], isaretler: [], dersBasligi: "", kapandi: {}
            )
            self?.ac(.sobiAnaliz(istek))
        }
        return g
    }

    /// Mağaza, Sobi kredisi bölümüne kaydırılmış (Android openShopFragment(focusSobiCredits = true)).
    func sobiKredisiMagazasiAc() {
        if let ust = katmanlar.last, ust.ekran.magazaMi {
            return
        }
        ac(.magazaOdakli(.sobiKredisi))
    }

    /// Bölümün ders haritası (Android PartSelectionFragment.openingPart → openMapForPart; kilitliyse LockedHint).
    func sobiSohbettenDersAc(_ bolum: Int) {
        let partId = Int32(clamping: bolum)
        var hedefKart: HaritaKisimKarti? = nil
        for satir in haritaModeli.kisimSatirlari {
            if let kart = satir.kartlar.first(where: { $0.partId == partId }) {
                hedefKart = kart
                break
            }
        }
        if let kart = hedefKart {
            haritaModeli.kisimSec(kart)
        }
    }
}

extension YonetimKatmanGorunumu {

    /// Açılışta bir karta kaydırılmış mağaza (YonetimEkrani.magazaOdakli).
    func odakliMagaza(_ odak: MagazaOdak) -> some View {
        let nesne: UygulamaYoneticisi = yonetici
        let no: Int = katman.id
        return MagazaEkrani(
            kapat: { nesne.kapat(no) },
            sandikAc: { nonce in nesne.reklamSandiginiAc(nonce: nonce) },
            planKarsilastirmaAc: { nesne.planKarsilastirmaAc() },
            odak: odak
        )
    }
}
