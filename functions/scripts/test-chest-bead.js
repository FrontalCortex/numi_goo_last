/**
 * Sandıktan boncuk + seri 2. gün "boncuklu sandık": GERÇEK fonksiyonlar (openChest,
 * claimStreakReward) bellek içi sahte bir Firestore'a karşı.
 *
 * NEDEN VAR
 *   Boncuk, altının neredeyse tek harcama yeri; yanlışlıkla sık ya da iki kez verilmesi
 *   ekonomiyi bozar, hiç verilmemesi de söz verilen ödülü yalana çevirir. Zarlar
 *   `Math.random` sırasıyla atılıyor; burada o sıra kuyruktan besleniyor (enjekte zar), yani
 *   olasılık yolları deterministik deneniyor.
 *
 * Sahte Firestore test-streak-freeze-flow.js'deki ile aynı iki kuralı uyguluyor: transaction
 * içinde okumalar yazmalardan önce, var olmayan doküman `update` edilemez.
 *
 * ÇALIŞTIRMA: cd functions && npm run test:chest-bead
 */
const Module = require('module');
const path = require('path');

// ── Sahte Firestore ─────────────────────────────────────────────────────────

const SERVER_TS = { __serverTimestamp: true };

class FakeSnap {
  constructor(data) { this._data = data; this.exists = data !== undefined; }
  data() { return this._data === undefined ? undefined : JSON.parse(JSON.stringify(this._data)); }
}
class FakeDocRef {
  constructor(db, docPath) { this.db = db; this.path = docPath; }
  collection(name) { return new FakeColRef(this.db, `${this.path}/${name}`); }
  async get() { return new FakeSnap(this.db.docs.get(this.path)); }
  async set(data, opts) { this.db.write(this.path, data, opts && opts.merge); }
  async update(data) { this.db.update(this.path, data); }
}
class FakeColRef {
  constructor(db, colPath) { this.db = db; this.path = colPath; }
  doc(id) { return new FakeDocRef(this.db, `${this.path}/${id}`); }
}
class FakeTransaction {
  constructor(db) { this.db = db; this.writes = []; }
  async get(ref) {
    if (this.writes.length > 0) {
      throw new Error('SAHTE FIRESTORE: transaction icinde yazimdan SONRA okuma yapildi');
    }
    return new FakeSnap(this.db.docs.get(ref.path));
  }
  set(ref, data, opts) { this.writes.push(() => this.db.write(ref.path, data, opts && opts.merge)); }
  update(ref, data) { this.writes.push(() => this.db.update(ref.path, data)); }
}
class FakeDb {
  constructor() { this.docs = new Map(); }
  collection(name) { return new FakeColRef(this, name); }
  static clean(data) {
    const out = {};
    for (const [k, v] of Object.entries(data)) out[k] = v === SERVER_TS ? 'TS' : v;
    return JSON.parse(JSON.stringify(out));
  }
  write(docPath, data, merge) {
    const next = FakeDb.clean(data);
    this.docs.set(docPath, merge ? Object.assign({}, this.docs.get(docPath) || {}, next) : next);
  }
  update(docPath, data) {
    if (!this.docs.has(docPath)) throw new Error(`SAHTE FIRESTORE: update, dokuman yok: ${docPath}`);
    this.write(docPath, data, true);
  }
  async runTransaction(fn) {
    const t = new FakeTransaction(this);
    const result = await fn(t);
    t.writes.forEach((w) => w());
    return result;
  }
}

const db = new FakeDb();
function absorb() {
  return new Proxy(function () {}, { get: () => absorb(), apply: () => absorb() });
}
const firestoreFn = Object.assign(() => db, { FieldValue: { serverTimestamp: () => SERVER_TS } });
const fakeAdmin = new Proxy(
  { initializeApp() {}, firestore: firestoreFn },
  { get: (target, prop) => (prop in target ? target[prop] : absorb()) }
);
const realLoad = Module._load;
Module._load = function (request, ...rest) {
  if (request === 'firebase-admin') return fakeAdmin;
  return realLoad.call(this, request, ...rest);
};
const index = require(path.join(__dirname, '..', 'index.js'));
Module._load = realLoad;

// ── Enjekte zar ─────────────────────────────────────────────────────────────
// Kuyruk boşalınca 0.99: nadirlik yükselmez (rollInt → 100), RARE sandık altın verir.
const realRandom = Math.random;
let dice = [];
Math.random = () => (dice.length ? dice.shift() : 0.99);
function roll(...values) { dice = values.slice(); }

const realNow = Date.now;
const DAY = 86400000;
let nowMs = Date.parse('2026-12-07T12:00:00Z');
Date.now = () => nowMs;

// ── Yardımcılar ─────────────────────────────────────────────────────────────

const UID = 'u1';
const USER = `users/${UID}`;
const STREAK = `users/${UID}/streak/state`;
const BEAD = (id) => `users/${UID}/haveBead/${id}`;
const ctx = { auth: { uid: UID } };
const doc = (p) => db.docs.get(p);

