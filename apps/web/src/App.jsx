import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity, ArrowDownToLine, Camera, Check, ChevronRight, CircleHelp,
  Clipboard, Cloud, Copy, FileImage, FolderOpen, Laptop, Link2, LockKeyhole,
  Monitor, MoreHorizontal, Plus, RefreshCw, ScreenShare, ShieldCheck,
  Smartphone, Wifi, X, Zap
} from 'lucide-react';

const API = (import.meta.env.VITE_SIGNAL_URL || 'ws://localhost:8787').replace(/\/$/, '');
const HTTP_API = API.replace(/^wss:/, 'https:').replace(/^ws:/, 'http:').replace(/\/ws$/, '');

export default function App() {
  const [code, setCode] = useState('--------');
  const [pendingDevice, setPendingDevice] = useState(null);
  const [sessionActive, setSessionActive] = useState(false);
  const [connected, setConnected] = useState(false);
  const [pairing, setPairing] = useState(false);
  const [notice, setNotice] = useState('Your dashboard is ready. Pair a device to begin.');
  const [selected, setSelected] = useState('overview');
  const [online, setOnline] = useState([]);
  const [shareState, setShareState] = useState('idle');
  const [sharedFiles, setSharedFiles] = useState([]);
  const [transferStatus, setTransferStatus] = useState('Files chosen on your phone will appear here.');
  const incomingFileRef = useRef(null);
  const [showHelp, setShowHelp] = useState(false);
  const ws = useRef(null);
  const videoRef = useRef(null);
  const pcRef = useRef(null);
  const pendingIceCandidatesRef = useRef([]);
  const dashboardTokenRef = useRef(null);

  useEffect(() => {
    return () => {
      ws.current?.close();
      pcRef.current?.close();
    };
  }, []);

  const copyCode = async () => {
    try {
      await navigator.clipboard.writeText(code);
      setNotice('Pairing code copied.');
    } catch {
      setNotice('Copy unavailable. Select the code and copy it manually.');
    }
  };

  const connectToServer = (dashboardToken) => {
    const socket = new WebSocket(API);
    ws.current = socket;
    socket.onopen = () => socket.send(JSON.stringify({ type: 'authenticate', token: dashboardToken }));
    socket.onmessage = async (event) => {
      let msg; try { msg = JSON.parse(event.data); } catch { return; }
      if (msg.type === 'authenticated') {
        setConnected(true); setSessionActive(msg.status === 'active');
        if (msg.device) setOnline([{ id: msg.device.id, name: msg.device.name, platform: msg.device.platform, status: msg.status }]);
        setNotice(msg.status === 'active' ? 'Secure session reconnected.' : 'Dashboard authenticated. Waiting for your phone to request pairing.');
      }
      if (msg.type === 'pairing-request') {
        setPendingDevice(msg.device);
        setOnline([{ id: msg.device.id, name: msg.device.name, platform: msg.device.platform, status: 'Awaiting approval' }]);
        setNotice('A device requested pairing. Review it before approving.');
      }
      if (msg.type === 'device-approved') {
        setSessionActive(true); setPendingDevice(null);
        setOnline([{ id: msg.device.id, name: msg.device.name, platform: msg.device.platform, status: 'Connected' }]);
        setNotice('Both devices approved. Secure session is active.');
      }
      if (msg.type === 'offer' && pcRef.current) {
        await pcRef.current.setRemoteDescription(msg.offer);
        const answer = await pcRef.current.createAnswer(); await pcRef.current.setLocalDescription(answer);
        socket.send(JSON.stringify({ type: 'answer', answer }));
      }
      if (msg.type === 'answer' && pcRef.current && msg.answer) {
        try {
          await pcRef.current.setRemoteDescription(msg.answer);
          const queued = pendingIceCandidatesRef.current.splice(0);
          for (const candidate of queued) {
            try { await pcRef.current.addIceCandidate(candidate); } catch (error) { setNotice('Could not add a queued media route: ' + error.message); }
          }
        } catch (error) { setNotice('Could not apply the phone media answer: ' + error.message); }
      }
      if (msg.type === 'ice-candidate' && pcRef.current && msg.candidate) {
        if (pcRef.current.remoteDescription) {
          try { await pcRef.current.addIceCandidate(msg.candidate); } catch (error) { setNotice('Could not add a media route: ' + error.message); }
        } else {
          pendingIceCandidatesRef.current.push(msg.candidate);
        }
      }
      if (['session-ended', 'session-expired', 'session-revoked'].includes(msg.type)) {
        setOnline([]); setSessionActive(false); setPendingDevice(null); setShareState('idle'); setPairing(false);
        pcRef.current?.close(); pcRef.current = null;
        incomingFileRef.current = null;
        if (videoRef.current) videoRef.current.srcObject = null; setNotice('The secure session has ended. Create a new pairing code to reconnect.');
      }
      if (msg.type === 'error') setNotice(msg.message || 'Connection error.');
    };
    socket.onclose = () => {
      if (ws.current === socket) {
        setConnected(false);
        setSessionActive(false);
      }
    };
    socket.onerror = () => setNotice('Cannot reach the signalling server. Check VITE_SIGNAL_URL and backend availability.');
  };

  const createPairing = async () => {
    setPairing(true); setPendingDevice(null); setSessionActive(false); setOnline([]);
    setNotice('Creating a secure pairing session…');
    try {
      const response = await fetch(HTTP_API + '/api/pairings', { method: 'POST', headers: { 'Content-Type': 'application/json' } });
      const data = await response.json(); if (!response.ok) throw new Error(data.error || 'Could not create pairing session.');
      setCode(data.code); dashboardTokenRef.current = data.dashboardToken; ws.current?.close();
      connectToServer(data.dashboardToken);
      setPairing(false);
      setNotice('Pairing code created. It expires in five minutes.');
    } catch (error) { setPairing(false); setNotice(error.message || 'Could not reach the pairing API.'); }
  };

  const approveDevice = async () => {
    if (!pendingDevice || !dashboardTokenRef.current) return;
    try {
      const response = await fetch(HTTP_API + '/api/pairings/approve', {
        method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + dashboardTokenRef.current },
        body: JSON.stringify({ deviceId: pendingDevice.id }),
      });
      const data = await response.json(); if (!response.ok) throw new Error(data.error || 'Approval failed.');
      setNotice(data.status === 'active' ? 'Device approved. Secure session active.' : 'Dashboard approved. Waiting for phone confirmation.');
    } catch (error) { setNotice(error.message || 'Could not approve this device.'); }
  };

  const revokeSession = async () => {
    if (!dashboardTokenRef.current) return;
    try {
      const response = await fetch(HTTP_API + '/api/pairings/revoke', { method: 'POST', headers: { Authorization: 'Bearer ' + dashboardTokenRef.current } });
      const data = await response.json(); if (!response.ok) throw new Error(data.error || 'Could not revoke session.');
      ws.current?.close(); pcRef.current?.close(); pcRef.current = null;
      if (videoRef.current) videoRef.current.srcObject = null;
      setConnected(false); setSessionActive(false); setPendingDevice(null); setOnline([]); setShareState('idle');
      setPairing(false); setCode('--------'); dashboardTokenRef.current = null; setNotice('Session revoked.');
    } catch (error) { setNotice(error.message || 'Could not revoke session.'); }
  };
  const startPeerConnection = async (receiveVideo = true) => {
    if (!ws.current || ws.current.readyState !== WebSocket.OPEN || !sessionActive) {
      setNotice('Pair and approve a device before opening a media or file-transfer connection.');
      return;
    }
    pcRef.current?.close();
    pendingIceCandidatesRef.current = [];
    const pc = new RTCPeerConnection({
      iceServers: [{ urls: 'stun:stun.l.google.com:19302' }]
    });
    pcRef.current = pc;
    pc.ontrack = (event) => {
      if (videoRef.current) {
        const stream = event.streams?.[0] || new MediaStream();
        if (!event.streams?.[0]) stream.addTrack(event.track);
        videoRef.current.srcObject = stream;
      }
      setShareState('viewing');
      setNotice('Live phone media connected.');
    };
    const attachDataChannel = (channel) => {
      channel.binaryType = 'arraybuffer';
      channel.onopen = () => setTransferStatus('Secure file-transfer channel ready.');
      channel.onclose = () => setTransferStatus('File-transfer channel closed.');
      channel.onerror = () => setTransferStatus('File-transfer channel error.');
      channel.onmessage = async (messageEvent) => {
        if (typeof messageEvent.data === 'string') {
          let packet;
          try { packet = JSON.parse(messageEvent.data); } catch { return; }
          if (packet.type === 'file-start') {
            if (!Number.isFinite(packet.size) || packet.size < 1 || packet.size > 100 * 1024 * 1024) {
              incomingFileRef.current = null;
              setTransferStatus('Rejected a file larger than the 100 MB transfer limit.');
              return;
            }
            incomingFileRef.current = { id: packet.id, name: String(packet.name || 'shared-file'), mimeType: String(packet.mimeType || 'application/octet-stream'), size: packet.size, received: 0, chunks: [] };
            setTransferStatus('Receiving ' + String(packet.name || 'file') + '…');
          } else if (packet.type === 'file-end' && incomingFileRef.current?.id === packet.id) {
            const transfer = incomingFileRef.current;
            incomingFileRef.current = null;
            if (transfer.received !== transfer.size) {
              setTransferStatus('File transfer ended unexpectedly. Please send the file again.');
              return;
            }
            const blob = new Blob(transfer.chunks, { type: transfer.mimeType });
            const url = URL.createObjectURL(blob);
            setSharedFiles(items => [{ id: transfer.id, name: transfer.name, size: transfer.size, url, createdAt: new Date().toISOString() }, ...items]);
            setTransferStatus('Received ' + transfer.name + '. It is ready to download.');
            setNotice('Received a file from your phone: ' + transfer.name);
          }
          return;
        }
        const transfer = incomingFileRef.current;
        if (!transfer) return;
        const chunk = messageEvent.data instanceof Blob ? await messageEvent.data.arrayBuffer() : messageEvent.data;
        if (!(chunk instanceof ArrayBuffer)) return;
        transfer.received += chunk.byteLength;
        if (transfer.received > transfer.size || transfer.received > 100 * 1024 * 1024) {
          incomingFileRef.current = null;
          setTransferStatus('File transfer exceeded the declared size and was stopped.');
          return;
        }
        transfer.chunks.push(chunk);
        setTransferStatus('Receiving ' + transfer.name + ' · ' + Math.round(transfer.received / transfer.size * 100) + '%');
      };
    };
    pc.ondatachannel = (event) => attachDataChannel(event.channel);
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') {
        setShareState('idle');
        setNotice('The media connection was interrupted. Stop and request the stream again.');
      }
    };
    const fileChannel = pc.createDataChannel('relayview-files', { ordered: true });
    attachDataChannel(fileChannel);
    pc.onicecandidate = (event) => {
      if (event.candidate) ws.current.send(JSON.stringify({ type: 'ice-candidate', candidate: event.candidate }));
    };
    const offer = await pc.createOffer({ offerToReceiveVideo: receiveVideo, offerToReceiveAudio: false });
    await pc.setLocalDescription(offer);
    ws.current.send(JSON.stringify({ type: 'offer', offer }));
    if (receiveVideo) setShareState('connecting');
    setNotice(receiveVideo
      ? 'Media request sent. Start screen or camera sharing on your phone and keep RelayView open.'
      : 'File-transfer connection requested. Open RelayView on your phone and choose a file when the channel is ready.');
  };

  const startViewer = () => startPeerConnection(true);
  const startFileTransfer = () => startPeerConnection(false);

  const stopViewer = () => {
    if (ws.current?.readyState === WebSocket.OPEN && sessionActive) {
      ws.current.send(JSON.stringify({ type: 'stop-media' }));
    }
    pcRef.current?.close();
    pcRef.current = null;
    incomingFileRef.current = null;
    if (videoRef.current) videoRef.current.srcObject = null;
    setShareState('idle');
    setTransferStatus('File-transfer channel closed.');
    setNotice('Viewing stopped. Stop the capture on your phone as well.');
  };

  const nav = [
    { id: 'overview', label: 'Overview', icon: Activity },
    { id: 'devices', label: 'My devices', icon: Smartphone },
    { id: 'files', label: 'Shared files', icon: FolderOpen },
    { id: 'security', label: 'Security', icon: ShieldCheck },
  ];

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark"><Link2 size={19}/></div>
          <span>relay<span className="brand-light">view</span></span>
          <span className="beta">BETA</span>
        </div>
        <div className="workspace-label">WORKSPACE</div>
        <div className="workspace-card">
          <div className="workspace-avatar">K</div>
          <div><strong>Personal space</strong><small>Private workspace</small></div>
          <MoreHorizontal size={18} className="muted"/>
        </div>
        <nav>
          {nav.map(item => {
            const Icon = item.icon;
            return <button key={item.id} className={selected === item.id ? 'nav-item active' : 'nav-item'} onClick={() => setSelected(item.id)}>
              <Icon size={17}/><span>{item.label}</span>{item.id === 'devices' && <em>0</em>}
            </button>;
          })}
        </nav>
        <div className="sidebar-bottom">
          <div className="secure-note"><div className="secure-icon"><LockKeyhole size={15}/></div><div><b>Your data stays yours</b><p>Sharing always requires approval from the device.</p></div></div>
          <button className="profile-row" onClick={() => setShowHelp(v => !v)}>
            <div className="profile-avatar">KS</div><span><b>Personal account</b><small>Local preview</small></span><MoreHorizontal size={17}/>
          </button>
        </div>
      </aside>

      <main className="main">
        <header className="topbar">
          <div className="breadcrumbs">Workspace <ChevronRight size={14}/> <b>{nav.find(x => x.id === selected)?.label}</b></div>
          <div className="top-actions"><div className="connection-pill"><span className={connected ? 'dot green' : 'dot'}></span>{connected ? 'Server connected' : 'Not connected'}</div><button className="icon-button" onClick={() => setShowHelp(v => !v)} aria-label="Help"><CircleHelp size={18}/></button><div className="profile-avatar small">KS</div></div>
        </header>

        <div className="content">
          <div className="welcome-row">
            <div><div className="eyebrow">PERSONAL DEVICE HUB</div><h1>Your devices, <span>together.</span></h1><p>Connect your phone to your laptop. Share only what you choose.</p></div>
            <button className="button secondary" onClick={() => { createPairing(); }}><RefreshCw size={15}/> Refresh code</button>
          </div>

          {selected === 'overview' && <>
            <div className="status-banner"><div className="banner-icon"><ShieldCheck size={19}/></div><div><b>Private by design</b><p>Your phone must approve every screen, camera or file-sharing session. RelayView cannot silently access device data.</p></div><button onClick={() => setSelected('security')}>Security details <ChevronRight size={14}/></button></div>

            <section className="section">
              <div className="section-heading"><div><h2>Device connection</h2><p>Pair a phone with this dashboard</p></div><span className="step-label"><span>01</span> CONNECT</span></div>
              <div className="connection-grid">
                <div className="pair-card">
                  <div className="card-top"><div className="device-icon"><Smartphone size={21}/></div><span className="live-tag"><i/> READY TO PAIR</span></div>
                  <h3>Connect a device</h3><p className="card-description">Open RelayView on your phone and enter this one-time code.</p>
                  <div className="code-box"><div><small>YOUR PAIRING CODE</small><strong>{code}</strong></div><button onClick={copyCode} title="Copy code"><Copy size={17}/></button></div>
                  <div className="pair-actions"><button className="button primary" onClick={createPairing}><Plus size={16}/> Create pairing session</button>{connected && <button className="button secondary" onClick={revokeSession}><X size={15}/> Revoke session</button>}</div>
                  <div className="hint"><LockKeyhole size={13}/> Code is single-use and expires after five minutes. Never share it publicly.</div>{pendingDevice && <div className="pending-device"><b>Pairing request</b><p>{pendingDevice.name} · {pendingDevice.platform}</p><button className="button primary" onClick={approveDevice}>Approve this device</button></div>}
                </div>
                <div className="how-card">
                  <div className="how-title"><Zap size={17}/> <b>How it works</b></div>
                  <div className="how-step"><div className="step-number">1</div><div><b>Pair your phone</b><p>Enter the one-time code in the companion app.</p></div></div>
                  <div className="how-step"><div className="step-number">2</div><div><b>Approve on your phone</b><p>Your phone shows exactly what the website is requesting.</p></div></div>
                  <div className="how-step"><div className="step-number">3</div><div><b>Start a secure session</b><p>View a live stream or receive files you've selected.</p></div></div>
                  <div className="protocol-note"><Cloud size={15}/> WebRTC media · WebSocket signalling</div>
                </div>
              </div>
            </section>

            <section className="section">
              <div className="section-heading"><div><h2>Connected devices</h2><p>Devices you've paired with this workspace</p></div><button className="text-button" onClick={() => setSelected('devices')}>Manage devices <ChevronRight size={14}/></button></div>
              {online.length ? online.map(device => <div className="empty-devices" key={device.id}><div className="empty-device-icon"><Smartphone size={24}/></div><b>{device.name}</b><p>{device.platform} · {device.status}</p>{sessionActive && <button className="text-button" onClick={revokeSession}>Revoke this device <ChevronRight size={14}/></button>}</div>) : <div className="empty-devices"><div className="empty-device-icon"><Smartphone size={24}/></div><b>No devices connected yet</b><p>Your phone will appear here after successful pairing.</p><button className="text-button" onClick={createPairing}>Pair your first device <ChevronRight size={14}/></button></div>}
            </section>

            <section className="section">
              <div className="section-heading"><div><h2>Live screen</h2><p>View a screen shared by your paired phone</p></div><span className="step-label"><span>02</span> VIEW</span></div>
              <div className="viewer-card">
                <div className="viewer-top"><div><span className={shareState === 'viewing' ? 'dot green' : 'dot'}></span><b>{shareState === 'viewing' ? 'Live phone media' : shareState === 'connecting' ? 'Connecting…' : 'No active stream'}</b></div><div className="viewer-controls"><button className="button secondary small" onClick={startViewer} disabled={!sessionActive}><ScreenShare size={14}/> Request screen / camera</button><button className="button danger-ghost small" onClick={stopViewer}><X size={14}/> Stop</button></div></div>
                <div className="video-stage">{shareState === 'idle' && <div className="video-placeholder"><div className="monitor-orb"><Monitor size={31}/></div><b>Your phone screen will appear here</b><p>Pair a phone, then request a screen-sharing session.</p></div>}<video ref={videoRef} autoPlay playsInline controls={shareState === 'viewing'} className={shareState === 'viewing' ? 'video-live' : 'video-hidden'}/></div>
              </div>
            </section>
          </>}

          {selected === 'devices' && <section className="section page-panel"><h2>My devices</h2><p className="subheading">Manage phones and computers paired to your personal workspace.</p>{online.length ? online.map(device => <div className="empty-devices" key={device.id}><Smartphone size={27}/><b>{device.name}</b><p>{device.platform} · {device.status}</p><button className="button secondary" onClick={revokeSession}>Revoke session</button></div>) : <div className="empty-devices"><Smartphone size={27}/><b>No paired devices</b><p>Start by creating a pairing session from Overview.</p><button className="button primary" onClick={() => setSelected('overview')}>Go to overview</button></div>}</section>}
          {selected === 'files' && <section className="section page-panel"><h2>Shared files</h2><p className="subheading">Only files explicitly selected and shared from a device will appear here.</p><div className="notice"><FolderOpen size={15}/><span>{transferStatus}</span></div><div className="pair-actions"><button className="button primary" onClick={startFileTransfer} disabled={!sessionActive}><Link2 size={15}/> Connect phone for file transfer</button><button className="button danger-ghost small" onClick={stopViewer}><X size={14}/> Stop transfer</button></div>{sharedFiles.length ? sharedFiles.map(file => <div className="empty-devices" key={file.id}><div className="empty-device-icon"><FileImage size={24}/></div><b>{file.name}</b><p>{(file.size / (1024 * 1024)).toFixed(2)} MB · Received from your phone</p><a className="button primary" href={file.url} download={file.name}><ArrowDownToLine size={15}/> Download file</a></div>) : <div className="empty-devices"><FolderOpen size={27}/><b>No files received yet</b><p>Connect the phone above, then choose a file on the phone. Received files will appear here for download.</p></div>}</section>}
          {selected === 'security' && <section className="section page-panel"><h2>Security & permissions</h2><p className="subheading">RelayView is designed for your own devices and consent-based support.</p><div className="security-list"><div><ShieldCheck/><span><b>Visible approval</b><small>Every screen or camera session must be approved on the source phone.</small></span><Check/></div><div><LockKeyhole/><span><b>Scoped sharing</b><small>No silent access to messages, passwords, app databases or private files.</small></span><Check/></div><div><Wifi/><span><b>Encrypted transport</b><small>WebRTC encrypts real-time media in transit. Production also needs secure signalling and authenticated sessions.</small></span><Check/></div><div><X/><span><b>Revocation</b><small>End a session from the dashboard or the source device at any time.</small></span><Check/></div></div></section>}

          <div className="notice"><Activity size={15}/><span>{notice}</span><button onClick={() => setNotice('Ready.')}>Dismiss</button></div>
          <footer><span>RELAYVIEW <i>·</i> PRIVATE DEVICE ACCESS</span><span>Built for devices you own or are authorized to access.</span></footer>
        </div>
      </main>
      {showHelp && <div className="help-popover"><button className="close-help" onClick={() => setShowHelp(false)}><X size={16}/></button><b>RelayView preview</b><p>This is the web dashboard shell. Native phone companions are required for screen capture, camera access and device file pickers.</p><a href="https://developer.android.com/media/grow/media-projection" target="_blank" rel="noreferrer">Android screen sharing docs ↗</a><a href="https://developer.apple.com/documentation/replaykit" target="_blank" rel="noreferrer">Apple ReplayKit docs ↗</a></div>}
    </div>
  );
}
