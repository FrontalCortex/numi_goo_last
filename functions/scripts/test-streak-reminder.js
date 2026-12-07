/**
 * Akşam hatırlatmasının karar mantığı testi.
 *
 * Emülatör gerektirmiyor: kararın tamamı yan etkisiz (bkz. ../streakReminder.js).
 *
 * ÇALIŞTIRMA
 *   node functions/scripts/test-streak-reminder.js
 */
const {
  SECOND_CHANCE_LOCAL_HOUR,
  SECOND_CHANCE_MIN_STREAK,
  localDayId,
  normalizeReminderHour,
  reminderHourUtc,
  pickVariant,
  TEXT_VARIANT_COUNT,
  streakReminderDecision: rawFirstDecision,
  streakReminderText,
  secondChanceText,
  secondChanceDecision: rawSecondDecision,
} = require('../streakReminder');

let pass = 0;
let fail = 0;
function check(name, actual, expected) {
  const ok = actual === expected;
  if (ok) pass++;
  else fail++;
  console.log(`${ok ? 'OK  ' : 'HATA'} ${name}${ok ? '' : ` (beklenen ${expected}, gelen ${actual})`}`);
}

console.log('=== HATIRLATMA SAATİ (yerel 19:00 → UTC) ===');
for (const [name, offset, expected] of [
  ['Türkiye +3', 180, 16],
  ['UTC', 0, 19],
  ['Kaliforniya -7', -420, 2],
  ['Japonya +9', 540, 10],
  ['Hindistan +5:30 (yarım saat → bir sonraki saat)', 330, 14],
  ['Nepal +5:45', 345, 14],
  ['Newfoundland -3:30', -210, 23],
  ['Yeni Zelanda +13', 780, 6],
]) {
  check(name, reminderHourUtc(offset), expected);
}

console.log('\n=== SEÇİLEN SAAT (kayıttaki hatırlatma sorusu) ===');
for (const [name, offset, localHour, expected] of [
  ['Türkiye, 16:00', 180, 16, 13],
  ['Türkiye, 20:00', 180, 20, 17],
  ['Türkiye, 01:00 (gün geri sarıyor)', 180, 1, 22],
  ['UTC, 18:00', 0, 18, 18],
  ['Hindistan +5:30, 16:00', 330, 16, 11],
  ['Hindistan +5:30, 20:00 (ikinci şans)', 330, 20, 15],
  ['Hindistan +5:30, 00:00 (gün geri sarıyor)', 330, 0, 19],
]) {
  check(name, reminderHourUtc(offset, localHour), expected);
}
check('saat verilmezse 19:00', reminderHourUtc(180), reminderHourUtc(180, 19));

console.log('\n=== SAAT DOĞRULAMA ===');
for (const [name, raw, expected] of [
  ['16', 16, 16],
  ['0 (gece yarısı geçerli)', 0, 0],
  ['23', 23, 23],
  ['24 geçersiz', 24, null],
  ['-1 geçersiz', -1, null],
  ['18.5 (dakika yok)', 18.5, null],
  ['metin "20" kabul', '20', 20],
  ['null → seçim yok', null, null],
  ['undefined → seçim yok', undefined, null],
  ['boş metin → seçim yok', '', null],
]) {
  check(name, normalizeReminderHour(raw), expected);
}

console.log('\n=== KİME GÖNDERİLİR ===');
const OFFSET = 180; // Türkiye
const NOW = Date.parse('2026-09-23T16:00:00Z'); // yerel 19:00
const TODAY = localDayId(NOW, OFFSET);

// Varyant seçimi uid'ye ve güne bağlı; eski testler ilk varyantı (v1, eski metin) bekliyor.
// Birinci (salt 0) ve ikinci (salt 2) hatırlatma için v1 veren uid sabitleniyor.
const pinUid = (salt) => {
  for (let i = 0; i < 1000; i++) {
    const uid = 'u' + i;
    if (pickVariant(uid, TODAY, salt) === 0) return uid;
  }
  throw new Error('uid bulunamadı');
};
const PINNED_FIRST = pinUid(0);
const PINNED_SECOND = pinUid(2);
const streakReminderDecision = (state, now) => rawFirstDecision({ uid: PINNED_FIRST, ...state }, now);
const secondChanceDecision = (state, now) => rawSecondDecision({ uid: PINNED_SECOND, ...state }, now);
const daysAgo = (n) => NOW - n * 86400000;

