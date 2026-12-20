'use strict';

const http = require('node:http');
const { WebSocketServer, WebSocket } = require('ws');
const { randomUUID, createHash } = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const RELAY_VERSION = '2.0.0';
const LEGACY_PROTOCOL_VERSION = 1;
const CURRENT_PROTOCOL_VERSION = 2;
const PORT = Number(process.env.PORT || 10000);
const MAX_CLIENTS_PER_ROOM = Number(process.env.MAX_CLIENTS_PER_ROOM || 20);
const MAX_ROOMS = Number(process.env.MAX_ROOMS || 500);
const MAX_MESSAGE_BYTES = 8192;
const MAX_COORDINATE = 30000000;
const DATA_FILE = process.env.AFP_DATA_FILE || path.join(__dirname, 'data', 'rooms.json');
const SUPABASE_URL = String(process.env.SUPABASE_URL || '').replace(/\/+$/, '');
const SUPABASE_SECRET_KEY = process.env.SUPABASE_SECRET_KEY || '';
const USE_SUPABASE = Boolean(SUPABASE_URL && SUPABASE_SECRET_KEY);
const rooms = new Map();
const discoverySessions = new Map();
const hostScopes = new Map();
const BUS_MAX_PAYLOAD = 4096;
const BUS_RATE_WINDOW_MS = 60000;
const BUS_RATE_LIMIT = 30;
const DISCOVERY_TIMEOUT_MS = 1800;
const DISCOVERY_MIN_INTERVAL_MS = 3000;