function reset(beads, streak, user) {
  db.docs.clear();
  db.docs.set(USER, Object.assign({ currency: 1000, keys: 1 }, user || {}));
  for (const [id, data] of Object.entries(beads || {})) db.docs.set(BEAD(id), data);
  if (streak) db.docs.set(STREAK, streak);
}

let pass = 0;
let fail = 0;
function check(name, actual, expected) {
  const a = JSON.stringify(actual);
  const e = JSON.stringify(expected);
  if (a === e) { console.log('  OK   ' + name); pass++; }
  else { console.log(`  HATA ${name}\n       beklenen ${e}\n       gelen    ${a}`); fail++; }
}
async function rejects(name, promise, code) {
  try {
    await promise;
    console.log(`  HATA ${name}\n       beklenen red: ${code}\n       gelen    basari`);
    fail++;
  } catch (e) {
    check(name, e.code, code);
  }
}

const open = (data) => index.openChest.run(data || {}, ctx);
const claim = (milestone) => index.claimStreakReward.run({ milestone }, ctx);

// openChest zar sırası (SIRADAN başlangıç): 3 yükseltme, ödül zarı, altın miktarı,
// boncuk zarı, boncuk seçimi.
const COMMON_STAY = [0.99, 0.99, 0.99];
const COMMON_GOLD = [0.5, 0.0]; // altın 150
// claimStreakReward 2. gün zar sırası (ENDER başlangıç): 3 yükseltme, ödül zarı, altın
// miktarı (ENDER altın 450..600), boncuk seçimi.
const RARE_STAY = [0.99, 0.99, 0.99];
const RARE_GOLD = [0.99, 0.0]; // altın 450

