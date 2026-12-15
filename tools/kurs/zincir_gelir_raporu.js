#!/usr/bin/env node
// Zincir gelir paylaşımı raporu: Play Console aylık kazanç (Earnings) CSV'sindeki net tutarları
// sipariş kimliğiyle `purchasePayments` defterine (functions/purchasePayments.js) eşler ve
// zincir / şube (kurs) bazında toplar.
//
// Anlaşma: bir zincirin şubelerindeki öğrencilerin TÜM uygulama içi ödemelerinin (abonelik,
// yenilemeler, tek seferlik ürünler) NET Play gelirinin %80'i zincire. Net = o siparişin
// CSV'deki bütün satırlarının toplamı (Charge + Google fee + Tax + iadeler).
//
// Kullanım (proje kökünden):
//   node tools/kurs/zincir_gelir_raporu.js ~/Downloads/earnings_202611.csv
//   node tools/kurs/zincir_gelir_raporu.js earnings_202611.csv --zincir menar --pay 0.8 --kesinti 0.2
//     --zincir  yalnızca bu zincir (eşleşmeyen siparişler yine de sayılır, kime ait bilinmiyor)
//     --pay     zincirin payı, varsayılan 0.8
//     --kesinti paydan ÖNCE netten düşülen oran (ör. stopaj), varsayılan 0. Hangi tabanın
//               kullanıldığı çıktıda yazılır. (Türk bankasının stopaj sorusu açık; karar
//               verilince burada sabitlenebilir.)
//
// Yalnızca OKUR (Firestore'a hiçbir şey yazmaz). Girdinin yanına iki CSV yazar:
//   <girdi>_zincir_ozet.csv       zincir/şube satırları + zincirsiz + eşleşmeyen
//   <girdi>_zincir_siparis.csv    sipariş başına net ve atıf (zincirle mutabakat için)
//
// Kazanç CSV'si: Play Console > Ödemeler/Raporlar > Kazanç raporları (aylık zip içinde CSV).
// Sipariş kimliği "Description" sütununda; abonelik yenilemeleri `GPA.x..0`, `GPA.x..1`.

const fs = require('fs');
const path = require('path');
const { ROOT, fail, openFirestore } = require('./ortak');

const { baseOrderId } = require(path.join(ROOT, 'functions', 'purchasePayments.js'));

// ─── Saf kısım (functions/scripts/test-purchase-payments.js test ediyor) ─────────────────

/** RFC 4180 CSV: tırnaklı alan, alan içi virgül/satır sonu, "" kaçışı, BOM, CRLF. */
function parseCsv(text) {
  const s = String(text || '').replace(/^﻿/, '');
  const rows = [];
  let row = [];
  let field = '';
  let quoted = false;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (quoted) {
      if (ch === '"' && s[i + 1] === '"') { field += '"'; i++; }
      else if (ch === '"') quoted = false;
      else field += ch;
    } else if (ch === '"') quoted = true;
    else if (ch === ',') { row.push(field); field = ''; }
    else if (ch === '\n' || ch === '\r') {
      if (ch === '\r' && s[i + 1] === '\n') i++;
      row.push(field); field = '';
      if (row.some((f) => f !== '')) rows.push(row);
      row = [];
    } else field += ch;
  }
  row.push(field);
  if (row.some((f) => f !== '')) rows.push(row);
  return rows;
}

/** "1,234.56" / "-12.3" / "12,5" → sayı; okunamazsa NaN. */
function parseAmount(raw) {
  let v = String(raw == null ? '' : raw).trim().replace(/\s/g, '');
  if (!v) return NaN;
  if (v.includes(',') && v.includes('.')) v = v.replace(/,/g, '');
  else if (v.includes(',')) v = v.replace(',', '.');
  return Number(v);
}

const toCents = (x) => Math.round(x * 100);

/**
 * Satırları siparişe göre toplar. Başlıklar büyük/küçük harf ve boşluk duyarsız eşleşir.
 * @returns { orders: Map<orderId, {orderId, netCents, currency, productId, types[]}>, currencies: Set, skipped }
 */
