import 'dotenv/config';
import express from 'express';
import { createServer } from 'node:http';
import { createHash, randomBytes, randomUUID, timingSafeEqual } from 'node:crypto';
import { WebSocketServer, WebSocket } from 'ws';

const PORT = Number(process.env.PORT || 8787);
const NODE_ENV = process.env.NODE_ENV || 'development';
const IS_PROD = NODE_ENV === 'production';
const ORIGINS = new Set((process.env.ALLOWED_ORIGINS || 'http://localhost:5173,http://127.0.0.1:5173')
  .split(',').map((value) => value.trim()).filter(Boolean));
const PAIRING_TTL_MS = 5 * 60 * 1000;
const SESSION_TTL_MS = 2 * 60 * 60 * 1000;
const MAX_MESSAGE_BYTES = 64 * 1024;
const sessions = new Map();
const rateBuckets = new Map();

if (IS_PROD && ORIGINS.size === 0) throw new Error('ALLOWED_ORIGINS must be configured in production.');

const app = express();
app.disable('x-powered-by');
app.set('trust proxy', process.env.TRUST_PROXY === 'true' ? 1 : false);
app.use(express.json({ limit: '16kb' }));
app.use((req, res, next) => {
  const origin = req.headers.origin;
  if (origin && !ORIGINS.has(origin)) return res.status(403).json({ error: 'Origin not allowed.' });
  if (origin) {
    res.setHeader('Access-Control-Allow-Origin', origin);
    res.setHeader('Vary', 'Origin');
    res.setHeader('Access-Control-Allow-Methods', 'GET,POST,OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Content-Type,Authorization');
  }
  if (req.method === 'OPTIONS') return res.sendStatus(204);
  next();
});

function hash(value) {
  return createHash('sha256').update(value).digest('hex');
}
function token() {
  return randomBytes(32).toString('base64url');
}
function pairingCode() {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  const bytes = randomBytes(8);
  const chars = [...bytes].map((byte) => alphabet[byte % alphabet.length]);
  return chars.slice(0, 4).join('') + '-' + chars.slice(4).join('');
}
function safeEqual(a, b) {
  const left = Buffer.from(a || '');
  const right = Buffer.from(b || '');
  return left.length === right.length && timingSafeEqual(left, right);
}
function send(socket, payload) {
  if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(payload));
}
function publicDevice(device) {
  return { id: device.id, name: device.name, platform: device.platform };
}
function getBearer(req) {
  const value = req.headers.authorization || '';
  return value.startsWith('Bearer ') ? value.slice(7) : '';
}
function dashboardSession(req, res, next) {
  const supplied = getBearer(req);
  const session = [...sessions.values()].find((item) => item.dashboardTokenHash && safeEqual(item.dashboardTokenHash, hash(supplied)));
  if (!session || session.expiresAt <= Date.now()) return res.status(401).json({ error: 'Invalid or expired dashboard session.' });
  req.relaySession = session;
  next();
}
function rateLimit(key, limit, windowMs) {
  const now = Date.now();
  const bucket = rateBuckets.get(key);
  if (!bucket || bucket.resetAt <= now) {
    rateBuckets.set(key, { count: 1, resetAt: now + windowMs });
    return false;
  }
  bucket.count += 1;
  return bucket.count > limit;
}
function clientIp(req) {
  return req.ip || req.socket.remoteAddress || 'unknown';
}

app.get('/health', (_req, res) => res.json({
  status: 'ok',
  service: 'relayview-signalling',
  uptimeSeconds: Math.floor(process.uptime()),
  activePairings: sessions.size,
}));

app.post('/api/pairings', (req, res) => {
  if (rateLimit('create:' + clientIp(req), 10, 60_000)) return res.status(429).json({ error: 'Too many pairing attempts. Try again shortly.' });
  let code = pairingCode();
  while (sessions.has(code)) code = pairingCode();
  const dashboardToken = token();
  const now = Date.now();
  const session = {
    id: randomUUID(),
    code,
    dashboardTokenHash: hash(dashboardToken),
    dashboardSocket: null,
    deviceSocket: null,
    device: null,
    deviceTokenHash: null,
    dashboardApproved: false,
    deviceApproved: false,
    createdAt: now,
    pairingExpiresAt: now + PAIRING_TTL_MS,
    expiresAt: now + SESSION_TTL_MS,
    status: 'waiting',
  };
  sessions.set(code, session);
  res.status(201).json({ code, dashboardToken, expiresAt: new Date(session.pairingExpiresAt).toISOString() });
});

