// The parts that few sources use. Lumi only loads them for a source that mentions them.

import { gcm } from '@noble/ciphers/aes.js';
import protobuf from 'protobufjs';
import { decode, encode } from 'urlencode';

globalThis.lumiMore = { parseProto: text => protobuf.parse(text), modules: { '@libs/aes': { gcm }, urlencode: { encode, decode } } };
