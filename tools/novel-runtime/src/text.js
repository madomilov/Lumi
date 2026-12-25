// UTF-8 and base64. The sandbox is a bare V8, without any of the web's own helpers.

export function utf8ToBytes(text) {
  const out = [];
  for (const letter of String(text)) {
    let c = letter.codePointAt(0);
    if (c >= 0xd800 && c <= 0xdfff) c = 0xfffd;
    if (c < 0x80) out.push(c);
    else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 63));
    else if (c < 0x10000) out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
    else out.push(0xf0 | (c >> 18), 0x80 | ((c >> 12) & 63), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
  }
  return new Uint8Array(out);
}

export function bytesToUtf8(bytes) {
  let out = '';
  let part = [];
  const add = c => {
    part.push(c);
    if (part.length > 4096) {
      out += String.fromCodePoint(...part);
      part = [];
    }
  };
  for (let i = 0; i < bytes.length; ) {
    const b = bytes[i++];
    if (b < 0x80) {
      add(b);
      continue;
    }
    const more = b >= 0xf0 && b < 0xf5 ? 3 : b >= 0xe0 ? 2 : b >= 0xc2 ? 1 : 0;
    if (!more || b >= 0xf5) {
      add(0xfffd);
      continue;
    }
    let c = b & (0x3f >> more);
    let n = 0;
    while (n < more && i < bytes.length && (bytes[i] & 0xc0) === 0x80) {
      c = (c << 6) | (bytes[i++] & 63);
      n++;
    }
    const smallest = [0, 0x80, 0x800, 0x10000][more];
    add(n < more || c < smallest || c > 0x10ffff || (c >= 0xd800 && c <= 0xdfff) ? 0xfffd : c);
  }
  return out + String.fromCodePoint(...part);
}

const ABC = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
const VALUE = Object.fromEntries([...ABC].map((c, i) => [c, i]));

export function bytesToBase64(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const n = (bytes[i] << 16) | ((bytes[i + 1] ?? 0) << 8) | (bytes[i + 2] ?? 0);
    out += ABC[n >> 18] + ABC[(n >> 12) & 63] + (i + 1 < bytes.length ? ABC[(n >> 6) & 63] : '=') + (i + 2 < bytes.length ? ABC[n & 63] : '=');
  }
  return out;
}

export function base64ToBytes(text) {
  const clean = String(text).replace(/[\t\n\f\r ]/g, '').replace(/=+$/, '');
  if (/[^A-Za-z0-9+/]/.test(clean) || clean.length % 4 === 1) throw new Error('The string to be decoded is not correctly encoded.');
  const out = new Uint8Array(Math.floor((clean.length * 3) / 4));
  let bits = 0;
  let have = 0;
  let at = 0;
  for (const c of clean) {
    bits = (bits << 6) | VALUE[c];
    have += 6;
    if (have >= 8) {
      have -= 8;
      out[at++] = (bits >> have) & 255;
    }
  }
  return out;
}

export function btoa(text) {
  const bytes = new Uint8Array(String(text).length);
  for (let i = 0; i < bytes.length; i++) {
    const c = String(text).charCodeAt(i);
    if (c > 255) throw new Error('The string to be encoded contains characters outside of the Latin1 range.');
    bytes[i] = c;
  }
  return bytesToBase64(bytes);
}

export function atob(text) {
  let out = '';
  for (const b of base64ToBytes(text)) out += String.fromCharCode(b);
  return out;
}

export class TextEncoder {
  get encoding() {
    return 'utf-8';
  }
  encode(text = '') {
    return utf8ToBytes(text);
  }
}

export class TextDecoder {
  constructor(encoding = 'utf-8') {
    this.encoding = String(encoding).toLowerCase();
    if (!/^(utf-?8|unicode-1-1-utf-8|us-ascii|ascii)$/.test(this.encoding)) throw new RangeError(`Use fetchText(url, init, '${encoding}') for this encoding.`);
  }
  decode(data = new Uint8Array(0)) {
    const bytes = asBytes(data);
    return bytesToUtf8(bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf ? bytes.subarray(3) : bytes);
  }
}

export function asBytes(data) {
  if (data instanceof Uint8Array) return data;
  if (ArrayBuffer.isView(data)) return new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
  if (data instanceof ArrayBuffer) return new Uint8Array(data);
  return null;
}