app.post('/api/pairings/:code/join', (req, res) => {
  if (rateLimit('join:' + clientIp(req), 20, 60_000)) return res.status(429).json({ error: 'Too many attempts. Try again shortly.' });
  const code = String(req.params.code || '').toUpperCase();
  const session = sessions.get(code);
  if (!session || session.pairingExpiresAt <= Date.now() || session.status !== 'waiting') {
    return res.status(404).json({ error: 'Pairing code is invalid or expired.' });
  }
  if (session.deviceTokenHash) return res.status(409).json({ error: 'A device has already requested this pairing.' });
  const name = typeof req.body?.name === 'string' ? req.body.name.trim().slice(0, 48) : 'Phone';
  const platform = ['Android', 'iOS'].includes(req.body?.platform) ? req.body.platform : 'Mobile';
  const deviceToken = token();
  session.device = { id: randomUUID(), name: name || 'Phone', platform };
  session.deviceTokenHash = hash(deviceToken);
  session.status = 'pending';
  send(session.dashboardSocket, { type: 'pairing-request', device: publicDevice(session.device), expiresAt: new Date(session.pairingExpiresAt).toISOString() });
  res.status(201).json({ device: publicDevice(session.device), deviceToken, expiresAt: new Date(session.pairingExpiresAt).toISOString() });
});

app.post('/api/pairings/approve', dashboardSession, (req, res) => {
  const session = req.relaySession;
  const requestId = String(req.body?.deviceId || '');
  if (!session.device || !safeEqual(requestId, session.device.id) || session.status !== 'pending' || session.pairingExpiresAt <= Date.now()) {
    return res.status(404).json({ error: 'Pending device request not found.' });
  }
  session.dashboardApproved = true;
  activateIfApproved(session);
  res.json({ status: session.status, device: publicDevice(session.device) });
});

app.post('/api/pairings/revoke', dashboardSession, (req, res) => {
  const session = req.relaySession;
  session.status = 'revoked';
  send(session.dashboardSocket, { type: 'session-revoked' });
  send(session.deviceSocket, { type: 'session-revoked' });
  session.dashboardSocket?.close(4001, 'Session revoked');
  session.deviceSocket?.close(4001, 'Session revoked');
  sessions.delete(session.code);
  res.json({ status: 'revoked' });
});

function activateIfApproved(session) {
  if (session.dashboardApproved && session.deviceApproved && session.status === 'pending' && session.pairingExpiresAt > Date.now()) {
    session.status = 'active';
    session.expiresAt = Date.now() + SESSION_TTL_MS;
    send(session.dashboardSocket, { type: 'device-approved', device: publicDevice(session.device) });
    send(session.deviceSocket, { type: 'pairing-approved', message: 'Your device is paired.' });
  }
}

const server = createServer(app);
const wss = new WebSocketServer({ noServer: true, maxPayload: MAX_MESSAGE_BYTES });
server.on('upgrade', (req, socket, head) => {
  const origin = req.headers.origin;
  if (origin && !ORIGINS.has(origin)) {
    socket.write('HTTP/1.1 403 Forbidden\r\n\r\n');
    socket.destroy();
    return;
  }
  wss.handleUpgrade(req, socket, head, (ws) => wss.emit('connection', ws, req));
});

