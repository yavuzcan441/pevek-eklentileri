// Nuvio'nun cheerio taklidinin yalnız sunduğu fonksiyonlarla aynı biçimde kısıtlı bir cheerio.
// (Nuvio: QuickJS + Ksoup; load, $(sel), $(sel, ctx), $.html, each, find, text, html, attr, first, last,
//  next, prev, eq, get, map, filter, children, parent (boş döner), toArray.) Motor bunların dışına çıkarsa
// testler burada kırılır.
const real = require('cheerio');
function load(html) {
  const $r = real.load(html);
  const pool = [];
  const idOf = el => { let i = pool.indexOf(el); if (i < 0) { pool.push(el); i = pool.length - 1; } return i; };
  const wrap = ids => {
    const w = {
      _elementIds: ids, length: ids.length,
      each(cb) { ids.forEach((id, i) => { const e = wrap([id]); cb.call(e, i, e); }); return w; },
      find(sel) { return wrap(ids.flatMap(id => $r(pool[id]).find(sel).toArray().map(idOf))); },
      text() { return ids.length ? ids.map(id => $r(pool[id]).text()).join('') : ''; },
      html() { return ids.length ? ($r(pool[ids[0]]).html() || '') : ''; },
      attr(n) { if (!ids.length) return undefined; return $r(pool[ids[0]]).attr(n); },
      first() { return wrap(ids.slice(0, 1)); },
      last() { return wrap(ids.slice(-1)); },
      next() { return wrap(ids.map(id => $r(pool[id]).next()[0]).filter(Boolean).map(idOf)); },
      prev() { return wrap(ids.map(id => $r(pool[id]).prev()[0]).filter(Boolean).map(idOf)); },
      eq(i) { return wrap(i >= 0 && i < ids.length ? [ids[i]] : []); },
      get(i) { return typeof i === 'number' ? (ids[i] !== undefined ? wrap([ids[i]]) : undefined) : ids.map(id => wrap([id])); },
      map(cb) { const r = []; ids.forEach((id, i) => { const e = wrap([id]); const v = cb.call(e, i, e); if (v != null) r.push(v); }); return { length: r.length, get: i => typeof i === 'number' ? r[i] : r, toArray: () => r }; },
      filter(f) { return typeof f === 'function' ? wrap(ids.filter((id, i) => { const e = wrap([id]); return f.call(e, i, e); })) : w; },
      children(sel) { return w.find(sel || '*'); },
      parent() { return wrap([]); },
      toArray() { return ids.map(id => wrap([id])); },
    };
    return w;
  };
  const $ = (sel, ctx) => {
    if (sel && sel._elementIds) return sel;
    if (ctx && ctx._elementIds && ctx._elementIds.length) return ctx.find(sel);
    return wrap(typeof sel === 'string' ? $r(sel).toArray().map(idOf) : []);
  };
  $.html = el => el && el._elementIds && el._elementIds.length ? $r.html(pool[el._elementIds[0]]) : $r.html();
  return $;
}
module.exports = { load };
