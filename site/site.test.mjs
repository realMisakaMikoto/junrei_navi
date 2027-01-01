import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, readdir } from 'node:fs/promises';
import test from 'node:test';
import { Readable } from 'node:stream';
import { render, replaceValue, readBody, releasePage } from './site.mjs';

const read = (name) => readFile(new URL(name, import.meta.url), 'utf8');

test('every place on the page has words, and no words are left over', async () => {
  const template = await read('src/index.html');
  const content = JSON.parse(await read('content.json'));
  assert.doesNotMatch(render(template, content), /\{\{/);
  const used = new Set([...template.matchAll(/\{\{=?([\w.]+)\}\}/g)].map((match) => match[1]));
  assert.deepEqual(Object.keys(content).filter((key) => !used.has(key)), []);
});

test('words are escaped, line breaks are kept', () => {
  assert.equal(render('<p title="{{=a}}">{{a}}</p>', { a: '<b>"1"\n&' }),
    '<p title="&lt;b&gt;&quot;1&quot; &amp;">&lt;b&gt;&quot;1&quot;<br>&amp;</p>');
});

test('a missing key is named', () => {
  assert.throws(() => render('{{x.y}}', {}), /x\.y/);
});

test('saving changes one value and leaves the rest of the file alone', () => {
  const source = '{\n  "a.b": "old \\"x\\"",\n\n  "aXb": "same"\n}\n';
  assert.equal(replaceValue(source, 'a.b', ' 新 $& "y"\n行 '),
    '{\n  "a.b": "新 $& \\"y\\"\\n行",\n\n  "aXb": "same"\n}\n');
  assert.throws(() => replaceValue(source, 'c', 'x'));
  assert.throws(() => replaceValue(source, 'a.b', '  '));
});

test('reading an edit body preserves Chinese and emoji across arbitrary byte chunks', async () => {
  const edit = { key: 'hero.title', value: '巡礼手帳 🦊' };
  const bytes = Buffer.from(JSON.stringify(edit), 'utf8');
  // An HTTP request can deliver a UTF-8 character over more than one chunk.
  const chunks = Array.from(bytes, (_, index) => bytes.subarray(index, index + 1));
  assert.deepEqual(await readBody(Readable.from(chunks)), edit);
});

test('reading an edit body still rejects oversized text', async () => {
  const bytes = Buffer.from(JSON.stringify({ key: 'hero.title', value: '巡'.repeat(20_001) }), 'utf8');
  await assert.rejects(readBody(Readable.from([bytes])), /文案太长/);
});

test('the website and README both link to the current Android release', async () => {
  const content = JSON.parse(await read('content.json'));
  const readme = await read('../README.md');
  const app = (await read('../app/build.gradle.kts')).match(/versionName\s*=\s*"([\d.]+)"/)?.[1];
  const download = readme.match(/\[下载 APK（v(\d+\.\d+\.\d+)）\]\(([^)]+)\)/);
  const stable = download?.[1];
  assert.ok(app && stable);
  const releases = content['link.source'] + '/releases';
  const file = 'anitabi-v' + stable + '.apk';
  assert.equal(content['link.release'], releases + '/latest');
  assert.equal(content['link.download'], 'https://afunnypersonlol0.site/junrei_navi/updates/' + file);
  assert.equal(content['release.file'], file);
  assert.equal(content['hero.version'], 'v' + stable);
  assert.equal(download[2], content['link.download']);
  assert.ok(readme.includes('[GitHub 下载](' + releases + ')'));
  const docs = content['link.source'] + '/blob/v' + stable + '/';
  assert.equal(content['link.privacy'], docs + 'PRIVACY.md');
  assert.equal(content['link.places'], docs + 'docs/PLACE_GUIDE.md');
  assert.equal(content['link.selfhost'], docs + 'docs/SELF_HOST.md');
  if (app !== stable) {
    // A new build number does not mean its release is available for download.
    assert.ok(app.localeCompare(stable, 'en', { numeric: true }) > 0);
    const notes = await read('../docs/RELEASE_NOTES_v' + app + '.md');
    assert.ok(notes.includes('v' + app) && /未发布|待发布/.test(notes));
    assert.ok(readme.split('\n').some(line => line.includes('v' + app) && /未发布|待发布/.test(line)));
    assert.ok(!readme.includes('/releases/download/v' + app + '/'));
  }
});

test('the page renders both download links, checksum and every local image', async () => {
  const template = await read('src/index.html');
  const content = JSON.parse(await read('content.json'));
  const html = render(template, content);
  const header = html.match(/<header\b[\s\S]*?<\/header>/)?.[0];
  assert.ok(header?.includes('href="' + content['link.source'] + '">' + content['hero.source']));
  assert.ok(html.includes('href="' + content['link.release'] + '"'));
  assert.equal(html.split('href="' + content['link.download'] + '"').length - 1, 2);
  assert.equal(html.split('<span class="version">' + content['hero.version'] + '</span>').length - 1, 2);
  assert.ok(html.includes('href="' + content['link.download'] + '.sha256"'));
  const sources = [...html.matchAll(/<(?:img|source)\b[^>]*\bsrc(?:set)?="([^"]+)"/g)].map((m) => m[1]);
  assert.ok(sources.length > 0);
  for (const src of new Set(sources)) {
    const data = await readFile(new URL('src/' + src, import.meta.url));
    assert.ok(data.length > 0, src);
    if (src.endsWith('.webp')) assert.equal(data.toString('ascii', 8, 12), 'WEBP', src);
  }
});

test('each app screenshot links to the same full image and no unused pictures ship', async () => {
  const html = await releasePage();
  const images = [...html.matchAll(/<(?:source|img)\b[^>]*\bsrc(?:set)?="images\/([^"?]+\.webp)\?v=[a-f0-9]{12}"/g)]
    .map(match => match[1]);
  const posters = [...html.matchAll(/\bposter="images\/([^"?]+\.webp)\?v=[a-f0-9]{12}"/g)].map(match => match[1]);
  assert.deepEqual(new Set([...images, ...posters]), new Set(await readdir(new URL('src/images/', import.meta.url))));
  const phones = [...html.matchAll(/<a class="phone(?: phone-low)?" href="([^"]+)">\s*<img src="([^"]+)"[^>]*alt="([^"]+)"[^>]*>\s*<\/a>/g)];
  for (const [, full, src] of phones) assert.equal(full, src);
  const linked = phones.map(match => match[1].split('?')[0]);
  for (const name of ['choose', 'place', 'order', 'trip', 'create', 'draft', 'day', 'batch',
    'route', 'guidance', 'journal', 'album']) {
    assert.ok(linked.includes('images/' + name + '.webp'), name);
  }
  const preview = html.match(/property="og:image" content="([^"]+)"/)?.[1];
  const hero = html.match(/<picture class="hero-map">[\s\S]*?<img src="([^?]+)\?/);
  assert.ok(hero);
  assert.equal(preview, 'https://afunnypersonlol0.site/junrei_navi/' + hero[1]);
});

test('the hero contains the full horizontal film for inline viewing without a download link', async () => {
  const html = await releasePage();
  const section = html.match(/<section id="film"[\s\S]*?<\/section>/)?.[0];
  assert.ok(section && html.split('id="film"').length === 2);
  const header = html.match(/<header\b[\s\S]*?<\/header>/)?.[0];
  assert.ok(header.includes(section) && section.includes('0:54'));
  assert.match(section, /<button class="film-play"[^>]*aria-controls="journey"/);
  assert.doesNotMatch(html, /href="#film"|film-link/);
  const video = section.match(/<video\b[^>]*>/)?.[0];
  assert.equal(html.match(/<video\b/g)?.length, 1);
  for (const word of ['width="1920"', 'height="1080"', 'controls', 'playsinline', 'preload="none"']) {
    assert.ok(video.includes(word), word);
  }
  assert.doesNotMatch(video, /autoplay|muted|loop/);
  assert.match(video, /poster="images\/film\.webp\?v=[a-f0-9]{12}"/);
  assert.match(section, /kind="captions" src="film-zh\.vtt\?v=[a-f0-9]{12}"/);
  const cues = await read('src/film-zh.vtt');
  assert.match(cues, /^WEBVTT/);
  assert.match(cues, /两次短振/);
  assert.match(cues, /三次长振/);
  const lines = (await read('src/films.sha256')).trim().split(/\r?\n/);
  assert.equal(lines.length, 1);
  assert.match(lines[0], /^[a-f0-9]{64}  junrei-54-[a-f0-9]{12}\.mp4$/);
  const [hash, name] = lines[0].split('  ');
  assert.equal(name, 'junrei-54-' + hash.slice(0, 12) + '.mp4');
  assert.ok(video.includes('src="https://afunnypersonlol0.site/junrei_navi/films/' + name + '"'));
  assert.match(video, /controlslist="nodownload"/);
  assert.doesNotMatch(html, /href="[^"]*\.mp4|junrei-54-4k-/i);
  assert.doesNotMatch(section, /<a\b[^>]*\sdownload\b|下载/);
  assert.ok(section.includes('SHELTER') && section.includes('openstreetmap.org/copyright'));
});

