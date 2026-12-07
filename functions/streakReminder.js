/**
 * Akşam seri hatırlatmasının KARAR mantığı.
 *
 * Firestore'a ve FCM'e dokunan tarama index.js'te (`sendStreakReminders`); burada yalnızca
 * "bu kullanıcıya bugün hatırlatma gider mi, giderse ne yazar" sorusu var.
 *
 * Ayrı modül olmasının sebebi test: kararın tamamı yan etkisiz olduğu için emülatör
 * kurmadan, saniyeler içinde çalıştırılabiliyor (bkz. scripts/test-streak-reminder.js).
 */

const { arCount } = require('./arabic');

/** Arapça dakika ve gün: tamlamada (تدريب 5 دقائق, من 3 أيام) ve yalın ("هدف صغير: دقيقتان"). */
const AR_MINUTES = { one: 'دقيقة واحدة', two: 'دقيقتين', few: '%d دقائق', many: '%d دقيقة', other: '%d دقيقة' };
const AR_MINUTES_NOM = { ...AR_MINUTES, two: 'دقيقتان' };
const AR_DAYS = { one: 'يوم واحد', two: 'يومين', few: '%d أيام', many: '%d يومًا', other: '%d يوم' };

/**
 * Kullanıcının yerel saatiyle hatırlatmanın gönderileceği saat — kullanıcı kendi saatini
 * seçmediyse. Seçim kayıtta ve seri ekranında yapılıyor (`reminderLocalHour`).
 */
const STREAK_REMINDER_LOCAL_HOUR = 19;

/**
 * İstemcinin gönderdiği hatırlatma saati; tam saat 0–23 değilse null.
 *
 * Tarama saatte bir çalıştığı için dakika kabul edilmiyor. Hangi saatlerin SUNULACAĞI
 * istemcinin işi (çocuklara okul saati ve gece önerilmiyor); burada yalnızca geçerlilik.
 */
function normalizeReminderHour(raw) {
  // null/boş Number()'da 0'a dönüyor; "seçim yok" gece yarısı sanılmasın.
  if (raw === null || raw === undefined || raw === '') return null;
  const hour = Number(raw);
  return Number.isInteger(hour) && hour >= 0 && hour <= 23 ? hour : null;
}

/** Kaç gündür görülmeyene hatırlatma gönderilmesin. */
const STREAK_REMINDER_MAX_IDLE_DAYS = 7;

/** Kullanıcının yerel takvim günü (`yyyy-MM-dd`), saat dilimi farkından. */
function localDayId(nowMs, utcOffsetMinutes) {
  return new Date(nowMs + utcOffsetMinutes * 60000).toISOString().slice(0, 10);
}

/**
 * Kullanıcının yerel saatiyle [localHour]'a (verilmezse [STREAK_REMINDER_LOCAL_HOUR]) denk
 * gelen UTC saati.
 *
 * Saatlik tarama "şu anda yerel saati hatırlatma saati olanlar" sorgusunu bu alan üzerinden,
 * indeksli tek bir eşitlikle yapıyor — tüm kullanıcıları taramak yerine.
 */
function reminderHourUtc(utcOffsetMinutes, localHour = STREAK_REMINDER_LOCAL_HOUR) {
  const localMinutes = localHour * 60;
  const utcMinutes = (((localMinutes - utcOffsetMinutes) % 1440) + 1440) % 1440;
  // Tarama saat başında çalışıyor. Offset'in dakika kısmı varsa (Hindistan +5:30, Nepal +5:45)
  // seçilen saatin tam karşılığı bir saat dilimine denk gelmiyor; aşağı yuvarlamak
  // bildirimi seçilen saatten ÖNCE (yerel 18:30) gönderirdi. Yukarı yuvarlıyoruz: en erken
  // seçilen saatte, en geç 59 dk sonra gider. Tam saat offset'lerde sonuç değişmiyor.
  return Math.ceil(utcMinutes / 60) % 24;
}

/** Metin varyantı sayısı (v1..v5). */
const TEXT_VARIANT_COUNT = 5;

/** Basit, deterministik dizgi özeti (uid'ye göre sabit kayma için). */
function stringHash(text) {
  let h = 0;
  for (let i = 0; i < text.length; i++) h = (Math.imul(h, 31) + text.charCodeAt(i)) >>> 0;
  return h;
}

