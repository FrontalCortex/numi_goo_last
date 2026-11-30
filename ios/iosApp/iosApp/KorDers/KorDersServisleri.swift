import Foundation

// Kör ders ekranının dış dünyaya dokunan işleri. Firebase, enerji ve ses henüz bağlı değil;
// hepsi protokol arkasında, sahte uygulamalarıyla.

/// İlerleme ve kupa kayıtları.
protocol KorDersKayitServisi {
    /// Kupa modunda cevap (ya da bırakma) sonrası kupa değişimi.
    /// Android: GlobalValues.pending…CupDelta alanına yazılır (alan adı = `hedef`), ardından
    /// BadgePrecalcHelper.executeCupDeltaUpdateAsync(lessonItem) Firestore'a işler
    /// (ilgili *CupRepository koleksiyonu; iyimser arayüz güncellemesi).
    func kupaDeltasiniIsle(hedef: String, delta: Int)

    /// Günlük soru sonucu.
    /// Android: oturum periyodu hâlâ geçerliyse (DailyQuestionPeriod.currentPeriodKey() ile aynıysa)
    /// DailyQuestionRepository.recordQuestionResult; doğruysa incrementSolvedCount +
    /// DailyQuestionBrokenHeartStore.clearBrokenHold116, yanlışsa markPendingDiamondContinue +
    /// requestPlayOnNextBind. Periyot geçersizse hiçbir şey yazılmaz. Her durumda `tamam` çağrılır
    /// ve ekran kapanır.
    func gunlukSoruSonucunuKaydet(
        donemAnahtari: String, yuva: Int, basarili: Bool, tamam: @escaping () -> Void
    )

    /// Ekranda geçirilen süre. Android: MissionsProgressStore.recordLearningDurationMs.
    func ogrenmeSuresiniKaydet(milisaniye: Int)

    /// Android: LessonSuccessRateRepository.recordQuestionEntry(partId, mapIndex, currentStep) — ekrana
    /// girişte; yalnızca ders ve sandık adımları için (günlük soru ve kupa modu hariç).
    func soruGirisiniKaydet(partId: Int, dersIndeksi: Int)

    /// Android: onDestroyView → LessonSuccessRateRepository.recordAbandonWithoutAnswer — hiç cevap
    /// verilmeden çıkıldı.
    func cevapsizTerkiKaydet(partId: Int, dersIndeksi: Int)
}

/// Enerji. Android: MainActivity.getEnergyManager().useEnergy(n).
protocol KorDersEnerjiServisi {
    func enerjiHarca(_ miktar: Int)
}

/// Ses. Android: MediaPlayer.create(res/raw/<ad>); "AppPrefs"/"sound_enabled" kapalıysa çalınmaz.
protocol KorDersSesServisi {
    func cal(ad: String, sesDuzeyi: Float)
}

struct SahteKorDersKayitServisi: KorDersKayitServisi {
    func kupaDeltasiniIsle(hedef: String, delta: Int) {}

    func gunlukSoruSonucunuKaydet(
        donemAnahtari: String, yuva: Int, basarili: Bool, tamam: @escaping () -> Void
    ) {
        tamam()
    }

    func ogrenmeSuresiniKaydet(milisaniye: Int) {}
}

struct SahteKorDersEnerjiServisi: KorDersEnerjiServisi {
    func enerjiHarca(_ miktar: Int) {}
}

struct SahteKorDersSesServisi: KorDersSesServisi {
    func cal(ad: String, sesDuzeyi: Float) {}
}

extension KorDersKayitServisi {
    // Firestore'a yazılmaz; yalnızca ölçüm olayı (Android LessonSuccessRateRepository: part 1–8, oturum açık).
    func soruGirisiniKaydet(partId: Int, dersIndeksi: Int) {
        UygulamaOlcumu.dersSoruGirisi(partId: partId, sira: dersIndeksi)
    }

    func cevapsizTerkiKaydet(partId: Int, dersIndeksi: Int) {
        UygulamaOlcumu.dersCevapsizTerk(partId: partId, sira: dersIndeksi)
    }
}
