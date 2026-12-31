// Builds the introduction page, or serves it for editing its words.
//   node site.mjs build   write dist/
//   node site.mjs edit    open http://localhost:4173, click a sentence, change it
import { cp, mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import { dirname, extname, join, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const ROOT = dirname(fileURLToPath(import.meta.url));
const SRC = join(ROOT, 'src');
const DIST = join(ROOT, 'dist');
const CONTENT = join(ROOT, 'content.json');
const FONT = join(ROOT, 'node_modules', '@fontsource', 'lxgw-marker-gothic');
const PORT = 4173;
const MAX_BODY = 20_000;
const TYPES = {
  '.css': 'text/css; charset=utf-8',
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.webp': 'image/webp',
  '.vtt': 'text/vtt; charset=utf-8',
  '.woff2': 'font/woff2',
};

const escapeHtml = (text) =>
  text.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);

/** Fills {{key}} (text on the page) and {{=key}} (text inside an attribute). */
export function render(template, content, { editable = false } = {}) {
  return template.replace(/\{\{(=?)([\w.]+)\}\}/g, (_, plain, key) => {
    if (typeof content[key] !== 'string') throw new Error(`content.json 里缺少 "${key}"`);
    const text = escapeHtml(content[key]);
    if (plain) return text.replaceAll('\n', ' ');
    const html = text.replaceAll('\n', '<br>');
    return editable ? `<span data-edit="${key}">${html}</span>` : html;
  });
}

/** Returns the content file's text with one value replaced; blank lines and order stay. */
export function replaceValue(source, key, value) {
  const current = JSON.parse(source);
  if (!Object.hasOwn(current, key)) throw new Error(`没有 "${key}" 这一项`);
  if (typeof value !== 'string' || !value.trim()) throw new Error('文案不能为空');
  const name = JSON.stringify(key).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const line = new RegExp(`^(\\s*${name}\\s*:\\s*)"(?:[^"\\\\]|\\\\.)*"`, 'm');
  const next = source.replace(line, (_, start) => start + JSON.stringify(value.trim()));
  if (JSON.parse(next)[key] !== value.trim()) throw new Error(`"${key}" 没有写进去`);
  return next;
}

async function readPage(options) {
  const [template, content] = await Promise.all([
    readFile(join(SRC, 'index.html'), 'utf8'),
    readFile(CONTENT, 'utf8'),
  ]);
  return render(template, JSON.parse(content), options);
}

/** Returning visitors can still have the previous release's stylesheet and screenshots. */
export async function releasePage() {
  const page = await readPage();
  const asset = /\b(?:href|src|srcset|poster)="(style\.css|sock\.svg|film-zh\.vtt|images\/[\w.-]+\.webp)"/g;
  const paths = new Set([...page.matchAll(asset)].map((match) => match[1]));
  const versions = new Map();
  for (const path of paths) {
    const bytes = await readFile(join(SRC, path));
    versions.set(path, createHash('sha256').update(bytes).digest('hex').slice(0, 12));
  }
  return page.replace(asset, (attribute, path) => attribute.slice(0, -1) + '?v=' + versions.get(path) + '"');
}

async function build() {
  const page = await releasePage();
  await rm(DIST, { recursive: true, force: true });
  await mkdir(join(DIST, 'fonts'), { recursive: true });
  await cp(SRC, DIST, { recursive: true });
  await writeFile(join(DIST, 'index.html'), page);
  await cp(join(FONT, 'files'), join(DIST, 'fonts', 'files'), { recursive: true });
  await cp(join(FONT, 'LICENSE'), join(DIST, 'fonts', 'LICENSE'));
  await cp(join(FONT, '400.css'), join(DIST, 'fonts', 'marker.css'));
  console.log('dist/ 已生成');
}

export async function readBody(request) {
  // Decode UTF-8 across chunk boundaries; Chinese or emoji can span chunks.
  request.setEncoding('utf8');
  let body = '';
  for await (const chunk of request) {
    body += chunk;
    if (body.length > MAX_BODY) throw new Error('文案太长');
  }
  return JSON.parse(body);
}

async function save(request) {
  const { key, value } = await readBody(request);
  const next = replaceValue(await readFile(CONTENT, 'utf8'), key, value);
  await writeFile(`${CONTENT}.tmp`, next);
  await rename(`${CONTENT}.tmp`, CONTENT);
}

function fileFor(path) {
  if (path === '/fonts/marker.css') return join(FONT, '400.css');
  const [base, rest] = path.startsWith('/fonts/') ? [FONT, path.slice(6)] : path === '/editor.js' ? [ROOT, path] : [SRC, path];
  const file = join(base, rest);
  return file.startsWith(base + sep) ? file : null;
}

function serve() {
  const hosts = [`localhost:${PORT}`, `127.0.0.1:${PORT}`];
  // Saves run one after another, so two quick ones cannot overwrite each other.
  let lastSave = Promise.resolve();
  const server = createServer(async (request, response) => {
    const send = (status, type, body) => response.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store' }).end(body);
    try {
      if (!hosts.includes(request.headers.host)) return send(403, 'text/plain', '');
      const path = decodeURIComponent(new URL(request.url, 'http://localhost').pathname);
      if (request.method === 'POST' && path === '/save') {
        // Another web page open in the browser must not be able to write here.
        if (!hosts.some((host) => request.headers.origin === `http://${host}`)) return send(403, 'text/plain', '');
        lastSave = lastSave.catch(() => {}).then(() => save(request));
        await lastSave;
        return send(204, 'text/plain');
      }
      if (path === '/') {
        const page = await readPage({ editable: true });
        return send(200, TYPES['.html'], page.replace('</body>', '<script src="editor.js"></script></body>'));
      }
      const file = fileFor(path);
      if (!file) return send(404, 'text/plain', '');
      return send(200, TYPES[extname(file)] ?? 'application/octet-stream', await readFile(file));
    } catch (error) {
      return send(error.code === 'ENOENT' ? 404 : 400, 'text/plain; charset=utf-8', error.message);
    }
  });
  server.listen(PORT, '127.0.0.1', () => console.log(`改文案：打开 http://localhost:${PORT} ，按 Ctrl+C 结束`));
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const command = { build, edit: serve }[process.argv[2]];
  if (!command) {
    console.error('用法：node site.mjs build | edit');
    process.exit(1);
  }
  await command();
}