function clean(value, max = 32) {
  return String(value || '').replace(/[^A-Za-z0-9_.-]/g, '_').slice(0, max);
}
function ownerHash(token) {
  return createHash('sha256').update(String(token || '')).digest('hex');
}
function send(ws, value) {
  if (ws && ws.readyState === WebSocket.OPEN) ws.send(value);
}
function closeQuietly(ws, code, reason) {
  try { if (ws && ws.readyState < WebSocket.CLOSING) ws.close(code, reason); } catch (_) { }
}
function finishDiscovery(session) {
  if (!session || session.finished) return;
  session.finished = true;
  clearTimeout(session.timer);
  const ranked = [];
  for (const host of session.results.values()) {
    if (host.world !== session.world) continue;
    const dx = session.x - host.x, dy = session.y - host.y, dz = session.z - host.z;
    const distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
    const bucket = distance < 128 ? 'NEAR' : distance < 1024 ? 'MEDIUM' : 'FAR';
    ranked.push({ room: host.room, name: host.name, bucket, rank: bucket === 'NEAR' ? 0 : bucket === 'MEDIUM' ? 1 : 2 });
  }
  ranked.sort((a, b) => a.rank - b.rank || a.room.localeCompare(b.room));
  for (const item of ranked) send(session.client, `DISCOVER_RESULT|${session.id}|${item.room}|${item.name}|${item.bucket}`);
  send(session.client, `DISCOVER_DONE|${session.id}`);
  discoverySessions.delete(session.id);
}
function startDiscovery(ws, message) {
  const fields = message.split('|');
  if (fields.length !== 6 || !/^[A-Za-z0-9_-]{8,64}$/.test(fields[1]) || !/^[a-f0-9]{64}$/.test(fields[2])) return;
  const now = Date.now();
  if (now - (ws._afpLastDiscoverAt || 0) < DISCOVERY_MIN_INTERVAL_MS) return;
  ws._afpLastDiscoverAt = now;
  const x = Number(fields[3]), y = Number(fields[4]), z = Number(fields[5]);
  if (![x, y, z].every(Number.isFinite) || [x, y, z].some(v => Math.abs(v) > MAX_COORDINATE)) return;
  const session = { id: fields[1], client: ws, world: fields[2], x, y, z, pending: new Set(), results: new Map(), finished: false, timer: null };
  const old = discoverySessions.get(session.id);
  if (old) finishDiscovery(old);
  discoverySessions.set(session.id, session);
  for (const [roomCode, room] of rooms) {
    const host = room.host;
    if (!host || host.readyState !== WebSocket.OPEN) continue;
    session.pending.add(roomCode);
    send(host, `DISCOVER|${session.id}`);
  }
  session.timer = setTimeout(() => finishDiscovery(session), DISCOVERY_TIMEOUT_MS);
  if (session.pending.size === 0) finishDiscovery(session);
}
function acceptHostDiscoveryResponse(ws, message) {
  const fields = message.split('|');
  if (fields.length !== 6 || !/^[A-Za-z0-9_-]{8,64}$/.test(fields[1]) || !/^[a-f0-9]{64}$/.test(fields[2])) return;
  const session = discoverySessions.get(fields[1]);
  if (!session || session.finished || !session.pending.has(ws._afpRoom)) return;
  const x = Number(fields[3]), y = Number(fields[4]), z = Number(fields[5]);
  if (![x, y, z].every(Number.isFinite) || [x, y, z].some(v => Math.abs(v) > MAX_COORDINATE)) return;
  const room = rooms.get(ws._afpRoom);
  if (!room || room.host !== ws) return;
  session.results.set(ws._afpRoom, { room: ws._afpRoom, name: room.name, world: fields[2], x, y, z });
  session.pending.delete(ws._afpRoom);
  if (session.pending.size === 0) finishDiscovery(session);
}
function supabaseHeaders(extra = {}) {
  return {
    // Supabase's new sb_secret_* keys are opaque API keys, not JWTs.
    // Send them only as apikey; do not put them in Authorization: Bearer.
    apikey: SUPABASE_SECRET_KEY,
    'Content-Type': 'application/json',
    ...extra
  };
}
async function supabaseRequest(pathname, options = {}) {
  const response = await fetch(`${SUPABASE_URL}/rest/v1/${pathname}`, {
    ...options,
    headers: supabaseHeaders(options.headers || {}),
    signal: AbortSignal.timeout(10000)
  });
  if (!response.ok) {
    const body = await response.text().catch(() => '');
    throw new Error(`Supabase HTTP ${response.status}: ${body.slice(0, 300)}`);
  }
  if (response.status === 204) return [];
  const text = await response.text();
  return text ? JSON.parse(text) : [];
}
function persistRoomsToDisk() {
  const data = [...rooms.entries()].map(([code, room]) => ({
    code, name: room.name, ownerHash: room.ownerHash
  }));
  fs.mkdirSync(path.dirname(DATA_FILE), { recursive: true });
  const temp = `${DATA_FILE}.tmp`;
  fs.writeFileSync(temp, JSON.stringify({ version: 2, rooms: data }), { mode: 0o600 });
  fs.renameSync(temp, DATA_FILE);
}
async function persistRoom(code, room) {
  if (USE_SUPABASE) {
    await supabaseRequest('afp_rooms?on_conflict=room_code', {
      method: 'POST',
      headers: { Prefer: 'resolution=ignore-duplicates,return=minimal' },
      body: JSON.stringify({
        room_code: code,
        owner_hash: room.ownerHash,
        display_name: room.name
      })
    });
    const rows = await supabaseRequest(`afp_rooms?room_code=eq.${encodeURIComponent(code)}&select=owner_hash`);
    if (!rows.length || rows[0].owner_hash !== room.ownerHash) {
      throw new Error('room code is already permanently assigned to another Host');
    }
  } else {
    persistRoomsToDisk();
  }
}

async function updateRoomDisplayName(code, room) {
  if (USE_SUPABASE) {
    await supabaseRequest(
      `afp_rooms?room_code=eq.${encodeURIComponent(code)}&owner_hash=eq.${encodeURIComponent(room.ownerHash)}`,
      { method: 'PATCH', body: JSON.stringify({ display_name: room.name }) }
    );
  } else {
    persistRoomsToDisk();
  }
}
async function loadRooms() {
  if (USE_SUPABASE) {
    const rows = await supabaseRequest('afp_rooms?select=room_code,owner_hash,display_name&order=created_at.asc');
    for (const row of rows) {
      if (/^[A-Z0-9]{4,16}$/.test(row.room_code || '') && /^[a-f0-9]{64}$/.test(row.owner_hash || '')) {
        rooms.set(row.room_code, {
          name: clean(row.display_name || 'Host', 32),
          ownerHash: row.owner_hash,
          host: null,
          clients: new Map(),
        });
      }
    }
    console.log(`[AFP Relay] Restored ${rooms.size} permanent rooms from Supabase.`);
    return;
  }
  try {
    const parsed = JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'));
    for (const item of (parsed.rooms || [])) {
      if (/^[A-Z0-9]{4,16}$/.test(item.code || '') && /^[a-f0-9]{64}$/.test(item.ownerHash || '')) {
        rooms.set(item.code, {
          name: clean(item.name || 'Host', 32),
          ownerHash: item.ownerHash,
          host: null,
          clients: new Map(),
        });
      }
    }
    console.warn(`[AFP Relay] Restored ${rooms.size} rooms from local JSON. This is NOT durable on ephemeral hosting.`);
  } catch (error) {
    if (error.code !== 'ENOENT') console.error('[AFP Relay] Could not load local room registry:', error.message);
  }
}

