# Ünite sonu ustalık döngüsü — tasarım taslağı (04.12.2026)

Durum (05.12.2026): **onaylandı ve uygulandı** (9. bölümdeki bütün öneriler ve varsayılanlar; uygulama notları 10. bölümde). Commit yok. İlk sürüm: kuralsız toplama ünitesi (`p1_i05`–`p1_i10`, maraton `p1_i10_unite_maratonu`).
**Güncel davranış 11. bölümde** (telefon denemesinden sonra seviye, yıldız ve merdiven kuralları değişti). 2–8. bölümler taslak hâliyle duruyor; dosya:satır numaraları uygulamadan ÖNCEKİ (commit 2d2009af) hâlden.
Kısaltma: `J/` = `app/src/main/java/com/example/app/`.

## 1. Özet öneri

- Maraton kartının **yanında** bir "Ustalık" madalyonu. Ana yolu kesmez, zorunlu değil, istenildiği kadar oynanır.
- Mod: sayılar sırayla akar, çocuk abaküste toplar, "Kontrol" der. Uygulamada **bu mod zaten var** (kupa yolunun abaküslü toplaması).
- Yeni olan: kural kısıtlı sayı üretici, 14 seviyelik merdiven, sessiz uyarlama, kayıpsız kupa.
- Enerji harcamaz, sunucu/kural deploy'u gerektirmez.

## 2. Bugün ne var (kanıt)

### 2.1 Arka arkaya sayı modu
- `J/BlindingLessonFragment.kt:2118` `startShowingSequence`: ilk sayıyı hemen yazar, sonrakileri `lessonItem.timePeriod` aralığıyla verir. Araya 200 ms boşluk girer (`:229-238`), böylece art arda aynı sayı fark edilir.
- Son sayı görününce "Kontrol" açılır (`:212-227`) ve son sayı ekranda kalır. **Cevap için süre sınırı yok.**
- `isBlinding == null` → abaküs görünür, cevap abaküsten okunur (`:556-575`, `:1697-1715`). `isBlinding == true` → abaküs gizli, klavye. İstenen mod birincisi.
- Hazır yan düğmeler: sayıyı atla (`:247`, `:929`), sıfırla ve diziyi baştan oynat (`:642-655`). Yanlış adımı bulma kaydı: `flashLog`/`flashMarks`.
- Haritadan bağımsız açma örneği var: `newDailyQuestionInstance` (`:61-86`) işlem listesi ve aralığı argümanla alıyor, kendi geçici `LessonItem`'ını kuruyor.

### 2.2 Kupa yolu
| Konu | Nerede | Nasıl |
|---|---|---|
| Giriş | `J/TasksFragment.kt:1881` panel, `:2037` `launchCupModeLesson` | part 9 + geçici `LessonItem`; **tur = 1 soru** (tek dizi) |
| Zorluk tablosu | `J/CupRuleEngine.kt:29` `DigitConfig(digits, counts, intervals)`, `:50` `RANGES`, `:525` `selectValues` | kupa 100'lük aralık + 0–4 zorluk çubuğu |
| Örnek değerler | `RANGES` | 0–99 kupa: 1 basamak, 3–5 sayı, 3000–2500 ms; 500+: 2 basamak, 4–6 sayı, 4200–3450 ms |
| Sayı üretimi | `J/GlobalValues.kt:52` `randomUniqueNumberStrings` | **tamamen rastgele, kural kontrolü yok** |
| Puan okuma | `AbacusCupRepository.kt`, `BlindingAddition/Extraction/ImpactCupRepository.kt` | `users/{uid}/cupWayProgress/progress`, alan yoksa 200 |
| Puan yazma | `J/CupScoreService.kt:191` → `functions/index.js:6618` `submitCupResult` | yalnız sunucu; kazanç 10–38, **kayıp 30–10** (`index.js:6387-6388`); günlük 300 kazanç tavanı (`:6401-6404`) |
| Alanlar | `functions/index.js:6321` `CUP_PATH_FIELDS` | 6 sabit alan; yeni yol = fonksiyon değişikliği |
| Güvenlik | `firestore.rules:238-245`, `:439-442` | `cupWayProgress` istemciye yazmaya kapalı |
| Ödül | `J/CupPathRewardRepository.kt:24-27` | 200'den başlar, her 100 kupada sandık |
| Can | `BlindingLessonFragment.kt:1939-1952` | yanlışta ve bırakmada 1 enerji |
| Süre | `J/model/LessonItem.kt` `timePeriod`, `cupDigitSize`, `cupNumberCount` | çalışma anında dolduruluyor |

Adında "Blinding" geçen kupa depoları körleme (abaküssüz) yolların puanını okur; bu tasarımda kullanılmaz.

**Sonuç:** gösterim ve cevap denetimi yeniden kullanılır. Mevcut kupa puanı/yazma yolu **kullanılmamalı**: kupa kaybı var, can harcıyor, sandık musluğuna bağlı, kural kısıtı yok.

