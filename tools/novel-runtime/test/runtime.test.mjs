// Runs the packed runtime in a bare V8 room, like the sandbox on the phone, against the made-up site.

import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { after, before, test } from 'node:test';
import vm from 'node:vm';
import { site } from '../../../testsource/novels/site.mjs';

const asset = name => readFile(new URL(`../../../app/src/main/assets/novels/${name}.js`, import.meta.url), 'utf8');
const [core, more] = await Promise.all([asset('core'), asset('more')]);
let server;
let base;

before(async () => {
  server = await site(0);
  base = `http://localhost:${server.address().port}`;
});
after(() => server.close());

/** A small stand-in for NovelScript.kt. */
async function start(code, { kept = {}, extra = false } = {}) {
  const room = vm.createContext({});
  const run = script => vm.runInContext(script, room);
  run(core);
  if (extra) run(more);
  const about = JSON.parse(run(`lumi.open(${JSON.stringify(code)}, ${JSON.stringify({ kept })})`));
  const bodies = new Map();
  const waiting = new Map();
  const saved = {};
  let next = 1;
  let open = true;

  async function handle(e) {
    if (e.kind === 'done') return void waiting.get(e.id)(e);
    if (e.kind === 'keep') return void (saved[e.key] = e.item && JSON.parse(e.item));
    if (e.kind === 'timer') return void setTimeout(() => run(`lumi.tick(${e.id})`), e.ms);
    if (e.kind === 'log') return;
    const give = value => run(`lumi.answer(${e.id}, ${JSON.stringify(value)})`);
    if (e.kind === 'text') return give(new TextDecoder(e.encoding).decode(bodies.get(e.of)));
    if (e.kind === 'bytes') return give(bodies.get(e.of).toString('base64'));
    try {
      const form = e.form && Object.assign(new FormData(), {});
      e.form?.forEach(([k, v]) => form.append(k, v));
      const r = await fetch(e.url, { method: e.method, headers: e.headers, body: form ?? e.text ?? (e.base64 && Buffer.from(e.base64, 'base64')) });
      bodies.set(e.id, Buffer.from(await r.arrayBuffer()));
      give({ status: r.status, statusText: r.statusText, url: r.url, headers: [...r.headers], body: e.id });
    } catch (x) {
      run(`lumi.refuse(${e.id}, ${JSON.stringify(String(x.message))})`);
    }
  }
  (async () => {
    while (open) JSON.parse(await run('lumi.wait()')).forEach(handle);
  })();

  return {
    about, saved, run,
    stop: () => (open = false),
    call(job, ...args) {
      const id = next++;
      return new Promise((yes, no) => {
        waiting.set(id, e => ('result' in e ? yes(JSON.parse(e.result)) : no(Object.assign(new Error(e.error), { status: e.status, type: e.type }))));
        run(`lumi.call(${id}, ${JSON.stringify(job)}, ${JSON.stringify(args)})`);
      });
    },
  };
}

const testSource = async () => (await fetch(`${base}/lumi-test.js`)).text();
/** A source whose chapter is whatever `body` returns. */
const small = body => `const f = require('@libs/fetch'); exports.default = { id: 'x', name: 'X', version: '1.0.0', site: '${base}', parseNovel() {}, async parseChapter(path) { ${body} } };`;

test('says what it is', async () => {
  const { about } = await start(await testSource());
  assert.equal(about.id, 'lumi.test');
  assert.equal(about.site, base);
  assert.deepEqual(about.settings.map(s => [s.key, s.type, JSON.parse(s.value)]), [['shout', 'Switch', false], ['greeting', 'Text', ''], ['size', 'Select', 'all']]);
});

test('finds novels', async () => {
  const s = await start(await testSource());
  const found = await s.call('search', 'ledger', 1);
  assert.deepEqual(found, [{ name: 'A Quiet Ledger', path: '/novel/ledger', cover: `${base}/cover/ledger.png` }]);
  assert.equal((await s.call('popular', 1, true))[0].name, 'The Last Ferry to Morrow');
});

