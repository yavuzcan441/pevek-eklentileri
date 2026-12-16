// Motor 20 özellikleri (JS motoru): reklam öncesi (preroll) videosu akış sayılmaz, işlevle hesaplanan canlı oynatıcı anahtarı, Accept başlığı.
import http from 'node:http';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
const cheerio = process.env.PEVEK_NUVIO_CHEERIO ? require('./nuvio-cheerio.cjs') : require('cheerio');
globalThis.CryptoJS = require('crypto-js');
const mod = require(path.join(here, '..', 'engine', 'nuvio', 'engine.js'));

const seen = [];
let BASE = '';
const LIVE = '#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:100\n#EXTINF:6,\nseg100.ts\n#EXTINF:6,\nseg101.ts\n';
const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  seen.push({ path: u.pathname, accept: req.headers.accept || '' });
  const send = (t, type) => { res.writeHead(200, { 'Content-Type': type || 'text/html; charset=utf-8' }); res.end(t); };
  if (u.pathname === '/pre') return send('<html><body><div id="custom_preroll_ad"><video id="custom_preroll_video" src="' + BASE + '/reklam/hitbet.mp4"></video></div>'
    + '<video id="oynatici"><source src="' + BASE + '/film/asil.mp4" type="video/mp4"></video>'
    + '<script>var ads=[{video:"' + BASE + '/reklam/betoffice.mp4",click:"https://t.example/x"}];</script></body></html>');
  if (u.pathname === '/canli') return send('<html><body><div id="playerArea-ntv"></div><script src="/chunk/page.js"></script></body></html>');
  if (u.pathname === '/chunk/page.js') return send('let r="' + BASE + '/live-player/js/build.js",n=()=>"test.local"!==location.hostname,'
    + 'l=e=>({site:(e=>!e&&n()||"star"===e&&n()?"NtvSporStar":"ntv"!==e||n()?"ntv"===e&&n()?"NtvSporNtv":"NtvSporStarTest":"NtvSporNtvTest")(e),playerId:"playerArea-".concat(e),env:"production"});'
    + 'function i(){new LiveBroadcastPlayer((0,l.n)("ntv"))}', 'application/javascript');
  if (u.pathname === '/live-player/js/build.js') return send('var T={NtvSporStar:{development:"' + BASE + '/s/star.m3u8",production:"' + BASE + '/s/star.m3u8"},'
    + 'NtvSporNtv:{development:"' + BASE + '/s/dev.m3u8",production:"' + BASE + '/s/ntv.m3u8"},NtvSporNtvTest:{development:"' + BASE + '/s/test.m3u8",production:"' + BASE + '/s/test.m3u8"}};', 'application/javascript');
  if (u.pathname.startsWith('/s/')) return send(LIVE, 'application/vnd.apple.mpegurl');
  if (u.pathname.endsWith('.mp4')) { res.writeHead(200, { 'Content-Type': 'video/mp4' }); res.end('x'); return; }
  res.writeHead(404); res.end('yok');
});
await new Promise(r => server.listen(0, '127.0.0.1', r));
BASE = 'http://127.0.0.1:' + server.address().port;
const mk = (extra) => mod.createPevekEngine(Object.assign({
  schema: 1, id: 'm20', name: 'M20', mainUrl: BASE, types: ['Movie'],
  search: { url: '{mainUrl}/x', item: '.pevek-item', title: 'a@text', href: 'a@href' },
}, extra), { cheerio, fetch });

let failed = 0;
async function t(name, fn) {
  try { await fn(); console.log('  ✓ ' + name); } catch (e) { failed++; console.log('  ✗ ' + name + '\n    ' + (e.message || e)); }
}
console.log('Motor 20 (JS)');

await t('reklam öncesi kutudaki video ve betikteki {video,click} kaydı akış sayılmaz', async () => {
  const r = await mk({}).links(BASE + '/pre');
  assert.deepEqual(r.streams.map(s => s.url), [BASE + '/film/asil.mp4']);
});
await t('canlı oynatıcı anahtarı işlevle hesaplanıyor: playerArea-ntv → NtvSporNtv (deneme anahtarları elenir)', async () => {
  const r = await mk({}).links(BASE + '/canli');
  assert.deepEqual(r.streams.map(s => s.url), [BASE + '/s/ntv.m3u8']);
});
await t('istekler Accept başlığıyla gider', async () => {
  assert.ok(seen.length > 0 && seen.every(s => s.accept === '*/*'), JSON.stringify(seen.filter(s => s.accept !== '*/*')));
});
server.close();
console.log(failed ? failed + ' hata' : 'Motor 20 testleri geçti');
process.exit(failed ? 1 : 0);
