package cn.anitabi.navigator.data.network.baidu

/** On explicit search, accept only visible public rows. Never read a form, an app banner,
 * a hidden template or a different page. Keep the page itself inside WebView. */
internal const val PUBLIC_PLACES = """
    (() => {
      if (location.origin !== 'https://map.baidu.com' ||
          !location.pathname.startsWith('/mobile/webapp/place/list/') ||
          location.hash || document.contentType !== 'text/html') return [];
      // A single street address may be a text-only row with a heading instead of data-poiname.
      const rows = Array.from(document.querySelectorAll('li[data-poiname][data-uid],li.place-noimg-list-item[data-uid]'))
        .filter(item => item.offsetHeight && item.offsetWidth && getComputedStyle(item).visibility === 'visible' && !item.closest('[hidden],[aria-hidden="true"]'))
        .slice(0, 8);
      if (!rows.length || document.querySelector('dialog[open],[aria-modal="true"]')) return [];
      // Match public list labels to markers by id. Several stops can share the same name.
      // Read one bounded JSON object around a public marker id, skipping nested strings and objects.
      function marker(text, index) {
        const min = Math.max(0, index - 524288), max = Math.min(text.length, index + 524288);
        let string = false, depth = 0, start = -1;
        for (let i = index - 1; i >= min; --i) {
          const c = text[i];
          if (c === '"') {
            let j = i - 1;
            while (j >= min && text[j] === '\\') --j;
            if ((i-j) % 2 === 1) string = !string;
          }
          if (string) continue;
          if (c === '}') ++depth;
          if (c === '{' && depth-- === 0) { start = i; break; }
        }
        if (start < 0) return null;
        depth = 1;
        for (let i = index; i < max; ++i) {
          const c = text[i];
          if (string && c === '\\') { ++i; continue; }
          if (c === '"') string = !string;
          if (string) continue;
          if (c === '{') ++depth;
          if (c === '}' && --depth === 0) {
            try { return JSON.parse(text.slice(start, i + 1)); } catch (_) { return null; }
          }
        }
        return null;
      }
      function label(row) {
        const heading = row.querySelector('h4');
        return (heading && heading.textContent.trim()) || row.dataset.poiname;
      }
      function point(poi, requireGeo) {
        // The last pair is the point in metres. The earlier pairs are bounds.
        const pair = /^1\|[^|]{0,150}\|(-?[0-9.]+),(-?[0-9.]+);?$/.exec(poi.geo);
        if (requireGeo && !pair) return null;
        const x = pair ? Number(pair[1]) : Number(poi.x) / 100;
        const y = pair ? Number(pair[2]) : Number(poi.y) / 100;
        if (!isFinite(x) || !isFinite(y) || !x || !y) return null;
        return {x, y, name:poi.name.slice(0,256), addr:typeof poi.addr === 'string' ? poi.addr.slice(0,256) : null};
      }
      // A single house number can have an empty id. Require the visible heading, the link's word
      // and a unique public marker to agree. Never match a multi-result list using names alone.
      const one = rows.length === 1 && !rows[0].dataset.uid && rows[0].classList.contains('place-noimg-list-item');
      const name = one && label(rows[0]);
      if (one) {
        const wd = /(?:^|[/?&])wd=([^&/]+)/.exec(rows[0].dataset.url || '');
        try { if (!name || !wd || decodeURIComponent(wd[1]) !== name) return []; } catch (_) { return []; }
      }
      const ids = new Set(rows.map(item => item.dataset.uid).filter(id => /^[a-zA-Z0-9_-]{1,64}$/.test(id)));
      if (!one && !ids.size) return [];
      const markers = new Map();
      let remaining = 4194304, attempts = 32;
      for (const part of document.querySelectorAll('script:not([src])')) {
        const text = part.textContent;
        remaining -= text.length;
        if (remaining < 0 || !attempts) {
          if (one) return [];
          break;
        }
        if (!text.includes('"geo"')) continue;
        const pattern = one ? /"name"\s*:\s*("(?:[^"\\]|\\.){1,1536}")/g : /"uid"\s*:\s*"([A-Za-z0-9_-]{1,64})"/g;
        let hit;
        while ((hit = pattern.exec(text))) {
          const id = one ? '' : hit[1];
          if (one) {
            try { if (JSON.parse(hit[1]) !== name) continue; } catch (_) { continue; }
          } else if (!ids.has(id) || markers.has(id)) continue;
          if (!attempts--) return [];
          const poi = marker(text, hit.index);
          if (!poi || typeof poi.name !== 'string') continue;
          if (one ? (poi.uid || poi.name !== name) : poi.uid !== id) continue;
          const place = point(poi, one);
          if (!place) continue;
          const previous = markers.get(id);
          if (previous && (place.x !== previous.x || place.y !== previous.y)) return [];
          markers.set(id, place);
        }
      }
      const results = [];
      for (const row of rows) {
        const place = markers.get(row.dataset.uid);
        if (!place) continue;
        if (label(row) === place.name) results.push(place);
      }
      return results;
    })()
"""
