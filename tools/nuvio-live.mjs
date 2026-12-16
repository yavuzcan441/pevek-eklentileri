// Pêvek: canlı TV tariflerinden Stremio biçiminde statik Nuvio eklentisi (dist/nuvio-live/) üretir.
// Nuvio sağlayıcıyla (scraper) canlı TV gösteremez ama Stremio biçimli eklentiyle (katalog/meta/akış) gösterebilir.
// Kanal listesi ve akış adresleri derleme anında engine/nuvio/engine.js ile çıkarılır (motor yalnız OKUNUR).
// Canlı tarif yoksa ya da hiçbir kanalın akışı çözülemezse hiçbir şey yazılmaz.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { imzali, KISA } from './imza.mjs';
import { createRequire } from 'node:module';

const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
const MAX_PER_SITE = 500;
const PARALLEL = 8;
const FETCH_TIMEOUT_MS = 15000;
const CHANNEL_TIMEOUT_MS = 40000;

/** Tarif canlı mı: türlerde Live var ya da kanal listesi (m3u) tanımlı. Nuvio kapatılmış siteler dışarıda kalır. */
export const isLiveRecipe = r => !!r && !(r.nuvio && r.nuvio.enabled === false) && (!!r.m3u || (r.types || []).includes('Live'));

const short = s => crypto.createHash('sha1').update(String(s)).digest('hex').slice(0, 8);
const slug = s => String(s).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');
const hostOf = u => (/^https?:\/\/([^\/:?#]+)/.exec(u) || [])[1]?.replace(/^www\./, '') || '';
const withTimeout = (p, ms) => new Promise((res, rej) => {
  const t = setTimeout(() => rej(new Error('zaman aşımı')), ms);
  p.then(v => { clearTimeout(t); res(v); }, e => { clearTimeout(t); rej(e); });
});

/** cheerio'yu test/ ya da kök node_modules'ten bulur; yoksa null. */
function loadCheerio(root) {
  for (const base of [path.join(root, 'test', 'package.json'), path.join(root, 'package.json')]) {
    try { return createRequire(base)('cheerio'); } catch { /* sıradakini dene */ }
  }
  return null;
}

async function pool(items, n, fn) {
  let i = 0;
  await Promise.all(Array.from({ length: Math.min(n, items.length) }, async () => {
    while (i < items.length) { const k = i++; await fn(items[k], k); }
  }));
}

/**
 * @returns {Promise<{written:boolean, reason?:string, channels?:number, skipped?:number, catalogs?:number}>}
 */
export async function buildNuvioLive({ root, recipes, cfg, owner, repoName, distDir, log = console.log }) {
  const live = recipes.filter(isLiveRecipe);
  if (!live.length) return { written: false, reason: 'canlı tarif yok' };
  const cheerio = loadCheerio(root);
  if (!cheerio) {
    log('Nuvio canlı TV atlandı: cheerio bulunamadı (test/ içinde "npm install" gerekir).');
    return { written: false, reason: 'cheerio yok' };
  }
  try { globalThis.CryptoJS ||= createRequire(path.join(root, 'test', 'package.json'))('crypto-js'); } catch { /* gerekmeyebilir */ }
  const engineMod = createRequire(import.meta.url)(path.join(root, 'engine', 'nuvio', 'engine.js'));
  const doFetch = (u, o) => fetch(u, Object.assign({}, o, { signal: AbortSignal.timeout(FETCH_TIMEOUT_MS) }));

  const prefix = 'pvk' + short(`${owner}/${repoName}`).slice(0, 6) + '-';
  const catalogs = [];       // manifest.catalogs
  const catalogMetas = {};   // katalog kimliği -> [{...}]
  const metas = {};          // kanal kimliği -> meta
  const streams = {};        // kanal kimliği -> stream nesnesi
  let skipped = 0;

  for (const r of live) {
    const engine = engineMod.createPevekEngine(r, { cheerio, fetch: doFetch, budget: { until: 0 } });
    // Gruplar: ana sayfa satırları; hiç yoksa (kanal listesi) tüm liste tek grup olur
    const rules = (r.mainPage || []).map((m, i) => ({ index: i, name: m.name || r.name }));
    const groups = [];
    if (rules.length) {
      for (const g of rules) {
        try { groups.push({ name: g.name, items: await withTimeout(engine.mainPage(g.index, 1), CHANNEL_TIMEOUT_MS) }); }
        catch (e) { log(`  ${r.id}/${g.name}: liste okunamadı (${e.message})`); }
      }
    } else if (r.m3u) {
      try { groups.push({ name: r.name, items: await withTimeout(engine.search(''), CHANNEL_TIMEOUT_MS) }); }
      catch (e) { log(`  ${r.id}: liste okunamadı (${e.message})`); }
    }

    // Aynı kanal birden çok grupta olabilir: tek kayıt, türler birleşir
    const byUrl = new Map();
    groups.forEach((g, gi) => {
      for (const it of g.items || []) {
        if (!it || !it.url || !it.title) continue;
        let c = byUrl.get(it.url);
        if (!c) {
          if (byUrl.size >= MAX_PER_SITE) continue;
          c = { it, genres: [], groups: [] };
          byUrl.set(it.url, c);
        }
        if (!c.genres.includes(g.name)) c.genres.push(g.name);
        c.groups.push(gi);
        if (!c.it.poster && it.poster) c.it.poster = it.poster;
      }
    });

    const list = [...byUrl.values()];
    const resolved = new Map();
    await pool(list, PARALLEL, async c => {
      try {
        const res = await withTimeout(engine.links(c.it.url), CHANNEL_TIMEOUT_MS);
        const st = (res.streams || []).find(s => /^https?:/i.test(s.url));
        if (st) resolved.set(c, st); else skipped++;
      } catch { skipped++; }
    });

    const used = new Set();
    for (const c of list) {
      const st = resolved.get(c);
      if (!st) continue;
      let id = prefix + slug(r.id) + '-' + short(c.it.url.split('#')[0] + '|' + c.it.title);
      if (used.has(id)) id += '-' + used.size;
      used.add(id);
      const poster = c.it.poster && /^https?:/i.test(c.it.poster) ? c.it.poster : undefined;
      const meta = { id, type: 'tv', name: c.it.title, posterShape: 'square', genres: c.genres };
      if (poster) { meta.poster = poster; meta.logo = poster; }
      metas[id] = meta;
      const ref = st.referer || String(r.mainUrl).trim().replace(/\/+$/, '') + '/';
      const req = Object.assign({ 'Referer': ref, 'User-Agent': UA }, st.headers || {});
      streams[id] = {
        streams: [{
          url: st.url,
          name: KISA + ' · ' + r.name,
          title: c.it.title + '\n' + hostOf(st.url),
          behaviorHints: { notWebReady: true, proxyHeaders: { request: req } },
        }],
      };
      c.id = id;
    }

    // Katalog: grup başına bir tane (grup yoksa site başına bir tane)
    groups.forEach((g, gi) => {
      const items = list.filter(c => c.id && c.groups.includes(gi));
      if (!items.length) return;
      const catId = prefix + slug(r.id) + '-' + gi;
      const label = rules.length > 1 || groups.length > 1 ? `${r.name} · ${g.name}` : r.name;
      catalogs.push({ type: 'tv', id: catId, name: label });
      catalogMetas[catId] = items.map(c => {
        const m = metas[c.id];
        const o = { id: m.id, type: 'tv', name: m.name, posterShape: 'square', genres: m.genres };
        if (m.poster) o.poster = m.poster;
        return o;
      });
    });
  }

  const channels = Object.keys(metas).length;
  if (!channels) {
    log(`Nuvio canlı TV: ${skipped} kanalın akışı çözülemedi, klasör yazılmadı.`);
    return { written: false, reason: 'akış çözülemedi', channels: 0, skipped };
  }

  const out = path.join(distDir, 'nuvio-live');
  fs.rmSync(out, { recursive: true, force: true });
  const write = (rel, obj) => {
    const p = path.join(out, rel);
    fs.mkdirSync(path.dirname(p), { recursive: true });
    fs.writeFileSync(p, JSON.stringify(obj, null, 2));
  };
  const now = new Date();
  write('manifest.json', {
    id: `pevek.live.${slug(owner)}.${slug(repoName)}`,
    version: `${now.getUTCFullYear()}.${now.getUTCMonth() + 1}.${now.getUTCDate()}`,
    name: `${cfg.repoName} Canlı TV`,
    description: imzali(`${cfg.description} — canlı kanallar (akış adresleri düzenli yenilenir)`),
    resources: ['catalog', 'meta', 'stream'],
    types: ['tv'],
    idPrefixes: [prefix],
    catalogs,
    behaviorHints: { configurable: false },
  });
  for (const [id, list] of Object.entries(catalogMetas)) write(`catalog/tv/${id}.json`, { metas: list });
  for (const [id, m] of Object.entries(metas)) {
    write(`meta/tv/${id}.json`, { meta: m });
    write(`stream/tv/${id}.json`, streams[id]);
  }
  log(`Nuvio canlı TV: ${channels} kanal, ${catalogs.length} katalog, ${skipped} kanal atlandı.`);
  return { written: true, channels, skipped, catalogs: catalogs.length };
}
