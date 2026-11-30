import Foundation
import Shared

// "Sobi ile analiz et" penceresinin dış bağımlılıkları: sesli okuma, doğru/yanlış sesleri, kural
// istatistikleri, örnek ödemesi ve ortak kodun metin çözücüsü. Hepsi protokol + sahte uygulama
// (GELISTIRME.md: ses, ağ, ödeme şimdilik protokol arkasında).
//
// Android kaynakları: SobiSpeaker.kt (TextToSpeech), MistakeReviewDialog.playSound
// (R.raw.correct_answer_sound 0.3, R.raw.incorrect_answer_sound), SobiRuleStats.kt,
// MistakeReviewDialog.payForExample (ServerSobi.startExample).

// MARK: - Metin çözücü

/// Ortak koddaki `SobiMetinCozucu`: Android `getString(R.string.x, args)` karşılığı. Anahtarlar
/// strings.xml adlarıdır; Metin.al ile `tr.lproj/Localizable.strings`'ten okunur.
final class SobiAnalizMetinCozucusu: NSObject, SobiMetinCozucu {
    func metin(anahtar: String, argumanlar: [Any]) -> String {
        var degerler: [CVarArg] = []
        for arguman in argumanlar {
            if let yazi = arguman as? String {
                degerler.append(yazi)
            } else if let sayi = arguman as? NSNumber {
                // Kotlin Int, Swift'e KotlinInt (NSNumber alt sınıfı) olarak gelir.
                degerler.append(sayi.intValue)
            } else {
                degerler.append(String(describing: arguman))
            }
        }
        let kalip: String = Metin.al(anahtar)
        return Metin.bicimle(kalip, degerler)
    }
}

// MARK: - Sesli okuma

/// Android SobiSpeaker: Sobi'nin mesajlarını sesli okur. `kullanilabilir` false ise (Android: ses motoru
/// hazır değil) aç/kapat düğmesi ve mesajların yanındaki 🔊 gizlenir. `otomatikOku` çocuğun tercihidir
/// (Android: "sobi" tercih dosyası, "auto_read", varsayılan açık).
protocol SobiAnalizSeslendirici: AnyObject {
    var kullanilabilir: Bool { get }
    var otomatikOku: Bool { get set }
    func oku(_ metin: String)
    func durdur()
    func kapat()
}

extension SobiAnalizSeslendirici {
    /// Android speakIfAuto: otomatik okuma açık VE uygulamanın sesi ("sound_enabled") açıksa okur.
    /// Ses kapalıyken 🔊 (`oku`) yine okur.
    func otomatikseOku(_ metin: String) {
        if otomatikOku && SesCalar.ortak.ayarAcikMi(SesCalar.sesAcikAnahtari) {
            oku(metin)
        }
    }
}

/// Sahte seslendirici: hiçbir şey okumaz ve kullanılamaz görünür (düğmeler gizli). Ekran galerisi ve otomatik
/// test açılışları bunu kullanır; gerçeği SobiSesliOkuma.swift (GercekSobiSeslendirici, AVSpeechSynthesizer).
final class SahteSobiAnalizSeslendirici: SobiAnalizSeslendirici {
    var otomatikOku: Bool = true

    var kullanilabilir: Bool {
        return false
    }

    func oku(_ metin: String) {}
    func durdur() {}
    func kapat() {}
}

// MARK: - Ses efektleri

/// Android playSound: doğru (correct_answer_sound, ses 0.3) ve yanlış (incorrect_answer_sound) sesleri;
/// ayarlarda ses kapalıysa ("AppPrefs" / "sound_enabled") çalmaz.
protocol SobiAnalizSesEfektleri: AnyObject {
    func dogruSesi()
    func yanlisSesi()
}

final class SahteSobiAnalizSesEfektleri: SobiAnalizSesEfektleri {
    func dogruSesi() {}
    func yanlisSesi() {}
}

/// Gerçek sesler: ortak çalıcı (Ortak/SesCalar.swift; "sound_enabled" kapalıysa ve galeri kipinde
/// çalmaz). Dosyalar: correct_answer_sound.wav, incorrect_answer_sound.mp3 (Sesler/Ogretici/).
/// Düzeyler MistakeReviewDialog.kt:576 (0.3) ve :594 (varsayılan 1.0).
final class GercekSobiAnalizSesEfektleri: SobiAnalizSesEfektleri {
    func dogruSesi() {
        SesCalar.ortak.cal(ad: "correct_answer_sound", sesDuzeyi: 0.3)
    }

    func yanlisSesi() {
        SesCalar.ortak.cal(ad: "incorrect_answer_sound", sesDuzeyi: 1.0)
    }
}

// MARK: - Kural istatistikleri

/// Android SobiRuleStats.recordMove: analiz ekranındaki her Kontrol Et, hamlenin kurallarına doğru ya da
/// yanlış yazılır (soru sayılmaz). Android'de cihazda "sobi_rule_stats" tercih dosyasına yazılır ve
/// 4 sn sonra `recordRuleTally` Cloud Function'ıyla gönderilir (sunucuda homeworkRuleStats/{uid}).
protocol SobiAnalizKuralDeposu: AnyObject {
    func hamleyiKaydet(_ hamle: StepExplainer.ColumnMove, dogru: Bool)
    /// Android SobiRuleStats.snapshot: Sobi sohbetine giden kural hafızası (yalnızca abaküslü kurallar).
    func anlik() -> [SobiRuleStatEntry]
}