/**
 * O gün ve o kullanıcı için varyant sırası (0..TEXT_VARIANT_COUNT-1).
 *
 * uid'ye göre sabit bir başlangıç + gün numarası: aynı kullanıcıya art arda iki gün aynı
 * varyant gitmiyor (ardışık günlerde sıra 1 artıyor), kullanıcılar da birbirinden bağımsız
 * dağılıyor. `salt` birinci ve ikinci hatırlatmanın aynı gün aynı sırayı almasın diye.
 */
function pickVariant(uid, today, salt = 0) {
  const dayNo = dayNumber(today);
  if (dayNo === null) return 0;
  return (stringHash(String(uid || '')) + dayNo + salt) % TEXT_VARIANT_COUNT;
}

/** `yyyy-MM-dd` → epoch gün sayısı; geçersizse null. */
function dayNumber(dayId) {
  if (typeof dayId !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(dayId)) return null;
  const ms = Date.parse(`${dayId}T00:00:00Z`);
  return Number.isFinite(ms) ? Math.floor(ms / 86400000) : null;
}

/**
 * Serinin BUGÜN gerçekte ne durumda olduğu: `{ current, freezes }`.
 *
 * Sunucu kırılmayı yazmıyor — `current` yeni bir gün bildirilene kadar eski değerinde
 * duruyor (bkz. index.js → settleStreakFreeze). İstemci ise kırılmayı okurken hesaplıyor
 * ve 0 gösteriyor (StreakRepository.refresh). Bu yüzden saklanan `current`'ı olduğu gibi
 * kullanmak, ekranda serisi 0 olan çocuğa "1 günlük serin devam etsin" yazdırıyordu.
 *
 * Kurallar istemciyle ve settleStreakFreeze ile aynı:
 *   • lastDay bugün ya da dün → seri canlı.
 *   • lastDay evvelsi gün ve dondurma var (kaçan günden önce alınmamış değil) → dün
 *     dondurmayla kapanacak; seri canlı ama dondurma artık harcanmış sayılır.
 *   • aksi halde seri kırık → 0.
 */
function liveStreak(state, today) {
  const current = Math.max(0, Math.trunc(Number(state.current) || 0));
  const freezes = Math.max(0, Math.trunc(Number(state.freezes) || 0));
  const todayNo = dayNumber(today);
  const lastNo = dayNumber(state.lastDay);
  if (current <= 0 || todayNo === null || lastNo === null) return { current: 0, freezes };

  const gap = todayNo - lastNo;
  if (gap <= 1) return { current, freezes };
  if (gap === 2 && freezes > 0) {
    // Dondurma, satın alındığı günden öncesini kurtarmaz (settleStreakFreeze ile aynı şart).
    const boughtNo = dayNumber(state.freezeDay);
    if (boughtNo === null || lastNo + 1 >= boughtNo) return { current, freezes: freezes - 1 };
  }
  return { current: 0, freezes };
}

/**
 * Bildirim metni.
 *
 * Ton davet, korku değil: "SERİN BİTMEK ÜZERE!" değil "bugün beş dakikan var mı". Kullanıcı
 * kitlesi çocuk; kaygı bu yaşta motivasyondan çok bırakma üretiyor. Maskot Sobi konuşuyormuş
 * gibi sıcak ve kısa yazılıyor.
 *
 * Dönüşümlü varyantlar: aynı metin her akşam gelince çocuk bildirimi okumayı bırakıyor.
 * `variantIndex` (0..4, bkz. [pickVariant]) hangisinin seçileceğini söylüyor; verilmezse ilk
 * varyant (eski metin). Seri sürüyor ve dondurma yokken 5 varyant var; dondurmalı ve serisiz
 * durumlarda 3 — sıra listenin uzunluğuna göre sarılıyor. Dönen `variant` ("v1".."v5")
 * ölçüm içindir.
 */
