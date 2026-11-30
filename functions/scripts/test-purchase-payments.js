/**
 * Ödeme defteri (purchasePayments.js) ve zincir gelir raporunun
 * (tools/kurs/zincir_gelir_raporu.js) saf kısımlarının testi.
 *
 * NEDEN VAR
 *   Gelir paylaşımında hata sahada görünmüyor: yanlış eşlenen bir sipariş ya da yanlış
 *   toplanan bir iade, zincire ödenen parayı sessizce kaydırır.
 *
 * ÇALIŞTIRMA: cd functions && npm run test:purchase-payments
 */
const assert = require('assert');
const pp = require('../purchasePayments');
const rapor = require('../../tools/kurs/zincir_gelir_raporu');

let passed = 0;
function test(name, fn) {
  fn();
  passed++;
  console.log(`  ✓ ${name}`);
}

console.log('sipariş kimliği');
test('tek seferlik kimlik aynen kalır', () => assert.strictEqual(pp.baseOrderId('GPA.3301-2345-6789-01234'), 'GPA.3301-2345-6789-01234'));
test('yenileme son eki atılır', () => assert.strictEqual(pp.baseOrderId('GPA.3301-2345-6789-01234..0'), 'GPA.3301-2345-6789-01234'));
test('çok haneli yenileme', () => assert.strictEqual(pp.baseOrderId(' GPA.3301-2345-6789-01234..12 '), 'GPA.3301-2345-6789-01234'));
test('kimlik yoksa boş', () => assert.strictEqual(pp.baseOrderId(null), ''));

console.log('abonelik cevabındaki sipariş');
test('üst düzey latestOrderId', () => assert.strictEqual(pp.subscriptionOrderId({ latestOrderId: 'GPA.1..2' }), 'GPA.1..2'));
test('satır öğesindeki latestSuccessfulOrderId öncelikli', () => assert.strictEqual(
  pp.subscriptionOrderId({ latestOrderId: 'GPA.1..1', lineItems: [{ latestSuccessfulOrderId: 'GPA.1..2' }] }), 'GPA.1..2'));
test('hiçbiri yoksa null', () => assert.strictEqual(pp.subscriptionOrderId({ lineItems: [{}] }), null));
test('cevap yoksa null', () => assert.strictEqual(pp.subscriptionOrderId(null), null));

console.log('kayıt gövdesi');
test('öğrencinin sınıf/kurs/zinciri yazılır', () => assert.deepStrictEqual(
  pp.buildPaymentRecord(
    { orderId: 'GPA.1..0', uid: 'u1', productId: 'pro_monthly', type: 'subscription', purchaseToken: 't', source: 'rtdn' },
    { classId: 'c1', courseId: 'menar-kadikoy' },
    { chainId: 'menar' }),
  { orderId: 'GPA.1..0', baseOrderId: 'GPA.1', uid: 'u1', productId: 'pro_monthly', type: 'subscription',
    purchaseToken: 't', classId: 'c1', courseId: 'menar-kadikoy', chainId: 'menar', source: 'rtdn' }));
test('sınıfsız öğrenci: alanlar null', () => {
  const r = pp.buildPaymentRecord({ orderId: 'GPA.2', uid: 'u2', type: 'product' }, {}, null);
  assert.strictEqual(r.classId, null); assert.strictEqual(r.courseId, null); assert.strictEqual(r.chainId, null);
});
test('kullanıcı belgesi yoksa da çalışır', () => assert.strictEqual(pp.buildPaymentRecord({ orderId: 'GPA.3', uid: 'u3', type: 'product' }, null, null).courseId, null));

console.log('CSV');
test('tırnak, alan içi virgül, "" kaçışı, CRLF, BOM', () => assert.deepStrictEqual(
  rapor.parseCsv('﻿a,b\r\n"x, y","say ""hi"""\r\n\r\n1,2'),
  [['a', 'b'], ['x, y', 'say "hi"'], ['1', '2']]));
test('alan içinde satır sonu', () => assert.deepStrictEqual(rapor.parseCsv('a\n"1\n2"'), [['a'], ['1\n2']]));
test('tutar biçimleri', () => {
  assert.strictEqual(rapor.parseAmount('-12.34'), -12.34);
  assert.strictEqual(rapor.parseAmount('1,234.50'), 1234.5);
  assert.strictEqual(rapor.parseAmount('12,5'), 12.5);
  assert.ok(Number.isNaN(rapor.parseAmount('')));
});

