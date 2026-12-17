'use strict';

const http = require('node:http');
const { WebSocketServer, WebSocket } = require('ws');
const { randomUUID } = require('node:crypto');

const PORT = Number(process.env.PORT || 10000);
const MAX_CLIENTS_PER_ROOM = Number(process.env.MAX_CLIENTS_PER_ROOM || 20);
const MAX_ROOMS = Number(process.env.MAX_ROOMS || 500);
const MAX_MESSAGE_BYTES = 8192;
const rooms = new Map();

function clean(value, max = 32) {
  return String(value || '').replace(/[^A-Za-z0-9_.-]/g, '_').slice(0, max);
}
function send(ws, value) {
  if (ws && ws.readyState === WebSocket.OPEN) ws.send(value);
}
function closeQuietly(ws, code, reason) {
  try { if (ws && ws.readyState < WebSocket.CLOSING) ws.close(code, reason); } catch (_) { }
}

const server = http.createServer((req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  if (req.method === 'GET' && url.pathname === '/health') {
    res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store' });
    return res.end('ok\n');
  }
  if (req.method === 'GET' && url.pathname === '/rooms') {
    const lines = [];
    for (const [code, room] of rooms) {
      if (room.host.readyState === WebSocket.OPEN) {
        lines.push(`${code}|${room.name}|${room.clients.size}`);
      }
    }
    res.writeHead(200, {
      'content-type': 'text/plain; charset=utf-8',
      'cache-control': 'no-store',
      'access-control-allow-origin': '*'
    });
    return res.end(lines.length ? `${lines.join('\n')}\n` : '');
  }
  res.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' });
  res.end('not found\n');
});

const wss = new WebSocketServer({ noServer: true, maxPayload: MAX_MESSAGE_BYTES, perMessageDeflate: false });

// Application heartbeat: client replies with PONG so active free Render services
// receive inbound WebSocket traffic while a room is in use.
const heartbeat = setInterval(() => {
  for (const ws of wss.clients) {
    if (ws.readyState === WebSocket.OPEN) send(ws, 'PING');
  }
}, 30000);
server.on('upgrade', (req, socket, head) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  if (url.pathname !== '/relay') {
    socket.write('HTTP/1.1 404 Not Found\r\n\r\n');
    return socket.destroy();
  }
  wss.handleUpgrade(req, socket, head, ws => wss.emit('connection', ws, req, url));
});

wss.on('connection', (ws, req, url) => {
  const role = url.searchParams.get('role');
  const roomCode = clean(url.searchParams.get('room'), 16).toUpperCase();
  if (!/^[A-Z0-9]{4,16}$/.test(roomCode)) return closeQuietly(ws, 1008, 'invalid room');

  if (role === 'host') {
    if (rooms.has(roomCode)) return closeQuietly(ws, 1008, 'room already exists');
    if (rooms.size >= MAX_ROOMS) return closeQuietly(ws, 1013, 'relay full');
    const room = { host: ws, name: clean(url.searchParams.get('name') || 'Host', 32), clients: new Map() };
    rooms.set(roomCode, room);
    ws._afpRole = 'host';
    ws._afpRoom = roomCode;
    send(ws, `READY|${roomCode}`);
    ws.on('message', raw => {
      const message = raw.toString();
      if (message.length > MAX_MESSAGE_BYTES) return closeQuietly(ws, 1009, 'message too large');
      const first = message.indexOf('|');
      if (first < 0) return;
      const type = message.slice(0, first);
      if (type === 'PONG') return;
      if (type !== 'H') return;
      const second = message.indexOf('|', first + 1);
      if (second < 0) return;
      const clientId = message.slice(first + 1, second);
      const payload = message.slice(second + 1);
      const client = room.clients.get(clientId);
      if (client && client.readyState === WebSocket.OPEN) send(client, `DATA|${payload}`);
    });
    ws.on('close', () => {
      if (rooms.get(roomCode) !== room) return;
      rooms.delete(roomCode);
      for (const [id, client] of room.clients) {
        send(client, 'CLOSED');
        closeQuietly(client, 1012, 'host disconnected');
      }
      room.clients.clear();
    });
    ws.on('error', () => { });
    return;
  }

  if (role === 'client') {
    const room = rooms.get(roomCode);
    if (!room || room.host.readyState !== WebSocket.OPEN) return closeQuietly(ws, 1008, 'room not found on this relay');
    if (room.clients.size >= MAX_CLIENTS_PER_ROOM) return closeQuietly(ws, 1013, 'room full');
    const clientId = randomUUID().replace(/-/g, '').slice(0, 20);
    room.clients.set(clientId, ws);
    ws._afpRole = 'client';
    ws._afpRoom = roomCode;
    ws._afpClientId = clientId;
    send(ws, `READY|${roomCode}`);
    send(room.host, `JOIN|${clientId}`);
    ws.on('message', raw => {
      const message = raw.toString();
      if (message.length > MAX_MESSAGE_BYTES) return closeQuietly(ws, 1009, 'message too large');
      if (message === 'PONG') return;
      if (message.startsWith('DATA|')) send(room.host, `C|${clientId}|${message.slice(5)}`);
    });
    ws.on('close', () => {
      if (room.clients.get(clientId) === ws) room.clients.delete(clientId);
      send(room.host, `LEAVE|${clientId}`);
    });
    ws.on('error', () => { });
    return;
  }

  closeQuietly(ws, 1008, 'invalid role');
});

wss.on('close', () => clearInterval(heartbeat));

server.listen(PORT, '0.0.0.0', () => {
  console.log(`AutoFarexPull Relay listening on ${PORT}`);
});
