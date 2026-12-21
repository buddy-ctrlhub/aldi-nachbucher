// Temp-Harness: exakte Viewport-Screenshots + Messung per Chrome DevTools Protocol.
const { spawn } = require('child_process');
const fs = require('fs');

const chrome = 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const [url, widthArg, heightArg, out] = process.argv.slice(2);
const width = +widthArg, height = +heightArg;
const port = 9333;
const profile = 'C:\\Users\\Alaa\\AppData\\Local\\Temp\\opencode\\aldi-chrome-profile';

const proc = spawn(chrome, ['--headless=new', '--disable-gpu', '--hide-scrollbars',
  `--remote-debugging-port=${port}`, `--user-data-dir=${profile}`, 'about:blank'], { stdio: 'ignore' });

const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  for (let i = 0; ; i++) {
    try { await fetch(`http://127.0.0.1:${port}/json/version`); break; }
    catch (e) { if (i > 60) throw new Error('chrome not up'); await sleep(200); }
  }
  const target = await (await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: 'PUT' })).json();
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  let id = 0; const pending = new Map();
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.id && pending.has(m.id)) {
      const p = pending.get(m.id); pending.delete(m.id);
      m.error ? p.reject(new Error(JSON.stringify(m.error))) : p.resolve(m.result);
    }
  };
  await new Promise(r => ws.onopen = r);
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const _id = ++id; pending.set(_id, { resolve, reject });
    ws.send(JSON.stringify({ id: _id, method, params }));
  });

  await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
  await send('Page.enable');
  await send('Page.navigate', { url });
  await sleep(2000);
  const m = await send('Runtime.evaluate', { returnByValue: true, expression: `(() => {
    const w = innerWidth, out = [];
    document.querySelectorAll('*').forEach(el => {
      const r = el.getBoundingClientRect();
      if (r.right > w + 0.5) out.push(el.tagName + '.' + (el.className || '') + ' right=' + Math.round(r.right));
    });
    return { inner: w, scroll: document.documentElement.scrollWidth, offenders: out.slice(0, 10) };
  })()` });
  console.log(JSON.stringify(m.result.value));
  const shot = await send('Page.captureScreenshot', { format: 'png' });
  fs.writeFileSync(out, Buffer.from(shot.data, 'base64'));
  ws.close(); proc.kill();
  setTimeout(() => process.exit(0), 300);
})().catch(e => { console.error(e); proc.kill(); process.exit(1); });
