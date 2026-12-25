// fetch and what belongs to it, as far as novel sources use it. Lumi makes the requests: the sandbox has no internet.

import { URL, URLSearchParams } from 'whatwg-url-without-unicode';
import { ask, clearTimer, setInterval, setTimeout, tell } from './line.js';
import { TextDecoder, TextEncoder, asBytes, atob, base64ToBytes, btoa, bytesToBase64, bytesToUtf8, utf8ToBytes } from './text.js';

export class Headers {
  #all = new Map();
  constructor(from) {
    const pairs = !from ? [] : from instanceof Headers || Array.isArray(from) ? from : Object.entries(from);
    for (const [name, value] of pairs) this.append(name, value);
  }
  append(name, value) {
    const key = String(name).toLowerCase();
    this.#all.set(key, this.#all.has(key) ? `${this.#all.get(key)}, ${value}` : String(value));
  }
  set(name, value) {
    this.#all.set(String(name).toLowerCase(), String(value));
  }
  get(name) {
    return this.#all.get(String(name).toLowerCase()) ?? null;
  }
  getSetCookie() {
    return this.has('set-cookie') ? this.get('set-cookie').split(/, (?=[^;,=\s]+=)/) : [];
  }
  has(name) {
    return this.#all.has(String(name).toLowerCase());
  }
  delete(name) {
    this.#all.delete(String(name).toLowerCase());
  }
  forEach(run, self) {
    for (const [name, value] of this) run.call(self, value, name, this);
  }
  keys() {
    return this.#all.keys();
  }
  values() {
    return this.#all.values();
  }
  entries() {
    return this.#all.entries();
  }
  [Symbol.iterator]() {
    return this.#all.entries();
  }
}

export class FormData {
  #all = [];
  append(name, value) {
    this.#all.push([String(name), String(value)]);
  }
  set(name, value) {
    this.delete(name);
    this.append(name, value);
  }
  delete(name) {
    this.#all = this.#all.filter(([n]) => n !== name);
  }
  get(name) {
    return this.#all.find(([n]) => n === name)?.[1] ?? null;
  }
  getAll(name) {
    return this.#all.filter(([n]) => n === name).map(([, v]) => v);
  }
  has(name) {
    return this.#all.some(([n]) => n === name);
  }
  forEach(run) {
    this.#all.forEach(([n, v]) => run(v, n, this));
  }
  entries() {
    return this.#all[Symbol.iterator]();
  }
  [Symbol.iterator]() {
    return this.entries();
  }
}

class Blob {
  constructor(parts = [], { type = '' } = {}) {
    const all = parts.map(p => (p instanceof Blob ? p.bytes : asBytes(p) ?? utf8ToBytes(p)));
    this.bytes = new Uint8Array(all.reduce((n, p) => n + p.length, 0));
    all.reduce((at, p) => (this.bytes.set(p, at), at + p.length), 0);
    this.type = type;
  }
  get size() {
    return this.bytes.length;
  }
  async text() {
    return bytesToUtf8(this.bytes);
  }
  async arrayBuffer() {
    return this.bytes.slice().buffer;
  }
}

