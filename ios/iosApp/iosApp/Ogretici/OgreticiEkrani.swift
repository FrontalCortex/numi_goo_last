import SwiftUI
import UIKit

// Öğretici ekranı (dersin önündeki anlatım).
//
// Android karşılığı: TutorialFragment (app/src/main/java/com/example/app/TutorialFragment.kt) ve
// res/layout/fragment_tutorial.xml. Adım içerikleri ortak Kotlin kodundadır
// (ios/shared/.../ogretici/icerik/OgreticiN.kt, Android'den betikle üretilir); geçiş kuralları
// OgreticiOynatici'dedir. Yapı ve paketler: ios/docs/OGRETICI_PLANI.md.
//
// Yerleşim (fragment_tutorial.xml, dp → pt):
//   sol üstte çıkış (40, başlangıç 15, üst 10, lesson_completed renkli);
//   [kural tablosu / kural metni: OgreticiKuralAlani — paket işi];
//   adım metni (20, beyaz, ortalı, alta yaslı; kalan bütün yüksekliği kaplar);
//   soru kutusu (190 genişlik, #222 zemin, 5 siyah çerçeve, alt boşluk 2);
//   abaküs (273 × 290, alt boşluk 10) ve üstünde odak çerçevesi (focusView);
//   alt panel (alt 16, yatay 5): geri (48), "Kontrol Et" (48 yükseklik, iki yanda 16), "Eğitimi atla" (36);
//   son adımda "Kontrol Et" ve "Eğitimi atla" yerine "Devam Et";
//   alttan açılan doğru / yanlış panelleri;
//   sağ üstte, abaküs kabının üstünden 8 aşağıda Sobi düğmesi (OgreticiSobi.swift).
//
// Ölçüm (Android AnalyticsLogger öğretici olayları) OgreticiOlcumKoprusu.swift'te, öğretici sonu anketi
// OgreticiAnketEkrani.swift'te. Kısa ekran (güvenli alan düşülmüş yükseklik < 700): alt panel 0,86,
// görseller 0,82, kural tabloları 0,58 ölçeklenir (applyTutorialViewScaling).
//
// Kapsam dışı (Android'de de kapalı): öğretmene sor (ASK_TEACHER_IN_TUTORIAL = false) ve bilgi düğmesiyle
// yukarıdan inen ipucu paneli (infoRequest GONE; ipucu yanlış cevap panelinde).

/// Öğreticinin girdisi.
struct OgreticiBaslangici {
    /// Android tutorialNumber (LessonItem.tutorialNumber).
    let ogreticiNo: Int
    /// Hesapsız ilk açılış (Android isFirstRunTutorial): çıkış ve "Eğitimi atla" gizli.
    var ilkAcilis: Bool
    /// Ekran galerisi / ortadan açılış: bu adımdan başlanır, abaküs o adıma gelinceki sayıya kurulur.
    var baslangicAdimi: Int
    /// Yer tutucuda gösterilen ders başlığı (Sobi bağlamında dersin başlığı).
    var baslik: String
    /// Dersin bölümü (Android GlobalLessonData.globalPartId); anket ve ölçüm için.
    var partId: Int
    /// Dersin değişmez kimliği (Android lessonItem.stableId); boşsa anket çıkmaz, ölçüme yazılmaz.
    var dersKimligi: String
    /// Sobi açılabilir mi (Android isSobiChatAvailable: oturum açık ve öğretmen değil).
    var sobiAcik: Bool
    /// Ekran galerisinin hazır durumu; olağan akışta nil.
    var galeri: OgreticiGaleriDurumu?

    init(
        ogreticiNo: Int, ilkAcilis: Bool = false, baslangicAdimi: Int = 0, baslik: String = "",
        partId: Int = 0, dersKimligi: String = "", sobiAcik: Bool = false, galeri: OgreticiGaleriDurumu? = nil
    ) {
        self.ogreticiNo = ogreticiNo
        self.ilkAcilis = ilkAcilis
        self.baslangicAdimi = baslangicAdimi
        self.baslik = baslik
        self.partId = partId
        self.dersKimligi = dersKimligi
        self.sobiAcik = sobiAcik
        self.galeri = galeri
    }

    /// Bu öğreticinin içeriği taşındı mı. false ise yönetici eski yer tutucuyu açar.
    static func icerikVar(_ ogreticiNo: Int) -> Bool {
        return OgreticiKoprusu.icerikVar(ogreticiNo)
    }
}

