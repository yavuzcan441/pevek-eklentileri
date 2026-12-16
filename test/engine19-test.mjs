// Motor 19 özellikleri (JS motoru): links.chain, search.jsonVar, JSON anahtarları, load.url, düğme/anahtar/onclick oynatıcıları, sayfa AES'i.
import http from 'node:http';
import crypto from 'node:crypto';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
const cheerio = process.env.PEVEK_NUVIO_CHEERIO ? require('./nuvio-cheerio.cjs') : require('cheerio');
globalThis.CryptoJS = require('crypto-js');
const mod = require(path.join(here, '..', 'engine', 'nuvio', 'engine.js'));

// AES-CBC (anahtar SHA-256(parola)) ile sayfa içeriği
function aesPage(html, pass) {
  const key = crypto.createHash('sha256').update(pass).digest();
  const iv = crypto.randomBytes(16);
  const c = crypto.createCipheriv('aes-256-cbc', key, iv);
  return { enc: Buffer.concat([c.update(html, 'utf8'), c.final()]).toString('base64'), iv: iv.toString('base64') };
}
const aes = aesPage('<iframe src="https://player.example/embed/abc123"></iframe>', 'gizli-parola-1');

const seen = [];
const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  seen.push(req.method + ' ' + u.pathname + u.search + ' ' + (req.headers.origin || '') + '|' + (req.headers.referer || ''));
  const send = (t, type) => { res.writeHead(200, { 'Content-Type': type || 'text/html; charset=utf-8' }); res.end(t); };
  if (u.pathname === '/api/v/l') {
    if (req.headers.origin !== 'https://app.example') { res.writeHead(403); res.end('forbidden'); return; }
    return send(JSON.stringify({ servers: { a: 'tokA', b: 'tokB' } }), 'application/json');
  }
  if (u.pathname.startsWith('/api/v/tok')) return send(JSON.stringify({ sources: [{ url: 'https://cdn.example/' + u.pathname.slice(7) + '/master.m3u8' }] }), 'application/json');
  if (u.pathname === '/lig') return send('<html><script>var karsilasmalar = [{"Mac":"A - B","Logo":"https://x/l.png","URL":"https://x/a"},{Mac:\'C - D\',URL:\'https://x/c\',},];</script></html>');
  if (u.pathname === '/liste.json') return send(JSON.stringify([{ Mac: 'E - F', Logo: 'https://x/f.png', URL: 'https://x/e' }]), 'application/json');
  if (u.pathname === '/secure/titles/77') return send(JSON.stringify({ title: { name: 'Örnek Anime', description: 'Özet', poster: 'https://x/p.jpg', episodes: [{ name: 'Bölüm 1', url: '/izle/1' }, { name: 'Bölüm 2', url: '/izle/2' }] } }), 'application/json');
  if (u.pathname === '/btn') return send('<button data-player-url="https://v.example/embed/xyz">1</button><div onclick="loadFilmPlayer(this, \'https://o.example/p/1\')"></div><script>var d={"iframeUrl":"https://k.example/player/9"};</script>');
  if (u.pathname === '/enc') return send('<div id="encrypted-content" data-enc="' + aes.enc + '" data-iv="' + aes.iv + '"></div><script>const pass = "gizli-parola-1";</script>');
  if (u.pathname === '/api/tok') return send(JSON.stringify({ url: 'https://t.example/embed/' + u.searchParams.get('pid') }), 'application/json');
  if (u.pathname === '/tokbtn') return send('<button class="p" data-pid="55" data-sig="a b">x</button><script>function go(btn){var pid=btn.dataset.pid;var sig=btn.dataset.sig;fetch("/api/tok?pid=" + pid + "&s=" + encodeURIComponent(sig))\n.then(function(r){return r.json()});}</script>');
  res.writeHead(404); res.end('yok');
});
await new Promise(r => server.listen(0, '127.0.0.1', r));
const BASE = 'http://127.0.0.1:' + server.address().port;
const mk = (extra) => mod.createPevekEngine(Object.assign({
  schema: 1, id: 'm19', name: 'M19', mainUrl: BASE, types: ['Movie'],
  search: { url: '{mainUrl}/lig', item: '.pevek-item', title: 'a@text', href: 'a@href' },
}, extra), { cheerio, fetch });

