'use strict';

const { spawn } = require('node:child_process');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const env = { ...process.env };
delete env.ELECTRON_RUN_AS_NODE;

const build = spawn(process.execPath, [path.join(root, 'scripts/build-renderer.js')], {
  stdio: 'inherit', env,
});
build.on('exit', (code) => {
  if (code !== 0) process.exit(code);
  const electron = require('electron');
  const child = spawn(electron, ['.', '--dev'], {
    cwd: root,
    stdio: 'inherit',
    env,
  });
  child.on('exit', (exitCode) => process.exit(exitCode ?? 0));
});
