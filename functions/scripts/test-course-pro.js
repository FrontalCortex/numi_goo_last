/**
 * Kurs Pro'su (coursePro.js) testleri.
 *
 * 1. Saf kararlar: kim hak ediyor, ver / yenile / geri al, kendi hediyesinin saklanıp geri
 *    gelmesi, index.js effectivePlan'in sonucu Pro sayması (istemcideki PlanStatus ile aynı kural).
 * 2. Bellek içi sahte Firestore ile syncCourseProForUser ve runCourseProReconcile akışı.
 *
 * ÇALIŞTIRMA: node functions/scripts/test-course-pro.js
 */
process.env.GCLOUD_PROJECT = process.env.GCLOUD_PROJECT || 'demo-numigoo';
process.env.FIRESTORE_EMULATOR_HOST = process.env.FIRESTORE_EMULATOR_HOST || '127.0.0.1:9';

const assert = require('assert');
const cp = require('../coursePro');
const fns = require('../index');

const DAY = 24 * 60 * 60 * 1000;
const NOW = Date.now();
let passed = 0;
async function test(name, fn) {
  await fn();
  passed++;
  console.log(`  ✓ ${name}`);
}

const STUDENT = { role: 'STUDENT', classId: 'c1', courseId: 'k1' };
const CLASS = { courseId: 'k1', teacherUids: ['t1'], archived: false };
const FREE = { name: 'Kurs', freePro: true };

// effectivePlan, hediye alanına göre (yayındaki istemcinin PlanStatus.effectivePlan'i aynı kural).
function planAfter(user, patch) {
  const merged = { ...user };
  Object.keys(patch || {}).forEach((k) => {
    if (patch[k] === cp.DELETE) delete merged[k];
    else merged[k] = patch[k];
  });
  return fns._effectivePlan(merged);
}

