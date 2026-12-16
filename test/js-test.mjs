// JS motoru (engine.js) testi: fikstür sitesinde arama, ayrıntı, bağlantı ve Nuvio akışı.
import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { startServer } from './server.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
// PEVEK_NUVIO_CHEERIO=1: Nuvio'nun kısıtlı cheerio taklidiyle çalış
const cheerio = process.env.PEVEK_NUVIO_CHEERIO ? require('./nuvio-cheerio.cjs') : require('cheerio');
globalThis.CryptoJS = require('crypto-js'); // Nuvio bunu kendisi sağlar
const enginePath = process.argv[2] ? path.resolve(process.argv[2]) : path.join(here, '..', 'engine', 'nuvio', 'engine.js');

const server = await startServer(0);
const BASE = 'http://127.0.0.1:' + server.address().port;
const sub = s => JSON.parse(JSON.stringify(s).split('{BASE}').join(BASE));
const recipe = sub(JSON.parse(fs.readFileSync(path.join(here, 'recipe.json'), 'utf8')));
const exp = sub(JSON.parse(fs.readFileSync(path.join(here, 'expected.json'), 'utf8')));

let failed = 0;
async function t(name, fn) {
  try { await fn(); console.log('  ✓ ' + name); }
  catch (e) { failed++; console.log('  ✗ ' + name + '\n    ' + (e.message || e).split('\n').join('\n    ')); }
}

