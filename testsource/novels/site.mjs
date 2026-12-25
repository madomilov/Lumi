// A made-up site with made-up novels, for trying out novel sources. Nothing here comes from a real site.
//
//   node testsource/novels/site.mjs          runs it on http://localhost:8766
//   adb reverse tcp:8766 tcp:8766            lets a phone reach it under the same address
//
// In Lumi, paste http://localhost:8766/plugins.json (debug builds only). Then, to play a new day:
//   curl "http://localhost:8766/release?novel=lamplighter&n=1"      n new chapters
//   curl "http://localhost:8766/set?down=1"                         every page fails, down=0 ends it
//   curl "http://localhost:8766/set?version=1.0.1"                  a newer version of the source
//   curl "http://localhost:8766/set?slow=800"                       every page takes that many milliseconds
//   curl "http://localhost:8766/set?long=160"                       every chapter gets that many more paragraphs

import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { deflateSync } from 'node:zlib';

const PER_PAGE = 100;
const state = { down: 0, slow: 0, long: 0, version: '1.0.0', asked: [] };

const novels = [
  ['lamplighter', "The Lamplighter's Debt", 'Ines Marrow', 'Ongoing', 2412, [38, 70, 120], 'Fantasy, Mystery', 'Every lamp in Harrow is lit with a year of somebody\'s life. Tobin lights them, and keeps the count.'],
  ['nine-bells', 'Nine Bells Under Salt', 'Corvin Ashdale', 'Ongoing', 312, [122, 40, 52], 'Adventure', 'A drowned city rings its bells once a year. This year they ring on the wrong night.'],
  ['ledger', 'A Quiet Ledger', 'M. Oakhurst', 'Completed', 48, [44, 92, 74], 'Drama', 'An accountant finds one coin too many.'],
  ['orchard', 'The Orchard That Walks', 'Sela Winterbourne', 'Ongoing', 860, [84, 58, 110], 'Fantasy', 'The trees move at night, and they are moving north.'],
  ['glass', 'Glassblower, Ghostkeeper', 'Ines Marrow', 'On Hiatus', 127, [150, 104, 40], 'Supernatural', 'She blows bottles for the dead.'],
  ['volumes', 'Three Winters at Tern Gate', 'Jo Haverly', 'Completed', 60, [52, 60, 66], 'War', 'A small garrison, three winters, and one gate.'],
  ['ferry', 'The Last Ferry to Morrow', 'Pell Anders', 'Ongoing', 5, [30, 104, 112], 'Romance', 'It leaves at midnight and it does not come back.'],
].map(([id, name, author, status, count, colour, genres, summary]) => ({ id, name, author, status, count, colour, genres, summary }));

const words = ['Harrow', 'the lamp', 'a year', 'the bell', 'her hand', 'the stairs', 'the river', 'nobody', 'the ledger', 'the gate', 'a light', 'the snow'];
const lines = [
  'The door had been open since morning, and {a} did not like it.',
  '"You counted wrong," she said, and put {b} back on the table.',
  'He walked until {a} was behind him, and then a little further, because the road still went on.',
  'There were three ways down to {b}. Two of them were stairs.',
  'It was not a large room. It had {a} in it, and a chair, and somebody had taken care of both.',
  '"Tomorrow, then."',
  'Rain came in from the east and stayed for as long as {a} did, which was longer than anyone had planned for. By the time it stopped, the street had a different shape and two of the shops had moved.',
  'Nobody asked about {b}. That was how he knew.',
  'She had learned to read from the backs of old receipts, so she still trusted a page more when it had a sum at the bottom of it. This one had <em>{a}</em> and nothing else.',
];

function prose(seed) {
  let n = seed * 7919 + 13;
  const next = max => (n = (n * 48271) % 2147483647) % max;
  return Array.from({ length: 24 + next(18) + Number(state.long) }, () => lines[next(lines.length)].replace('{a}', words[next(words.length)]).replace('{b}', words[next(words.length)]));
}

const titles = ['A Light Left On', 'Small Change', 'What the River Kept', 'Second Bell', 'The Wrong Stairs', 'Snow by Evening', 'An Honest Sum', 'The Gate, Again'];
const chapterName = (novel, n) =>
  novel.id === 'volumes' ? `Vol ${Math.ceil(n / 20)} Chapter ${((n - 1) % 20) + 1}` : novel.id === 'ferry' && n === 1 ? 'Prologue' : `Chapter ${n}: ${titles[(n * 5) % titles.length]}`;
const day = ago => new Date(Date.now() - ago * 86_400_000).toISOString().slice(0, 10);

const rows = (novel, page) => {
  const from = (page - 1) * PER_PAGE;
  return Array.from({ length: Math.max(0, Math.min(PER_PAGE, novel.count - from)) }, (_, i) => from + i + 1)
    .map(n => `<li><a href="/novel/${novel.id}/${n}">${chapterName(novel, n)}</a><time>${day(novel.count - n)}</time></li>`).join('');
};

const card = n => `<div class="novel"><a href="/novel/${n.id}">${n.name}</a><img src="/cover/${n.id}.png"></div>`;
const html = body => `<!doctype html><html><head><title>Made-up novels</title><meta charset="utf-8"></head><body>${body}</body></html>`;

function chapterPage(novel, n) {
  const all = prose(n + novel.name.length * 1000).map(p => `<p>${p}</p>`);
  all.splice(9, 0, '<p>* * *</p>');
  if (n % 10 === 3) all.splice(4, 0, `<p><img src="/cover/${novel.id}.png" alt="A map of the harbour"></p>`);
  return html(`<nav>Home</nav><h1>${chapterName(novel, n)}</h1><div class="text"><script>ads()</script><div class="ad">Buy a lamp</div>${all.join('')}<p>&nbsp;</p></div>`);
}

