import AVFoundation
import Foundation
import UIKit

// Sobi'nin mesajlarını sesli okuyan gerçek seslendirici (AVSpeechSynthesizer).
//
// Android karşılığı: SobiSpeaker.kt (cihazın TextToSpeech motoru; internet ve kredi gerekmez).
//  - Ses uygulamanın dilinde: tr-TR, en-US, id-ID, Arapça (Android Locale "ar"; iOS'ta ar-SA, yoksa "ar").
//    O dilin sesi cihazda yoksa `kullanilabilir` false: aç/kapat düğmesi ve 🔊 gizlenir (Android LANG_MISSING_DATA).
//  - Hız: Android setSpeechRate(0.92) (motorun olağan hızının %92'si, "çocuk için biraz yavaş"). iOS ölçeği
//    doğrusal değil (0–1, olağan AVSpeechUtteranceDefaultSpeechRate = 0,5); en yakın karşılık olağan hızın
//    %92'si sayıldı. Perde Android'de ayarlanmıyor; iOS'ta da olağan (1,0).
//  - Yeni okuma süreni keser (Android QUEUE_FLUSH).
//  - Otomatik okuma çocuğun tercihi (Android "sobi" / "auto_read", varsayılan açık); uygulamanın sesi kapalıysa
//    ("sound_enabled") otomatik okuma yapılmaz, 🔊 yine okur (protokol uzantısı `otomatikseOku`).
//  - Okunan metin Android SobiSpeaker.clean ile aynı temizlenir: "434 - 86" → "434 eksi 86", "3 + 4" → "3 artı 4",
//    tırnaklar ve ‹ silinir, yön yalıtım işaretleri (U+2066–U+2069) silinir. iOS'ta ek olarak görünmez yön
//    işaretleri U+200E / U+200F de silinir (okunuşu değiştirmez).
//
// Ses oturumu: kategori burada DEĞİŞTİRİLMEZ. Okumadan önce ortak oturum (Ortak/SesCalar.swift → SesOturumu:
// `.playback` + `.mixWithOthers`) kurulmamışsa ses kuyruğunda kurulur; sentezleyici uygulamanın oturumunu
// kullanır (AVSpeechSynthesizer.usesApplicationAudioSession varsayılanı true), böylece ses efektleriyle birlikte
// çalar ve sessiz anahtarı Android'deki medya akışı gibi okumayı engellemez.
//
// Durdurma: ekran kapanınca (`kapat`), yeni metin gelince, aç/kapat kapatılınca ve uygulama arka plana geçince
// (UIApplication.didEnterBackgroundNotification) okuma durur.
//
// Ekran galerisi (`-ekran`) ve otomatik test açılışlarında (`-testSenaryo`, `-testEposta`) bu sınıf KULLANILMAZ:
// `SobiAnalizHizmetleri.gercekSeslendirici()` sahte seslendirici verir (düğmeler gizli, ses yok).
//
// İş parçacığı: bütün yöntemler ana iş parçacığından çağrılır; sentezleyici ana iş parçacığında kullanılır.
final class GercekSobiSeslendirici: NSObject, SobiAnalizSeslendirici, AVSpeechSynthesizerDelegate {
    /// Android "sobi" tercih dosyası, "auto_read" (varsayılan açık).
    static let otomatikOkumaAnahtari: String = "sobi_auto_read"
    /// Android setSpeechRate(0.92).
    static let hizCarpani: Float = 0.92

    private let ayarlar: UserDefaults
    /// İlk okumada kurulur: görünüm her yeniden çizildiğinde kurulan örnekler boşuna sentezleyici açmasın.
    private var sentezleyici: AVSpeechSynthesizer? = nil
    private var gozlemci: NSObjectProtocol? = nil
    /// Her okuma ve durdurmada artar: ses oturumu kurulurken gelen durdurma bekleyen okumayı iptal eder.
    private var kusak: Int = 0