let mod;
if (process.argv[2]) {
  // Üretilmiş Nuvio sağlayıcısını Nuvio'nun yaptığı gibi sarmalayarak yükle.
  const code = fs.readFileSync(enginePath, 'utf8');
  const module = { exports: {} };
  new Function('module', 'exports', 'require', 'fetch', 'console', code)(module, module.exports, require, fetch, console);
  mod = module.exports;
  console.log('Üretilmiş sağlayıcı: ' + path.basename(enginePath));
  await t('getStreams fonksiyonu dışa aktarılıyor', () => assert.equal(typeof mod.getStreams, 'function'));
} else {
  mod = require(enginePath);
  const engine = mod.createPevekEngine(recipe, { cheerio, fetch });
  console.log('JS motoru: ' + BASE);

  await t('adres çözümleme', () => exp.abs.forEach(([b, r, want]) => assert.equal(mod.pevekAbs(b, r), want)));
  await t('arama', async () => {
    const items = await engine.search(exp.search.query);
    assert.deepEqual(items.map(i => ({ title: i.title, url: i.url, poster: i.poster, year: i.year })), exp.search.items);
  });
  await t('film ayrıntısı', async () => {
    const d = await engine.load(exp.film.url);
    assert.equal(d.title, exp.film.title);
    assert.equal(d.poster, exp.film.poster);
    assert.equal(d.plot, exp.film.plot);
    assert.equal(d.year, exp.film.year);
    assert.deepEqual(d.tags, exp.film.tags);
    assert.deepEqual(d.episodes, []);
  });
  await t('film bağlantıları', async () => {
    const r = await engine.links(exp.film.url);
    assert.deepEqual(r.streams.map(s => s.url), exp.film.streams);
    assert.deepEqual(r.embeds.map(e => e.url), exp.film.embeds);
  });
  await t('dizi bölümleri (sezon sayfaları dahil)', async () => {
    const d = await engine.load(exp.dizi.url);
    assert.equal(d.title, exp.dizi.title);
    assert.deepEqual(d.episodes.map(e => ({ season: e.season, episode: e.episode, url: e.url })), exp.dizi.episodes);
  });
  await t('bölüm bağlantıları (alternatif + iframe + kaçışlı JSON)', async () => {
    const r = await engine.links(exp.dizi.episodes[0].url);
    assert.deepEqual(r.streams.map(s => s.url), exp.dizi.episodeStreams);
    assert.deepEqual(r.embeds.map(e => e.url), exp.dizi.episodeEmbeds);
  });
  await t('AJAX oynatıcı (DooPlay)', async () => {
    const r = await engine.links(exp.ajaxFilm.url);
    assert.deepEqual(r.streams.map(s => s.url), exp.ajaxFilm.streams);
    assert.deepEqual(r.embeds.map(e => e.url), exp.ajaxFilm.embeds);
  });
  await t('base64 ile gizli oynatıcı + uzantısız akış yoklama', async () => {
    const r = await engine.links(exp.hiddenFilm.url);
    assert.deepEqual(r.streams.map(s => s.url), exp.hiddenFilm.streams);
    assert.deepEqual(r.streams.map(s => !!s.m3u8), exp.hiddenFilm.m3u8);
    assert.deepEqual(r.embeds.map(e => e.url), exp.hiddenFilm.embeds);
  });
  await t('gömülü oynatıcılar: paketli JS, AES, ok.ru, FirePlayer, oynatma API', async () => {
    const r = await engine.links(exp.labFilm.url);
    assert.deepEqual(r.streams.map(s => s.url), exp.labFilm.streams);
  });
  await t('yaygın oynatıcılar: Dood, StreamTape, Voe (yönlendirme), ContentX, \\x, Sibnet, MixDrop', async () => {
    const r = await engine.links(exp.labFilm2.url);
    assert.deepEqual(r.streams.map(s => s.url.replace(/~[A-Za-z0-9]{10}\?/, '~RANDOM10?')), exp.labFilm2.streams);
  });
  await t('zengin ayrıntı: schema.org, puan, süre, oyuncu, fragman, benzerler', async () => {
    const f = exp.richFilm, d = await engine.load(f.url);
    assert.equal(d.title, f.title); assert.equal(d.year, f.year); assert.deepEqual(d.tags, f.tags);
    assert.equal(d.plot, f.plot); assert.equal(d.duration, f.duration); assert.equal(d.rating, f.rating);
    assert.deepEqual(d.actors, f.actors); assert.equal(d.trailer, f.trailer);
    assert.deepEqual(d.recommendations.map(x => [x.title, x.url, x.poster]), f.recommendations);
  });
  for (const k of ['fetchSearch', 'jsonSearch', 'tmdbSearch', 'tmdbItemUrl']) {
    await t('arama: ' + (k === 'fetchSearch' ? 'özel başlık + JSON içinde HTML' : 'düz JSON API kartları'), async () => {
      const e2 = mod.createPevekEngine(Object.assign({}, recipe, { search: exp[k].rule }), { cheerio, fetch });
      assert.deepEqual(await e2.search('x'), exp[k].items);
    });
  }
  await t('base64 kaynak listesi (option value)', async () => {
    const r = await engine.links(exp.mirrorFilm.url);
    assert.deepEqual(r.embeds.map(e => e.url), exp.mirrorFilm.embeds);
  });
  await t('ayrı izleme sayfası ("Watch now" düğmesi)', async () => {
    const r = await engine.links(exp.watchFilm.url);
    assert.deepEqual(r.embeds.map(e => e.url), exp.watchFilm.embeds);
  });
  await t('reklam kartları: bahis/casino, sponsorlu, başka alan adı, banner (gif, boyut) elenir; "Casino Royale" kalır', async () => {
    const e2 = mod.createPevekEngine(Object.assign({}, recipe, { search: exp.adCards.rule }), { cheerio, fetch });
    assert.deepEqual(await e2.search('x'), exp.adCards.items);
  });
  await t('kanal logosu: afiş seçicisi yokken karttaki ilk anlamlı görsel (arka plan, srcset, alt, source)', async () => {
    const e2 = mod.createPevekEngine(Object.assign({}, recipe, { types: ['Live'], search: exp.logoCards.rule }), { cheerio, fetch });
    assert.deepEqual(await e2.search(''), exp.logoCards.items);
  });
  await t('alan adı akrabalığı (alt alan adı, co.uk, IP)', () => exp.sameSite.forEach(([a, b, want]) => assert.equal(mod.pevekSameSite(a, b), want, a + ' ' + b)));
  await t('reklam oynatıcı/akış: ağ, boyut, ad, VAST, şüpheli sona; fragman (JSON-LD, çevre) oynatıcı değil', async () => {
    const r = await engine.links(exp.adFilm.url);
    assert.deepEqual(r.streams.map(s => s.url), exp.adFilm.streams);
    assert.deepEqual(r.embeds.map(e => e.url), exp.adFilm.embeds);
    const o = await engine.links(exp.adFilm.onlyAd.url);
    assert.deepEqual(o.streams.map(s => s.url), exp.adFilm.onlyAd.streams);
    assert.deepEqual(o.embeds.map(s => s.url), exp.adFilm.onlyAd.embeds);
  });
  await t('tembel çerçeve (about:blank + data-litespeed-src), anahtarsız base64 adres dizisi, doğrudan HLS kart adresi', async () => {
    const f = exp.lazyFilm, r = await engine.links(f.url);
    assert.deepEqual(r.streams.map(s => s.url), f.streams);
    assert.deepEqual(r.embeds.map(e => e.url), f.embeds);
    const d = await engine.links(f.directHls.url);
    assert.deepEqual(d.streams.map(s => s.url), f.directHls.streams);
    assert.deepEqual(d.embeds, []);
    // Reklam gibi adlanan HLS adresi doğrudan yayın sayılmaz
    assert.deepEqual((await engine.links(f.directHls.adUrl)).streams, []);
  });
  await t('oynatıcı seçimi: links.prefer sırası ve links.only', async () => {
    const f = exp.preferFilm, mk = only => mod.createPevekEngine(Object.assign({}, recipe, { links: Object.assign({}, recipe.links, { prefer: f.prefer, only }) }), { cheerio, fetch });
    const b = await engine.links(f.url);
    assert.deepEqual(b.streams.map(s => s.url), f.baseStreams);
    assert.deepEqual(b.embeds.map(s => s.url), f.baseEmbeds);
    const p = await mk(false).links(f.url);
    assert.deepEqual(p.streams.map(s => s.url), f.streams);
    assert.deepEqual(p.embeds.map(s => s.url), f.embeds);
    const o = await mk(true).links(f.url);
    assert.deepEqual(o.streams.map(s => s.url), f.onlyStreams);
    assert.deepEqual(o.embeds.map(s => s.url), f.onlyEmbeds);
  });
  await t('Next.js oynatma API\'si: sources kimliği + betikteki fetch adresi + JSON POST; fragman elenir', async () => {
    const r = await engine.links(exp.kediFilm.url);
    assert.deepEqual(r.streams.map(s => s.url), exp.kediFilm.streams);
    assert.deepEqual(r.embeds.map(s => s.url), exp.kediFilm.embeds);
  });
  await t('M3U kanal listesi: arama, gruplar, logo, başlıklar, akış', async () => {
    const m = exp.m3u;
    const e2 = mod.createPevekEngine(Object.assign({}, recipe, { types: ['Live'], m3u: '{mainUrl}/liste.m3u', mainPage: m.mainPage }), { cheerio, fetch });
    assert.deepEqual(await e2.search('kanal'), m.search);
    assert.deepEqual((await e2.search('trt spor')).map(i => i.title), m.trtTitles);
    for (let i = 0; i < m.mainPage.length; i++) assert.deepEqual((await e2.mainPage(i, 1)).map(x => x.title), m.rows[i]);
    assert.deepEqual(await e2.mainPage(0, 2), []);
    for (const l of m.links) {
      const r = await e2.links(l.item + (l.item.includes('#') ? '&' : '#') + 'pevekAd=Ad&x=1');
      assert.deepEqual(r.streams.map(s => ({ url: s.url, referer: s.referer || null, headers: s.headers })), l.streams);
    }
  });
  await t('oynatıcı çözücüleri: ContentX kapısı, CloseLoad/Rapid/dc_, bePlayer AES, Vixolity, TRsTX, VideoSeyred, OkRu, MailRu', async () => {
    const f = exp.resolvers.coz, r = await engine.links(f.url);
    assert.deepEqual(r.streams.map(s => s.url).sort(), f.streams.slice().sort());
    assert.deepEqual(r.embeds.map(s => s.url).sort(), f.embeds.slice().sort());
  });
  await t('oynatıcı çözücüleri: getVideo, SetPlay, pilavyer, StreamCore, VideoPlays, ROYAL, Vidmoly /w/, PixelDrain, DiziBox king/moly', async () => {
    const f = exp.resolvers.coz2, r = await engine.links(f.url);
    assert.deepEqual(r.streams.map(s => s.url).sort(), f.streams.slice().sort());
    assert.deepEqual(r.embeds.map(s => s.url).sort(), f.embeds.slice().sort());
  });
  await t('oynatıcı çözücüleri: akışla Referer/Origin/Cookie başlıkları', async () => {
    const all = (await engine.links(exp.resolvers.coz.url)).streams.concat((await engine.links(exp.resolvers.coz2.url)).streams);
    for (const [u, w] of Object.entries(exp.resolvers.headers)) {
      const s = all.find(x => x.url === u);
      assert.ok(s, u);
      assert.equal(s.referer, w.referer, u);
      assert.deepEqual(s.headers, w.headers, u);
    }
  });
  await t('oynatıcı çözücüleri: scx (rot13+atob) ve ilkpartkod gizli çerçeveleri; SetFilmIzle AJAX', async () => {
    for (const k of ['coz3', 'scx', 'pdata', 'setfilm', 'coz4', 'yeni', 'nonce', 'coz5', 'coz6', 'coz7']) {
      // nonce: sayfa betiğindeki nonce ve onclick bağımsız değişkenleri için AJAX yer tutucuları
      const eng = k !== 'nonce' ? engine : mod.createPevekEngine(Object.assign({}, recipe, { links: Object.assign({}, recipe.links, { ajax: recipe.links.ajax.concat([{
        item: '.sources .dilv[onclick]', url: '{mainUrl}/wp-admin/admin-ajax.php', method: 'POST',
        body: 'action=get_video_url&nonce={nonce}&post_id={@onclick:1}&player_name={@onclick:2}&part_key=', result: 'data.url' }]) }) }), { cheerio, fetch });
      const f = exp.resolvers[k], r = await eng.links(f.url);
      assert.deepEqual(r.streams.map(s => s.url).sort(), f.streams.slice().sort(), k);
      assert.deepEqual(r.embeds.map(s => s.url).sort(), f.embeds.slice().sort(), k);
    }
  });
  await t('motor 18 çözücüleri: oynatloload, vidrame, ok.ru /dk, Vidmoly kapısı, VidHide links, turbovid/turboviplay, Abyss; akışla Referer/Origin', async () => {
    const r = await engine.links(exp.resolvers.coz5.url);
    for (const [u, w] of Object.entries(exp.resolvers.headers18)) {
      const s = r.streams.find(x => x.url === u);
      assert.ok(s, u);
      assert.equal(s.referer, w.referer, u);
      assert.deepEqual(s.headers, w.headers, u);
    }
  });
  await t('ilkel çözücüler: AES-CTR, vidrame XOR, Abyss jetonu', () => {
    const key = mod.pevekAscii('0123456789abcdef0123456789abcdef'), iv = key.slice(0, 16), data = mod.pevekUtf8('Merhaba dünya, bu 40 baytlık bir sınama!!');
    const enc = mod.pevekAesCtr(key, iv, data);
    assert.equal(mod.pevekHex(enc), crypto.createCipheriv('aes-256-ctr', Buffer.from(key), Buffer.from(iv)).update(Buffer.from(data)).toString('hex'));
    assert.deepEqual(mod.pevekAesCtr(key, iv, enc), data);
    // Abyss jetonu: Node crypto ile bağımsız hesap (tohum rakamlarının sayısal değerleri → MD5 onaltılığı → AES-CTR → çift base64, dolgusuz)
    const k2 = Buffer.from(crypto.createHash('md5').update(Buffer.from([...'1080000'].map(Number))).digest('hex'), 'ascii');
    const t1 = crypto.createCipheriv('aes-256-ctr', k2, k2.subarray(0, 16)).update(Buffer.from('/mp4/x/3/1080000?v=s')).toString('base64').replace(/=+$/, '');
    assert.equal(mod.pevekAbyssToken('1080000', '/mp4/x/3/1080000?v=s'), Buffer.from(t1).toString('base64').replace(/=+$/, ''));
    assert.equal(mod.pevekVidrame([14, 89, 34, 91, 17, 33, 55, 152, 143, 169, 234, 159, 198, 188, 241, 19, 1, 33, 38, 76, 117, 120, 195, 153, 171, 247, 144, 222, 233, 246, 88], 'k3y'), 'https://cdn.test/vr/master.m3u8');
  });
  await t('arama: search.base = "site" (başka alan adından gelen liste, göreli bağlantılar mainUrl\'e göre)', async () => {
    const f = exp.siteBase;
    for (const [key, want] of [['default', f.default], ['site', f.site]]) {
      const rule = key === 'site' ? Object.assign({}, f.rule, { base: 'site' }) : f.rule;
      const e2 = mod.createPevekEngine(Object.assign({}, recipe, { mainUrl: f.mainUrl, search: rule }), { cheerio, fetch });
      assert.deepEqual(await e2.search(''), want, key);
    }
  });
  await t('canlı yayın şablonu (TRGoals/InatTV): kanal kartı, auth.php, usertoken/pl başlıkları', async () => {
    const f = exp.resolvers.live, e2 = mod.createPevekEngine(Object.assign({}, recipe, { types: ['Live'], search: f.rule }), { cheerio, fetch });
    const items = await e2.search('');
    assert.deepEqual(items.map(i => [i.title, i.url, i.poster]), f.items);
    for (let i = 0; i < items.length; i++) {
      const r = await e2.links(items[i].url);
      assert.deepEqual(r.streams.map(s => ({ url: s.url, referer: s.referer, headers: s.headers })), f.streams[i]);
    }
  });
  await t('ilkel çözücüler: SHA-256, MD5, AES-CBC, ContentX kapısı', () => {
    const c = require('node:crypto');
    for (const n of [0, 3, 55, 56, 64, 130]) {
      const b = c.randomBytes(n), w = mod.pevekSha256Words([...b]), g = Buffer.alloc(32);
      w.forEach((x, i) => g.writeUInt32BE(x, i * 4));
      assert.ok(g.equals(c.createHash('sha256').update(b).digest()), 'sha256 ' + n);
      assert.ok(Buffer.from(mod.pevekMd5([...b])).equals(c.createHash('md5').update(b).digest()), 'md5 ' + n);
    }
    const key = c.randomBytes(32), iv = c.randomBytes(16), pt = c.randomBytes(77), ci = c.createCipheriv('aes-256-cbc', key, iv);
    assert.ok(Buffer.from(mod.pevekAesCbc([...key], [...iv], [...Buffer.concat([ci.update(pt), ci.final()])])).equals(pt));
    assert.equal(mod.pevekNpGate('', 'abc', 8) != null, true);
    // (h(…)[6]>>>20)===0 biçimli kapı işlevi
    const page = 'window.NP_GATE=function(_xs,_xky){var _t=String.fromCharCode(57,45,115);for(var _u=0;_u<1e8;_u++){var _b=_u.toString(10);if((_xky(_xs+\':\'+_t+\':\'+_b)[6]>>>20)===0)return _b;}return "";};';
    const gp = mod.pevekNpGate(page, 'zz', 12);
    assert.equal(c.createHash('sha256').update('zz:9-s:' + gp).digest().readUInt32BE(24) >>> 20, 0);
  });
  await t('süre bütçesi dolunca hata vermeden boş döner (Nuvio 60 sn sınırı)', async () => {
    const p = mod.createPevekProvider(recipe, { cheerio, fetch: fakeFetch, tmdbApiKey: 'test', budgetMs: -1 });
    const t0 = Date.now();
    const r = await p.getStreams('1399', 'tv', 1, 1);
    assert.ok(Array.isArray(r) && r.length === 0);
    assert.ok(Date.now() - t0 < 5000);
  });
  mod = mod.createPevekProvider(recipe, { cheerio, fetch: fakeFetch, tmdbApiKey: 'test' });
}

