# Sorobit iOS

Bu klasör, Android uygulamasından **tamamen bağımsız** bir Gradle projesidir. Kök `settings.gradle.kts` bu klasörü içermez; Android derlemesi buradan etkilenmez ve Android `ios/shared` modülüne bağlanmaz. Buradaki Kotlin kodu, `app/` içindeki mantığın **kopyasıdır**: Android'de bir kural değişirse aynı değişiklik burada elle yapılmalıdır.

> **27.11.2026:** ortak kod (`shared/`) güncel Android'e (`claude/soban-gamified-education-prb70m`, versionCode 26) eşitlendi ve Swift ekranları buna göre iki turda yeniden yazıldı. Eski (Eylül) Android ile yeni Android arasındaki farkların dökümü: `docs/ANDROID_FARK_ENVANTERI.md`; eşitleme sırasında Swift'te kırılan çağrılar: `docs/SWIFT_KIRILMA_LISTESI.md`.

```
ios/
  shared/   Kotlin Multiplatform; Android mantığının kopyası (Aşama 1)
  iosApp/   SwiftUI ekranları (Aşama 2 — sürüyor; kurallar: iosApp/GELISTIRME.md)
  docs/     Shared.h (ortak kodun Swift'e görünen adları, 14. Codemagic derlemesinden) ve Android fark belgeleri
  tools/    Android kaynağından katalog/altın veri üreten betikler
```

## Durum (28.11.2026)

### Ortak kod (`shared/`)

- Yaklaşık 155 Kotlin dosyası `commonMain` içinde, testlerle birlikte `shared/src` altında yaklaşık 227 (toplam yaklaşık 73 bin satır; bunun yaklaşık 16,3 bin satırı üretilmiş öğretici içeriği, `ogretici/icerik/`). Paketler: `abakus`, `baglanti`, `ders`, `dersadim`, `kupa`, `matematik`, `model`, `ogretici`, `oyun`, `profil`, `seri`, `sobianaliz`.
- **JVM'de 1104 test, Kotlin/Native (mingwX64) 1098 test, ikisinde de 0 hata** (sayılar `shared/build/test-results/<hedef>/*.xml` dosyalarından toplandı; son tam çalıştırma 28.11.2026, kural/rehber/mağaza ortak koda taşınıp İngilizce eklendikten sonra). JVM'deki 6 fazlalık yalnızca JVM'de koşan testlerden (`java.util.Random` karşılaştırması, avatar paketi dosyası vb.) gelir.
- `commonMain` içinde `java.*`, `android.*`, Firebase, Gson yok. Bağımlılıklar: Kotlin stdlib, kotlinx-datetime 0.6.1, kotlin-test.
- **iOS hedefleri bu bilgisayarda derlenemez** (Windows). Ortak kod gerçek iOS hedefinde Codemagic'te derlendi ve simülatör testleri geçti (26.11.2026, eşitlemeden önceki kodla); eşitlenmiş kod için iOS hedefli test çalıştırması yapılmadı, yalnızca uygulamanın derlemesi (aşağıda) ortak kodu iOS framework'ü olarak kullandı.

### Uygulama (`iosApp/`)

