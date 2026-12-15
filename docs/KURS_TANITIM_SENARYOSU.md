# Kurs sahiplerine tanıtım videosu – senaryo ve çekim listesi

Hedef: soroban kursu sahibi / öğretmeni (bkz. `SOROBAN_KURS_PAZARI.md`). Video kurs sahiplerine
WhatsApp'tan gönderilecek; Reels'teki gibi "uygulama tanıtımına geçince düşüş"
burada beklenmiyor, çünkü izleyen kişi zaten ürünü görmek için izliyor. Yine de ilk 5 saniye
**sorunla** açılıyor, uygulamayla değil.

- **Uzun sürüm:** ~2 dk 15 sn (9 sahne). İlgilenen kurs sahibine.
- **Kısa sürüm:** ~45 sn (sahne 1, 4, 5, 6, 9'un kısaltılmışı). İlk WhatsApp mesajı için.
- Ekran yazıları en çok 2 satır.
- **Seslendirme metinden üretilmiş ses** (TTS). Seslendirme sütunundaki cümleler ona göre yazıldı:
  kısa, tek fikirli, kısaltmasız; sayılar yazıyla okunacak biçimde ("on soruluk"). Okuma süresi
  sahne süresini aşarsa önce cümleyi kısalt, sonra çekimi uzat.
- Videoda iletişim bilgisi yok: video zaten WhatsApp sohbetinde gidiyor, cevap oradan geliyor.
- Videoda fiyat, şube sayısı ya da henüz olmayan bir özellik söylenmiyor.

## Seslendirme dosyaları (montajın son hâli, 24.10.2026)

Kurgu `C:UsersASUSVideosSorobit_tanitimmontajetiklerkurs_metin.js` içinde (kesimler, hızlar,
odaklar, ekran yazıları). Her satır ayrı bir ses dosyası: `VideosSorobit_tanitimkursseskurs_soundN.mp3`.
Dosyalar konunca `VIDEO=kurs node ogrenci_montaj.js` yazıların süresini sese göre kendisi ayarlıyor.
Ekran yazısı aynı cümle (vurgular hariç).

26.10.2026: video `kurs/Sorobit_ogretmen_sinif.mp4` (2 dk 38 sn). Ödev ver'e Gelişmiş paneli iki satır (guncel3_gelismis),
İlerleme'de Ödev başarısı yeni ekranla (guncel1_ogt_basari, öğretmenden Ted) ve üç yeni satır. Gelişmiş bölümü ayrıca tek başına:
`kurs/Sorobit_gelismis_panel.mp4` (12 sn, bu videonun 18–34,5. saniyeleri, 1,4 kat).

| N | Sahne | Metin |
|---|---|---|
| 0 | açılış | Ödevi kim yaptı, kim yapmadı? Derse girmeden bilin. |
| 1 | sınıf aç | Her grubunuz için uygulamada bir sınıf açın. |
| 2 | sınıf aç | Her sınıfın bir katılma kodu olur. |
| 3 | öğrenciler | Katılma kodu, sınıf ekranında sağ üstteki ayarlar düğmesinde. |
| 4 | öğrenciler | Kodu velilere gönderin, öğrenci kodu girip sınıfa katılsın. |
| 5 | öğrenciler | Ya da Ekle düğmesiyle öğrenciyi kullanıcı adıyla davet edin. |
| 6 | ödev ver | Sınıfa Ödevler ekranından yeni ödev verin. |
| 7 | ödev ver | İşlemi ve kuralı seçin: kuralsız, beşlik, onluk, boncuk. |
| 8 | ödev ver | Basamak sayısını, sayı adedini ve hızı siz belirleyin. |
| 9 | ödev ver | Gelişmiş'te her kuralda hangi sayıların gelebileceğini seçin. |
| 10 | ödev ver | Çarpmada her basamağa hangi rakamların geleceğini belirleyin. |
| 11 | ödev ver | Göndermeden önce öğrencinin göreceği örnek soruyu görün. |
| 12 | ödev ver | Kurala uymayan bir seçimde uygulama sizi uyarır. |
| 13 | ödev ver | Ödevi bütün sınıfa ya da yalnızca seçtiğiniz öğrencilere verebilirsiniz. |
| 14 | ödev ver | Tek dokunuşla gönderin. |
| 15 | öğrenci çözer | Öğrenciye hemen bildirim gider. |
| 16 | öğrenci çözer | Sayılar sizin seçtiğiniz hızda, tek tek gelir. |
| 17 | öğrenci çözer | Ödev onar soruluk adımlarla çözülür. |
| 18 | öğrenci çözer | Son adım bitince ödev tamamlanır. |
| 19 | kim bitirdi | Öğrenci ödevi bitirince size bildirim gelir. |
| 20 | kim bitirdi | Kim bitirdi, kaç doğru yaptı, kim başlamadı: derse girmeden bilin. |
| 21 | ilerleme | Öğrencinin profilinde sağ üstteki istatistik düğmesine dokunun. |
| 22 | ilerleme | İlerleme sayfasında iki kart var: dersler ve ödev başarısı. |
| 23 | ilerleme | Kaç ders bitirdi, ne kadar çalıştı: hepsini görün. |
| 24 | ilerleme | Bu hafta kartında haftanın doğru oranını ve geçen haftadan farkını görün. |
| 25 | ilerleme | Grafikte konu ve dönem seçerek öğrencinin gelişimini izleyin. |
| 26 | ilerleme | Bir kuralda son 50 işlemin yüzde 90'ı doğruysa öğrenci o kuralda usta olur. |
| 27 | ilerleme | Ödev başarısında öğrencinin hangi kuralda ne kadar hata yaptığını görürsünüz. |
| 28 | sorular | Öğrencilerinizin soruları yalnızca size gelir. |
| 29 | sorular | Soruyu sahiplenin, öğrencinize kendiniz cevap verin. |
| 30 | kapanış | Sorobit. Kursunuz için sınıf ve ödev takibi, tek uygulamada. |

## Çekimden önce hazırlık

| | Ne | Neden |
|---|---|---|
| 1 | **Öğretmen hesabı** (Mehmet Öğretmen, kurs: Sennin School) telefonda açık | Sahnelerin çoğu öğretmen gözünden |
| 2 | **Öğrenci hesabı** emülatörde ya da ikinci telefonda açık | Bildirim ve ödev çözme sahneleri; tek telefonda hesap değiştirmek kayıtta kötü görünür |
| 3 | Gösterilecek sınıf: **24M X5U** (12 bot + öğrenci hesabı) | Liste dolu görünsün; botların adları ve avatarları gerçek gibi duruyor |
| 4 | Sınıfta 3 ödev var; botların yarısı bitirmiş, dörtte biri yarıda, kalanı başlamamış (**hazır**, `tools/kurs/bot_odev_ilerlemesi.js`, 24.10.2026) | Ödev kartlarındaki "6/13 bitirdi" çubuğu ve ayrıntıdaki liste dolu görünsün. Yeni ödev verirsen betiği yeniden çalıştır: önce `--geri-al --yaz`, sonra `--yaz` |
| 5 | Öğrenci hesabının **birkaç derste ilerlemesi** olsun | Sahne 7'deki ilerleme ekranı boş çıkmasın |
| 6 | Öğrenci hesabından öğretmene **1 soru** sorulmuş olsun | Sahne 8 |
| 7 | Telefonda Rahatsız Etme açık (uygulama bildirimleri hariç), saat ve pil düzgün | Kayıtta yabancı bildirim çıkmasın |
| 8 | Ekranda **gerçek bir çocuğun** adı, yüzü ya da kullanıcı adı görünmesin | Kurs sahibine gösterilen videoda bile çocuk verisi olmamalı; yalnızca botlar ve kendi test hesapların |

Kayıt dosya adları önerisi: `kurs1_sorun.mp4`, `kurs2_sinif_ac.mp4` … (öğrenci videosundaki gibi;
saniyeler sonra ham kayda göre bu dosyaya yazılır).

---

## Sahne 1 · Sorun (0:00–0:08) — grafik ya da kısa çekim

Telefon gerekmez. Düz arka plan ya da kâğıt ödev / WhatsApp grubu görüntüsü.

| Yazı | Seslendirme |
|---|---|
| Ödevi kim yaptı, kim yapmadı? | Ödevi veriyorsunuz… ama kim yaptı, kaç doğru yaptı, ancak derste öğreniyorsunuz. |
| **Sorobit ile ödev ve sınıf takibi** | Sorobit bunu değiştiriyor. |

## Sahne 2 · Sınıf açmak (0:08–0:25) — `kurs2_sinif_ac.mp4` · ÖĞRETMEN

**Telefonda:** Sorularım → **Sınıflarım** düğmesi → listede sınıf kartları görünsün (1 sn bekle) →
**+ Yeni sınıf** → ad yaz (ör. "Cumartesi 10:00") → Oluştur → çıkan kod mesajı.

| Yazı | Seslendirme |
|---|---|
| Her grubunuz için bir sınıf açın | Her grubunuz için uygulamada bir sınıf açıyorsunuz. |
| Sınıfa bir katılma kodu verilir | Sınıfın bir katılma kodu oluyor. |

## Sahne 3 · Öğrencileri eklemek (0:25–0:40) — `kurs3_ogrenci_ekle.mp4` · ÖĞRETMEN

**Telefonda:** Sınıflarım → **24M X5U** sınıfı → sağ üstte **ayar** ikonu → alt panelde kod,
**Kopyala / Paylaş** (paylaşa dokunup menüyü göster, sonra kapat) → paneli kapat → **Ekle** →
kullanıcı adı yazma penceresi (yazıp göndermeye gerek yok, iptal).

| Yazı | Seslendirme |
|---|---|
| Kodu velilerle paylaşın | Kodu veli grubunuza gönderin, öğrenci kodu girip sınıfa katılsın. |
| ya da kullanıcı adıyla davet edin | Ya da öğrenciyi kullanıcı adıyla kendiniz davet edin. |

## Sahne 4 · Ödev hazırlamak (0:40–1:05) — `kurs4_odev_hazirla.mp4` · ÖĞRETMEN

Videonun kalbi; acele etme, her dokunuştan sonra yarım saniye bekle.

**Telefonda:** 24M X5U → mor **Ödevler** kartı → ödev listesi (dolu kartlar, bitirme çubukları) →
**Yeni ödev** → sırayla:
1. İşlem: **Toplama**
2. Konu: **5'lik** ve **10'luk**
3. **Abaküslü**, basamak **2**, sayı adedi **5**, hız **1,5 sn**, soru **20** (− / + ile)
4. Aşağı kaydır → özet kartı: başlık ve örnek soru → **yenile** ikonuna 2 kez dokun (soru değişiyor)
5. **Ödevi gönder**

| Yazı | Seslendirme |
|---|---|
| İşlemi ve kuralı seçin | Toplama mı çıkarma mı, hangi kural: kuralsız, beşlik, onluk… |
| Abaküslü ya da zihinden | Abaküsle mi, zihinden mi çözülecek? |
| Basamak, sayı adedi, hız | Basamak sayısını, kaç sayı geleceğini ve hızını siz belirliyorsunuz. |
| Örnek soruyu görün | Göndermeden önce öğrencinin göreceği soruyu görüyorsunuz. |
| Tek dokunuşla gönderin | Ve tek dokunuşla bütün sınıfa gönderiyorsunuz. |

> Not: istersen 3. adımda sayı adedini en yükseğe çıkarıp çıkan **uyarıyı** da göster
> ("bu kurallarla … olur"). Kurs sahibi için güçlü bir ayrıntı: uygulama kurala uymayan soru üretmiyor.

## Sahne 5 · Öğrenci ödevi çözüyor (1:05–1:30) — `kurs5_ogrenci_cozuyor.mp4` · ÖĞRENCİ

**Öğrenci cihazında:** **Yeni ödev** bildirimi gelsin (sahne 4'te gönderince) → bildirime dokun →
Sınıfım → Ödevler ekranı → ödeve dokun → sayılar tek tek yanıp sönüyor → abaküste cevap →
**doğru** paneli alttan kayarak geliyor (ses açık) → birkaç soru → bir **yanlış** cevap da ver →
10 soru bitince blok sonucu.

| Yazı | Seslendirme |
|---|---|
| Öğrenciye hemen bildirim gider | Öğrenciye hemen bildirim gidiyor. |
| Sayılar sizin hızınızda gelir | Sayılar sizin seçtiğiniz hızda, tek tek geliyor. |
| 10'ar soruluk bloklar | Ödev onar soruluk bloklarla çözülüyor; çocuk sıkılmadan bitiriyor. |

## Sahne 6 · Kim bitirdi? (1:30–1:50) — `kurs6_kim_bitirdi.mp4` · ÖĞRETMEN

**Telefonda:** "**Ödev tamamlandı**" bildirimi (öğrenci bitirince gelir; "… bitirdi · 18/20 doğru ·
3/13 öğrenci bitirdi") → bildirime dokun → ödev ayrıntısı: üstte ödevin ayarları, altında öğrenci
listesi (avatarlar; "Bitti · 18/20 doğru", "Adım 1/2 · 8/10 doğru", "Başlamadı") → listeyi yavaşça kaydır.

| Yazı | Seslendirme |
|---|---|
| Biten her ödev size bildirilir | Öğrenci bitirdiğinde size bildirim geliyor. |
| Kim bitirdi, kaç doğru, kim başlamadı | Kim bitirdi, kaç doğru yaptı, kim hiç başlamadı; derse girmeden biliyorsunuz. |

## Sahne 7 · Öğrencinin ilerlemesi (1:50–2:02) — `kurs7_ilerleme.mp4` · ÖĞRETMEN

**Telefonda:** ödev ayrıntısında öğrenci hesabının adına dokun → profili → **ilerleme** düğmesi →
ilerleme ekranı (dersler, başarı oranları) → yavaşça kaydır.

| Yazı | Seslendirme |
|---|---|
| Her öğrencinin ders ilerlemesi | Öğrencinin uygulamadaki bütün derslerdeki ilerlemesini de görüyorsunuz. |

## Sahne 8 · Sorular size gelir (2:02–2:12) — `kurs8_sorular.mp4` · ÖĞRETMEN

**Telefonda:** Sorularım → havuz sekmesinde **Sınıfım** alt sekmesi → öğrencinin sorusu → soruyu aç.

| Yazı | Seslendirme |
|---|---|
| Öğrencinizin soruları yalnızca size | Öğrencilerinizin uygulamada sorduğu sorular başka öğretmene değil, size geliyor. |

## Sahne 9 · Kapanış (2:12–2:20) — grafik

| Yazı | Seslendirme |
|---|---|
| **Sorobit** | Sorobit: kursunuzun sınıf ve ödev takibi, tek uygulamada. |
| Sınıf ve ödev takibi kursunuz için | |

---

## Kısa sürüm (~45 sn)

| Süre | Sahne | Ne kalıyor |
|---|---|---|
| 0–5 | 1 | Yalnızca "Ödevi kim yaptı, kim yapmadı?" |
| 5–20 | 4 | Kural seçimi, örnek soru, Ödevi gönder (ayarların hızlı geçişi) |
| 20–30 | 5 | Bildirim + sayıların gelişi + doğru paneli |
| 30–40 | 6 | Bitirme bildirimi + öğrenci listesi |
| 40–45 | 9 | Kapanış |

## Notlar

- Kurs sahibi WhatsApp'tan "katılmak istiyorum" derse öğretmen hesabı
  `tools/kurs/kurs_ogretmeni_ata.js` ile kursa bağlanıyor (bağımsız öğretmen: `--bagimsiz`).
- Ödevi bitiren her bot için öğretmene "Ödev tamamlandı" bildirimi gitti (24.10.2026); sahne 6'yı
  çekmeden önce bildirim tepsisini temizle, yoksa eski bot bildirimleri görünür.

## Endonezce ve İngilizce montaj (20.11.2026)

`Videos\Sorobit_tanitim\kurs_id\Sorobit_panduan_guru_ID.mp4` (2:06) ve `kurs_en\Sorobit_teacher_guide_EN.mp4` (1:55).
Betikler `montaj\betikler\kurs_id_metin.js` / `kurs_en_metin.js` (kesimler ve gerekçeleri içinde). Türkçe v2'den farkı:
"Bu hafta" kartı satırı yok. Ek kayıtlarla: Ekle ile davet (yükleme ve en'deki ilk yanlış yazım kesildi), Gelişmiş'te
çarpma basamak rakamları, sarı uyarı, onar soruluk adımlar. Seslendirme ElevenLabs Sarah, Eleven v4, 28'er satır,
**ücretsiz plan anahtarıyla** (ticari kullanımdan önce lisans gerekiyor). Kişisel veri: bildirim çekmecesi bulanık;
en_davet_ogretmen'in ~100. sn'si (Türkçe USB bildirimi) kullanılmadı.

## Endonezce ve İngilizce çekim (20.11.2026)

Bu video (`kurs_metin.js`, "Sınıf açma, ödev verme ve öğrenci takibi") için ayrı çekim yok: "neden Sorobit?"
videosunun Endonezce/İngilizce ham kayıtları (`docs/KURS_SAHIBI_VIDEOSU.md` → "Endonezce çekim", "İngilizce çekim")
ve aşağıdaki ek kayıtlar kullanılıyor. Dosyalar `Videos\Sorobit_tanitim\`; `id_` / `en_` önekli. Öğretmen id'de
Bu Sari (sınıf Minggu 14:00, kod PGW SX8), en'de Mr. James (Sunday 2:00 PM, kod QQS L6H); öğrenci Ted (835398VV).

| Sahne | Endonezce | İngilizce |
|---|---|---|
| k2 sınıf aç | `id_sinif_ac_1` | `en_sinif_ac_1` (kod paneli yok, yalnızca kısa bildirim) |
| k3 kod / ayarlar düğmesi | `id_sinif_ekrani_1` | `en_sinif_ekrani_1` |
| k3 **Ekle ile davet** | `id_davet_ogretmen_1` (31,3 sn; Tambah murid → 835398VV → Kirim undangan → "Menunggu undangan: Ted"; son ~5 sn hesap değiştirme, KES) | `en_davet_ogretmen_1` (111,6 sn; Add student; ilk yanlış yazım KES; ~100. sn Türkçe USB bildirimi KES; "Pending invites: Ted") |
| k4 form, örnek soru, öğrenci seçme, gönder | `id_odev_formu_1` | `en_odev_formu_1` |
| k4 Gelişmiş (toplama) | `id_gelismis_1` | `en_gelismis_1` |
| k4 **Gelişmiş (çarpma basamak rakamları) + sarı uyarı** | `id_form_ek_1` (42 sn: Banyak angka 9 → sarı uyarı; Perkalian → Lanjutan "Angka apa saja yang muncul di setiap digit?") | `en_form_ek_1` (41,7 sn: How many numbers 9 → uyarı; Multiplication → "Which digits should appear in each place?") |
| k5 bildirim, sayılar, tamamlanma | `id_ogrenci_cozuyor_1` | `en_ogrenci_cozuyor_1` |
| k5 **onar soruluk adımlar** | `id_adimlar_1` ("Langkah selesai! 8/10 benar") | `en_adimlar2_1` ("Step complete! 9/10 correct") |
| k6 kim bitirdi | `id_takip_1` | `en_takip_1` |
| k7 ilerleme, ödev başarısı | `id_takip_1`, `id_veli_1` | `en_takip_1`, `en_veli_1` |

Veli panelindeki ders satırlarında Türkçe "Bitti …" kalıntısı var (bkz. KURS_SAHIBI_VIDEOSU.md); o kısmı atla.


## v3: sessiz bekleyişler kısaltıldı (26.11.2026)

Kullanıcı: konuşma bittikten sonra ekran 1–2 sn sessiz kalıyordu. Sebep: yazının kayıt parçaları seslendirmeden
uzundu. `betikler/sessiz_kes.js` (META `sessizKes: true`, ara dosyalar `ara_v3`): yazı sese sığmıyorsa kayıttaki
**durgun aralıklar** (yükleniyor, dokunmadan önce bekleme; `freezedetect`, fps=30 sonrası zaman) kısaltılır, her
birinden 0,3 sn, yazının son durgun aralığından (dokunuşun sonucu) en az 1 sn kalır; yetmezse parçalar en fazla
1,25 kat hızlanır (parça hızı ≤ 2). Donmuş kare eklenmez; `bl` bulanıklıkları ve KES aralıkları aynen; sesler ve
yazılar değişmedi. Dikte bölümleri (`kesme: 0`) sayı aralarından kesilmez: "Başla"dan önceki bekleme atlanıp tek tip
hızla (1,15–1,2) kısaltıldı. Ölçüm: `node sessizlik_olc.js <ad>`. Eski motorla çıkan videolar değişmez.
- Endonezce öğretmen rehberi: 12 yer / ~31 sn → 0. `kurs_id\Sorobit_panduan_guru_ID_v3.mp4` 1:42 (2:06).
- İngilizce öğretmen rehberi: 12 yer / ~28 sn → 1 yer eşikte (~0,8 sn). `kurs_en\Sorobit_teacher_guide_EN_v3.mp4` 1:32 (1:55).