    init(ayarlar: UserDefaults = UserDefaults.standard) {
        self.ayarlar = ayarlar
        super.init()
    }

    deinit {
        if let g = gozlemci {
            NotificationCenter.default.removeObserver(g)
        }
        if let s = sentezleyici {
            s.delegate = nil
            s.stopSpeaking(at: .immediate)
        }
    }

    // MARK: Kapalı kipler

    /// Gerçek okumanın kapalı olduğu açılışlar (nil: açık). Galeri kareleri ve CI simülatörü sessiz kalsın.
    static var kapaliNedeni: String? {
        if EkranGalerisi.istenenAd != nil {
            return "ekran galerisi"
        }
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        if argumanlar.contains("-testSenaryo") {
            return "test senaryosu"
        }
        if argumanlar.contains("-testEposta") {
            return "test hesabı"
        }
        return nil
    }

    // MARK: SobiAnalizSeslendirici

    var kullanilabilir: Bool {
        return GercekSobiSeslendirici.sesBul(Metin.dil) != nil
    }

    var otomatikOku: Bool {
        get {
            if let deger = ayarlar.object(forKey: GercekSobiSeslendirici.otomatikOkumaAnahtari) as? Bool {
                return deger
            }
            return true
        }
        set {
            ayarlar.set(newValue, forKey: GercekSobiSeslendirici.otomatikOkumaAnahtari)
        }
    }

    /// Android speak: ses yoksa hiçbir şey olmaz; süren okuma kesilir, temizlenmiş metin okunur.
    func oku(_ metin: String) {
        let dil: String = Metin.dil
        if GercekSobiSeslendirici.sesBul(dil) == nil {
            return
        }
        let temiz: String = GercekSobiSeslendirici.temizle(metin, dil: dil)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if temiz.isEmpty {
            return
        }
        kusak += 1
        let benim: Int = kusak
        arkaPlanGozlemcisiniKur()
        // Android QUEUE_FLUSH: önceki okuma hemen susar (oturum kurulumu beklenirken de konuşmasın).
        if let s = sentezleyici, s.isSpeaking {
            s.stopSpeaking(at: .immediate)
        }
        // Ses oturumu ilk sesle kurulur; ana iş parçacığını bekletmemek için kurulum ses kuyruğunda yapılır,
        // okuma kurulumdan sonra ana iş parçacığında başlar (SesCalar ile aynı sıra güvencesi).
        SesOturumu.kuyruk.async {
            SesOturumu.kuyruktaKur()
            DispatchQueue.main.async { [weak self] in
                guard let self = self, self.kusak == benim else { return }
                self.konus(temiz, dil: dil)
            }
        }
    }

    /// Android stop.
    func durdur() {
        kusak += 1
        guard let s = sentezleyici, s.isSpeaking else { return }
        s.stopSpeaking(at: .immediate)
    }

    /// Android shutdown: pencere kapanıyor. Örnek sonra yeniden kullanılabilir (yalnızca susar).
    func kapat() {
        durdur()
    }