const server = http.createServer((req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  if (req.method === 'GET' && url.pathname === '/protocol') {
    res.writeHead(200, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', 'access-control-allow-origin': '*' });
    return res.end(JSON.stringify({ relayVersion: RELAY_VERSION, currentProtocol: CURRENT_PROTOCOL_VERSION, legacyProtocols: [LEGACY_PROTOCOL_VERSION], websocketPath: '/relay', compatibility: { legacyHost: true, legacyClient: true, legacyDiscover: true }, capabilities: ['room-relay', 'lan-independent-discover', 'coarse-proximity', 'heartbeat-timeout', 'host-bus-v2', 'host-bus-e2e-x25519-aesgcm'] }));
  }
  if (req.method === 'GET' && url.pathname === '/health') {
    res.writeHead(200, {
      'content-type': 'application/json; charset=utf-8',
      'cache-control': 'no-store'
    });
    return res.end(JSON.stringify({
      ok: true,
      relayVersion: RELAY_VERSION,
      protocol: CURRENT_PROTOCOL_VERSION,
      legacyProtocols: [LEGACY_PROTOCOL_VERSION],
      persistence: USE_SUPABASE ? 'supabase' : 'local-json',
      rooms: rooms.size
    }));
  }
  if (req.method === 'GET' && (url.pathname === '/rooms' || url.pathname === '/rooms.json')) {
    const entries = [];
    for (const [code, room] of rooms) {
      const online = room.host?.readyState === WebSocket.OPEN;
      entries.push({
        room: code,
        name: room.name,
        status: online ? 'online' : 'offline',
        clients: [...room.clients.values()].filter(client => client.readyState === WebSocket.OPEN).length,
        transport: 'INT'
      });
    }
    res.writeHead(200, {
      'content-type': url.pathname.endsWith('.json') ? 'application/json; charset=utf-8' : 'text/plain; charset=utf-8',
      'cache-control': 'no-store',
      'access-control-allow-origin': '*'
    });
    if (url.pathname.endsWith('.json')) return res.end(JSON.stringify({ rooms: entries }));
    const lines = entries.map(room => `${room.room}|${room.name}|${room.clients}|${room.status === 'online' ? 'online' : 'waiting'}`);
    return res.end(lines.length ? `${lines.join('\n')}\n` : '');
  }
  res.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' });
  res.end('not found\\n');
});

const wss = new WebSocketServer({ noServer: true, maxPayload: MAX_MESSAGE_BYTES, perMessageDeflate: false });
const HEARTBEAT_INTERVAL_MS = 5000;
const HEARTBEAT_TIMEOUT_MS = 20000;
const heartbeat = setInterval(() => {
  const now = Date.now();
  for (const ws of wss.clients) {
    if (ws.readyState !== WebSocket.OPEN) continue;
    if (ws._afpLastPongAt && now - ws._afpLastPongAt > HEARTBEAT_TIMEOUT_MS) {
      closeQuietly(ws, 4000, 'heartbeat timeout');
      continue;
    }
    send(ws, 'PING');
  }
}, HEARTBEAT_INTERVAL_MS);

server.on('upgrade', (req, socket, head) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  if (url.pathname !== '/relay') {
    socket.write('HTTP/1.1 404 Not Found\\r\\n\\r\\n');
    return socket.destroy();
  }
  wss.handleUpgrade(req, socket, head, ws => wss.emit('connection', ws, req, url));
});

