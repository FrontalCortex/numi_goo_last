import FirebaseFirestore
import Foundation
import Shared

// Firebase servislerinin ortak yardımcıları (ios/docs/FIREBASE_BAGLANTI_PLANI.md, Aşama B).
//
// İki yönde dönüşüm:
//   Firestore → uygulama: `Timestamp` alanları epoch ms (Int64) olur (KullaniciKayitServisi sözleşmesi;
//     ortak kod zaman alanlarını `Number` olarak okur). Diğer değerler olduğu gibi kalır.
//   Ortak kod → Firestore: Kotlin kutuları (KotlinBoolean / KotlinInt / KotlinLong) Swift'in kendi
//     türlerine çevrilir. Böylece `false` Firestore'a kesinlikle boolean olarak gider (Android
//     `doc.getBoolean("verified")` sayı görürse hata verir). Zaman alanları ms'den `Timestamp`'e
//     çevrilir (Android `Timestamp.now()` yazar).
//
// Günlük kuralı: e-posta, şifre ve kullanıcı verisi DEĞERİ yazılmaz; yalnızca alan adları, sayılar
// (belge/alan adedi), süreler ve hata kodları. uid'nin yalnızca ilk 6 karakteri.
enum FirebaseVeri {
    // MARK: Firestore → uygulama

    /// Belge verisi: Timestamp → epoch ms (iç içe sözlük ve dizilerde de).
    static func duzlestir(_ veri: [String: Any]) -> [String: Any] {
        var sonuc: [String: Any] = [:]
        for (anahtar, deger) in veri {
            sonuc[anahtar] = duzDeger(deger)
        }
        return sonuc
    }

    private static func duzDeger(_ deger: Any) -> Any {
        if let zaman = deger as? Timestamp {
            let ms: Int64 = Int64(zaman.dateValue().timeIntervalSince1970 * 1000.0)
            return NSNumber(value: ms)
        }
        if let sozluk = deger as? [String: Any] {
            return duzlestir(sozluk)
        }
        if let dizi = deger as? [Any] {
            return dizi.map { (oge: Any) -> Any in duzDeger(oge) }
        }
        return deger
    }

    // MARK: Ortak kod → Firestore

    /// Yazılacak alanlar: Kotlin kutuları Swift türlerine, `zamanAlanlari` içindeki ms değerleri
    /// `Timestamp`'e çevrilir. `NSNull` olduğu gibi kalır (Firestore alanı null yapar).
    static func yazimIcin(_ alanlar: [String: Any], zamanAlanlari: Set<String>) -> [String: Any] {
        var sonuc: [String: Any] = [:]
        for (anahtar, deger) in alanlar {
            if zamanAlanlari.contains(anahtar), let ms = msDegeri(deger) {
                let tarih: Date = Date(timeIntervalSince1970: Double(ms) / 1000.0)
                sonuc[anahtar] = Timestamp(date: tarih)
            } else {
                sonuc[anahtar] = yerelDeger(deger)
            }
        }
        return sonuc
    }

    /// Kullanıcı belgesinin zaman alanları (Android'de `Timestamp`).
    static var kullaniciZamanAlanlari: Set<String> {
        return [
            AuthRules.shared.FIELD_CREATED_AT,
            SessionDeviceRules.shared.FIELD_ACTIVE_SESSION_UPDATED_AT
        ]
    }

    private static func msDegeri(_ deger: Any) -> Int64? {
        if let uzun = deger as? KotlinLong {
            return uzun.int64Value
        }
        if let sayi = deger as? NSNumber {
            return sayi.int64Value
        }
        return nil
    }

    private static func yerelDeger(_ deger: Any) -> Any {
        if let mantik = deger as? KotlinBoolean {
            return mantik.boolValue
        }
        if let tam = deger as? KotlinInt {
            return Int(tam.int32Value)
        }
        if let uzun = deger as? KotlinLong {
            return uzun.int64Value
        }
        if let metin = deger as? String {
            return metin
        }
        if let sozluk = deger as? [String: Any] {
            var sonuc: [String: Any] = [:]
            for (anahtar, ic) in sozluk {
                sonuc[anahtar] = yerelDeger(ic)
            }
            return sonuc
        }
        if let dizi = deger as? [Any] {
            return dizi.map { (oge: Any) -> Any in yerelDeger(oge) }
        }
        return deger
    }

    // MARK: Okuma yardımcıları

    static func tamSayi(_ deger: Any?) -> Int? {
        return (deger as? NSNumber)?.intValue
    }

    static func uzunSayi(_ deger: Any?) -> Int64? {
        return (deger as? NSNumber)?.int64Value
    }

    // MARK: Günlük

    /// "[sorobit] firebase …" satırı (YonetimGunlugu).
    static func yaz(_ mesaj: String) {
        YonetimGunlugu.yaz("firebase \(mesaj)")
    }

    static func ms(_ baslangic: Date) -> Int {
        return Int(Date().timeIntervalSince(baslangic) * 1000)
    }

    /// uid'nin ilk 6 karakteri.
    static func kisaUid(_ uid: String) -> String {
        return String(uid.prefix(6)) + "…"
    }

    /// Alan adları (sıralı, virgüllü). Değer yazılmaz.
    static func alanAdlari(_ veri: [String: Any]?) -> String {
        let adlar: [String] = (veri ?? [:]).keys.sorted()
        return "\(adlar.count) alan: [\(adlar.joined(separator: ", "))]"
    }

    /// Hata alanı + kodu (+ bilinen adı). `ayrinti` yalnızca Firestore/Functions için açılır:
    /// Auth hata metinleri yazılmaz (kimlik bilgisi içermesin diye).
    static func hataKodu(_ hata: Error, ayrinti: Bool) -> String {
        let ns: NSError = hata as NSError
        var metin: String = "\(ns.domain) \(ns.code)"
        if let ad = bilinenAd(ns) {
            metin += " (\(ad))"
        }
        if ayrinti && ns.domain != "FIRAuthErrorDomain" {
            let aciklama: String = String(ns.localizedDescription.prefix(160))
            metin += ": \(aciklama)"
        }
        return metin
    }

    private static func bilinenAd(_ ns: NSError) -> String? {
        if ns.domain == "FIRAuthErrorDomain" {
            switch ns.code {
            case 17995: return "keychainError"
            case 17009: return "wrongPassword"
            case 17004: return "invalidCredential"
            case 17011: return "userNotFound"
            case 17008: return "invalidEmail"
            case 17020: return "networkError"
            case 17010: return "tooManyRequests"
            case 17005: return "userDisabled"
            case 17999: return "internalError"
            default: return nil
            }
        }
        if ns.domain == "com.firebase.functions" {
            switch ns.code {
            case 16: return "unauthenticated"
            case 5: return "not-found"
            case 7: return "permission-denied"
            case 8: return "resource-exhausted"
            case 9: return "failed-precondition"
            case 3: return "invalid-argument"
            case 13: return "internal"
            case 14: return "unavailable"
            case 4: return "deadline-exceeded"
            default: return nil
            }
        }
        if ns.domain == "FIRFirestoreErrorDomain" {
            switch ns.code {
            case 5: return "not-found"
            case 7: return "permission-denied"
            case 14: return "unavailable"
            case 16: return "unauthenticated"
            default: return nil
            }
        }
        return nil
    }
}
