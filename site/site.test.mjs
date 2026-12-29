import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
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

test('the site offers the stable Android download even when the app is a release candidate', async () => {
  const content = JSON.parse(await read('content.json'));
  const readme = await read('../README.md');
  const app = (await read('../app/build.gradle.kts')).match(/versionName\s*=\s*"([\d.]+)"/)?.[1];
  const stable = readme.match(/\[v(\d+\.\d+\.\d+)\]\([^)]+\)（当前版本）/)?.[1];
  assert.ok(app && stable);
  const releases = content['link.source'] + '/releases';
  const file = 'anitabi-v' + stable + '.apk';
  assert.equal(content['link.release'], releases + '/latest');
  assert.equal(content['link.download'], releases + '/download/v' + stable + '/' + file);
  assert.equal(content['release.file'], file);
  assert.ok(readme.includes('[v' + stable + '](' + releases + '/tag/v' + stable + ')（当前版本）[直接下载 APK](' + content['link.download'] + ')'));
  if (app !== stable) {
    // An unpublished stable build must never silently leave the website pointing at an old APK.
    const rc = readme.match(/\[v(\d+\.\d+\.\d+)-rc\.([1-9]\d*)\]\([^)]+\)（预发布版）/);
    assert.equal(rc?.[1], app, 'declare the candidate in README or update the stable download');
    const tag = 'v' + app + '-rc.' + rc[2];
    assert.ok(readme.includes('[' + tag + '](' + releases + '/tag/' + tag + ')（预发布版）'));
    assert.ok(app.localeCompare(stable, 'en', { numeric: true }) > 0);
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
  assert.ok(html.includes('href="' + content['link.download'] + '.sha256"'));
  const sources = [...html.matchAll(/<(?:img|source)\b[^>]*\bsrc(?:set)?="([^"]+)"/g)].map((m) => m[1]);
  assert.ok(sources.length > 0);
  for (const src of new Set(sources)) {
    const data = await readFile(new URL('src/' + src, import.meta.url));
    assert.ok(data.length > 0, src);
    if (src.endsWith('.webp')) assert.equal(data.toString('ascii', 8, 12), 'WEBP', src);
  }
});


test('published styles and screenshots follow their contents even with a warm cache', async () => {
  const html = await releasePage();
  const style = await read('src/style.css');
  const assets = [...html.matchAll(/\b(?:href|src|srcset)="((?:style\.css|sock\.svg|images\/[^"?]+\.webp))([^"]*)"/g)];
  assert.ok(assets.some(([, path]) => path === 'style.css'));
  assert.ok(assets.some(([, path]) => path === 'images/route.webp'));
  assert.ok(assets.some(([, path]) => path === 'images/timeline.webp'));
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
