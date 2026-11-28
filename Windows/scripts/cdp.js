'use strict';
// Minimal Chrome DevTools Protocol helper used by local UI verification.
// Usage: node scripts/cdp.js '<expression>' [screenshot.png]
const fs = require('node:fs');

async function main() {
  const expression = process.argv[2] || '1';
  const screenshot = process.argv[3];
  const list = await (await fetch(`http://127.0.0.1:${process.env.CDP_PORT || 9222}/json/list`)).json();
  const page = list.find((item) => item.type === 'page' && item.url.includes('/app/index.html'));
  if (!page) throw new Error('Fader page not found');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let id = 0;
  const pending = new Map();
  const events = [];
  ws.addEventListener('message', (event) => {
    const data = JSON.parse(event.data);
    if (data.id && pending.has(data.id)) {
      const { resolve, reject } = pending.get(data.id);
      pending.delete(data.id);
      if (data.error) reject(new Error(data.error.message));
      else resolve(data.result);
    } else if (data.method) {
      events.push(data);
    }
  });
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const messageId = ++id;
    pending.set(messageId, { resolve, reject });
    ws.send(JSON.stringify({ id: messageId, method, params }));
  });
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  await send('Runtime.enable');
  await send('Console.enable');
  await new Promise((r) => setTimeout(r, 250));
  const result = await send('Runtime.evaluate', {
    expression,
    awaitPromise: true,
    returnByValue: true,
    userGesture: true,
  });
  if (result.exceptionDetails) {
    console.error(JSON.stringify(result.exceptionDetails, null, 2));
  } else {
    console.log(JSON.stringify(result.result?.value, null, 2));
  }
  await new Promise((r) => setTimeout(r, 700));
  if (screenshot) {
    const shot = await send('Page.captureScreenshot', { format: 'png', fromSurface: true });
    fs.writeFileSync(screenshot, Buffer.from(shot.data, 'base64'));
    console.log('screenshot', screenshot);
  }
  ws.close();
}

main().catch((error) => { console.error(error); process.exit(1); });