(async () => {
  console.log('hak');
  await test('bayraklı kursun açık sınıfındaki öğrenci', () =>
    assert.deepStrictEqual(cp.courseProEntitlement(STUDENT, CLASS, FREE), { classId: 'c1', courseId: 'k1' }));
  await test('bayraksız kurs', () => assert.strictEqual(cp.courseProEntitlement(STUDENT, CLASS, { name: 'x' }), null));
  await test('freePro "true" dizgisi sayılmaz', () => assert.strictEqual(cp.courseProEntitlement(STUDENT, CLASS, { freePro: 'true' }), null));
  await test('kapanmış sınıf', () => assert.strictEqual(cp.courseProEntitlement(STUDENT, { ...CLASS, archived: true }, FREE), null));
  await test('öğretmensiz kalmış sınıf', () => assert.strictEqual(cp.courseProEntitlement(STUDENT, { ...CLASS, teacherUids: [] }, FREE), null));
  await test('sınıfı yok', () => assert.strictEqual(cp.courseProEntitlement({ role: 'STUDENT' }, CLASS, FREE), null));
  await test('öğretmen hesabı', () => assert.strictEqual(cp.courseProEntitlement({ ...STUDENT, role: 'TEACHER' }, CLASS, FREE), null));
  await test('sınıf silinmiş', () => assert.strictEqual(cp.courseProEntitlement(STUDENT, null, FREE), null));

  console.log('karar');
  const ent = { classId: 'c1', courseId: 'k1' };
  await test('ilk kez: ver, Free → Pro', () => {
    const p = cp.courseProPlan({ user: { plan: 'Free' }, ledger: null, entitlement: ent, nowMs: NOW });
    assert.strictEqual(p.action, 'grant');
    assert.strictEqual(p.user.giftProUntil, NOW + cp.COURSE_PRO_TTL_MS);
    assert.strictEqual(p.user.giftProSource, 'course');
    assert.strictEqual(p.ledger.ownGiftProUntil, null);
    assert.strictEqual(planAfter({ plan: 'Free' }, p.user), 'Pro');
  });
  await test('Lite abonesi Pro olur, abonelik alanlarına dokunulmaz', () => {
    const user = { plan: 'Lite', planExpiresAt: NOW + 10 * DAY, planProductId: 'lite_monthly' };
    const p = cp.courseProPlan({ user, ledger: null, entitlement: ent, nowMs: NOW });
    assert.deepStrictEqual(Object.keys(p.user).sort(), ['giftProSource', 'giftProUntil']);
    assert.strictEqual(planAfter(user, p.user), 'Pro');
    assert.strictEqual(fns._subscriptionPlan({ ...user, ...p.user }), 'Lite');
  });
  await test('Premium Premium kalır', () => {
    const user = { plan: 'Premium' };
    assert.strictEqual(planAfter(user, cp.courseProPlan({ user, ledger: null, entitlement: ent, nowMs: NOW }).user), 'Premium');
  });
  await test('kendi hediyesi deftere saklanır', () => {
    const p = cp.courseProPlan({ user: { giftProUntil: NOW + 5 * DAY, giftProSource: 'referral' }, ledger: null, entitlement: ent, nowMs: NOW });
    assert.strictEqual(p.ledger.ownGiftProUntil, NOW + 5 * DAY);
    assert.strictEqual(p.ledger.ownGiftProSource, 'referral');
  });
  await test('alandaki değer zaten kursunsa (defter kayıp) kendi hediyesi sayılmaz', () => {
    const p = cp.courseProPlan({ user: { giftProUntil: NOW + 9 * DAY, giftProSource: 'course' }, ledger: null, entitlement: ent, nowMs: NOW });
    assert.strictEqual(p.ledger.ownGiftProUntil, null);
  });
  const ledger = { courseId: 'k1', classId: 'c1', ownGiftProUntil: null, ownGiftProSource: null };
  await test('süresi bol: dokunma', () => {
    const user = { giftProUntil: NOW + 25 * DAY, giftProSource: 'course' };
    assert.strictEqual(cp.courseProPlan({ user, ledger, entitlement: ent, nowMs: NOW }).action, 'none');
  });
  await test('süresi azalmış: yenile', () => {
    const user = { giftProUntil: NOW + 5 * DAY, giftProSource: 'course' };
    const p = cp.courseProPlan({ user, ledger, entitlement: ent, nowMs: NOW });
    assert.strictEqual(p.action, 'renew');
    assert.strictEqual(p.user.giftProUntil, NOW + cp.COURSE_PRO_TTL_MS);
  });
  await test('başka bayraklı kursun sınıfına geçti: deftere yeni kurs', () => {
    const user = { giftProUntil: NOW + 25 * DAY, giftProSource: 'course' };
    const p = cp.courseProPlan({ user, ledger, entitlement: { classId: 'c9', courseId: 'k9' }, nowMs: NOW });
    assert.strictEqual(p.action, 'renew');
    assert.strictEqual(p.ledger.courseId, 'k9');
    assert.strictEqual(p.ledger.classId, 'c9');
  });
  await test('alanı başkası yazmış (eski davet kodu): o hediye deftere alınır', () => {
    const user = { giftProUntil: NOW + 40 * DAY, giftProSource: 'referral' };
    const p = cp.courseProPlan({ user, ledger, entitlement: ent, nowMs: NOW });
    assert.strictEqual(p.ledger.ownGiftProUntil, NOW + 40 * DAY);
    assert.strictEqual(p.ledger.ownGiftProSource, 'referral');
  });
  await test('hak bitti, kendi hediyesi yok: alanlar silinir, Free', () => {
    const user = { plan: 'Free', giftProUntil: NOW + 25 * DAY, giftProSource: 'course' };
    const p = cp.courseProPlan({ user, ledger, entitlement: null, nowMs: NOW });
    assert.strictEqual(p.action, 'revoke');
    assert.strictEqual(p.user.giftProUntil, cp.DELETE);
    assert.strictEqual(p.ledger, 'delete');
    assert.strictEqual(planAfter(user, p.user), 'Free');
  });
  await test('hak bitti, Lite abonesi Lite’a döner', () => {
    const user = { plan: 'Lite', planExpiresAt: NOW + 10 * DAY, giftProUntil: NOW + 25 * DAY, giftProSource: 'course' };
    assert.strictEqual(planAfter(user, cp.courseProPlan({ user, ledger, entitlement: null, nowMs: NOW }).user), 'Lite');
  });
  await test('hak bitti, saklanan hediye geri gelir', () => {
    const l = { ...ledger, ownGiftProUntil: NOW + 3 * DAY, ownGiftProSource: 'launch_2026_11' };
    const user = { giftProUntil: NOW + 25 * DAY, giftProSource: 'course' };
    const p = cp.courseProPlan({ user, ledger: l, entitlement: null, nowMs: NOW });
    assert.strictEqual(p.user.giftProUntil, NOW + 3 * DAY);
    assert.strictEqual(p.user.giftProSource, 'launch_2026_11');
    assert.strictEqual(planAfter(user, p.user), 'Pro');
  });
  await test('hesap silinmiş: yalnızca defter silinir', () => {
    assert.deepStrictEqual(cp.courseProPlan({ user: null, ledger, entitlement: null, nowMs: NOW }), { action: 'revoke', user: null, ledger: 'delete' });
  });
  await test('hak yok, defter yok: hiçbir şey', () =>
    assert.strictEqual(cp.courseProPlan({ user: { plan: 'Free' }, ledger: null, entitlement: null, nowMs: NOW }).action, 'none'));
  await test('hediye uzatma hedefi: defter varsa defter', () => {
    assert.deepStrictEqual(cp.ownGiftTarget({ giftProUntil: NOW + 9 * DAY }, { ownGiftProUntil: NOW + DAY }), { inLedger: true, until: NOW + DAY });
    assert.deepStrictEqual(cp.ownGiftTarget({ giftProUntil: NOW + 9 * DAY }, null), { inLedger: false, until: NOW + 9 * DAY });
  });

  console.log('akış (sahte Firestore)');
  const { db, admin, store } = fakeFirestore();
  const put = (p, d) => store.set(p, JSON.parse(JSON.stringify(d)));
  put('courses/k1', FREE);
  put('courses/k2', { name: 'Bayraksız' });
  put('classes/c1', CLASS);
  put('classes/c2', { courseId: 'k2', teacherUids: ['t2'], archived: false });
  put('users/s1', { ...STUDENT, plan: 'Free' });
  put('users/s2', { ...STUDENT, plan: 'Free', giftProUntil: NOW + 4 * DAY, giftProSource: 'launch_2026_11' });
  put('users/t1', { role: 'TEACHER', teacherApproved: true, courseId: 'k1' });
  const sync = (uid, nowMs = NOW) => cp.syncCourseProForUser({ db, admin, uid, nowMs });
  const eff = (uid) => fns._effectivePlan(store.get(`users/${uid}`));

  await test('katılınca Pro', async () => {
    assert.strictEqual((await sync('s1')).action, 'grant');
    assert.strictEqual(eff('s1'), 'Pro');
    assert.strictEqual(store.get('courseProGrants/s1').courseId, 'k1');
  });
  await test('ikinci çağrı hiçbir şey yazmaz', async () => assert.strictEqual((await sync('s1')).action, 'none'));
  await test('öğretmen etkilenmez', async () => {
    assert.strictEqual((await sync('t1')).action, 'none');
    assert.strictEqual(store.has('courseProGrants/t1'), false);
  });
  await test('bayraksız kursa geçince Pro kalkar', async () => {
    put('users/s1', { ...store.get('users/s1'), classId: 'c2', courseId: 'k2' });
    assert.strictEqual((await sync('s1')).action, 'revoke');
    assert.strictEqual(eff('s1'), 'Free');
    assert.strictEqual('giftProUntil' in store.get('users/s1'), false);
    assert.strictEqual(store.has('courseProGrants/s1'), false);
  });
  await test('hediyeli öğrenci: sınıftan çıkınca hediyesi geri gelir', async () => {
    assert.strictEqual((await sync('s2')).action, 'grant');
    assert.strictEqual(store.get('users/s2').giftProSource, 'course');
    const u = { ...store.get('users/s2') };
    delete u.classId; delete u.courseId;
    put('users/s2', u);
    assert.strictEqual((await sync('s2')).action, 'revoke');
    assert.strictEqual(store.get('users/s2').giftProUntil, NOW + 4 * DAY);
    assert.strictEqual(store.get('users/s2').giftProSource, 'launch_2026_11');
  });
  await test('tarama: bayraklı kursun öğrencisine verir, kapanmış sınıftakinden alır', async () => {
    put('users/s3', { ...STUDENT });
    put('users/s4', { ...STUDENT });
    await sync('s4');
    put('classes/c1', { ...CLASS, archived: true });
    let r = await cp.runCourseProReconcile({ db, admin, nowMs: NOW });
    assert.strictEqual(r.revoke, 1); // s4 (sınıf kapandı)
    assert.strictEqual(eff('s4'), 'Free');
    assert.strictEqual(eff('s3'), 'Free');
    put('classes/c1', CLASS);
    r = await cp.runCourseProReconcile({ db, admin, nowMs: NOW });
    assert.strictEqual(r.grant, 2); // s3, s4
    assert.strictEqual(eff('s3'), 'Pro');
  });
  await test('tarama: 15 gün sonra yeniler, bayrak kalkınca alır', async () => {
    let r = await cp.runCourseProReconcile({ db, admin, nowMs: NOW + 15 * DAY });
    assert.strictEqual(r.renew, 2);
    assert.strictEqual(store.get('users/s3').giftProUntil, NOW + 15 * DAY + cp.COURSE_PRO_TTL_MS);
    put('courses/k1', { name: 'Kurs' });
    r = await cp.runCourseProReconcile({ db, admin, nowMs: NOW + 15 * DAY });
    assert.strictEqual(r.revoke, 2);
    assert.strictEqual(store.has('courseProGrants/s3'), false);
  });

  await test('davet ödülü kurs Pro’su sürerken deftere yazılır, çıkınca gelir', async () => {
    const referrals = require('../referrals');
    put('courses/k1', FREE);
    put('users/s5', { ...STUDENT });
    put('users/r1', { role: 'STUDENT', giftProUntil: NOW + 2 * DAY, giftProSource: 'launch_2026_11' });
    put('referrals/s5', { referrerUid: 'r1', rewarded: false });
    await sync('s5');
    const r = await referrals.grantReferralReward({ db, admin, uid: 's5', nowMs: NOW });
    assert.strictEqual(r.granted, true);
    assert.strictEqual(store.get('users/s5').giftProSource, 'course'); // kurs değeri yerinde
    assert.strictEqual(store.get('courseProGrants/s5').ownGiftProUntil, NOW + 7 * DAY);
    assert.strictEqual(store.get('users/r1').giftProUntil, NOW + 9 * DAY); // getiren: defter yok, alan
    const u = { ...store.get('users/s5') };
    delete u.classId;
    put('users/s5', u);
    await sync('s5');
    assert.strictEqual(store.get('users/s5').giftProUntil, NOW + 7 * DAY);
    assert.strictEqual(store.get('users/s5').giftProSource, 'referral');
  });

  console.log(`\n${passed} test geçti.`);
  process.exit(0);
})().catch((e) => {
  console.error('✗', e && e.stack ? e.stack : e);
  process.exit(1);
});