test('the day planning link covers collection, sorting, rescheduling and deletion', async () => {
  const html = await releasePage();
  assert.equal(html.match(/id="day-plan"/g)?.length, 1);
  assert.ok(html.includes('href="#day-plan"'));
  const guide = html.slice(html.indexOf('id="day-plan"'), html.indexOf('class="stop stop-go"'));
  for (const label of ['放入选点草稿', '草稿添加', '拖柄', '多选', '批量改期', '删除', '只移出当天']) {
    assert.ok(guide.includes(label), label);
  }
});

test('the journal link reaches the new stop and its words can be edited independently', async () => {
  const template = await read('src/index.html');
  const source = await read('content.json');
  const content = JSON.parse(source);
  const editable = render(template, content, { editable: true });
  const html = await releasePage();
  assert.equal(html.match(/id="journal"/g)?.length, 1);
  assert.ok(html.includes('href="#journal"'));
  assert.doesNotMatch(html, /data-edit=|editor\.js|contenteditable/i);
  const stop = html.match(/<section\b[^>]*id="journal"[^>]*>[\s\S]*?<\/section>/)?.[0];
  for (const name of ['journal', 'album']) assert.ok(stop?.includes('images/' + name + '.webp?v='));
  for (const key of ['hero.journal', 'hero.plan', 'find.tabs', 'pick.add', 'plan.move', 'plan.delete',
    'gallery.note', 'gallery.order', 'go.plan', 'facts.route.name', 'facts.route.text',
    'facts.privacy.baidu', 'facts.own.scope',
    ...Object.keys(content).filter(key => key.startsWith('journal.'))]) {
    assert.ok(editable.includes('data-edit="' + key + '"'), key);
    const next = JSON.parse(replaceValue(source, key, '改一句\n再写一句'));
    assert.deepEqual(next, { ...content, [key]: '改一句\n再写一句' });
  }
});

test('published styles and screenshots follow their contents even with a warm cache', async () => {
  const html = await releasePage();
  const style = await read('src/style.css');
  const assets = [...html.matchAll(/\b(?:href|src|srcset|poster)="((?:style\.css|sock\.svg|film-zh\.vtt|images\/[^"?]+\.webp))([^"]*)"/g)];
  assert.ok(assets.some(([, path]) => path === 'style.css'));
  assert.ok(assets.some(([, path]) => path === 'images/route.webp'));
  assert.ok(assets.some(([, path]) => path === 'images/guidance.webp'));
  for (const [, path, suffix] of assets) {
    const bytes = await readFile(new URL('src/' + path, import.meta.url));
    assert.equal(suffix, '?v=' + createHash('sha256').update(bytes).digest('hex').slice(0, 12), path);
  }
  for (const line of ['jy', 'kk', 'js']) {
    assert.ok(html.includes('<b class="' + line + '">'));
    assert.ok(style.includes('.' + line + ' { background:'));
  }
  const content = JSON.parse(await read('content.json'));
  assert.equal(html.replace(/\?v=[0-9a-f]{12}(?=")/g, ''), render(await read('src/index.html'), content));
});
