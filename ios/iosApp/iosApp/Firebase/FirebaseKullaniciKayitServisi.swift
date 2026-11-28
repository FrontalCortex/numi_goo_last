import FirebaseFirestore
import Foundation
import Shared

// `KullaniciKayitServisi`'nin Firestore uygulaması (ios/docs/FIREBASE_BAGLANTI_PLANI.md, 3.1 ve Aşama B).
// Sözleşme ve alan listesi: Giris/KullaniciKayitServisi.swift. Alanları ortak kod üretir
// (AuthRules.*UserData, UserWalletFirestore.registrationWalletFields, SessionDeviceRules.claimUpdate);
// burada yalnızca okunur/yazılır.
//
// Android karşılıkları (app/src/main/java/com/example/app/):
//   belgeOku                       → `users/{uid}`.get()                (auth/AuthManager.kt, SessionDeviceManager.kt:123-128)
//   kullaniciKimligiKullaniliyorMu → whereEqualTo("userId", …).limit(1) (auth/AuthManager.kt:243-248)
//   belgeOlustur                   → `users/{uid}`.set(userData)        (auth/AuthManager.kt:847-848, registerStudent)
//   alanlariGuncelle               → `users/{uid}`.update(...)          (SessionDeviceManager.kt:39-46)
// Zaman alanları (`createdAt`, `activeSessionUpdatedAt`) ms'den `Timestamp`'e çevrilir; Android bunları
// `Timestamp.now()` olarak yazar.
//
// Kurallar (firestore.rules `match /users/{userId}`): okuma yalnızca kendisi ya da onaylı öğretmen;
// oluşturma `uid == userId`, `role` STUDENT|TEACHER, `keys == 1`, `currency == 0`, sunucu alanları yasak;
// güncellemede `serverOnlyFields` ve `userId, uid, email, createdAt, role` değiştirilemez.
// `userId ==` sorgusu öğrenci için kurallara takılır (başkasının belgesini okuyamaz); Android'de de
// öyle: hata dalında zaman damgalı yedek kimlik kullanılır (AuthManager.kt:256-269).
@MainActor
final class FirebaseKullaniciKayitServisi: KullaniciKayitServisi {
    nonisolated init() {}

    /// Firestore örneği yalnızca çağrı anında alınır (`FirebaseApp.configure` sonrası).
    private var kullanicilar: CollectionReference {
        return Firestore.firestore().collection(AuthRules.shared.COLLECTION_USERS)
    }

    func belgeOku(uid: String) async throws -> [String: Any]? {
        let belge: DocumentSnapshot = try await kullanicilar.document(uid).getDocument()
        guard belge.exists, let veri = belge.data() else {
            return nil
        }
        return FirebaseVeri.duzlestir(veri)
    }

    func kullaniciKimligiKullaniliyorMu(_ kullaniciKimligi: String) async throws -> Bool {
        let sonuc: QuerySnapshot = try await kullanicilar
            .whereField(AuthRules.shared.FIELD_USER_ID, isEqualTo: kullaniciKimligi)
            .limit(to: 1)
            .getDocuments()
        return !sonuc.isEmpty
    }

    func belgeOlustur(uid: String, alanlar: [String: Any]) async throws {
        let yazilacak: [String: Any] = FirebaseVeri.yazimIcin(alanlar, zamanAlanlari: FirebaseVeri.kullaniciZamanAlanlari)
        try await kullanicilar.document(uid).setData(yazilacak)
    }

    func alanlariGuncelle(uid: String, alanlar: [String: Any]) async throws {
        let yazilacak: [String: Any] = FirebaseVeri.yazimIcin(alanlar, zamanAlanlari: FirebaseVeri.kullaniciZamanAlanlari)
        try await kullanicilar.document(uid).updateData(yazilacak)
    }
}