// TMDB'yi taklit eden fetch: Nuvio akışını uçtan uca dener.
function fakeFetch(url, o) {
  if (String(url).includes('themoviedb') && String(url).includes('/find/')) {
    // IMDb → TMDB çevirisi (Nuvio, Cinemeta içeriğinde "tt…" kimliği gönderir)
    const body = String(url).includes('/find/tt0000002') ? { movie_results: [], tv_results: [{ id: 2 }] } : { movie_results: [{ id: 1 }], tv_results: [] };
    return Promise.resolve({ url, json: async () => body, text: async () => JSON.stringify(body) });
  }
  if (String(url).includes('themoviedb')) {
    const isTv = String(url).includes('/tv/');
    const body = isTv
      ? { name: 'Örnek Dizi', original_name: 'Sample Show', first_air_date: '2019-04-01' }
      : { title: 'Örnek Film', original_title: 'Sample Movie', release_date: '2021-02-02' };
    return Promise.resolve({ url, json: async () => body, text: async () => JSON.stringify(body) });
  }
  return fetch(url, o);
}

if (!process.argv[2]) {
  await t('Nuvio getStreams: film', async () => {
    const s = await mod.getStreams('1', 'movie');
    assert.deepEqual(s.map(x => x.url), exp.film.streams);
    assert.equal(s[0].headers.Referer.startsWith(BASE), true);
  });
  await t('Nuvio getStreams: dizi S1E1', async () => {
    const s = await mod.getStreams('2', 'tv', 1, 1);
    assert.deepEqual(s.map(x => x.url), exp.dizi.episodeStreams);
  });
  await t('Nuvio getStreams: IMDb kimliği (tt…) ve "series" türü', async () => {
    assert.deepEqual((await mod.getStreams('tt0000001', 'movie')).map(x => x.url), exp.film.streams);
    assert.deepEqual((await mod.getStreams('tt0000002', 'series', 1, 1)).map(x => x.url), exp.dizi.episodeStreams);
  });
  await t('Nuvio getStreams: olmayan bölüm boş döner', async () => {
    assert.deepEqual(await mod.getStreams('2', 'tv', 9, 9), []);
  });
}

server.close();
if (failed) { console.log(failed + ' test başarısız'); process.exit(1); }
console.log('Tüm JS testleri geçti.');