const CASES = [
  ['Dün çalışmış, bugün henüz yok', { utcOffsetMinutes: OFFSET, lastDay: '2026-09-22', current: 4, goalMinutes: 5, lastSeenMs: daysAgo(1) }, true],
  ['Bugün hedefini tutturmuş', { utcOffsetMinutes: OFFSET, lastDay: TODAY, current: 5, goalMinutes: 5, lastSeenMs: daysAgo(0) }, false],
  ['Bugün zaten hatırlatılmış', { utcOffsetMinutes: OFFSET, lastDay: '2026-09-22', reminderSentDay: TODAY, current: 4, goalMinutes: 5, lastSeenMs: daysAgo(1) }, false],
  ['3 gündür yok — hâlâ hatırlatılır', { utcOffsetMinutes: OFFSET, lastDay: '2026-09-20', current: 0, goalMinutes: 5, lastSeenMs: daysAgo(3) }, true],
  ['10 gündür yok — dürtülmez', { utcOffsetMinutes: OFFSET, lastDay: '2026-09-10', current: 0, goalMinutes: 5, lastSeenMs: daysAgo(10) }, false],
  ['Saat dilimi bilinmiyor', { lastDay: '2026-09-22', current: 4, goalMinutes: 5, lastSeenMs: daysAgo(1) }, false],
  ['Yeni kullanıcı (lastSeen yok)', { utcOffsetMinutes: OFFSET, lastDay: '', current: 0, goalMinutes: 10, lastSeenMs: null }, true],
];
for (const [name, state, expected] of CASES) {
  check(name, streakReminderDecision(state, NOW).send, expected);
}

console.log('\n=== METİN ===');
const alive = streakReminderDecision(
  { utcOffsetMinutes: OFFSET, lastDay: '2026-09-22', current: 12, goalMinutes: 10, lastSeenMs: daysAgo(1) },
  NOW
);
check('seri varsa seri sayısı geçiyor', alive.text.body.includes('12 günlük'), true);
const fresh = streakReminderDecision(
  { utcOffsetMinutes: OFFSET, lastDay: '', current: 0, goalMinutes: 20, lastSeenMs: null },
  NOW
);
check('seri yoksa yeniden başlamaya davet', fresh.text.body.includes('yeni serini'), true);
check('hedef dakikası metne giriyor', fresh.text.body.includes('20 dakika'), true);

// Dondurması olan kullanıcının serisi bugün kırılmıyor, ama dondurma 4000 altın ve yarın
// harcanacak. Metin bunu söylüyor; ton davet ("sakla"), tehdit değil.
const withFreeze = streakReminderDecision(
  { utcOffsetMinutes: OFFSET, lastDay: '2026-09-22', current: 12, goalMinutes: 5, lastSeenMs: daysAgo(1), freezes: 1 },
  NOW
);
check('dondurma varsa metin değişiyor', withFreeze.text.body.includes('dondurmanı yarına sakla'), true);
check('dondurma metninde seri sayısı yok', withFreeze.text.body.includes('12 günlük'), false);
check('İngilizce metin de karar içinde', alive.textEn.body.includes('12-day streak'), true);
check('İngilizce dondurma metni', withFreeze.textEn.body.includes('streak freeze'), true);
check('Endonezce metin de karar içinde', alive.textId.body.includes('streak 12 harimu'), true);
check('Endonezce dondurma metni', withFreeze.textId.body.includes('pembeku streak'), true);
check('Endonezce "başla" metni', fresh.textId.title, 'Bagaimana kalau mulai hari ini?');
check('Endonezce hedef dakikası', fresh.textId.body.includes('20 menit'), true);
check('Arapça metin de karar içinde', alive.textAr.body.includes('سلسلتك من 12 يومًا'), true);
check('Arapça dondurma metni', withFreeze.textAr.body.includes('تجميد السلسلة'), true);
check('Arapça "başla" metni', fresh.textAr.title, 'ما رأيك أن نبدأ اليوم؟');
check('Arapça hedef dakikası (20 → tekil)', fresh.textAr.body.includes('20 دقيقة'), true);
check('Arapça 1 gün', streakReminderText(1, 5, 0, 'ar').body.includes('يوم واحد'), true);
check('Arapça 2 dakika ikil', streakReminderText(0, 2, 0, 'ar').body.includes('دقيقتان'), true);
check('İngilizce değişmedi', fresh.textEn.title, 'How about starting today?');