/// Depo: ortak koddaki sayım kuralları (SobiRuleStatsStore) bellekte çalışır; uygulama kapanınca gider.
/// Sahte kipte sunucuya gönderilmez. Firebase kipinde (Aşama D) `gonderici` dolu: bekleyen sayım
/// `recordRuleTally` ile gider (FirebaseKuralSayaci; Android SobiRuleStats.scheduleFlush).
final class SahteSobiAnalizKuralDeposu: SobiAnalizKuralDeposu {
    /// Uygulama boyunca tek depo (analiz pencereleri arasında sayım birikir).
    static let ortak = SahteSobiAnalizKuralDeposu()

    let depo: SobiRuleStatsStore
    /// Firebase kipinde FirebaseOrtam.yazanlariBagla doldurur; sahte kipte ve galeride nil.
    var gonderici: ((SobiRuleStatsStore) -> Void)? = nil

    init() {
        depo = SobiRuleStatsStore(prefs: InMemoryKeyValueStore())
    }

    func hamleyiKaydet(_ hamle: StepExplainer.ColumnMove, dogru: Bool) {
        depo.recordMove(m: hamle, correct: dogru)
        sayimDegisti()
    }

    /// Depoya başka yoldan (Sobi testi oturumu) sayım yazıldı: gönderim zamanlanır.
    func sayimDegisti() {
        gonderici?(depo)
    }

    func anlik() -> [SobiRuleStatEntry] {
        return depo.snapshot(withMental: false)
    }
}

// MARK: - Örnek ödemesi

/// Android payForExample: oturum varsa yeni örnek 1 ücretsiz hak ya da 1 Sobi kredisi harcar (Cloud
/// Function `startSobiExample`); oturum yoksa ücretsiz. `tamam(false)`: ödeme başarısız, örnek açılmaz.
protocol SobiAnalizOrnekOdemesi: AnyObject {
    func ornekIcinOde(_ tamam: @escaping (Bool) -> Void)
}

/// Sahte ödeme: her zaman başarılı (Android'de oturumsuz kullanıcının durumu).
final class SahteSobiAnalizOrnekOdemesi: SobiAnalizOrnekOdemesi {
    func ornekIcinOde(_ tamam: @escaping (Bool) -> Void) {
        tamam(true)
    }
}

// MARK: - Toplu

struct SobiAnalizHizmetleri {
    let seslendirici: SobiAnalizSeslendirici
    let sesler: SobiAnalizSesEfektleri
    let kurallar: SobiAnalizKuralDeposu
    let odeme: SobiAnalizOrnekOdemesi
    /// Yapay zekâ sohbeti (Android ServerSobi.send). nil: yazma satırı ve öneri balonları hiç yok (galeri).
    var sohbet: SobiSohbetServisi? = nil
    /// Oturum açık mı (Android loggedIn). false ise yazma satırı yerine "hesap açınca yazabilirsin" notu.
    var girisVar: Bool = false

    static func sahte() -> SobiAnalizHizmetleri {
        return SobiAnalizHizmetleri(
            seslendirici: SahteSobiAnalizSeslendirici(),
            sesler: SahteSobiAnalizSesEfektleri(),
            kurallar: SahteSobiAnalizKuralDeposu.ortak,
            odeme: SahteSobiAnalizOrnekOdemesi()
        )
    }

    /// Uygulamanın gerçek akışı: sesler ve sesli okuma gerçek (galeri/test açılışında okuma sahte). Firebase
    /// kipinde (Aşama D) örnek ödemesi `startSobiExample`, kural sayımı `recordRuleTally` ile sunucuya (depo aynı);
    /// sahte kipte ikisi bellekte.
    static func gercek() -> SobiAnalizHizmetleri {
        let odeme: SobiAnalizOrnekOdemesi = UygulamaOrtami.secili == .firebase
            ? FirebaseSobiOrnekOdemesi()
            : SahteSobiAnalizOrnekOdemesi()
        return SobiAnalizHizmetleri(
            seslendirici: SobiAnalizHizmetleri.gercekSeslendirici(),
            sesler: GercekSobiAnalizSesEfektleri(),
            kurallar: SahteSobiAnalizKuralDeposu.ortak,
            odeme: odeme
        )
    }

    /// Sesli okuma: gerçek (AVSpeechSynthesizer); ekran galerisi ve otomatik test açılışında sahte (ses yok,
    /// düğmeler gizli). Sahte ve Firebase ortamında ikisinde de gerçek (sunucuya bağlı değil).
    static func gercekSeslendirici() -> SobiAnalizSeslendirici {
        if GercekSobiSeslendirici.kapaliNedeni != nil {
            return SahteSobiAnalizSeslendirici()
        }
        return GercekSobiSeslendirici()
    }
}