/// Öğreticiden derse nasıl geçildi.
enum OgreticiSonucu {
    /// Son adımdaki "Devam Et" (Android devametFragment → devamButton).
    case derseGec
    /// "Eğitimi atla" (Android tutorialSkipSetup) ya da içeriği olmayan öğreticinin yer tutucusu.
    case atlandi
}

struct OgreticiEkrani: View {
    @StateObject private var model: OgreticiGorunumModeli

    /// - Parameters:
    ///   - baslangic: hangi öğretici, hangi adımdan.
    ///   - ses: adım sesleri (şimdilik sahte; ses dosyaları kopyalanmadı).
    ///   - olcum: ölçüm olayları (Firebase Analytics gelene kadar sahte).
    ///   - anket: öğretici sonu anketinin metnini sunucuya yazan servis (sahte).
    ///   - sobiAc: Sobi ekranını açar (Android MistakeReviewDialog.forTutorial); ikinci parametre Sobi ekranı
    ///     kapanınca çağrılır. nil ise Sobi düğmeleri görünmez.
    ///   - bitti: derse geçilecek (Devam Et ya da Eğitimi atla). Dersi yönetici açar.
    ///   - kapat: çıkış düğmesi (kayma animasyonundan sonra) ya da ilk adımda yanlış → harita.
    init(
        baslangic: OgreticiBaslangici,
        ses: OgreticiSesCalici = SahteOgreticiSesCalici(),
        olcum: OgreticiOlcumServisi = SahteOgreticiOlcumServisi.ortak,
        anket: OgreticiAnketServisi = SahteOgreticiAnketServisi.ortak,
        sobiAc: ((OgreticiSobiBaglami, @escaping () -> Void) -> Void)? = nil,
        bitti: @escaping (OgreticiSonucu) -> Void,
        kapat: @escaping () -> Void
    ) {
        _model = StateObject(
            wrappedValue: OgreticiGorunumModeli(
                baslangic: baslangic, ses: ses, olcum: olcum, anket: anket, sobiAc: sobiAc, bitti: bitti, kapat: kapat
            )
        )
    }

    var body: some View {
        GeometryReader { alan in
            ZStack {
                Color("background_color").ignoresSafeArea()
                ZStack {
                    if model.icerikVar {
                        OgreticiIcerigiGorunumu(model: model)
                    } else {
                        OgreticiIcerikYokGorunumu(model: model)
                    }
                }
                // Anket açılınca öğretici sola itilir (queue_screen_out; Android'de hide()).
                .offset(x: model.anketKaydi ? -alan.size.width : 0)
                if model.anketAcik, let olcum = model.anketOlcumu {
                    OgreticiAnketEkrani(
                        olcum: olcum,
                        servis: model.anketServisi,
                        baslangicSecimi: model.anketBaslangicSecimi,
                        yerinde: model.anketYerinde,
                        alanBoyutu: alan.size,
                        bitti: { model.anketBitti() }
                    )
                    .onAppear {
                        YonetimGunlugu.yaz("anket katmani eklendi (alan \(Int(alan.size.width))x\(Int(alan.size.height)), kaydi \(model.anketKaydi))")
                    }
                    // queue_screen_in: sağdan, 400 ms. Eskiden `.transition(.move(edge: .trailing))` +
                    // withAnimation ile ekleniyordu; SwiftUI geçişle eklenen görünümü ZStack'te opak
                    // "background_color" katmanının altına çizebiliyor, anket hiç görünmüyordu (23. derleme:
                    // ogretici-anket boş). Artık kayma açık ofsetle yapılır, anket en üst katmanda (zIndex).
                    // 25. derlemede de boştu. Anketin bütün içeriği ScrollView'da, yalnızca zemini dışında;
                    // olası neden: ekran dışında eklenen ScrollView'un içi kayma bitince çizilmiyor. Kayma
                    // bitince ScrollView `yerinde` ile yeniden kurulur (OgreticiAnketEkrani); günlükler doğrulayacak.
                    .offset(x: model.anketKaydi ? 0 : alan.size.width)
                    .zIndex(1)
                }
            }
            // closeFragment: ekran genişliği kadar sola, 400 ms.
            .offset(x: model.kapaniyor ? -alan.size.width : 0)
        }
        .onAppear { model.gorundu() }
        .onDisappear { model.kayboldu() }
        // Android TutorialFragment.onPause / onResume: daktilo arka planda durur, dönünce kaldığı yerden sürer
        // (adım sesinin duraklatılması OgreticiGercekSesCalici'dadır).
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { (_: Notification) in
            model.arkaPlanaGecildi()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { (_: Notification) in
            model.onPlanaDonuldu()
        }
    }
}

/// İçeriği olan öğreticinin katmanları.
struct OgreticiIcerigiGorunumu: View {
    @ObservedObject var model: OgreticiGorunumModeli