console.log('\n=== KIRILMIŞ SERİ (sunucuda `current` bayat) ===');
// Sunucu kırılmayı yazmıyor: 3 gün önce çalışmış kullanıcının kaydında current hâlâ 1.
// Ekranda 0 görünüyor; bildirim "1 günlük serin devam etsin" dememeli.
const broken = streakReminderDecision(
  { utcOffsetMinutes: OFFSET, lastDay: '2026-09-20', current: 1, goalMinutes: 20, lastSeenMs: daysAgo(3) },
  NOW
);
check('kırık seri: "başla" metni gidiyor', broken.text.title, 'Bugün başlamaya ne dersin?');
check('kırık seri: metinde seri sayısı yok', broken.text.body.includes('günlük serin'), false);
// Evvelsi gün çalışmış + dondurma: dün dondurmayla kapanacak, seri canlı. Dondurma ise
// artık harcanmış; "dondurmanı sakla" demek yanlış olur.
const bridged = streakReminderDecision(
  { utcOffsetMinutes: OFFSET, lastDay: '2026-09-21', current: 6, goalMinutes: 5, lastSeenMs: daysAgo(2), freezes: 1 },
  NOW
);
check('dondurmayla köprülenen seri canlı', bridged.text.body.includes('6 günlük serin'), true);
// Dondurma kaçan günden SONRA alınmışsa kurtarmıyor (settleStreakFreeze ile aynı).
const lateFreeze = streakReminderDecision(
  { utcOffsetMinutes: OFFSET, lastDay: '2026-09-21', current: 6, goalMinutes: 5, lastSeenMs: daysAgo(2), freezes: 1, freezeDay: TODAY },
  NOW
);
check('geç alınan dondurma kırık seriyi kurtarmıyor', lateFreeze.text.title, 'Bugün başlamaya ne dersin?');

console.log('\n=== İKİNCİ ŞANS: SAAT ===');
check(
  `yerel ${SECOND_CHANCE_LOCAL_HOUR}:00 → UTC (Türkiye +3)`,
  reminderHourUtc(OFFSET, SECOND_CHANCE_LOCAL_HOUR),
  17
);
check(
  `yerel ${SECOND_CHANCE_LOCAL_HOUR}:00 → UTC (Kaliforniya -7)`,
  reminderHourUtc(-420, SECOND_CHANCE_LOCAL_HOUR),
  3
);

console.log('\n=== İKİNCİ ŞANS: KARAR ===');
// Taban durum: ilk hatırlatma bugün gitmiş, hedef tutturulmamış, seri uzun, dondurma yok.
const base = {
  utcOffsetMinutes: OFFSET,
  lastDay: '2026-09-22',
  reminderSentDay: TODAY,
  secondReminderSentDay: '',
  current: 5,
  goalMinutes: 5,
  freezes: 0,
  lastSeenMs: daysAgo(1),
};
const why = (patch) => {
  const r = secondChanceDecision({ ...base, ...patch }, NOW);
  return r.send ? 'send' : r.reason;
};

