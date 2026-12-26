# RelayView end-to-end pairing test

This checklist validates the phone-to-dashboard pairing handshake against the deployed RelayView Core service.

## Backend endpoint

`https://relayview-core-production.up.railway.app`

The dashboard uses `VITE_SIGNAL_URL=wss://relayview-core-production.up.railway.app`. Native companions use the HTTPS host above; they derive the WSS endpoint for signalling.

## Pairing flow

1. In the dashboard, select **Create pairing session**. The dashboard calls `POST /api/pairings` and receives a short-lived code plus a dashboard token.
2. On the phone, enter the backend HTTPS address and the code. The companion calls `POST /api/pairings/:code/join`, receives a device token, then opens the authenticated WebSocket.
3. The dashboard receives a `pairing-request` with the phone's display name and platform.
4. Approve the phone in the dashboard and tap **Approve this phone** in the companion. The order can be either way; neither approval alone activates the session.
5. The backend sends `device-approved` to the dashboard and `pairing-approved` to the phone only after both approvals are recorded.
6. WebRTC `offer`, `answer` and `ice-candidate` messages are relayed only while the session is active.
7. Use **Revoke session** in the dashboard and confirm that both clients are disconnected.

Pairing codes expire after five minutes and are single-use. Session tokens are opaque bearer tokens; do not log or share them.

## Automated coverage

The backend CI test covers:
- health endpoint and allowed-origin CORS preflight;
- create/join and single-use pairing-code behavior;
- dashboard and device WebSocket authentication;
- rejection of signalling before both approvals;
- successful offer, answer and ICE candidate forwarding after approval;
- session revocation;
- rejection of unknown origins and invalid tokens.

Run locally in the backend repository:

```bash
npm install
npm run check
npm test
```

## Device-specific manual validation

- **Android:** pair, wait until the authenticated state is shown, approve on the phone, approve in the dashboard, and verify that the companion reports the paired state. The MediaProjection system prompt should remain unavailable until approval.
- **iOS:** pair, wait until the authenticated state is shown, approve on the iPhone, approve in the dashboard, and verify that the companion reports the paired state. ReplayKit's system broadcast picker should remain disabled until approval.

## Current scope limits

This milestone validates pairing and signalling only. Android screen capture is still a permission/service scaffold without frame encoding or WebRTC publishing. iOS ReplayKit is still a picker scaffold without a Broadcast Upload Extension and frame transport. Camera streaming and file transfer are not implemented by this pairing milestone.

The backend currently keeps sessions and rate limits in memory. A process restart drops active sessions; durable storage and distributed rate limiting are still required before production-scale use.