function earningsByOrder(rows) {
  if (!rows.length) throw new Error('CSV boş.');
  const norm = (h) => String(h).trim().toLowerCase().replace(/\s+/g, ' ');
  const header = rows[0].map(norm);
  const col = (...names) => {
    for (const n of names) { const i = header.indexOf(n); if (i >= 0) return i; }
    return -1;
  };
  const iDesc = col('description', 'order number', 'order id');
  const iAmount = col('amount (merchant currency)');
  const iCurrency = col('merchant currency');
  const iType = col('transaction type');
  const iProduct = col('product id', 'sku id');
  if (iDesc < 0 || iAmount < 0) {
    throw new Error(`Başlıkta "Description" ve "Amount (Merchant Currency)" bulunamadı: ${rows[0].join(' | ')}`);
  }
  const orders = new Map();
  const currencies = new Set();
  let skipped = 0;
  for (const r of rows.slice(1)) {
    const orderId = String(r[iDesc] || '').trim();
    const amount = parseAmount(r[iAmount]);
    if (!orderId || !Number.isFinite(amount)) { skipped++; continue; }
    const currency = iCurrency >= 0 ? String(r[iCurrency] || '').trim() : '';
    if (currency) currencies.add(currency);
    let o = orders.get(orderId);
    if (!o) {
      o = { orderId, netCents: 0, currency, productId: '', types: [] };
      orders.set(orderId, o);
    }
    o.netCents += toCents(amount);
    if (iProduct >= 0 && !o.productId) o.productId = String(r[iProduct] || '').trim();
    if (iType >= 0) o.types.push(String(r[iType] || '').trim());
  }
  return { orders, currencies, skipped };
}

/**
 * Siparişleri zincir/şubeye toplar.
 * @param orders earningsByOrder().orders
 * @param attribution Map<orderId, {chainId, courseId, classId, uid, via}> (eşleşmeyen yok)
 * @param courseNames Map<courseId, ad>
 * @param opts {pay, kesinti, zincir}
 */
function aggregate(orders, attribution, courseNames, opts) {
  const pay = opts.pay;
  const kesinti = opts.kesinti || 0;
  const groups = new Map(); // `${chainId}\t${courseId}` → grup
  const zincirsiz = { orders: 0, netCents: 0 };
  const eslesmeyen = { orders: 0, netCents: 0, ids: [] };
  const detay = [];
  for (const o of orders.values()) {
    const a = attribution.get(o.orderId);
    if (!a) {
      eslesmeyen.orders++; eslesmeyen.netCents += o.netCents; eslesmeyen.ids.push(o.orderId);
      detay.push({ ...o, durum: 'eşleşmeyen' });
      continue;
    }
    if (!a.chainId) {
      zincirsiz.orders++; zincirsiz.netCents += o.netCents;
      detay.push({ ...o, ...a, durum: 'zincirsiz' });
      continue;
    }
    if (opts.zincir && a.chainId !== opts.zincir) continue;
    const key = `${a.chainId}\t${a.courseId || ''}`;
    let g = groups.get(key);
    if (!g) {
      g = { chainId: a.chainId, courseId: a.courseId || '', courseName: courseNames.get(a.courseId) || '', orders: 0, netCents: 0 };
      groups.set(key, g);
    }
    g.orders++; g.netCents += o.netCents;
    detay.push({ ...o, ...a, durum: a.via === 'base' ? 'zincir (ilk siparişten)' : 'zincir' });
  }
  const finish = (g) => {
    const tabanCents = Math.round(g.netCents * (1 - kesinti));
    return { ...g, tabanCents, payCents: Math.round(tabanCents * pay) };
  };
  const subeler = [...groups.values()].map(finish)
    .sort((x, y) => x.chainId.localeCompare(y.chainId) || x.courseId.localeCompare(y.courseId));
  const zincirler = new Map();
  for (const s of subeler) {
    const z = zincirler.get(s.chainId) || { chainId: s.chainId, orders: 0, netCents: 0, tabanCents: 0, payCents: 0 };
    z.orders += s.orders; z.netCents += s.netCents; z.tabanCents += s.tabanCents; z.payCents += s.payCents;
    zincirler.set(s.chainId, z);
  }
  return { subeler, zincirler: [...zincirler.values()], zincirsiz, eslesmeyen, detay };
}

