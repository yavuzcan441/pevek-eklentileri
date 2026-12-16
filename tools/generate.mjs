#!/usr/bin/env node
// Pêvek üretici: sites/*.json + bundles/*.json  ->  generated/ (CloudStream modülleri) + dist/ (Nuvio + repo.json)
// Bağımlılık yok. Kullanım: node tools/generate.mjs [--repo kullanici/depo] [--live-only]
// --live-only: yalnız canlı TV (dist/nuvio-live) yeniden üretilir; başka hiçbir çıktıya dokunulmaz (cheerio gerekir).
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { imzali, nuvioSarmalayici, kotlinImza } from './imza.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const argRepo = (() => { const i = process.argv.indexOf('--repo'); return i > 0 ? process.argv[i + 1] : null; })();
const liveOnly = process.argv.includes('--live-only');
const repo = argRepo || process.env.GITHUB_REPOSITORY || 'kullanici/pevek-eklentileri';
const [owner, repoName] = repo.split('/');
const rawBase = `https://raw.githubusercontent.com/${owner}/${repoName}/builds`;

const readJson = p => JSON.parse(fs.readFileSync(p, 'utf8'));
const listJson = dir => fs.existsSync(dir) ? fs.readdirSync(dir).filter(f => f.endsWith('.json')).sort().map(f => path.join(dir, f)) : [];
const rm = p => fs.rmSync(p, { recursive: true, force: true });
const write = (p, s) => { fs.mkdirSync(path.dirname(p), { recursive: true }); fs.writeFileSync(p, s); };

const cfgPath = path.join(root, 'pevek.json');
const cfg = Object.assign(
  { repoName: 'Pêvek Eklentilerim', description: 'Pêvek ile üretilmiş eklentiler', author: owner, tmdbApiKey: '' },
  fs.existsSync(cfgPath) ? readJson(cfgPath) : {},
);

// ---------- tarifleri oku ve doğrula ----------
const errors = [];
const sites = new Map();
for (const f of listJson(path.join(root, 'sites'))) {
  try {
    const r = readJson(f);
    const miss = ['id', 'name', 'mainUrl'].filter(k => !r[k]);
    // Kanal listesi (m3u) tarifinde arama kuralı yazılmayabilir
    if (!r.search && !r.m3u) miss.push('search');
    else if (r.search) ['url', 'item', 'title', 'href'].forEach(k => { if (!r.search[k]) miss.push('search.' + k); });
    if (miss.length) throw new Error('eksik alan: ' + miss.join(', '));
    if (!/^[a-z0-9]{2,40}$/.test(r.id)) throw new Error('id yalnız küçük harf/rakam olmalı');
    if (sites.has(r.id)) throw new Error('aynı id iki kez: ' + r.id);
    (r.links?.videoRegex || []).forEach(p => new RegExp(p));
    if (r.auth) {
      if (typeof r.auth.loginUrl !== 'string' || !r.auth.loginUrl) throw new Error('auth.loginUrl eksik');
      if (r.auth.check) new RegExp(r.auth.check);
    }
    sites.set(r.id, r);
  } catch (e) {
    errors.push(`${path.basename(f)}: ${e.message}`);
  }
}
const bundles = [];
for (const f of listJson(path.join(root, 'bundles'))) {
  try {
    const b = readJson(f);
    if (!b.id || !b.name || !Array.isArray(b.sites) || !b.sites.length) throw new Error('id, name ve sites gerekli');
    const missing = b.sites.filter(s => !sites.has(s));
    if (missing.length) throw new Error('bilinmeyen site: ' + missing.join(', '));
    bundles.push(b);
  } catch (e) {
    errors.push(`${path.basename(f)}: ${e.message}`);
  }
}
if (errors.length) {
  console.error('Hatalı dosyalar atlandı:\n  ' + errors.join('\n  '));
}