function streakReminderText(current, goalMinutes, freezes = 0, lang = 'tr', variantIndex = 0) {
  const dk = goalMinutes > 0 ? goalMinutes : 5;
  const kind = current > 0 ? (freezes > 0 ? 'freeze' : 'streak') : 'fresh';
  const list = (REMINDER_VARIANTS[lang] || REMINDER_VARIANTS.tr)[kind];
  const idx = ((Math.trunc(variantIndex) || 0) % list.length + list.length) % list.length;
  const text = list[idx](dk, current);
  return { title: text[0], body: text[1], variant: `v${idx + 1}` };
}

/**
 * Seri hatırlatması varyantları: dil → durum → [(dk, seri) => [başlık, gövde]].
 *
 *   streak — seri sürüyor, dondurma yok (5)
 *   freeze — seri sürüyor, dondurma var (3)
 *   fresh  — seri yok, yeni başlatma (3)
 *
 * Arapçada emir kipi cinsiyetli; ad cümlesi ("تدريب X اليوم ...") ve birinci çoğul
 * ("لنبدأ") kullanılıyor.
 */
const REMINDER_VARIANTS = {
  tr: {
    streak: [
      (dk, n) => ['Serin seni bekliyor 🔥', `Bugün ${dk} dakika çalış, ${n} günlük serin devam etsin.`],
      (dk, n) => ['Sobi seni bekliyor!', `${n} günlük serini birlikte sürdürelim. Sadece ${dk} dakika!`],
      (dk, n) => ['Merhaba, ben Sobi!', `Bugün ${dk} dakikalık bir antrenman yapalım mı? ${n + 1}. gün seni bekliyor.`],
      (dk, n) => [`${n} gün oldu, devam! 🔥`, `Sobi ile ${dk} dakika çalışıp serini büyütelim.`],
      (dk, n) => ['Küçük bir mola mı? 😊', `Sobi ${dk} dakikalık bir antrenman hazırladı. ${n} günlük serin bozulmasın!`],
    ],
    // Dondurması olan kullanıcının serisi bugün kırılmıyor, ama dondurma 1000 altın ve
    // yarın harcanacak. Bilgi aynı, ton davet: "harcanacak" demek yerine "sakla".
    freeze: [
      () => ['Serin seni bekliyor 🔥', null],
      (dk) => ['Sobi hazır!', `Bugün ${dk} dakika çalışalım, dondurman yarın için kalsın.`],
      (dk) => ['Dondurmanı saklayalım mı?', `${dk} dakikalık bir antrenman yeter, Sobi seni bekliyor!`],
    ],
    fresh: [
      () => ['Bugün başlamaya ne dersin?', null],
      (dk) => ['Sobi yeni bir seri başlatmak istiyor!', `Sadece ${dk} dakika, hadi başlayalım.`],
      (dk) => ['Hadi bir deneyelim mi? ✨', `${dk} dakikalık bir antrenmanla yeni serini başlat.`],
    ],
  },
  en: {
    streak: [
      (dk, n) => ['Your streak is waiting 🔥', `Practice ${dk} minutes today to keep your ${n}-day streak going.`],
      (dk, n) => ['Sobi is waiting for you!', `Let's keep your ${n}-day streak going together. Just ${dk} minutes!`],
      (dk, n) => ["Hi, it's Sobi!", `Shall we practice for ${dk} minutes today? Day ${n + 1} is waiting for you.`],
      (dk, n) => [`${n} days and counting! 🔥`, `Let's practice ${dk} minutes with Sobi and grow your streak.`],
      (dk, n) => ['A little break? 😊', `Sobi has a ${dk}-minute workout ready. Keep your ${n}-day streak safe!`],
    ],
    freeze: [
      () => ['Your streak is waiting 🔥', null],
      (dk) => ['Sobi is ready!', `Let's practice ${dk} minutes today and keep your streak freeze for tomorrow.`],
      (dk) => ['Save your streak freeze?', `A ${dk}-minute workout is all it takes. Sobi is waiting!`],
    ],
    fresh: [
      () => ['How about starting today?', null],
      (dk) => ['Sobi wants to start a new streak!', `Just ${dk} minutes, let's go.`],
      (dk) => ['Shall we give it a try? ✨', `Start a new streak with a ${dk}-minute workout.`],
    ],
  },
  id: {
    streak: [
      (dk, n) => ['Streak-mu menunggumu 🔥', `Berlatihlah ${dk} menit hari ini agar streak ${n} harimu terus berlanjut.`],
      (dk, n) => ['Sobi menunggumu!', `Yuk lanjutkan streak ${n} harimu bersama. Cuma ${dk} menit!`],
      (dk, n) => ['Halo, aku Sobi!', `Latihan ${dk} menit hari ini, yuk? Hari ke-${n + 1} menunggumu.`],
      (dk, n) => [`Sudah ${n} hari, lanjut! 🔥`, `Yuk berlatih ${dk} menit bersama Sobi dan perpanjang streak-mu.`],
      (dk, n) => ['Istirahat sebentar? 😊', `Sobi menyiapkan latihan ${dk} menit. Jangan sampai streak ${n} harimu putus!`],
    ],
    freeze: [
      () => ['Streak-mu menunggumu 🔥', null],
      (dk) => ['Sobi sudah siap!', `Yuk berlatih ${dk} menit hari ini, biar pembeku streak-mu tersimpan untuk besok.`],
      (dk) => ['Simpan pembeku streak-mu?', `Latihan ${dk} menit saja sudah cukup. Sobi menunggumu!`],
    ],
    fresh: [
      () => ['Bagaimana kalau mulai hari ini?', null],
      (dk) => ['Sobi ingin memulai streak baru!', `Cuma ${dk} menit, yuk mulai.`],
      (dk) => ['Coba, yuk? ✨', `Mulai streak baru dengan latihan ${dk} menit.`],
    ],
  },
  ar: {
    streak: [
      (dk, n) => ['سلسلتك بانتظارك 🔥', `تدريب ${arCount(dk, AR_MINUTES)} اليوم يُبقي سلسلتك من ${arCount(n, AR_DAYS)} مستمرة.`],
      (dk, n) => ['سوبي بانتظارك!', `لنُكمل سلسلتنا من ${arCount(n, AR_DAYS)} معًا. ${arCount(dk, AR_MINUTES_NOM)} فقط!`],
      (dk, n) => ['مرحبًا، أنا سوبي!', `هل نتدرّب ${arCount(dk, AR_MINUTES)} اليوم؟ اليوم ${n + 1} بانتظارك.`],
      (dk, n) => [`مرّت ${arCount(n, AR_DAYS)}، لنُكمل! 🔥`, `لنتدرّب ${arCount(dk, AR_MINUTES)} مع سوبي ونُطيل سلسلتنا.`],
      (dk, n) => ['استراحة صغيرة؟ 😊', `جهّز سوبي تدريبًا مدته ${arCount(dk, AR_MINUTES)}. لا نترك سلسلة ${arCount(n, AR_DAYS)} تنقطع!`],
    ],
    freeze: [
      () => ['سلسلتك بانتظارك 🔥', null],
      (dk) => ['سوبي جاهز!', `لنتدرّب ${arCount(dk, AR_MINUTES)} اليوم ونحفظ تجميد السلسلة لغدٍ.`],
      (dk) => ['هل نحفظ تجميد السلسلة؟', `يكفي تدريب ${arCount(dk, AR_MINUTES)}. سوبي بانتظارك!`],
    ],
    fresh: [
      () => ['ما رأيك أن نبدأ اليوم؟', null],
      (dk) => ['سوبي يريد بدء سلسلة جديدة!', `${arCount(dk, AR_MINUTES_NOM)} فقط، لنبدأ.`],
      (dk) => ['هل نجرّب؟ ✨', `لنبدأ سلسلة جديدة بتدريب مدته ${arCount(dk, AR_MINUTES)}.`],
    ],
  },
};