### 2.3 Harita ve ders yapısı
- Türler: `TYPE_LESSON`, `TYPE_HEADER`, `TYPE_CHEST`, `TYPE_RACE` (`J/model/LessonItem.kt:120-123`). `TYPE_RACE` bölüm 7–8 yarışları için (`raceBusyLevel`).
- Listeye kart eklemenin bedeli (i13b/i18b'de yaşandı; `J/LessonInsertions.kt:27-41`, `:70`):
  - Kilit zinciri "önceki bitti mi" diye bakıyor (`J/GlobalLessonData.kt:657` `withDerivedUnlocks`): bitmemiş isteğe bağlı kart **sonraki dersi kilitler**.
  - Maraton bitince `mapFragmentStepIndex + 1` açılıyor, yalnız başlık atlanıyor (`J/ChestFragment.kt:605`; `J/CupFragment.kt:125`).
  - Kural paneli konum eşikleri sabit sayı (`J/AbacusFragment.kt:1307-1310`, `J/BlindingLessonFragment.kt:1121`); GA4 `position` kayar.
  - Eski hesap uyarlaması, `ADDED` kümesi, birim testleri gerekir.
  - Yeni bir tür eklenirse `J/LessonAdapter.kt:1238` bilinmeyen türde çöker; yüzde hesabı (`GlobalLessonData.kt:148`) ayrıca düşünülmeli.

### 2.4 Kural kısıtlı üreticiler
- `generateFiveRuleMix` (`J/MathOperationGenerator.kt:206`) ve `generateTenRuleMix` (`:267`): **iki sayılık** işlem; kural oranı kesin. Diziye doğrudan uymaz, oran dağıtma fikri (`:206-250`) alınır.
- `directColumns` (`:253`): kuralsız sütun koşulu `a%5 + b%5 <= 4` ve `a + b <= 9`.
- `generateSequence1Digits` (`:1446`): kuralsız dizi üretiyor ama yalnız 1-2-5 ekliyor, sütun 9 olunca **0 sayısı** gösterebiliyor. Yeni üretici gerekli.
- `generateSequence5RulesNew` (`:1511`), `generateSequence10RulesEasyNew` (`:1572`): kurallı dizi örnekleri; oran kontrolü yok.
- `J/abacus/StepExplainer.kt:106` `explain` + `:135` `rulesUsed`: her harekette hangi kuralın gerektiğini söylüyor. **Birim testinde doğrulayıcı** olarak ideal (kural mantığı ikinci kez yazılmaz).

## 3. Haritadaki yeri ve açılma

**Öneri:** `p1_i10_unite_maratonu` satırının yanında (kart ortada, `offset = 0`) yuvarlak "Ustalık" madalyonu. **Listeye yeni item eklenmez**, madalyon maraton satırının görünüm parçasıdır. 2.3'teki bedellerin hiçbiri doğmaz.

| Durum | Madalyon |
|---|---|
| i10 kilitli (i09 bitmemiş) | gri, kilitli |
| i10 açık (i09 bitmiş) | açık; maratona hazırlık da olur (bkz. soru 2) |
| i10 geçilmiş | açık; ulaşılan seviye ve yıldız görünür |
| i10 yeni geçildi, madalyon hiç açılmadı | bir kez nazik parıltı; ders sonu ekran zincirine **dokunulmaz** |

Dokununca küçük panel: seviye, yıldızlar, ustalık kupası, "Oyna". Eski hesaplar için uyarlama gerekmez (koşul `stepIsFinish`/`isCompleted`'dan okunur).

## 4. Tur ve seviye merdiveni

**Tur = 5 soru** (her soru bir sayı dizisi), tahmini 1–2 dk. Yarıda çıkmak serbest.

Gösterim süresi = `(sayı adedi − 1) × (aralık + 200 ms)`; son sayı ekranda kalır.
"Hızlı" hedefi = son sayıdan "Kontrol"e geçen süre (yalnız 3. yıldız için; geçmeyi etkilemez).

| Seviye | Sayı adedi | Basamak | Aralık (ms) | Gösterim süresi (sn) | Hızlı hedefi (sn) |
|---|---|---|---|---|---|
| 1 | 3 | 1 | 3000 | 6,4 | 6 |
| 2 | 3 | 1 | 2500 | 5,4 | 6 |
| 3 | 3 | 1 | 2000 | 4,4 | 5 |
| 4 | 4 | 1 | 2000 | 6,6 | 5 |
| 5 | 3 | 2 | 4000 | 8,4 | 10 |
| 6 | 3 | 2 | 3200 | 6,8 | 9 |
| 7 | 3 | 2 | 2500 | 5,4 | 8 |
| 8 | 4 | 2 | 2500 | 8,1 | 8 |
| 9 | 3 | 3 | 4500 | 9,4 | 14 |
| 10 | 3 | 3 | 3500 | 7,4 | 12 |
| 11 | 3 | 3 | 2800 | 6,0 | 11 |
| 12 | 4 | 3 | 2800 | 9,0 | 11 |
| 13 | 4 | 3 | 2400 | 7,8 | 10 |
| 14 (tepe) | 4 | 3 | 2000 | 6,6 | 10 |

Basamak artınca aralık bilerek gevşer, sonra yeniden sıkışır. Bütün sayılar başlangıç değeri; `lesson_answer` verisiyle ayarlanır. Tablo `CupRuleEngine.DigitConfig` biçiminde tek listede durmalı.

### 4.1 Sayı adedi neden en çok 4
Abaküs 0'dan başlar, elde yoktur; bir sütunda bütün dizinin toplamı 9'u geçemez ve her sayı yalnız boncuk **ekleyebilir**. 1–9 rakamlarıyla mümkün diziler:

| Sayı adedi | Farklı sıralı dizi (1 sütun) | Farklı rakam kümesi |
|---|---|---|
| 2 | 26 | 14 |
| 3 | 34 | 9 |
| 4 | 21 | 4 |
| 5 | 5 | 1 (yalnız 1,1,1,1,5) |
| 6 | 0 | 0 |

Yani kullanıcının sezgisi doğru: zorluk sayı adedinden değil **basamak ve hızdan** gelmeli. 5 sayı kullanılmamalı.

### 4.2 Üretici algoritması (sütun durumu takibi)

```
durum: her sütun c için ust[c] ∈ {0,1}, alt[c] ∈ 0..4        (başta 0)

her sayı i (0 until n):
  kalan = n - 1 - i
  her sütun c (basamak):
    adaylar = (c en yüksek basamak ? 1..9 : 0..9) içinden
       ust[c] + d/5 <= 1            // 5'lik boncuk boşta
       alt[c] + d%5 <= 4            // alt boncuk yetiyor
       c en yüksek basamaksa: (4 - alt') + (1 - ust') >= kalan
                                    // sonraki sayılar da 0 olmayan baş basamak koyabilsin
    d = adaylardan ağırlıklı seçim
       0: düşük ağırlık, bir sayıda en çok bir tane
       üst boncuk henüz boşsa 5..9 biraz ağır (hep 1-1-1 gelmesin)
    ust[c], alt[c] güncelle
tur içinde aynı dizi iki kez gelmesin (en çok 20 deneme; generateFiveRuleMix'teki gibi)
```

Baş basamak koşulu sayesinde aday kümesi hiç boşalmaz (n ≤ 5 için). Alt sütunlarda 0 her zaman adaydır.

Birim testi: her seviyede binlerce dizi için `StepExplainer.explain(ara toplam, ADD, sayı)` → bütün `rulesUsed` yalnız `DIRECT`; sayı adedi ve basamak doğru; 0 sayısı yok.

## 5. Uyarlama ve ödül

İki ayrı değer:
- `topLevel`: çocuğun gördüğü seviye. **Hiç düşmez.**
- `playLevel`: soruların üretildiği gizli seviye; `topLevel`, en çok 2 altı.

| Olay | Sonuç |
|---|---|
| Doğru cevap | +10 ustalık kupası |
| Yanlış cevap | kupa kaybı yok, can yok; sıradaki soruda aralık gizlice +300 ms |
| Tur 4/5 ya da 5/5 | `playLevel < topLevel` ise `playLevel + 1`; eşitse ikisi de +1 (kutlama) |
| Tur 3/5 | seviye aynı |
| Tur ≤ 2/5 | `playLevel − 1` (taban: `topLevel − 2`, en az 1); ekranda hiçbir şey değişmez |
| Art arda 2 tur 5/5 + hızlı | +2 seviye (hızlı çocuk 1. seviyelerde sıkılmasın) |
| Tur yarıda bırakıldı | kazanılan kupa kalır, seviye değişmez |

Yıldız (seviye başına, en iyisi saklanır): ★ tur geçildi (≥4/5) · ★★ 5/5 · ★★★ 5/5 ve ortalama cevap süresi hızlı hedefinin içinde. Hız geçme koşulu **değil** (maratonlarda sürenin geçişi belirlemesi sorun çıkarmıştı; `docs/DERS_HUNISI_ANALIZI.md` K1).

Yanlışta ekran: doğru sonuç + dizi, yumuşak dil ("Birlikte bakalım"); mevcut yanlış paneli ve "Sobi ile analiz" kaydı kullanılabilir. "Kaybettin" ve eksi sayı yok.

Kupa arttıkça zorlaşma: kupa ve seviye birlikte yükselir (bir seviye ≈ 40–50 kupa). Kupa seviyeyi tek başına belirlemez; yoksa sessiz kolaylaştırma yapılamaz.

Kayıt: `users/{uid}/masteryProgress/{unitId}` (ör. `p1_addition_direct`): `topLevel`, `playLevel`, `cups`, `stars{seviye:1..3}`, `roundsPlayed`, `updatedAtMs`. `firestore.rules:238-245` genel kuralı sahibine yazma veriyor → **kural deploy'u yok**. Çevrimdışı için cihazda kopya. `J/AccountDeletionHelper.kt:179` listesine eklenmeli (sunucu `recursiveDelete` zaten kapsıyor, `functions/index.js:1841`).

İstemci yazdığı için bu kupaya **altın/anahtar/sandık bağlanmamalı**. Ödül istenirse sunucu fonksiyonu gerekir (2. sürüm).

## 6. Yeniden kullanılacaklar ve yeni parçalar

Yeniden: akış zamanlayıcısı, abaküs ve ayarları (`AbacusBeadController`), cevap denetimi, atla/sıfırla düğmeleri, doğru/yanlış paneli, `DigitConfig` biçimi, `StepExplainer` (test), `SobiRuleStats.recordSequence`.

| Yeni parça | İçerik | Büyüklük | Risk |
|---|---|---|---|
| `MasterySequenceGenerator` + test | 4.2 | küçük (~150 satır) | düşük |
| `MasteryLadder` + `MasteryRules` + test | tablo, uyarlama, yıldız (saf mantık) | küçük (~150) | düşük |
| `MasteryProgressRepository` | okuma/yazma, yerel kopya, hesap silme | küçük (~120) | düşük |
| `BlindingLessonFragment` ustalık modu | `newMasteryInstance`; bitiş, yanlış, çıkış dalları; kupa/can/ders ilerlemesi yok | orta (~150) | **orta**: 3000 satırlık dosya, `globalPartId` dalları |
| Harita madalyonu + giriş paneli | maraton satırında görünüm | orta (~200) | orta (harita yerleşimi, tablet) |
| Tur sonu ekranı | yıldız, kupa, "Devam" / "Haritaya" | küçük–orta | düşük |
| Metinler (4 dil), GA4 | | küçük | düşük |

Kaba toplam: ~900 satır, sunucu işi yok, 2–3 çalışma oturumu + telefonda deneme.

Dikkat:
- Mod, ders sonrası harita dönüş akışına (`prepareMapReturnAfterLessonClaim` vb.) girmemeli; günlük soru gibi kendi kapanışını yapmalı. O akışa dokunmak ayrıca onay ister.
- Bölüm 1 ilerlemesine (`LessonManager.updateLessonItem`) ve `LessonSuccessRateRepository`'ye yazmamalı.
- Alternatif (ayrı `MasteryFragment`) mevcut dersleri riske atmaz ama akış/abaküs kodunu kopyalar (~400 satır ek). Önerim mevcut fragment'e mod eklemek; gösterim hataları tek yerde düzelsin.

## 7. Ölçüm (yeni özel boyut açmadan)

Yeni parametre yok; hepsi var olanlar, sayılar metin (`J/AnalyticsLogger.kt`).

| Olay | Ne zaman | Parametreler |
|---|---|---|
| `lesson_question_entry` | tur başladı | `part_id="1"`, `position`=i10 konumu, `lesson_id="p1_i10_ustalik"`, `step`=oynanan seviye |
| `lesson_answer` (`:655`) | her "Kontrol" | `lesson_id`, `step`=seviye, `question_no` 1–5, `is_correct`, `wrong_answer`="beklenen>verilen" |
| `cup_race_result` (`:1603`) | tur bitti | `cup_mode="mastery"`, `cup_result` = `win` (≥4/5) / `loss` / `quit`, `cup_question="u1_l{seviye}_d{basamak}_n{adet}_i{ms}_c{doğru}"` |
| `lesson_step_pass` (`:581`) | seviye ilk kez geçildi | `part_id`, `position`, `lesson_id`, `step`=seviye, `fail_streak`=geçemeden oynanan tur, `elapsed_ms`=tur süresi |

- Kupa yolu raporlarında `cup_mode = mastery` süzülmeli. Toplam `lesson_step_pass` sayan raporlar `lesson_id` ile ayrılmalı.
- `energy_spent`, `lesson_item_finish`, `lesson_step_fail` atılmaz.
- Cevap süresi `lesson_answer`'da yok; hızlı hedefleri yalnız tur süresinden (`elapsed_ms`) kaba ayarlanır.

Bakılacak sorular (yaş ≤ 14): i10'a gelenlerin yüzde kaçı döngüyü açıyor; kişi başı tur ve ertesi gün tekrar; seviye başına doğru oranı (hedef %75–90; altı = basamak çok dik); döngüyü oynayanlarda i10 geçme ve i12'ye ulaşma. A/B yok; sürüm öncesi/sonrası karşılaştırma ve "oynayan/oynamayan" farkı seçim yanlılığı taşır.

## 8. 5'lik ve 10'luk ünitelerine genelleme

Ünite başına tek tanım:

```
MasteryUnit(id, anchorLessonId, merdiven, hedefKural, kuralOrani, serbestKurallar)
```

| Ünite | Çıpa | Hedef kural | Sütun hareketlerinde oran | Serbest | Yasak |
|---|---|---|---|---|---|
| Kuralsız toplama | i10 | — | — | doğrudan | 5'lik, 10'luk, boncuk |
| 5'lik toplama | i15 | FIVE | %40 → %60 (seviyeyle) | doğrudan | 10'luk, boncuk |
| 10'luk toplama | ünite maratonu | TEN | %40 → %60 | doğrudan, 5'lik | boncuk |
| Boncuk kuralı | ünite maratonu | BEAD | %30 → %50 | hepsi | — |
| Çıkarma üniteleri | ilgili maraton | ters yön | aynı mantık | | negatif ara toplam |

- Üretici aynı iskelet: her adayı `StepExplainer.explain` ile sınıflandır, yasakları ele, hedef kural kotasını önceden dağıt (`generateFiveRuleMix` yaklaşımı).
- İlk sayı 0'a yazıldığı için kural içeremez; oran 2. sayıdan itibaren hesaplanır.
- 5'lik ünitede sütun tavanı yine 9: sayı adedi 3–4 kalır. 10'lukta elde tavanı kaldırır, adet 5–6'ya çıkabilir; basamak sayısı eldeyle bir artabilir.
- Tıkanma (kural kotası dolmuyor, aday yok) olabileceği için üretici baştan deneme yapmalı; testte her seviye için kota doğrulanmalı.
- Merdiven ünite başına ayrı ayarlanır; ilerleme `unitId` ile ayrı belgede, kod aynı kalır.

## 9. Kararlar (kullanıcı onayladı: beşinde de öneri)

1. **Haritada nasıl dursun?** Maraton yanında madalyon mu, listede ayrı kart mı? *Önerim: madalyon* — kilit zinciri, konum eşikleri ve eski hesap uyarlaması hiç etkilenmiyor. Ayrı kart daha görünür ama 2.3'teki işlerin hepsi gerekir.
2. **Ne zaman açılsın?** i10 geçilince mi, i10 kartı açılınca (i09 bitince) mı? *Önerim: i09 bitince* — maratonda zorlanan çocuk burada ısınabilir; yine "ünite sonunda" durur. Yalnız ödül/pekiştirme olsun istersen i10 sonrası.
3. **Enerji (can) harcasın mı?** *Önerim: harcamasın* — amaç rahatlatmak. Aşırı kullanım görülürse sonra sınır konur.
4. **Kupa ayrı mı olsun?** *Önerim: ayrı "ustalık kupası"*, kayıpsız, `addition_abacus_cup`'a ve sandık yoluna bağlı değil.
5. **İlk sürümde ödül?** *Önerim: yalnız yıldız ve kupa.* Altın/sandık istenirse sunucu fonksiyonu ve deploy gerekir; tutunma verisi görüldükten sonra 2. sürümde.

Sorulmadan varsayılanlar (itiraz edersen değişir): tur 5 soru; geçme 4/5; 14 seviye; madalyon yalnız Bölüm 1 kuralsız toplama.

## 10. Uygulama (05.12.2026)

Yeni (`J/mastery/`):
- `MasterySequenceGenerator.kt`: 4.2'deki üretici. Taslaktan fark: "sonraki sayılar da 0 olmayan rakam koyabilsin" koşulu yalnız baş basamakta değil **her sütunda**; 0 yalnız ara/son basamakta, %8 olasılıkla, sayı başına en çok bir.
- `MasteryLadder.kt` (14 seviye + ünite tanımı), `MasteryRules.kt` (uyarlama, yıldız, kayıt birleştirme).
- `MasteryProgressRepository.kt`: `users/{uid}/masteryProgress/p1_addition_direct` + cihaz kopyası. Alanlar: `topLevel, playLevel, cups, stars, levelFails, roundsPlayed, fastPerfectStreak, opened, updatedAtMs`.
- `MasteryRoundSession.kt` (tur sayaçları, kayıt, GA4), `MasteryDialogs.kt` + `res/layout/dialog_mastery.xml` (giriş paneli, tur sonu).
- Testler: `MasterySequenceGeneratorTest` (`StepExplainer` ile yalnız DIRECT, elde yok), `MasteryRulesTest`.

Değişen:
- `BlindingLessonFragment.kt`: `newMasteryInstance` ve ustalık modu. Ders ilerlemesi, `LessonSuccessRateRepository`, ders kilometre taşları, kupa yolu, can ve reklam bayrağı dışarıda. Yanlışta "Birlikte bakalım" + dizi.
- `LessonAdapter.kt`, `item_lesson_card.xml`: harita kartları tam genişlikte olduğu için madalyon görünsün diye i10 kartı yandan daraltılıyor.
- `MainActivity.finishMasteryOverlay`: yalnız katmanı kaldırır; ders sonu harita dönüş akışı kullanılmadı.
- `AccountDeletionHelper.kt`: `masteryProgress` siliniyor. `strings_code.xml` (4 dil).
- `functions/`, `firestore.rules` değişmedi.

Taslaktan diğer farklar:
- Parıltı, madalyon açıldığı andan ilk dokunuşa kadar (i09 bitince açıldığı için "i10 geçildi" anına bağlanmadı).
- `lesson_question_entry` "Başla"ya basınca atılıyor.
- Tur sonunda "Devam" yeni turu aynı katmanda açar, "Haritaya" kapatır.

Doğrulama (05.12.2026):
- `:app:testDebugUnitTest` ve `:app:assembleDebug` geçti. Tek test düzeltmesi: tek sütunda 3 sayılık dizide 4, 8 ve 9 hiç çıkamaz (üretici doğru, beklenti yanlıştı).
- APK telefona kuruldu (05.12.2026); telefonda deneme kullanıcıda.

## 11. Telefon denemesinden sonraki değişiklikler (05.12.2026)

Aşağıdakiler 1, 4, 5, 9 ve 10. bölümlerde bununla çelişen her şeyin yerine geçer.

- **Giriş paneli:** başlık, kupa, açıklama, "Oyna". "Haritaya" yok; dışarı dokunma ve geri tuşu kapatır.
- **Seviye ve yıldız gösterilmiyor;** yıldız kaydı kaldırıldı. Madalyonda ve panelde yalnız ustalık kupası. Kupanın tavanı yok; zorluk 14. seviyede aynı seviyeyi tekrar ederek sürer.
- **Seri:** üst üste doğru (turlar arasında sürer). Kupa 10, 10, 15, 20, 25, en çok 30. Yanlışta seri sıfırlanır, kupa kaybı yok. Serinin 3., 5., 7.… doğrusunda gizli seviye tur beklenmeden +1 ve kalan sorular yeniden üretilir. Tur sonu: 4/5 ve üstü +1 (son cevap zaten artırdıysa artırmaz), 2/5 ve altı -1 (ulaşılan en yüksekten en çok 2 aşağı). "Taslaktaki hızlı turda iki seviye atlama" kaldırıldı.
- **Gösterge (`MasteryHud`):** sağ üstte kupa sayacı, 2. doğruda küçük alev, 3.'den itibaren "Seri x3!" rozeti ve atan alev; kazanılan "+15" sayaca uçar.
- **Tur sonu (`MasteryResultPanel`):** ders sonu panelinin yerleşimi (`fragment_lesson_result`; yalnız etiket kimlikleri ve gizli bir alt satır eklendi). `LessonResult` fragment'ı çalışmıyor, ders ilerlemesi tetiklenmiyor. Kutular: turda kazanılan kupa, en iyi seri; alt satır doğru sayısı ve toplam kupa. "Devam" yeni tur açar, geri tuşu haritaya döner.
- **Sayı adedi:** `MasteryUnit.maxCount` (kuralsız toplama 3). Merdivende bütün seviyeler bu ünitede 3 sayı; zorluk basamak ve aralıktan (1 basamak 3,0 → 1,7 sn; 2 basamak 4,0 → 2,1 sn; 3 basamak 4,5 → 1,9 sn).
- **9 yığılması:** eski üreticide 1. seviyede cevapların yaklaşık dörtte üçü 9'du. Üretici artık her sütunda önce toplamı seçiyor (9'un payı %10). Ölçülen "cevabın tamamı 9": 1 basamak %9–11, 2 basamak yaklaşık %1, 3 basamak %0,3'ün altında (test sınırı %15). Tek basamak 3 sayıda kuralsız mümkün cevaplar yalnız 3, 4, 7, 8, 9.
- **Doğrulama:** `:app:testDebugUnitTest` ve `:app:assembleDebug` geçti, APK telefona kuruldu. Telefonda ekran denemesi yapılmadı. Commit yok.

## 12. Haftalık liderlik tablosu: bilgi (kod yazılmadı, karar bekliyor)

"Geçen haftayı 4. bitirdin" metni (ya da benzeri) `app/src/main`, `functions/` ve depo genelinde **bulunamadı**; uygulamada haftalık lig ya da küçük grup tablosu da görünmüyor. En yakını ünite maratonu başına haftalık "sezon" tablosu. Metnin göründüğü ekranın görüntüsü gerekli.

**Nasıl çalışıyor (sezon tablosu)** (kısaltma `J/` yukarıdaki gibi)
- Ekran `J/RecordFragment.kt`, `J/RecordLeaderboardAdapter.kt`; okuma ve gönderme `J/LessonLeaderboardRepository.kt`; sezon saati `J/SeasonClock.kt`.
- Puan: maraton bitince hesaplanan `recordScore`; sezonun en iyisi, toplanmıyor. `lessonLeaderboards/part_{p}_lesson_{stableId}_season_{s}/entries/{uid}`.
- Yazan sunucu: `submitLeaderboardScore` (`functions/index.js`). Puanın kendisi istemciden geliyor, denetim 1–2000 aralığı.
- Okuma istemci sorgusu (ilk 100). Sezon 7 gün (çıpa Cuma 12:05 UTC). `finalizeSeasonLeaderboardMedals` (5 dakikada bir) madalya ve kupa dağıtıp tahtayı siliyor; istemci "Topla" kapısını açıyor.
- Katılımcılar: tek küresel tahta, grup yok. Otomatik bot yok; elle çalıştırılan `functions/scripts/seed-lesson-leaderboard-realistic.js` gerçek görünümlü `seed_lb_*` oyuncular yazabiliyor (22.10.2026'da canlıya yazılmış; bugün var mı bilinmiyor). Onlar ödül almıyor.

**Ustalık kupasını eklemek** (bugün yalnız sahibine açık `users/{uid}/masteryProgress`; haftalık tablo için ayrıca haftalık kazanç sayacı gerekir)

| Seçenek | Functions deploy | Rules deploy | Not |
|---|---|---|---|
| A. Yalnız kişisel "bu hafta X kupa" | yok | yok | Hile başkasını etkilemez |
| B. Mevcut `submitLeaderboardScore` ile yeni anahtar | yok (denenmedi) | yok | Hile kolay; 2000 üstü reddedilir; sezon sonu otomatik madalya dağıtır |
| C. B + özel sınır / madalyasız tahta | var | yok | Puan yine istemci beyanı |
| D. `masteryProgress` tetikleyicisi, artışı sınırlar | var | duruma göre | Sahte artış yavaşlar, engellenmez |
| E. Kupayı yalnız sunucu yazar | var | var | En güvenli; çevrimdışı akış değişir |

B–E yeni giriş noktası ve istemci sürümü de ister. Ustalık enerjisiz ve sınırsız olduğu için tablo "en çok vakit geçiren" sıralamasına döner. Öneri: ilk sürümde A; rekabet istenirse madalyasız, günlük tavanlı C ya da D.


## 13. Ustalık ligi (yalnız botlar; 05.12.2026, anlık terfi)

İlk sürüm haftalık ligdi; kullanıcı kararıyla aynı gün değişti. Haftalık kurallar, sonuç ekranı ve hafta olayları kaldırıldı. Sunucu işi yok: `functions/` ve `firestore.rules` değişmedi, deploy yok. Gerçek oyuncu yok; grup kullanıcı + 19 bot = 20.

**Kurallar**
- 6 lig: Bronz, Gümüş, Altın, Safir, Yakut, Elmas. Hafta / sezon / periyodik sıfırlama yok, düşme yok.
- Sıralama **lig puanıyla**: bu ligde kazanılan ustalık kupası. Kullanıcı 19 botun hepsini **geçtiği** an (eşitlik yetmez) terfi animasyonu ve bir üst lig; lig puanı 0, yeni lig yeni tohumlu botlarla. Yeni ligde 0 puanla 20., bir turla ortalara çıkar.
- Toplam ustalık kupası sıralamada yok; yalnız kendi sayacında, hiç sıfırlanmaz (`MasteryState.cups`).
- Elmas: terfi yok. İlk liderlikte bir kez kutlama (🥇), sıralama ve oyun sürer.
- ~~Bütün ünitelerde tek lig~~ → **ünite başına lig** (bölüm 19). Toplam kupa hâlâ tek (hangi ünitede oynanırsa toplama eklenir).

**Bot gücü** (`LeagueTier`: liderin başlangıcı ve zamanla en çok ekleyebileceği, tur cinsinden; 1 tur ≈ 65 kupa)

| Lig | Lider olmak için (hemen oynarsa) | 30 gün aradan sonra (tavan) |
|---|---|---|
| Bronz | ~2,2 tur | ~3,2 |
| Gümüş | ~3,8 | ~5,6 |
| Altın | ~6,5 | ~9,5 |
| Safir | ~11 | ~16 |
| Yakut | ~18 | ~26 |
| Elmas | ~30 | ~44 |

Testte ölçülen (200 kullanıcı ortalaması). Her lig bir öncekinin ~1,7 katı (test: 1,5–2,0). Bir tur gerçekte 50–150 kupa (seri) olduğu için Bronz pratikte 2–3 tur.

- Bot puanı lige girişten beri geçen gerçek zamanla `başlangıç + büyüme × (1 − e^(−t/τ))`, τ 1,5–3 gün (bot başına), 5'in katı. Oynamayan çocuk geride kalır; 20 dakikalık oturumda botlar en çok 10 kupa kıpırdar.
- **Tavan:** büyüme doyuyor; bir yıl sonra bile lidere uzaklık `(başlangıç + büyüme turu) × 65`'i aşmaz. "Kullanıcının puanına göre en fazla X tur" yerine mutlak tavan seçildi: bot puanı kullanıcının oynamasına bağlı olursa çocuk oynadıkça botlar da yükselir, yakalanamaz.
- Deterministik: tohum = kullanıcı + lig; puan = tohum + lige giriş anından geçen süre. Aynı belge her cihazda aynı sıralama. Saat `TrustedClock.nowMs()`; geri alınırsa "görülen en geç an" (`seenMs`) kullanılır, botlar geri gitmez.
- Bot zorluğu artık çocuğun temposuna göre ayarlanmıyor (kullanıcı tur tablosu istedi).

**Kayıt ve cihazlar arası**
- (Bölüm 19 ile değişti: artık ünite belgesinin `unitLeague` alanı.) `users/{uid}/masteryProgress/p1_addition_direct` belgesinin `league` alanı (tek JSON): lig, lig puanı, lige giriş anı, gösterilen terfi (`shownTier`), Elmas liderliği / kutlaması, `seenMs`. Tohum kullanıcı + ligden hesaplanıyor, saklanmıyor. Toplam kupa aynı belgede (`cups`). `MasteryProgressRepository` kendi alanlarını `merge` ile yazdığı için ezişme yok.
- **Birleştirme** (`MasteryLeague.merge`, testli): lig geri gitmez (yüksek ligdeki kayıt kazanır); aynı ligde lig puanı büyük olandan, giriş anı erken olandan; gösterilen terfi / kutlama ileri olandan (kutlama ikinci cihazda tekrar çıkmaz). Toplam kupa zaten `max`.
- Buluta, o hesap için bulut kaydı okunup birleştirilmeden yazılmaz: yeni cihazda boş Bronz kaydı buluttaki ileri ligi ezemez. Birleşen sonuç geri yazılır.
- Hesapsız açılışta kayıt cihazda `local` anahtarında, hesap gelince birleştiriliyor (madalyon şu an girişsiz açılmıyor; önlem). Çevrimdışı: cihaz kopyası esas, yazım kuyrukta. Hesap silmede `masteryProgress` koleksiyonu siliniyor (`AccountDeletionHelper` — kontrol edildi).
- İlk haftalık sürümün `p1_addition_direct_league` belgesi artık okunmuyor (yalnız deneme telefonunda oluşmuş olabilir).

**Ekranlar**
- Madalyon paneli (`dialog_mastery`): mevcut ligin kupası (96 dp), lig adı, "Lidere X kupa" (Elmas lideri: "Zirvedesin!"), kullanıcının çevresinden 5 satırlık mini sıralama, "Tüm sıralama ›", küçük toplam kupa satırı, büyük "Oyna". Satıra ya da "Tüm sıralama"ya dokununca lig ekranı.
- Lig ekranı: 6 kupa (üstteki ligler gri), kural, lidere kalan kupa, 20 satır (ilk 3'te madalya), kullanıcının satırı vurgulu ve ortada.
- Terfi kutlaması: eski kupa söner, yenisi büyür. Tur sonunda (sonuç panelinin üstünde) ya da yarıda bırakıldıysa madalyon açılınca, bir kez.
- Eski kupa ikonu (`cup_ic`) ustalıkta kullanılmıyor: madalyon, oyun içi sayaç, sıralama satırları mevcut ligin kupası. Lig değişince haritadaki madalyonlar yenileniyor.

**Görseller:** `res/drawable-nodpi/league_bronze.png`, `league_silver.png`, `league_gold.png`, `league_sapphire.png`, `league_ruby.png`, `league_diamond.png` — kullanıcının onayladığı kupa görselleri, 512×512 saydam PNG; değiştirmek için aynı adla dosya koymak yeter. Kilitli görünüm kodda gri tonlama.

**Ölçüm** (yeni özel boyut yok; sayılar metin): `cup_race_result`, `cup_mode="mastery_league"`:
- terfi: `cup_result="promote"`, `cup_question="lg_{eski}_to_{yeni}_c{lig puanı}_h{ligde geçen saat}"`
- Elmas liderliği: `cup_result="top"`, `cup_question="lg_diamond_top_c{puan}_h{saat}"`

**Kod:** `J/mastery/MasteryLeague.kt` (saf mantık), `LeagueNames.kt`, `MasteryLeagueRepository.kt`, `MasteryLeagueDialogs.kt`. `MasteryRoundSession.onAnswer` kazanılan kupayı lige ekliyor; `BlindingLessonFragment` tur sonunda terfi kutlamasını açıyor; `LessonAdapter` lig değişince madalyonu yeniliyor. Ders ilerlemesi, kupa yolu, can, `LessonSuccessRateRepository` dokunulmadı. Testler: `MasteryLeagueTest` (tohum, eğri ve tavan, tur tablosu, anlık terfi ve eşitlik, Elmas, saat geri alma, birleştirme, adlar).

**Debug:** yalnız debug APK'de lig ekranında lig adına uzun basınca lidere yetecek kupa eklenir: anında terfi (Elmas'ta liderlik) ve kutlama. Toplam kupa değişmez.

**Açık konular:** gerçek oyuncular gelince grup/sıralama sunucuya taşınmalı (12. bölüm C/D/E). Lige ödül bağlanacaksa yazma sunucuya geçmeli.

## 14. Diğer ünite maratonları (05.12.2026)

8. bölümün uygulanmış hâli; bununla çelişen yerlerde bu bölüm geçerli. Madalyon Bölüm 1'de beş maratonun yanında: i10, i15, i21, i27, i32. Açılma koşulu i10'la aynı (maratondan önceki ders bitince). i04 ve Bölüm 2+ yok.

**Soru kuralı (kullanıcı kararı):** her ünitede yalnız o ünitenin kuralı + kuralsız; önceki ünitelerin kuralları gelmez. Her aday sayı o anki toplamın üstüne `StepExplainer.explain` ile konup her sütun hareketi elde zinciri dahil (`rulesUsed`) sınıflandırılıyor; izinsiz kural içeren aday atılıyor (`RuleSequenceGenerator`).

| Ünite (madalyon) | Belge / GA4 `lesson_id` | İzinli | Hedef kural | Ek koşul | Sayı adedi |
|---|---|---|---|---|---|
| Kuralsız (i10) | `p1_addition_direct` / `p1_i10_ustalik` | kuralsız | — | eski üretici (`MasterySequenceGenerator`) | 3 |
| 5'lik (i15) | `p1_addition_five` / `p1_i15_ustalik` | kuralsız, 5'lik | 5'lik | elde yok | 3 |
| 10'luk 1–5 (i21) | `p1_addition_ten_small` / `p1_i21_ustalik` | kuralsız, 10'luk | 10'luk | eldesiz 10'luk hareketin rakamı 1–5; eldede 5'lik çıkarsa (sol sütun 4) aday atılır | 4 (seviyede 4 ise) |
| 10'luk 6–9 (i27) | `p1_addition_ten_big` / `p1_i27_ustalik` | kuralsız, 10'luk | 10'luk | eldesiz 10'luk hareketin rakamı 6–9 | 4 |
| Boncuk (i32) | `p1_addition_bead` / `p1_i32_ustalik` | kuralsız, boncuk | boncuk | elde yalnız kuralsız (eldede 10'luk ya da 5'lik çıkarsa atılır) | 3 |

- Elde zinciri ("9'un üstüne 1", sola 10'luk) iki 10'luk ünitesinde de serbest (i18/i24 elde mantığı); 1–5 / 6–9 sınırı yalnız eldesiz 10'luk harekete uygulanıyor.
- **Hedef pay:** 2. sayıdan itibaren sütun hareketlerinin %40'ı (1. seviye) → %60'ı (14. seviye) hedef kural. Titreşimli yuvarlama + 20 tam dizi kurup hedefe en yakın olanlar arasından önce cevap, sonra dizi seçiliyor (cevap yığılmasını azaltır). Tıkanırsa yeniden deneniyor (en çok 60).
- Merdiven (basamak, hız) aynı `MasteryLadder`; sayı adedi `min(seviye, ünite tavanı)`.
- **Ölçülen** (`RuleSequenceGeneratorTest`, seviye başına 1000 dizi; izinsiz kural sıfır):

| Ünite | Hedef pay s1 → s14 (ölçülen) | En sık cevabın payı (1 / 2 / 3 basamak) |
|---|---|---|
| 5'lik | 0,41 → 0,53 | ~%29–33 (9; 3 sayıyla yalnız 5–9 mümkün) / ≤%10 / ≤%3 |
| 10'luk 1–5 | 0,41 → 0,55 | ≤%14 / ≤%5 / ≤%2 |
| 10'luk 6–9 | 0,42 → 0,59 | ≤%19 / ≤%5 / ≤%2 |
| Boncuk | 0,39 → 0,51 | ~%20–31 (14) / ~%12–16 (149) / ≤%5 |

  Test sınırları: pay ±0,12; en sık cevap 1 basamakta ≤%38, 2 basamakta ≤%18, 3 basamakta ≤%8. Boncukta 4 sayı cevapları 19 / 249'a yığdığı (%32 / %18) için adet 3'te tutuldu; boncuk kuralı birlikleri 4 ya da 9'da bıraktığı için 2 basamakta 149 sık.
- **Kupa ve lig:** tek lig, tek toplam ustalık kupası. Toplam, kuralsız toplamanın belgesindeki `cups` (eski hesapların kupası korunuyor); diğer ünitelerde kazanılan kupa oraya da ekleniyor (`MasteryProgressRepository.addToTotal`). Gizli seviye ve seri ünite başına kendi belgesinde. Madalyonların hepsi toplamı ve mevcut ligin kupasını gösteriyor.
- GA4: `lesson_id` ünite başına (`p1_i15_ustalik` …), `cup_question` ünite kodu `u2`–`u5`.
- **Performans:** çok basamaklı turda dizi başına ~60 aday × 20 dizi; testte bir dizi ~4 ms. Telefonda tur başında takılma görülürse `CHOICES` düşürülür (yığılma biraz artar).

## 15. GA4 ölçümü: ustalık ve lig (05.12.2026)

Yeni özel boyut açılmadı. Olay adları yeni, parametrelerin hepsi `AnalyticsLogger`'da zaten tanımlı olanlar. Sayılar boyutlarda metin olarak gidiyor; `amount`, `reward_amount`, `attempt_no`, `elapsed_ms` ise metrik (sayı). "İlk kez" (`first_time`) cihazda ve hesap başına tutuluyor: yeniden kurulumda yeniden "ilk" sayılabilir, analizde kullanıcı kimliğiyle tekilleştirin. Kod: `AnalyticsLogger.logMastery*`, `mastery/MasteryAnalytics.kt`, `MasteryRoundSession`, `MasteryLeagueRepository`.

| Olay | Ne zaman | Parametreler |
|---|---|---|
| `mastery_medal_view` | Haritada madalyon satırı bağlandı (uygulama açılışında ünite başına bir kez; RecyclerView ön yüklemesiyle ekrana yakın satırlar da sayılır) | `lesson_id` (ünite), `outcome` open / locked, `first_time` |
| `mastery_medal_tap` | Madalyona dokunuldu (kilitliyken de) | `lesson_id`, `outcome` open / locked, `first_time` |
| `mastery_round_start` | Turda "Başla" | `lesson_id`, `step` (gizli seviye), `source` panel / continue, `cup_mode` (lig) |
| `mastery_round_end` | Tur bitti ya da bırakıldı | `lesson_id`, `step`, `outcome` pass / fail / quit, `amount` (doğru), `question_no` (cevaplanan), `reward_amount` (kazanılan kupa), `streak_stage` (en uzun seri), `elapsed_ms`, `cup_mode` (lig), `position` (tur sonundaki gizli seviye; bölüm 23), `attempt_no` (bu turla birlikte o ünitenin o liginde oynanan tur; 0 cevaplı bırakmada yok) |
| `lesson_answer` | Her cevap (mevcut olay) | `lesson_id`, `step`, `question_no`, doğru / yanlış, beklenen / verilen, ustalıkta `cup_mode` (tur başındaki lig) |
| `mastery_streak` | Seri tam 3, 5 ya da 7 oldu | `lesson_id`, `streak_stage` 3 / 5 / 7, `first_time` (eşiğe ilk kez, bütün ünitelerde ortak) |
| `mastery_league_view` | Ünitenin lig ekranı açıldı | `lesson_id` (ünite; bölüm 19), `cup_mode` (lig), `position` (kullanıcının sırası), `source` panel_row / panel_all / debug |
| `mastery_league_promote` | Ünitede anında terfi | `lesson_id` (ünite), `outcome` "bronze>silver" …, `attempt_no` (o ligde oynanan tur), `wait_hours` (ligde geçen saat; gün = /24), `reward_amount` (lig puanı) |
| `mastery_league_top` | Ünitede Elmas'ta ilk liderlik | `lesson_id` (ünite), `outcome` diamond_top, `attempt_no`, `wait_hours`, `reward_amount` |
| `mastery_rank_change` | En az bir cevaplı tur sonunda | `lesson_id` (ünite; lig de o ünitenin), `cup_mode` (tur başındaki lig), `outcome` "önceki>sonraki" (terfide sonraki "up") |
| `mastery_sync_merge` | Bulut / hesapsız kayıt cihazdakini değiştirdi (hata ayıklama, düşük hacim) | `source` league / progress, `outcome` ünite kodlu: league için `u2_anon` / `u2_tier_x>y` / `u2_points` / `u2_flags`, progress için `u2_cups` / `u2_level` / `u2_other` |
| `mastery_intro_bubble_shown` | Haritada ustalık tanıtım balonu gösterildi (hesap başına en çok 3; bölüm 25) | `lesson_id` (ünite, `…_ustalik`), `attempt_no` (kaçıncı gösterim 1–3). Giriş ayrı olay değil: aynı kullanıcının sonraki `mastery_medal_tap` (open) / `mastery_round_start` |

Mevcut olaylar sürüyor: `lesson_question_entry`, `cup_race_result` (`cup_mode=mastery`), `lesson_step_pass`.

**Crashlytics (bölüm 23).** Ustalık turu sürerken özel anahtarlar: `mastery_unit` (ünite `lesson_id`), `mastery_level` (o anki gizli seviye, her cevapta güncellenir), `mastery_league` (tur başındaki lig); tur bitince / bırakılınca boşaltılır. `MasteryProgressRepository` ve `MasteryLeagueRepository` Firestore okuma / yazma hataları `AnalyticsLogger.recordNonFatal` ile ölümcül olmayan hata olarak gider (`UNAVAILABLE`, yani çevrimdışı, gürültü olmasın diye atlanır).

**GA4'te sorulacak sorular**

1. **Madalyonu kaç kişi açıyor?** `mastery_medal_view` (outcome=open, first_time=true) kullanıcıları → `mastery_medal_tap` (open) → `mastery_round_start`. Huni keşfi, ünite (`lesson_id`) kırılımı. Kilitliyken dokunma oranı: tap(locked) / view(locked).
2. **Kişi başı kaç tur, ne kadar bırakılıyor?** `mastery_round_end` olay sayısı / kullanıcı; `outcome` dağılımı (quit oranı); `source=continue` payı, art arda oynamayı gösterir.
3. **Terfi ne kadar sürüyor?** `mastery_league_promote`, `outcome` başına `attempt_no` ve `wait_hours` ortalaması / medyanı; tasarım hedefi Bronz ~2, Gümüş ~4, Altın ~6,5 tur (bölüm 13). Elmas'a ulaşan: `mastery_league_top`.
4. **Ustalık oynayan sonraki derse geçiyor mu?** Segment: `mastery_round_end` atan kullanıcılar. Karşılaştır: aynı ünite sonrası dersin `lesson_question_entry` / `lesson_item_finish` oranı, ustalık oynamayanlarla.
5. **Seri ve lig motive ediyor mu?** `mastery_streak` (first_time=true) 3 / 5 / 7 kullanıcı oranları; `mastery_rank_change` ile sıra yükselen turdan sonra yeni tur başlatma (`mastery_round_start`, source=continue) oranı; `mastery_league_view` source dağılımı.

## 16. Bölüm 2–6 ustalık: blok 1 (p2 çıkarma, p4 körleme toplama) (05.12.2026)

Dokuz yeni ünite `MasteryUnit.all`'a eklendi; madalyon, ortak lig ve ortak toplam kupa ünite başına kendiliğinden çalışıyor (`LessonAdapter.bindMasteryMedal` → `MasteryUnit.forAnchor`). Bölüm 1'in beş ünitesi ve davranışı aynı (kodlar `u1`–`u5`, merdiven aynı; p1_i04'te madalyon yok).

| Bölüm | Çapa (maraton) | `id` | `lesson_id` | Kod | Kural | Adet tavanı | Merdiven |
|---|---|---|---|---|---|---|---|
| 2 | `p2_i03_unite_maratonu` | `p2_subtraction_direct` | `p2_i03_ustalik` | `p2u1` | kuralsız çıkarma | 3 | abaküslü |
| 2 | `p2_i08_unite_maratonu` | `p2_subtraction_five` | `p2_i08_ustalik` | `p2u2` | 5'lik çıkarma | 3 | abaküslü |
| 2 | `p2_i14_unite_maratonu` | `p2_subtraction_ten` | `p2_i14_ustalik` | `p2u3` | 10'luk çıkarma (ödünç) | 4 | abaküslü |
| 2 | `p2_i19_unite_maratonu` | `p2_subtraction_bead` | `p2_i19_ustalik` | `p2u4` | boncuk çıkarma | 3 | abaküslü |
| 4 | `p4_i04_unite_maratonu` | `p4_blind_addition_direct` | `p4_i04_ustalik` | `p4u1` | kuralsız toplama | 3 | körleme (3 sayı) |
| 4 | `p4_i09_unite_maratonu` | `p4_blind_addition_five` | `p4_i09_ustalik` | `p4u2` | 5'lik | 3 | körleme (3 sayı) |
| 4 | `p4_i14_unite_maratonu` | `p4_blind_addition_ten_small` | `p4_i14_ustalik` | `p4u3` | 10'luk 1–5 | 4 | körleme (4 sayı) |
| 4 | `p4_i19_unite_maratonu` | `p4_blind_addition_ten_big` | `p4_i19_ustalik` | `p4u4` | 10'luk 6–9 | 4 | körleme (4 sayı) |
| 4 | `p4_i24_unite_maratonu` | `p4_blind_addition_bead` | `p4_i24_ustalik` | `p4u5` | boncuk | 3 | körleme (3 sayı) |

**Çıkarma dizisi (Bölüm 2).** Derslerin üreticileri (`MathOperationGenerator.irregularExtraction*`, `extractionGenerateMathOperation*`, `extractionBeadRules*`) tek `a − b` soruyor; Bölüm 5'in körleme çıkarma dersleri ise ilk sayı + yalnız çıkarılanlar dizisi. İkisinde de araya toplama girmiyor. Ustalıkta da öyle: ilk sayı abaküse yazılır (kural yok), sonraki (adet − 1) sayının hepsi çıkarılır. Dizi `List<Int>`, çıkarılanlar eksi: `[742, -315, -26]`; ders ekranında cevap `sum()` olduğu için ek kod gerekmedi.
- Üretici ayrı yazılmadı: `RuleSpec`'e `op` (ADD / SUB) eklendi, `RuleSequenceGenerator` aday sayıyı toplamdan çıkarıp `StepExplainer.explain(total, SUB, n)` ile sınıflandırıyor. `null` (eksiye düşme) ya da sonucun 0 olması aday atılır: toplam hiç 0'a / eksiye inmez, boş abaküs cevap olmaz. Her hareketin `rulesUsed`'u {kuralsız, ünitenin kuralı} içinde olmalı (ödünç zinciri dahil; 5'ten ödünç 5'lik sayıldığı için 10'luk ünitesinde reddedilir).
- **İlk sayının basamağı:** 10'luk ve boncukta çıkarılandan bir fazla (`RuleSpec.firstDigits`): ödünç soldaki sütundan alınıyor, çıkarılanın en büyük basamağı da ödünç alabilsin. Dersler de böyle (2−1, 3−2, 4−3 basamak). Kuralsız ve 5'likte aynı basamak (dersler `irregularExtraction(n, n)`).
- **İlk sayının rakamları** kurala yer açacak gibi, derslerin üreticilerindeki fikirle: kuralsızda 1–9 (baş basamak 3–9); 5'likte çoğunlukla 5–8; 10'lukta 0–8; boncukta çoğunlukla 1–4; ödünç veren fazladan baş basamak 1–4 / 6–9 (5'ten 1 almak 5'lik). Kurallı ünitelerde %15 rakam serbest. Tıkanan dizi baştan kuruluyor, 20 tam diziden hedefe en yakını seçiliyor (bölüm 14 ile aynı mekanizma).
- **Kuralsız çıkarmada hedef pay yok** (`RuleSpec.scored = false`): bütün hareketler zaten kuralsız; geçerli adaylar arasında düz seçim, 20 diziden cevaba eşit şansla seçim. Çıkarılanlarda 0 rakam payı ~%24–30 (üretimde %12; sıfırlı sütun her zaman geçerli olduğu için süzgeç biraz artırıyor, Bölüm 1'in kurallı ünitelerindeki ~%25–34 ile aynı düzeyde).
- Yanlış panelinde dizi "742 − 315 − 26 = 401" yazılıyor (U+2212), "+ -315" değil. Akan sayılar Bölüm 5 dersleriyle aynı yoldan gösteriliyor ("-315").
- Bölüm 2 abaküslü merdiveni kullanıyor; 3 basamak sınırı gerekmedi (ölçümler aşağıda).

**Körleme merdiveni (Bölüm 4).** Abaküs gizli, cevap klavyeden (`MasteryUnit.blind` → ders ekranında `isBlinding = true`, `blindingOrRace` abaküsü gizleyip `numberInput`'u açıyor; cevap oradan okunuyor, flaş kaydı körlemede zaten tutulmuyor). Zihinden toplama çok daha zor olduğundan en çok 2 basamak (Bölüm 4 dersleri de 2 basamaklı 3 sayı) ve aralık derslerdeki gibi 3000 → 2000 ms (dersler 3000 / 2500 / 2000, maraton 2000):

| Seviye | Basamak | Adet | Aralık (ms) |
|---|---|---|---|
| 1–4 | 1 | 3 | 3000 / 2600 / 2300 / 2000 |
| 5–9 | 2 | 3 | 3000 / 2700 / 2400 / 2200 / 2000 |
| 10–14 (tavan 4: 10'luk üniteleri) | 2 | 4 | 3000 / 2700 / 2400 / 2200 / 2000 |
| 10–14 (tavan 3: kuralsız, 5'lik, boncuk) | 2 | 3 | 1900 / 1800 / 1700 / 1600 / 1500 (bölüm 17: kaldırıldı, 2000 taban) |

Tavanı 3 olan ünitede 4 sayı olamadığı için üçüncü bant 3000'den başlasaydı seviye 10, seviye 5'in aynısı olurdu (merdiven gerilerdi); o ünitelerde bant 3 sayıda kalıp 2000'in altına hızlanıyordu (bölüm 17'de 2000 tabanlı tek banda çevrildi). Bütün merdivenler 14 basamak (`MasteryLadder.TOP`), gizli seviye kaydı ve `MasteryRules` değişmedi. Seviye artık üniteden alınıyor: `MasteryUnit.level(n)` (`MasteryDialogs.startRound`, `MasteryRoundSession`, `BlindingLessonFragment`).

**Adet tavanı (RuleSequenceGeneratorTest, 4 sayı denendi):** kuralsız çıkarma 4 sayıda 1 basamakta cevap %67 "1", 3 basamakta dizi kurulamıyor → 3. 5'lik çıkarma 4 sayıda 1 basamakta cevap %44 "1", pay 0,33 → 3. Boncuk çıkarma 4 sayıda 3 basamakta kurulamıyor → 3. 10'luk çıkarma 4 sayıyı kaldırıyor (en sık cevap ≤%5, pay hedefte) → 4. Bölüm 4'ün kurallı üniteleri Bölüm 1'in tavanlarıyla aynı (aynı üretici, yalnız 1–2 basamak); kuralsız körleme `MasterySequenceGenerator` (tavan 3, bölüm 14).

**Ölçülen (seviye başına 1000 dizi; hedef pay s1 0,40 → s14 0,60, sınır ±0,12):**

| Ünite | Pay s1 → s14 | En sık cevabın payı (1 / 2 / 3 basamak) |
|---|---|---|
| p2 kuralsız çıkarma | — (hepsi kuralsız) | %26–30 / %10 / ≤%6 |
| p2 5'lik çıkarma | 0,41 → 0,57 | %33–37 ("1"; 3 sayıyla az cevap) / %6 / ≤%3 |
| p2 10'luk çıkarma | 0,44 → 0,59 | ≤%4 / ≤%2 / ≤%1 |
| p2 boncuk çıkarma | 0,41 → 0,56 | %6 / %2 / %1 |
| p4 5'lik | 0,41 → 0,52 | %26–28 / ≤%9 |
| p4 10'luk 1–5 | 0,40 → 0,56 | %13 / ≤%4 |
| p4 10'luk 6–9 | 0,44 → 0,59 | %14–15 / ≤%5 |
| p4 boncuk | 0,40 → 0,52 | %21–25 / %10–12 (149 / 144) |
| p4 kuralsız | — | ~%40 (1 basamak, Bölüm 1 ile aynı üretici; test sınırı %45) / ≤%18 |

Test: `RuleSequenceGeneratorTest` her kurallı / çıkarma ünitesini kendi merdiveninin 14 seviyesinde deniyor (Bölüm 1 seviye başına 1000, sonraki bölümler süre yüzünden 200 dizi): her adım geçerli, yalnız izinli kurallar, toplam hiç 0 / eksi değil, çıkarma ünitesinde ilk sayıdan sonra yalnız çıkarma, basamak ve adet seviyedeki gibi, pay ve yığılma sınırları. `MasteryUnitTest`: kimlik / `lesson_id` / kod tekil, `forAnchor` bulunuyor, çapalar `GlobalLessonData`'da var, Bölüm 1 değişmedi, merdivenler 14 basamak ve körleme ≤2 basamak, körleme kuralsız toplama.

**Sıradaki:** blok 2 Bölüm 5 (körleme çıkarma: çıkarma üreticisi + körleme merdiveni yeniden kullanılır), sonra Bölüm 3 / 6 çarpma.

## 17. Blok 2: p5 körleme çıkarma (05.12.2026)

Bölüm 5'in dört ünitesi eklendi; hepsi körleme (abaküs gizli, klavye; `MasteryUnit.blind`), blok 1'in çıkarma üreticisi ve körleme merdiveniyle.

| Çapa (maraton) | `id` | `lesson_id` | Kod | Kural | Adet tavanı |
|---|---|---|---|---|---|
| `p5_i04_unite_maratonu` | `p5_blind_subtraction_direct` | `p5_i04_ustalik` | `p5u1` | kuralsız çıkarma | 3 |
| `p5_i09_unite_maratonu` | `p5_blind_subtraction_five` | `p5_i09_ustalik` | `p5u2` | 5'lik çıkarma | 3 |
| `p5_i14_unite_maratonu` | `p5_blind_subtraction_ten` | `p5_i14_ustalik` | `p5u3` | 10'luk çıkarma (ödünç) | 3 |
| `p5_i19_unite_maratonu` | `p5_blind_subtraction_bead` | `p5_i19_ustalik` | `p5u4` | boncuk çıkarma | 3 |

**İlk sayı en çok 2 basamak (karar).** Bölüm 2'de ödünçlü kurallarda ilk sayı çıkarılandan bir basamak fazlaydı; körlemede bu 2 basamaklı seviyelerde 3 basamaklı ilk sayı demek. Dersler öyle değil (`MathOperationGenerator.generateSequenceExtraction*Rules`): ilk sayı 80–99, çıkarılanlar 2 basamaklı, yalnız birler sütunu onlardan ödünç alıyor. Zihinden 3 basamaklıyı akılda tutup 2 basamaklıları çıkarmak dersin ölçtüğünden ağır, dersleri izledik: `RuleSpec.maxFirstDigits = 2` (`RuleSpec.BLIND_SUB_*`). Tek basamaklı seviyelerde ilk sayı yine 2 basamak (ödünç için onlar sütunu), 2 basamaklı seviyelerde 2 basamak.
- Bu durumda onlar sütunu ödünç alamıyor; hedef pay **yalnız ödünç alabilen sütunlardaki hareketler üzerinden** sayılıyor (`RuleSpec.sharesMove`: ilk sayının en büyük basamağının sağı). Bölüm 2'de ilk sayı fazladan basamaklı olduğu için çıkarılanın bütün sütunları sayılıyordu; davranışı değişmedi.
- Tavanlıyken ilk sayının baş basamağı (ödünç veren sütun) 6–9, 9 ağırlıklı (`LENDER_LEAD`; dersler 80–99). Kuralsız ve 5'likte ilk sayı zaten çıkarılanla aynı basamak.

**Körleme merdiveninde 2000 ms taban (değişiklik).** Bölüm 16'da adet tavanı 3 olan ünitelerin üçüncü bandı 1900 → 1500 ms idi. Ana istek ders aralıklarını (3000 → 2000) başlangıç ve hedef alıyordu; 1500 körlemede fazla hızlı. Yeni hâli:
- Tavan 4 (p4 10'luk iki ünite): değişmedi; 1–4 tek basamak 3 sayı 3000 / 2600 / 2300 / 2000, 5–9 iki basamak 3 sayı 3000 / 2700 / 2400 / 2200 / 2000, 10–14 iki basamak 4 sayı aynı aralıklar.
- Tavan 3 (p4 kuralsız / 5'lik / boncuk, p5'in dördü): 1–4 aynı; **5–14 iki basamak 3 sayı tek bant, on adımda 3000 / 2850 / 2700 / 2600 / 2500 / 2400 / 2300 / 2200 / 2100 / 2000**. Hiçbir seviye 2000'in altında değil, merdiven hiç gerilemiyor; üst seviyelerde hedef kural payı da artıyor (0,46 → 0,60). Adım farkı küçük (100–150 ms); `lesson_answer` verisi gelince yeniden bakılmalı.

**Adet tavanı.** Dördünde 3 (dersler de 3). 10'lukta 4 sayı denendi: sınırlardan geçiyor ama ilk sayı ≤99 olunca 4 iki basamaklı çıkarmada cevaplar küçüğe sıkışıyor (s10–14 cevabın %13–15'i "1"), pay 0,48–0,53'e düşüyor (hedef 0,54–0,60) → 3.

**Ölçülen (seviye başına 200 dizi; hedef pay s1 0,40 → s14 0,60, sınır ±0,12):**

| Ünite | Pay s1 → s14 | En sık cevabın payı (1 / 2 basamak) |
|---|---|---|
| p5 kuralsız çıkarma | — (hepsi kuralsız) | %28–32 / %10–13 |
| p5 5'lik çıkarma | 0,40 → 0,55 | %27–32 / ≤%9 |
| p5 10'luk çıkarma | 0,44 → 0,54 | ≤%4 / ≤%12 |
| p5 boncuk çıkarma | 0,42 → 0,53 (s5 0,39) | ≤%9 / ≤%13 ("1" / "5") |

p4'ün 3 tavanlı üniteleri yeni merdivenle yeniden ölçüldü: pay ve yığılma bölüm 16'dakiyle aynı düzeyde (5'lik 0,43 → 0,53, boncuk 0,39 → 0,51; en sık cevap 2 basamakta ≤%15). Testler: `RuleSequenceGeneratorTest` (her ünite × 14 seviye; pay `sharesMove`'la sayılıyor), `MasteryUnitTest` (p5 kodları, körleme ilk sayı ≤2 basamak, körleme aralıkları 2000–3000 ms).

**Sıradaki:** Bölüm 3 / 6 çarpma (abaküslü ve körleme); çarpma dizi değil `MathOperation` soruyor, ayrı üretici ve ders ekranındaki çarpma yolu gerekecek.

**Blok 2'de ayrıca:** 5'lik çıkarmanın ilk sayısı 5–8'den 5–9'a genişletildi (Bölüm 2 ve 5): tek basamakta cevap "1"e yığılıyordu (p2'de %36–39, %38 sınırında); şimdi p2 %30–35, p5 %27–32. Testler artık sabit tohumlu (`MasteryUnit.round(..., random)`); eskiden üretici `Random.Default` kullandığı için ölçüm her koşuda değişiyordu ve sınırdaki değer arada bir testi düşürüyordu.

## 18. Blok 3: p3/p6 çarpma (05.12.2026)

Sekiz çarpma ünitesi. Soru dizi değil, tek `MathOperation(a, "x", b)`; tur yine 5 soru, seri / kupa / lig aynı. Üretici `mastery/MultiplicationMasteryGenerator.kt` (saf, tohumlu): derslerin `MathOperationGenerator.multiplication*` aralıkları `MulStage` olarak yeniden yazıldı (o üreticiler tohum almıyor).

| Çapa | `id` | `lesson_id` | Kod | Ekran | Biçimler (derslerdeki sıra) |
|---|---|---|---|---|---|
| `p3_i04_unite_maratonu` | `p3_multiplication_2x1` | `p3_i04_ustalik` | `p3u1` | abaküs | LessFive → LessFiveFull → Full |
| `p3_i09_unite_maratonu` | `p3_multiplication_2x2` | `p3_i09_ustalik` | `p3u2` | abaküs | Two → TwoFull |
| `p3_i14_unite_maratonu` | `p3_multiplication_3x1` | `p3_i14_ustalik` | `p3u3` | abaküs | ThreeFull |
| `p3_i19_unite_maratonu` | `p3_multiplication_3x2` | `p3_i19_ustalik` | `p3u4` | abaküs | ThreeTwoFive → ThreeTwoFull |
| `p6_i04_unite_maratonu` | `p6_blind_multiplication_2x1_easy` | `p6_i04_ustalik` | `p6u1` | körleme | LessFive |
| `p6_i09_unite_maratonu` | `p6_blind_multiplication_2x1_hard` | `p6_i09_ustalik` | `p6u2` | körleme | LessFiveFull → Full |
| `p6_i14_unite_maratonu` | `p6_blind_multiplication_2x2_easy` | `p6_i14_ustalik` | `p6u3` | körleme | Two |
| `p6_i19_unite_maratonu` | `p6_blind_multiplication_2x2_hard` | `p6_i19_ustalik` | `p6u4` | körleme | TwoFull |

Aralıklar: LessFive onlar 1–5, birler 0–5 × 2–5; LessFiveFull rakamlar 5–9 × 5–9; Full 10–99 × 2–9; Two onlar 1–4, birler 0–4 × onlar 2–4, birler 0–4; TwoFull 10–99 × 10–99; ThreeFull 100–999 × 2–9; ThreeTwoFive rakamlar ≤5 × 10–55; ThreeTwoFull 100–999 × 10–99. En büyük çarpım 999 × 99 = 98.901, Int'e ve 5 sütunlu abaküse sığıyor.

**Merdiven (14 seviye, `MasteryLadder.TOP` aynı).** Bantlar biçim sayısına göre: 3 biçim 1–4 / 5–9 / 10–14 (toplama merdiveninin bantları), 2 biçim 1–7 / 8–14, 1 biçim tek bant. Bant içinde rakam ağırlığı `exp(eğim × konum)` ile kayıyor, eğim bant başında −0,6 (küçük rakam, 0 sık), bant sonunda +1,0 (büyük rakam, 0 seyrek). Tek biçimli kolay üniteler (p6_i04, p6_i14) ve p3_i14 ilerlemeyi yalnız bundan alıyor: 0 rakam payı s1 ~%7–13 → s14 ~%3–6. Seviye nesnesi adet 1, aralık 0 (`MasteryUnit.countFor` = 1, `maxCount` 1); `digits` yalnız `cup_question` metni için ilk çarpanın basamağı.

**Süre (karar: yok, sonraya).** Ders ekranı çarpmada süre tutmuyor: `timeStarter` sayacı yalnız sandık (TYPE_CHEST) derste gösteriyor, ustalık LESSON tipinde; `MasteryRules`'ta süre yalnız flaş aralığı (`intervalFor`, yanlıştan sonra yavaşlama) ve çarpmada flaş yok (`beginQuestion` yalnız dizide çağrılıyor). Süreyi kupaya / seriye bağlamak `MasteryRules.applyAnswer`'a ve kayıt biçimine yeni alan demek; en az dokunan yol olarak şimdilik zorluk yalnız biçim + rakam ağırlığı. Sonraki adım: soru başına geçen süreyi `lesson_answer`'a (ya da `mastery_round_end`'e ortalama) yazıp veriye bakmak, sonra yumuşak süre hedefini yalnız seri bonusuna bağlamak (yavaş çocuk yanlış sayılmaz).

**Ders ekranı.** Ustalık `LessonItem`'ında p3: `isMultiplication = true` (cevap abaküsten, `stepAnswerAlgorithm` çarpma dalı), p6: `isBlinding = true` + `blindingMultiplication = true` (cevap klavyeden). `showCurrentOperation` çarpmada `firstNumberText2 / operator / secondNumberText`'i yazıyor, flaş ve `beginQuestion` çalışmıyor. `recordMasteryAnswer` beklenen cevabı soru tipine göre alıyor (dizide toplam, çarpmada a × b); seri seviye artırınca kalan sorular `unit.round` ile aynı tipte yeniden üretiliyor (`MasteryUnit.round` artık `List<Any>`; dizi üniteleri için `sequences`). Yanlış panelinde "23 × 4 = 92". Atla düğmesi çarpma ustalığında gizli. Ustalıkta doğru çarpma artık haftalık karta (`LessonMilestones.noteCorrect`) yazılmıyor (dizide de yazılmıyordu); Sobi kural sayımı (`recordMultiplication`) sürüyor.

**Ölçülen (seviye başına 1000 soru, sabit tohum):** en sık cevabın payı p3 2×1 ≤%5,2, p6 2×1 kolay ≤%4,6, p6 2×1 zor ≤%3,9, p3 2×2 / p6 2×2 kolay ≤%3,2, 3×1 / 3×2 / p6 2×2 zor ≤%0,7. Test sınırı %7: kolay biçimlerde yalnız ~90–110 farklı çarpım var ve bazıları iki yoldan çıkıyor (55 × 4 = 44 × 5). Test: `MultiplicationMasteryGeneratorTest` (her ünite × 14 seviye: biçim, çarpım sığıyor, tur içinde tekrar yok, yığılma; bant sırası ve eğim artışı), `MasteryUnitTest` (çapa / kimlik).

**Kalan:** süre (yukarıda); çarpmada "Sobi ile analiz et" yok (yalnız dizide); telefonda abaküslü çarpma ustalığında abaküsün sıfırlanması ve 5 basamaklı çarpımın girişi denenmeli (aynı yol günlük soru ve kupa modunda kullanılıyor). Bütün bölümlerde (1–6) ünite maratonlarının ustalığı tamam.

## 19. Ünite başına lig ve profil göstergesi (05.12.2026)

Kullanıcı kararı: bölüm 13'teki "bütün ünitelerde tek lig" kaldırıldı; **her ünitenin kendi ligi** var. Toplam ustalık kupası değişmedi (tek, `p1_addition_direct` belgesinin `cups` alanı; her ünitede kazanılan kupa oraya da ekleniyor).

**Kurallar.** Lig, lig puanı, botlar, ligde oynanan tur, bekleyen terfi / Elmas liderliği ünite başına. Bir ünitedeki terfi diğer ünitelerin ligine dokunmuyor. Botların tohumu kullanıcı + ünite + lig (`MasteryLeague.leagueKey(userKey, unitId)` → `seedFor`), bu yüzden aynı ligde iki ünitenin botları (ad, avatar, puan eğrisi) farklı. Bot eğrileri, terfi kuralı, birleştirme kuralı (ileri olan kazanır) bölüm 13'teki gibi, ünite ünite uygulanıyor.

**Kayıt.**
- Bulut: `users/{uid}/masteryProgress/{unitId}` belgesinin yeni `unitLeague` alanı (tek JSON metni; alanlar bölüm 13'teki gibi). `MasteryProgressRepository` kendi alanlarını `merge` ile yazıyor, ezişme yok. Rules / functions değişmedi (aynı alt koleksiyon).
- Cihaz: yeni `mastery_league_v3` tercih dosyası, anahtar `{uid ya da local}:{unitId}`.
- Senkron ünite başına oturumda bir kez (`syncOnce(context, unit)`): madalyon paneli, lig ekranı, haritada açık madalyon satırı bağlanınca ve profilde (`syncAll`, arka planda). Bulut kaydı o ünite için okunmadan buluta yazılmaz (`cloudReady`, `uid:unitId`). Hiç başlamamış (lige girilmemiş) lig buluta yazılmıyor: yalnız haritada görülen ünitelerde boş kayıt oluşmasın. Hesapsız (`local`) kayıt hesaba ünite ünite birleşiyor. Saat `TrustedClock`.
- Hesap silmede `masteryProgress` koleksiyonu siliniyor (`AccountDeletionHelper`, değişiklik gerekmedi).

**Geçiş.** Eski tek lig (`p1_addition_direct` belgesinin `league` alanı ve cihazdaki `mastery_league_v2`) artık **okunmuyor ve hiçbir üniteye kopyalanmıyor**: her ünite Bronz'dan başlar. Toplam kupa korunuyor. Eski alan / dosya silinmedi (kullanılmıyor; istenirse ileride temizlenebilir).

**Ekranlar.** Haritadaki madalyon o ünitenin liginin kupasını gösteriyor; terfide yalnız o ünitenin satırı yeniden çiziliyor (`onTierChanged(unit)`). Madalyon paneli, lig ekranı, terfi / zirve kutlaması ve oyun içi sayaç o ünitenin ligi. Tur sonundaki kutlama turun ünitesinin.

**GA4** (yeni özel boyut yok, mevcut parametre): `mastery_league_view`, `mastery_league_promote`, `mastery_league_top` artık `lesson_id` (ünitenin `analyticsId`'si) taşıyor; `mastery_rank_change` zaten taşıyordu. `mastery_sync_merge` (league) `outcome` değeri ünite kodlu: `u2_tier_bronze>silver`, `u2_points`, `u2_anon`, `u2_flags` (progress'teki `u2_cups` gibi). Bölüm 15 tablosu güncellendi. Analizde terfi süresi artık `lesson_id` + `outcome` başına.

**Profil göstergesi** (yalnız kendi profilimiz; başkasının profilinde gizli). "Kullanıcı İlerlemesi" sütununda en uzun seri satırının altında bir satır: bütün ünitelerin **en yüksek liginin kupası** (26 dp, lig görselleri) ve sağında **toplam ustalık kupası** (yalnız sayı; erişilebilirlik metni "lig adı, Ustalık kupası: N"). Cihaz kaydından okunuyor (profil açılınca bütün ünitelerin senkronu arka planda başlıyor; sonuç sonraki açılışta görünür, beklenmiyor).
- **Boş durum kararı: gizli.** Hiç ustalık oynanmadıysa (toplam kupa 0 ve bütün üniteler Bronz, puansız, tursuz) satır görünmüyor. Gerekçe: bu sütundaki satırlar boşken / yüklenirken zaten gizleniyor; gri Bronz + 0 çocuğa anlamsız bir "0" gösterir. Eski tek ligden gelen hesapta kupa var ama bütün üniteler oynanmamış olabilir: o zaman Bronz kupa + toplam görünüyor, dokunma kapalı (listede gösterecek ünite yok).
- **Dokununca** kısa liste (`MasteryLeagueDialogs.showUnitLeagues`): oynanmış her ünite, en yüksek lig üstte; satırda ligin kupası, ünite adı ("Bölüm 1 - Kuralsız Toplama": maraton kartının ünite adı; körleme maratonlarında ad yok, maratondan önceki dersin adı " - …" eki atılarak) ve lig adı. Yeni metin eklenmedi (mevcut `ui_ustalik`, `ui_bolum_x_x`, lig adları, `ui_lig_tamam`).

**Kod:** `mastery/MasteryLeague.kt` (`leagueKey`, `isUntouched`, `highestTier`), `MasteryLeagueRepository.kt` (bütün API ünite alıyor: `current / tier / onCupsGained / rank / onRoundPlayed / takePending / debugLead / syncOnce`, ayrıca `allLocal`, `syncAll`, `seedKey`), `MasteryLeagueDialogs.kt`, `MasteryDialogs.kt`, `MasteryRoundSession.kt`, `BlindingLessonFragment`, `LessonAdapter.bindMasteryMedal`, `ProfileFragment.bindMasteryLeague` + `fragment_profile.xml` (`masteryLeagueRow`). Test: `MasteryLeagueTest` (ünite başına botlar farklı, bütün ünitelerin tohumu ayrı, bir ünitede terfi diğerini değiştirmiyor, en yüksek lig / oynanmamış lig).

## 20. Tur sonu sıralama ilerleme ekranı ve terfi (05.12.2026)

Kullanıcı isteği: her ustalık turunun sonunda, ünitenin liginde sıra yükseldiyse Duolingo tarzı sıralama ilerlemesi; terfi aynı ekranda. Eski ayrı terfi penceresi (`dialog_mastery_league_result`) artık kullanılmıyor (dosya duruyor, kod onu açmıyor).

**Ne zaman.** Tur bitince (`MasteryRoundSession.finish`) tur başı kaydı (`start` anında `current` + `TrustedClock` anı) ile şimdiki kayıttan `LeagueClimb.of` hesaplanıyor. Ekran, tur sonu kupa paneli (`MasteryResultPanel`) kutuları sayıp "Devam"ı açınca üstte açılıyor (`onRevealed`). Sıra yükselmediyse, terfi ve ilk Elmas liderliği de yoksa açılmıyor. Yarıda bırakılan turda açılmıyor (terfi olduysa madalyon açılınca gösteriliyor).

**Akış (~3 sn; dokunmak sona atlatır, sonra "Devam" kapatır):**
1. 0,25 sn bekleme; 1,1 sn tırmanış: bütün satırlar tur başındaki yuvalarından tur sonundakine kayar; kullanıcının satırı öndedir (yükseklik, hafif büyüme), geçtiği botlar aşağı iner. Sıra ve lig puanı sayarak artar, liste kullanıcıyı ortada tutar. Botların puanı tur süresince az değiştiği için hepsi yeni yuvasına kayıyor (yalnız geçilenler değil).
2. Terfide satır 1. sıraya varınca 0,25 sn duraklama; 0,7 sn: eski ligin kupası küçülüp söner, yenisi büyüyerek (overshoot) gelir, arkasında altın parıltı, konfeti (`confetti_anim.json`), başlık "Gümüş Lig'e yükseldin!" (`ui_lig_yukseldin_x`, 4 dil; Türkçede lig adları hep "Lig" ile bittiği için ek sabit "'e"), alt satır "Bütün rakiplerini geçtin!". Elmas'ta ilk liderlikte kupa değişmeden parlar, "Elmas Ligin lideri oldun!".
3. 0,3 sn sonra yeni ligin tablosu (0,4 sn geçiş), kullanıcı yerinde (terfide puan 0, en altta).
Tırmanışta alt başlık "Sıralamada yükseldin!" (`ui_lig_siralama_yukseldi`, 4 dil).

**Terfi modeli.** Terfi anı kayıtta yok (puan sıfırlanıyor); eski ligin son tablosu, kullanıcının tam lider olduğu puanla kuruluyor (tur başı puanı + lidere kalan kupa, tur sonu anındaki botlarla). Bir turda iki terfi pratikte olmuyor (terfide puan 0); olursa ekran yalnız ilk ligden son lige tek adım gösterir.

**Bir kez gösterim.** Ekran açılırken ünitenin bekleyen terfisi `takePending` ile "gösterildi" işaretleniyor. Tırmanış terfisiz ama eskiden kalmış gösterilmemiş terfi varsa önce tırmanış, sonra terfi adımı. Madalyon açılırken bekleyen terfi (`showPendingResult`) aynı ekranı doğrudan terfi adımından başlatıyor (`LeagueClimb.promotionOnly`).

**Animasyonlar kapalıysa** (`Settings.Global.ANIMATOR_DURATION_SCALE` 0 ya da `ValueAnimator.areAnimatorsEnabled()` false): doğrudan son hâl (yeni kupa, metin, son tablo), hareket ve konfeti yok.

**Debug** (yalnız debug APK, ünitenin lig ekranında): lig adına uzun basma → lidere yetecek kupa, tırmanış + terfi; kurala (lig adının altındaki metin) uzun basma → bir turluk kupa (65), terfisiz tırmanış. İkisi de bu ekranı açar, kapanınca lig ekranı yeniden açılır.

**GA4:** yeni olay / boyut yok (terfi ölçümü `mastery_league_promote` aynen sürüyor).

**Kod:** `mastery/LeagueClimb.kt` (saf: önce / sonra satırları, geçilen botlar, terfi, yeni lig tablosu), `mastery/MasteryLeagueClimbScreen.kt` (ekran), `MasteryRoundSession.leagueClimb`, `MasteryResultPanel` (`onRevealed`), `BlindingLessonFragment.finishMasteryRound`, `MasteryLeagueDialogs` (`showPendingResult` yeni ekrana yönlendiriyor, debug kısayolları, `RowBinder` / `rankText` / `panelBackground` paylaşıldı), `MasteryLeagueRepository.debugLead(cups)`. Test: `MasteryLeagueTest` (tırmanış yok → null; geçilen botlar = sıra farkı, önce üstte sonra altta; terfide 1. sıra, bütün üsttekiler geçildi, yeni ligde kullanıcı yerinde; Elmas liderliği; yalnız terfi adımı).

## 21. Ustalıkta atlama düğmesi rehberi (05.12.2026)

Bölüm 1–3 ustalık turlarında "sıradaki sayı" (atla) düğmesi görünüyor, ama çocuk ustalığa düğmenin tanıtıldığı körleme derslerinden (p4) önce ulaşabiliyor. Artık ustalık turunda da, hesabın `skip_step_tutorial_shown` değeri false ise (`AuthManager.checkSkipStepTutorialShown`) derslerdeki rehber 5 gösteriliyor; aynı yol (`BlindingLessonFragment.initializeGuideSystem` → `startGuideNumber(5)`), gösterilince işaretleniyor ve derslerde tekrar çıkmıyor. Tur rehber açıkken başlamıyor (Başla rehber örtüsü kalkana kadar çalışmıyor); hesap cevabı gelmeden tur başlatıldıysa rehber o turda araya girmiyor, sonraki turda çıkıyor. Çarpma ustalığında düğme gizli, rehber yok.

## 22. Ustalıkta sihirli değnek (kural tablosu) (05.12.2026)

Ustalık turunda sihirli değnek (`rulesPanelButton`) ünitenin maratonundaki gibi: dokununca o ünitenin kural tablosu abaküsün üstünde açılır / kapanır. Tablo seçimi saf `mastery/MasteryRulesTable.kt`: Bölüm 1 / 2 maratonları abaküslü ders ekranında (`AbacusFragment`) oynandığı için eşikler oradaki `updateActiveRulesPanelTable` ile aynı (liste konumu). Ustalığın geçici ders kaydında konum yok; ünitenin çapası olan maratonun konumu (`GlobalLessonData.createLessonItems(partId)` içinde `anchorId`) kullanılıyor.

| Ünite | Tablo |
|---|---|
| p1 kuralsız (i10) | yok, düğme gizli (maratonda da yok) |
| p1 5'lik (i15) | 5'li |
| p1 10'luk 1–5 (i21) | 10'luk (5'li kardeşli) |
| p1 10'luk 6–9 (i27) | 10'luk |
| p1 boncuk (i32) | boncuk |
| p2 kuralsız | yok |
| p2 5'lik | 5'li (çıkarma başlığı) |
| p2 10'luk | 10'luk çıkarma |
| p2 boncuk | boncuk çıkarma |
| p3 çarpma (abaküslü), p4 / p5 körleme, p6 körleme çarpma | değnek + kural kitabı seçicisi (maratondaki gibi; çocuk tabloyu kitaptan seçer, başlangıçta tablo yok). p3 kitabı AbacusFragment p3 içeriği (toplama tabloları + çarpım), p5 çıkarma bölümü, p6 toplama + çarpım. Kuralsız p4 / p5 ünitelerinde de var (maratonlarında var). |

Kural (kullanıcı kararı): maratonda ne varsa ustalıkta da o. p6 kontrol edildi: p6 maratonu da BlindingLessonFragment `usesRulesTablePicker` (bölüm 4–9) ile değnek + kitap gösteriyor, ustalıkta da var. Kitap içeriği ustalıkta ünitenin bölümünden (`rulesPartId`).

Tablo turu durdurmuyor, zamanlayıcıya / seriye / kupaya / seviye uyarlamasına dokunmuyor (maratonda da durdurmuyor). Ustalıkta seçici `MasteryRulesTable.usesPicker` (p3–p6). Test: `MasteryRulesTableTest` (her `MasteryUnit` için maratonun konumu şablon kaynağından okunup beklenen tabloyla karşılaştırılıyor).

## 23. Uzman tavanı, hızlı tırmanış, bırakma ölçümü (05.12.2026)

Merdiven 14'ten **30'a** uzadı (`MasteryLadder.TOP` = 30, `BASE_TOP` = 14). 1–14 ve kuralları değişmedi; seviye görünmediği için ekranda değişen bir şey yok. `TOP` kullanan yerler yalnız kurallar ve üreticiler; madalyon, sonuç paneli ve ölçüm 14 varsaymıyor (seviye yalnız `step` / `position` olarak gidiyor). Eski sürüm buluttan 15+ seviye okursa kendi tavanına (14) kırpar.

**Abaküslü toplama / çıkarma (Bölüm 1–2).** Abakusta 5 çubuk var (en çok 99999). Elde / ödünç taşan üniteler (10'luk, boncuk; `RuleSpec.spills`) 4 basamakta kalıyor, taşmayanlar (kuralsız, 5'lik) 5 basamağa çıkıyor. Adet ünite tavanıyla kırpılır: kuralsız / 5'lik / boncuk 3, 10'luk 5 (1–14'te en çok 4 zaten). Kural payı 14'ten sonra 0,60'ta kalıyor.

| Seviye | Taşmayan (basamak / adet / ms) | Taşan 10'luk–boncuk (basamak / adet / ms) |
|---|---|---|
| 1–14 | değişmedi (… 14: 3 / 4 / 1900) | değişmedi |
| 15 | 4 / 3 / 2400 | 4 / 3 / 2400 |
| 16 | 4 / 3 / 2100 | 4 / 3 / 2200 |
| 17 | 4 / 4 / 1900 | 4 / 3 / 2000 |
| 18 | 4 / 4 / 1700 | 4 / 4 / 1900 |
| 19 | 4 / 5 / 1600 | 4 / 4 / 1750 |
| 20 | 4 / 5 / 1400 | 4 / 4 / 1600 |
| 21 | 4 / 5 / 1250 | 4 / 4 / 1500 |
| 22 | 4 / 5 / 1100 | 4 / 5 / 1450 |
| 23 | 5 / 3 / 2200 | 4 / 5 / 1400 |
| 24 | 5 / 4 / 1900 | 4 / 5 / 1300 |
| 25 | 5 / 4 / 1700 | 4 / 5 / 1250 |
| 26 | 5 / 5 / 1600 | 4 / 5 / 1200 |
| 27 | 5 / 5 / 1400 | 4 / 5 / 1150 |
| 28 | 5 / 5 / 1250 | 4 / 5 / 1100 |
| 29 | 5 / 5 / 1100 | 4 / 5 / 1050 |
| 30 | 5 / 5 / 1000 | 4 / 5 / 1000 |

Kuralsız ünitede adet 3'te kaldığı için sütun ≤ 9 kısıtı 5 basamakta da geçerli; yığılma ve kural testleri bütün ünite × 30 seviyede koşuyor.

**Körleme (Bölüm 4–5).** 15–30 üç basamak. p5'te 1–14 ilk sayı tavanı (2 basamak) uzmanda kalkıyor: ödünçlü ünitelerde (10'luk, boncuk) ilk sayı 4 basamak (Bölüm 2'deki gibi bir fazla), yoksa 3 basamaklı ilk sayıdan iki çıkarma küçük cevaplara yığılıyordu. Üretici hiç dizi kuramazsa (uzmanda seyrek) deneme sayısını beş katına kadar uzatıyor; 1–14'te kurulabilen dizilerde rastgelelik değişmedi.

| Seviye | Adet tavanı 4 (10'luk) | Adet tavanı 3 |
|---|---|---|
| 15–22 | 3 sayı: 2400 / 2200 / 2000 / 1850 / 1700 / 1550 / 1400 / 1300 | 3 sayı tek bant: 2400 / 2300 / 2200 / 2100 / 2000 / 1900 / 1800 / 1700 |
| 23–30 | 4 sayı: 2200 / 2000 / 1850 / 1700 / 1550 / 1400 / 1300 / 1200 | 1600 / 1550 / 1500 / 1450 / 1400 / 1330 / 1260 / 1200 |

**Çarpma (Bölüm 3, 6).** Biçim bantları 14'te bitiyor; 15+ 14'teki son biçim ve rakam ağırlığı. Zorluk süreden: soru başına hedef süre = basamak çarpımı sayısı (a basamak × b basamak) × basamak başına süre; basamak başına 1–14'te 4000 ms, 15–30'da 4000 → 2000 ms (doğrusal). Örnek 2×1: 1–14 8 sn, 30'da 4 sn; 3×2: 24 sn → 12 sn. Yavaş cevap hiçbir zaman kaybettirmez (kupa ve seri sayılır); yalnız 15+ seviyede seri atlamasını (`applyAnswer(allowBoost=false)`) ve hızlı tırmanışı keser. Tur akışı değişmedi, sayaç gösterilmiyor.

**Hızlı tırmanış (`MasteryRules.applyRound(fast)`).** Tur hatasız (5/5) ve her cevap hızlıysa geçme artışı +1 yerine **+2**, üst üste ikinci ve sonraki böyle turda **+3** (`MasteryState.fastRounds`, kayıtta saklanıyor). Hız sınırı: dizide son sayı gösterildikten sonra `2000 + 1000 × basamak` ms (1 basamak 3 sn, 5 basamak 7 sn); çarpmada soru göründükten sonra seviyenin hedef süresi. Süre ölçülemeyen cevap hızlı sayılmaz (cezası yok). Yavaş, hatalı ya da geçilemeyen tur sayacı sıfırlar; o zaman kurallar eskisi gibi (1–14 başlangıçtaki çocuk için aynı).

**Uzman tahmini** (`MasteryRulesTest.uzmanKacTurdaTirmaniyor`; her cevap doğru, seri atlaması dahil, seviye 1'den):

| | 14'e | 30'a |
|---|---|---|
| Eski kural (her zaman doğru ama hızlı değil) | 5 tur | 10 tur |
| Hızlı tırmanış (her zaman doğru ve hızlı) | 3 tur | 7 tur |

Seri atlaması (seri 3, 5, 7… her ikinci doğruda +1) zaten tur başına ~2 seviye veriyor; hızlı tırmanış tur sonu artışını +1 → +2 / +3 yapıyor. Gerçek çocukta tek yanlış seriyi ve hızlı sayacı sıfırladığı için sayılar alt sınır.

Taşmayan ünitelerde (kuralsız, 5'lik; toplama ve çıkarma) 4–5 basamakta elde / ödünç yok, her sütun ayrı sığmalı; rastgele sayıların çok azı sığıyordu. Toplamada ilk sayının rakamları 0–4 (baş 1–4); adayların yarısı küçük rakamlı (0–4), yarısı rastgele (`RuleSequenceGenerator.firstNumber` / `candidates`). Uzman boncuk toplamada (4 basamak) ilk sayının baş olmayan rakamları çoğunlukla 5–7 (%30 serbest): boncuk kuralı beşliği inik sütunda çıktığından rastgele ilk sayıyla pay 0,46'da kalıyordu. 1–14 değişmedi (en çok 3 basamak).

**Uygulama kapanınca bırakma.** `quit` (`mastery_round_end` outcome=quit, `cup_race_result` quit) artık ekran yok olunca da gidiyor: `BlindingLessonFragment.onDestroyView`, yalnız tur başladıysa ve kapanmadıysa, yapılandırma değişikliğinde (döndürme) değil. `onStop` seçilmedi: arka plana atıp dönmek canlı turu bitirmemeli; arka planda geri gelinirse tur sürüyor. Oturumdaki `isClosed` bir kez gönderilmesini sağlıyor. Arka planda süreç öldürülürse olay gitmiyor (kabul edildi; tur zaten ilerleme yazmadan bitmiş sayılır, kupa cevap başına kayıtlı).

## 24. Seviye uyarlaması: kayan pencere, hedef %80 başarı (06.12.2026)

Eski kural (tur 4/5 → +1, 3/5 → aynı, ≤ 2/5 → −1, seri 3, 5, 7… her ikinci doğruda +1) çocuğu fazla zorluyordu: seri atlaması tur başına ~2 seviye verip çocuğu başarının %50'sine kadar itiyor (benzetimde %48). Yeni kural `MasteryRules.applyAnswer` içinde, her cevapta:

- **Pencere:** ünitenin son 10 cevabı (`MasteryState.recent`, '1' / '0', en yenisi sonda) ve son değişiklikten beri cevap (`sinceChange`). İkisi de ünite belgesinde (`users/{uid}/masteryProgress/{unit}`: `recent`, `sinceChange`) ve cihazda; birleştirmede daha yeni kayıttan (iki cihazın cevapları zaman damgasız sıralanamıyor, pencere en son oynanan cihazı anlatıyor). Eski kayıt boş pencereyle başlar.
- **Pencere ≥ %90 doğru → +1; < %70 → −1** (ulaşılanın en çok `MAX_BEHIND` = 2 altına; görünen hiçbir şey düşmüyor), arası değişmez.
- **Salınım freni:** son değişiklikten beri ve pencerede en az **6** cevap yoksa karar yok.
- **Değişiklikten sonra pencere sıfırlanır** (`keepAfterChange` = 0). Yarıya indirme (son 5'i tutmak) taramada başarıyı %75'e düşürdü: eski seviyedeki cevaplar yeni seviyenin kararını kirletiyor (kolay seviyede biriken doğrular hemen ikinci bir artış veriyor). Sıfırlamak her kararı yalnız o seviyedeki cevaplara bağlıyor.
- **Seri** yalnız kupa çarpanı (10, 10, 15 … 30, değişmedi); seviyeyi tek başına artırmıyor (`BOOST_EVERY` kaldırıldı).
- **Hızlı tırmanış** (bölüm 23) duruyor: hatasız ve hızlı turda tur sonunda +2, üst üste +3; tur içindeki pencere artışının üstüne ekleniyor.
- **Yanlıştan sonra +300 ms** duruyor. Yavaş çarpma (15+, hedef süre aşıldı) yine seviye artırmıyor, pencereye sayılıyor.
- **Tur geçme** (≥ 4/5) seviyeyi artık değiştirmiyor; yalnız sonuç paneli (`passed`), `cup_race_result` win / loss, `mastery_round_end` pass / fail ve `lesson_step_pass` (ilk geçiş, `firstPassFails`) için. Ölçüm olayları ve parametreler değişmedi.
- Tur içinde seviye değişince (artış ya da iniş) kalan sorular yeni seviyeden üretiliyor (`MasteryAnswerResult.levelChanged`; önceden yalnız seri artışında).

**Benzetim** (`MasteryAdaptationSimulationTest`): sanal oyuncu soruyu `p = 1 / (1 + e^−(beceri − seviye))` olasılıkla bilir, beceri her cevapta öğrenme hızı kadar artar. Gruplar (eşit pay): hiç öğrenmeyen (beceri 3–7, öğrenme 0), yavaş (2–5, +0,015 / cevap), normal (2–5, +0,04), uzman (6–10, +0,1; cevapların %90'ı hızlı). Oyuncu başına 200 cevap, başarı ilk 20 cevaptan sonra ölçülüyor. Normal koşu 1000 oyuncu ve %76–84 aralığını denetliyor; tam koşu (10 000 oyuncu, eski ↔ yeni, ayar taraması) `MASTERY_SIM=1` ortam değişkeniyle, ~7 sn. Tohum sabit (2026).

| 10 000 oyuncu | Eski: başarı ort / medyan | Yeni: başarı ort / medyan | Eski: değişim / yön dönüşü (100 cevapta) | Yeni: değişim / yön dönüşü |
|---|---|---|---|---|
| Hepsi | 0,477 / 0,483 | **0,793 / 0,794** | 21,4 / 11,3 | 13,0 / 7,5 |
| Hiç öğrenmeyen | 0,403 / 0,411 | 0,763 / 0,767 | 16,0 / 9,6 | 11,8 / 7,8 |
| Yavaş | 0,457 / 0,461 | 0,789 / 0,789 | 19,8 / 11,6 | 12,0 / 7,9 |
| Normal | 0,496 / 0,494 | 0,828 / 0,828 | 22,5 / 12,3 | 12,4 / 6,9 |
| Uzman | 0,552 / 0,550 | 0,792 / 0,794 | 27,2 / 11,6 | 16,0 / 7,6 |

Uzman grubu 14'e: eski medyan 54 cevap, yeni 66 (hepsi ulaşıyor); 30'a 200 cevapta eski %21, yeni %5. Her cevabı doğru oyuncu (tur sayısı, 14'e / 30'a): hızlı: eski 3 / 7, yeni 5 / 10; hızlı değil: eski 5 / 10, yeni 16 / 35. Hep doğru ama yavaş çocuk artık 6 cevapta bir seviye çıkıyor; hızlı olan hızlı tırmanışla tur başına ~4.

Not: benzetimdeki modelde eski kural %48'de dengeleniyor; gerçek çocukta "~%70" gözlemi beceri eğrisine bağlı. Yeni kural modele daha az duyarlı: denge noktası pencere eşiklerinden geliyor (öğrenen çocuk biraz üstünde, öğrenmeyen biraz altında kalıyor). Gerçek oran `lesson_answer` (is_correct) ile ünite başına izlenmeli.

**Ayar taraması** (2000 oyuncu): pencere 8 / 10 / 12, artış 0,85 / 0,9, iniş 0,6 / 0,7 / 0,75, en az aralık 4 / 5 / 6, sıfırla / yarıya indir. Seçilen 10 / 0,9 / 0,7 / 6 / sıfırla: %79,4, en düşük salınımlılardan, brief'teki pencere ve eşiklerle aynı. Aralık 5 %77,7'de kaldı (alt sınıra yakın); 8'lik pencere + yarıya indirme %81 ve daha az dönüş verdi ama 8'lik pencerede 7/8 = %87,5 eşiği geçemiyor, artış yalnız kusursuz 8'de oluyor.

### 24.1 Güçlü çocuk hızlandırıcısı (06.12.2026, telefon denemesi: "bana şu an çok kolay")

Pencere tek başına hep doğru çocuğu 6 cevapta bir seviye çıkarıyordu (14'e 16 tur). Eklenen:

- **Seri hızlandırıcısı:** kesintisiz 5 doğruda pencere beklenmeden +1, seri sürdükçe her 2 doğruda bir +1 daha (`Adaptation.runMin` = 5, `runGap` = 2). Seri kupası değişmedi.
- **Yalnız "henüz zorlanmamış" çocukta:** pencere bir kez seviye indirince (`MasteryState.calibrated`, kayıtta `calibrated`, birleştirmede VEYA) hızlandırıcı o ünitede kapanır; sonrası salt pencere. Bu koşul olmadan bütün taramalar başarıyı %56–71'e düşürdü (normal çocuğun 5'lik serileri de onu itiyordu); koşulla çocuk zorlandığı yere hızlı varıyor, orada pencere dengeliyor.
- **İniş eşiği %75** (10'luk pencerede 7/10 iner): hızlandırıcının bıraktığı fazladan itişi dengeliyor. Artış %90, en az aralık 6, değişiklikte pencere sıfırlanır (değişmedi).
- Temiz tur ek artışı (5/5'te +1) denendi, seçilmedi (`cleanRoundBonus` = 0): hep doğru yavaş çocuğu 5 tura indiriyor ama öğrenmeyen grubu %74,5'e çekiyor; hızlı tırmanış (+2 / +3) zaten var.

| 10 000 oyuncu | ESKİ (tur kuralları) | MEVCUT (pencere 10 / aralık 6) | YENİ (+ seri hızlandırıcı, iniş %75) |
|---|---|---|---|
| Başarı ort, hepsi | 0,477 | 0,793 | **0,794** |
| Hiç öğrenmeyen / yavaş / normal / uzman | 0,403 / 0,457 / 0,496 / 0,552 | 0,763 / 0,789 / 0,828 / 0,792 | 0,755 / 0,797 / 0,836 / 0,789 |
| Değişim / yön dönüşü (100 cevapta) | 21,4 / 11,3 | 13,0 / 7,5 | 14,5 / 8,4 |
| Hep doğru, hızlı değil: 14'e / 30'a (tur) | 5 / 10 | 16 / 35 | **6 / 13** |
| Hep doğru ve hızlı: 14'e / 30'a (tur) | 3 / 7 | 5 / 10 | **3 / 7** |

Testlerin sınırları: 1000 oyuncuda ortalama %78–82, öğrenmeyen ve yavaş grup ≥ %74; hep doğru yavaş çocuk 14'e 5–7 tur, hızlı 3–4 tur (`MasteryAdaptationSimulationTest`).

## 25. Ustalık tanıtım balonu ve küçük düzeltmeler (06.12.2026)

**Tanıtım balonu.** Ünite maratonu ilk kez BİTTİKTEN sonra (ders ilerlemesinde `stepIsFinish`, yalnız okunuyor; madalyonun açılması değişmedi, maratonla birlikte açılıyor), ustalığa hiç girilmemiş ünitede, haritada madalyonun hemen altında balon: "Ustalık açıldı! Soruları çöz, kupa topla, ligde yüksel 🏆" (4 dil, `ui_ustalik_tanitim_balonu`), oku madalyonu gösteriyor; madalyonun çevresinde altın halka ~4 sn yumuşakça parlıyor (mevcut nabız animasyonuna ek). Balona ya da madalyona (ustalığa giriş) dokununca, liste ekrandan kalkınca kapanıyor. Hesap başına bir kez: `users/{uid}/masteryProgress/p1_addition_direct` belgesinde `introShown` (birleştirmede VEYA), cihazda kopyası. Kurallar değişmedi: `users/{uid}/{subcollection}` sahibine yazılabilir. Silip kurunca bulut cevabı gelmeden gösterilmiyor (`MasteryProgressRepository.cloudChecked`; cevap gelince satır bir kez yeniden çiziliyor). Balon içerik katmanında, her çizimde satırdaki madalyona hizalanıyor (kaydırınca satırla gider, satır görünmüyorsa gizli); bağlamada yalnız önbellekten ucuz kontrol. Kod: `mastery/MasteryIntroBubble.kt`, `LessonAdapter.bindMasteryMedal`. Ölçüm: `mastery_intro_bubble_shown` (bölüm 15); giriş mevcut `mastery_medal_tap` / `mastery_round_start` ile.

**Ne zaman (rekor rehberiyle aynı gösterimde değil).** Maraton bitip haritaya dönülen gösterimde (ilk maratondan sonra) maraton / rekor rehberi çıkıyor (`MarathonGuideStore` bekleyen bayrağı, `MapFragment.maybeShowPendingMarathonGuide`, ChestFragment claim sonrası). Balon o gösterimde çıkmasın diye (`MasteryIntroRules`, test `MasteryIntroRulesTest`): bitmiş maraton listede ilk görüldüğünde yalnız "fark edildi" yazılır (cihazda kalıcı, hesap başına) ve anı bellekte tutulur; balon ancak sonraki bir ders bitişi → haritaya dönüşte (`MainActivity.finalizeMapReturnAfterLessonClaim`, fromLessonFinish; fark etmeyle 5 sn içindeki dönüş aynı gösterim sayılır) ya da uygulama yeniden açılınca çıkar. Rekor rehberi bekliyorsa hiç çıkmaz. Dönüşte madalyon satırları bir kez yeniden bağlanıyor.

**Kural kitabı göstergelerin altında kalıyordu.** Ustalık göstergeleri (kupa sayacı, seri rozeti) kodla, yüksek gölgeyle (elevation 20dp) ekleniyor; kural kitabı (RulesFragment, sağ üst) onların altında kalıyordu. Yalnız kitap açıkken göstergeler gizleniyor (kullanıcı kararı: değnek tablosu açıkken görünür kalıyor) (`MasteryHud.setCovered`, BlindingLessonFragment'te yerleşim dinleyicisi), kapanınca seri sürüyorsa rozet geri geliyor. Abaküslü ustalık da aynı ekran, ikisinde de geçerli.

**Tur sonunda klavye.** Körlemede cevap alanı sistem klavyesiyle yazılıyor; tur bitince klavye kapatılıp odak bırakılıyor (`hideMasteryKeyboard`, sonuç paneli ve lig ekranından önce).

**Abaküs boyutu düğmesi.** Abaküslü ustalıkta (Bölüm 1–3) derslerdeki abaküs ayar düğmesi görünüyor; aynı `AbacusSettingsPanel` ve aynı tercih kaydı (ekran zaten kuruyordu, yalnız düğme gizliydi). Körleme ustalığında yok.

**Bölüm 1 Ünite 1 ustalığı: sayı tanıma (06.12.2026, kullanıcı isteği).** Önceden p1_i04'te madalyon yoktu. Yeni ünite `NUMBER_RECOGNITION`: id `p1_number_recognition` (bulut belgesi `users/{uid}/masteryProgress/p1_number_recognition`), çapa `p1_i04_unite_maratonu`, GA4 `p1_i04_ustalik`, kod `u0` (u1–u5 kayıtlarda duruyor, yeniden numaralanmadı; ünite kimlikleri değişmedi). Maratondaki gibi: ekrandaki sayı abaküse kurulur (tek sayılık dizi, cevap abaküsteki değer). Merdiven `MasteryLadder.recognitionLevels`: 1–3 tek basamak, 4–7 iki, 8–12 üç, 13–18 dört, 19–30 beş basamak (abaküste 5 çubuk); bant içinde baş olmayan basamağın 0 olma payı %10 → %35 (405, 30 070; `NumberRecognitionGenerator`) ve hız sınırı. Değnek yok (maratonda da yok). Ünite ligi, toplam kupaya katkı, madalyon ve ölçüm diğer ünitelerle aynı. Bölüm 1–6'daki 27 ünite maratonunun hepsinde artık ustalık var.

**Tanıtım balonu: neden görünmüyordu, ne düzeltildi.** (1) Ünite 1'de madalyon yoktu; ilk maraton p1_i04 olduğu için yeni kullanıcı balonu ancak Ünite 2 maratonundan sonra görebilirdi. (2) Girişsiz oynayan çocukta (`currentUser` yok) balon hiç çıkmıyordu: artık hesap yoksa yalnız cihazda (`shown:anon`, `noticed:anon`), bulut beklenmeden. (3) Maratonun sonuç ekranı haritayı örterken liste bağlanınca "fark edildi" erken yazılıyor, rehberden sonra aynı gösterimde balon çıkabiliyordu; ders / sonuç ekranı, rozet, seri ya da ders paneli haritayı örterken (`MainActivity.marathonGuideMapBlockReason`, `LessonPanel`) ne fark edilir ne gösterilir; örtü kalkınca (`pumpPostLessonQueue` → `MasteryIntroBubble.onMapSettled`) madalyonlar yeniden bağlanır. Balon üstüne sonradan bir ekran açılırsa gizlenir. Yeni hesapta belge yokken sunucu cevabı (`data == null`, önbellekten değil) "bakıldı" sayılıyor ve satır yeniden çiziliyor. Uçtan uca sıra testi: `MasteryIntroRulesTest.yeniHesapAkisi`.

**Tanıtım balonu kuralları (güncel, 06.12.2026, ikinci telefon denemesinden sonra; yukarıdaki "hesap başına bir kez" yerine).** `MasteryIntroRules` (saf), `MasteryIntroBubble`, test `MasteryIntroRulesTest`.

- **Tetikler:** (a) bir ünite maratonu bittikten sonraki ilk harita gösterimi (maratonun bittiği gösterimde rekor rehberi çıkıyor; orada değil, sonraki ders dönüşünde); (b) sürecin ilk harita gösterimi (uygulama yeni süreçle açıldı; arka plandan dönüş ya da her harita ziyareti değil). (b) ilk ders dönüşüne kadar sürer.
- **Sayaç:** hesap başına en çok 3 gösterim; 4.den itibaren hiç. Girişliyse `introShows` paylaşılan belgede (`users/{uid}/masteryProgress/p1_addition_direct`, birleştirmeyle; birleştirmede büyük olan), girişsizde cihazda. Eski `introShown` = true 1 sayılır. Gösterim, madalyon ekranda tam görününce sayılır (önden bağlanan, hiç görünmeyen satır sayılmaz).
- **Durdurucu:** herhangi bir ünitede ustalık turu TAMAMLANDIYSA hiç (`roundCompleted`, tur sonunda paylaşılan belgeye yazılıyor, cihazlar arası; eski hesaplarda cihazdaki ünite kayıtlarında `roundsPlayed` > 0 da sayılır). Ustalığa girip turu bitirmeden çıkmak durdurmaz.
- **Madalyon:** maratonu bitmiş madalyonlardan kullanıcının konumuna (açılmış son ders) en yakını; eşitlikte öndeki. Liste kaydırılmaz. **Ekran dışındaysa:** aynı harita gösteriminde bekler; kullanıcı kaydırıp madalyon tam görünür olunca balon çıkar ve sayılır; ders açılıp dönülünce (gösterim bitti) bekleyen balon atılır, o gösterim sayılmaz.
- **Çakışma:** rekor rehberi bekliyorken, haritanın üstünde ders / sonuç ekranı, rozet, seri ya da ders paneli varken yok; bir şey üstüne açılırsa balon gizlenir; ders dönüşünde kapanır.
- **GA4:** `mastery_intro_bubble_shown` her gösterimde; `lesson_id` (ünite `…_ustalik`) ve `attempt_no` = kaçıncı gösterim (1–3). `attempt_no` kayıtlı metrik ve lig / tur sonu olaylarında zaten gidiyor; yeni boyut yok.

**Ustalıkta reklam: turlar arasında (06.12.2026).** Haritaya dönüşte reklam yok (`if (!isMasteryMode) shouldShowAdOnReturn = true` aynen). Sonuç panelinde "Devam"a basınca, yeni tur başlamadan geçiş reklamı sorulur: `MainActivity.checkAndShowInterstitialAdIfAllowed("mastery_between_rounds", ignoreReturnFlag = true, showAdSkipAfter = false)`. Kapılar derslerle aynı ve ortak: giriş, Pro / öğretmen muafiyeti, 5 dk aralığı (`lastInterstitialAdShownTime` derslerle paylaşılıyor), başlangıç kapısı. Reklam hazır değilse ya da izin yoksa tur hemen başlar; reklam kapanınca ya da gösterilemezse tur başlar. Reklamdan sonra Pro paneli (AdSkip) açılmaz. "Devam" ancak kupa sayımı bitince açılıyor; sıralama / terfi ekranı modal pencere, kapanmadan Devam'a basılamıyor. Reklam tur sırasında hazır olsun diye ustalık başlarken yükleme dürtülüyor (yalnız uygun kullanıcıya). Ölçüm: `ad_shown` / `ad_not_ready` aynen (`ad_type` = interstitial); turlar arası ayrımı yalnız günlükte (`AdDiag`, logContext). GA4'te ayırmak için kayıtlı bir reklam parametresi yok, yeni boyut açılmadı.