wss.on('connection', (socket) => {
  let authenticated = false;
  let session = null;
  let role = null;
  const authTimeout = setTimeout(() => socket.close(4003, 'Authentication timeout'), 5_000);

  socket.on('message', (raw) => {
    let message;
    try { message = JSON.parse(raw.toString()); } catch { socket.close(1008, 'Invalid JSON'); return; }
    if (!authenticated) {
      if (message.type !== 'authenticate' || typeof message.token !== 'string') {
        socket.close(4003, 'Authenticate first');
        return;
      }
      const tokenHash = hash(message.token);
      session = [...sessions.values()].find((item) =>
        safeEqual(item.dashboardTokenHash || '', tokenHash) || safeEqual(item.deviceTokenHash || '', tokenHash));
      const authDeadline = session?.status === 'active' ? session.expiresAt : session?.pairingExpiresAt;
      if (!session || authDeadline <= Date.now() || session.status === 'revoked') {
        socket.close(4003, 'Invalid or expired token');
        return;
      }
      role = safeEqual(session.dashboardTokenHash || '', tokenHash) ? 'dashboard' : 'device';
      if (role === 'device' && session.deviceSocket && session.deviceSocket.readyState === WebSocket.OPEN) {
        socket.close(4009, 'Device already connected');
        return;
      }
      if (role === 'dashboard' && session.dashboardSocket && session.dashboardSocket.readyState === WebSocket.OPEN) {
        socket.close(4009, 'Dashboard already connected');
        return;
      }
      authenticated = true;
      clearTimeout(authTimeout);
      if (role === 'dashboard') session.dashboardSocket = socket;
      else session.deviceSocket = socket;
      send(socket, { type: 'authenticated', role, status: session.status, device: session.device ? publicDevice(session.device) : null });
      if (role === 'dashboard' && session.device && session.status === 'pending') {
        send(socket, { type: 'pairing-request', device: publicDevice(session.device), expiresAt: new Date(session.pairingExpiresAt).toISOString() });
      }
      return;
    }

    if (session.expiresAt <= Date.now() || session.status === 'revoked') {
      socket.close(4001, 'Session expired');
      return;
    }
    if (role === 'device' && message.type === 'confirm-device') {
      if (session.status !== 'pending') return;
      session.deviceApproved = true;
      activateIfApproved(session);
      send(socket, { type: 'device-confirmed', dashboardApproved: session.dashboardApproved });
      return;
    }
    if (session.status !== 'active') {
      send(socket, { type: 'error', message: 'Both devices must approve pairing before signalling starts.' });
      return;
    }
    if (message.type === 'end-session') {
      send(session.dashboardSocket === socket ? session.deviceSocket : session.dashboardSocket, { type: 'session-ended' });
      session.status = 'ended';
      session.dashboardSocket?.close(4000, 'Session ended');
      session.deviceSocket?.close(4000, 'Session ended');
      sessions.delete(session.code);
      return;
    }
    if (!['offer', 'answer', 'ice-candidate'].includes(message.type)) return;
    const target = role === 'dashboard' ? session.deviceSocket : session.dashboardSocket;
    if (!target || target.readyState !== WebSocket.OPEN) return;
    send(target, { type: message.type, ...(message.type === 'ice-candidate' ? { candidate: message.candidate } : { [message.type]: message[message.type] }) });
  });

  socket.on('close', () => {
    clearTimeout(authTimeout);
    if (!authenticated || !session) return;
    if (role === 'dashboard' && session.dashboardSocket === socket) session.dashboardSocket = null;
    if (role === 'device' && session.deviceSocket === socket) session.deviceSocket = null;
  });
  socket.on('error', () => socket.terminate());
});

const cleanup = setInterval(() => {
  const now = Date.now();
  for (const [code, session] of sessions) {
    const deadline = session.status === 'active' ? session.expiresAt : session.pairingExpiresAt;
    if (deadline <= now) {
      send(session.dashboardSocket, { type: 'session-expired' });
      send(session.deviceSocket, { type: 'session-expired' });
      session.dashboardSocket?.close(4001, 'Session expired');
      session.deviceSocket?.close(4001, 'Session expired');
      sessions.delete(code);
    }
  }
  for (const [key, bucket] of rateBuckets) if (bucket.resetAt <= now) rateBuckets.delete(key);
}, 30_000);
cleanup.unref();

server.listen(PORT, () => console.log(`RelayView signalling server listening on ${PORT}`));
