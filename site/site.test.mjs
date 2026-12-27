import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { Readable } from 'node:stream';
import { render, replaceValue, readBody } from './site.mjs';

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
