'use strict';

const esbuild = require('esbuild');
const path = require('node:path');

const root = path.resolve(__dirname, '..');

async function build() {
  const started = Date.now();
  await esbuild.build({
    entryPoints: [path.join(root, 'src/renderer/app.js')],
    outfile: path.join(root, 'src/renderer/bundle.js'),
    bundle: true,
    platform: 'browser',
    format: 'iife',
    target: ['chrome130'],
    sourcemap: false,
    minify: false,
    legalComments: 'none',
    define: {
      'process.env.NODE_ENV': '"production"',
    },
    logLevel: 'warning',
  });
  console.log(`renderer built in ${Date.now() - started}ms`);
}

build().catch((error) => {
  console.error(error);
  process.exit(1);
});