check('taban durum gönderiliyor', why({}), 'send');
check('bugün hedefi tutturmuş', why({ lastDay: TODAY }), 'goal_done');
check('bugün ikinci hatırlatma gitmiş', why({ secondReminderSentDay: TODAY }), 'already_sent');
check(
  `serisi ${SECOND_CHANCE_MIN_STREAK}'ten kısa`,
  why({ current: SECOND_CHANCE_MIN_STREAK - 1 }),
  'short_streak'
);
check('tam eşikte gönderiliyor', why({ current: SECOND_CHANCE_MIN_STREAK }), 'send');
// Dondurması olana ikinci bildirim gereksiz: seri bugün kırılmıyor ve birinci hatırlatma
// dondurmadan zaten söz etti.
check('dondurması var', why({ freezes: 1 }), 'has_freeze');
// Birinci hatırlatma gitmediyse ikincisi de gitmesin; aksi halde tercihi kapalı kullanıcıya
// ya da hiç hatırlatma almamış kullanıcıya ulaşırdı.
check('birinci hatırlatma bugün gitmemiş', why({ reminderSentDay: '' }), 'no_first');
check('bir haftadır uygulamayı açmamış', why({ lastSeenMs: daysAgo(9) }), 'idle');
check('saat dilimi bilinmiyor', why({ utcOffsetMinutes: undefined }), 'no_offset');
check('kırılmış seri "bugün kırılabilir" almıyor', why({ lastDay: '2026-09-19' }), 'short_streak');
check('dondurmayla köprülenen seri (dondurma harcandı) alıyor', why({ lastDay: '2026-09-21', freezes: 1 }), 'send');

const second = secondChanceDecision(base, NOW);
check('metin seri sayısını söylüyor', second.text.title.includes('5 günlük'), true);
check('metin hedef dakikasını söylüyor', second.text.body.includes('5 dakikan'), true);
// Aynı metni ikinci kez göndermek kullanıcıya bir şey söylemez, yalnızca tekrar eder.
check(
  'ikinci şans metni birinciden farklı',
  second.text.title === streakReminderText(base.current, base.goalMinutes, 0).title,
  false
);

check('Endonezce ikinci şans', second.textId.title, 'Streak 5 harimu bisa putus hari ini');
check('Endonezce ikinci şans dakikası', second.textId.body.includes('5 menit'), true);
check('Endonezce ikinci şans birinciden farklı', second.textId.title === streakReminderText(5, 5, 0, 'id').title, false);
check('Arapça ikinci şans', second.textAr.title, 'قد تنقطع سلسلتك من 5 أيام اليوم');
check('Arapça ikinci şans dakikası', second.textAr.body.includes('5 دقائق'), true);
check('Arapça ikinci şans birinciden farklı', second.textAr.title === streakReminderText(5, 5, 0, 'ar').title, false);

console.log('\n=== YARIM SAAT OFFSET: ASLA ERKEN GİTMESİN ===');
{
  // Her offset (15 dk adımla) ve her yerel saat için: tarama UTC saat başında çalışıyor;
  // kullanıcının o andaki yerel saati seçilen saatten önce olmamalı, en fazla 59 dk sonra olmalı.
  let early = 0;
  let late = 0;
  for (let offset = -12 * 60; offset <= 14 * 60; offset += 15) {
    for (let localHour = 0; localHour <= 23; localHour++) {
      const hourUtc = reminderHourUtc(offset, localHour);
      const localMin = (((hourUtc * 60 + offset) % 1440) + 1440) % 1440;
      const diff = (localMin - localHour * 60 + 1440) % 1440; // 0..1439, seçilen andan sonraki dakika
      if (diff >= 60) late++; // erken giderse diff ~1380+ çıkar, geç giderse 60..
    }
  }
  check('hiçbir offset/saat seçilen saatten önce ya da 59 dk fazla geç gitmiyor', late, 0);
}

