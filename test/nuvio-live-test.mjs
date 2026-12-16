// Nuvio canlı TV (Stremio biçimli eklenti) üreticisi testi: node nuvio-live-test.mjs
// Geçici bir depo kopyasında tools/generate.mjs çalıştırılır; gerçek depoya dokunulmaz.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(here, '..');
let failed = 0;
async function t(name, fn) {
  try { await fn(); console.log('  ✓ ' + name); }
  catch (e) { failed++; console.log('  ✗ ' + name + '\n    ' + (e.message || e).split('\n').join('\n    ')); }
}

const M3U = `#EXTM3U
#EXTINF:-1 tvg-logo="https://img.test/a.png" group-title="Haber",Kanal A
#EXTVLCOPT:http-referrer=https://ref.test/
http://127.0.0.1:1/a/index.m3u8
#EXTINF:-1 group-title="Spor",Kanal B
http://127.0.0.1:1/b/live.m3u8|User-Agent=Deneme&Referer=https://b.test/
#EXTINF:-1 group-title="Haber",Kanal C
rtmp://yok.test/c
`;
const server = http.createServer((q, r) => { r.writeHead(200, { 'content-type': 'audio/x-mpegurl' }); r.end(M3U); });
await new Promise(res => server.listen(0, '127.0.0.1', res));
const base = 'http://127.0.0.1:' + server.address().port;

/** Geçici depo: tools + engine kopyalanır, test/node_modules bağlanır. */
function makeRepo(recipes) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pevek-live-'));
  fs.cpSync(path.join(root, 'tools'), path.join(dir, 'tools'), { recursive: true });
  fs.cpSync(path.join(root, 'engine'), path.join(dir, 'engine'), { recursive: true });
  fs.mkdirSync(path.join(dir, 'test'));
  fs.writeFileSync(path.join(dir, 'test', 'package.json'), '{"type":"module"}');
  fs.symlinkSync(path.join(here, 'node_modules'), path.join(dir, 'test', 'node_modules'), 'junction');
  fs.mkdirSync(path.join(dir, 'sites'));
  for (const r of recipes) fs.writeFileSync(path.join(dir, 'sites', r.id + '.json'), JSON.stringify(r));
  fs.writeFileSync(path.join(dir, 'pevek.json'), JSON.stringify({ repoName: 'Deneme Depo', description: 'd', author: 'ben' }));
  return dir;
}
// Eşzamansız çalıştırılmalı: aynı süreçteki deneme sunucusu yanıt verebilsin.
const gen = async (dir, ...args) => (await promisify(execFile)(process.execPath, [path.join(dir, 'tools', 'generate.mjs'), '--repo', 'ben/deneme', ...args], { cwd: dir, encoding: 'utf8' })).stdout;
const rj = p => JSON.parse(fs.readFileSync(p, 'utf8'));

const film = { schema: 1, id: 'film1', name: 'Film Sitesi', mainUrl: 'https://film.test', types: ['Movie'], search: { url: '{mainUrl}/?s={query}', item: 'a', title: '@text', href: '@href' } };
const canli = {
  schema: 1, id: 'kanallar', name: 'Kanallar', mainUrl: 'https://tv.test', types: ['Live'], m3u: base + '/list.m3u',
  mainPage: [{ name: 'Haber', item: 'Haber' }, { name: 'Spor', item: 'Spor' }],
};

console.log('Nuvio canlı TV testi');

await t('canlı tarif varsa nuvio-live üretilir ve JSON geçerlidir', async () => {
  const dir = makeRepo([film, canli]);
  const out = JSON.parse((await gen(dir)).replace(/^[\s\S]*?(?=\{\s*"repo")/, ''));
  assert.equal(out.nuvioLive.written, true, JSON.stringify(out.nuvioLive));
  const live = path.join(dir, 'dist', 'nuvio-live');
  const man = rj(path.join(live, 'manifest.json'));
  assert.equal(man.name, 'Deneme Depo Canlı TV');
  assert.deepEqual(man.types, ['tv']);
  assert.deepEqual(man.resources, ['catalog', 'meta', 'stream']);
  assert.equal(man.catalogs.length, 2);
  assert.equal(man.idPrefixes.length, 1);
  const prefix = man.idPrefixes[0];
  const cat = rj(path.join(live, 'catalog', 'tv', man.catalogs[0].id + '.json'));
  assert.equal(cat.metas.length, 1);
  assert.equal(cat.metas[0].name, 'Kanal A');
  assert.ok(cat.metas[0].id.startsWith(prefix));
  const id = cat.metas[0].id;
  const meta = rj(path.join(live, 'meta', 'tv', id + '.json')).meta;
  assert.equal(meta.type, 'tv');
  assert.equal(meta.posterShape, 'square');
  assert.equal(meta.poster, 'https://img.test/a.png');
  assert.deepEqual(meta.genres, ['Haber']);
  const st = rj(path.join(live, 'stream', 'tv', id + '.json')).streams[0];
  assert.equal(st.url, 'http://127.0.0.1:1/a/index.m3u8');
  assert.equal(st.behaviorHints.proxyHeaders.request.Referer, 'https://ref.test/');
  assert.ok(st.behaviorHints.proxyHeaders.request['User-Agent']);
  // ikinci grup: Referer ve User-Agent adresin parçasından gelir
  const idB = rj(path.join(live, 'catalog', 'tv', man.catalogs[1].id + '.json')).metas[0].id;
  const stB = rj(path.join(live, 'stream', 'tv', idB + '.json')).streams[0];
  assert.equal(stB.url, 'http://127.0.0.1:1/b/live.m3u8');
  assert.equal(stB.behaviorHints.proxyHeaders.request['User-Agent'], 'Deneme');
  assert.equal(stB.behaviorHints.proxyHeaders.request.Referer, 'https://b.test/');
  // var olan çıktılar yerinde
  for (const f of ['manifest.json', 'repo.json', 'README.md']) assert.ok(fs.existsSync(path.join(dir, 'dist', f)), f);
  assert.ok(fs.readFileSync(path.join(dir, 'dist', 'README.md'), 'utf8').includes('nuvio-live/manifest.json'));
  fs.rmSync(dir, { recursive: true, force: true });
});

await t('--live-only yalnız nuvio-live yazar, öbür çıktılara dokunmaz', async () => {
  const dir = makeRepo([film, canli]);
  await gen(dir);
  const before = fs.readFileSync(path.join(dir, 'dist', 'manifest.json'), 'utf8');
  fs.rmSync(path.join(dir, 'dist', 'nuvio-live'), { recursive: true });
  await gen(dir, '--live-only');
  assert.ok(fs.existsSync(path.join(dir, 'dist', 'nuvio-live', 'manifest.json')));
  assert.equal(fs.readFileSync(path.join(dir, 'dist', 'manifest.json'), 'utf8'), before);
  fs.rmSync(dir, { recursive: true, force: true });
});

await t('canlı tarif yoksa nuvio-live üretilmez, özet anahtarı eklenmez', async () => {
  const dir = makeRepo([film]);
  const out = await gen(dir);
  assert.equal(fs.existsSync(path.join(dir, 'dist', 'nuvio-live')), false);
  assert.equal(out.includes('nuvioLive'), false);
  assert.equal(fs.readFileSync(path.join(dir, 'dist', 'README.md'), 'utf8').includes('canlı TV'), false);
  fs.rmSync(dir, { recursive: true, force: true });
});

server.close();
if (failed) { console.log(failed + ' test başarısız'); process.exit(1); }
console.log('Nuvio canlı TV testleri geçti.');
