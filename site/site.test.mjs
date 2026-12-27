import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { render, replaceValue } from './site.mjs';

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