// İlk varyantlar eski sabit metindi; gövdesi dk'ya göre olduğundan burada tamamlanıyor.
const FIRST_BODIES = {
  tr: { freeze: (dk) => `Bugün ${dk} dakika çalış, dondurmanı yarına sakla.`, fresh: (dk) => `${dk} dakikalık küçük bir hedefle yeni serini başlat.` },
  en: { freeze: (dk) => `Practice ${dk} minutes today and save your streak freeze for later.`, fresh: (dk) => `Start a new streak with a small ${dk}-minute goal.` },
  id: { freeze: (dk) => `Berlatihlah ${dk} menit hari ini dan simpan pembeku streak-mu untuk nanti.`, fresh: (dk) => `Mulai streak baru dengan target kecil ${dk} menit.` },
  ar: { freeze: (dk) => `تدريب ${arCount(dk, AR_MINUTES)} اليوم يُبقي تجميد السلسلة محفوظًا لوقت لاحق.`, fresh: (dk) => `لنبدأ سلسلة جديدة بهدف صغير: ${arCount(dk, AR_MINUTES_NOM)}.` },
};
for (const lang of Object.keys(FIRST_BODIES)) {
  for (const kind of ['freeze', 'fresh']) {
    const first = REMINDER_VARIANTS[lang][kind][0];
    const title = first(0, 0)[0];
    REMINDER_VARIANTS[lang][kind][0] = (dk) => [title, FIRST_BODIES[lang][kind](dk)];
  }
}