/** Yalnızca coursePro'nun kullandığı kadar Firestore: doc get, where ==, transaction. */
function fakeFirestore() {
  const store = new Map();
  const DEL = { __delete: true };
  const admin = { firestore: { FieldValue: { delete: () => DEL, serverTimestamp: () => NOW } } };
  const snap = (path) => {
    const data = store.get(path);
    return { id: path.split('/').pop(), exists: data !== undefined, data: () => (data === undefined ? undefined : { ...data }), get: (f) => (data || {})[f] };
  };
  const docRef = (path) => ({ path, id: path.split('/').pop(), get: async () => snap(path) });
  const collection = (name) => ({
    doc: (id) => docRef(`${name}/${id}`),
    where: (field, op, value) => ({
      get: async () => {
        const docs = [...store.keys()]
          .filter((k) => k.startsWith(`${name}/`) && k.split('/').length === 2 && store.get(k)[field] === value)
          .map(snap);
        return { docs, size: docs.length, empty: !docs.length };
      },
    }),
    get: async () => {
      const docs = [...store.keys()].filter((k) => k.startsWith(`${name}/`) && k.split('/').length === 2).map(snap);
      return { docs, size: docs.length, empty: !docs.length };
    },
  });
  const apply = (path, patch, merge) => {
    const next = merge ? { ...(store.get(path) || {}) } : {};
    Object.keys(patch).forEach((k) => {
      if (patch[k] === DEL) delete next[k];
      else next[k] = patch[k];
    });
    store.set(path, next);
  };
  const db = {
    collection,
    runTransaction: async (fn) => {
      const writes = [];
      const tx = {
        get: async (ref) => snap(ref.path),
        update: (ref, patch) => {
          if (!store.has(ref.path)) throw new Error(`update: yok ${ref.path}`);
          writes.push(() => apply(ref.path, patch, true));
        },
        set: (ref, data, opts) => writes.push(() => apply(ref.path, data, !!(opts && opts.merge))),
        delete: (ref) => writes.push(() => store.delete(ref.path)),
      };
      const out = await fn(tx);
      writes.forEach((w) => w());
      return out;
    },
  };
  return { db, admin, store };
}
