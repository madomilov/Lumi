// Packs the runtime for novel sources into Lumi. Run `npm ci --ignore-scripts && npm run build` after changing anything here.

import { build } from 'esbuild';
import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const here = path => fileURLToPath(new URL(path, import.meta.url));

const packages = new Set();

for (const name of ['core', 'more']) {
  const result = await build({
    entryPoints: [here(`src/${name}.js`)],
    outfile: here(`../../app/src/main/assets/novels/${name}.js`),
    bundle: true, minify: true, format: 'iife', platform: 'browser', target: 'chrome110', charset: 'utf8', legalComments: 'none', metafile: true,
    alias: { fs: here('src/nothing.js'), path: here('src/nothing.js'), buffer: here('node_modules/buffer/index.js'), string_decoder: here('node_modules/string_decoder/lib/string_decoder.js') },
    inject: name === 'more' ? [here('src/buffer.js')] : [],
    define: { 'process.env.NODE_ENV': '"production"', global: 'globalThis' },
  });
  for (const [file, { bytes }] of Object.entries(result.metafile.outputs)) console.log(file.split('/').pop(), `${Math.round(bytes / 1024)} KB`);
  for (const file of Object.keys(result.metafile.inputs)) {
    const found = file.match(/.*node_modules\/(@[^/]+\/[^/]+|[^/]+)/);
    if (found) packages.add(found[0]);
  }
}

// Every library that ended up inside goes along with its licence.
const texts = [...packages].sort().map(folder => {
  const root = existsSync(folder) ? folder : here(folder);
  const about = JSON.parse(readFileSync(`${root}/package.json`, 'utf8'));
  const licence = readdirSync(root).find(f => /^licen[cs]e/i.test(f));
  if (!licence) console.warn(`${about.name} ${about.version} has no licence file, it says "${about.license}"`);
  return `${about.name} ${about.version} (${about.license})\n\n${licence ? readFileSync(`${root}/${licence}`, 'utf8').trim() : ''}`;
});
writeFileSync(here('../../app/src/main/assets/novels/LICENSES.txt'), `core.js and more.js contain these libraries.\n\n${texts.join(`\n\n${'-'.repeat(80)}\n\n`)}\n`);
console.log(packages.size, 'licences');
