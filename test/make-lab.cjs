// Gömülü oynatıcı fikstürlerini üretir (bir kez çalıştırılır; çıktılar depoya eklenir).
const fs = require('fs');
const C = require('crypto-js');
function pack(src) {
  const words = []; src.replace(/\b\w+\b/g, w => { if (!words.includes(w)) words.push(w); return w; });
  const a = 36, e = n => (n < a ? '' : e(Math.floor(n / a))) + ((n = n % a) > 35 ? String.fromCharCode(n + 29) : n.toString(36));
  const p = src.replace(/\b\w+\b/g, w => e(words.indexOf(w))).replace(/'/g, "\\'");
  return "eval(function(p,a,c,k,e,d){e=function(c){return c.toString(36)};if(!''.replace(/^/,String)){while(c--){d[c.toString(a)]=k[c]||c.toString(a)}k=[function(e){return d[e]}];e=function(){return'\\\\w+'};c=1};while(c--){if(k[c]){p=p.replace(new RegExp('\\\\b'+e(c)+'\\\\b','g'),k[c])}}return p}('" + p + "'," + a + "," + words.length + ",'" + words.join('|') + "'.split('|'),0,{}))";
}
const page = (title, body) => `<!doctype html><html><head><title>${title}</title></head><body>\n${body}\n</body></html>\n`;
const dir = 'site/';
fs.writeFileSync(dir + 'lab-film.html', page('Lab Film', ['packed', 'aes', 'okru', 'fire', 'api'].map(n => `<iframe src="/embed/${n}/"></iframe>`).join('\n')));
fs.writeFileSync(dir + 'embed-packed.html', page('Packed', '<div id="v"></div><script>' + pack('var player=jwplayer("v");player.setup({file:"https://cdn.test/packed/master.m3u8",width:"100%"});') + '</script>'));
const secret = '<html><body><script>jwplayer("p").setup({ file: \'https://cdn.test/aes/index.m3u8\', type: "hls" });</script></body></html>';
const ct = C.AES.encrypt(secret, 'U2FsdGVkX1+gizliParola=').toString();
fs.writeFileSync(dir + 'embed-aes.html', page('AES', `<script>var bytes = CryptoJS.AES.decrypt("${ct}","U2FsdGVkX1+gizliParola=");document.write(bytes.toString(CryptoJS.enc.Utf8));</script>`));
const opts = JSON.stringify({ flashvars: { metadata: { hlsManifestUrl: 'https://vd1.cdn.test/video.m3u8?cmd=x&expires=1' } } }).replace('&expires', '\\u0026expires');
fs.writeFileSync(dir + 'embed-okru.html', page('OK', `<div data-module="OKVideo" data-options="${opts.replace(/&/g, '&amp;').replace(/"/g, '&quot;')}"></div>`));
fs.writeFileSync(dir + 'embed-fire.html', page('Fire', '<div id="player"></div><script>' + pack('function fireload(source){FirePlayer("abcdef0123456789abcdef01",{"skin":{"name":"alaska"},"tracks":[]},false)}fireload();') + '</script>'));
fs.writeFileSync(dir + 'embed-api.html', page('API', `<video id="v"></video><script>fetch("\\/api\\/videos\\/77\\/playback?g=1", { headers: { 'Accept': 'application/json' } }).then(r => r.json()).then(d => play(d.url));</script>`));
console.log('ok', ct.slice(0, 20));

// ---- 2. grup: CloudStream çözücülerinden öğrenilen yaygın oynatıcılar ----
fs.writeFileSync(dir + 'lab2-film.html', page('Lab Film 2', ['dood', 'tape', 'voe-yonlen', 'cx', 'hex', 'sibnet', 'mix'].map(n => `<iframe src="/embed/${n}/"></iframe>`).join('\n')));
fs.writeFileSync(dir + 'embed-dood.html', page('Dood 720p', `<script>$.get('/pass_md5/123-45-678/tok9abc', function(data){ play(data + makePlay()); });</script>`));
fs.writeFileSync(dir + 'embed-tape.html', page('Tape', `<div id="robotlink" style="display:none">/streamtape.com/get_video?id=0</div>\n<script>document.getElementById('norobotlink').innerHTML = 'x';\ndocument.getElementById('robotlink').innerHTML = '//cdn.test/get_v'+ ('xcdideo?id=1&expires=2&token=t').substring(1).substring(2);\n</script>`));
function voeEncode(obj) {
  const b1 = Buffer.from(JSON.stringify(obj)).toString('base64');
  const shifted = b1.split('').reverse().map(c => String.fromCharCode(c.charCodeAt(0) + 3)).join('');
  let b2 = Buffer.from(shifted, 'latin1').toString('base64');
  b2 = b2.slice(0, 10) + '@$' + b2.slice(10, 20) + '^^' + b2.slice(20);
  return b2.replace(/[A-Za-z]/g, c => { const b = c <= 'Z' ? 65 : 97; return String.fromCharCode((c.charCodeAt(0) - b + 13) % 26 + b); });
}
fs.writeFileSync(dir + 'embed-voe.html', page('Voe', `<script type="application/json">["${voeEncode({ source: 'https://cdn.test/voe/master.m3u8?t=1', title: 'x' })}"]</script>`));
fs.writeFileSync(dir + 'embed-cx.html', page('CX', `<script>window.openPlayer('cx77', '', 'video', 1);</script>`));
const hex = s => s.split('').map(c => '\\x' + c.charCodeAt(0).toString(16).padStart(2, '0')).join('');
fs.writeFileSync(dir + 'embed-hex.html', page('Hex', '<div id="v"></div><script>' + pack('jwplayer("v").setup({sources:[{"file": "' + hex('https://cdn.test/rv/m.m3u8') + '","label":"x"}]});') + '</script>'));
fs.writeFileSync(dir + 'embed-sibnet.html', page('Sibnet', `<script>player.src([{src: "/v/abc/123.mp4", type: "video/mp4"}]);</script>`));
fs.writeFileSync(dir + 'embed-mix.html', page('Mix', '<script>' + pack('MDCore.ref="x";MDCore.wurl="//cdn.test/mx/v.mp4?s=1";') + '</script>'));
console.log('lab2 ok');
