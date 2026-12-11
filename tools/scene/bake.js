// Paints every scenery picture of the Drive scene into app/src/main/assets/scene/drive (PNG here; pack.py makes
// them WebP). Needs: npm i three playwright (any headless Chromium).   node tools/scene/bake.js [name ...]
// PASS=albedo node bake.js g_   paints the garage unlit as a_<name>.png plus room_<name>.json, for gi.py to light.
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path');
const root = __dirname, outDir = process.env.OUT || path.join(root, 'out');
const LEVELS = [0, 0.4, 1.2, 3.6];                    // DriveScene.LEVELS
const jobs = [], ALBEDO = process.env.PASS === 'albedo';
LEVELS.forEach((l, i) => {
  jobs.push([`hw_ground_${i}`, `t=ground&level=${l}&w=1024&h=${i < 2 ? 512 : 256}`]);
  jobs.push([`hw_trees_${i}`, `t=trees&level=${l}&w=${i < 2 ? 2048 : 1024}&h=384`]);
  jobs.push([`hw_rail_${i}`, `t=rail&level=${l}&w=256&h=64`]);
});
for (const [n, w, h] of [['floor', 1024, 896], ['ceil', 512, 448], ['back', 1280, 288], ['front', 1024, 230], ['left', 1120, 288], ['right', 1024, 264]])
  jobs.push([`g_${n}`, `t=${n}&w=${w}&h=${h}`]);
const want = process.argv.slice(2);
const types = { '.html': 'text/html', '.js': 'text/javascript' };
const srv = http.createServer((req, res) => {
  const p = path.join(root, decodeURIComponent(req.url.split('?')[0]));
  if (!p.startsWith(root) || !fs.existsSync(p)) { res.writeHead(404); return res.end(); }
  res.writeHead(200, { 'Content-Type': types[path.extname(p)] || 'application/octet-stream' });
  fs.createReadStream(p).pipe(res);
}).listen(8766, async () => {
  fs.mkdirSync(outDir, { recursive: true });
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  for (const [name, query] of jobs) {
    if (want.length && !want.some(w => name.startsWith(w))) continue;
    const page = await browser.newPage();
    page.on('pageerror', e => console.log(name, 'ERR', e.message));
    if (ALBEDO && !name.startsWith('g_')) { await page.close(); continue; }
    await page.goto('http://localhost:8766/bake.html?' + query + (ALBEDO ? '&pass=albedo' : ''));
    await page.waitForFunction('window.RESULT', null, { timeout: 600000 });
    const url = await page.evaluate('window.RESULT');
    fs.writeFileSync(path.join(outDir, (ALBEDO ? 'a_' + name.slice(2) : name) + '.png'), Buffer.from(url.split(',')[1], 'base64'));
    if (ALBEDO) fs.writeFileSync(path.join(outDir, 'room_' + name.slice(2) + '.json'), await page.evaluate('window.SCENE'));
    await page.close();
    console.log('painted', name);
  }
  await browser.close(); srv.close();
});