wss.on('connection', async (ws, req, url) => {
  const role = url.searchParams.get('role');
  ws._afpConnectedAt = Date.now();
  ws._afpLastPongAt = Date.now();
  ws._afpProtocol = Number(url.searchParams.get('protocol') || LEGACY_PROTOCOL_VERSION);
  if (![LEGACY_PROTOCOL_VERSION, CURRENT_PROTOCOL_VERSION].includes(ws._afpProtocol)) return closeQuietly(ws, 1002, 'unsupported protocol version');
  if (role === 'discover') {
    ws._afpRole = 'discover';
    send(ws, 'READY|DISCOVER');
    ws.on('message', raw => {
      const message = raw.toString();
      if (Buffer.byteLength(message, 'utf8') > MAX_MESSAGE_BYTES) return closeQuietly(ws, 1009, 'message too large');
      if (message === 'PONG') { ws._afpLastPongAt = Date.now(); return; }
      if (message.startsWith('DISCOVER_REQ|')) startDiscovery(ws, message);
    });
    ws.on('close', () => {
      for (const session of discoverySessions.values()) if (session.client === ws) finishDiscovery(session);
    });
    ws.on('error', () => { });
    return;
  }
  const roomCode = clean(url.searchParams.get('room'), 16).toUpperCase();
  if (!/^[A-Z0-9]{4,16}$/.test(roomCode)) return closeQuietly(ws, 1008, 'invalid room');

  if (role === 'host') {
    const token = url.searchParams.get('owner') || '';
    if (token.length < 32 || token.length > 128) return closeQuietly(ws, 1008, 'host identity required');
    let room = rooms.get(roomCode);
    if (room) {
      if (room.ownerHash !== ownerHash(token)) return closeQuietly(ws, 1008, 'room belongs to another host');
      if (room.host && room.host.readyState === WebSocket.OPEN) return closeQuietly(ws, 1008, 'host already online');
      const hostName = clean(url.searchParams.get('name') || room.name || 'Host', 32);
      if (room.name !== hostName) {
        room.name = hostName;
        try {
          await updateRoomDisplayName(roomCode, room);
        } catch (error) {
          console.error('[AFP Relay] Could not update Host display name:', error.message);
        }
      }
    } else {
      if (rooms.size >= MAX_ROOMS) return closeQuietly(ws, 1013, 'relay full');
      room = {
        name: clean(url.searchParams.get('name') || 'Host', 32),
        ownerHash: ownerHash(token),
        host: null,
        clients: new Map(),
      };
      try {
        await persistRoom(roomCode, room);
      } catch (error) {
        console.error('[AFP Relay] Room persistence failed:', error.message);
        return closeQuietly(ws, 1011, 'room storage unavailable');
      }
      rooms.set(roomCode, room);
    }

    room.host = ws;
    ws._afpRole = 'host';
    ws._afpRoom = roomCode;
    ws._afpPeerKey = roomCode + ':HOST';
    send(ws, `READY|${roomCode}`);
    for (const [id, client] of room.clients) {
      if (client.readyState === WebSocket.OPEN) {
        send(client, 'STATUS|ONLINE');
        send(ws, `JOIN|${id}`);
        const pending = client._afpPending || [];
        client._afpPending = [];
        for (const payload of pending) send(ws, `C|${id}|${payload}`);
      }
    }
    ws.on('message', raw => {
      const message = raw.toString();
      if (Buffer.byteLength(message, 'utf8') > MAX_MESSAGE_BYTES) return closeQuietly(ws, 1009, 'message too large');
      if (message === 'PONG') { ws._afpLastPongAt = Date.now(); return; }
      if (message === 'SCOPE|CLEAR') {
        if (ws._afpProtocol !== CURRENT_PROTOCOL_VERSION) return;
        const previous = ws._afpScope;
        if (previous && hostScopes.has(previous)) {
          const peers = hostScopes.get(previous);
          peers.delete(ws);
          for (const peer of peers) if (peer.readyState === WebSocket.OPEN) send(peer, `KEY_OUT|${ws._afpRoom}`);
          if (peers.size === 0) hostScopes.delete(previous);
        }
        ws._afpScope = null;
        ws._afpBusPublicKey = null;
        return;
      }
      if (message.startsWith('SCOPE|')) {
        if (ws._afpProtocol !== CURRENT_PROTOCOL_VERSION) return;
        const fields = message.split('|');
        if (fields.length !== 3 || !/^[a-f0-9]{64}$/.test(fields[1])) return;
        const encodedKey = fields[2];
        if (encodedKey.length > 256 || !/^[A-Za-z0-9+/]+={0,2}$/.test(encodedKey)) return;
        let publicKey;
        try {
          const decodedKey = Buffer.from(encodedKey, 'base64');
          if (decodedKey.length < 32 || decodedKey.length > 128 || decodedKey.toString('base64') !== encodedKey) return;
          publicKey = encodedKey;
        } catch (_) { return; }
        const scope = fields[1];
        const previous = ws._afpScope;
        if (previous && hostScopes.has(previous)) {
          const previousPeers = hostScopes.get(previous);
          previousPeers.delete(ws);
          for (const peer of previousPeers) if (peer.readyState === WebSocket.OPEN) send(peer, `KEY_OUT|${ws._afpRoom}`);
          if (previousPeers.size === 0) hostScopes.delete(previous);
        }
        ws._afpScope = scope;
        ws._afpBusPublicKey = publicKey;
        if (!hostScopes.has(scope)) hostScopes.set(scope, new Set());
        const peers = hostScopes.get(scope);
        for (const peer of peers) {
          if (peer !== ws && peer.readyState === WebSocket.OPEN && peer._afpBusPublicKey)
            send(ws, `KEY_IN|${peer._afpRoom}|${peer._afpBusPublicKey}`);
        }
        peers.add(ws);
        for (const peer of peers) {
          if (peer !== ws && peer.readyState === WebSocket.OPEN)
            send(peer, `KEY_IN|${ws._afpRoom}|${publicKey}`);
        }
        return;
      }
      if (message.startsWith('BUS|')) {
        if (ws._afpProtocol !== CURRENT_PROTOCOL_VERSION || !ws._afpScope || !ws._afpBusPublicKey) return;
        const parts = message.split('|', 4);
        if (parts.length !== 4 || !/^[A-Za-z0-9_-]{8,64}$/.test(parts[1])
            || !/^[A-Z0-9]{4,16}$/.test(parts[2]) || parts[2] === roomCode) return;
        const encoded = parts[3];
        if (encoded.length > Math.ceil(BUS_MAX_PAYLOAD * 4 / 3) + 8 || !/^[A-Za-z0-9+/]+={0,2}$/.test(encoded)) return;
        const recipients = hostScopes.get(ws._afpScope);
        const target = recipients && [...recipients].find(peer =>
          peer !== ws && peer._afpRoom === parts[2] && peer.readyState === WebSocket.OPEN);
        if (!target) return;
        let decoded;
        try { decoded = Buffer.from(encoded, 'base64'); } catch (_) { return; }
        if (!decoded.length || decoded.length > BUS_MAX_PAYLOAD || decoded.toString('base64') !== encoded) return;
        // Count each event once, while preventing duplicate delivery to a given target.
        const seen = ws._afpBusSeenIds || (ws._afpBusSeenIds = new Map());
        const targets = seen.get(parts[1]) || new Set();
        if (targets.has(parts[2]) || targets.size >= 64) return;
        const now = Date.now();
        const rate = ws._afpBusRate || (ws._afpBusRate = []);
        while (rate.length && now - rate[0] > BUS_RATE_WINDOW_MS) rate.shift();
        if (!seen.has(parts[1]) && rate.length >= BUS_RATE_LIMIT) return;
        if (!seen.has(parts[1])) rate.push(now);
        targets.add(parts[2]);
        seen.set(parts[1], targets);
        if (seen.size > 256) seen.delete(seen.keys().next().value);
        send(target, `BUS_IN|${roomCode}|${parts[1]}|${encoded}`);
        return;
      }
      if (message.startsWith('DISCOVER_POS|')) { acceptHostDiscoveryResponse(ws, message); return; }
      if (message.startsWith('AUTH|')) {
        const authorized = room.clients.get(message.slice(5));
        if (authorized) { authorized._afpAuthorized = true; }
        return;
      }
      if (message.startsWith('POS|')) return;
      if (message === 'POS_CLEAR') return;
      const first = message.indexOf('|');
      if (first < 0) return;
      const type = message.slice(0, first);
      if (type !== 'H') return;
      const second = message.indexOf('|', first + 1);
      if (second < 0) return;
      const client = room.clients.get(message.slice(first + 1, second));
      if (client && client.readyState === WebSocket.OPEN) send(client, `DATA|${message.slice(second + 1)}`);
    });
    ws.on('close', () => {
      if (room.host !== ws) return;
      if (ws._afpScope && hostScopes.has(ws._afpScope)) {
        const peers = hostScopes.get(ws._afpScope);
        peers.delete(ws);
        for (const peer of peers) if (peer.readyState === WebSocket.OPEN) send(peer, `KEY_OUT|${ws._afpRoom}`);
        if (peers.size === 0) hostScopes.delete(ws._afpScope);
      }
      ws._afpBusPublicKey = null;
      room.host = null;
      for (const client of room.clients.values()) {
        client._afpAuthorized = false;
        send(client, 'STATUS|WAITING');
      }
    });
    ws.on('error', () => { });
    return;
  }

  if (role === 'client') {
    const room = rooms.get(roomCode);
    if (!room) return closeQuietly(ws, 1008, 'room not found on this relay');
    if (room.clients.size >= MAX_CLIENTS_PER_ROOM) return closeQuietly(ws, 1013, 'room full');
    const clientId = randomUUID().replace(/-/g, '').slice(0, 20);
    room.clients.set(clientId, ws);
    ws._afpAuthorized = false;
    ws._afpRole = 'client';
    ws._afpRoom = roomCode;
    ws._afpClientId = clientId;
    ws._afpPeerKey = roomCode + ':' + clientId;
    send(ws, `READY|${roomCode}`);
    if (room.host && room.host.readyState === WebSocket.OPEN) {
      send(ws, 'STATUS|ONLINE');
      send(room.host, `JOIN|${clientId}`);
    } else {
      send(ws, 'STATUS|WAITING');
    }
    ws.on('message', raw => {
      const message = raw.toString();
      if (Buffer.byteLength(message, 'utf8') > MAX_MESSAGE_BYTES) return closeQuietly(ws, 1009, 'message too large');
      if (message === 'PONG') { ws._afpLastPongAt = Date.now(); return; }
      if (message.startsWith('POS|')) return;
      if (message === 'POS_CLEAR') return;
      if (message.startsWith('DATA|')) {
        const payload = message.slice(5);
        if (room.host && room.host.readyState === WebSocket.OPEN) {
          send(room.host, `C|${clientId}|${payload}`);
        } else {
          // Keep the client's encrypted authentication frame until its Host returns.
          const pending = ws._afpPending || (ws._afpPending = []);
          if (pending.length < 32) pending.push(payload);
        }
      }
    });
    ws.on('close', () => {
      if (room.clients.get(clientId) === ws) room.clients.delete(clientId);
      if (room.host) send(room.host, `LEAVE|${clientId}`);
    });
    ws.on('error', () => { });
    return;
  }
  closeQuietly(ws, 1008, 'invalid role');
});

wss.on('close', () => clearInterval(heartbeat));

(async () => {
  try {
    if (USE_SUPABASE) {
      await loadRooms();
    } else {
      console.warn('[AFP Relay] SUPABASE_URL / SUPABASE_SECRET_KEY missing; using local JSON fallback.');
      await loadRooms();
    }
    server.listen(PORT, '0.0.0.0', () => {
      console.log(`AutoFarexPull Relay ${RELAY_VERSION} listening on ${PORT}; protocols=${LEGACY_PROTOCOL_VERSION},${CURRENT_PROTOCOL_VERSION}; persistence=${USE_SUPABASE ? 'supabase' : 'local-json'}`);
    });
  } catch (error) {
    console.error('[AFP Relay] Startup failed; refusing to run without loading persistent room registry:', error);
    process.exitCode = 1;
  }
})();