// ─── KIRILMA ÖNCESİ İKİNCİ ŞANS ─────────────────────────────────────────────
//
// NEDEN
//   Akşam hatırlatması günde bir kez gidiyor ve kullanıcının seçtiği saatte (varsayılan
//   19:00). O saatte telefona bakmayan kullanıcı için gün kapanıyor ve seri kırılıyor —
//   kırılmanın ardından geri dönüş oranı düşük, yani önlemek onarmaktan hem ucuz hem etkili.
//
// KİME
//   Yalnızca KAYBEDECEK ŞEYİ OLANA: serisi [SECOND_CHANCE_MIN_STREAK] günü geçmiş,
//   dondurması olmayan, ilk hatırlatmayı bugün almış ve hedefi hâlâ tutturmamış kullanıcı.
//   Bu dört şart olmadan ikinci bildirim, günde iki hatırlatma demek olurdu; 7–10 yaş
//   kitlede bu rahatsızlık üretir ve bildirimlerin tamamen kapatılmasıyla sonuçlanır.

/** İkinci hatırlatmanın yerel saati. Sessiz saatlerin (21:00) bir saat öncesi. */
const SECOND_CHANCE_LOCAL_HOUR = 20;

/** Bu seriden kısa seriler için ikinci hatırlatma gönderilmiyor. */
const SECOND_CHANCE_MIN_STREAK = 3;

/**
 * İkinci hatırlatmanın metni.
 *
 * Birinci hatırlatmadan farklı olmak zorunda: aynı metni ikinci kez göndermek kullanıcıya
 * bir şey söylemiyor, yalnızca tekrar ediyor. Burada kaybın ne olduğu ve çıkışın ne kadar
 * kolay olduğu birlikte söyleniyor. Birincide olduğu gibi 5 dönüşümlü varyant var
 * (`variantIndex`, bkz. [pickVariant]); dönen `variant` ölçüm içindir.
 */
function secondChanceText(current, goalMinutes, lang = 'tr', variantIndex = 0) {
  const dk = goalMinutes > 0 ? goalMinutes : 5;
  const list = SECOND_CHANCE_VARIANTS[lang] || SECOND_CHANCE_VARIANTS.tr;
  const idx = ((Math.trunc(variantIndex) || 0) % list.length + list.length) % list.length;
  const text = list[idx](dk, current);
  return { title: text[0], body: text[1], variant: `v${idx + 1}` };
}