const money = (cents) => (cents / 100).toFixed(2);

function csvField(v) {
  const s = v == null ? '' : String(v);
  return /[",\n\r]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}
const csvLine = (arr) => arr.map(csvField).join(',');

// ─── Firestore ───────────────────────────────────────────────────────────────────────────

/** Önce sipariş kimliğiyle, bulunamazsa aynı baseOrderId'li kayıtla (yenileme) eşler. */
async function loadAttribution(db, orderIds) {
  const out = new Map();
  const pick = (d, via) => ({
    uid: d.uid || '', classId: d.classId || '', courseId: d.courseId || '', chainId: d.chainId || '', via,
  });
  const refs = orderIds.map((id) => db.collection('purchasePayments').doc(id.replace(/\//g, '_')));
  for (let i = 0; i < refs.length; i += 300) {
    const snaps = await db.getAll(...refs.slice(i, i + 300));
    snaps.forEach((s, k) => { if (s.exists) out.set(orderIds[i + k], pick(s.data(), 'order')); });
  }
  // Yedek: yenilemenin kaydı yoksa (ör. RTDN kaçtı) aynı aboneliğin en son kaydının atfı.
  const eksik = orderIds.filter((id) => !out.has(id));
  const bazlar = [...new Set(eksik.map(baseOrderId).filter(Boolean))];
  const bazAtif = new Map();
  for (let i = 0; i < bazlar.length; i += 30) {
    const snap = await db.collection('purchasePayments').where('baseOrderId', 'in', bazlar.slice(i, i + 30)).get();
    snap.docs.forEach((d) => {
      const v = d.data();
      const t = v.recordedAt && v.recordedAt.toMillis ? v.recordedAt.toMillis() : 0;
      const eski = bazAtif.get(v.baseOrderId);
      if (!eski || t > eski.t) bazAtif.set(v.baseOrderId, { t, a: pick(v, 'base') });
    });
  }
  eksik.forEach((id) => { const b = bazAtif.get(baseOrderId(id)); if (b) out.set(id, b.a); });
  return out;
}

function parseArgs(argv) {
  const out = { dosya: '', zincir: '', pay: 0.8, kesinti: 0 };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--zincir') out.zincir = (argv[++i] || '').trim();
    else if (a === '--pay') out.pay = Number(argv[++i]);
    else if (a === '--kesinti') out.kesinti = Number(argv[++i]);
    else if (a.startsWith('--')) fail(`Bilinmeyen seçenek: ${a}`);
    else if (!out.dosya) out.dosya = a;
    else fail(`Fazladan argüman: ${a}`);
  }
  if (!out.dosya) fail('Kazanç CSV dosyasının yolunu ver. Ör: node tools/kurs/zincir_gelir_raporu.js earnings_202611.csv');
  if (!fs.existsSync(out.dosya)) fail(`Dosya yok: ${out.dosya}`);
  if (!(out.pay > 0 && out.pay <= 1)) fail('--pay 0 ile 1 arasında olmalı (ör. 0.8)');
  if (!(out.kesinti >= 0 && out.kesinti < 1)) fail('--kesinti 0 ile 1 arasında olmalı (ör. 0.2)');
  return out;
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  const { orders, currencies, skipped } = earningsByOrder(parseCsv(fs.readFileSync(opts.dosya, 'utf8')));
  const birim = [...currencies].join('/') || '?';
  if (currencies.size > 1) console.log(`UYARI: birden fazla para birimi var (${birim}); toplamlar karışık.`);
  console.log(`${orders.size} sipariş okundu${skipped ? ` (${skipped} satır atlandı: kimlik ya da tutar yok)` : ''}. Para birimi: ${birim}`);

  const { db } = openFirestore();
  const attribution = await loadAttribution(db, [...orders.keys()]);
  const courseIds = [...new Set([...attribution.values()].map((a) => a.courseId).filter(Boolean))];
  const courseNames = new Map();
  if (courseIds.length) {
    const snaps = await db.getAll(...courseIds.map((id) => db.collection('courses').doc(id)));
    snaps.forEach((s) => courseNames.set(s.id, s.exists ? s.get('name') || '' : '(kurs silinmiş)'));
  }
  const r = aggregate(orders, attribution, courseNames, opts);

  const taban = opts.kesinti
    ? `net × (1 − ${opts.kesinti}) [kesinti sonrası]`
    : 'net (kesinti yok)';
  console.log(`\nPay tabanı: ${taban}; zincir payı: × ${opts.pay}${opts.zincir ? `; yalnızca zincir: ${opts.zincir}` : ''}\n`);
  for (const z of r.zincirler) {
    console.log(`ZİNCİR ${z.chainId}: ${z.orders} sipariş, net ${money(z.netCents)}, taban ${money(z.tabanCents)}, pay ${money(z.payCents)} ${birim}`);
    r.subeler.filter((s) => s.chainId === z.chainId).forEach((s) => console.log(
      `    ${s.courseId || '(kurssuz)'} "${s.courseName}": ${s.orders} sipariş, net ${money(s.netCents)}, pay ${money(s.payCents)}`));
  }
  if (!r.zincirler.length) console.log('Zincire bağlı sipariş yok.');
  console.log(`\nZincirsiz (defterde var, zincire bağlı değil): ${r.zincirsiz.orders} sipariş, net ${money(r.zincirsiz.netCents)}`);
  console.log(`Eşleşmeyen siparişler (defterde yok): ${r.eslesmeyen.orders} sipariş, net ${money(r.eslesmeyen.netCents)}`);
  r.eslesmeyen.ids.slice(0, 20).forEach((id) => console.log(`    ${id}`));
  if (r.eslesmeyen.ids.length > 20) console.log(`    … ve ${r.eslesmeyen.ids.length - 20} tane daha (sipariş CSV'sinde)`);

  const kok = opts.dosya.replace(/\.csv$/i, '');
  const ozet = [csvLine(['tur', 'chainId', 'courseId', 'kurs_adi', 'siparis', 'net', 'taban', 'pay', 'para_birimi', 'pay_orani', 'kesinti'])];
  r.zincirler.forEach((z) => ozet.push(csvLine(['zincir', z.chainId, '', '', z.orders, money(z.netCents), money(z.tabanCents), money(z.payCents), birim, opts.pay, opts.kesinti])));
  r.subeler.forEach((s) => ozet.push(csvLine(['sube', s.chainId, s.courseId, s.courseName, s.orders, money(s.netCents), money(s.tabanCents), money(s.payCents), birim, opts.pay, opts.kesinti])));
  ozet.push(csvLine(['zincirsiz', '', '', '', r.zincirsiz.orders, money(r.zincirsiz.netCents), '', '', birim, '', '']));
  ozet.push(csvLine(['eslesmeyen', '', '', '', r.eslesmeyen.orders, money(r.eslesmeyen.netCents), '', '', birim, '', '']));
  const siparis = [csvLine(['orderId', 'durum', 'chainId', 'courseId', 'classId', 'uid', 'productId', 'net', 'para_birimi', 'satir_turleri'])];
  r.detay.forEach((d) => siparis.push(csvLine([d.orderId, d.durum, d.chainId, d.courseId, d.classId, d.uid, d.productId, money(d.netCents), d.currency, d.types.join('|')])));
  fs.writeFileSync(`${kok}_zincir_ozet.csv`, `${ozet.join('\n')}\n`);
  fs.writeFileSync(`${kok}_zincir_siparis.csv`, `${siparis.join('\n')}\n`);
  console.log(`\nYazıldı:\n  ${kok}_zincir_ozet.csv\n  ${kok}_zincir_siparis.csv`);
}

module.exports = { parseCsv, parseAmount, earningsByOrder, aggregate };

if (require.main === module) main().catch((e) => fail(e.stack || e.message));