let failed = 0;
async function t(name, fn) {
  try { await fn(); console.log('  ✓ ' + name); } catch (e) { failed++; console.log('  ✗ ' + name + '\n    ' + (e.message || e)); }
}
console.log('Motor 19 (JS)');

await t('links.chain: sunucu listesi → jeton → kaynak, Origin/Referer başlıklarıyla', async () => {
  const e = mk({ links: { headers: { Origin: 'https://app.example', Referer: 'https://app.example/' }, chainPage: '/film/(\\d+)', chain: [
    { url: '{mainUrl}/api/v/l?t=movie&i={g1}', list: 'servers[]' },
    { url: '{mainUrl}/api/v/{value}', result: 'sources[].url' } ] } });
  const r = await e.links(BASE + '/film/123');
  assert.deepEqual(r.streams.map(s => s.url).sort(), ['https://cdn.example/tokA/master.m3u8', 'https://cdn.example/tokB/master.m3u8']);
  assert.equal(r.streams[0].referer, 'https://app.example/');
  assert.equal(r.streams[0].headers.Origin, 'https://app.example');
  assert.ok(seen.some(s => s.includes('/api/v/l?t=movie&i=123')));
});
await t('search.jsonVar: betikteki dizi (tek tırnak, tırnaksız anahtar, büyük/küçük harf)', async () => {
  const e = mk({ search: { url: '{mainUrl}/lig', item: '.pevek-item', title: 'a@text', href: 'a@href', jsonVar: 'karsilasmalar' } });
  const items = await e.search('');
  assert.deepEqual(items.map(i => [i.title, i.url]), [['A - B', 'https://x/a'], ['C - D', 'https://x/c']]);
});
await t('JSON liste: Mac/URL/Logo adları', async () => {
  const e = mk({ search: { url: '{mainUrl}/liste.json', item: '.pevek-item', title: 'a@text', href: 'a@href', poster: 'img@src' } });
  const items = await e.search('');
  assert.deepEqual(items.map(i => [i.title, i.url, i.poster]), [['E - F', 'https://x/e', 'https://x/f.png']]);
});
await t('load.url: ayrıntı ve bölümler JSON uçtan', async () => {
  const e = mk({ load: { url: '{mainUrl}/secure/titles/{id}', title: '.title > .name@text', plot: '.title > .description@text',
    episodes: { item: 'div.episodes', name: '.name@text', href: 'a.url@href' } } });
  const d = await e.load(BASE + '/anime/77');
  assert.equal(d.title, 'Örnek Anime');
  assert.equal(d.plot, 'Özet');
  assert.deepEqual(d.episodes.map(x => x.name), ['Bölüm 1', 'Bölüm 2']);
});
await t('data-player-url, onclick işlevi ve "iframeUrl" anahtarı', async () => {
  const r = await mk({}).links(BASE + '/btn');
  const u = r.embeds.map(x => x.url);
  for (const w of ['https://v.example/embed/xyz', 'https://o.example/p/1', 'https://k.example/player/9']) assert.ok(u.includes(w), w + ' yok: ' + u);
});
await t('sayfanın kendi AES içeriği (data-enc + const pass)', async () => {
  const r = await mk({}).links(BASE + '/enc');
  assert.ok(r.embeds.map(x => x.url).includes('https://player.example/embed/abc123'));
});
await t('düğme niteliğiyle betikteki fetch uç noktası', async () => {
  const r = await mk({}).links(BASE + '/tokbtn');
  assert.ok(r.embeds.map(x => x.url).includes('https://t.example/embed/55'), JSON.stringify(r.embeds));
});
server.close();
console.log(failed ? failed + ' hata' : 'Motor 19 testleri geçti');
process.exit(failed ? 1 : 0);