console.log('\n=== METİN VARYANTLARI ===');
{
  const langs = ['tr', 'en', 'id', 'ar'];
  for (const lang of langs) {
    const set = new Set();
    for (let v = 0; v < TEXT_VARIANT_COUNT; v++) {
      const t = streakReminderText(7, 5, 0, lang, v);
      set.add(t.title + '|' + t.body);
      check(`${lang} v${v + 1}: etiket`, t.variant, 'v' + (v + 1));
      check(`${lang} v${v + 1}: dolu`, Boolean(t.title && t.body) && !t.body.includes('null'), true);
    }
    check(`${lang}: 5 farklı seri varyantı`, set.size, 5);
    for (const [name, cur, fr] of [['dondurmalı', 7, 1], ['serisiz', 0, 0]]) {
      const s2 = new Set();
      for (let v = 0; v < TEXT_VARIANT_COUNT; v++) {
        const t = streakReminderText(cur, 5, fr, lang, v);
        check(`${lang} ${name} v${v + 1}: gövde dolu`, Boolean(t.body) && !t.body.includes('null'), true);
        s2.add(t.title + '|' + t.body);
      }
      check(`${lang} ${name}: en az 3 farklı metin`, s2.size >= 3, true);
    }
    const sset = new Set();
    for (let v = 0; v < TEXT_VARIANT_COUNT; v++) {
      const t = secondChanceText(7, 5, lang, v);
      check(`${lang} ikinci şans v${v + 1}: etiket ve dolu`, t.variant === 'v' + (v + 1) && Boolean(t.title && t.body) && !t.body.includes('null'), true);
      sset.add(t.title + '|' + t.body);
      let clash = false;
      for (let f = 0; f < TEXT_VARIANT_COUNT; f++) if (streakReminderText(7, 5, 0, lang, f).title === t.title) clash = true;
      check(`${lang} ikinci şans v${v + 1} başlığı birinci hatırlatmayla çakışmıyor`, clash, false);
    }
    check(`${lang}: 5 farklı ikinci şans varyantı`, sset.size, 5);
  }
  // Seri sayısı ve dakika metinde geçiyor (tr, ilk 5 varyant).
  for (let v = 0; v < TEXT_VARIANT_COUNT; v++) {
    const t = streakReminderText(7, 5, 0, 'tr', v);
    check(`tr v${v + 1}: seri ve dakika geçiyor`, /[78]/.test(t.title + t.body) && /5/.test(t.title + t.body), true);
  }

  // Art arda günlerde aynı varyant gelmemeli.
  let repeats = 0;
  for (const uid of ['a', 'abc', 'çocuk-1', 'Zk3fJq9PlmN0', 'x'.repeat(28)]) {
    let prev = null;
    for (let d = 0; d < 60; d++) {
      const day = localDayId(Date.parse('2026-10-01T12:00:00Z') + d * 86400000, 0);
      for (const salt of [0, 2]) {
        const v = pickVariant(uid, day, salt);
        if (salt === 0) { if (v === prev) repeats++; prev = v; }
      }
    }
  }
  check('art arda iki gün aynı varyant gelmiyor', repeats, 0);

  const seen = new Set();
  for (let i = 0; i < 200; i++) seen.add(pickVariant('user' + i, TODAY, 0));
  check('kullanıcılar 5 varyanta da dağılıyor', seen.size, TEXT_VARIANT_COUNT);

  const d1 = rawFirstDecision(
    { uid: 'abc', utcOffsetMinutes: OFFSET, lastDay: '2026-09-22', current: 5, goalMinutes: 5, lastSeenMs: daysAgo(1) },
    NOW
  );
  check('birinci hatırlatma kararı varyant etiketi taşıyor', /^v[1-5]$/.test(d1.variant), true);
  check('dört dilde aynı varyant', d1.text.variant === d1.textEn.variant && d1.textEn.variant === d1.textId.variant && d1.textId.variant === d1.textAr.variant, true);
  const d2 = rawSecondDecision(
    { uid: 'abc', utcOffsetMinutes: OFFSET, lastDay: '2026-09-22', reminderSentDay: TODAY, current: 5, goalMinutes: 5, freezes: 0, lastSeenMs: daysAgo(1) },
    NOW
  );
  check('ikinci şans kararı varyant etiketi taşıyor', /^v[1-5]$/.test(d2.variant), true);
}

console.log(`\n${pass} geçti, ${fail} kaldı`);
process.exit(fail > 0 ? 1 : 0);
