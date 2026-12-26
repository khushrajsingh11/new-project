import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:net';
import WebSocket from 'ws';

async function freePort() {
  const server = createServer();
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  await new Promise((resolve) => server.close(resolve));
  return port;
}

function nextMessage(socket, predicate = () => true, timeoutMs = 4000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => { socket.off('message', onMessage); reject(new Error('Timed out waiting for WebSocket message')); }, timeoutMs);
    const onMessage = (raw) => {
      let message;
      try { message = JSON.parse(raw.toString()); } catch { return; }
      if (!predicate(message)) return;
      clearTimeout(timer);
      socket.off('message', onMessage);
      resolve(message);
    };
    socket.on('message', onMessage);
  });
}

test('pairing requires both approvals before WebRTC signalling and supports revocation', async (t) => {
  const port = await freePort();
  const base = 'http://127.0.0.1:' + port;
  const child = spawn(process.execPath, ['src/index.js'], {
    cwd: new URL('..', import.meta.url),
    env: { ...process.env, PORT: String(port), NODE_ENV: 'test', ALLOWED_ORIGINS: 'http://localhost:5173' },
    stdio: 'ignore',
  });
  t.after(() => { child.kill('SIGTERM'); });

  let ready = false;
  for (let attempt = 0; attempt < 50; attempt += 1) {
    try { const response = await fetch(base + '/health'); if (response.ok) { ready = true; break; } } catch {}
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  assert.equal(ready, true, 'server should become healthy');

  const createdResponse = await fetch(base + '/api/pairings', { method: 'POST' });
  assert.equal(createdResponse.status, 201);
  const created = await createdResponse.json();
  assert.match(created.code, /^[A-Z2-9]{4}-[A-Z2-9]{4}$/);

  const dashboard = new WebSocket('ws://127.0.0.1:' + port);
  await new Promise((resolve, reject) => { dashboard.once('open', resolve); dashboard.once('error', reject); });
  const dashboardAuth = nextMessage(dashboard, (m) => m.type === 'authenticated');
  dashboard.send(JSON.stringify({ type: 'authenticate', token: created.dashboardToken }));
  assert.equal((await dashboardAuth).role, 'dashboard');

  const pairingRequestPromise = nextMessage(dashboard, (m) => m.type === 'pairing-request');
  const joinedResponse = await fetch(base + '/api/pairings/' + created.code + '/join', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Test phone', platform: 'Android' }),
  });
  assert.equal(joinedResponse.status, 201);
  const joined = await joinedResponse.json();
  const pairingRequest = await pairingRequestPromise;
  assert.equal(pairingRequest.device.name, 'Test phone');

  const device = new WebSocket('ws://127.0.0.1:' + port);
  await new Promise((resolve, reject) => { device.once('open', resolve); device.once('error', reject); });
  const deviceAuth = nextMessage(device, (m) => m.type === 'authenticated');
  device.send(JSON.stringify({ type: 'authenticate', token: joined.deviceToken }));
  assert.equal((await deviceAuth).role, 'device');

  const deviceConfirmed = nextMessage(device, (m) => m.type === 'device-confirmed');
  device.send(JSON.stringify({ type: 'confirm-device' }));
  await deviceConfirmed;

  const deviceApprovedPromise = nextMessage(device, (m) => m.type === 'pairing-approved');
  const dashboardApprovedPromise = nextMessage(dashboard, (m) => m.type === 'device-approved');
  const approvedResponse = await fetch(base + '/api/pairings/approve', {
    method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + created.dashboardToken },
    body: JSON.stringify({ deviceId: joined.device.id }),
  });
  assert.equal(approvedResponse.status, 200);
  assert.equal((await approvedResponse.json()).status, 'active');
  assert.equal((await deviceApprovedPromise).type, 'pairing-approved');
  assert.equal((await dashboardApprovedPromise).type, 'device-approved');

  const forwarded = nextMessage(device, (m) => m.type === 'offer');
  dashboard.send(JSON.stringify({ type: 'offer', offer: { type: 'offer', sdp: 'test-sdp' } }));
  assert.equal((await forwarded).offer.sdp, 'test-sdp');

  const revoked = await fetch(base + '/api/pairings/revoke', {
    method: 'POST', headers: { Authorization: 'Bearer ' + created.dashboardToken },
  });
  assert.equal(revoked.status, 200);
  dashboard.close();
  device.close();
});