const SECOND_CHANCE_VARIANTS = {
  tr: [
    (dk, n) => [`${n} günlük serin bugün kırılabilir`, `${dk} dakikan var mı? Günü kapatmak için yeter.`],
    (dk, n) => ['Sobi senden yardım istiyor!', `${n} günlük serin için ${dk} dakika yeter. Hadi!`],
    (dk, n) => ['Gün bitmeden küçük bir antrenman?', `${dk} dakikada ${n} günlük serini koruyabilirsin.`],
    () => ['Bugünü birlikte tamamlayalım', null],
    (dk, n) => ['Son bir hamle! 💪', `${dk} dakika çalış, ${n} günlük serin kırılmasın.`],
  ],
  en: [
    (dk, n) => [`Your ${n}-day streak could break today`, `Got ${dk} minutes? That's enough to finish the day.`],
    (dk, n) => ['Sobi needs your help!', `${dk} minutes is all it takes to save your ${n}-day streak. Let's go!`],
    (dk, n) => ['A quick workout before the day ends?', `In ${dk} minutes you can keep your ${n}-day streak safe.`],
    () => ["Let's finish today together", null],
    (dk, n) => ['One last move! 💪', `Practice ${dk} minutes so your ${n}-day streak doesn't break.`],
  ],
  id: [
    (dk, n) => [`Streak ${n} harimu bisa putus hari ini`, `Punya ${dk} menit? Itu cukup untuk menyelesaikan hari ini.`],
    (dk, n) => ['Sobi butuh bantuanmu!', `${dk} menit saja cukup untuk menyelamatkan streak ${n} harimu. Yuk!`],
    (dk, n) => ['Latihan singkat sebelum hari berakhir?', `Dalam ${dk} menit, streak ${n} harimu tetap aman.`],
    () => ['Yuk selesaikan hari ini bersama', null],
    (dk, n) => ['Satu langkah terakhir! 💪', `Berlatihlah ${dk} menit supaya streak ${n} harimu tidak putus.`],
  ],
  ar: [
    (dk, n) => [`قد تنقطع سلسلتك من ${arCount(n, AR_DAYS)} اليوم`, `يكفي تدريب ${arCount(dk, AR_MINUTES)} لإتمام اليوم. هل لديك وقت؟`],
    (dk, n) => ['سوبي يحتاج مساعدتك!', `${arCount(dk, AR_MINUTES_NOM)} تكفي لإنقاذ سلسلتك من ${arCount(n, AR_DAYS)}. هيا!`],
    (dk, n) => ['تدريب سريع قبل انتهاء اليوم؟', `في ${arCount(dk, AR_MINUTES)} تبقى سلسلتك من ${arCount(n, AR_DAYS)} بأمان.`],
    () => ['لنُكمل اليوم معًا', null],
    (dk, n) => ['خطوة أخيرة! 💪', `تدريب ${arCount(dk, AR_MINUTES)} يمنع انقطاع سلسلتك من ${arCount(n, AR_DAYS)}.`],
  ],
};
// Dördüncü varyantın gövdesi seriyi ve süreyi birlikte kullanıyor.
{
  const bodies = {
    tr: (dk, n) => `Sobi ${dk} dakika bekliyor, ${n} günlük serin için.`,
    en: (dk, n) => `Sobi is waiting for ${dk} minutes, for your ${n}-day streak.`,
    id: (dk, n) => `Sobi menunggu ${dk} menit, demi streak ${n} harimu.`,
    ar: (dk, n) => `سوبي ينتظر ${arCount(dk, AR_MINUTES)} من أجل سلسلتك من ${arCount(n, AR_DAYS)}.`,
  };
  for (const lang of Object.keys(bodies)) {
    const title = SECOND_CHANCE_VARIANTS[lang][3](0, 0)[0];
    SECOND_CHANCE_VARIANTS[lang][3] = (dk, n) => [title, bodies[lang](dk, n)];
  }
}

/**
 * Bu kullanıcıya ikinci hatırlatma gönderilmeli mi.
 *
 * Saat kontrolü BURADA YOK: tarama kullanıcıları `secondReminderHourUtc` alanına göre
 * seçiyor (bkz. index.js → reminderPatch), yani buraya gelen kullanıcının yerel saati
 * zaten [SECOND_CHANCE_LOCAL_HOUR].
 *
 * Gönderilmeyen durumlar:
 *   • `goal_done`     — bugün hedefini tutturmuş.
 *   • `already_sent`  — bugün ikinci hatırlatma gönderilmiş.
 *   • `short_streak`  — kaybedecek şeyi yok; kısa seri için ikinci bildirim rahatsızlık.
 *   • `has_freeze`    — dondurması var, seri bugün kırılmıyor. Birinci hatırlatma bunu
 *                       zaten söylüyor (bkz. streakReminderText).
 *   • `no_first`      — birinci hatırlatma bugün gitmediyse ikincisi de gitmesin; aksi
 *                       halde tercihi kapalı ya da hedefi tutturmuş kullanıcıya ulaşırdı.
 *   • `idle`          — bir haftadır uygulamayı açmamış.
 */