test('reads a novel, more pages of chapters and a chapter', async () => {
  const s = await start(await testSource());
  const novel = await s.call('novel', '/novel/lamplighter');
  assert.equal(novel.pages, 25);
  assert.equal(novel.genres, 'Fantasy, Mystery');
  assert.equal(novel.status, 'Ongoing');
  assert.equal(novel.chapters.length, 100);
  assert.equal(novel.chapters[0].number, null);
  assert.ok(novel.chapters[99].time > 1_000_000_000_000);
  const last = await s.call('page', '/novel/lamplighter', 25);
  assert.equal(last.length, 12);
  assert.equal(last[0].page, '25');
  const text = await s.call('chapter', last[0].path);
  assert.match(text, /<p>/);
  assert.doesNotMatch(text, /ads\(\)|Buy a lamp/);
  assert.equal(s.saved.last.value, last[0].path);
});

test('gives the source its settings', async () => {
  const s = await start(await testSource(), { kept: { shout: { value: true }, greeting: { value: 'Hello' } } });
  assert.match(await s.call('chapter', '/novel/ledger/1'), /^<P>HELLO<\/P>/);
});

test('passes on what went wrong', async () => {
  const s = await start(await testSource());
  await assert.rejects(s.call('chapter', '/novel/ledger/999'), /Could not reach site \(404\)/);
  const checked = await start(small(`require('@libs/pluginError').checkResponse(await f.fetchApi('${base}/closed'))`));
  await assert.rejects(checked.call('chapter', ''), { status: 403, type: 'PluginError' });
});

test('sends forms and reads other encodings', async () => {
  const form = await start(small(`const d = new FormData(); d.append('a', 'b c'); return (await f.fetchApi('${base}/form', { method: 'POST', body: d })).text()`));
  assert.match((await form.call('chapter', '')), /multipart\/form-data.*b c/);
  const query = await start(small(`return (await f.fetchApi('${base}/form', { method: 'POST', body: new URLSearchParams({ a: 'b c' }) })).json().then(JSON.stringify)`));
  assert.match((await query.call('chapter', '')), /x-www-form-urlencoded.*a=b\+c/);
  const old = await start(small(`return f.fetchText('${base}/old', undefined, 'gbk')`));
  assert.equal(await old.call('chapter', ''), '<p>中文</p>');
});

test('has what sources expect to find', async () => {
  const s = await start(small(`
    const { gcm } = require('@libs/aes'); const { utf8ToBytes, bytesToUtf8 } = require('@libs/utils');
    const key = new Uint8Array(16).fill(1), nonce = new Uint8Array(12).fill(2);
    const secret = bytesToUtf8(gcm(key, nonce).decrypt(gcm(key, nonce).encrypt(utf8ToBytes('Ærøskøbing 中文 🌲'))));
    const { encode, decode } = require('urlencode');
    let tags = 0; new (require('htmlparser2').Parser)({ onopentag() { tags++; } }).end('<a><b></b></a>');
    await new Promise(go => setTimeout(go, 20));
    return JSON.stringify([secret, encode('中文', 'gbk'), decode('%D6%D0%CE%C4', 'gbk'), new URL('../b?x=1#y', 'https://a.test/c/d').href, atob(btoa('hi')), tags,
      typeof f.fetchViaWebview, new TextDecoder().decode(new TextEncoder().encode('é'))]);`), { extra: true });
  assert.deepEqual(JSON.parse(await s.call('chapter', '')), ['Ærøskøbing 中文 🌲', '%D6%D0%CE%C4', '中文', 'https://a.test/b?x=1#y', 'hi', 2, 'undefined', 'é']);
});

test('several jobs at once keep their own answers', async () => {
  const s = await start(await testSource());
  const all = await Promise.all([1, 2, 3, 4, 5].map(n => s.call('chapter', `/novel/ledger/${n}`)));
  assert.equal(new Set(all).size, 5);
});
