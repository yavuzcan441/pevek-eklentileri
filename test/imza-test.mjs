// İmza testi: node imza-test.mjs
// Geçici depo kopyasında üretir; görünür alanlarda imza var mı, sarmalayıcıdaki imza bozulunca getStreams boş mu döner.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { startServer } from './server.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(here, '..');
const require = createRequire(import.meta.url);
globalThis.CryptoJS = require('crypto-js');
const IMZA = 'Pêvek ile yapılmıştır';
let failed = 0;
async function t(name, fn) {
  try { await fn(); console.log('  ✓ ' + name); }
  catch (e) { failed++; console.log('  ✗ ' + name + '\n    ' + (e.message || e).split('\n').join('\n    ')); }
}

const server = await startServer(0);
const BASE = 'http://127.0.0.1:' + server.address().port;
const recipe = JSON.parse(fs.readFileSync(path.join(here, 'recipe.json'), 'utf8').split('{BASE}').join(BASE));
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pevek-imza-'));
fs.cpSync(path.join(root, 'tools'), path.join(dir, 'tools'), { recursive: true });
fs.cpSync(path.join(root, 'engine'), path.join(dir, 'engine'), { recursive: true });
fs.mkdirSync(path.join(dir, 'test'));
fs.writeFileSync(path.join(dir, 'test', 'package.json'), '{"type":"module"}');
fs.symlinkSync(path.join(here, 'node_modules'), path.join(dir, 'test', 'node_modules'), 'junction');
fs.mkdirSync(path.join(dir, 'sites'));
fs.writeFileSync(path.join(dir, 'sites', recipe.id + '.json'), JSON.stringify(recipe));
fs.mkdirSync(path.join(dir, 'bundles'));
fs.writeFileSync(path.join(dir, 'bundles', 'paket.json'), JSON.stringify({ id: 'paket', name: 'Paket', sites: [recipe.id] }));
fs.writeFileSync(path.join(dir, 'pevek.json'), JSON.stringify({ repoName: 'Deneme Depo', description: 'Deneme', author: 'ben', tmdbApiKey: 'test' }));
await promisify(execFile)(process.execPath, [path.join(dir, 'tools', 'generate.mjs'), '--repo', 'ben/deneme'], { cwd: dir, encoding: 'utf8' });

const rd = p => fs.readFileSync(path.join(dir, p), 'utf8');
console.log('İmza testi');

await t('görünür alanlarda imza var', () => {
  const man = JSON.parse(rd('dist/manifest.json'));
  assert.ok(man.description.endsWith(' · ' + IMZA));
  assert.ok(man.scrapers.length && man.scrapers.every(s => s.description.endsWith(' · ' + IMZA)));
  assert.ok(JSON.parse(rd('dist/repo.json')).description.endsWith(' · ' + IMZA));
  assert.ok(rd('dist/README.md').includes(IMZA));
  for (const m of fs.readdirSync(path.join(dir, 'generated'))) {
    const g = rd(`generated/${m}/build.gradle.kts`);
    assert.ok(/description = ".*Pêvek ile yapılmıştır"/.test(g), m);
  }
});

await t('CloudStream modülünde denetim dosyaları ve kapı var', () => {
  for (const m of fs.readdirSync(path.join(dir, 'generated'))) {
    const d = path.join(dir, 'generated', m, 'src', 'main', 'kotlin', 'com', 'pevek', m.toLowerCase());
    for (const f of ['PvSig.kt', 'PvSigned.kt', m + 'Plugin.kt']) assert.ok(fs.existsSync(path.join(d, f)), m + '/' + f);
    const plugin = fs.readFileSync(path.join(d, m + 'Plugin.kt'), 'utf8');
    assert.ok(plugin.includes('PvSig.ok(') && plugin.includes('PvSigned('));
  }
});

// Üretilmiş sağlayıcıyı Nuvio'nun yaptığı gibi yükle; TMDB'yi taklit et.
function fakeFetch(url, o) {
  if (String(url).includes('themoviedb') && String(url).includes('/find/')) {
    const body = { movie_results: [{ id: 1 }], tv_results: [] };
    return Promise.resolve({ url, json: async () => body, text: async () => JSON.stringify(body) });
  }
  if (String(url).includes('themoviedb')) {
    const body = { title: 'Örnek Film', original_title: 'Sample Movie', release_date: '2021-02-02' };
    return Promise.resolve({ url, json: async () => body, text: async () => JSON.stringify(body) });
  }
  return fetch(url, o);
}
const yukle = code => {
  const module = { exports: {} };
  new Function('module', 'exports', 'require', 'fetch', 'console', code)(module, module.exports, require, fakeFetch, { log() {} });
  return module.exports;
};
const dosya = path.join(dir, 'dist', 'providers', recipe.id + '.js');
const kod = fs.readFileSync(dosya, 'utf8');

await t('değişmemiş sağlayıcı normal akış döner ve adı "Pêvek" ile başlar', async () => {
  const s = await yukle(kod).getStreams('1', 'movie');
  assert.ok(s.length > 0);
  assert.ok(s.every(x => x.name.startsWith('Pêvek · ')), s[0].name);
});

await t('sarmalayıcıdaki imza metni değişirse boş döner', async () => {
  const bozuk = kod.replace(/var __pvA = \[(\d+)/, (m, n) => 'var __pvA = [' + (Number(n) ^ 1));
  assert.notEqual(bozuk, kod);
  assert.deepEqual(await yukle(bozuk).getStreams('1', 'movie'), []);
});

await t('imza parçası ya da sağlama silinirse / değişirse boş döner', async () => {
  const a = kod.replace(/var c = \[[\d,]+\];/, 'var c = [];');
  const b = kod.replace(/var __pvH = 0x[0-9A-F]+;/, 'var __pvH = 0x1;');
  const c = kod.replace(/__pvOk\(c, 0x[0-9A-F]+\)/, '__pvOk(c, 0x2)');
  for (const v of [a, b, c]) { assert.notEqual(v, kod); assert.deepEqual(await yukle(v).getStreams('1', 'movie'), []); }
});

server.close();
if (failed) { console.log(failed + ' test başarısız'); process.exit(1); }
console.log('Tüm imza testleri geçti.');
process.exit(0);