    var body: some View {
        ZStack {
            // Ekrana dokunma: üstteki metin katmanları dokunmayı geçirir (allowsHitTesting(false)),
            // düğmeler ve açık abaküs kendileri alır (Android root.setOnClickListener + abacusTapBlocker).
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture { model.ekranaDokunuldu() }
            // Kör ders görselleri alt panelin ve metnin ALTINDA çizilir (Android'de XML sırası).
            OgreticiGorselAlani(model: model)
            OgreticiAnaDuzen(model: model)
            OgreticiSecenekPaneli(model: model)
            OgreticiSonucKatmani(model: model)
            OgreticiUyariKatmani(metin: model.uyari)
        }
    }
}

/// Dikey yerleşim: üst çubuk, kural alanı, metin, soru, abaküs, alt panel.
struct OgreticiAnaDuzen: View {
    @ObservedObject var model: OgreticiGorunumModeli

    var body: some View {
        VStack(spacing: 0) {
            // Kural tabloları sağ üstte, çıkış düğmesiyle aynı yükseklikten başlar; adım metni ikisinin
            // de altından başlar (Android rulesBarrier).
            ZStack(alignment: .topTrailing) {
                OgreticiUstCubuk(gorunur: model.sahne.cikisGorunur, cik: { model.cik() })
                OgreticiKuralAlani(model: model)
            }
            OgreticiMetinAlani(metin: model.adim.metin, gorunenHarf: model.gorunenHarf)
                .opacity(model.metinGorselYuksekligi == nil ? 1 : 0)
                .allowsHitTesting(false)
            OgreticiSoruKutusu(adim: model.adim)
                .allowsHitTesting(false)
                .padding(.bottom, OgreticiOlcu.soruAltBosluk)
            OgreticiAbakusAlani(model: model)
                .frame(maxWidth: .infinity)
                // Sobi düğmesi: askQuestionButton (GONE) abaküs kabının üstüne bağlı; düğme onun 8 altında,
                // ekranın sağından 8 içeride (updateSobiFloatingButton).
                .overlay(alignment: .topTrailing) {
                    OgreticiSobiDugmesi(sobi: model.sobi)
                        .padding(.top, 8)
                        .padding(.trailing, 8)
                }
                .padding(.bottom, OgreticiOlcu.abakusAltBosluk)
            OgreticiAltPanel(model: model)
                .padding(.horizontal, OgreticiOlcu.altPanelYatay)
                .padding(.bottom, OgreticiOlcu.altPanelAlt)
        }
        .modifier(OgreticiMetinGorselBagi(model: model))
    }
}

/// İçeriği taşınmamış öğretici: çökmeden derse geçirir ya da kapatır.
struct OgreticiIcerikYokGorunumu: View {
    @ObservedObject var model: OgreticiGorunumModeli

    var body: some View {
        VStack(spacing: 16) {
            Text(model.baslangic.baslik)
                .font(Tema.yazi(24))
                .foregroundColor(Color.white)
                .multilineTextAlignment(.center)
            // Android'de karşılığı yok (geçici metin).
            Text("Öğretici \(model.baslangic.ogreticiNo) henüz hazır değil.")
                .font(Tema.yazi(17))
                .foregroundColor(Color("lesson_completed"))
                .multilineTextAlignment(.center)
            Button(action: { model.atla() }) {
                Text(Metin.al("fragment_tutorial_text_35"))
                    .font(Tema.yazi(OgreticiOlcu.kontrolYazi))
                    .foregroundColor(Color.black)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(GocenDugmeStili(zemin: OgreticiRenk.kontrolZemin, golge: OgreticiRenk.kontrolGolge, koseYaricapi: 10))
            .frame(height: OgreticiOlcu.kontrolYukseklik)
            Button(action: { model.cik() }) {
                Image("quit_ic")
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
                    .foregroundColor(Color("lesson_completed"))
                    .frame(width: OgreticiOlcu.cikisBoyu, height: OgreticiOlcu.cikisBoyu)
            }
            .buttonStyle(.plain)
        }
        .padding(24)
    }
}

/// Kısa bildirim (Android Toast).
struct OgreticiUyariKatmani: View {
    let metin: String?

    var body: some View {
        VStack {
            Spacer()
            if let m = metin {
                Text(m)
                    .font(Tema.yazi(15, kalin: false))
                    .foregroundColor(Color.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Capsule().fill(Color.black.opacity(0.8)))
                    .padding(.bottom, 90)
                    .transition(.opacity)
            }
        }
        .allowsHitTesting(false)
    }
}
