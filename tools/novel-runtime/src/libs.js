// What LNReader gives a source under the names `@libs/…`. Same names, same behaviour. The page checks in
// `@libs/pluginError` follow lnreader-plugins (MIT), so that a source sees the same errors here.

import { bytesToUtf8, utf8ToBytes } from './text.js';
import { Headers, fetch } from './web.js';

/** Stands for "no cover". Lumi draws its own. */
export const NO_COVER = 'lumi:no-cover';

export const NovelStatus = {
  Unknown: 'Unknown', Ongoing: 'Ongoing', Completed: 'Completed', Licensed: 'Licensed', PublishingFinished: 'Publishing Finished',
  Cancelled: 'Cancelled', OnHiatus: 'On Hiatus', STUB: 'STUB', Inactive: 'Inactive',
};

export const FilterTypes = {
  TextInput: 'Text', Picker: 'Picker', CheckboxGroup: 'Checkbox', Switch: 'Switch', ExcludableCheckboxGroup: 'XCheckbox', MultiText: 'MultiText',
};

export function isUrlAbsolute(url) {
  if (!url) return false;
  if (url.indexOf('//') === 0) return true;
  return /^[a-z][a-z0-9+.-]*:\/\/[^/]*\./i.test(url);
}

// Errors

const PluginError = {
  Captcha: 'Captcha error, please open in webview',
  Cloudflare: 'Cloudflare is blocking requests. Try again later.',
  RateLimited: 'Too many requests (429). Please try again later.',
  NotFound: 'Content not found (404), it may have been removed from this source.',
  NovelNotFound: 'Novel not found (404), it may have been removed from this source.',
  ChapterNotFound: 'Chapter not found (404), it may have been removed from this source.',
  AuthRequired: 'Authentication required. Please log in via WebView.',
  EmptyContent: 'No readable content was found.',
  InvalidResponse: 'Invalid response from source.',
  NetworkError: 'Could not reach site, please try to open in webview.',
};
const BY_STATUS = { 401: PluginError.AuthRequired, 403: PluginError.Cloudflare, 404: PluginError.NotFound, 429: PluginError.RateLimited, 503: PluginError.Cloudflare };
const CHALLENGES = ['bot verification', 'just a moment...', 'just a moment', 'redirecting...', 'you are being redirected...', 'attention required! | cloudflare'];

function createPluginError(code, { message, status, url } = {}) {
  const error = new Error(message || code);
  error.name = 'PluginError';
  error.code = code;
  if (status !== undefined) error.status = status;
  if (url) error.url = url;
  return error;
}

function httpError(status, message, url) {
  const code = BY_STATUS[status] ?? PluginError.NetworkError;
  return createPluginError(code, { status, message: message || (code === PluginError.NetworkError && status ? `The site answered with an error (${status}).` : code), url });
}

function checkResponse(response, options) {
  if (response.ok || (options?.search && response.status === 404)) return response;
  if (response.status === 404 && options?.notFoundCode) throw createPluginError(options.notFoundCode, { status: 404, message: options.message, url: response.url });
  throw httpError(response.status, options?.message, response.url);
}

const appStore = url => /^https?:\/\/(play\.google\.com|apps\.apple\.com|itunes\.apple\.com)\//i.test(url ?? '');
/** The site's name without `www.` and the ending, so `site.com` and `site.net` count as the same one. */
const siteOf = url => (/^https?:\/\/([^/?#]+)/i.exec(url ?? '')?.[1] ?? '').toLowerCase().replace(/^www\./, '').split('.').slice(0, -1).join('.');

function isChallengeHtml(html, asked, got) {
  if (appStore(got)) return false;
  if (siteOf(asked) && siteOf(got) && siteOf(asked) !== siteOf(got)) return true;
  const title = (/<title[^>]*>([^<]*)<\/title>/i.exec(html)?.[1] ?? '').trim().toLowerCase();
  return CHALLENGES.includes(title) || /\bcloudflare\b/.test(title);
}

function assertNoChallenge(html, asked, got, message) {
  if (appStore(got)) throw createPluginError(PluginError.InvalidResponse, { message: message || 'The site only sends people to its app.', url: got });
  if (isChallengeHtml(html, asked, got)) throw createPluginError(PluginError.Captcha, { status: 403, message, url: got || asked });
}

const isPluginError = e => e instanceof Error && Object.values(PluginError).includes(e.code);

// Requests

const USUAL = { Accept: '*/*', 'Accept-Language': '*', 'Sec-Fetch-Mode': 'cors', 'Cache-Control': 'max-age=0' };

function withUsual(init) {
  const headers = init?.headers instanceof Headers ? init.headers : new Headers(init?.headers);
  if (!(init?.headers instanceof Headers)) for (const [name, value] of Object.entries(USUAL)) if (!headers.has(name)) headers.set(name, value);
  return { ...init, headers };
}

const fetchApi = (url, init) => fetch(url, withUsual(init));

async function fetchText(url, init, encoding) {
  try {
    const response = await fetchApi(url, init);
    return response.ok ? await response.decoded(encoding) : '';
  } catch {
    return '';
  }
}

async function fetchProto({ proto, requestType, requestData, responseType }, url, init) {
  const { root } = globalThis.lumiMore.parseProto(proto);
  const type = root.lookupType(requestType);
  if (type.verify(requestData)) throw new Error('Invalid Proto');
  const data = type.encode(requestData).finish();
  const body = new Uint8Array(5 + data.length);
  new DataView(body.buffer).setUint32(1, data.length);
  body.set(data, 5);
  const got = await (await fetch(url, { method: 'POST', ...withUsual(init), body })).bytes();
  const length = new DataView(got.buffer, got.byteOffset).getUint32(1);
  return root.lookupType(responseType).decode(got.slice(5, 5 + length));
}

/** What a source can keep on the phone, and what the user chose in its settings. */
export function storageOf(kept, web) {
  const storage = {
    set(key, value, expires) {
      const item = { created: new Date(), value, expires: expires instanceof Date ? expires.getTime() : expires };
      kept.set(key, JSON.parse(JSON.stringify(item)));
      kept.save(key, item);
    },
    get(key, raw) {
      const item = kept.get(key);
      if (!item) return undefined;
      if (item.expires && Date.now() > item.expires) {
        storage.delete(key);
        return undefined;
      }
      return raw ? item : item.value;
    },
    delete(key) {
      if (kept.delete(key)) kept.save(key, null);
    },
    clearAll: () => storage.getAllKeys().forEach(key => storage.delete(key)),
    getAllKeys: () => [...kept.keys()],
  };
  return { storage, localStorage: { get: () => web?.local }, sessionStorage: { get: () => web?.session } };
}

export const libs = {
  '@libs/novelStatus': { NovelStatus },
  '@libs/pluginError': { PluginError, createPluginError, httpError, checkResponse, isChallengeHtml, assertNoChallenge, isPluginError },
  '@libs/fetch': { fetchApi, fetchText, fetchProto },
  '@libs/isAbsoluteUrl': { isUrlAbsolute },
  '@libs/filterInputs': { FilterTypes },
  '@libs/defaultCover': { defaultCover: NO_COVER },
  '@libs/utils': { utf8ToBytes, bytesToUtf8 },
};
