import FirebaseAuth
import FirebaseFirestore
import Foundation
import Shared

// Tek cihaz oturumunun sürekli kısmı, Aşama F (Android app/src/main/java/com/example/app/SessionDeviceManager.kt).
// Yalnızca Firebase kipinde, hesap bağlıyken çalışır (FirebaseOrtam.hesabaBaglandi / sahneDegisti).
//
//   baslat   startSessionHeartbeat:49-61   hemen sahiplenme (claimActiveSessionIfLoggedIn), sonra 60 sn'de bir
//                                          (HEARTBEAT_INTERVAL_MS) ve `users/{uid}` dinleyicisi
//   dinleyici attachActiveSessionListener:75-92  `activeDeviceId` boş değil ve bu cihaz değilse: durdur, çıkış,
//                                          "Bir kaç dakika sonra tekrar dene." ve giriş ekranı (`baskaCihazdaAcildi`)
//   durdur   stopSessionHeartbeat:63-68    (MainActivity.onPause; çıkışta da)
//   birak    releaseActiveSessionIfOwned:94-110  arka plana geçince: alan bu cihazınsa `activeDeviceId = null`
//                                          (SessionDeviceRules.releaseUpdate; MainActivity.onStop)
// Öne dönünce (MainActivity.onResume → requireLoggedInAndSingleDevice) karar FirebaseOrtam.sahneDegisti'de verilir.
//
// Sıra Android'deki gibi: sahiplenme yazımı dinleyiciden ÖNCE kuyruğa girer (tamamlanması beklenmez); Firestore yerel
// yazımı dinleyicinin ilk anlık görüntüsüne yansıttığı için ilk değer bu cihazın kimliğini taşır.
// Canlıya yazılanlar: `users/{uid}.activeDeviceId`, `activeSessionUpdatedAt` (Aşama B'den beri yazılan alanlar).
@MainActor
final class FirebaseTekCihazNobetcisi {
    /// Başka cihaz oturumu aldı (çıkış ve mesajı FirebaseOrtam yapar).
    var baskaCihazdaAcildi: (@MainActor () -> Void)? = nil

    private var uid: String? = nil
    private var cihaz: String = ""
    private var dinleyici: ListenerRegistration? = nil
    private var yoklama: Task<Void, Never>? = nil

    /// FirebaseOrtam.ortak kurulurken (ana aktör dışı) oluşturulur; durum yalnızca ana aktörde değişir.
    nonisolated init() {}

    var calisiyor: Bool {
        return dinleyici != nil
    }

    func baslat(uid yeni: String) {
        durdur()
        uid = yeni
        cihaz = GirisYerelDepo().cihazKimligi()
        sahiplen(yeni)
        dinleyiciyiBagla(yeni)
        let aralik: UInt64 = UInt64(SessionDeviceRules.shared.HEARTBEAT_INTERVAL_MS) * 1_000_000
        yoklama = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: aralik)
                if Task.isCancelled { return }
                guard let bu = self, let hesap = bu.uid else { return }
                bu.sahiplen(hesap)
            }
        }
        FirebaseVeri.yaz("tek cihaz yoklaması başladı (\(SessionDeviceRules.shared.HEARTBEAT_INTERVAL_MS / 1000) sn)")
    }

    func durdur() {
        let calisti: Bool = dinleyici != nil || yoklama != nil
        yoklama?.cancel()
        yoklama = nil
        dinleyici?.remove()
        dinleyici = nil
        if calisti {
            FirebaseVeri.yaz("tek cihaz yoklaması durdu")
        }
    }

    /// Arka plana geçiş: alan bu cihazdaysa bırakılır (Android releaseActiveSessionIfOwned). Hata yutulur.
    func birak() {
        guard let hesap = uid, Auth.auth().currentUser?.uid == hesap else { return }
        let bizim: String = cihaz
        let ref: DocumentReference = FirebaseTekCihazNobetcisi.belge(hesap)
        ref.getDocument { anlik, hata in
            guard hata == nil, let anlik = anlik else { return }
            let aktif: String? = anlik.get(SessionDeviceRules.shared.FIELD_ACTIVE_DEVICE_ID) as? String
            guard aktif == bizim else { return }
            let ham: [String: Any] = SessionDeviceRules.shared.releaseUpdate(nowMs: GirisYerelDepo.simdiMs())
            let alanlar: [String: Any] = FirebaseVeri.yazimIcin(ham, zamanAlanlari: FirebaseVeri.kullaniciZamanAlanlari)
            ref.updateData(alanlar) { hata in
                if let hata = hata {
                    FirebaseVeri.yaz("tek cihaz bırakma HATA \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
                } else {
                    FirebaseVeri.yaz("tek cihaz bırakıldı (arka plan)")
                }
            }
        }
    }

    /// Çıkışta: durur ve hesabı unutur (alan bırakılmaz; Android logout'ta da bırakılmıyor).
    func hesaptanAyril() {
        durdur()
        uid = nil
    }

    // MARK: İç

    /// Android claimActiveSessionIfLoggedIn: `update` beklenmeden kuyruğa girer.
    private func sahiplen(_ hesap: String) {
        guard Auth.auth().currentUser?.uid == hesap else { return }
        let ham: [String: Any] = SessionDeviceRules.shared.claimUpdate(deviceId: cihaz, nowMs: GirisYerelDepo.simdiMs())
        let alanlar: [String: Any] = FirebaseVeri.yazimIcin(ham, zamanAlanlari: FirebaseVeri.kullaniciZamanAlanlari)
        FirebaseTekCihazNobetcisi.belge(hesap).updateData(alanlar) { hata in
            if let hata = hata {
                FirebaseVeri.yaz("tek cihaz yoklama HATA \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            }
        }
    }

    private func dinleyiciyiBagla(_ hesap: String) {
        let bizim: String = cihaz
        dinleyici = FirebaseTekCihazNobetcisi.belge(hesap).addSnapshotListener { [weak self] anlik, hata in
            // Android: hata, anlık görüntü yok ya da belge yoksa hiçbir şey yapılmaz.
            guard hata == nil, let anlik = anlik, anlik.exists else { return }
            let aktif: String = (anlik.get(SessionDeviceRules.shared.FIELD_ACTIVE_DEVICE_ID) as? String) ?? ""
            guard !aktif.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, aktif != bizim else { return }
            Task { @MainActor in
                guard let bu = self, bu.uid == hesap, bu.dinleyici != nil else { return }
                FirebaseVeri.yaz("tek cihaz: oturum başka cihazda açıldı → çıkış")
                bu.durdur()
                bu.baskaCihazdaAcildi?()
            }
        }
    }

    private static func belge(_ hesap: String) -> DocumentReference {
        return Firestore.firestore().collection(SessionDeviceRules.shared.COLLECTION_USERS).document(hesap)
    }
}