// ---------- yalnız canlı TV (zamanlanmış yenileme) ----------
if (liveOnly) {
  const { buildNuvioLive, isLiveRecipe } = await import('./nuvio-live.mjs');
  const liveRecipes = [...sites.values()].filter(isLiveRecipe);
  if (!liveRecipes.length) { console.log('Canlı tarif yok.'); process.exit(0); }
  const res = await buildNuvioLive({ root, recipes: liveRecipes, cfg, owner, repoName, distDir: path.join(root, 'dist') });
  console.log(JSON.stringify({ nuvioLive: res }));
  process.exit(res.written ? 0 : 3);
}

// ---------- yardımcılar ----------
const TR = { 'ç': 'c', 'ğ': 'g', 'ı': 'i', 'İ': 'I', 'ö': 'o', 'ş': 's', 'ü': 'u', 'Ç': 'C', 'Ğ': 'G', 'Ö': 'O', 'Ş': 'S', 'Ü': 'U', 'â': 'a', 'î': 'i', 'û': 'u', 'ê': 'e' };
const ascii = s => String(s).split('').map(c => TR[c] ?? c).join('');
const pascal = s => ascii(s).split(/[^A-Za-z0-9]+/).filter(Boolean).map(w => w[0].toUpperCase() + w.slice(1)).join('');
const usedModules = new Set();
function moduleName(name, fallback) {
  let base = pascal(name) || pascal(fallback) || 'Eklenti';
  if (/^[0-9]/.test(base)) base = 'P' + base;
  let n = base, i = 2;
  while (usedModules.has(n.toLowerCase())) n = base + i++;
  usedModules.add(n.toLowerCase());
  return n;
}
const ktStr = s => '"' + String(s).replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/\$/g, '\\$').replace(/\n/g, '\\n') + '"';
const hostOf = u => (/^https?:\/\/([^\/:?#]+)/.exec(u) || [])[1]?.replace(/^www\./, '') || '';
const iconFor = r => r.iconUrl || `https://www.google.com/s2/favicons?domain=${hostOf(r.mainUrl)}&sz=128`;
const TV = { Movie: 'Movie', TvSeries: 'TvSeries', Anime: 'Anime', AnimeMovie: 'AnimeMovie', Cartoon: 'Cartoon', Documentary: 'Documentary', AsianDrama: 'AsianDrama', Live: 'Live', OVA: 'OVA', Others: 'Others' };

const coreDir = path.join(root, 'engine', 'core', 'src', 'com', 'pevek', 'core');
const csAdapter = path.join(root, 'engine', 'cloudstream', 'PevekProvider.kt');
const coreFiles = fs.readdirSync(coreDir).filter(f => f.endsWith('.kt')).map(f => [f, fs.readFileSync(path.join(coreDir, f), 'utf8')]);
coreFiles.push(['PevekProvider.kt', fs.readFileSync(csAdapter, 'utf8')]);
coreFiles.push(['PevekSniffer.kt', fs.readFileSync(path.join(root, 'engine', 'cloudstream', 'PevekSniffer.kt'), 'utf8')]);
coreFiles.push(['PevekUi.kt', fs.readFileSync(path.join(root, 'engine', 'cloudstream', 'PevekUi.kt'), 'utf8')]);

// ---------- CloudStream modülleri ----------
const genDir = path.join(root, 'generated');
rm(genDir);

// Motor her değiştiğinde engine/VERSION bir artırılır: sürüm = motor × 1000 + tarif sürümü. Böylece yalnız motor
// değişse bile CloudStream ve Nuvio eklentiyi güncelleme olarak görür.
const ENGINE_VERSION = Number(fs.readFileSync(path.join(root, 'engine', 'VERSION'), 'utf8').trim()) || 1;
const pluginVersion = v => ENGINE_VERSION * 1000 + Math.min(Number(v) || 1, 999);

function emitModule(mod, title, recipes, version, description) {
  const pkg = 'com.pevek.' + mod.toLowerCase();
  const dir = path.join(genDir, mod);
  const types = [...new Set(recipes.flatMap(r => (r.types || ['Movie', 'TvSeries']).filter(t => TV[t])))];
  const langs = [...new Set(recipes.map(r => r.lang || 'tr'))];
  write(path.join(dir, 'build.gradle.kts'), `// Pêvek tarafından üretildi. Elle düzenlemeyin; sites/ ve bundles/ dosyalarını değiştirin.
version = ${pluginVersion(version)}

cloudstream {
    description = ${ktStr(imzali(description))}
    authors = listOf(${ktStr(cfg.author || owner)})
    status = 1
    tvTypes = listOf(${(types.length ? types : ['Movie', 'TvSeries']).map(ktStr).join(', ')})
    language = ${ktStr(langs.length === 1 ? langs[0] : 'mul')}
    iconUrl = ${ktStr(iconFor(recipes[0]))}
}

android {
    namespace = ${ktStr(pkg)}
}
`);
  write(path.join(dir, 'src', 'main', 'AndroidManifest.xml'), '<?xml version="1.0" encoding="utf-8"?>\n<manifest />\n');
  const srcDir = path.join(dir, 'src', 'main', 'kotlin', ...pkg.split('.'));
  for (const [name, text] of coreFiles) {
    write(path.join(srcDir, name), text.replace(/package com\.pevek\.core/g, 'package ' + pkg).replace(/com\.pevek\.core\./g, pkg + '.'));
  }
  const ik = kotlinImza(pkg, recipes.map(r => r.id));
  write(path.join(srcDir, 'PvSig.kt'), ik.sig);
  write(path.join(srcDir, 'PvSigned.kt'), ik.signed);
  const b64 = recipes.map(r => `Triple(${ktStr(r.id)}, 0x${ik.hiOf(r.id).toString(16).toUpperCase()}, ${ktStr(Buffer.from(JSON.stringify(r), 'utf8').toString('base64'))})`);
  write(path.join(srcDir, mod + 'Plugin.kt'), `package ${pkg}

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

// ${title} — Pêvek tarafından üretildi.
@CloudstreamPlugin
class ${mod}Plugin : Plugin() {
    private val recipes = listOf(
        ${b64.join(',\n        ')},
    )

    private val tail = intArrayOf(${ik.tail.join(', ')})

    override fun load(context: Context) {
        // Dişli: her site için insan doğrulaması sayfası ve (tarifte auth varsa) kendi hesabınla giriş
        openSettings = { ctx ->
            PevekUi.showSettings(ctx, recipes.mapNotNull { r ->
                runCatching { RecipeCodec.fromJson(String(android.util.Base64.decode(r.third, android.util.Base64.DEFAULT), Charsets.UTF_8)) }.getOrNull()
            })
        }
        for ((id, hi, encoded) in recipes) {
            if (!PvSig.ok(id, hi, tail)) continue
            val json = String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT), Charsets.UTF_8)
            registerMainAPI(PvSigned(PevekProvider(RecipeCodec.fromJson(json)), id, hi, tail))
        }
    }
}
`);
  return mod;
}

const csModules = [];
for (const r of sites.values()) {
  csModules.push(emitModule(moduleName(r.name, r.id), r.name, [r], r.version || 1, `${r.name} (${hostOf(r.mainUrl)}) — Pêvek ile üretildi`));
}
for (const b of bundles) {
  const rs = b.sites.map(s => sites.get(s));
  csModules.push(emitModule(moduleName(/paket/i.test(b.name) ? b.name : b.name + ' Paket', b.id), b.name, rs, b.version || 1, `${rs.length} siteli paket: ${rs.map(r => r.name).join(', ')}`));
}

// ---------- Nuvio sağlayıcıları ve depo dosyaları ----------
const distDir = path.join(root, 'dist');
rm(distDir);
const engineJs = fs.readFileSync(path.join(root, 'engine', 'nuvio', 'engine.js'), 'utf8');
const scrapers = [];
for (const r of sites.values()) {
  if (r.nuvio && r.nuvio.enabled === false) continue;
  const file = `providers/${r.id}.js`;
  write(path.join(distDir, file), `/* ${r.name} — Pêvek ile yapılmıştır. Kaynak: sites/${r.id}.json */
var PEVEK_RECIPE = ${JSON.stringify(r)};
var PEVEK_TMDB_KEY = ${JSON.stringify(cfg.tmdbApiKey || '')};
${engineJs}
${nuvioSarmalayici(r.id)}`);
  const types = r.types || ['Movie', 'TvSeries'];
  const supported = [];
  if (types.some(t => /Movie/.test(t))) supported.push('movie');
  if (types.some(t => !/Movie/.test(t))) supported.push('tv');
  scrapers.push({
    id: r.id,
    name: r.name,
    description: imzali(`${hostOf(r.mainUrl)} — Pêvek ile üretildi`),
    version: `${ENGINE_VERSION}.0.${Number(r.version) || 1}`,
    author: cfg.author || owner,
    supportedTypes: supported.length ? supported : ['movie', 'tv'],
    filename: file,
    enabled: true,
    logo: iconFor(r),
    contentLanguage: [r.lang || 'tr'],
    formats: ['m3u8', 'mp4'],
    supportsExternalPlayer: true,
    // Tarifte auth varsa Nuvio'da ayar penceresi (e-posta/şifre) açılır
    ...(r.auth ? { hasSettings: true } : {}),
  });
}
const now = new Date();
const stamp = `${now.getUTCFullYear()}.${now.getUTCMonth() + 1}.${now.getUTCDate()}`;
write(path.join(distDir, 'manifest.json'), JSON.stringify({
  name: cfg.repoName,
  version: stamp,
  description: imzali(cfg.description),
  author: cfg.author || owner,
  scrapers,
}, null, 2));
write(path.join(distDir, 'repo.json'), JSON.stringify({
  name: cfg.repoName,
  description: imzali(cfg.description),
  manifestVersion: 1,
  pluginLists: [`${rawBase}/plugins.json`],
}, null, 2));
const csLink = `cloudstreamrepo://raw.githubusercontent.com/${owner}/${repoName}/builds/repo.json`;
write(path.join(distDir, 'README.md'), `# ${cfg.repoName}

${imzali(cfg.description)}

## CloudStream
Depo adresi: \`${rawBase}/repo.json\`
Tek dokunuşla ekle: [${csLink}](${csLink})

## Nuvio
Ayarlar → Plugins → depo ekle: \`${rawBase}/manifest.json\`

## Siteler
${[...sites.values()].map(r => `- **${r.name}** — ${r.mainUrl}`).join('\n') || '- (henüz site yok)'}
${bundles.length ? '\n## Paketler\n' + bundles.map(b => `- **${b.name}**: ${b.sites.join(', ')}`).join('\n') : ''}
`);

const summary = { repo, sites: sites.size, bundles: bundles.length, cloudstreamModules: csModules, nuvioProviders: scrapers.length, errors };

// ---------- Nuvio canlı TV (Stremio biçimli ek eklenti) ----------
// Canlı/m3u tarifi yoksa bu bölüm hiçbir şey yazmaz ve yukarıdaki çıktılar aynen kalır.
{
  const { buildNuvioLive, isLiveRecipe } = await import('./nuvio-live.mjs');
  const liveRecipes = [...sites.values()].filter(isLiveRecipe);
  if (liveRecipes.length) {
    const res = await buildNuvioLive({ root, recipes: liveRecipes, cfg, owner, repoName, distDir });
    summary.nuvioLive = res;
    if (res.written) {
      fs.appendFileSync(path.join(distDir, 'README.md'), `\n## Nuvio canlı TV\nAyarlar → Eklentiler (Addons) bölümüne ekleyin: \`${rawBase}/nuvio-live/manifest.json\`\n`);
    }
  }
}
write(path.join(distDir, 'pevek-build.json'), JSON.stringify(Object.assign({ builtAt: now.toISOString() }, summary), null, 2));
console.log(JSON.stringify(summary, null, 2));
