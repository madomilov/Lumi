// Runs one novel source inside Android's script sandbox. Lumi's side is NovelScript.kt.

import { load } from 'cheerio';
import dayjs from 'dayjs';
import { Parser } from 'htmlparser2';
import { NO_COVER, libs, storageOf } from './libs.js';
import { answer, refuse, tell, tick, wait } from './line.js';
import { install } from './web.js';

install(globalThis);

let plugin = null;

function open(code, { kept = {}, web = null } = {}) {
  const items = new Map(Object.entries(kept));
  items.save = (key, item) => tell({ kind: 'keep', key, item: item && JSON.stringify(item) });
  const own = storageOf(items, web);
  const find = name => {
    if (name === '@libs/storage') return own;
    if (name === 'cheerio') return { load };
    if (name === 'htmlparser2') return { Parser };
    if (name === 'dayjs') return dayjs;
    return libs[name] ?? globalThis.lumiMore?.modules[name];
  };
  plugin = Function('require', 'module', `const exports = module.exports = {};\n${code}\n;return exports.default`)(find, {});
  if (!plugin || typeof plugin.parseNovel !== 'function' || typeof plugin.parseChapter !== 'function') throw new Error('NOT_A_NOVEL_SOURCE');
  return JSON.stringify({
    id: text(plugin.id), name: text(plugin.name), version: text(plugin.version), site: text(plugin.site), lang: text(plugin.lang),
    settings: settings(plugin.pluginSettings), webStorage: !!plugin.webStorageUtilized,
    imageHeaders: Object.fromEntries(Object.entries(plugin.imageRequestInit?.headers ?? {}).map(([k, v]) => [k, String(v)])),
  });
}

const TYPES = ['Text', 'Switch', 'Select', 'CheckboxGroup'];

function settings(all) {
  return Object.entries(all ?? {}).map(([key, s]) => ({
    key, label: text(s.label) || key, type: TYPES.includes(s.type) ? s.type : 'Text', value: JSON.stringify(s.value ?? null),
    options: (s.options ?? []).map(o => ({ label: text(o.label), value: text(o.value) })),
  }));
}

// What sources give back is cleaned up here, so that Lumi always gets the same shape.

const text = value => (value === undefined || value === null ? '' : String(value).trim());
const list = value => (Array.isArray(value) ? value : value ? String(value).split(',') : []).map(text).filter(Boolean).join(', ');

function cover(url) {
  const at = text(url);
  if (!at || at === NO_COVER) return null;
  if (at.startsWith('//')) return `https:${at}`;
  if (/^https?:/i.test(at)) return at;
  try {
    return new URL(at, `${text(plugin.site).replace(/\/+$/, '')}/`).href;
  } catch {
    return null;
  }
}

const novels = found => (found ?? []).filter(n => n && text(n.path) && text(n.name)).map(n => ({ name: text(n.name), path: String(n.path), cover: cover(n.cover) }));

function time(value) {
  if (value === undefined || value === null || value === '') return 0;
  const at = dayjs(value).valueOf();
  return Number.isFinite(at) && at > 631152000000 && at < Date.now() + 2 * 86_400_000 ? at : 0;
}

const chapters = found => (found ?? []).filter(c => c && text(c.path)).map(c => ({
  name: text(c.name), path: String(c.path), time: time(c.releaseTime), by: list(c.scanlator), page: text(c.page),
  number: Number.isFinite(Number(c.chapterNumber)) && c.chapterNumber !== null && c.chapterNumber !== '' ? Number(c.chapterNumber) : null,
}));

const filters = () => plugin.filters && Object.fromEntries(Object.entries(plugin.filters).map(([key, f]) => [key, { type: f.type, value: f.value }]));

const jobs = {
  popular: async (page, latest) => novels(await plugin.popularNovels(page, { showLatestNovels: latest, filters: filters() })),
  search: async (words, page) => novels(await plugin.searchNovels(words, page)),
  async novel(path) {
    const n = await plugin.parseNovel(path);
    return {
      name: text(n?.name), cover: cover(n?.cover), author: list(n?.author), artist: list(n?.artist), genres: list(n?.genres),
      summary: text(n?.summary), status: text(n?.status), chapters: chapters(n?.chapters),
      pages: typeof plugin.parsePage === 'function' ? Number(n?.totalPages) || 1 : 1,
    };
  },
  page: async (path, page) => chapters((await plugin.parsePage(path, String(page)))?.chapters),
  chapter: async path => String((await plugin.parseChapter(path)) ?? ''),
};

async function call(id, job, args) {
  try {
    tell({ kind: 'done', id, result: JSON.stringify(await jobs[job](...args)) });
  } catch (e) {
    tell({ kind: 'done', id, error: text(e?.message ?? e) || 'It gave no reason.', type: text(e?.name), status: Number(e?.status) || 0 });
  }
}

globalThis.lumi = { open, call: (id, job, args) => void call(id, job, args), wait, answer, refuse, tick };