- Yaklaşık 196 Swift dosyası (başka oturumlar dosya eklemeye devam ediyor), ekran başına bir klasör (`Abakus/`, `Giris/`, `Gorevler/`, `GunlukSoru/`, `Harita/`, `Kabuk/`, `KorDers/`, `Kupa/`, `Kurallar/`, `Magaza/`, `Maskot/`, `Ogretici/`, `Ortak/`, `Ozellestirme/`, `Plan/`, `Profil/`, `Rehber/`, `Sandik/`, `Seri/`, `SobiAnaliz/`, `Sonuc/`, `Tema/`, `Yonetim/`). `Yonetim/` ekranları birbirine bağlar.
- Kaynaklar (güncel Android'den): metinler 3609 anahtar (yalnızca `tr.lproj`; araç en/id/ar da üretebilir), yaklaşık 270 görsel, 92 renk, uygulama simgesi (`design/sobi_ikon_kaynak.png`'den 1024), 43 Lottie dosyası, ses: `Sesler/Ogretici/` 854 dosya + `Sesler/Efektler/` 10 dosya.
- **Derleme durumu:** 29. derleme (commit `344fb8e`, 29.11.2026; güncel durum için baştaki tarihli satırlara bak, bu satır eski): **0 hata ile derlendi**; açılış günlüğü sağlıklı; Sobi sohbeti, öğretici eklemeleri (Sobi düğmesi/dürtmeler, "Ne zorladı?", öğretici sonu anketi, Sobi analiz penceresinin öğretici kipi), Endonezce ve Arapça (sağdan sola, aynalanan oklar) görüntüde doğrulandı. Öğretici sonu anketi 23–28. derlemelerde boş görünüyordu: anket iç ZStack'e koşullu eklenince 0x0 öneri alıp ekranın sol üst köşesini merkez alıyordu; 29. derlemede kökün üst katmanına (`overlay` + `position`) alınınca düzeldi (kök neden bulunamadı). 29. derlemeden sonra anketteki yazı kutusunun yüksekliği sınırlandı (sonraki derlemelerde derlendi, galeride düzgün). 22. derleme `newChat` → `doNewChat`, 20. derleme Swift'e yazılmış Kotlin `?:` yüzünden başarısız olmuştu. Doğrulanan yalnızca derleme, durağan görüntü ve açılış günlüğüdür: akışlar tıklanarak denenmedi, sesler dinlenmedi.
- **Son doğrulanan derleme (30.11.2026 00:00, yeni hesap, tam derleme, commit `d919e31`, 27 dk 58 sn, 0 hata):** aşağıdaki iki "derlenmemiş" satırın tamamı bu derlemede derlendi ve simülatörde görüldü. Açılış ekranı koyu (3. saniye karesi koyu zemin). Profil "En uzun seri: 2 gün". Arapça deneme düğmesi "جرّب مجانًا · عدد الأسابيع: 1" (iki karede de düzgün; beyaz kare tekrarlanmadı). Lider tablosu: argümansız açılışta "açık", test hesabı açılışlarında "kapalı" (gönderim hiç denenmedi). Analytics: bütün açılışlarda "toplama KAPALI" (DEBUG); paket `FirebaseAnalyticsCore` ile `import FirebaseAnalytics` derlendi; GA4'e olay gittiği görülmedi. Sürüm kilidi: `ios_min_build 0, derleme 1, zorunlu hayır, kaynak default`; ilk açılışta Remote Config getirmesi 84 sn sürdü (simülatör), açılış beklemeden varsayılanla ilerledi. Süre sayacı: senaryosuz test hesabı açılışında `totalTimeSpent +285 sn` yazdı; 25 sn'lik açılışa göre fazla, çünkü sayaç önceki açılış `simctl terminate` ile öndeyken öldürülünce "çökme kurtarması" aradaki boş süreyi de ekliyor (ortak koddaki Android kuralı: son başlangıçtan bu yana 1 saatten azsa eklenir). Gerçek kullanımda uygulama arka plana geçerken sayaç durduğu için bu yalnızca öndeyken çökme/zorla kapatmada olur; Android'de de aynı. `-testSenaryo` açılışlarında sayaç kurulmadı. Firebase günlükleri hatasız (yaz2'deki 6 "HATA" sunucunun beklenen koşul retleri). Galeri 138 kare, önceki derlemeyle boyut farkı yalnızca animasyon karelerinde.
- **Derlendi (30.11.2026, `d919e31`): önceki "derlenmemiş, bir sonraki toplu derlemeyi bekleyen" değişiklikler (29.11.2026 gece):** (1) Profilde "En uzun seri" artık Android gibi belgedeki `longestStreak` alanından (`Profil/ProfilSayfaModeli.swift`; önceden kendi profilinde seri servisinden okunuyordu ve Firebase kipinde 0 çıkıyordu). "0 dakika" hata değil: iOS `totalTimeSpent` alanını okuyor, test hesabında bu alan yok (Android de 0 gösterirdi); iOS'ta süre sayacı (TimeTracker) hâlâ yok. (2) Açılış ekranı koyu zeminli: `project.yml` `UILaunchScreen.UIColorName: background_color`, `INFOPLIST_KEY_UILaunchScreen_Generation` kaldırıldı (gerçek kullanıcı da her açılışta beyaz ekran görüyordu). Denetim: derleme günlüğünde PlistBuddy satırı `background_color` yazmalı. Açılış ekranında durum çubuğu yazısı koyu kalabilir (ayar eklenmedi). (3) Beyaz galeri karesinin kök nedeni kodda bulunamadı (açılış yolunda ağır iş yok; büyük olasılıkla CI simülatörünün yavaş açılışı); betikte `cek` işlevi 95 KB'tan küçük kareyi 6 sn sonra yeniden çekiyor. Arapça deneme düğmesi metni hâlâ ekranda görülmedi.
- **Derlendi (30.11.2026, `d919e31`): önceki "derlenmemiş, aynı toplu derlemeyi bekleyen" Aşama E işleri (29.11.2026 gece, kullanıcı kararlarıyla):** (4) **Kullanım süresi sayacı** (`Firebase/FirebaseSureSayaci.swift`, ortak `oyun/TimeTracker.kt`; Android `TimeTracker.kt` birebir): kabuk açık ve uygulama öndeyken sayar, öne gelmeyi bırakınca `users/{uid}` belgesine tek `update` (`totalTimeSpent` artış, `dailyTimeSpent.<yyyyMMdd>` artış, 14 gün öncesi silinir); `-testSenaryo` açılışlarında hiç sayılmaz; ortak testler 1185/0. (5) **Lider tablosuna skor gönderimi açık** (`FirebaseAyar.liderTablosuGonder`): Release'de hep; DEBUG'da `-testEposta` ya da `-testSenaryo` varsa kapalı (test hesabı canlı sıralamaya girmez; gönderim otomatik denenmedi). Risk: DEBUG derlemesinde kalıcı test oturumuyla argümansız açılıp elle ders bitirilirse skor gider. (6) **Analytics** (`Firebase/FirebaseOlcum.swift`, SPM `FirebaseAnalyticsCore` = reklam kimliği olmadan): Release'de toplama açık; DEBUG'da yalnızca `-olcumAcik` ile (test argümanı varsa yine kapalı); Info.plist varsayılanı kapalı, otomatik ekran izleme ve reklam izinleri kapalı. Bağlı olaylar yalnızca öğretici ve öğretici anketi (7 olay, Android adları/parametreleriyle); Android'in diğer ~70 olayı iOS'ta yok. Kullanıcı özellikleri: build_type, user_role, tester, age_group. GA4'e ulaştığı hiç görülmedi (DebugView: `-olcumAcik -FIRDebugEnabled`). (7) **Sürüm kilidi** (`Firebase/FirebaseSurumServisi.swift`, SPM `FirebaseRemoteConfig`): yalnızca `ios_min_build` okunur (`min_version_code` asla), varsayılan 0, kilit yalnızca `ios_min_build > CFBundleVersion` ise; getirme hatasında Android gibi son etkin değer geçerli. Konsolda anahtar henüz YOK (olmasa da kilit olmaz). Eksikler: kilit ekranının "Güncelle" düğmesi App Store kimliği olmadığı için boş; öne dönüşte yeniden denetim yok.
- **Test hesabına ilerlemiş veri kopyalandı (29.11.2026 akşamı, kullanıcı onayıyla):** bir yönetici betiğiyle (depoda değil) ilerlemiş bir hesabın oyun verisi test hesabına yazıldı: users belgesinde 6 alan (avatarConfig, currency, keys, longestStreak, sorobanLevel, skip_step_tutorial_shown) + 261 belge (lessonProgress 169, lessonMilestones 7, lessonSuccessRateState 68, streak, badgeProgress, missionProgress, dailyQuestion, abacusCustomization, haveBead 3, cupHistory 7, cupPathRewards, cupWayProgress). Kimlik, oturum, plan, Sobi kredisi, takip ve sunucu koruma alanları kopyalanmadı; test hesabının önceki hali `~/.config/numigo/ios-test-hesabi-yedek-2026-11-29.json` içinde. **Hızlı derleme 6 (`acd02ac`, 16 dk 39 sn) bu veriyle:** harita 9 kısmı ve 169 ilerleme belgesini okudu, profil avatarı ve %28 ilerlemeyi gösterdi, kupa/rozet/seri/günlük soru belgeleri okundu. yaz2: avatar değiştir + geri al **çalıştı**, rozet sayacı **çalıştı**, günlük soru yüklendi (belge kopyadan geldiği için oluşturma dalı yine denenmedi), seri dondurma `already-exists` (dondurma, günlükleri kaybolan önceki iki derlemeden birinde alınmış: altın 19973 → 15973, yani `buyStreakFreeze` başarı dalı dolaylı kanıtla çalıştı), seri ödülleri koşul yok (`failed-precondition`), anahtarla can hesap Pro olduğu için atlandı. **Bakılacaklar:** (1) profil "En uzun seri: 0 gün" ve "0 dakika" gösterdi (kopyalanan `longestStreak` 2); kaynağı incelenmedi. (2) `-ekran plan-secim -dil ar` karesi 6. saniyede bembeyaz (daha önce `profil@en`'de görülenle aynı belirti: galeri açılışında ilk kare geç geliyor); Arapça deneme düğmesi metni bu yüzden hâlâ ekranda görülmedi. **Derleme altyapısı:** 4. derleme elle iptal edildi, 5. derleme 30 dk sınırına takıldı (simülatörün ilk açılışı o makinede 18,5 dk); ikisinde de çıktı yok. Betikte artık her simülatör komutu bekçili (`bk`), saatli `iz` satırları var, takılmada `build/takilma-*.txt` alınır, hızlı akış sınırı 45 dk. Codemagic'in adım günlüğü sayfası canlı güncellenmiyor; "takıldı" demeden önce sayfayı yeniden yükle.
- **Son doğrulanan derleme (29.11.2026, yeni hesap, tam derleme, commit `7a49008`, 28 dk 9 sn, 0 hata):** (1) Arapçada boşluklu "a / b" dizileri soldan sağa yalıtılıyor (`Metin.kesirleriYalit`, `Metin.bicimle` çıktısına otomatik; yalnızca Arapçada): `sobi-analiz@ar` başlığı artık "1 / 4". (2) `plan-pro` başlığı kesilmiyor (`Plan/PlanKarsilastirmaEkrani.swift`, eski hataydı). (3) `profil@en` bu derlemede düzgün; önceki bembeyaz kare tekrarlanmadı, kök neden bulunamadı (profil kodu değişmemişti; büyük olasılıkla simülatörde geç açılış). Teşhis günlükleri (`uygulama init bitti`, `galeri gorundu`, `profil ekrani kuruldu`, `profil sayfasi gorundu`) ve betikteki `profil@en.log` / `profil-2@en.png` yerinde bırakıldı. (4) Bakılıp dokunulmayanlar: `kural-paneli-carpim` (Android'deki gibi kaydırılan liste, hata değil), Sobi sayacı (arayüzden gönderimde `sobiChat` yanıtıyla güncelleniyor, `SobiSohbetModeli.sonucGeldi`), Arapça deneme düğmesi "الأسابيع: 1" (yön hatası değil, Android `values-ar` çevirisi tuhaf; kaynak Android'de). (5) Bu derlemede `firebase-sobi.log` yalnızca 4 satır: uygulama süreci simülatörde ~20 sn geç başladı, günlük giriş bitmeden alındı (CI zamanlaması; sobiOku önceki derlemelerde doğrulanmıştı, bu derlemede doğrulanmadı). Diğer Firebase günlükleri hatasız; yaz2 sonuçları öncekiyle aynı.
- **29.11.2026 akşamı, yeni Codemagic hesabı 3. derleme (`4c89875`, hızlı) ve tam derleme (`e20c813`, `ios-app-build`, 26 dk 45 sn, 0 hata):** (1) Argümansız açılışın günlüğü geldi: `firebase yapılandırıldı (numigo-new)`, oturumsuz → `GUEST_MAIN` → öğretici; varsayılan Firebase günlükten doğrulandı (önceki boş günlük simülatörün yavaş ilk açılışındandı; `ilk-acilis-akis.log` ile `ilk-acilis.log` aynı 11 satırı verdi). (2) **Sobi'ye tek mesaj** (kullanıcı onayıyla, bir kez; açılış betikten çıkarıldı): `sobiChat` genel kip, model cevabı 8,9 sn, günlük hak 20 → 19, sohbet kaydı oluştu. Not: mesaj arayüz dışından gittiği için Sobi ekranındaki sayaç o açılışta 20 göstermeye devam etti; arayüzden gönderimde sayaç denenmedi. (3) **`-testSenaryo yaz2`** (C2 yazan yollar, test hesabı): rozet varsayılanları (10 alan, merge) ve rozet sayacı (`badgeProgress/state`) **yazıldı**; `buyStreakFreeze` ve iki `claimStreakReward` çağrısı sunucuya ulaştı ve beklendiği gibi `failed-precondition` ile reddedildi (yetersiz altın / seri / meydan okuma yok), yani başarı dalları denenmedi; **çalışmayanlar:** günlük soru oluşturma (test hesabının ilerlemesiyle soru havuzu boş çıktı, yazım yapılmadı), anahtarla can (hesap Pro, sonsuz can), avatar (hesapta avatar yok, geri alınamayacağı için atlandı). yaz2'nin bilerek dışında kalanlar: günlük soru cevabı (küresel başarı oranı belgesine yazar), ad değiştirme, takip, özelleştirme satın alma, hesap silme. (4) **Öğretici sonu anketi gerçek servise bağlandı** (`Firebase/FirebaseOgreticiAnketServisi.swift`; `questionPanelTutorial/{part}/{ders}/question3/text/{uid}` ← `set {uid, text, choice}`, Android `TutorialQuestionPanelFragment.kt:143-162`): derlendi, hiçbir otomatik açılışta çağrılmaz, canlıya yazımı denenmedi. Anket ekranı galeride düzgün (metin kutusu yükseklik sınırı dahil). Galeri (137 kare, dört dil) alt ajanla tarandı: `profil@en` bu derlemede bembeyaz çıktı (tr/id/ar profil düzgün; tek seferlik çekim hatası mı gerçek hata mı belli değil, sonraki derlemede bakılacak); bakılacak diğer adaylar: `plan-pro` başlığı üç noktayla kesiliyor, `kural-paneli-carpim` listesinin altı abaküsün arkasında kalıyor, Arapçada "1/4" gibi sayı sıraları ters görünüyor olabilir.
- **Varsayılan ortam Firebase (29.11.2026, Aşama E'nin yalnızca bu maddesi; yeni hesap 2. derleme, commit `548ee18`, 0 hata):** Derlemede görülen: `-ortam sahte -oturum acik` sahte hesapla açıldı (12000 altın), Firebase senaryolarının hepsi hatasız, argümansız açılış öğretici karşılamasında. Görülemeyen: argümansız açılışın günlüğünde `[sorobit]` satırı yok (`ilk-acilis.log` iki derlemedir boş geliyor), yani o açılışta Firebase'in yapılandırıldığı günlükten doğrulanamadı. argümansız açılış artık gerçek Firebase (`numigo-new`). Sahte ortam yalnızca `-ortam sahte` ile, galeri `-ekran <ad>` ile (ikisinde Firebase hiç yapılandırılmaz). `-oturum acik` yalnızca `-ortam sahte` ile birlikte anlamlı. Bu belgede aşağıda geçen "argümansız → sahte" ve "yalnızca `-ortam firebase` kipinde" ifadeleri bu satırla geçersiz: `-ortam firebase` kipi artık olağan açılışın kendisi. Firebase kipinde hâlâ sahte kalanlar: sürüm kilidi (Remote Config bağlı değil; iOS `min_version_code`'u okumaz), ölçüm (Analytics), öğretici anketi, satın alma, reklam; lider tablosuna skor gönderimi kapalı.
- **Aşama F derlendi (29.11.2026, yeni Codemagic hesabı 1. derleme, commit `1aa6078`, iş akışı `ios-app-hizli`, 19 dk; 6 dk'sı simülatörün ilk açılışı):** e-posta koduyla giriş/kayıt, veli onayı, Google ile giriş (GoogleSignIn 8.0.0) ve tek cihaz yoklaması 0 hata ile derlendi. Günlükte: firebase kipinde giriş ekranı açıldı, Google istemci kimliği ve URL şeması kayıtlı, `checkEmailRegistered` yanıt verdi, tek cihaz yoklaması başladı; önceki Firebase denemeleri hatasız. **Elle denenmedi:** gerçek e-posta kodu gönderimi, Google girişi, veli onayı (etkileşim gerekir). Derlemeler artık eski hesabın dakikaları bittiği için ikinci bir Codemagic hesabında; `ios_test` değişken grubu orada da tanımlı. Aşağıdaki satırdaki "Derlenmedi: Aşama F" notu bu derlemeyle geçersiz.
- **Firebase durumu (29.11.2026 sabahı):** son doğrulanan derleme 35. (commit `139eb30`). `-ortam firebase` kipinde simülatörde canlı projeye karşı doğrulananlar: Aşama A (bağlantı, 31.), B (giriş, kullanıcı belgesi, okumalar, 32.), C (ders sonu yazımları, sandık, seri bildirimi, kalıcılık, 33.–34.), D (Sobi; yalnızca okuyan çağrılar, mesaj gönderilmedi, 34.), C2 (kupa geçmişi, lider tablosu okuma, günlük soru durumu, profil; yalnızca okuyan yollar, 35.). **Derlenmedi:** Aşama F (commit `26328be`: e-posta koduyla giriş/kayıt, veli onayı, Google ile giriş, tek cihaz yoklaması) — Codemagic'in ücretsiz derleme dakikaları 35. derlemeden sonra bitti. **Hiç çalıştırılmayan yazan yollar** (yalnızca kullanıcı eylemiyle çalışır; otomatik denemede kapalı): Sobi mesajı, günlük soru yazımları, anahtarla can, seri dondurma/ödül, rozet sayaçları, takip, avatar, ad değiştirme, hesap silme, özelleştirme sahiplikleri, kupa sonucu. **Kapalı:** lider tablosuna skor gönderimi (`FirebaseAyar.liderTablosuGonder`), satın alma ve ödüllü reklam (firebase kipinde "henüz hazır değil"), anket ve ölçüm (sahte). Argümansız açılış ve galeri hâlâ sahte ortam. Not: `claude/sorobit-ios-*` dalına `[skip ci]` içermeyen her push `ios-shared-test` iş akışını da tetikler ve dakika harcar.
- **Firebase Aşama A doğrulandı (31. derleme, commit `d63cce6`, 29.11.2026):** firebase-ios-sdk 11.15.0 (Auth, Firestore, Functions) derlendi; derleme adımı ~3 dk → 5–7 dk, toplam 24 dk. `-ortam firebase` denemesi simülatörde canlı projeye (numigo-new) ulaştı: yapılandırma 414 ms, test hesabıyla e-posta girişi tamam (10,5 sn; ad hoc imzayla anahtar zinciri hatası çıkmadı), `users/{uid}` okundu (belge yok: hesap konsoldan açıldı, kayıt akışından geçmedi), `getSeasonInfo` (us-central1, oturumlu) yanıt verdi, çıkış tamam. App Check'siz çağrılar reddedilmedi. Deneme canlı veriye yazmaz. Test hesabı Codemagic `ios_test` değişken grubunda. Ekranlar hâlâ sahte ortamı kullanıyor; sıradaki aşamalar `docs/FIREBASE_BAGLANTI_PLANI.md`.
- **Giderilen gerileme (13.–16. derlemeler):** uygulama gerçek akışla açıldığında ilk ekran boş kalıyordu. Neden: öğretici ses çalıcısı ses oturumunu ve `AVAudioPlayer`'ı ana iş parçacığında kuruyordu, ses sunucusunu beklerken daktilo yazısı başlamıyordu. Çalıcı seri bir arka plan kuyruğuna taşındı (`SesOturumu.kuyruk`); 17. derlemede açılışın 3., 8. ve 15. saniye karelerinde öğretici görünüyor, günlükte ses oturumu arka planda 339 ms'de kuruluyor. Ses efektleri (`SesCalar`) de 18. derlemeden beri aynı kuyrukta; açılış günlüğünde ses oturumu arka planda 407 ms de kuruldu.
- **Her derlemede bakılacak açılış gözlemi:** `build/ekran-03.png`, `ekran.png` (8. sn), `ekran-15.png`, `ekran-oturum.png` (`-oturum acik` ile kabuk), `ilk-acilis.log` (`[sorobit]` satırları, `os.Logger` alt sistem `com.sorobit.app`, kategori `akis`) ve `ilk-acilis-ornek.txt` (8. saniyede ana iş parçacığı yığını).
- **İlk tur (9. derleme, doğrulandı: derlendi, görüntüler alındı):**
  - Harita: ders kartları, karta bağlı panel, anahtarla kilit açma.
  - Kabuk: yeni sekmeler, üst çubukta seri göstergesi.
  - `Maskot/`: Android `BunnyMascotView`'ın 48 hâli SwiftUI `Canvas` ile çizildi (`SobiMaskotGorunumu(emote:animasyonlu:)`).
  - Sonuç: maskot sahnesi, göçen düğme (`Ortak/GocenDugmeStili`). Sandık güncellendi. Kristal ekranı ve ders sonundaki rastgele Lottie'ler silindi.
- **İkinci tur (commit `e0a2fb6`, sonraki derlemelerde derlendi; durağan görüntüler alındı):**
  - Abaküs ve kör ders: sayı kartı, göçen düğmeler, abaküs ayar paneli; "Sobi ile analiz et" girişi yer tutucuya gider.
  - Görevler sekmesi tek ekran (görevler + günlük soru + abaküs kartı).
  - Kupa: sunucu taraflı puan, `KupaYoluOdulEkrani`, sandıklı kartlar.
  - Mağaza: yeni kart sırası, Sobi kredisi, seri dondurma, yeni ürün kimlikleri.
  - Giriş: yeni açılış ve başlangıç, kayıt soruları, 13 yaş altı veli onayı.
  - Profil: Personas avatar sistemi (`Profil/Avatar/`: `AvatarGorunumu(config:)`, `AvatarDuzenleEkrani`), takip, en uzun seri.
- **Öğretici (`TutorialFragment`, 34 öğretici, 1270 adım):** motor ve içerik ortak kodda (`shared/.../ogretici/`: oynatıcı durum makinesi, sahne hesabı, abaküs köprüsü; içerik `icerik/OgreticiN.kt`, `ios/tools/ogretici-donustur/donustur.js` ile Android'den üretildi, 34'ü de uyarısız). Adım sayıları, metin/ses/ipucu/kimlik anahtarları, boncuk animasyonları, seçenekler ve doğru şıklar Android kaynağıyla betikle karşılaştırıldı; kullanılan 997 metin anahtarının hepsi `tr.lproj/Localizable.strings`'te var. Her öğretici doğru cevaplarla baştan sona oynanıyor (testli). Ayrıntı: `docs/OGRETICI_PLANI.md`.
  - **Swift görünümleri (`iosApp/Ogretici/`) 12. derlemede (commit `b2e1d49`) 0 hata ile derlendi:** 34 öğreticinin tamamı (1270 adım), seçenek paneli, 7 kural tablosu ve kör ders görselleri; simülatör görüntüleri alındı. 24. öğreticide metin–görsel hizası düzeltildi (commit `137b656`) ve 13. derlemede görüntüyle doğrulandı.
  - **İlk açılış** artık 1. öğreticiyle başlıyor (hesapsız ilk açılış → 1. öğretici → ders → giriş).
  - **Ses:** öğretici için gerçek çalıcı yazıldı (`Ogretici/OgreticiSesCalar.swift`, `AVAudioPlayer`, `.playback` + `.mixWithOthers`); `iosApp/Sesler/Ogretici/` altında 854 dosya (yaklaşık 45 MB, Android `res/raw` kopyası). **Ses hiç çalınıp dinlenmedi.**
  - **Sobi, ölçüm, anketler, kısa ekran (28.11.2026, 23. derlemede derlendi):** sağ üstte "Sobi'ye sor" düğmesi ve yanlış panelindeki düğme, iki dürtme balonu ("Anlamadığın yeri bana sor!" 7 sn, öğreticide bir kez; "Birlikte bakalım mı?" aynı adımda 2. yanlıştan 450 ms sonra) — yalnızca oturum açıkken ve öğretmen değilken (`Ogretici/OgreticiSobi.swift`; Sobi ekranı `sobiAc` kapanışıyla dışarı verilir, yönetici `.ogreticiSobi` katmanında `SobiAnalizEkrani(ogretici:)` açar — aşağıda "Sobi ile analiz et"). Ölçüm: `tutorial_started`, `tutorial_step_reached`, `tutorial_step_answer`, `tutorial_stuck_reason`, `lesson_survey_choice/text/skip` Android parametreleriyle, ortak kodda kurulur (`ogretici/OgreticiOlcum.kt`, 8 test), `OgreticiOlcumServisi` + sahte (günlüğe yazar); cihaz defterleri UserDefaults'ta (`OgreticiOlcumKoprusu.swift`). Doğru panelinde "Ne zorladı?" (3. denemeden itibaren). Öğretici sonu anketi (ünite başlarında, öğretici başına bir kez; 😕 metni `OgreticiAnketServisi` + sahte; `OgreticiAnketEkrani.swift`). Kısa ekranda alt panel 0,86 (görsel 0,82 ve tablo 0,58 zaten vardı). Yukarıdan inen ipucu paneli ve öğretmene sor Android'de de kapalı, yazılmadı. Galeri: `ogretici-sobi`, `ogretici-sobi-durtme`, `ogretici-yanlis-sobi`, `ogretici-zorladi`, `ogretici-anket`, `ogretici-anket-zor`.
- **Seri (streak, 13. derlemede derlendi, 0 hata, ekran görüntüleri alındı):**
  - Ortak kod `shared/.../seri/`: Android `StreakRepository`, `StudyTimeTracker`, `StreakFreezeRules`, `StreakMilestones` ve sunucu senkron kurallarının (`StreakSync.kt`) kopyası.
  - `iosApp/Seri/` ekranları: seri ekranı, yeni seri, kutlama şeridi, hedef ve hatırlatma pencereleri.
  - Bağlantılar: üst çubuk, ders sonrası akış, kayıt cevapları, mağazada seri dondurma, profilde en uzun seri.
  - Sahte servis (`SahteSeriServisi`) ortak kurallarla çalışıyor; depolama bellekte, uygulama kapanınca gider.
  - İlerleme çubuğu etiketleri iOS'ta beyaz yazı + koyu gölge; Android'de gölgesiz beyaz (bilinçli sapma, okunurluk). 13. derlemeden kalan etiket düzeltmesi 14. derlemede görüntüyle doğrulandı.
  - **Eksikler:** boşta kalma sınırı işlemiyor; sahte serviste ders kapanınca +300 sn ekleniyor; bildirim/hatırlatma gerçek değil (sunucuda `sendStreakReminders` FCM ile gönderir, iOS için APNs gerekecek); maskot alevi güne göre büyümüyor.
- **Sobi hata analizi (14. derlemede derlendi, 0 hata, durağan görüntü alındı):**
  - Ortak kod `shared/.../sobianaliz/`: Android `MistakeAnalyzer`, `StepExplainer`, `SubStepExplainer`, `ExamplePicker` ve `SobiRuleStats` kopyası; testli. Teşhis, sütun/kural adları ve alt adım açıklamaları Türkçe ve İngilizce (`SobiAnalizDili.language` → genel `OrtakDil.language`, `Metin.diliAyarla` atar; 28.11.2026). Endonezce/Arapça dalları taşınmadı.
  - `iosApp/SobiAnaliz/` penceresi; dersteki "Sobi ile analiz et" düğmesine bağlı (artık yer tutucuya gitmiyor). 14. derlemeden sonra pencereye gerçek doğru/yanlış sesi eklendi (derlendi). **Öğretici kipi ve yapay zekâ sohbeti (28.11.2026; 24. derlemede derleme adımını geçti, görüntü ve 25. derleme doğrulanmadı):** Android `MistakeReviewDialog.forTutorial` (öğreticinin "Sobi'ye sor"u) aynı pencerenin öğretici kipi: soru adımında soru adım adım (`sobi_screen_question_intro`), anlatım adımında dersteki adımın sayfası, derste işlem anlatılıyorsa (434 − 86) o işlem abaküsün bulunduğu sayfada; her sayfada "Bir örnek ver" (dersin kuralı, `SobiCurriculum`). Ortak kodda `SobiAnalizOturumu(ogretici:cozucu:)`, `SobiCurriculum`, sohbet bağlamı `SobiDersIciBaglami` + öneri balonları `SobiDersIciOneriler` (`sobisohbet/`), Sobi'nin açtığı örnek, sunucu cevabının sayfaya yazılması (`SobiAnalizOgreticiTest`, 13 test). Pencerede yazma satırı / oturumsuz not, öneri balonları, "Sobi düşünüyor…"; servis `SobiSohbetServisi.dersIciGonder` (gerçek sözleşme dosya başında: `sobiChat` mode yok, `context`) + sahte hazır cevaplar (anlatım adımında "Bunu anlamadım"/"Neden böyle?" ücretsiz; ders içi sohbetler listede görünmez). Bağlantı: öğretici → `.ogreticiSobi`; iki kipte de sohbet `SahteOrtam.ortak.sobiSohbet` (Android gibi dersteki "Sobi ile analiz et" penceresinde de yazılabilir). Yok: bakiye satırı, beğen/bildir. Galeri `ogretici-sobi-sohbet`.
  - Yazılmayanlar (30.11.2026: yapay zekâ sohbeti, Endonezce/Arapça dalları ve kural istatistiği gönderimi sonradan yazıldı, aşağıya ve "Firebase" bölümüne bak): gerçek sesli okuma (TTS; başka bir çalışmada yazılıyor, derlenmedi).
- **Kural kitabı ve ders içi rehber (14. derlemede derlendi, durağan görüntü alındı):**
  - `Kurallar/`: kural kitabı, ders içi kural paneli, 1x–9x çarpım tabloları; kitap ve sihirli değnek düğmeleri. Kural seçimi mantığı ortak koddadır (`abakus/LessonRulesLogic.kt`); `KuralKurallari.swift` yalnızca Swift türlerine çevirir (28.11.2026 taşındı, derlenmedi).
  - `Rehber/`: altı ders rehberi + haritada maraton rehberi. Sayfa içeriği ve açılma kuralları ortak koddadır (`ders/GuideHelper.kt`); `RehberIcerigi.swift` / `RehberOrtak.swift` yalnızca çevirir ve kayıt deposunu okur (28.11.2026 taşındı, derlenmedi). "Gösterildi" kaydı (rehber 5) yerelde tutuluyor; Android'de Firestore `skip_step_tutorial_shown`.
- **Ses efektleri ve titreşim (14. derlemede derlendi; hiçbiri dinlenmedi/hissedilmedi):**
  - `Ortak/SesCalar.swift` (`AVAudioPlayer` havuzu) ve gerçek uygulamalar: boncuk tık sesi (5 seçenek), doğru/yanlış, sandık, rozet, ders sonucu, yıldız. `Sesler/Efektler/` altında 10 dosya (yaklaşık 0,75 MB).
  - `Ortak/Titresim.swift`: Android'deki üç yerde (alt çubuk sekmesi, avatar seçimi, rozet ayrıntısı).
  - `Profil/ProfilSesAyarlariEkrani.swift` (Android "Ses ve Bildirimler"); bildirim tercihleri yalnızca yerelde, gerçek bildirim yok.
- **Plan ve rozet kutlaması (14. derlemede derlendi, durağan görüntü alındı):**
  - `Plan/`: plan karşılaştırma ve plan seçimi; iOS'a özgü App Store öğeleri var (yenileme açıklaması, şartlar/gizlilik bağlantıları, geri yükleme, "Aboneliği yönet"). Mağazadaki Süper/Pro kartları bu ekranı açıyor. Satın alma sahte.
  - `Kupa/RozetKutlama*`: rozet kutlaması. Ders sonrası sıra: rozet → yeni seri → maraton rehberi.
- **Yazıldı, akışı doğrulanmadı:** günlük Sobi testi (`SobiTest/`, ortak kodda `shared/.../sobitest`), yarış paneli ve ustalık kısımları (`Yaris/`); kod üzerinden akış denetimi (`ios/docs/AKIS_DENETIMI.md`). Derleme dışında doğrulama yok; denetim bulgularının giderilmesi sürüyor.
- **Sobi sekmesi sohbeti (28.11.2026, 23. derlemede derlendi):** Android `SobiChatFragment` (+ `SobiBalanceBar`, `SobiMessageViews`'un oy/bildirim kısmı) `iosApp/SobiSohbet/`te; kabuğun sohbet sekmesi öğrencide artık bu ekran (öğretmende Sınıflarım yer tutucusu kaldı). Balonlar, akarak yazma (~1 sn), "Sobi düşünüyor…", başlangıç balonları ve selam veren Sobi, bakiye satırı (boşken "Kredi al ›" + Pro denemesi), sohbete düşen düğmeler (teste başla → Sobi testi paneli, kredi al → mağazanın Sobi kredisi bölümü `YonetimEkrani.magazaOdakli`, Pro → mağaza / deneme sunulursa plan ekranı, ders → harita sekmesi + bölüm, abaküste gör/çöz → Sobi analizi penceresi), soldan kayan sohbet listesi (arama, uzun bas / sağa kaydır → sil), 👍 👎 🚩 ve yorum/bildirim pencereleri. Mantık ortak kodda: `shared/.../sobisohbet` (sunucu yanıtı çözümü `SobiSohbetCozucu`, ekran kuralları `SobiSohbetKurallari`, sohbet durumu `SobiSohbetDurumu`, sahte servisin taklit ettiği sunucu kuralları `SobiCuzdanKurallari`; 20 test). Servis `SobiSohbetServisi` protokolü (gerçek sözleşme dosya başında: `sobiChat` mode "genel", `sobiSessions`, `sobiBalance`, `sobiFeedback`) + `SahteSobiSohbetServisi` (`SahteOrtam.ortak.sobiSohbet`: sohbetler ve günlük ücretsiz hak hesap başına, kredi ana cüzdandan düşer; hazır cevaplar). Yok: sesli okuma (🔊 gizli), ölçüm olayları, tablet düzeni, kenardan kaydırarak çekmece açma, Pro deneme penceresi (`SobiProTrialFragment`; StoreKit yok, sahte servis deneme sunmaz). Galeri: `sobi-sohbet`, `sobi-sohbet-bos`, `sobi-sohbet-limit`, `sobi-sohbet-liste`, `sobi-sohbet-giris`.
- **Hepsi sahte veriyle çalışıyor.** (30.11.2026: artık geçerli değil; bkz. baştaki tarihli satırlar): varsayılan açılış artık gerçek Firebase (`numigo-new`); sahte ortam yalnızca `-ortam sahte` ile. Hâlâ sahte olanlar StoreKit, reklam, bildirimler (APNs), Apple ile giriş ve Sobi'nin sesli okuması; her biri bir Swift protokolünün arkasında yer tutucu. Sesler (öğretici ve efektler) ve titreşim gerçek, ikisi de cihazda denenmedi.
- **Doğrulanmayanlar:** dokunma/sürükleme hissi ve animasyonlar (yalnızca durağan ekran görüntüsüne bakıldı), akışların tıklanarak gezilmesi, sesler, gerçek cihaz, küçük ekranlar, Android ile piksel karşılaştırması. Önceki turda kısa ekranlar için abaküs/kör ders ölçeklemesi eklendi; simülatörde yalnızca büyük ekranda görüldü.
- Yaklaşık kalanlar: kilitli rozet/kupa kartlarının düz gri boyanması ve kademe tonları (SwiftUI karışım kipleriyle), mor ton (Android OVERLAY).
- **Ekran galerisi:** uygulama `-ekran <ad>` argümanıyla açılırsa o ekranı örnek veriyle gösterir (`Yonetim/EkranGalerisi.swift`). Codemagic her derlemede 83 adın hepsinin görüntüsünü çıktı olarak bırakır (`codemagic.yaml` içindeki liste galeriyle aynı tutulmalı).
- Android'le uyumlu olduğu doğrulanan davranışlar: gri boncuklar Android varsayılanıdır (soroban, `#737373`); Android'de misafir girişi yoktur (yalnızca hesapsız ilk öğretici); hesap silme iki platformda da Profili Düzenle'dedir.

### Henüz yazılmayanlar

Android'de var, iOS'ta yok:
- **Öğreticide yazılmayanlar:** yalnızca yukarıdan inen ipucu paneli ve öğretmene sor; ikisi Android'de de kapalı. Sobi düğmeleri, dürtmeler, Sobi analiz penceresinin öğretici kipi, ölçüm (gerçek Analytics, Release'de açık), öğretici sonu anketi (gerçek servis) ve kısa ekran ölçeklemesi yazıldı (durumları "Uygulama" bölümünde).
- **Sobi'nin gerçek sesli okuması** (TTS; 30.11.2026'da başka bir çalışmada yazılıyor, derlenmedi) ve Android'in öğretici dışındaki Analytics olayları (yazılıyor, derlenmedi). Sobi sohbetinin gerçek servisi ve kural istatistiği gönderimi Firebase Aşama D olarak yazıldı, derlendi ve sunucuda tek mesajla doğrulandı ("Firebase" bölümü).
- **Günlük Sobi testi ve yarış paneli** yazıldı (bkz. "Uygulama"); akışları doğrulanmadı.
- **Çoklu dil (28.11.2026; 18–23. derlemelerde derlendi):** Türkçe, İngilizce, Endonezce ve Arapça açık (`Metin.acikDiller`). `tr/en/id/ar.lproj` (`donustur.js --diller tr,en,id,ar`; Android `values-in` → `id.lproj`; en 3457, id 3458, ar 3534 anahtar; eksikler en 152, id 151, ar 151, dilden bağımsız, çalışırken Türkçe'ye düşer; Arapça çoğullar zero/one/two/few/many/other, `Metin.cogul` CLDR kuralıyla seçer, Endonezce hep other) + elle yazılan `IosOzel.strings` (`ios_` önekli iOS'a özgü metinler). Seçici Profil > Hesap Ayarları > Dil (varsayılan telefonun dili; desteklenmeyen dil → İngilizce), seçim UserDefaults `app_language_choice`, değişince kök görünüm yeniden kurulur (`Metin/MetinDilDurumu.swift`). Ders kataloğu Türkçe kalır, gösterirken `Metin.ders` çevirir (`Metin/DersMetinAnahtarlari.swift`, `tools/ders-katalog/uret.js` 5. argümanla üretir); ortak koddan gelen Türkçe sabitler için `Metin.cevir` (tr.lproj'dan ters arama). Galeri `-dil en` alır. Ortak kodun tek dil ayarı `OrtakDil.language` (Sobi analizi ve ondalık ayırıcı). **İngilizceye bağlananlar (28.11.2026, 20.–21. derlemelerde derlendi):** rozet ayrıntı/kutlama açıklamaları (`BadgeFragmentLogic.badgeDetailKey/badgeDetailProgress` → `RozetMetni`), abaküs özelleştirme başlık/kart/renk etiketleri ve hata bildirimleri (`Metin.cevir`; Android'de koda gömülü "Renk N"/"Kalp rengi" → `ios_ozellestirme_*`), profil toplam süre (`ui_x_gun_x_saat_x_dakika`, `ui_x_saat_x_dakika`, `ui_x_dakika`), kupa basamak seçimi (`ios_kupa_*`; Android'de Türkçe gömülü), kupa geçmişi ay adları (`KupaGrafikVerisi.dateIds` + `labelPattern`, `Metin.yerel`), yarış açıklaması (`ui_sayi_gosterilme_periyodu_x_saniye`; ayırıcı Android gibi her dilde virgül), Sobi testi saniyesi (İngilizcede nokta), günlük soru ünite adı ve zorluk, erişilebilirlik etiketleri (`ios_erisim_*`), sahte girişin iki istemci hatası. **İngilizcede Türkçe kalanlar:** sunucu metinleri ve sahte servislerin sunucu yerine verdiği hata metinleri (Android de sunucunun metnini olduğu gibi gösterir), geliştirici yer tutucuları (harita/öğretici/günlük soru yer tutucu ekranları, mağazadaki "henüz hazır değil" bildirimleri), galeri örnek verisi. **Endonezce + Arapça (28.11.2026, 23. derlemede derlendi):** `IosOzel.strings` id/ar elle; ortak kodda MistakeAnalyzer ID/AR dalları + `SubStepExplainerId/Ar` (`SobiAnalizDili.current()`, "in" → id; jvmTest `MistakeAnalyzerIdArTest`, `SubStepExplainerIdArTest`). Arapça sağdan sola: `MetinDilKoku` `\.layoutDirection` (telefon Arapça olsa da öbür dillerde soldan sağa); Android `layoutDirection="ltr"` karşılıkları soldan sağa sabit: `AbakusGorunumu` (bütün abaküsler; UIKit tahtası `forceLeftToRight`), `AbakusSayiKarti`, `KorDersTahta`, `KorDersSayiKutusu`, `OzellestirmeOnizleme`, Sobi testi sayı kartı/cevap kutusu; metin içi denklem `Metin.ltr` / `Metin.denklemleriYalit` (U+2066…U+2069; Sobi analizi mesajları/başlık/balonlar, kupa, görev ve seri "3 / 10" ilerlemeleri). Öğretici: soru kutusu soldan sağa (`OgreticiSoruKutusu`, Android `questionText` ltr), adım metni ve renksiz soru `Metin.denklemleriYalit` (Android `RtlSupport.isolateEquations`; daktilo yalıtılmış metni yazar). Yazı tipi Arapçada `Fontlar/font_regular_ar.ttf` (Baloo Bhaijaan 2, Android `font-ar`; Baloo 2'de Arapça glif yok, kalırsa iOS sistem Arapça fontuna düşer). Ondalık ve tarih `Metin.yerel` (`ar@numbers=latn`: Batı rakamı, ondalık nokta; Endonezcede virgül). Galeri `-dil id` / `-dil ar` (Codemagic 7 ekran × 2 dil).

İlk iOS sürümünün dışında bırakılanlar (kapsam kararı): haftalık kart, ödev/sınıf/kurs/öğretmen, veli paneli, davet, Hata Avcısı.

(Önceki sürümde burada sayılan Sobi hata analizi, kural paneli/kitabı, ders içi rehber, plan ekranı, rozet kutlaması, ses efektleri ve ses ayarı ekranı artık yazıldı; durumları "Uygulama" bölümünde.)

### Hâlâ sahte olanlar

- **Firebase:** (30.11.2026: artık geçerli değil; bkz. baştaki tarihli satırlar): argümansız açılış artık gerçek Firebase; sahte yalnızca `-ortam sahte` ile. Gerçek olanlar "Firebase" bölümünde ve baştaki tarihli satırlarda sayılır (öğretici anketi `FirebaseOgreticiAnketServisi`, Analytics `FirebaseAnalyticsCore` yalnızca öğretici/anket olayları için, sürüm kilidi, süre sayacı, lider tablosu gönderimi). Hâlâ sahte/eksik: bildirimler (APNs), Apple ile giriş ve Android'in öğretici dışındaki Analytics olayları.
- **Sobi sohbeti sunucusu** (`sobiChat`, `sobiSessions`, `sobiBalance`, `sobiFeedback`): `-ortam sahte` kipinde `SahteSobiSohbetServisi`; Firebase kipinde (olağan açılış) gerçek (Aşama D, derlendi, tek mesajla doğrulandı). Ölçüm (Analytics) artık gerçek (`FirebaseAnalyticsCore`; Release'de açık, DEBUG'da yalnızca `-olcumAcik`); sahte ölçüm servisi yalnızca `-ortam sahte` kipinde günlüğe yazar.
- **StoreKit** (satın almalar; plan ekranındaki App Store öğeleri yalnızca arayüz). Firebase kipinde satın alma ve geri yükleme düğmeleri "Satın alma henüz hazır değil" der, hiçbir şey vermez.
- **Reklam.** `-ortam firebase` kipinde ödüllü reklam "Yakında" der (reklamla can / reklam sandığı başlamaz).
- **Sesli okuma** (30.11.2026: başka bir çalışmada yazılıyor, derlenmedi).

Hepsi protokol + `Sahte…` uygulaması olarak duruyor; gerçek bağlantı için bkz. "Verilen kararlar".

### Firebase (Aşama A, B, C, C2, D, F derlendi ve simülatörde doğrulandı; elle denenmeyenler: gerçek e-posta kodu, Google girişi, veli onayı)

Plan: `docs/FIREBASE_BAGLANTI_PLANI.md`, bölüm 7. Aşama A–C 31–33. derlemelerde, D, C2 ve F sonraki derlemelerde (yeni Codemagic hesabı; bkz. baştaki tarihli satırlar) derlendi ve simülatörde test hesabıyla doğrulandı (yazan yolların bir kısmı çalıştı). Gerçek e-posta kodu (OTP), Google ile giriş ve veli onayı elle denenmedi. Aşama E (varsayılan ortam Firebase, anket, Analytics, sürüm kilidi, süre sayacı, lider tablosu gönderimi) 30.11.2026'da `d919e31` ile derlendi. Aşağıdaki "yalnızca `-ortam firebase` kipinde" ifadeleri eskidir: Firebase kipi artık olağan açılıştır.

**Aşama F (OTP ve Google girişi, veli onayı, tek cihaz yoklaması), `iosApp/Firebase/FirebaseKimlikServisi.swift`, `FirebaseGoogleGirisi.swift`, `FirebaseTekCihaz.swift`:** Firebase kipinde (artık olağan açılış); galeri ve `-ortam sahte` değişmedi. Giriş ekranları (`Giris/`) olduğu gibi; yalnızca kimlik servisinin yöntemleri doldu. Callable gövdeleri ortak `AuthRules.*Payload`'dan (Android `AuthManager` ile birebir), kod gönderiminde `lang` eklenir; hata metni Android `serverErrorText` kuralı (Türkçede sunucunun mesajı).

- **Öğrenci e-posta kodu:** `sendStudentVerificationCode {email, purpose, lang}` (gerçek e-posta) → `verifyLoginCode {email, code}` / `verifyRegistrationCode {email, code, [name, password, role, birthYear, acquisitionSource]}` → `{token}` → `signIn(withCustomToken:)` → `users/{uid}` okuma (girişte rol öğrenci değilse çıkış). Kodla kayıtta `users` belgesini SUNUCU yazar. Öğretmen kaydı da bu yoldan (bekleyen ad/şifre/rol gövdede).
- **13 yaş altı:** e-posta yolu `sendStudentVerificationCode {purpose: register_parental, parentEmail, birthYear, [acquisitionSource]}` (`details.reason = child_email_unverified` → önce çocuğun kendi kodu: `verifyRegistrationCode {…, parentalStep: true}` → `{emailVerified}`), veli kodu `verifyRegistrationCode` ile; Google yolu `{…, google: true}` (çocuk adresi oturumdan) ve `confirmParentalConsent {code, firstTutorialShown}` (belgeyi sunucu yazar). Vazgeçilince yarım kayıt: belge yoksa Auth kaydı silinir + çıkış (Android `deleteIncompleteAuthUser`).
- **Öğretmen şifre sıfırlama:** kod `teacher_reset` amacıyla, `verifyTeacherPasswordResetCode {email, code}`, `resetTeacherPassword {email, code, newPassword}`, ardından şifreyle giriş.
- **Google:** GoogleSignIn-iOS **8.0.0** (`exactVersion`); istemci kimliği `FirebaseApp.options.clientID`; URL şeması `REVERSED_CLIENT_ID`, project.yml `info:` ile üretilen `iosApp/iosApp/Info.plist` (depoda yok, `.gitignore`; GENERATE_INFOPLIST_FILE açık, Xcode birleştirir). Şema yoksa GoogleSignIn çökerdi: çağrıdan önce denetlenir. `onOpenURL` → `GIDSignIn.handle`. Belge mantığı Android `signInWithGoogle`: var → öğretmense ret, `userId`/`verified` tamamlama; yok + kayıt → `AuthRules.googleStudentUserData` istemciden (`FirebaseKullaniciKayitServisi`); yok + 13 yaş altı → belge yok, veli onayı; yok + giriş ekranı → Auth kaydı silinir, kayda yönlendirilir.
- **Apple:** Apple Developer hesabı yok; düğme eskisi gibi "Apple ile giriş başarısız" der, hiçbir şey yazılmaz.
- **Tek cihaz:** hesap bağlıyken 60 sn'de bir `activeDeviceId/activeSessionUpdatedAt` ve `users/{uid}` dinleyicisi; başka cihaz alınca çıkış + "Bir kaç dakika sonra tekrar dene." (Android `SessionDeviceManager`). Arka planda durur ve alan bu cihazdaysa bırakılır (`activeDeviceId = null`), öne dönünce karar yeniden verilir. Bilinçli fark: öne dönüşte belge okunamazsa kabuk kalır (Android giriş ekranına döner).
- **Bilinçli küçük fark:** "Kullanıcı bulunamadı" sunucu mesajı her dilde aynen döner (kayda yönlendirme Android'de yalnızca Türkçede çalışıyor). Yapılmayanlar: `AppStatisticsManager.incrementAcquisitionSource` (Analytics yok), `StreakRepository.markAccountCreated` (iOS'ta işaret yok), FCM jetonu temizliği.
- **Otomatik doğrulama (DEBUG):** `-testSenaryo girisOku` (test hesabı argümanları OLMADAN): kalıcı oturum yalnızca yerelde kapatılır, öğrenci giriş ekranı açılır; günlüğe Google istemci kimliği/URL şeması ve tek yazmayan `checkEmailRegistered` (var olmayan `.test` adresi) düşer. Kod gönderimi ve Google girişi otomatik ÇAĞRILMAZ. Codemagic `build/firebase-giris.log`, `build/ekran-firebase-giris.png` (15 sn); derleme adımı birleşik Info.plist'teki URL şemasını yazar.
- **Elle denenecekler:** OTP girişi/kaydı, veli onayı, Google girişi/kaydı, başka cihaz düşürmesi (bulut Mac ya da TestFlight; plan Aşama F).

**Aşama C2 (Aşama C'den sonra bellekte kalanlar), `iosApp/Firebase/FirebaseC2Servisleri.swift`, `FirebaseProfilDeposu.swift`:** Firebase kipinde (artık olağan açılış); galeri ve `-ortam sahte` değişmedi (gerçek çağrılar yine girişte sahte servislere takılır, çıkışta sökülür). Android'e birebir:

- **Rozet sayaçları:** `users/{uid}/badgeProgress/state` istemci transaction'ı (sunucu değil; kurallar :275-378 sahibine açık, sayaç başına en çok +10, kupa sayaçları `max_*` tepesini aşamaz): ders/sandık ödülü, tekrar oynanan sandık ve günlük soru ödülü `computeIncrementBadgeProgressTransaction` → `set(merge)`; kupa dersi sonrası `computeCupBadgeProgressSync` (yeni puan tepeden büyükse). Kutlama kuyruğu ortak koddan; Rozetler ekranının bellek belgesi yazılanla güncellenir.
- **Kupa geçmişi ve lider tablosu (yalnızca okuma):** `users/{uid}/cupHistory` (`documentId() >= …`), güncel skor `cupWayProgress/progress`; ders lider tablosu `lessonLeaderboards/part_{p}_lesson_{id}_season_{s}/entries` `orderBy(recordScore, DESC).limit(100)` canlı dinleme + avatarlar `publicProfiles` `whereIn` (30'luk). `submitLeaderboardScore` Aşama C2'de KAPALI kaldı (30.11.2026: artık geçerli değil; bkz. baştaki tarihli satırlar): artık açık, DEBUG test açılışlarında kapalı.
- **Günlük soru:** `users/{uid}/dailyQuestion/current` (dönem geçerliyse okunur, değilse kısım 1–3'ün bulut ilerlemesinden kurulup `set` edilir), `rewardClaimed` merge, `pendingContinueSlotIndex` merge/silme, `solvedCount` transaction, küresel başarı oranı `successRate/dailyQuestionSuccessRate/generatorForPart{N}Chest/{ünite}` (okuma + transaction). Anahtarla devam `updateUserWallet {keys: -1, reason: spend}`; ödül: olta rozeti + `openChest {startRarity: RARE}`.
- **Can:** anahtarla can `buyEnergyWithKeys` (gövde boş; `energyFullTime` → `adoptServerFullTime`, `keys` cüzdana; `resource-exhausted` → günlük sınır).
- **Seri:** `buyStreakFreeze {today}` ve `claimStreakReward` (`{milestone}` ya da `{kind: "challenge"}`; plan tablosundaki "`kind, milestone`" birlikte değil). Hata metni Android `callErrorMessage` (StreakScreenLogic.errorText).
- **Ders sonu:** öğrenme süresi görevi (ders/kör ders/öğretici ekranı önde kaldığı süre → `recordLearningDurationMs`; sandıkta `applyPendingLearningMinutes`), tekrar oynanan sandık (rekor kırma ve yıldız kazancı görevleri, karate/kasırga(kısım 4)/yanardağ(8) rozeti), sandık süresi `lessonMilestones/{p}_{id}.chest {firstSec, firstAtMs, bestSec, bestAtMs}` (kural yeni ortak `ders/LessonMilestoneRules.kt`, Android LessonMilestones kopyası; %80 eşiği, kısım 1–6). Sobi testi sandığı `openChest {startRarity: COMMON}`.
- **Profil** (`FirebaseProfilDeposu`): kendi profili `users/{uid}`, başkası `publicProfiles/{uid}`; toplam süre `totalTimeSpent`, en uzun seri, takipçi/takip sayıları belgeden; tamamlama yüzdesi `lessonProgress/{1…6}/items` + `calculateGlobalCompletionPercentage`; rozet/kupa belgeleri canlıdan (eksik rozet varsayılanları merge); boncuk önizlemesi `abacusCustomization/state.previewBeadType`; avatar `users/{uid}.avatarConfig` update; takip/bırakma tek batch (`followers` + `following`, `userId, name, followedAt`); arkadaş arama `publicProfiles` `name`/`userId` önek sorguları + `startAfter`; ad Auth `displayName` + `users.name`; parola `updatePassword`. **Hesap silme:** Android'de callable YOK; `AccountDeletionHelper` sırası istemcide (karşı taraf takip kayıtları, alt koleksiyonlar, `users/{uid}`, Auth kaydı), sunucu `cleanupUserOnDelete`. DEBUG test senaryosunda hiçbir zaman çalışmaz.
- **Bilerek kapatılanlar:** mağaza satın almaları ve geri yükleme (StoreKit yok: "Satın alma henüz hazır değil", canlıya da belleğe de bir şey verilmez; ücretsiz deneme gösterilmez), ödüllü reklam ("Yakında"; reklamla can `claimAdEnergy` ve reklam sandığı hiç başlamaz).
- **Otomatik doğrulama (DEBUG):** `-testSenaryo oku2 -ekranSekme profil` — okumalardan sonra yalnızca okuyan yeni yollar (kupa geçmişi, lider tablosu, günlük soru durumu oluşturmasız, kendi publicProfiles belgesi, avatar); satırlar `[sorobit] firebase oku2 …`. Herhangi bir `-testSenaryo` açılışında C2'nin YAZAN yollarının hepsi kapalı (günlüğe "atlandı"; `ders1`'in rozet sayaçları dahil). Codemagic `build/firebase-oku2.log`, `build/ekran-firebase-profil.png` (25 sn).

**Aşama D (Sobi), `iosApp/Firebase/FirebaseSobiServisleri.swift`:** Firebase kipinde (artık olağan açılış); galeri ve `-ortam sahte` değişmedi. Derlendi ve sunucuda tek mesajla doğrulandı. İstek/yanıt alanları `functions/` ve Android ile birebir (dosya başında satır dayanaklarıyla).

- **Sohbet:** `FirebaseSobiSohbetServisi` (`SahteOrtam.sobiSohbetServisi` seçer: Sobi sekmesi, Sobi analiz penceresi, öğreticinin Sobi'si). `sobiChat` genel (`SobiSohbetCozucu.generalPayload`) ve ders içi (`SobiDersIciBaglami.payload`, `context`'li); istemci zaman aşımı 120 sn (sunucunun `timeoutSeconds`'ı; Android SDK varsayılanı 70 sn ile çağırıyor). `sobiSessions` list/get/delete, `sobiBalance`, `sobiFeedback` (oy, yorum, bildir). Hata: resource-exhausted → hak/kredi bitti, permission-denied → kısıtlı, diğerleri → ağ (`SobiSohbetHatasi`). Pro denemesi yok (StoreKit yok).
- **Bakiye:** cüzdanın Sobi kredisi `users/{uid}.sobiCredits` gösterim kopyasından (Android üst paneli gibi; dinleyici), günlük ücretsiz sınır plandan; `sobiBalance`, `sobiChat` ve `startSobiExample` yanıtları da cüzdana yazar. Mağaza açılınca `sobiBalance` (Android `refreshSobiCredits`). Sohbet ekranının bakiye satırı `sobiBalance`'tan. Üst çubukta Sobi kredisi göstergesi iOS'ta hâlâ yok (önceden de yoktu).
- **Sobi testi:** `FirebaseSobiTestServisi` (`SobiTestOrtak.servis`): `homeworkRuleStats/{uid}` okuma, `recordSobiLevels {levels}`, `startSobiExtraTest {testIndex}` (anahtar bedelini sunucu düşer; `failed-precondition` → anahtar yetmedi). Rol kapısı (öğretmende Sobi yok) ve onaylı öğretmen cüzdan dinleyicisinden.
- **Sobi analizi:** kural sayımı `recordRuleTally {tally, q}` (son kayıttan 4 sn sonra, `FirebaseKuralSayaci`; depo `SahteSobiAnalizKuralDeposu.ortak`, Sobi testinin cevapları da oraya yazılır), yeni örnek `startSobiExample` (`FirebaseSobiOrnekOdemesi`; oturumsuz ücretsiz).
- **Kredi harcayan / yazan:** `sobiChat` model cevabı 1 hak ya da 1 kredi + Anthropic maliyeti (hazır cevap ve yedek metin ücretsiz; her durumda sohbet kaydı yazar), `startSobiExample` 1 hak ya da 1 kredi, `startSobiExtraTest` 3 anahtar (Pro değilse). Ücretsiz ama yazan: `sobiFeedback`, `recordSobiLevels`, `recordRuleTally`, `sobiSessions delete` ve `sobiBalance` (`users.sobiCredits` kopyası asıl bakiyeden farklıysa düzeltir, functions/sobi/wallet.js:126-128). Ücretsiz ve yazmayan: `sobiSessions list/get`, `homeworkRuleStats` okuması.
- **Otomatik doğrulama (DEBUG):** `-testSenaryo sobiOku -ekranSekme sobi` — kabuk Sobi sekmesiyle açılır; girişten 3 sn sonra yalnızca `sobiSessions list` ve `homeworkRuleStats` okunur. `sobiBalance` bu açılışta hiç çağrılmaz (yazabildiği için; Sobi sekmesinin bakiye satırı bu yüzden boş kalır), Sobi'ye mesaj gitmez. Satırlar `[sorobit] firebase sobi …`; Codemagic `build/firebase-sobi.log`, `build/ekran-firebase-sobi.png` (25 sn).
- **`-testSenaryo sobiMesaj` — yalnızca kullanıcı onayıyla, codemagic.yaml'da YOK:** tek genel mesaj (`sobiChat`, yeni sohbet; 1 hak ya da 1 kredi + Anthropic maliyeti; sohbet kaydı yazılır), ardından sohbet listesi. `-sobiHazir` eklenirse "Krediler nasıl çalışır?" balonu gider: hazır cevap, hak/kredi düşmez, Anthropic çağrısı yok (sohbet kaydı yine yazılır). Günlükte mesaj/cevap uzunluğu, `turnsLeft`, bakiye sayıları, `source`; metin yazılmaz.

**Aşama C (yazan işlemler), `iosApp/Firebase/FirebaseYazim.swift`, `FirebaseOyunServisleri.swift`, `FirebaseTestSenaryosu.swift`:** Firebase kipinde (artık olağan açılış); galeri ve `-ortam sahte` değişmedi (gerçek çağrılar sahte servislere girişte takılır, çıkışta sökülür: `FirebaseOrtam.yazanlariBagla/yazanlariAyir`). Canlıya yazılanlar (Android karşılığı):

- **Can:** `users/{uid}.energy_full_time` cüzdan dinleyicisinin ilk değerinden okunur; ders açılırken ortak `EnergyManager.useEnergy` → `spendEnergy {amount}` (Android EnergyManager.requestSpendOnServer). Pro/onaylı öğretmende çağrı yok (sonsuz can). Platform: `FirebaseEnerjiPlatformu` (sahte can servisinin platformuna takılır).
- **Ders ilerlemesi:** `GlobalLessonData.sink` = `FirebaseIlerlemeYazici` → `users/{uid}/lessonProgress/{p}/items/{stableId}` (ortak `progressFieldsOf` alanları). İki bilinçli fark: `stepCupIcon` YAZILMAZ ve yazım `merge` ile (Android'in yazdığı R.drawable sayısı korunur; açık nokta 1 — iOS'ta biten bir sandık Android'de, Android'in eski değeri neyse onunla, yoksa 0 yıldızla görünür); yalnızca bu oturumda buluttan hatasız okunan kısımlara yazılır. Kısmın `items` koleksiyonu boşsa ilk yüklenişte varsayılan liste toplu yazılır (Android initialize → NOT_FOUND; kısım 1 girişte, diğerleri ilk açılışta; 1…8).
- **Ders sonu:** `ChestFragmentLogic.updateMapProgress` sonucundan `users/{uid}/lessonSuccessRateState/{p}_{stableId}_{adım}` (transaction, `attempted/passed` ya da `attempted/failStreak`, merge; başarısız sonuçta recordFail), ilk bitişte `users/{uid}/lessonMilestones/{p}_{stableId}` (`partId, stableId, finishedAtMs`; `sampleOp` yok — iOS ders ekranları örnek işlem kaydı tutmuyor) ve görev sayaçları.
- **Görevler:** `users/{uid}/missionProgress/state` — ortak `MissionsProgressStore` gerçek ağ geçidiyle (`FirebaseGorevBulutu`); belge girişte bir kez okunamazsa görev yazımı kapalı kalır (ortak kodun "engelleyen okuma" yolu Swift'te yok, nil "belge yok" demek olurdu). Belge yoksa ilk durumu ortak kod yazar (Android'deki gibi). Görevler sekmesi bu kaynağı okur.
- **Sandık:** ders sonu ve görev sandığı `openChest {startRarity}`, kupa yolu sandığı `claimCupPathChest {cupField, milestone}` (sonra defter yeniden okunur). Reklam, günlük soru ve Sobi testi sandığı bu kipte de bellekte (`SandikGirdisi.bellekte`; akışlarının kendisi sahte).
- **Seri:** `submitStreakDay` (ortak `StreakSync.buildSubmitRequest`; hata sonrası 60 sn geri çekilme). Sahte servisin ders sonu +300 sn eki bu kipte YOK.
- **Kupa:** `submitCupResult` (gövdeyi kupa ekranı ortak koddan kurar); bellekteki puan sunucunun `newScore`'u olur.
- **Cüzdan:** sahte cüzdanın `degistir`'i → `updateUserWallet {keys, currency, reason, rollbackToken?}` (özelleştirme satın almaları, haritada anahtarla ders açma, yarış ileri sarma — Android'de hepsi applyKeyDelta/applyCurrencyDelta). Sobi ek testinin anahtarı Aşama D'den beri sunucuda (`startSobiExtraTest`).
- **Özelleştirme:** `FirebaseSahiplikServisi` — `users/{uid}/haveBead/{tip}` (`count`, `purchasedAt`; `colorFeatureActive`), `haveFrame/{tip}` (`purchasedAt`; `colorFeatureActive`), `abacusCustomization/state` (ortak `customizationData` + `updatedAt`); hepsi merge, zaman alanları `Timestamp`.
- **Lider tablosu: Aşama C'de KAPALI (30.11.2026: artık geçerli değil; bkz. baştaki tarihli satırlar): Release'de artık açık, DEBUG'da `-testEposta`/`-testSenaryo` varsa kapalı; gönderim hiç denenmedi.** `submitLeaderboardScore` kodu yazıldı (`FirebaseIlerlemeYazici.submitBestIfNeeded`) ama `FirebaseAyar.liderTablosuGonder = false`: test hesabının skoru gerçek kullanıcıların tablosuna satır eklemesin. **Açmak kullanıcı onayı ister** (tek satır, `Firebase/FirebaseYazim.swift`).
- **Otomatik doğrulama (DEBUG):** `-testSenaryo ders1` — okumalardan sonra kısım 1'in ilk dersinin sonuç akışı arayüze dokunmadan gerçek kod yolundan geçer (can → `abakusDersiBitti` → `sonucDevam` → yazımlar → sandık ekranı/openChest → `submitStreakDay`); her adım `[sorobit] firebase senaryo …`. Tekrar çalışınca Android'deki gibi sıradaki adım/tekrar oynama işlenir. Codemagic önce senaryo açılışını (40 sn, `build/firebase-senaryo.log`, `build/ekran-firebase-senaryo.png`), sonra senaryosuz açılışı (`build/firebase-deneme.log`, `build/ekran-firebase.png`; harita yazılan ilerlemeyi göstermeli) yapar.
- **Firebase kipinde hâlâ bellekte / yazılmayan (Aşama C2 sonrası; (30.11.2026: artık geçerli değil; bkz. baştaki tarihli satırlar): toplam süre yazımı, lider tablosu gönderimi, öğretici anketi ve Analytics artık gerçek):** mağaza ödemeleri (StoreKit; kapalı), ödüllü reklam (kapalı), toplam süre YAZIMI (`totalTimeSpent` / `dailyTimeSpent`; iOS'ta TimeTracker yok, profil yalnızca okur, bekleyen süre 0), geri bildirim (`feedback` add; kapsam dışı, yazılmaz), lider tablosu skor gönderimi (KAPALI), `lessonMilestones.sampleOp` (iOS ders ekranları örnek işlem tutmuyor), kırık kalp ve kart animasyonu durumu (Android'de de cihazda; burada bellekte), Sobi'nin sesli okuması, kural motoru mesajlarının oyu (`sobiFeedback` `local`; iOS'ta yok), öğretici anketi, Analytics. (Rozet, kupa geçmişi, lider tablosu okuma, günlük soru, anahtarla can, seri ödülü/dondurma, öğrenme süresi, sandık süresi, tekrar sandığı, Sobi testi sandığı ve profil Aşama C2'de gerçek oldu.)

**Aşama B (okuyan servisler ve hesap belgesi), `iosApp/Firebase/`:**

- `FirebaseKimlikServisi` (`KimlikServisi`): `mevcutOturum` (Auth + `users/{uid}`), `cikisYap` (signOut), `epostaKayitliMi` (`checkEmailRegistered`, ayrıştırma `AuthRules.parseEmailRegisteredResult`), `sifreIleGiris` (Android loginTeacher), `tekCihazVerisi`, `oturumuBuCihazaAl` (`SessionDeviceRules.claimUpdate`). OTP, Google, veli onayı, şifre sıfırlama ve `yarimKaydiSil` Aşama F'de bağlandı (yukarıda); Apple hâlâ hiçbir şey yazmadan hata verir.
- `FirebaseKullaniciKayitServisi` (`KullaniciKayitServisi`): `users/{uid}` get / set / update ve `userId ==` sorgusu. Kotlin kutuları Swift türlerine, `createdAt` ve `activeSessionUpdatedAt` ms'den `Timestamp`'e çevrilir (`FirebaseVeri`).
- `FirebaseOrtam`: girişten sonra `users/{uid}` dinleyicisi (cüzdan: `UserWalletFirestore.walletFromSnapshot` + `PlanStatus.effectivePlan`), `lessonProgress/{1…9}/items` (`GlobalLessonData.lessonItemsFromFirestoreDocs` + `stepCupIconKayittanTuret`), `streak/state` (`StreakSync.onDocumentRead`), `cupWayProgress/progress`, `cupPathRewards/progress`, `badgeProgress/state`, kupa kartı kilitleri (`CupPathLogic.isCardActive`); `FirebaseSezonSaati` (`getSeasonInfo` → `SeasonClock.onServerTime`). Okunanlar bugünkü bellek modellerine (SahteOrtam'ın cüzdanı, kupa/rozet depoları, `YonetimIlerlemeDeposu`, `SeriOrtak`) doldurulur; ekranlar değişmedi. Dinleyici çıkışta kaldırılır.
- Yönetici: `-ortam firebase` ile kimlik servisi `FirebaseKimlikServisi`; giriş → kabuk → okumalar. DEBUG'da `-testEposta/-testSifre` giriş ekranını atlar (bekleme → giriş → belge yoksa oluşturma → tek cihaz kararı → kabuk). Aşama A denemesi artık yalnızca `-firebaseDeneme` ile çalışır (sonunda çıkış yaptığı için).
- **Canlıya yazılanlar yalnızca:** belge yoksa `users/{uid}` (Android registerStudent alanları: `uid, userId, email, name, role=STUDENT, verified=false, first_tutorial_shown=false, createdAt, keys=1, currency=0`) ve tek cihaz alanları (`activeDeviceId`, `activeSessionUpdatedAt`). Belge oluşunca sunucu tetikleyicileri (`grantLaunchGiftOnSignup`, `mirrorPublicProfile`) kendiliğinden çalışır.
- Aşama B sonunda (Aşama C öncesi) bellekte olanlar: can (`energy_full_time` okunmuyor), mağaza ve ödeme, ders sonucu / sandık / kupa sonucu yazımı, seri gönderimi ve ödülleri (eşitleme bu kipte kapalı), kupa geçmişi (`cupHistory`) ve lider tablosu, profil ayrıntıları (avatar, süre, takip, `publicProfiles`), özelleştirme sahiplikleri, görevler, günlük soru, Sobi, öğretici anketi. Galeri ve sahte kip değişmedi.

**Aşama A:**

- `project.yml`: firebase-ios-sdk **11.15.0** (`exactVersion`, 11.x serisinin son sürümü), yalnızca `FirebaseAuth`, `FirebaseFirestore`, `FirebaseFunctions`; `OTHER_LDFLAGS`'e `-ObjC`. `GoogleService-Info.plist` `iosApp/iosApp/` altında, XcodeGen kaynaklarla pakete kopyalar; derleme adımı `.app` içinde olduğunu günlüğe yazar.
- İmza: `CODE_SIGNING_ALLOWED=NO` yerine ad hoc yerel imza (`CODE_SIGN_IDENTITY=-`, takım yok); Apple hesabı gerekmez. Amaç Auth'un anahtar zinciri hatasını (-34018) önlemek; yine çıkarsa deneme hatayı yazıp devam eder.
- Ortam seçimi `Yonetim/UygulamaOrtami.swift`: `-ekran <ad>` → galeri, Firebase hiç yapılandırılmaz; argümansız → (Aşama A'da sahte; 30.11.2026: artık gerçek Firebase, sahte yalnızca `-ortam sahte` ile); `-ortam firebase` → `FirebaseApp.configure()`. Bu satır eski: argümansız açılış artık da gerçek Firebase, sahte ortam yalnızca `-ortam sahte` ile.
- Deneme `Yonetim/YonetimFirebaseDenemesi.swift` (yalnızca DEBUG, Aşama B'den beri yalnızca `-firebaseDeneme` ile): `-testEposta <e> -testSifre <s>` varsa giriş → `users/{uid}` okuma (yalnızca alan adları) → `getSeasonInfo` (yalnızca anahtar adları) → çıkış; yoksa oturumsuz `getSeasonInfo` (`unauthenticated` beklenir). **Canlı veriye yazmaz.** E-posta ve şifre günlüğe yazılmaz.
- Codemagic: açılış gözleminden sonra `-ortam firebase -dil tr` açılışı; `IOS_TEST_EPOSTA` / `IOS_TEST_SIFRE` gizli değişkenleri tanımlıysa test hesabı eklenir (kullanıcı tanımlar). Aşama B'de 25 sn beklenir; çıktılar `build/firebase-deneme.log` (son 45 sn, `[sorobit] firebase …` satırları) ve `build/ekran-firebase.png` (kabuk/harita). xcodebuild süresi günlüğe yazılır ("xcodebuild bitti … sn").

**Firebase bağlanınca seri için gereken sözleşme** (sunucu zaten var, `functions/` değişmez): Firestore'da `users/{uid}/streak/state` belgesi okunur; yazım Cloud Function'larla yapılır: `submitStreakDay` (günleri gönderir, güncel durumu döndürür), `buyStreakFreeze` (seri dondurma satın alma), `claimStreakReward` (kilometre taşı ya da meydan okuma ödülü). İstek/yanıt alanlarının ayrıntısı `shared/src/commonMain/kotlin/com/sorobit/shared/seri/StreakSync.kt` başlığında. Hatırlatma bildirimi için sunucudaki `sendStreakReminders` FCM kullanıyor; iOS'ta APNs ayrıca kurulmalı.

### Ortak koda taşınması gerekenler

Şu an Swift'te kopya olarak duran ya da ortak kodda eski kalan şeyler; Android değişirse iki yerde güncellemek gerekir:

- **`LessonAdapterLogic.lessonBottomSheetState.fireAnimVisible`** hep false; Android'de ateş Lottie'si rekor satırının çocuğu, satır görünürken görünür (`recordText != null && !recordLayoutGone` karşılığı). Swift bu alanı okumuyor, ateşi rekor satırıyla birlikte çiziyor; yani davranış doğru, alan yanıltıcı. Dosya Türkçe metin ürettiği için çeviri oturumu bitmeden dokunulmadı.
- **`MagazaStil.gunlukAnahtarCanSiniri`** (5): sunucu sabiti `ENERGY_KEY_BUY_DAILY_LIMIT`, yalnızca sahte enerji servisinde kullanılıyor; Android istemcisinde karşılığı yok (sunucu bildiriyor), ortak koda alınacak bir istemci kuralı değil.

28.11.2026'da taşınanlar (Swift kopyaları silindi; Swift tarafı derlenmedi): kural paneli/kitabı (`abakus/LessonRulesLogic.kt`), ders içi rehber sayfaları ve açılma koşulları (`ders/GuideHelper.kt`), `SubscriptionCta` etiketi (`oyun/SubscriptionCta.kt`; mağaza ve plan ekranı `MagazaAbonelikCta` üzerinden), mağaza sabitleri güncel Android'e eşitlendi (`ShopFragmentLogic`: can bedeli 1, kart miktar/yedek fiyatları, Pro yedek fiyatı, yeni `SOBI_CREDIT_CARDS`; seri dondurma bedeli `StreakRules.FREEZE_COST_GOLD`), gün kimlikleri ortak koddan (`CupHistoryRepository.todayId`, `kupaCalendarDayId`). Silinen ölü kod: `CrystalBreakLogic`, `ChestResultLogic.animations`, `SonucEkraniKoprusu.animasyonlar/rastgeleAnimasyon`. `ServerRewards.CrystalOutcome` ölü DEĞİL: Android görev ödülü (`MissionRewardRevealDialogFragment` → `ServerRewards.openCrystal`) hâlâ kullanıyor; Firebase bağlanınca iOS'ta da gerekecek.

Gün kimliği notu: iki ayrı biçim var ve tek kurala inmez — `yyyy-MM-dd` (`CupHistoryRepository.todayId` = `StreakDays.dayId(…, 0)`; `submitCupResult` ve seri) ile `yıl-yılınGünü` (`kupaCalendarDayId`, Android `MissionsProgressStore.calendarDayId`; roket rozetinin günlük sayacı Firestore'a bu biçimde yazılıyor). İkisi de ortak kodda; Swift artık kendisi üretmiyor.

### Kullanıcıdan beklenenler

- **Apple Developer hesabı** (imzalama, TestFlight, App Store Connect için).
- **Kesin paket kimliği:** şu an geçici `com.sorobit.app`; Android'de `com.numigo.app`.
- **Firebase konsolunda iOS uygulaması** eklenmesi ve `GoogleService-Info.plist` dosyasının verilmesi.
- **App Store Connect ürünleri:**
  - Tüketilebilir: `gold_small`, `gold_medium`, `gold_large`, `keys_small`, `keys_medium`, `keys_large`, `sobi_credits_20`, `sobi_credits_50`, `sobi_credits_120`.
  - Abonelik: `pro_monthly`; isteğe bağlı `lite_monthly`.

## Derleme ve test (Windows)

PATH'teki Java 24 Gradle 8.9 ile çalışmaz; Android Studio'nun JDK'sı kullanılır:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"; cd ios; .\gradlew.bat :shared:allTests
```

Hızlı döngü için `:shared:jvmTest`. Sonuç satırı Türkçe yerelde "BUİLD SUCCESSFUL" çıkar; başarıyı çıkış koduyla anlayın.

## Neler kopyalandı

Kök paket `com.sorobit.shared`. Android yolları `app/src/main/java/com/example/app/` altındadır. Her ortak dosyanın başında geldiği Android dosyası yazılıdır; sınıf, fonksiyon ve alan adları eşleştirmeyi kolaylaştırmak için Android'dekiyle aynı tutuldu.

### `matematik` — soru üreteci (66 test)

| Ortak dosya | Android kaynağı |
|---|---|
| `MathOperationGenerator.kt` | `MathOperationGenerator.kt` — tamamı (66 açık fonksiyon), mekanik dönüşümle |
| `MathOperation.kt`, `BeadsBehavior.kt`, `RecordTimeUtils.kt` | aynı adlı dosyalar |
| `GlobalValues.kt` | `GlobalValues.kt` içindeki sayısal yardımcılar (`generateRandomNumber`, `randomNumberChangeToString`, `randomUniqueNumberStrings`, `digitRangeMin/Max`) |
| `BeadAnimation.kt` | `model/BeadAnimation.kt` — saf kısım (tür → görsel adı, yön, mesafe, süre) |
| `JavaRandom.kt`, `RastgeleKaynagi.kt` | Android karşılığı yok: `java.util.Random`'ın saf Kotlin kopyası ve enjekte edilebilir rastgele kaynak |

Doğrulama: özgün Android dosyası JVM'de referans olarak derlenip 231 durum × 400 tohum = **92.400 karşılaştırmada birebir aynı çıktı** verdi. Bu karşılaştırmadan üretilen 693 satırlık altın veri depoda (`AltinVeri.kt`) ve hem JVM'de hem Native'de doğrulanıyor.

Paket başlıklarındaki test sayıları JVM'de, 27.11.2026 eşitlemesinden sonraki değerlerdir (o günkü toplam 926; `baglanti` 44, `dersadim` 34, `matematik` 66, kök 1 ile birlikte). `seri/` ve `sobianaliz/` paketlerinin testleri bu başlıklarda sayılmadı; güncel toplam yukarıdaki "Ortak kod" bölümündedir.

### `ders` — ders kataloğu ve ilerleme (195 test)

| Ortak dosya | Android kaynağı |
|---|---|
| `LessonItem.kt` | `model/LessonItem.kt` — tamamı (ilk alan `stableId`: dersin kalıcı kimliği, ör. `p1_i04_unite_maratonu`) |
| `GlobalLessonDataKatalog.kt` | `GlobalLessonData.createLessonItems` — 9 part, 169 item; betikle üretildi. Android ders adlarını ve ipuçlarını artık `strings_lessons.xml`'den okuyor; betik bunları varsayılan (Türkçe) metinle yerine koyar. Her item `stableId` taşır. |
| `GlobalLessonData.kt` | `GlobalLessonData.kt`'nin geri kalanı (varsayılanlar, Firestore alanları ↔ model, `updateLessonItem`, backfill, tamamlanma yüzdesi, `stableId` ile doküman yolları ve konum anahtarlı eski dokümanlardan taşıma planı, öğretmen kilit açmaları) + `LessonDataManager.kt` anahtarları |
| `LessonProgressMerge.kt`, `ChestTypeProgressHelper.kt`, `LessonManager.kt` | aynı adlı dosyalar — tamamı |
| `GuidePanelData.kt` | `model/GuidePanelData.kt` + `MapFragment.showGuidePanel` verisi |
| `GuideHelper.kt` | `GuideHelper.kt` (`getGuideContentsForNumber`, `GuideShowTracker` sınırı) + `AbacusFragment` / `BlindingLessonFragment` rehber açılış koşulları ve `optimizeBeadIdsForReverse` |
| `LessonSuccessRateRepository.kt` | kullanıcı adım durumu (`users/{uid}/lessonSuccessRateState`, `stableId` anahtarlı; eski konum anahtarlı yoldan okuma), analitik kararları. Android'de genel başarı oranı toplamları artık istemcide hesaplanmıyor. |
| `ChestFragmentLogic.kt` | `ChestFragment.kt` — `updateMapProgress`, kilit açma, `changeCupIcon` |
| `LessonResultLogic.kt` | `LessonResult.kt`, `LessonResultFalse.kt`, `ChestResult.kt` hesapları |
| `LessonAdapterLogic.kt` | `LessonAdapter.kt`, `RaceAdapter.kt` — alt panel durumu, enerji kararı, açılacak ekran |
| `MapFragmentLogic.kt` | `MapFragment.kt` (sabit başlık, `resolveLessonOperationsId`), `MarathonGuideStore.kt` uygunluk kuralı |
| `LessonMilestoneRules.kt` | `LessonMilestones.kt` → `LessonMilestoneRules` sandık süresi kısmı (`ChestTimes`, `chestUpdate`, %80 eşiği; `sampleOp` yok) |

Katalog, Android dosyasını bağımsız bir ayrıştırıcıyla okuyan betikten üretilmiş sabit beklentilerle doğrulanıyor (part başına adet, tür dağılımı, 23 alanın parmak izi).

### `dersadim` — ders adımı → soru listesi (34 test)

| Ortak dosya | Android kaynağı |
|---|---|
| `LessonOperations.kt` | `MapFragment.kt` companion: `getLessonOperations`, `getLessonOperationsBlinding`, iki `resolve*` — 69 + 55 dalın tamamı, mekanik dönüşümle (güncel Android'de 18 dalı kaldırıldı, 17 ve 1013 değişti) |
| `UploadLessonDataLogic.kt` | `AbacusFragment.uploadLessonData`, `BlindingLessonFragment.uploadLessonData` |

Altın veri (`DersAdimAltinVeri.kt`): değişen 17 ve 1013 dallarının tohumlu özetleri, Android referansı JVM'de çalıştırılamadığı için çıkarıldı; bu iki dal yapısal testle (soru sayısı, basamak) sınanıyor. Metinleri Android `MapFragment.kt` ile satır satır aynı (27.11.2026'da elle karşılaştırıldı).

### `kupa` — kupa, rozet, sezon, lider tablosu (149 test)

| Ortak dosya | Android kaynağı |
|---|---|
| `CupRuleEngine.kt` | `CupRuleEngine.kt` — tamamı |
| `CupScoreService.kt`, `CupPathRewardRepository.kt`, `CupPathLogic.kt` | `CupScoreService.kt` (kupa sonucu sunucuda yazılır: `submitCupResult` yükü), `CupPathRewardRepository.kt` (kupa yolu sandıkları), Kupa Yolu paneli kuralları |
| `CupRepositories.kt` | altı `*CupRepository.kt` — alanlar, yollar, skor güncelleme hesabı |
| `CupHistoryRepository.kt`, `CupHistoryLogic.kt` | `CupHistoryRepository.kt`, `CupHistoryFragment.kt` |
| `BadgePrecalcHelper.kt`, `CupFragmentLogic.kt`, `KupaZaman.kt` | `BadgePrecalcHelper.kt`, `CupFragment.kt`; gün kimliği yardımcıları |
| `rozet/BadgeProgressEngine.kt`, `rozet/BadgePieceLeaderboardSync.kt` | aynı adlı dosyalar — tamamı |
| `rozet/BadgeProgressFirestore.kt` | `BadgeProgressFirestore.kt` — alanlar, doküman ↔ model, transaction gövdeleri, kademe atlama zincirleri |
| `rozet/BadgeFragmentLogic.kt`, `rozet/BadgeDetailLogic.kt`, `rozet/BadgeAnimMode.kt` | `BadgeFragment.kt`, `BadgeDetailFragment.kt` içindeki hesap ve metin tabloları |
| `rozet/FishingStreakPeriod.kt` | `DailyQuestionPeriod.kt` içinden rozetin kullandığı altı fonksiyon (aşağıdaki "yinelenen kod" notuna bakın) |
| `sezon/SeasonClock.kt`, `sezon/SeasonLeaderboardRewardPayloads.kt` | aynı adlı dosyalar — tamamı |
| `sezon/LessonLeaderboardRepository.kt`, `sezon/RecordLogic.kt` | `LessonLeaderboardRepository.kt`, `RecordFragment.kt`, `RecordLeaderboardAdapter.kt`. Tahta kimliği artık `part_{p}_lesson_{stableId}_season_{s}` (liste konumu değil); fotoğraf yerine `publicProfiles` avatarı. |

### `oyun` — günlük soru, görevler, sandık, enerji, cüzdan (200 test)

| Ortak dosya | Android kaynağı |
|---|---|
| `DailyQuestionChallenge.kt`, `DailyQuestionPeriod.kt`, `DailyQuestionPoolBuilder.kt` | aynı adlı dosyalar — tamamı |
| `DailyQuestionRepository.kt`, `DailyQuestionStores.kt` | `DailyQuestionRepository.kt`, iki `DailyQuestion*Store.kt`, `TasksFragment.kt` kart kuralları |
| `MissionQuestCatalog.kt`, `MissionsProgressStore.kt` | aynı adlı dosyalar — tamamı |
| `MissionUiLogic.kt` | `MissionsFragment.kt`, `MissionChestRewardFragment.kt`, `MissionProgressLayout.kt` hesapları |
| `ChestCrystalPolicy.kt`, `NewChestLogic.kt`, `ChestResultLogic.kt` | `ChestCrystalPolicy.kt`, `NewChestFragment.kt`, `ChestResult.kt` |
| `EnergyManager.kt`, `ServerEnergy.kt`, `ServerRewards.kt`, `UserWalletFirestore.kt`, `TimeTracker.kt`, `BillingCatalog.kt` | aynı adlı dosyalar |
| `AgeConsentManager.kt`, `AppRatingManager.kt`, `AdRules.kt`, `GuideStores.kt` | `AgeConsentManager.kt`, `AppRatingManager.kt`, `AdManager.kt`, `MarathonGuideStore.kt`, `FirstTutorialShownStore.kt` — kural kısmı |
| `SubscriptionCta.kt` | `SubscriptionCta.kt` — deneme günü → düğme metni anahtarı |
| `PlanStatus.kt`, `TrustedClock.kt` | `PlanStatus.kt`, `TrustedClock.kt` + `TrustedClockRules.kt` — saf kısım |
| `OyunKeyValueStore.kt`, `OyunSaat.kt`, `OyunBagimliliklari.kt` | Android karşılığı yok: SharedPreferences karşılığı arayüz, saat, geçici bağımlılık türleri |

### `abakus` ve `model` (185 test: abakus 133, model 52)

| Ortak dosya | Android kaynağı |
|---|---|
| `abakus/AbacusBeadController.kt` | `abacus/AbacusBeadController.kt` — tamamı; görünüm yerine `AbacusBeadHost` arayüzü |
| `abakus/AbacusBeadMetrics.kt`, `abakus/AbacusPreferences.kt` | aynı adlı dosyalar (katalog, varsayılan renkler, anahtar adları) |
| `abakus/AbacusBeadRenderer.kt`, `abakus/AbacusFrameRenderer.kt` | aynı adlı dosyalar — renk eşlemeleri ve piksel değiştirme algoritması (çizim değil) |
| `abakus/AbacusCustomizationFirestore.kt`, `abakus/AbacusPurchases.kt` | `AbacusCustomizationFirestore.kt`, `BeadPurchaseFirestore.kt`, `FramePurchaseFirestore.kt`, `AbacusCustomizationFragment.kt` fiyat/stok kuralları, `AbacusSoundPlayer.kt` ses seçimi |
| `abakus/AbacusLessonLogic.kt` | `AbacusFragment.kt`, `AbacusPracticeFragment.kt` — cevap doğrulama, sayaç, puan, ders sonu yönlendirmesi |
| `abakus/BlindingLessonLogic.kt` | `BlindingLessonFragment.kt` — cevap doğrulama, kupa deltası, sayı dizisi durum makinesi |
| `abakus/LessonRulesLogic.kt` | `AbacusFragment.kt`, `BlindingLessonFragment.kt`, `abacus/LessonRulesPanel.kt`, `model/RulesFragment.kt` — kural paneli tablosu, kitap/değnek düğmeleri, kitabın tabloları ve bölücüleri |
| `model/StudentQuestion.kt`, `model/MessageReport.kt` | `model/StudentQuestion.kt`, `model/MessageReport.kt`, `model/RestrictedUser.kt`, `UserAskQuestionRestriction.kt`, `NotificationFragment.kt` yazımları |
| `model/AuthRules.kt` | `auth/AuthManager.kt`, `RegisterActivity.kt`, `LoginActivity.kt`, `EditProfileFragment.kt`, `OtpVerificationFragment.kt` — doğrulama kuralları, kullanıcı dokümanı alanları, Cloud Function adları ve gövdeleri |
| `model/SessionDeviceRules.kt` | `SessionDeviceManager.kt`, `AccountDeletionHelper.kt`, `MyFirebaseMessagingService.kt`, `AddFriendFragment.kt`, `FollowersFollowingFragment.kt` |

### `baglanti` — paketler arası köprüler (44 test)

Paketler birbirinden bağımsız kopyalandığı için bazıları komşu türlerin küçük yerel kopyalarını tanımladı. `PaketKopruleri.kt` bunları asıl türlere bağlar: günlük soru havuzu → `MathOperationGenerator`, `LessonItem` → `OyunLessonItem`, kupa dersi → part 9 yer tutucusu. `KorDersKoprusu.kt`, `SonucEkraniKoprusu.kt`, `GorevGunlukSoruKopruleri.kt` Swift ekranları için çağrı sırasını tek yerde toplar.

### `profil` (57 test)

`ProfileFragmentLogic.kt`: `ProfileFragment.kt` ve ilgili ekranların saf hesapları (kaynak listesi dosya başında). Rozet kademe tablosu artık `kupa/rozet/BadgeProgressEngine.levelSpec`'e delege edilir (tek tablo).

## Android'den bilinçli farklar

- `Log` ve teşhis çağrıları kaldırıldı.
- `R.drawable.x`, `R.string.x`, `R.color.x` → kaynak adını taşıyan String (`"x"`). iOS tarafı bunları Asset Catalog adlarına eşler.
- Firestore, SharedPreferences, Handler, Cloud Functions çağrıları taşınmadı. Mantık saf fonksiyona ayrıldı; G/Ç arayüz olarak bırakıldı (`LessonProgressSink`, `MissionCloudGateway`, `EnergyPlatform`, `TimeTrackerPlatform`, `ServerRewards.ChestCaller`, `DailyQuestionChallengeCache`, `OyunKeyValueStore`, `AbacusPrefsStore`, `AbacusBeadHost`). Koleksiyon yolları, alan adları ve Cloud Function adları sabit olarak korundu.
- "Şimdi", saat dilimi, sezon numarası ve `globalPartId` gibi genel durumlar parametre oldu (varsayılanlar Android davranışını verir).
- `DocumentSnapshot` → `Map<String, Any?>`. Android'de tipi uyuşmayan alan istisna atar; ortak kodda varsayılana düşer.
- Rastgelelik enjekte edilebilir (`RastgeleKaynagi.rastgele`); varsayılanı tohumsuzdur. Bu nesne iş parçacığı güvenli değildir.
- `LessonItem.stableId` varsayılanı `""` (Android'de varsayılansız zorunlu alan). Katalogdaki her item dolu `stableId` taşır; boş değer yalnızca testlerde ve elle kurulan item'larda görülür. Boş `stableId`'li derste liderlik gönderimi atlanır (Android'deki `lessonKey.isBlank()` kapısı).
- Ders metinleri Android'de `strings_lessons.xml`'den yerelleştirilir; ortak katalog Türkçe metni sabit taşır (`GlobalLessonData.localizeLessonText` şimdilik metni olduğu gibi döndürür).

## Atlananlar ve nedenleri

| Ne | Neden |
|---|---|
| **Sobi sohbeti** | Sonradan alındı (28.11.2026): istemci mantığı `sobisohbet/` paketinde, ekran `iosApp/SobiSohbet/`te; sunucu çağrısı protokolün arkasında; Firebase kipinde gerçek servis bağlandı ve doğrulandı (Aşama D), sahte yalnızca `-ortam sahte` kipinde. |
| Sobi hata analizi kural motoru, kural paneli/kitabı, ders içi rehber | Sonradan alındı (28.11.2026): analiz `sobianaliz/` paketinde; kural ve rehber mantığı Swift'te kopya (bkz. "Ortak koda taşınması gerekenler"). Yapay zekâya bağlı kısımlar (Sobi sohbeti) sonradan yazıldı ve Firebase kipinde gerçek. |
| Günlük Sobi testi | Yazıldı (`shared/.../sobitest` ve `iosApp/SobiTest/`); akışı doğrulanmadı. |
| `TutorialFragment.kt` (17 bin satır) | Taşındı (27.11.2026): içerik (%77) betikle üretilen veri, geçişler saf kural (`ogretici/`); görünüm Swift'te (`iosApp/Ogretici/`, 12. derlemede derlendi). Sobi düğmeleri/dürtmeler, ölçüm ve anketler 28.11.2026'da eklendi (`ogretici/OgreticiOlcum.kt`). Atlananlar: Sobi sohbet ekranı (ayrı iş), ipucu paneli ve öğretmene sor (Android'de de kapalı). |
| `NotificationFragment.kt`, `QuestionChatFragment.kt`, `CreateQuestionFragment.kt` sorgu/sekme akışları | Yalnızca modeller ve yazım kuralları alındı; akış Firestore dinleyicilerine bağlı. |
| Yerel önbellek JSON ayrıştırması (ders önbelleği, günlük soru önbelleği) | JSON kütüphanesi eklenmedi. Biçim belgelendi; günlük soru önbelleği arayüze çevrildi. Aşama 2'de kotlinx-serialization eklenirse yazılır. |
| `LessonProgressDiag.kt` ve diğer `*Diagnostics` dosyaları | Tamamı log; hesap yok. |
| Çizim, animasyon, ses, bitmap önbelleği | Platform işi. Sabitler, geometri ve seçim kuralları taşındı. |
| AdMob, UMP, Play Billing, Play Review, FCM çağrıları | Platform SDK'ları. Kurallar ve kimlikler taşındı. |
| Tavşan boncuğu çizimi | `BeadType`'ta yok; yalnızca renk tercihleri taşındı. |

## Bilinen açık noktalar

1. **`stepCupIcon` alanı iki platform arasında uyumsuz.** Android bu alana Firestore'da `R.drawable` tam sayı kimliğini yazıyor; bu sayı derlemeden derlemeye değişebilir ve iOS'ta anlamsızdır. Ortak kod kaynak adını (String) kullanır: iOS Android'in yazdığı sayıyı çözemez, Android de iOS'un yazdığı String'i yok sayar (çökmez, rekordan yeniden türetir). Geçici çözüm olarak `GlobalLessonData.stepCupIconKayittanTuret` görseli rekordan türetir. Kalıcı çözüm Android'in de kaynak adı yazmasıdır; bu Android'e dokunmayı gerektirdiği için karar sizde.
2. **Renk dönüşümleri cihazla karşılaştırılmadı.** `Color.HSVToColor` / `colorToHSV` karşılıkları Skia formüllerinden hafızadan yazıldı; testler elle hesaplanan değerlerle tutarlı ama gerçek Android çıktısıyla doğrulanmadı. Özelleştirilmiş boncuk renkleri iOS'ta bir ton farklı çıkabilir.
3. **Altın veri yalnızca `matematik` ve `dersadim` için var.** Diğer paketlerde beklenen değerler Android kodu okunarak elle türetildi; Android'de çalıştırılıp karşılaştırılmadı.
4. **Saat dilimi testleri yalnızca UTC ve sabit +03:00 ile yapıldı.** Yaz saati uygulayan bölgeler denenmedi (Türkiye için sorun değil; İngilizce/Endonezce pazarlar için bakılmalı).
5. **Yinelenen kod:** `kupa/rozet/FishingStreakPeriod.kt`, `oyun/DailyQuestionPeriod.kt`'in altı fonksiyonunu ayrıca içerir; `ChestTypeProgressHelper` hem `ders` hem `oyun` paketinde var. Davranış aynı, birleştirilmeleri temizlik işidir.
6. **Ortak kod çok iş parçacıklı kullanım için tasarlanmadı** (`RastgeleKaynagi`, `SeasonClock` dinleyici listesi, eski `object` durumları). iOS'ta ana iş parçacığından kullanılmalı.

## Android'de göze çarpan davranışlar

Kopyalama sırasında fark edildi. **Hepsi ortak kodda aynen korundu** ve testlerle sabitlendi; Android'de düzeltilirse burada da düzeltilmeli. Yayını etkileyebilecek olanlar:

- **Günlük soru seçimi:** `dailyStableIndex` adına rağmen "TEST MODU" notuyla tamamen rastgele seçiyor.
- **Puanlama isteği:** eşik "en az 1 ders" ("for testing" notuyla).
- **Yaş onayı:** rıza yaşını geçen herkes (yetişkinler dahil) `TEEN` sayılıyor.
- **Part 1, "10'luk Toplama - 3 Basamaklı":** adımlar 28–30, ama tabloda 29 ve 30 dalı yok; üç adım da 28'in soru setine çözülüyor (aynı tür sorular üç kez).
- **Kupa aralıkları:** `CupRuleEngine.RANGES` içinde 2400..2499 iki kez tanımlı; sonraki aralıklar bir kaymış olabilir. `BLINDING_MULTIPLICATION_RANGES` ilk satırı `3000..999999`, altındakileri gölgeliyor.
- **Takip:** `FollowersFollowingFragment` geri takipte adları çapraz yazıyor (`AddFriendFragment`'in tersi).
- **Hesap silme:** `haveBead` / `haveFrame` alt koleksiyonlarını silmiyor.
- **Bölme:** `AbacusFragment.stepAnswerAlgorithm` "/" işlecinde beklenen cevabı her zaman 1 alıyor.
- **Uzun çıkarma dizileri:** dört üreteç ara toplam eksiye düşünce çöküyor; bugünkü çağrılarda (3–4 sayı) tetiklenmiyor.
- **Rozet metinleri:** VOLCANO metni "Kasırga rozetini" diyor; "Keçi"/"Keço", "Şaho"/"Karti" tutarsız.
- **Giriş hataları:** Google giriş hata mesajları kullanıcıya SHA-1 parmak izi ve Logcat yönlendirmesi gösteriyor.

Tam liste ilgili ortak dosyaların başlık yorumlarında ve testlerde.

Güncel Android'de (27.11.2026) düzeldiği için listeden çıkarılanlar: ders şablonunda kilitsiz dersler ve bitmiş 14 sandık (artık hiçbir sandık bitmiş gelmiyor), geçiş reklamında Google test kimliği (yayın sürümünde gerçek birim; test kimliği yalnızca hata ayıklama derlemesinde), roket rozetinin iki ayrı kademe tablosu, boncuk renk özelliği satın almasında kayıt başarısız olunca para iadesi yapılmaması. Ders geçme eşiği de değişti: abaküs dersi ve kör ders (part 4–5) için %10/%50 yerine %75.

## `tools/`

- `ders-katalog/uret.js`, `testuret.js`: Android `GlobalLessonData.kt` ve `values/strings_lessons.xml`'den `GlobalLessonDataKatalog.kt` ve test beklentilerini üretir. Android kataloğu değişince yeniden çalıştırılır.
- `ders-katalog/ozet.js`: katalog + dal listesinden `DersAdimAltinVeri.kt` içindeki katalog özetini (`ALTIN_KATALOG_OZET`) üretir.
- `ders-adim/uret.js`, `altin.js`: `MapFragment.kt`'den `LessonOperations.kt` ve altın veriyi üretir.

`matematik` altın verisini üreten düzenek özgün Android dosyasının bir kopyasını içerdiği için depoya konmadı; yeniden gerekirse `MathOperationGenerator.kt` JVM'de referans olarak derlenip tohumlu kaynakla karşılaştırılır (yöntem `AltinVeriTest.kt` başlığında).

## Aşama 2: kararlar ve kalan işler

Aşama 2'nin ekran işi yukarıdaki "Durum" bölümündedir. Aşağıda önce karar öncesi seçenekler (26.11.2026'da karara bağlandı, sonuçları "Verilen kararlar"da), sonra platform konuları var. Firebase uygulandı (Aşama A–F ve E, yukarıda); StoreKit ve Apple ile giriş henüz **uygulanmadı**, o bölümler plandır.

### Karar öncesi seçenekler

1. **Firebase'e nasıl bağlanılacağı.** İki yol var:
   - *Swift tarafında Firebase iOS SDK* (öneri): ortak koddaki arayüzleri (`LessonProgressSink` vb.) Swift uygular. Resmî SDK, en az sürpriz; bedeli Swift'te Map ↔ Firestore yapıştırma kodu.
   - *Kotlin tarafında GitLive firebase-kotlin-sdk*: G/Ç de ortak kodda olur ama üçüncü taraf sarmalayıcıya bağlanılır ve CocoaPods/SPM kurulumu karmaşıklaşır.
2. **`stepCupIcon` uyumsuzluğu** (yukarıda 1. açık nokta): Android'de kaynak adı yazmaya geçilecek mi, yoksa iOS hep rekordan mı türetecek?
3. **Kids kategorisi mi, 4+ genel kategori mi.** En çok şeyi etkileyen karar; aşağıya bakın.
4. **App Store ürün kimlikleri.** `BillingCatalog` Play kimliklerini taşıyor (güncel Android'de yeniden adlandırıldı: `gold_small` …); aynı kimlikler App Store'da kullanılırsa sunucu kataloğu değişmez.
5. **Hesaplar platformlar arası ortak mı.** Ortaksa cüzdan, satın alınan boncuklar ve enerji iki mağazadan beslenir; sunucu doğrulaması iki makbuz türünü de tanımalı.

### Verilen kararlar (26.11.2026)

1. **Firebase:** Swift tarafında resmî Firebase iOS SDK. Ortak kod yalnızca kuralları hesaplar, okuma/yazmayı Swift yapar.
2. **`stepCupIcon`:** iOS hep rekordan türetir; Android'e dokunulmaz. Ortak hesap kararı (5) nedeniyle, iOS'un yazdığı kayıtların Android'de nasıl göründüğü ayrıca denenmeli.
3. **Kategori:** 4+ Eğitim; Kids kategorisi değil. Analitik, reklam ve sosyal özellikler Android'deki gibi kalır, yaş/rıza ekranı korunur.
4. **Ürün kimlikleri:** App Store'da Play ile aynı kimlikler kullanılır (`BillingCatalog`; liste "Kullanıcıdan beklenenler" bölümünde).
5. **Hesaplar:** ortak. iOS aynı Firebase projesine bağlanır; sunucudaki satın alma doğrulamasına App Store makbuzu eklenmesi gerekir (`functions/` değişikliği, ayrı iş).

### SwiftUI ekranları

- Yazılmış ekranların listesi ve kalanlar "Durum (28.11.2026)" bölümündedir; sıradaki işler günlük Sobi testi ve yarış panelinin akışlarının doğrulanması, akış denetimi bulgularının giderilmesi ve ses/animasyon/dokunma doğrulamasıdır (gerçek cihazda). Sobi sohbetinin gerçek servisi Firebase kipinde bağlandı ve doğrulandı.
- Abaküs ekranı en riskli parça (yazıldı, dokunma hissi cihazda denenmedi): `AbacusBeadController` saf durum makinesi olarak hazır, `AbacusBeadHost` arayüzünü SwiftUI/UIKit tarafı uygular. Sürükleme hissi için UIKit jest tanıyıcıları SwiftUI jestlerinden daha öngörülebilir.
- `TutorialFragment` veriyle sürülen yapıya çevrildi (adım listesi + boncuk hareketleri, ortak Kotlin'de; bkz. `docs/OGRETICI_PLANI.md`). Böylece ileride Android da aynı veriyi kullanabilir.
- Görseller: ortak kod kaynak adlarını String olarak veriyor. Android `res/drawable` içindeki vektörler SVG/PDF'e çevrilip aynı adlarla Asset Catalog'a konursa eşleme tablosu gerekmez.
- Lottie animasyonları lottie-ios (`lottie-spm` paketi) ile bağlandı; `iosApp/Lottie/` altında 43 dosya var. Ders sonu rastgele Lottie'leri güncel Android'de kalktığı için silindi; kristal ekranı da silindi.
- Metinler: şu an Android `strings.xml`'den üretilen `tr.lproj` (3609 anahtar) kullanılıyor; `Localizable.xcstrings`'e geçilmedi. Dil sırası planı (İngilizce → Endonezce) burada da geçerli; ortak kodda Türkçe sabit metinler var (rozet açıklamaları artık Android anahtarıyla çevriliyor; kupa motivasyon metinleri iOS'ta kullanılmıyor), Endonezce öncesi kalanların anahtarlara taşınması gerekir.
- Swift'ten Kotlin çağırmayı rahatlatmak için SKIE eklentisi düşünülebilir (sealed class, varsayılan parametre, Flow desteği). Zorunlu değil.

### Codemagic

**Durum (28.11.2026):** depo kökündeki `codemagic.yaml` içinde iki iş akışı var. İlki `ios-shared-test`: ilk çalıştırması (26.11.2026, commit `d90149c`, Mac mini M2, 10 dk 4 sn) yeşil bitti; ortak kod gerçek iOS hedefinde derlendi, simülatör testleri geçti, cihaz framework'ü bağlandı. Webhook 26.11.2026'da henüz eklenmemişti; sonrası doğrulanmadı, derlemeler elle başlatılıyordu. Yaptıkları: JVM testleri → `:shared:iosSimulatorArm64Test` → `:shared:linkDebugFrameworkIosArm64`. İmzalama ve Apple hesabı gerektirmez. `claude/sorobit-ios-*` dallarına push'ta tetiklenir diye tanımlanmıştı (30.11.2026: artık geçerli değil; bkz. baştaki tarihli satırlar): push derleme tetiklemez, derlemeler elle başlatılır. Derlemeler ikinci Codemagic hesabında; iş akışları `ios-app-build` (galerili tam, ~28 dk) ve `ios-app-hizli` (galerisiz, ~12–17 dk).

İkinci iş akışı `ios-app-build` (yalnızca elle başlatılır): `ios/iosApp/project.yml` dosyasından XcodeGen ile Xcode projesini üretir, uygulamayı imzasız olarak simülatör için derler, simülatörde açıp açılış ekranının görüntüsünü (`ekran.png`) ve `-ekran <ad>` ile açılan 83 galeri ekranının görüntülerini (`ekranlar/*.png`) derleme çıktısı olarak bırakır (ad sayısı `codemagic.yaml` içindeki `for AD in` döngüsünden sayıldı). Paket kimliği `com.sorobit.app` geçicidir. İlk çalıştırma (26.11.2026, commit `12d631e`, o zaman tek ekranlı iskelet) ilk denemede geçti; derleme 3 dk 16 sn sürdü. Son doğrulanmış çalıştırma 14. derleme (commit `f160be9`, 0 hata, 83 ekran görüntüsü). Simülatörün ilk açılışı ~3 dakika sürüyor, galeri adımı da ad başına 5 sn beklediği için uzun sürer. Önbellek iki iş akışından da çıkarıldı: kapanışta yüklenmesi 5 dakikadan uzun sürüyordu.

Kurulum (bir kez, hesap sahibi yapar):

1. codemagic.io'da GitHub ile oturum açılır, bu depo uygulama olarak eklenir.
2. Uygulama ayarlarında yapılandırma olarak `codemagic.yaml` seçilir.
3. Otomatik tetikleme için sağ kenardaki *Webhooks → Create webhook* tıklanır.
4. İlk çalıştırma elle: *Start new build* → dal `claude/sorobit-ios-phase-1-b59a74`, iş akışı *iOS ortak kod testleri*.

- Mac olmadığı için derleme, imzalama ve TestFlight yüklemesi Codemagic'te yapılır. Ücretsiz katman ayda 500 dakika macOS M2 verir; bir iOS derlemesi 10–20 dakika sürer.
- İş akışı: `ios/` içinde `./gradlew :shared:assembleSharedXCFramework` (ya da Xcode derleme aşamasında `embedAndSignAppleFrameworkForXcode`) → `xcodebuild` → TestFlight.
- `ios-shared-test` bu iş için kuruldu (Aşama 1 kodu iOS hedefinde derlendi, o günkü testler geçti). Güncel koddaki testlerin (JVM 1056) iOS hedefinde geçtiği henüz gösterilmedi.
- İmzalama için App Store Connect API anahtarı Codemagic'e girilir (otomatik imzalama); sertifikayı elle üretmek için Mac gerekmez.
- Tetikleyici yalnızca `ios/**` değişikliklerine bağlanmalı ki Android commit'leri dakika harcamasın.
- Mac olmadan Xcode proje dosyasını elle yazmak hataya açık; proje XcodeGen (`project.yml`) ile tanımlanıp Codemagic'te üretilirse Windows'tan yönetilebilir.
- Simülatör/cihaz olmadan arayüz hatası ayıklamak yavaş olur (şu an tek geri bildirim derleme çıktısı ve durağan görüntüler). Kiralık bulut Mac ya da ikinci el bir Mac mini seçeneği hâlâ değerlendirilmedi.

### Apple ile giriş

- App Store kuralı 4.8: üçüncü taraf girişi (Google) sunan uygulama, eşdeğer gizlilik sağlayan bir seçenek de sunmalı; pratikte bu Apple ile giriş demek. Yalnızca e-posta/parola sunulursa zorunlu değil.
- Firebase Auth Apple sağlayıcısını destekliyor. `AuthRules.kt`'teki kullanıcı dokümanı alanları ve Cloud Function gövdeleri hazır; Apple için yeni bir sağlayıcı değeri ve "e-postayı gizle" (relay adresi) durumu eklenmeli.
- Kullanıcı Apple'da e-postasını gizlerse öğretmen/veli iletişimi relay adresine gider; kurs/sınıf akışında e-postaya dayanan yerler gözden geçirilmeli.
- Hesap silme (kural 5.1.1(v)) uygulama içinden yapılabilmeli ve Apple token'ı iptal edilmeli. Android'deki hesap silme kuralları taşındı (`SessionDeviceRules.kt`); `haveBead`/`haveFrame` eksikliği iOS'ta da geçerli.
- Kids kategorisinde Apple ile giriş kullanılabilir; Google ile giriş üçüncü taraf SDK ve veri paylaşımı nedeniyle sorun çıkarabilir.

### StoreKit

- StoreKit 2 (async/await) kullanılmalı; iOS 15+ yeterli.
- Android'de ödül ve cüzdan sunucuda yönetiliyor (`ServerRewards`, `UserWalletFirestore`). Aynı desen korunmalı: satın alma sonrası imzalı işlem (JWS) bir Cloud Function'a gönderilir, cüzdan sunucuda güncellenir. Bu, `functions/` tarafında App Store doğrulaması için yeni bir fonksiyon gerektirir (Aşama 1'de `functions/`'a dokunulmadı).
- Ürünler App Store Connect'te ayrıca tanımlanır: tüketilebilir `gold_small/medium/large`, `keys_small/medium/large`, `sobi_credits_20/50/120`; abonelik `pro_monthly`. Uygulamadaki mağaza şimdilik sahte; StoreKit çağrısı yazılmadı. App Store Server Notifications v2 iade/iptal için bağlanmalı.
- Android'deki "Firestore yazımı başarısız olursa para iade edilmiyor" durumu iOS'ta gerçek para için tekrarlanmamalı: işlem sunucu onayından sonra `finish()` edilmeli.
- Ödüllü reklamla verilen ödüller StoreKit kapsamında değil ama Kids kategorisinde reklam kısıtlarına takılır.

### Kids kategorisi kısıtları

Kids kategorisi (kural 1.3 ve 5.1.4) seçilirse:

- **Üçüncü taraf analitik ve reklam yasak ya da çok sınırlı.** Kişisel veri, cihaz kimliği ya da konum üçüncü tarafa gönderilemez. Firebase Analytics/GA4, AdMob ve Crashlytics bu haliyle sorun çıkarır. Reklam ancak insan incelemesinden geçen, bağlamsal, çocuklara uygun ağlarla olabilir; IDFA kullanılamaz.
- **Ebeveyn kapısı zorunlu:** satın alma, dış bağlantı, destek/iletişim ve uygulamadan çıkaran her şeyin önünde.
- Kategori seçildikten sonra uygulama o kategoride kalmak zorunda; geri dönüş pratikte yeni uygulama demek.
- Sosyal özellikler (takip, arkadaş arama, öğretmene soru/sohbet, kullanıcı raporlama) Kids kategorisinde ağır incelemeye girer.
- ABD'de COPPA, AB'de GDPR-K ayrıca geçerli. `AgeConsentManager`'daki ülke bazlı rıza yaşı tablosu taşındı ve kullanılabilir.

**Değerlendirme:** bugünkü gelir ve ölçüm yapısı (AdMob, GA4, sosyal özellikler) Kids kategorisiyle çatışıyor. Kids kategorisine girmeden, Eğitim kategorisinde 4+ yaş derecesiyle yayınlamak en az değişiklik gerektiren yol; bedeli App Store'un "Çocuklar" sekmesinde görünmemek. Hedef kitle çocuk olduğu için Apple yine de çocuklara yönelik uygulama kurallarını (reklam içeriği, ebeveyn kapısı) uygulayabilir; ebeveyn kapısı her iki durumda da eklenmeli. Kids seçilirse reklamsız/analitiksiz ayrı bir yapılandırma gerekir ve reklam geliri iOS'ta büyük ölçüde düşer.
