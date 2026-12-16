// Fikstür sitesi: hem JS hem Kotlin testleri bunu kullanır. Kullanım: node server.mjs [port]
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const dir = path.join(path.dirname(fileURLToPath(import.meta.url)), 'site');
const routes = [
  [/^\/page\/\d+\/$/, 'home.html'],
  [/^\/film\/ornek-film\/$/, 'film.html'],
  [/^\/embed\/abc$/, 'embed-abc.html'],
  [/^\/embed\/xyz$/, 'embed-xyz.html'],
  [/^\/dizi\/ornek-dizi\/$/, 'dizi.html'],
  [/^\/dizi\/ornek-dizi\/sezon-2\/$/, 'sezon2.html'],
  [/^\/dizi\/ornek-dizi\/sezon-\d+\/bolum-\d+\/$/, 'bolum.html'],
  [/^\/alt\/2\/$/, 'alt2.html'],
  [/^\/film\/ajax-film\/$/, 'ajax-film.html'],
  [/^\/film\/gizli-film\/$/, 'gizli-film.html'],
  [/^\/film\/izleme-film\/$/, 'izleme-film.html'],
  [/^\/watch\/99\/$/, 'watch-99.html'],
  [/^\/film\/lab-film\/$/, 'lab-film.html'],
  [/^\/film\/zengin-film\/$/, 'zengin-film.html'],
  [/^\/film\/ayna-film\/$/, 'ayna-film.html'],
  [/^\/embed\/packed\/$/, 'embed-packed.html'],
  [/^\/embed\/aes\/$/, 'embed-aes.html'],
  [/^\/embed\/okru\/$/, 'embed-okru.html'],
  [/^\/embed\/fire\/$/, 'embed-fire.html'],
  [/^\/embed\/api\/$/, 'embed-api.html'],
  [/^\/embed\/dood\/$/, 'embed-dood.html'],
  [/^\/embed\/tape\/$/, 'embed-tape.html'],
  [/^\/embed\/voe\/$/, 'embed-voe.html'],
  [/^\/embed\/cx\/$/, 'embed-cx.html'],
  [/^\/embed\/hex\/$/, 'embed-hex.html'],
  [/^\/embed\/sibnet\/$/, 'embed-sibnet.html'],
  [/^\/embed\/mix\/$/, 'embed-mix.html'],
  [/^\/film\/lab2-film\/$/, 'lab2-film.html'],
  [/^\/liste\/reklam\/$/, 'reklam-liste.html'],
  [/^\/kanallar\/$/, 'logo-liste.html'],
  [/^\/film\/reklam-film\/$/, 'reklam-film.html'],
  [/^\/film\/coklu-film\/$/, 'coklu-film.html'],
  [/^\/film\/reklam-tek\/$/, 'reklam-tek.html'],
  [/^\/film\/tembel-film\/$/, 'tembel-film.html'],
  [/^\/film\/kedi-film\/$/, 'kedi-film.html'],
  [/^\/chunks\/player\.js$/, 'player-chunk.js'],
  [/^\/film\/coz-film\/$/, 'coz-film.html'],
  [/^\/film\/coz2-film\/$/, 'coz2-film.html'],
  [/^\/film\/coz3-film\/$/, 'coz3-film.html'],
  [/^\/film\/scx-film\/$/, 'film-scx.html'],
  [/^\/film\/pdata-film\/$/, 'film-pdata.html'],
  [/^\/film\/setfilm\/$/, 'film-setfilm.html'],
  [/^\/canli\/$/, 'canli.html'],
  [/^\/film\/coz4-film\/$/, 'film-coz4.html'],
  [/^\/liste\/gorece\/$/, 'gorece-liste.html'],
  [/^\/embed\/fsp\/$/, 'embed-fsp.html'],
  [/^\/assets\/pw\.js$/, 'pw.js'],
  [/^\/embed\/np\/$/, 'embed-np.html'],
  [/^\/embed\/close\/$/, 'embed-close.html'],
  [/^\/embed\/be\/$/, 'embed-be.html'],
  [/^\/embed\/behls\/$/, 'embed-behls.html'],
  [/^\/embed\/var\/$/, 'embed-var.html'],
  [/^\/film\/nonce\/$/, 'film-nonce.html'],
  [/^\/film\/yeni\/$/, 'film-yeni.html'],
  [/^\/embed\/vix\/$/, 'embed-vix.html'],
  [/^\/embed\/trstx\/$/, 'embed-trstx.html'],
  [/^\/embed\/sey123456$/, 'embed-seyred.html'],
  [/^\/embed\/okru2\/$/, 'embed-okru2.html'],
  [/^\/video\/embed\/123$/, 'embed-mailru.html'],
  [/^\/video\/hash123abc$/, 'embed-getvideo.html'],
  [/^\/embed\/hps\/$/, 'embed-hps.html'],
  [/^\/embed\/setplay\/$/, 'embed-setplay.html'],
  [/^\/embed\/pilav\/$/, 'embed-pilav.html'],
  [/^\/embed\/core\/$/, 'embed-score.html'],
  [/^\/embed\/vp\/$/, 'embed-vp.html'],
  [/^\/embed\/royal\/$/, 'embed-royal.html'],
  [/^\/u\/pxl12345$/, 'embed-pixel.html'],
  [/^\/film\/coz5-film\/$/, 'coz5-film.html'],
  [/^\/film\/coz6-film\/$/, 'coz6-film.html'],
  [/^\/film\/coz7-film\/$/, 'coz7-film.html'],
  [/^\/embed\/ultra\/xk1234567$/, 'embed-ultra.html'],
  [/^\/vr\/ab12cd34$/, 'embed-vidrame.html'],
  [/^\/videoembed\/12345678$/, 'embed-okru3.html'],
  [/^\/e\/vhide0001$/, 'embed-vidhide.html'],
  [/^\/embed\/turbovid\/tv0001$/, 'embed-turbovid.html'],
  [/^\/t\/turbo01$/, 'embed-turboplay.html'],
  [/^\/embed\/abyss\/ab0001$/, 'embed-abyss.html'],
  [/^\/player\/oynat\/a1b2c3d4e5$/, 'embed-jwoynat.html'],
  [/^\/embed\/dizipod\/1$/, 'embed-dizipod.html'],
];
const sha1w = s => crypto.createHash('sha256').update(s).digest().readUInt32BE(4);

