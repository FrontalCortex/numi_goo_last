# Ders hunisi analizi (3 Aralık 2026)

Kapsam: öğretici + ders soruları. Veri: GA4 numigo-new, 17 Kasım – 3 Aralık 2026 (219 yeni kullanıcı, 94 kayıt tamamlayan).
Ayrıntılı ham notlar (oturum notları klasöründe): `ga4_ders_hunisi_2026-12-03.md`, `analiz_ders_icerigi.md`, `analiz_ogretici_kilit.md`.

## 1. Güncel huni (giriş → ilk bitiriş, kullanıcı)

| Ders | 17–30 Kas | 17 Kas–3 Ara | Oran | Not |
|---|---|---|---|---|
| i01 | 59→56 | 90→84 | %93 | |
| i02 | 55→50 | 83→71 | %86 | `lesson_step_fail` en çok burada: 36 olay / 26 kişi |
| i03 | 49→40 | 69→55 | %80 | 3–5 haneye ani geçiş |
| i04 maraton | 43→38 | 58→51 | %88 | `lesson_abandon_no_answer` en çok burada: 30 / 20 |
| i06 | 32→27 | 44→38 | %86 | `lesson_unlock_offer` en çok burada: 19 / 11 |
| i07 | 26→25 | 37→34 | %92 | |
| i08 | 24→21 | 33→32 | %97 | step_fail 17 / 9 |
| i09 | 24→19 | 31→24 | %77 | öğreticisiz 4–5 haneye geçiş |
| i10 ünite maratonu | 21→14 | 26→19 | %73 | step_fail 20 / 11 |
| i12 (5'lik kurallar) | 17→13 | 25→19 | %76 | abandon_no_answer 16 / 7 |
| i13 | 11→9 | 17→12 | %71 | |
| i14 | 10→5 | 13→7 | **%54** | en zayıf orta ders |
| i15 maraton | 6→5 | 9→6 | %67 | |
| i17 (10'luk kurallar) | 9→5 | 11→8 | %73 | |
| i18 | 3→1 | 8→4 | %50 | küçük örneklem |
| i19 | 2→0 | 5→2 | | |

Öğretici başlatan (tutorial_no: kullanıcı): 1: 213 · 100: 88 · 101: 69 · 2: 46 · 102: 37 · 103: 33 · 3: 27 · 4: 17 · 5: 11 · 6: 8.

Ders içi oranlardan büyük kayıp **dersler arasında**: i03 bitiren 55 → i04 (maraton) → t2/i06 46 (-%16); i10 bitiren 19 ile i12 giren 25 arasındaki fark anahtarla atlamadan geliyor (aşağıda).

## 2. Kopma noktaları: kanıt → neden → öneri

### K1. Maratonlar (i04, i10, i15) hıza bağlı geçiyor — EN ÖNEMLİ
- **Kanıt:** `AbacusFragment.kt:3446` `calculateChestScore`: puan = `başarı% × 5 × çarpan`, çarpan = `max(1, 4 − 3·süre/worstCupTime)`; geçmek için puan ≥ 500 (`:3343`). %100 doğru her sürede geçer; ama i10'da (13 soru, `worstCupTime=150`) 12/13 doğru için ≤ ~146 sn, 8/13 için ≤ ~118 sn gerekir. Yavaş ama doğru çocuk tek hatayla kalıyor. i04'te abandon_no_answer 30/20 (en yüksek), i10'da step_fail 20/11.
- **Neden:** Yorumda `worstCupTime` "1 yıldız için süre" diye tanımlı ama geçme koşuluna da giriyor. Başarısız olunca yalnızca haritaya dönülüyor.
- **Öneri (ürün kararı):** Geçmeyi süreden ayır: geçme = başarı ≥ %X (ör. %75), süre yalnızca yıldız/puanı belirlesin. Not: `worstCupTime` kullanıcının Firestore ilerlemesinde saklanıyor ve şablonu eziyor (`GlobalLessonData.kt:854`); yalnızca şablondaki değeri büyütmek mevcut kullanıcılara yansımaz, formül tarafında değişiklik gerekir.

### K2. Başarısızlık cezası ağır: öğretici baştan, enerji, tekrar dene yok
- **Kanıt:** `LessonResultFalse` ekranında yalnızca haritaya dönüş düğmesi var. `tutorialIsFinish` yalnızca başarıda true (`LessonResult.kt:136`), bu yüzden yeniden denemede öğretici baştan oynuyor (t3 82 adım, t5 68, t1/t100 30). Her "Başla/Devam et" 1 enerji (`LessonAdapter.kt:642-675`, tavan 5, 10 dk yenilenme); başarısız deneme de harcıyor.
- **Öneri:** (a) Başarısız denemede öğreticiyi bitti say (küçük kod, onay gerekli); (b) sonuç ekranına "Tekrar dene" düğmesi (orta, onay gerekli); (c) başarısız denemede enerjiyi iade et ya da ilk ünitede enerjiyi kapat (ürün kararı). `energy_blocked` bugüne dek 2 kişi; enerji henüz ana kopma nedeni değil ama (a) ve maraton düzeltilmezse büyür.

### K3. i02 — en çok hata
- **Kanıt:** step_fail 36 olay/26 kişi. i02 7 soruda 6 doğru istiyor (hata toleransı 1); i08, i09, i14 6'da 5.
- **Öneri (ürün kararı, küçük kod):** İlk ünitede toleransı 2'ye çıkar (7'de 5) ya da yanlışta aynı soruyu bir kez daha sor.

### K4. i03, i09, i14 — basamak sıçraması, öğreticisiz zorlaşma
- **Kanıt:** i03 doğrudan 3–5 haneye çıkıyor (%80). i09 öğreticisiz 4–5 haneye geçiyor (%77). i14'te öğretici yok, 4–5 hane ve `generateRelatedNumbers2` her sütunda 5'lik kuralı %80 olasılıkla zorluyor (%54).
- **Öneri (müfredat kararı):** Basamak sayısını kademeli artır (önce 2–3, sonra 4–5); i14'te 5'lik kural zorlamasını %50'ye indir ya da önüne kısa bir hatırlatma öğreticisi koy.

### K5. Uzun öğreticiler (t3 82 adım, t5 68)
- **Kanıt:** t3→t4 kullanıcı 27→17 (-%37), t5→t6 11→8. Tahmini süre t3 ~5-6 dk.
- **Öneri (ürün kararı):** t3 ve t5'i ikiye böl ya da anlatım adımlarını kısalt; ilk boncuk görevini öne çek.

### K6. Anahtarla ders atlama ve kilitli kart
- **Kanıt:** `lesson_unlock_offer` kilitli karta dokununca atılıyor (`LessonAdapter.kt:324`), tekilleştirme yok; en çok i06 (19/11), yani i04 maratonunda kalanlar i06'yı açmaya çalışıyor. Yeni kullanıcının 1 anahtarı var; i10 bitiren 19 < i12 giren 25 → maratonu anahtarla atlayanlar var.
- **Öneri:** K1 düzelirse büyük ölçüde çözülür. Küçük ek: kilitli panelde "önce şu dersi bitir" kısayolu (onay gerekli).

### K7. İlk öğretici (t1) — 213 başlatan, 94 kayıt
- **Kanıt:** t1'in 30 adımının 25'i anlatım ve olay üretmiyor; kayıt öncesi t1'de çıkış/atla yok. Kayıt adımlarında parent_consent'te büyük düşüş (162→78), yani kopmanın önemli kısmı öğretici değil kayıt.
- **Öneri:** Yeni `tutorial_end` olayı (aşağıda) gelince yeniden bak; kayıt kopması ayrı iş.

## 3. Ölçüm düzeltmeleri (uygulandı)

1. **zzd ekran adı:** `NumiGooApplication.screenNameOf` artık uygulama paketi dışındaki fragment'ları saymıyor; `ForceUpdateManager` Activity'ye bağlı Task dinleyicileri yerine düz dinleyici kullanıyor (görünmez Play hizmetleri fragment'ı artık eklenmiyor). Sürüm derlemesinde fragment sınıf adlarının korunduğu `mapping.txt` ile doğrulandı.
2. **`tutorial_end` olayı:** var olan parametrelerle (`tutorial_no`, `outcome`, `lesson_id`, `first_time`) — `outcome` = `done` / `skip_s{n}` / `quit_s{n}` / `bg_s{n}`. Bitirme oranı = `done` ÷ (`tutorial_started`, `first_time=true`); `_s{n}` kopma adımını verir.

## 4. Ölçümde kalan boşluklar (karar gerekli)
- `lesson_step_fail` yalnızca tüm sorular bitip başarısız olununca atılıyor; yarıda, cevap verdikten sonra çıkan hiçbir olay üretmiyor.
- `tutorial_stuck_reason.choice` ve `lesson_step_fail` neden parametresi GA4'te özel boyut değil → nedene göre kırılım alınamıyor. Boyut kotası dolu; yer açmak için kullanılmayan bir boyutu arşivlemek gerekir.
- `lesson_item_finish` olayında süre/hata/yıldız metrikleri 0 geliyor.

## 4b. Uygulanan kararlar (3 Aralık, telefonda doğrulandı)
- Maraton geçme ve 1. yıldız eşiği 500 → **375** (`ChestTypeProgressHelper.PASS_SCORE`; commit 3d5d908d). Maratonda kalanlar ortalama %86 doğru yapıyordu, yani süreden kalıyorlardı.
- i02: öğreticideki "32" hatası (kişi başı ~1,5 kez) sorun sayılmadı. Asıl sorun öğreticinin atlanması: t100'ü başlatan 83 kişiden 53'ü ilk soruya geldi. 2. adımdaki davet (`tutorial1_3`) silindi; "Eğitimi atla" t100'de `t100_32_birler_2yi` geçilince açılıyor (`TutorialStep.unlocksSkip`, diğer öğreticiler eskisi gibi).
- Yeni `lesson_answer` olayı: her ders/maraton cevabı, yanlışta `wrong_answer` = "beklenen>verilen".
- Ölçüm planı: i02 geçme oranı (%86), en az bir kez kalan (%31) ve `tutorial_end` t100 dağılımı `app_version` ile eski/yeni sürüm karşılaştırılacak; yeni sürümde i02'ye 60-80 kişi girince (~2-3 hafta).

## 4c. Sonraya bırakılan notlar
- (03.12) Kullanıcı: başarısız denemede öğreticinin baştan oynaması asıl sorun olmayabilir — kalan çocuk "Eğitimi atla" ile doğrudan teste geçebiliyor. İleri derslerdeki azalmanın başka nedeni olabilir; `tutorial_end` (skip/quit/bg) ve `lesson_answer` verisi geldikten sonra yeniden bakılacak.

## 4d. Bırakanlar geri dönüyor mu? (GA4 huni, 17 Kas–3 Ara)
- i04'ü cevapsız kapatan 20 kişiden 15'i sonra yeni oturum açtı, 14'ü i04'ü bitirdi → geçici çıkış (bitirenlerin dönüşü ~%66).
- Derse girenlerin sonra yeni oturum açma oranı: i02 %59, i03 %61, i09 %76, i12 %77, i13 %89, i14 %93. i02'de kalanlar %54 (girenlerin geneline yakın).
- Yorum: kalıcı kayıp ilk günlerde (i02–i03 civarı, ~%40 dönmüyor) ve dersi geçip geçmemekten bağımsız görünüyor → ders zorluğundan çok erken dönem bağlılık sorunu. İleri derslerde bırakmalar çoğunlukla geçici. Sınır: 3 Aralık'a yakın gelenlerin dönmeye zamanı olmadı; "bitirmeyenler" ayrı segmentlenemedi.
- i03 tek adıma indirildi (2×8 → 1×8; eski 1. adımı bitiren dersi bitirmiş sayılır), commit edilmedi.

## 4e. i02'ye girip dönmeyenler kim? (GA4, 91 giren / 54 dönen)
- Kayıtta beyan edilen yaş: 18+ %52,5 döner (40 kişi; dönmeyen 37'nin 19'u). Çocuklar (4–6, 9–10, 11–14) ~%71–75 (küçük örneklemler). 15–17 %37,5 (8 kişi).
- Nereden duydu: Instagram %68, Facebook %50, TikTok %44 (küçük).
- Abaküs bilgisi: some %51 (35 kişi), none %65, good %77 (küçük).
- Fark yok: ülke, kanal grubu, cihaz. Okunamayan: rol, bildirim izni, cinsiyet, son çıkış ekranı.
- Yorum: kaybın yarısı yetişkin (18+) kullanıcılardan; çocuklarda dönüş ~%73. Yetişkin ve "biraz bilen" kullanıcı temel sayı kurma derslerinde sıkılıyor olabilir.
- Karar (04.12): hedef kitle çocuklar. Yetişkinler için seviye testi yapılmayacak; yetişkin kaybı reklam/kitle sorunu. Sonraki huni analizleri yaşı ≤14 olanlara bakmalı.

## 5. Onay bekleyenler (öncelik sırasıyla)
1. Maraton geçme koşulunu süreden ayırmak (K1).
2. Başarısız denemede öğreticiyi tekrar oynatmamak (K2a).
3. Başarısızlık ekranına "Tekrar dene" (K2b).
4. i02 / ilk ünite hata toleransı (K3).
5. i03/i09/i14 basamak ve 5'lik kural zorluğu (K4).
6. Başarısız denemede enerji iadesi / ilk ünitede enerji yok (K2c).
7. t3, t5 öğreticilerini bölmek (K5).
8. Kilitli panelde "önce şunu bitir" kısayolu (K6).