    // MARK: AVSpeechSynthesizerDelegate

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        YonetimGunlugu.yaz("sesli okuma durdu (bitti)")
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        YonetimGunlugu.yaz("sesli okuma durdu (kesildi)")
    }

    // MARK: İç işler

    private func konus(_ metin: String, dil: String) {
        guard let ses = GercekSobiSeslendirici.sesBul(dil) else { return }
        let s: AVSpeechSynthesizer = sentezleyiciAl()
        if s.isSpeaking {
            s.stopSpeaking(at: .immediate)
        }
        let soz: AVSpeechUtterance = AVSpeechUtterance(string: metin)
        soz.voice = ses
        soz.rate = AVSpeechUtteranceDefaultSpeechRate * GercekSobiSeslendirici.hizCarpani
        s.speak(soz)
        YonetimGunlugu.yaz("sesli okuma başladı (dil \(dil), \(metin.count) karakter)")
    }

    private func sentezleyiciAl() -> AVSpeechSynthesizer {
        if let s = sentezleyici {
            return s
        }
        let yeni: AVSpeechSynthesizer = AVSpeechSynthesizer()
        yeni.delegate = self
        sentezleyici = yeni
        return yeni
    }

    /// Uygulama arka plana geçince okuma durur (ilk okumada bir kez kurulur).
    private func arkaPlanGozlemcisiniKur() {
        if gozlemci != nil {
            return
        }
        gozlemci = NotificationCenter.default.addObserver(
            forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: OperationQueue.main
        ) { [weak self] (_: Notification) in
            self?.durdur()
        }
    }

    // MARK: Ses seçimi

    /// Dil başına bulunan ses (yalnızca ana iş parçacığında okunur/yazılır).
    private static var bulunanSesler: [String: AVSpeechSynthesisVoice] = [:]
    private static var bulunamayanDiller: Set<String> = []

    /// Uygulama dilinin ses kodları, sırayla denenir (Android SobiSpeaker: tr-TR, id-ID, "ar", diğerleri en-US).
    static func sesKodlari(_ dil: String) -> [String] {
        switch dil {
        case "tr":
            return ["tr-TR"]
        case "id":
            return ["id-ID", "id"]
        case "ar":
            return ["ar-SA", "ar"]
        default:
            return ["en-US"]
        }
    }

    /// O dilin cihazdaki sesi; yoksa nil (sonuç dil başına önbelleğe alınır).
    static func sesBul(_ dil: String) -> AVSpeechSynthesisVoice? {
        if let bilinen = bulunanSesler[dil] {
            return bilinen
        }
        if bulunamayanDiller.contains(dil) {
            return nil
        }
        for kod in sesKodlari(dil) {
            if let ses = AVSpeechSynthesisVoice(language: kod) {
                bulunanSesler[dil] = ses
                return ses
            }
        }
        bulunamayanDiller.insert(dil)
        YonetimGunlugu.yaz("sesli okuma: \(dil) dilinin sesi yok (düğmeler gizli)")
        return nil
    }

    // MARK: Metin temizliği (Android SobiSpeaker.clean)

    /// Ses motorunun takıldığı işaretler: tırnaklar, eksi işareti ("434 - 86" → "434 eksi 86").
    static func temizle(_ metin: String, dil: String) -> String {
        let eksi: String
        let arti: String
        switch dil {
        case "tr":
            eksi = "eksi"
            arti = "artı"
        case "id":
            eksi = "kurang"
            arti = "tambah"
        case "ar":
            eksi = "ناقص"
            arti = "زائد"
        default:
            eksi = "minus"
            arti = "plus"
        }
        var sonuc: String = metin
        sonuc = sonuc.replacingOccurrences(
            of: #"(\d)\s*[-−]\s*(\d)"#, with: "$1 " + eksi + " $2", options: .regularExpression
        )
        sonuc = sonuc.replacingOccurrences(
            of: #"(\d)\s*\+\s*(\d)"#, with: "$1 " + arti + " $2", options: .regularExpression
        )
        sonuc = sonuc.replacingOccurrences(of: #"[«»“”"]"#, with: "", options: .regularExpression)
        sonuc = sonuc.replacingOccurrences(of: "‹", with: "")
        // RtlSupport.ltr / Metin.ltr yalıtım işaretleri (U+2066–U+2069) ve görünmez yön işaretleri.
        let silinecekler: Set<UInt32> = [0x2066, 0x2067, 0x2068, 0x2069, 0x200E, 0x200F]
        var skalerler: String.UnicodeScalarView = String.UnicodeScalarView()
        for skaler in sonuc.unicodeScalars where !silinecekler.contains(skaler.value) {
            skalerler.append(skaler)
        }
        return String(skalerler)
    }
}