async function main() {
  console.log('\n=== SAF KURALLAR ===');
  check('SIRADAN %5: 0.049 tutar', index._chestBeadRollHits('COMMON', 0.049), true);
  check('SIRADAN %5: 0.05 tutmaz', index._chestBeadRollHits('COMMON', 0.05), false);
  check('ENDER %10: 0.09 tutar', index._chestBeadRollHits('RARE', 0.09), true);
  check('EFSANEVI %10: 0.1 tutmaz', index._chestBeadRollHits('LEGENDARY', 0.1), false);
  check('bilinmeyen nadirlik: hic', index._chestBeadRollHits('X', 0), false);
  check('hic yoksa: ilk', index._pickUnownedBead([], 0), 'SOROBAN2');
  check('hic yoksa: son', index._pickUnownedBead([], 0.999), 'SOROBAN6');
  check('biri varsa: digeri', index._pickUnownedBead(['SOROBAN2'], 0), 'SOROBAN6');
  check('hepsi varsa: null', index._pickUnownedBead(['SOROBAN2', 'SOROBAN6'], 0.5), null);
  check('sahiplik: count 5', index._beadDocOwned({ count: 5 }), true);
  check('sahiplik: count 0', index._beadDocOwned({ count: 0, purchasedAt: 'TS' }), false);
  check('sahiplik: yalniz purchasedAt (eski kayit)', index._beadDocOwned({ purchasedAt: 'TS' }), true);
  check('sahiplik: yalniz renk ozelligi', index._beadDocOwned({ colorFeatureActive: true }), false);
  check('2. gun tasi boncuklu sandik', index._streakRewardFor(2), { keys: 0, gold: 0, beadChest: true });
  check('3. gun tasi degismedi', index._streakRewardFor(3), { keys: 3, gold: 0 });
  check('bekleme: hic acilmamis', index._streakBeadChestReady(0, nowMs), true);
  check('bekleme: 6 gun once', index._streakBeadChestReady(nowMs - 6 * DAY, nowMs), false);
  check('bekleme: 7 gun once', index._streakBeadChestReady(nowMs - 7 * DAY, nowMs), true);

  console.log('\n=== openChest: BONCUK ===');
  {
    reset();
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.06, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('zar tutmadi: boncuk yok', [r.rewardBead, r.rewardBeadCount], ['', 0]);
    check('zar tutmadi: normal odul', [r.finalRarity, r.rewardType, r.rewardAmount, r.currency], ['COMMON', 'GOLD', 150, 1150]);
    check('zar tutmadi: haveBead yazilmadi', doc(BEAD('SOROBAN2')), undefined);
  }
  {
    reset();
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.04, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('zar tuttu: boncuk geldi', [r.rewardBead, r.rewardBeadCount], ['SOROBAN2', 5]);
    check('zar tuttu: normal odul de var', [r.rewardType, r.rewardAmount, r.currency], ['GOLD', 150, 1150]);
    check('zar tuttu: haveBead yazildi', doc(BEAD('SOROBAN2')), { purchasedAt: 'TS', count: 5, grantSource: 'chest' });
    check('zar tuttu: gunluk sayac 1', doc(USER).rewardGuard.chests, 1);
  }
  {
    reset({ SOROBAN2: { purchasedAt: 'TS', count: 10 } });
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.0, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('sahip olunan tekrar verilmez', r.rewardBead, 'SOROBAN6');
    check('sahip olunanin adedi degismedi', doc(BEAD('SOROBAN2')).count, 10);
  }
  {
    reset({ SOROBAN2: { count: 5 }, SOROBAN6: { purchasedAt: 'TS' } });
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.0, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('hepsi sahipli: boncuk yok', r.rewardBead, '');
    check('hepsi sahipli: normal odul aynen', [r.rewardAmount, r.currency], [150, 1150]);
    check('hepsi sahipli: dokumanlar degismedi', [doc(BEAD('SOROBAN2')), doc(BEAD('SOROBAN6'))], [{ count: 5 }, { purchasedAt: 'TS' }]);
  }
  {
    reset({ SOROBAN2: { colorFeatureActive: true } });
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.0, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('yalniz renk dokumani: sahip sayilmaz, verilir', r.rewardBead, 'SOROBAN2');
    check('renk bayragi korundu', doc(BEAD('SOROBAN2')), { colorFeatureActive: true, purchasedAt: 'TS', count: 5, grantSource: 'chest' });
  }
  {
    // ENDER sandık %10: 0.09 tutuyor (SIRADAN'da tutmazdı).
    reset();
    roll(0.99, 0.99, 0.99, 0.99, 0.0, 0.09, 0.0);
    const r = await open({ startRarity: 'RARE' });
    check('ENDER sandik 0.09: boncuk', [r.finalRarity, r.rewardBead], ['RARE', 'SOROBAN2']);
  }
  {
    reset();
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.09, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('SIRADAN sandik 0.09: boncuk yok', r.rewardBead, '');
  }
  {
    reset({}, null, { rewardGuard: { dayKey: '2026-12-07', chests: 400 } });
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.0, 0.0);
    await rejects('400/gun tavani hala gecerli', open({ startRarity: 'COMMON' }), 'resource-exhausted');
    check('tavanda boncuk yazilmadi', doc(BEAD('SOROBAN2')), undefined);
  }

  console.log('\n=== claimStreakReward: 2. GUN BONCUKLU SANDIK ===');
  const streak2 = (extra) => Object.assign({ current: 2, longest: 2, lastDay: '2026-12-07', claimed: [] }, extra || {});
  {
    reset({}, streak2());
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    const r = await claim(2);
    check('boncuk garantili', [r.rewardBead, r.rewardBeadCount, r.fallbackGold], ['SOROBAN2', 5, 0]);
    check('sandik sonucu donuyor', [r.startRarity, r.finalRarity, r.rarityPath, r.rewardType, r.rewardAmount], ['RARE', 'RARE', ['RARE', 'RARE', 'RARE'], 'GOLD', 450]);
    check('cuzdan: sandigin altini', [r.rewardGold, r.rewardKeys, r.currency, doc(USER).currency], [450, 0, 1450, 1450]);
    check('haveBead yazildi', doc(BEAD('SOROBAN2')), { purchasedAt: 'TS', count: 5, grantSource: 'streak_chest' });
    check('tas toplandi + bekleme basladi', [doc(STREAK).claimed, doc(STREAK).beadChestAtMs], [[2], nowMs]);
    await rejects('ikinci kez RED', claim(2), 'already-exists');
  }
  {
    reset({ SOROBAN2: { count: 5 }, SOROBAN6: { count: 5 } }, streak2());
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    const r = await claim(2);
    check('hepsi sahipli: boncuk yok, +500 altin', [r.rewardBead, r.fallbackGold, r.rewardGold, r.currency], ['', 500, 950, 1950]);
    check('hepsi sahipli: bekleme yine basladi', doc(STREAK).beadChestAtMs, nowMs);
  }
  {
    // Seriyi kırıp yeniden kuran: merdiven sıfırlandı ama 7 gün dolmadı.
    reset({}, streak2({ beadChestAtMs: nowMs - 3 * DAY }));
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    await rejects('yeni seride 7 gun dolmadan RED', claim(2), 'failed-precondition');
    check('RED: hicbir sey yazilmadi', [doc(USER).currency, doc(STREAK).claimed, doc(BEAD('SOROBAN2'))], [1000, [], undefined]);
  }
  {
    reset({}, streak2({ beadChestAtMs: nowMs - 8 * DAY }));
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    const r = await claim(2);
    check('7 gun sonra yeniden acilir', r.rewardBead, 'SOROBAN2');
  }
  {
    reset({}, streak2({ current: 1 }));
    await rejects('1 gunluk seride RED', claim(2), 'failed-precondition');
  }
  {
    // 3. gün taşı etkilenmedi; 2. gün toplanmasa da 3. gün alınabiliyor.
    reset({}, streak2({ current: 3 }));
    const r = await claim(3);
    check('3. gun: 3 anahtar, sandik alani yok', [r.rewardKeys, r.rewardGold, r.rewardBead, r.rarityPath], [3, 0, undefined, undefined]);
  }

  Math.random = realRandom;
  Date.now = realNow;
  console.log(`\n${pass} gecti, ${fail} kaldi`);
  if (fail > 0) process.exit(1);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
