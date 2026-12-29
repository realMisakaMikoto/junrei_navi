package cn.anitabi.navigator.data.network.baidu

/**
 * On the person's request, read only the visible public POIs from the current list. Baidu includes
 * the map markers in the same document. Join by POI id rather than position (a station has several
 * entrances). Never run page source as code or send a page, record id or browser state to Android.
 */
internal const val PUBLIC_PLACES = """
    (() => {
      if (location.origin !== 'https://map.baidu.com' ||
          !location.pathname.startsWith('/mobile/webapp/place/list/') ||
          location.hash || document.contentType !== 'text/html') return [];
      const rows = Array.from(document.querySelectorAll('li[data-poiname][data-uid]'))
        .filter(item => item.offsetHeight && item.offsetWidth && /^[a-zA-Z0-9_-]{1,64}$/.test(item.dataset.uid))
        .slice(0, 8);
      if (!rows.length) return [];
      const markers = new Map();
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
      const ids = new Set(rows.map(item => item.dataset.uid));
      let remaining = 4194304, attempts = 32;
      for (const part of document.querySelectorAll('script:not([src])')) {
        const text = part.textContent;
        remaining -= text.length;
        if (remaining < 0 || !attempts) break;
        if (!text.includes('"geo"') || !text.includes('"uid"')) continue;
        const pattern = /"uid"\s*:\s*"([A-Za-z0-9_-]{1,64})"/g;
        let hit;
        while (attempts && (hit = pattern.exec(text))) {
          const id = hit[1];
          if (!ids.has(id) || markers.has(id)) continue;
          --attempts;
          const poi = marker(text, hit.index);
          if (!poi || poi.uid !== id || typeof poi.name !== 'string') continue;
          // The last pair of a type-1 geometry is the actual point. The earlier pairs are bounds.
          const pair = /^1\|[^|]{0,150}\|(-?[0-9.]+),(-?[0-9.]+);?$/.exec(poi.geo);
          // Mobile scalar fields are centimetres, whereas the type-1 geometry is in metres.
          const x = pair ? Number(pair[1]) : Number(poi.x) / 100;
          const y = pair ? Number(pair[2]) : Number(poi.y) / 100;
          if (!isFinite(x) || !isFinite(y) || !x || !y) continue;
          markers.set(id, {x, y, name:poi.name.slice(0,256),
            addr:typeof poi.addr === 'string' ? poi.addr.slice(0,256) : null});
        }
      }
      const results = [];
      for (const row of rows) {
        const place = markers.get(row.dataset.uid);
        if (!place) continue;
        const heading = row.querySelector('h4');
        const name = (heading && heading.textContent.trim()) || row.dataset.poiname;
        if (name && name === place.name) results.push(place);
      }
      return results;
    })()
"""