export function startServer(port = 0) {
  const server = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    if (u.pathname === '/api/stream/') {
      res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl' });
      res.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n/api/stream/720.m3u8\n');
      return;
    }
    if (u.pathname === '/api/videos/77/playback') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ node: 'a', url: 'https://cdn.test/api/77/master.m3u8?token=1', expires: 1 }).split('/').join('\\/'));
      return;
    }
    if (req.method === 'POST' && u.pathname === '/player/index.php' && u.searchParams.get('data') === 'hps00001') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end('{"hls":"true","videoSource":"https:\\/\\/cdn.test\\/hps\\/v.txt","securedLink":"https:\\/\\/cdn.test\\/hps\\/m.m3u8"}');
      return;
    }
    if (req.method === 'POST' && u.pathname === '/player/index.php' && u.searchParams.get('do') === 'getVideo') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(u.searchParams.get('data') === 'abcdef0123456789abcdef01'
        ? '{"hls":true,"videoSource":"https:\\/\\/cdn.test\\/fire\\/master.txt","securedLink":"https:\\/\\/cdn.test\\/fire\\/master.m3u8?md5=x"}'
        : '{}');
      return;
    }
    if (u.pathname.startsWith('/pass_md5/')) {
      res.writeHead(200, { 'Content-Type': 'text/plain' });
      res.end('https://cdn.test/dood/abc~');
      return;
    }
    if (u.pathname === '/source2.php' && u.searchParams.get('v') === 'cx77') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end('{"playlist":[{"sources":[{"file":"https:\\/\\/cdn.test\\/cx\\/77.m3u8","type":"hls"}]}]}');
      return;
    }
    // ---- motor 18 çözücü fikstürleri
    if (u.pathname === '/api/video-bilgi/xk1234567') {
      // oynatloload: jeton ve Referer doğrulanır
      if (u.searchParams.get('eauth') !== 'dG9rZW4+/x=' || !String(req.headers.referer || '').includes('/embed/ultra/xk1234567')) { res.writeHead(403); res.end('{}'); return; }
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ src: 'https://cdn.test/ultra/master.m3u8?token=1', sources: [{ file: 'https://cdn.test/ultra/480p/index.m3u8?token=1' }] }));
      return;
    }
    if (req.method === 'POST' && u.pathname === '/dk') {
      let b = '';
      req.on('data', c => b += c);
      req.on('end', () => {
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(b === 'cmd=videoPlayerMetadata&mid=12345678'
          ? JSON.stringify({ hlsManifestUrl: 'https://cdn.test/ok/master.m3u8', videos: [{ name: 'sd', url: 'https://cdn.test/ok/sd.mp4' }, { name: 'hd', url: '//cdn.test/ok/hd.mp4' }, { name: 'dash', url: 'https://cdn.test/ok/x.mp4' }] })
          : '{}');
      });
      return;
    }
    if (u.pathname === '/embed-vmolyabc123.html') {
      // Vidmoly .to kapısı: ilk istek "Loading…" + çerez; çerezle gelen ikinci istek asıl sayfa
      const withCookie = String(req.headers.cookie || '').includes('sid=gate77');
      if (!withCookie || !u.searchParams.has('ch')) {
        res.writeHead(200, { 'Content-Type': 'text/html', 'Set-Cookie': 'sid=gate77; Path=/; HttpOnly' });
        res.end("<html><head><title>Loading...</title></head><body><script>window.location.replace('http://" + req.headers.host + "/embed-vmolyabc123.html?ch=1&sid=gate77');</script></body></html>");
        return;
      }
      res.writeHead(200, { 'Content-Type': 'text/html' });
      res.end(fs.readFileSync(path.join(dir, 'embed-vidmoly.html'), 'utf8'));
      return;
    }
    if (u.pathname === '/api/cucked/juice_key') { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end('{"juice":"juiceKey9"}'); return; }
    if (u.pathname === '/api/cucked/the_juice/') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(u.searchParams.get('ak9') === 'xx77' ? '{"data":"02011d1316714a565a0e1b4717003811564d085a0402163f000b1707461c5b"}' : '{}');
      return;
    }
    if (u.pathname === '/wp/wp-admin/admin-ajax.php' && u.searchParams.get('action') === 'get_episode_player') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(u.searchParams.get('post_id') === '321'
        ? JSON.stringify({ success: true, data: '<iframe src="http://' + req.headers.host + '/embed/dizipod/1" allowfullscreen></iframe>' })
        : '{"success":false,"data":"Post ID eksik"}');
      return;
    }
    if (u.pathname === '/webtv/secure') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ Success: true, Url: u.searchParams.get('url') + (u.searchParams.get('url').includes('?') ? '&' : '?') + 'st=abc&e=1' }).split('/').join('\\/'));
      return;
    }
    // ---- oynatıcı çözücü fikstürleri
    if (u.pathname === '/nm.php') {
      // ContentX kapısı: p, "p-|n|p" SHA-256'sının 2. sözcüğü & 1023 == 0 olmalı
      const p = u.searchParams.get('p');
      if (p == null || (sha1w('p-|k7Qz|' + p) & 1023) !== 0) { res.writeHead(404); res.end('kanıt yok'); return; }
      res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl' });
      res.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000\n/nm/720.m3u8\n');
      return;
    }
    if (req.method === 'POST' && u.pathname === '/playlist/abc.json') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end('[{"title":"x","file":"/skip"},{"title":"TR","file":"/k1"},{"title":"EN","file":"/k2"}]');
      return;
    }
    if (req.method === 'POST' && /^\/playlist\/k[12]\.txt$/.test(u.pathname)) { res.writeHead(200); res.end('https://cdn.test/trstx/' + u.pathname.slice(10, 12) + '.m3u8'); return; }
    if (u.pathname === '/playlist/sey123456.json') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end('[{"sources":[{"file":"https://cdn.test/sey/v.m3u8","type":"hls"}],"tracks":[]}]');
      return;
    }
    if (u.pathname === '/+/video/meta/123') {
      res.writeHead(200, { 'Content-Type': 'application/json', 'Set-Cookie': 'video_key=vk77; path=/' });
      res.end('{"videos":[{"url":"//cdn.test/mail/480.mp4","key":"480p"}]}');
      return;
    }
    if (u.pathname === '/api/file/pxl12345') { res.writeHead(200, { 'Content-Type': 'video/mp4' }); res.end(Buffer.from([0, 0, 0, 24, 102, 116, 121, 112])); return; }
    if (req.method === 'POST' && u.pathname === '/video/hash123abc' && u.searchParams.get('do') === 'getVideo') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end('{"videoSources":[{"file":"https://cdn.test/gv/low.m3u8","label":"l"},{"file":"https://cdn.test/gv/high.m3u8","label":"h"}]}');
      return;
    }
    if (u.pathname === '/api/videos/77/token') { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end('{"token":"tk1"}'); return; }
    if (u.pathname === '/manifests/x/master.txt') {
      // FastPlay: X-Sp kanıtı olmadan liste verilmez
      if (!req.headers['x-sp'] || !/^\d+\.[a-z0-9]+\.[0-9a-f]+$/.test(req.headers['x-sp'])) { res.writeHead(404); res.end('kanıt yok'); return; }
      res.writeHead(200, { 'Content-Type': 'text/plain' });
      res.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000\n/manifests/x/720.txt\n');
      return;
    }
    if (u.pathname === '/api/tmdb') {
      // TMDB biçimli JSON: adres alanı yok; id + media_type, göreli poster_path
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ page: 1, results: [
        { id: 603, media_type: 'movie', title: 'Matrix', poster_path: '/abc.jpg', release_date: '1999-03-30' },
        { id: 1396, media_type: 'tv', name: 'Kırılma', backdrop_path: '/def.jpg', first_air_date: '2008-01-20' },
        { id: 9, media_type: 'person', name: 'Kişi' },
        { id: 5, title: 'Tür yok' },
        { title: 'Gömülü', embedUrl: 'https://player.test/e/gomulu' },
      ] }));
      return;
    }
    if (u.pathname === '/dom.json') { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end('{"baseurl":"https://cdn.test/royal"}'); return; }
    if (/^\/embed-[a-z0-9]+\.html$/.test(u.pathname)) {
      // Vidmoly: iframe gezinti başlığı olmadan boş sayfa
      if (req.headers['sec-fetch-dest'] !== 'iframe') { res.writeHead(200, { 'Content-Type': 'text/html' }); res.end('<html></html>'); return; }
      res.writeHead(200, { 'Content-Type': 'text/html' });
      res.end(fs.readFileSync(path.join(dir, 'embed-moly.html')));
      return;
    }
    if (u.pathname === '/player/king/king.php' || u.pathname === '/player/moly/moly.php') {
      // DiziBox: wmode=opaque ve çerezler olmadan geçilmez
      const ck = req.headers.cookie || '';
      if (u.searchParams.get('wmode') !== 'opaque' || !ck.includes('LockUser=true') || !ck.includes('isTrustedUser=true')) { res.writeHead(403); res.end('yasak'); return; }
      res.writeHead(200, { 'Content-Type': 'text/html' });
      res.end(fs.readFileSync(path.join(dir, u.pathname.includes('king') ? 'player-king.html' : 'player-moly.html')));
      return;
    }
    if (req.method === 'POST' && u.pathname === '/auth.php') {
      let b = '';
      req.on('data', c => b += c);
      req.on('end', () => {
        const p = new URLSearchParams(b);
        res.writeHead(200, { 'Content-Type': 'application/json' });
        const id = p.get('channel') || p.get('id');
        res.end(id ? JSON.stringify({ URL: 'http://' + req.headers.host + '/live/' + id + '.m3u8', TOKEN: 'tok-' + id }) : '{"ERROR":"yok"}');
      });
      return;
    }
    if (/^\/live\/[a-z0-9]+\.m3u8$/.test(u.pathname)) {
      const id = u.pathname.slice(6, -5);
      if (req.headers.usertoken !== 'tok-' + id || req.headers.pl !== 'TG') { res.writeHead(403); res.end('jeton yok'); return; }
      res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl' });
      res.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=1280x720\n/live/' + id + '/720.m3u8\n');
      return;
    }
    if (u.pathname === '/liste.m3u') {
      res.writeHead(200, { 'Content-Type': 'audio/x-mpegurl' });
      res.end(fs.readFileSync(path.join(dir, 'liste.m3u')));
      return;
    }
    if (u.pathname === '/api/tag/12') {
      // Reklam etiketi: VAST XML akış değildir
      res.writeHead(200, { 'Content-Type': 'text/xml' });
      res.end('<?xml version="1.0" encoding="UTF-8"?><VAST version="3.0"><Ad id="1"><InLine><Creatives/></InLine></Ad></VAST>');
      return;
    }
    if (req.method === 'POST' && u.pathname === '/api/movies/777/play') {
      // Next.js tipi oynatma API'si: JSON gövde {"sourceId": "…"}
      let body = '';
      req.on('data', c => body += c);
      req.on('end', () => {
        let id = null;
        try { id = JSON.parse(body).sourceId; } catch (e) { }
        const ok = (req.headers['content-type'] || '').includes('json') && id === 'srcabc123456';
        res.writeHead(ok ? 200 : 401, { 'Content-Type': 'application/json' });
        res.end(ok ? JSON.stringify({ ok: true, src: 'https://cdn.test/kedi/master.m3u8' }) : JSON.stringify({ ok: false, error: 'Oturum gerekli.' }));
      });
      return;
    }
    if (u.pathname === '/api/ara') {
      // HDFilmCehennemi gibi: başlıksız istek koruma sayfası alır, "X-Requested-With: fetch" ile JSON içinde HTML döner.
      if (req.headers['x-requested-with'] !== 'fetch') { res.writeHead(403, { 'Content-Type': 'text/html' }); res.end('<title>Just a moment...</title>cloudflare'); return; }
      const h = 'http://' + req.headers.host;
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ query: '<svg viewBox="0 0 1 1"><path d="M0"/></svg>', results: [
        '<a href="' + h + '/film/ara-1/" class="search-result"><img src="https://img.test/a1.webp" alt="Ara Film"><div class="meta"><span class="year">2020</span></div></a>',
        '<a href="' + h + '/film/ara-2/" class="search-result"><img src="https://img.test/a2.webp" alt="Ara Dizi"><div class="meta"><span class="year">2018</span></div></a>',
      ] }).split('/').join('\\/'));
      return;
    }
    if (u.pathname === '/api/liste') {
      // Düz JSON API: {title,url,poster} nesneleri kartlara dönüşür.
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ status: 'ok', data: { items: [
        { id: 1, title: 'Json Film', url: '/film/json-1/', poster: 'https://img.test/j1.jpg', year: 2021 },
        { id: 2, name: 'Json Dizi & Ötesi', link: 'http://' + req.headers.host + '/dizi/json-2/', image: 'https://img.test/j2.jpg', release_date: '2019-05-01' },
        { id: 3, label: 'Adressiz' },
      ] } }));
      return;
    }
    if (u.pathname === '/embed/voe-yonlen/') {
      res.writeHead(200, { 'Content-Type': 'text/html' });
      res.end("<html><body><script>window.location.href = 'http://" + req.headers.host + "/embed/voe/';</script></body></html>");
      return;
    }
    if (u.pathname === '/oynat/') {
      res.writeHead(200, { 'Content-Type': 'text/html' });
      res.end('<!doctype html><html><body><video></video></body></html>');
      return;
    }
    if (req.method === 'POST' && u.pathname === '/wp-admin/admin-ajax.php') {
      let body = '';
      req.on('data', c => body += c);
      req.on('end', () => {
        const p = new URLSearchParams(body);
        res.writeHead(200, { 'Content-Type': 'application/json' });
        if (p.get('action') === 'get_video_url') {
          res.end(p.get('nonce') === 'n0nc3abc' && p.get('post_id') === '55' && p.get('player_name') === 'SetPlay'
            ? JSON.stringify({ success: true, data: { url: 'http://' + req.headers.host + '/embed/setplay/' } }) : '{"success":false}');
          return;
        }
        if (p.get('action') === 'get_video_url') {
          res.end(p.get('nonce') === 'n0nc3abc' && p.get('post_id') === '55' && p.get('player_name') === 'SetPlay'
            ? JSON.stringify({ success: true, data: { url: 'http://' + req.headers.host + '/embed/setplay/' } }) : '{"success":false}');
          return;
        }
        if (p.get('action') !== 'doo_player_ajax' || p.get('post') !== '42') { res.end('{}'); return; }
        const n = p.get('nume');
        res.end(n === '1'
          ? JSON.stringify({ embed_url: '<iframe src="https://player.test/e/42-' + n + '" frameborder="0"></iframe>', type: 'iframe' })
          : JSON.stringify({ embed_url: 'https:\/\/cdn3.test\/hls\/42\/master.m3u8', type: 'dtshcode' }));
      });
      return;
    }
    let file = null;
    if (u.pathname === '/') file = u.searchParams.has('s') ? 'search.html' : 'home.html';
    else for (const [re, f] of routes) if (re.test(u.pathname)) { file = f; break; }
    if (!file) { res.writeHead(404); res.end('yok'); return; }
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    res.end(fs.readFileSync(path.join(dir, file), 'utf8').split('{BASE}').join('http://' + req.headers.host));
  });
  return new Promise(r => server.listen(port, '127.0.0.1', () => r(server)));
}

if (process.argv[1] && process.argv[1].endsWith('server.mjs')) {
  const s = await startServer(Number(process.argv[2] || 8765));
  console.log('Fikstür sitesi: http://127.0.0.1:' + s.address().port);
}
