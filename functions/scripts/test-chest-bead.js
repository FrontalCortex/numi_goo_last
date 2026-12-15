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
// Firebase Auth: yalnız kayıt anı (yeni hesabın 3. sandığı). null = kullanıcı bulunamadı.
let authCreatedMs = Date.parse('2026-12-08T09:00:00Z');
let authLookups = 0;
const fakeAuth = {
  async getUser() {
    authLookups++;
    if (authCreatedMs === null) throw new Error('auth/user-not-found');
    return { metadata: { creationTime: new Date(authCreatedMs).toUTCString() } };
  },
};
const fakeAdmin = new Proxy(
  { initializeApp() {}, firestore: firestoreFn, auth: () => fakeAuth },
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

// Varsayılan kullanıcı: ESKİ hesap (Mors garantisi yok); yeni hesap testleri newAccount() çağırıyor.
const OLD_ACCOUNT_MS = Date.parse('2026-11-01T09:00:00Z');
const NEW_ACCOUNT_MS = Date.parse('2026-12-08T09:00:00Z');
function reset(beads, streak, user) {
  authCreatedMs = OLD_ACCOUNT_MS;
  authLookups = 0;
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

// openChest zar sırası (SIRADAN başlangıç): 3 yükseltme, ödül zarı, altın miktarı (anahtar
// ödülünde yok), boncuk zarı, boncuk seçimi.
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
  check('bilinmeyen nadirlik: hic', index._chestBeadRollHits('X', 0), false);
  check('DESTANSI %15: 0.149 tutar', index._chestBeadRollHits('EPIC', 0.149), true);
  check('DESTANSI %15: 0.15 tutmaz', index._chestBeadRollHits('EPIC', 0.15), false);
  check('EFSANEVI %25: 0.249 tutar', index._chestBeadRollHits('LEGENDARY', 0.249), true);
  check('EFSANEVI %25: 0.25 tutmaz', index._chestBeadRollHits('LEGENDARY', 0.25), false);

  console.log('\n=== SAF KURALLAR: KADEME ===');
  const T = index._chestBeadTiers;
  const pick = index._pickChestBead;
  // Mağaza tablosundaki (getBeadPrice) bütün ücretli boncuklar: 2000/3000/4000/5000 altın + 2 anahtarlı.
  const ALL_PAID = ['SOROBAN2', 'SOROBAN6', 'BOWLING', 'BALL1', 'BALL3', 'BALL4', 'BALL5', 'BALL6', 'BALL7',
    'BALL8', 'BALL9', 'BALL10', 'BALL11', 'BALL12', 'BALL13', 'BALL14',
    'ANIMAL', 'ANIMAL2', 'ANIMAL4', 'ANIMAL5', 'ANIMAL6', 'ANIMAL7', 'ANIMAL9', 'ANIMAL3', 'ANIMAL8'];
  const tiered = [].concat(T.COMMON, T.RARE, T.EPIC, T.LEGENDARY);
  check('kademeler + anahtarlilar = magazanin tamami', tiered.concat(index._keyPricedBeads).sort(), ALL_PAID.slice().sort());
  check('kademe sayilari 2/7/7/7', [T.COMMON.length, T.RARE.length, T.EPIC.length, T.LEGENDARY.length], [2, 7, 7, 7]);
  check('anahtarlilar: ANIMAL3, ANIMAL8', index._keyPricedBeads, ['ANIMAL3', 'ANIMAL8']);
  for (const r of ['COMMON', 'RARE', 'EPIC', 'LEGENDARY']) {
    const c = index._chestBeadCandidates(r);
    check(`${r}: anahtarli boncuk adaylarda yok`, c.filter((id) => index._keyPricedBeads.includes(id)), []);
  }
  check('SIRADAN adaylari: yalniz 2000lik', index._chestBeadCandidates('COMMON'), ['SOROBAN2', 'SOROBAN6']);
  check('ENDER adaylari: 2000 + 3000', index._chestBeadCandidates('RARE').length, 9);
  check('DESTANSI adaylari: 4000e kadar', index._chestBeadCandidates('EPIC').length, 16);
  check('EFSANEVI adaylari: hepsi (altinli)', index._chestBeadCandidates('LEGENDARY').length, 23);
  {
    // Zarın her değerinde: nadirlikten yüksek kademe ve anahtarlı boncuk ASLA gelmiyor.
    const tierOf = (id) => ['COMMON', 'RARE', 'EPIC', 'LEGENDARY'].find((r) => T[r].includes(id));
    const rank = (r) => ['COMMON', 'RARE', 'EPIC', 'LEGENDARY'].indexOf(r);
    let bad = 0;
    for (const r of ['COMMON', 'RARE', 'EPIC', 'LEGENDARY']) {
      for (let i = 0; i < 1000; i++) {
        const id = pick(r, [], i / 1000);
        if (!id || index._keyPricedBeads.includes(id) || rank(tierOf(id)) > rank(r)) bad++;
      }
    }
    check('1000 zar x 4 nadirlik: ust kademe / anahtarli yok', bad, 0);
    // Kendi kademesinin payı ~%60.
    let ownHits = 0;
    for (let i = 0; i < 1000; i++) if (T.EPIC.includes(pick('EPIC', [], i / 1000))) ownHits++;
    check('DESTANSI: kendi kademesi %60', ownHits, 600);
  }
  check('SIRADAN: ilk', pick('COMMON', [], 0), 'SOROBAN2');
  check('SIRADAN: son', pick('COMMON', [], 0.999), 'SOROBAN6');
  check('SIRADAN: biri varsa digeri', pick('COMMON', ['SOROBAN2'], 0), 'SOROBAN6');
  check('SIRADAN: hepsi varsa null', pick('COMMON', ['SOROBAN2', 'SOROBAN6'], 0.5), null);
  check('ENDER 0: kendi kademesi ilk', pick('RARE', [], 0), 'BOWLING');
  check('ENDER 0.59: kendi kademesi son', pick('RARE', [], 0.59), 'BALL7');
  check('ENDER 0.6: alt kademe ilk', pick('RARE', [], 0.6), 'SOROBAN2');
  check('ENDER 0.99: alt kademe son', pick('RARE', [], 0.99), 'SOROBAN6');
  check('ENDER: kendi kademesi bittiyse alttan', pick('RARE', T.RARE, 0), 'SOROBAN2');
  check('ENDER: alt bittiyse hep kendi kademesi', pick('RARE', T.COMMON, 0.9), 'BALL7');
  check('ENDER: hepsi varsa null', pick('RARE', T.COMMON.concat(T.RARE), 0.3), null);
  check('EFSANEVI 0: hayvan', pick('LEGENDARY', [], 0), 'ANIMAL');
  check('EFSANEVI 0.6: alt kademelerin ilki', pick('LEGENDARY', [], 0.6), 'SOROBAN2');
  check('EFSANEVI: altinlilarin hepsi varsa null (anahtarli verilmez)', pick('LEGENDARY', tiered, 0.1), null);
  check('bilinmeyen nadirlik: null', pick('X', [], 0), null);
  check('Mors anahtarli ve garanti boncugu', [index._onboardingBeadId, index._keyPricedBeads.includes('ANIMAL8')], ['ANIMAL8', true]);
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
    // ENDER sandık %10: 0.09 tutuyor (SIRADAN'da tutmazdı); kendi kademesinden (3000).
    reset();
    roll(0.99, 0.99, 0.99, 0.99, 0.0, 0.09, 0.0);
    const r = await open({ startRarity: 'RARE' });
    check('ENDER sandik 0.09: 3000lik boncuk', [r.finalRarity, r.rewardBead], ['RARE', 'BOWLING']);
    check('ENDER sandik: haveBead yazildi', doc(BEAD('BOWLING')).count, 5);
  }
  {
    // ENDER sandık, seçim zarı 0.7: alt kademeden (2000).
    reset();
    roll(0.99, 0.99, 0.99, 0.99, 0.0, 0.0, 0.7);
    const r = await open({ startRarity: 'RARE' });
    check('ENDER sandik secim 0.7: 2000lik', r.rewardBead, 'SOROBAN2');
  }
  {
    // EFSANEVİ sandık: ödül zarı 0.99 → 5 anahtar (altın miktar zarı yok), boncuk %25.
    reset();
    roll(0.99, 0.99, 0.99, 0.99, 0.24, 0.0);
    const r = await open({ startRarity: 'LEGENDARY' });
    check('EFSANEVI 0.24: 5000lik boncuk + 5 anahtar', [r.finalRarity, r.rewardType, r.rewardAmount, r.rewardBead], ['LEGENDARY', 'KEY', 5, 'ANIMAL']);
  }
  {
    // Bütün altınlılara sahip EFSANEVİ: anahtarlı Mors/Tilki rastgele havuzdan gelmiyor.
    const owned = {};
    for (const id of index._chestBeadCandidates('LEGENDARY')) owned[id] = { count: 5 };
    reset(owned);
    roll(0.99, 0.99, 0.99, 0.99, 0.0, 0.0);
    const r = await open({ startRarity: 'LEGENDARY' });
    check('altinlilarin hepsi var: anahtarli verilmez', [r.rewardBead, doc(BEAD('ANIMAL8')), doc(BEAD('ANIMAL3'))], ['', undefined, undefined]);
  }
  {
    // DESTANSI sandık %15: 0.14 tutar.
    reset();
    roll(0.99, 0.99, 0.99, 0.99, 0.14, 0.0);
    const r = await open({ startRarity: 'EPIC' });
    check('DESTANSI 0.14: 4000lik', [r.finalRarity, r.rewardBead], ['EPIC', 'BALL8']);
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
    check('tavanda sayac artmadi', doc(USER).chestsOpenedCount, undefined);
  }

  console.log('\n=== openChest: YENI HESABIN 3. SANDIGI (MORS) ===');
  const openMiss = () => { roll(...COMMON_STAY, ...COMMON_GOLD, 0.99, 0.0); return open({ startRarity: 'COMMON' }); };
  {
    reset();
    authCreatedMs = NEW_ACCOUNT_MS;
    const r1 = await openMiss();
    const r2 = await openMiss();
    check('1. ve 2. sandik: boncuk yok', [r1.rewardBead, r2.rewardBead], ['', '']);
    check('sayac 2', doc(USER).chestsOpenedCount, 2);
    check('Auth henuz sorulmadi', authLookups, 0);
    const r3 = await openMiss();
    check('3. sandik: Mors garantili (anahtarli istisna)', [r3.rewardBead, r3.rewardBeadCount], ['ANIMAL8', 5]);
    check('3. sandik: normal odul de var', [r3.rewardType, r3.rewardAmount], ['GOLD', 150]);
    check('3. sandik: haveBead', doc(BEAD('ANIMAL8')), { purchasedAt: 'TS', count: 5, grantSource: 'onboarding_chest' });
    check('Auth bir kez soruldu, sayac 3', [authLookups, doc(USER).chestsOpenedCount], [1, 3]);
    const r4 = await openMiss();
    check('4. sandik: garanti yok', [r4.rewardBead, authLookups, doc(USER).chestsOpenedCount], ['', 1, 4]);
  }
  {
    // 3. sandıkta boncuk zarı da tuttu: yine tek boncuk (Mors).
    reset({}, null, { chestsOpenedCount: 2 });
    authCreatedMs = NEW_ACCOUNT_MS;
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.0, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('garanti + zar: tek boncuk, Mors', [r.rewardBead, doc(BEAD('SOROBAN2'))], ['ANIMAL8', undefined]);
  }
  {
    // ESKİ hesap (Auth kaydı yayından önce): sayaç 0'dan başlasa da 3. sandık Mors vermez.
    reset({}, null, { chestsOpenedCount: 2 });
    const r = await openMiss();
    check('eski hesap: garanti yok', [r.rewardBead, doc(BEAD('ANIMAL8')), doc(USER).chestsOpenedCount], ['', undefined, 3]);
  }
  {
    // Auth sorgusu düştü: şüphede garanti yok.
    reset({}, null, { chestsOpenedCount: 2 });
    authCreatedMs = null;
    const r = await openMiss();
    check('Auth bulunamadi: garanti yok', r.rewardBead, '');
  }
  {
    // Mors zaten var: normal kurallar (zar tutmadı → boncuk yok).
    reset({ ANIMAL8: { count: 5 } }, null, { chestsOpenedCount: 2 });
    authCreatedMs = NEW_ACCOUNT_MS;
    const r = await openMiss();
    check('Mors sahipli + zar tutmadi: boncuk yok', [r.rewardBead, doc(BEAD('ANIMAL8')).count], ['', 5]);
  }
  {
    // Mors zaten var: normal kurallar (zar tuttu → kademe kuralıyla seçim).
    reset({ ANIMAL8: { count: 5 } }, null, { chestsOpenedCount: 2 });
    authCreatedMs = NEW_ACCOUNT_MS;
    roll(...COMMON_STAY, ...COMMON_GOLD, 0.0, 0.0);
    const r = await open({ startRarity: 'COMMON' });
    check('Mors sahipli + zar tuttu: normal boncuk', r.rewardBead, 'SOROBAN2');
  }
  {
    // Reklam sandığı da sayılıyor (aynı openChest); sayaç 3 üstündeyse garanti yok.
    reset({}, null, { chestsOpenedCount: 5 });
    authCreatedMs = NEW_ACCOUNT_MS;
    const r = await openMiss();
    check('sayac 5: garanti yok, Auth sorulmadi', [r.rewardBead, authLookups, doc(USER).chestsOpenedCount], ['', 0, 6]);
  }

  console.log('\n=== claimStreakReward: 2. GUN BONCUKLU SANDIK ===');
  const streak2 = (extra) => Object.assign({ current: 2, longest: 2, lastDay: '2026-12-07', claimed: [] }, extra || {});
  {
    reset({}, streak2());
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    const r = await claim(2);
    check('boncuk garantili (ENDER: 3000lik)', [r.rewardBead, r.rewardBeadCount, r.fallbackGold], ['BOWLING', 5, 0]);
    check('sandik sonucu donuyor', [r.startRarity, r.finalRarity, r.rarityPath, r.rewardType, r.rewardAmount], ['RARE', 'RARE', ['RARE', 'RARE', 'RARE'], 'GOLD', 450]);
    check('cuzdan: sandigin altini', [r.rewardGold, r.rewardKeys, r.currency, doc(USER).currency], [450, 0, 1450, 1450]);
    check('haveBead yazildi', doc(BEAD('BOWLING')), { purchasedAt: 'TS', count: 5, grantSource: 'streak_chest' });
    check('seri sandigi acilan sandik sayacini artirmaz', doc(USER).chestsOpenedCount, undefined);
    check('tas toplandi + bekleme basladi', [doc(STREAK).claimed, doc(STREAK).beadChestAtMs], [[2], nowMs]);
    await rejects('ikinci kez RED', claim(2), 'already-exists');
  }
  {
    const owned = {};
    for (const id of index._chestBeadCandidates('RARE')) owned[id] = { count: 5 };
    reset(owned, streak2());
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
    check('RED: hicbir sey yazilmadi', [doc(USER).currency, doc(STREAK).claimed, doc(BEAD('BOWLING'))], [1000, [], undefined]);
  }
  {
    reset({}, streak2({ beadChestAtMs: nowMs - 8 * DAY }));
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    const r = await claim(2);
    check('7 gun sonra yeniden acilir', r.rewardBead, 'BOWLING');
  }
  {
    // ENDER başlayıp DESTANSI biten seri sandığı: kademe son nadirliğe göre (4000'lik).
    reset({}, streak2());
    roll(0.15, 0.99, 0.99, 0.0, 0.0, 0.0, 0.0);
    const r = await claim(2);
    check('DESTANSI biten seri sandigi: 4000lik', [r.finalRarity, r.rewardBead], ['EPIC', 'BALL8']);
  }
  {
    // 3000'liklerin hepsi var: seri sandığı alt kademeden (2000) veriyor, garanti bozulmuyor.
    const owned = {};
    for (const id of index._chestBeadTiers.RARE) owned[id] = { count: 5 };
    reset(owned, streak2());
    roll(...RARE_STAY, ...RARE_GOLD, 0.0);
    const r = await claim(2);
    check('3000likler sahipli: 2000lik verilir', [r.rewardBead, r.fallbackGold], ['SOROBAN2', 0]);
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
