// Motor 21: kullanıcının kendi hesabıyla giriş (tarifte "auth"), JS motoru. Gerçek siteye gidilmez; fikstür sunucusu kullanılır.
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

const USER = 'kullanici@ornek.test', PASS = 'par"ola\\123&=';
const seen = [];
let PORT = 0;
const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  let body = '';
  req.on('data', c => { body += c; });
  req.on('end', () => {
    const host = (req.headers.host || '').split(':')[0];
    seen.push({ host, path: u.pathname, cookie: req.headers.cookie || '', auth: req.headers.authorization || '' });
    const send = (code, t, type, extra) => { res.writeHead(code, Object.assign({ 'Content-Type': type || 'text/html; charset=utf-8' }, extra || {})); res.end(t); };
    if (u.pathname === '/api/auth/login' && req.method === 'POST') {
      let j = {};
      try { j = JSON.parse(body); } catch (e) { return send(400, '{"error":"json"}', 'application/json'); }
      if (j.email === USER && j.password === PASS) return send(200, '{"ok":true}', 'application/json', { 'Set-Cookie': ['sid=OTURUM1; Path=/; HttpOnly', 'tema=koyu; Path=/'] });
      return send(401, '{"error":"hatali"}', 'application/json');
    }
    if (u.pathname === '/api/token' && req.method === 'POST') {
      const f = new URLSearchParams(body);
      if (f.get('u') === USER && f.get('p') === PASS) return send(200, '{"data":{"token":"T0K3N"}}', 'application/json');
      return send(401, '{"error":"hatali"}', 'application/json');
    }
    if (u.pathname === '/film') {
      if (!/sid=OTURUM1/.test(req.headers.cookie || '')) return send(401, '{"error":"Oturum gerekli"}', 'application/json');
      return send(200, '<html><body><video src="/medya/film.mp4"></video><iframe src="http://localhost:' + PORT + '/dis"></iframe></body></html>');
    }
    if (u.pathname === '/filmj') {
      if (req.headers.authorization !== 'Bearer T0K3N') return send(401, 'yok');
      return send(200, '<html><body><video src="/medya/jeton.mp4"></video></body></html>');
    }
    if (u.pathname === '/dis') return send(200, '<html><body><video src="/medya/dis.mp4"></video></body></html>');
    if (u.pathname.endsWith('.mp4')) return send(200, 'x', 'video/mp4');
    send(404, 'yok');
  });
});
await new Promise(r => server.listen(0, '127.0.0.1', r));
PORT = server.address().port;
const BASE = 'http://127.0.0.1:' + PORT;
const mk = (extra, settings) => mod.createPevekEngine(Object.assign({
  schema: 1, id: 'a21', name: 'A21', mainUrl: BASE, types: ['Movie'],
  search: { url: '{mainUrl}/x', item: '.pevek-item', title: 'a@text', href: 'a@href' },
}, extra), { cheerio, fetch, settings });

let failed = 0;
async function t(name, fn) {
  try { await fn(); console.log('  ✓ ' + name); } catch (e) { failed++; console.log('  ✗ ' + name + '\n    ' + (e.message || e)); }
}
console.log('Motor 21 (JS): kullanıcının kendi hesabıyla giriş');
const AUTH = { loginUrl: '{mainUrl}/api/auth/login', method: 'POST', body: '{"email":"{user}","password":"{pass}"}', check: '"ok"\\s*:\\s*true' };

await t('yer tutucular: JSON gövdede kaçış, form gövdede adres kodlaması', () => {
  assert.equal(mod.pevekAuthFill('{"p":"{pass}"}', 'a', 'x"y\\z'), '{"p":"x\\"y\\\\z"}');
  assert.equal(mod.pevekAuthFill('u={user}&p={pass}', 'a@b', 'x&y='), 'u=a%40b&p=x%26y%3D');
  assert.equal(mod.pevekMergeCookies('a=1; b=2', 'b=3; c=4'), 'a=1; b=3; c=4');
});
await t('Nuvio ayar alanları: yalnız auth varsa döner, şifre alanı isPassword', () => {
  assert.deepEqual(mod.pevekAuthSettings({ name: 'X' }), []);
  const f = mod.pevekAuthSettings({ name: 'X', auth: AUTH });
  assert.ok(f.some(x => x.type === 'text' && x.key === 'pevekUser'));
  assert.ok(f.some(x => x.type === 'text' && x.key === 'pevekPass' && x.isPassword === true));
});
await t('oturum yokken oynatma sayfası 401 verir, akış çıkmaz', async () => {
  const r = await mk({ auth: AUTH }, {}).links(BASE + '/film');
  assert.deepEqual(r.streams, []);
});
await t('doğru bilgilerle giriş: çerez alınır ve sonraki istekle akış çıkar', async () => {
  const r = await mk({ auth: AUTH }, { pevekUser: USER, pevekPass: PASS }).links(BASE + '/film');
  assert.equal(r.streams.map(s => s.url)[0], BASE + '/medya/film.mp4');
});
await t('yanlış şifre: giriş reddedilir, akış çıkmaz', async () => {
  const e = mk({ auth: AUTH }, {});
  const l = await e.login(USER, 'yanlis');
  assert.equal(l.ok, false);
  assert.match(l.message, /yanlış/);
  const r = await mk({ auth: AUTH }, { pevekUser: USER, pevekPass: 'yanlis' }).links(BASE + '/film');
  assert.deepEqual(r.streams, []);
});
await t('oturum çerezi üçüncü taraf alan adına gönderilmez', async () => {
  seen.length = 0;
  await mk({ auth: AUTH }, { pevekUser: USER, pevekPass: PASS }).links(BASE + '/film');
  const dis = seen.filter(s => s.host === 'localhost');
  assert.ok(dis.length > 0, 'dış çerçeve istenmedi');
  assert.ok(dis.every(s => !s.cookie), JSON.stringify(dis));
  assert.ok(seen.filter(s => s.host === '127.0.0.1' && s.path === '/film').every(s => /sid=OTURUM1/.test(s.cookie)));
});
await t('jeton girişi: tokenPath + tokenHeader ile Authorization eklenir (form gövde)', async () => {
  const rule = { loginUrl: '{mainUrl}/api/token', body: 'u={user}&p={pass}', tokenPath: 'data.token' };
  const r = await mk({ auth: rule }, { pevekUser: USER, pevekPass: PASS }).links(BASE + '/filmj');
  assert.deepEqual(r.streams.map(s => s.url), [BASE + '/medya/jeton.mp4']);
});
await t('auth olmayan tarif: ayarda bilgi olsa bile giriş isteği atılmaz', async () => {
  seen.length = 0;
  await mk({}, { pevekUser: USER, pevekPass: PASS }).links(BASE + '/dis');
  assert.ok(seen.every(s => s.path !== '/api/auth/login'));
});
server.close();
console.log(failed ? failed + ' hata' : 'Motor 21 (JS) testleri geçti');
process.exit(failed ? 1 : 0);