const CSV = [
  'Description,Transaction Date,Transaction Type,Product id,Merchant Currency,Amount (Merchant Currency)',
  'GPA.1,Nov 1 2026,Charge,pro_monthly,TRY,100.00',
  'GPA.1,Nov 1 2026,Google fee,pro_monthly,TRY,-15.00',
  'GPA.1,Nov 1 2026,Tax,pro_monthly,TRY,-16.67',
  'GPA.1..0,Dec 1 2026,Charge,pro_monthly,TRY,100.00',
  'GPA.1..0,Dec 1 2026,Google fee,pro_monthly,TRY,-15.00',
  'GPA.2,Nov 3 2026,Charge,coins_1,TRY,50.00',
  'GPA.2,Nov 9 2026,Charge refund,coins_1,TRY,-50.00',
  'GPA.3,Nov 4 2026,Charge,coins_1,TRY,40.00',
  'GPA.9,Nov 4 2026,Charge,coins_1,TRY,10.00',
  ',Nov 5 2026,Google fee,,TRY,-1.00',
].join('\n');

console.log('siparişe göre toplama');
const { orders, currencies, skipped } = rapor.earningsByOrder(rapor.parseCsv(CSV));
test('sipariş başına net = bütün satırlar', () => {
  assert.strictEqual(orders.get('GPA.1').netCents, 6833);
  assert.strictEqual(orders.get('GPA.1..0').netCents, 8500);
  assert.strictEqual(orders.get('GPA.2').netCents, 0);
});
test('kimliksiz satır atlanır', () => { assert.strictEqual(skipped, 1); assert.strictEqual(orders.size, 5); });
test('para birimi', () => assert.deepStrictEqual([...currencies], ['TRY']));
test('başlık büyük/küçük harf duyarsız', () => {
  const r = rapor.earningsByOrder(rapor.parseCsv('description,AMOUNT (MERCHANT CURRENCY)\nGPA.5,1.5'));
  assert.strictEqual(r.orders.get('GPA.5').netCents, 150);
});
test('gerekli başlık yoksa hata', () => assert.throws(() => rapor.earningsByOrder([['foo', 'bar']])));

console.log('zincir/şube toplamı');
const atif = new Map([
  ['GPA.1', { chainId: 'menar', courseId: 'menar-a', via: 'order' }],
  ['GPA.1..0', { chainId: 'menar', courseId: 'menar-a', via: 'base' }],
  ['GPA.2', { chainId: 'menar', courseId: 'menar-b', via: 'order' }],
  ['GPA.3', { chainId: '', courseId: '', via: 'order' }],
]);
const adlar = new Map([['menar-a', 'Menar A'], ['menar-b', 'Menar B']]);
test('pay %80, kesinti yok', () => {
  const r = rapor.aggregate(orders, atif, adlar, { pay: 0.8, kesinti: 0 });
  assert.deepStrictEqual(r.zincirler, [{ chainId: 'menar', orders: 3, netCents: 15333, tabanCents: 15333, payCents: 12266 }]);
  assert.strictEqual(r.subeler.find((s) => s.courseId === 'menar-a').courseName, 'Menar A');
  assert.deepStrictEqual(r.zincirsiz, { orders: 1, netCents: 4000 });
  assert.strictEqual(r.eslesmeyen.orders, 1);
  assert.deepStrictEqual(r.eslesmeyen.ids, ['GPA.9']);
});
test('kesinti paydan önce düşülür', () => {
  const r = rapor.aggregate(orders, atif, adlar, { pay: 0.8, kesinti: 0.2 });
  const a = r.subeler.find((s) => s.courseId === 'menar-a');
  assert.strictEqual(a.netCents, 15333);
  assert.strictEqual(a.tabanCents, 12266);
  assert.strictEqual(a.payCents, 9813);
});
test('zincir süzgeci', () => {
  const r = rapor.aggregate(orders, atif, adlar, { pay: 0.8, kesinti: 0, zincir: 'baska' });
  assert.strictEqual(r.zincirler.length, 0);
  assert.strictEqual(r.eslesmeyen.orders, 1);
});

console.log(`\n${passed} test geçti.`);