/** A plain PNG with a few stripes. */
function cover({ colour, name }) {
  const [w, h] = [300, 450];
  const raw = Buffer.alloc((w * 3 + 1) * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const light = 0.7 + 0.5 * (1 - y / h) + (((x + y * ((name.length % 3) + 1)) >> 5) % 4 === 0 ? 0.25 : 0);
      const lamp = Math.hypot(x - 150, y - 140) < 46;
      colour.forEach((c, i) => (raw[y * (w * 3 + 1) + 1 + x * 3 + i] = lamp ? [250, 226, 160][i] : Math.min(255, c * light)));
    }
  }
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const out = Buffer.alloc(body.length + 8);
    out.writeUInt32BE(data.length);
    body.copy(out, 4);
    out.writeUInt32BE(crc(body), body.length + 4);
    return out;
  };
  const head = Buffer.alloc(13);
  head.writeUInt32BE(w);
  head.writeUInt32BE(h, 4);
  head.set([8, 2, 0, 0, 0], 8);
  return Buffer.concat([Buffer.from('89504e470d0a1a0a', 'hex'), chunk('IHDR', head), chunk('IDAT', deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

function crc(data) {
  let c = ~0;
  for (const b of data) {
    c ^= b;
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
  }
  return ~c >>> 0;
}

async function answer(req, url, base) {
  const q = Object.fromEntries(url.searchParams);
  const parts = url.pathname.split('/').filter(Boolean);
  const novel = novels.find(n => n.id === (parts[1] ?? q.novel));
  const page = Number(q.page ?? 1);
  switch (parts[0]) {
    case 'plugins.json':
      return [200, 'application/json', JSON.stringify([{
        id: 'lumi.test', name: 'Lumi Test Novels', site: base, lang: 'English', version: state.version, url: `${base}/lumi-test.js`, iconUrl: `${base}/cover/ledger.png`,
      }])];
    case 'lumi-test.js':
      return [200, 'text/javascript', (await readFile(new URL('./lumi-test.js', import.meta.url), 'utf8')).replace('%SITE%', base).replace('%VERSION%', state.version)];
    case 'release':
      novel.count += Number(q.n ?? 1);
      return [200, 'text/plain', `${novel.name} has ${novel.count} chapters now\n`];
    case 'set':
      for (const [key, value] of Object.entries(q)) state[key] = key === 'version' ? value : Number(value);
      return [200, 'text/plain', `${JSON.stringify({ ...state, asked: undefined })}\n`];
    case 'asked':
      return [200, 'application/json', JSON.stringify(state.asked.splice(0))];
  }
  if (state.slow) await new Promise(go => setTimeout(go, state.slow));
  if (state.down) return [500, 'text/html', html('Out of order')];
  switch (parts[0]) {
    case 'novels': {
      const all = q.latest ? [...novels].reverse() : novels;
      return [200, 'text/html', html(all.slice((page - 1) * 5, page * 5).map(card).join(''))];
    }
    case 'search':
      return [200, 'text/html', html(novels.filter(n => n.name.toLowerCase().includes((q.q ?? '').toLowerCase())).map(card).join(''))];
    case 'cover':
      return novel || parts[1]?.endsWith('.png') ? [200, 'image/png', cover(novels.find(n => `${n.id}.png` === parts[1]) ?? novels[0])] : [404, 'text/plain', 'no'];
    case 'closed':
      return [403, 'text/html', html('<h1>Are you a person?</h1>'), { 'cf-mitigated': 'challenge' }];
    case 'form': {
      let body = '';
      for await (const part of req) body += part;
      return [200, 'application/json', JSON.stringify({ type: req.headers['content-type'], body, agent: req.headers['user-agent'], cookie: req.headers.cookie ?? '' }), { 'set-cookie': 'seen=yes; Path=/' }];
    }
    case 'old':
      // "中文" in GBK, the encoding of many older Chinese sites
      return [200, 'text/html', Buffer.from('3c703ed6d0cec43c2f703e', 'hex')];
    case 'novel': {
      if (!novel) break;
      if (parts[2] === 'chapters') return [200, 'text/html', `<ul>${rows(novel, page)}</ul>`];
      if (parts[2]) return Number(parts[2]) <= novel.count ? [200, 'text/html', chapterPage(novel, Number(parts[2]))] : [404, 'text/html', html('No such chapter')];
      return [200, 'text/html', html(
        `<h1>${novel.name}</h1><img class="cover" src="/cover/${novel.id}.png"><b class="author">${novel.author}</b><i class="status">${novel.status}</i>` +
        `<p class="genres">${novel.genres}</p><p class="summary">${novel.summary}</p><ul data-pages="${Math.ceil(novel.count / PER_PAGE)}">${rows(novel, 1)}</ul>`,
      )];
    }
  }
  return [404, 'text/html', html('Nothing here')];
}

export function site(port = 8766) {
  return new Promise(resolve => {
    const server = createServer(async (req, res) => {
      const url = new URL(req.url, `http://localhost:${server.address().port}`);
      if (!['set', 'asked', 'release'].includes(url.pathname.slice(1))) state.asked.push(url.pathname + url.search);
      const [code, type, body, headers] = await answer(req, url, url.origin).catch(e => [500, 'text/plain', String(e.stack)]);
      res.writeHead(code, { 'content-type': type, 'cache-control': 'no-store', ...headers }).end(body);
    }).listen(port, () => resolve(server));
  });
}

if (process.argv[1]?.endsWith('site.mjs')) {
  await site();
  console.log('http://localhost:8766/plugins.json');
}
