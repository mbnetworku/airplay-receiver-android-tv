import { createServer } from 'node:http';
import { randomBytes } from 'node:crypto';
import { networkInterfaces } from 'node:os';
import { readFile } from 'node:fs/promises';
import { createSocket } from 'node:dgram';

const port = 8787;
const code = randomBytes(6).toString('hex');
const script = await readFile(new URL('./share.js', import.meta.url));
let offer = null;
let answer = null;

function page(sender) {
  return `<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Windows Screen Sharing</title>
<style>
body{background:#111827;color:white;font:20px system-ui;margin:3rem}
button{font:inherit;padding:.6em 1em;margin-right:.6em} code{display:block;margin:.5em 0}
body.receiving{margin:0;background:#000}video{display:none}
.receiving video{display:block;width:100vw;height:100vh;object-fit:contain}
.receiving #status{position:absolute;top:1em;left:1em;margin:0;background:#111827;padding:.5em}
</style>
<body data-mode="${sender ? 'send' : 'receive'}">
${sender ? `<h1>Windows Screen Sharing</h1>
<p>On the TV, open AirPlay Receiver → Windows sharing and enter one of these addresses.</p>
${Object.values(networkInterfaces()).flat().filter(i => i.family === 'IPv4' && !i.internal)
.map(i => `<code>${i.address}:${port}/${code}</code>`).join('')}
<p>Choose Entire Screen and enable system audio in the browser’s sharing dialog.</p>
<button id="start">Share screen</button><button id="stop" disabled>Stop sharing</button>` :
'<video autoplay playsinline></video>'}
<p id="status" role="status">${sender ? 'Ready to share' : 'Waiting for Windows to share its screen…'}</p>
<script src="/share.js"></script></body></html>`;
}

const server = createServer(async (req, res) => {
  const local = req.headers.host === '127.0.0.1:' + port &&
    (req.socket.remoteAddress === '127.0.0.1' || req.socket.remoteAddress === '::ffff:127.0.0.1');
  const path = req.url;
  function reply(status, payload = '', type = 'text/plain') {
    res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer',
      'Cross-Origin-Resource-Policy': 'same-origin',
      'Content-Security-Policy': "default-src 'none'; script-src 'self'; connect-src 'self'; style-src 'unsafe-inline'; media-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'" });
    res.end(payload);
  }
  if (path === '/' && req.method === 'GET' && local) return reply(200, page(true), 'text/html; charset=utf-8');
  if (path === '/' + code && req.method === 'GET') return reply(200, page(false), 'text/html; charset=utf-8');
  if (path === '/share.js' && req.method === 'GET') return reply(200, script, 'text/javascript');
  const sender = local && path === '/send';
  const receiver = path === '/' + code + '/signal';
  if (!sender && !receiver) return reply(404);
  if (req.method === 'GET') return reply(200, JSON.stringify(sender ? answer : offer), 'application/json');
  if (req.headers.origin !== 'http://' + req.headers.host) return reply(403);
  if (req.method === 'DELETE' && sender) {
    offer = answer = null;
    return reply(204);
  }
  if (req.method !== 'POST' || req.headers['content-type'] !== 'application/json') return reply(405);
  try {
    let body = '';
    for await (const chunk of req) {
      body += chunk;
      if (body.length > 65536) return reply(413);
    }
    const message = JSON.parse(body);
    if (!message || typeof message.sdp !== 'string' || typeof message.id !== 'string' ||
        message.type !== (sender ? 'offer' : 'answer')) return reply(400);
    if (sender) {
      offer = message;
      answer = null;
    } else {
      if (message.id !== offer?.id || answer) return reply(409);
      answer = message;
    }
    reply(204);
  } catch {
    reply(400);
  }
});
server.requestTimeout = 10000;
server.listen(port, '0.0.0.0', () => {
  console.log('Open http://127.0.0.1:' + port + ' in Chrome or Edge. Keep this window open.');
  const discovery = createSocket('udp4');
  discovery.bind(0, () => {
    discovery.setBroadcast(true);
    const announce = () => {
      const message = Buffer.from('MB_SCREEN_SHARE_V1|' + code);
      for (const iface of Object.values(networkInterfaces()).flat()) {
        if (iface.family !== 'IPv4' || iface.internal) continue;
        const ip = iface.address.split('.').map(Number);
        const mask = iface.netmask.split('.').map(Number);
        const broadcast = ip.map((part, index) => (part | (~mask[index] & 255)) & 255).join('.');
        discovery.send(message, 8788, broadcast, error => {
          if (error) console.error('TV discovery failed:', error.message);
        });
      }
    };
    announce();
    setInterval(announce, 2500);
  });
});
