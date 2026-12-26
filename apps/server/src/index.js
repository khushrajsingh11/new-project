import 'dotenv/config';
import express from 'express';
import cors from 'cors';
import { WebSocketServer, WebSocket } from 'ws';
import { randomUUID } from 'node:crypto';

const app = express();
app.use(cors({ origin: process.env.ALLOWED_ORIGIN || 'http://localhost:5173' }));
app.get('/health', (_req, res) => res.json({ status: 'ok', service: 'relayview-signalling' }));

const server = app.listen(Number(process.env.PORT || 8787), () => {
  console.log(`RelayView signalling server listening on ${server.address().port}`);
});
const wss = new WebSocketServer({ server });
const sessions = new Map();

function send(socket, message) {
  if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
}

wss.on('connection', (socket) => {
  socket.id = randomUUID();
  socket.role = null;
  socket.code = null;

  socket.on('message', (raw) => {
    let message;
    try { message = JSON.parse(raw.toString()); } catch { return; }
    const code = String(message.code || '').replace(/[^A-Z0-9-]/gi, '').toUpperCase();

    if (message.type === 'register-dashboard') {
      if (!/^[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code)) {
        send(socket, { type: 'error', message: 'Invalid pairing code.' });
        return;
      }
      socket.role = 'dashboard';
      socket.code = code;
      const existing = sessions.get(code) || {};
      existing.dashboard = socket;
      sessions.set(code, existing);
      send(socket, { type: 'dashboard-ready' });
      if (existing.device) send(socket, { type: 'device-joined', deviceId: existing.device.id });
      return;
    }

    if (message.type === 'register-device') {
      if (!/^[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code)) {
        send(socket, { type: 'error', message: 'Invalid pairing code.' });
        return;
      }
      const session = sessions.get(code);
      if (!session?.dashboard || session.dashboard.readyState !== WebSocket.OPEN) {
        send(socket, { type: 'error', message: 'No active dashboard for this code.' });
        return;
      }
      socket.role = 'device';
      socket.code = code;
      session.device = socket;
      send(session.dashboard, { type: 'device-joined', deviceId: socket.id, name: message.name || 'Phone', platform: message.platform || 'Mobile' });
      send(socket, { type: 'pairing-pending', message: 'Approve this pairing from your dashboard.' });
      return;
    }

    if (!socket.code) return;
    const session = sessions.get(socket.code);
    if (!session) return;

    // Forward only the WebRTC negotiation messages between the two paired endpoints.
    // Production must add authenticated pairing approval, expiry, rate limiting and origin controls.
    const target = socket.role === 'dashboard' ? session.device : session.dashboard;
    if (!target) return;
    if (['offer', 'answer', 'ice-candidate', 'end-session', 'approve-pairing'].includes(message.type)) {
      send(target, { ...message, code: socket.code });
    }
  });

  socket.on('close', () => {
    if (!socket.code) return;
    const session = sessions.get(socket.code);
    if (!session) return;
    if (session.dashboard === socket) {
      send(session.device, { type: 'device-left' });
      session.dashboard = null;
    }
    if (session.device === socket) {
      send(session.dashboard, { type: 'device-left' });
      session.device = null;
    }
    if (!session.dashboard && !session.device) sessions.delete(socket.code);
  });
});