export class Response {
  #body;
  /** `body` is a number when Lumi has it. Then it only comes over once somebody wants it. */
  constructor(body = '', { status = 200, statusText = '', headers, url = '', redirected = false } = {}) {
    this.#body = body;
    this.status = status;
    this.statusText = statusText;
    this.headers = headers instanceof Headers ? headers : new Headers(headers);
    this.url = url;
    this.redirected = redirected;
    this.ok = status >= 200 && status < 300;
    this.type = 'basic';
    this.bodyUsed = false;
  }
  async decoded(encoding = 'utf-8') {
    this.bodyUsed = true;
    if (typeof this.#body === 'number') return ask('text', { of: this.#body, encoding });
    return typeof this.#body === 'string' ? this.#body : bytesToUtf8(asBytes(this.#body) ?? new Uint8Array(0));
  }
  text() {
    return this.decoded();
  }
  async json() {
    return JSON.parse(await this.text());
  }
  async bytes() {
    this.bodyUsed = true;
    if (typeof this.#body === 'number') return base64ToBytes(await ask('bytes', { of: this.#body }));
    return typeof this.#body === 'string' ? utf8ToBytes(this.#body) : asBytes(this.#body) ?? new Uint8Array(0);
  }
  async arrayBuffer() {
    return (await this.bytes()).slice().buffer;
  }
  async blob() {
    return new Blob([await this.bytes()], { type: this.headers.get('content-type') ?? '' });
  }
  clone() {
    return new Response(this.#body, this);
  }
}

class Request {
  constructor(from, init = {}) {
    Object.assign(this, from instanceof Request ? from : { url: String(from) }, init);
    this.method = this.method ?? 'GET';
    this.headers = new Headers(this.headers);
  }
}

function packBody(body, headers) {
  if (body === undefined || body === null) return {};
  if (body instanceof FormData) return { form: [...body] };
  if (body instanceof Blob) return { base64: bytesToBase64(body.bytes) };
  const bytes = asBytes(body);
  if (bytes) return { base64: bytesToBase64(bytes) };
  if (!headers.has('content-type')) headers.set('content-type', body instanceof URLSearchParams ? 'application/x-www-form-urlencoded;charset=UTF-8' : 'text/plain;charset=UTF-8');
  return { text: String(body) };
}

export async function fetch(target, init = {}) {
  const from = target instanceof Request ? { ...target, ...init } : { ...init, url: String(target?.href ?? target) };
  if (init.signal?.aborted) throw new AbortError();
  const headers = new Headers(from.headers);
  const answer = ask('fetch', {
    url: from.url,
    method: String(from.method ?? 'GET').toUpperCase(),
    ...packBody(from.body, headers),
    headers: [...headers],
    follow: from.redirect !== 'manual' && from.redirect !== 'error',
  });
  const stopped = init.signal && new Promise((_, no) => init.signal.addEventListener('abort', () => no(new AbortError())));
  const got = await (stopped ? Promise.race([answer, stopped]) : answer);
  return new Response(got.body, { ...got, headers: new Headers(got.headers) });
}

class AbortError extends Error {
  constructor() {
    super('The operation was aborted.');
    this.name = 'AbortError';
  }
}

class AbortSignal {
  aborted = false;
  #ears = [];
  addEventListener(_, run) {
    this.#ears.push(run);
  }
  removeEventListener(_, run) {
    this.#ears = this.#ears.filter(e => e !== run);
  }
  throwIfAborted() {
    if (this.aborted) throw new AbortError();
  }
  stop() {
    if (this.aborted) return;
    this.aborted = true;
    this.onabort?.();
    this.#ears.forEach(run => run());
  }
  static timeout(ms) {
    const signal = new AbortSignal();
    setTimeout(() => signal.stop(), ms);
    return signal;
  }
}

class AbortController {
  signal = new AbortSignal();
  abort() {
    this.signal.stop();
  }
}

const log = level => (...all) => tell({ kind: 'log', level, text: all.map(a => (a instanceof Error ? a.stack : typeof a === 'string' ? a : JSON.stringify(a))).join(' ').slice(0, 2000) });

/** Puts everything where scripts look for it. */
export function install(on) {
  const all = {
    URL, URLSearchParams, Headers, FormData, Blob, Response, Request, AbortController, AbortSignal, TextEncoder, TextDecoder, atob, btoa, fetch,
    setTimeout, setInterval, clearTimeout: clearTimer, clearInterval: clearTimer,
    setImmediate: run => setTimeout(run, 0), queueMicrotask: run => void Promise.resolve().then(run),
    console: { log: log('log'), info: log('info'), warn: log('warn'), error: log('error'), debug: log('debug') },
    self: on, window: on, global: on,
  };
  for (const [name, value] of Object.entries(all)) {
    Object.defineProperty(on, name, { value, writable: true, configurable: true, enumerable: false });
  }
}