function secondChanceDecision(state, nowMs) {
  const offset = Number(state.utcOffsetMinutes);
  if (!Number.isFinite(offset)) return { send: false, reason: 'no_offset' };

  const today = localDayId(nowMs, offset);
  if (state.lastDay === today) return { send: false, reason: 'goal_done' };
  if (state.secondReminderSentDay === today) return { send: false, reason: 'already_sent' };
  // Kırılmış seri "bugün kırılabilir" diye hatırlatılmasın (bkz. liveStreak).
  const live = liveStreak(state, today);
  if (!(live.current >= SECOND_CHANCE_MIN_STREAK)) return { send: false, reason: 'short_streak' };
  if (live.freezes > 0) return { send: false, reason: 'has_freeze' };
  if (state.reminderSentDay !== today) return { send: false, reason: 'no_first' };

  if (state.lastSeenMs) {
    const idleDays = (nowMs - state.lastSeenMs) / 86400000;
    if (idleDays > STREAK_REMINDER_MAX_IDLE_DAYS) return { send: false, reason: 'idle' };
  }

  // Dil ne olursa olsun aynı sıra seçiliyor; ölçümdeki varyant kimliği tek.
  const v = pickVariant(state.uid, today, 2);
  const text = secondChanceText(live.current, state.goalMinutes, 'tr', v);
  return {
    send: true,
    today,
    variant: text.variant,
    text,
    textEn: secondChanceText(live.current, state.goalMinutes, 'en', v),
    textId: secondChanceText(live.current, state.goalMinutes, 'id', v),
    textAr: secondChanceText(live.current, state.goalMinutes, 'ar', v),
  };
}

/**
 * Bu kullanıcıya hatırlatma gönderilmeli mi; gönderilecekse metniyle birlikte döner.
 *
 * Gönderilmeyen üç durum ve gerekçeleri:
 *   • `goal_done`     — bugün hedefini zaten tutturmuş, hatırlatmanın konusu kalmamış.
 *   • `already_sent`  — bugün gönderilmiş; günde bir bildirim.
 *   • `idle`          — bir haftadır uygulamayı açmamış. Giden kullanıcıyı dürtmek geri
 *                       getirmiyor, uygulamayı kaldırtıyor.
 */
function streakReminderDecision(state, nowMs) {
  const offset = Number(state.utcOffsetMinutes);
  if (!Number.isFinite(offset)) return { send: false, reason: 'no_offset' };

  const today = localDayId(nowMs, offset);
  if (state.lastDay === today) return { send: false, reason: 'goal_done' };
  if (state.reminderSentDay === today) return { send: false, reason: 'already_sent' };

  // lastSeenAt hiç yoksa gönderiliyor: alan sonradan eklendi, eksikliği "gitmiş kullanıcı"
  // anlamına gelmiyor.
  if (state.lastSeenMs) {
    const idleDays = (nowMs - state.lastSeenMs) / 86400000;
    if (idleDays > STREAK_REMINDER_MAX_IDLE_DAYS) return { send: false, reason: 'idle' };
  }

  // Saklanan `current` kırılmış seride bayat kalıyor; metin ekranda görünen seriyle
  // aynı sayıyı söylemeli (bkz. liveStreak).
  const live = liveStreak(state, today);
  const v = pickVariant(state.uid, today, 0);
  const text = streakReminderText(live.current, state.goalMinutes, live.freezes, 'tr', v);
  return {
    send: true,
    today,
    variant: text.variant,
    text,
    textEn: streakReminderText(live.current, state.goalMinutes, live.freezes, 'en', v),
    textId: streakReminderText(live.current, state.goalMinutes, live.freezes, 'id', v),
    textAr: streakReminderText(live.current, state.goalMinutes, live.freezes, 'ar', v),
  };
}

module.exports = {
  STREAK_REMINDER_LOCAL_HOUR,
  STREAK_REMINDER_MAX_IDLE_DAYS,
  SECOND_CHANCE_LOCAL_HOUR,
  SECOND_CHANCE_MIN_STREAK,
  normalizeReminderHour,
  localDayId,
  liveStreak,
  reminderHourUtc,
  pickVariant,
  TEXT_VARIANT_COUNT,
  streakReminderText,
  streakReminderDecision,
  secondChanceText,
  secondChanceDecision,
};
