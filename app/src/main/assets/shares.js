// Direct Share 2.0 — three-step wizard: Select → Connect → Transfer
// Chunked resumable transfer with SHA-256 per chunk, QR + invite code, nearby device, explicit fallback.

(async () => {
  const $ = (sel, root=document) => root.querySelector(sel);
  const $$ = (sel, root=document) => [...root.querySelectorAll(sel)];
  const dt = (key, fb) => { const i18n = window.DashboardI18n; const v = i18n?.t(key); return v && v !== key ? v : fb; };
  const esc = s => String(s).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
  const bytes = n => { const u = ['B','KB','MB','GB','TB']; let i=0; while(n>=1024&&i<u.length-1){n/=1024;i++;} return `${n.toFixed(i?1:0)} ${u[i]}`; };
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const apiBase = () => { const m = location.pathname.match(/^\/api\//); return m ? '' : '/api'; };

  // Binary framing protocol:
  // Message types (1 byte): 0=file-start, 1=chunk, 2=chunk-ack, 3=file-end, 4=resume-request, 5=resume-response, 6=error
  // file-start: [type(1)] [fileIndex(4)] [fileNameLen(2)] [fileName] [fileSize(8)] [totalChunks(4)] [fileSHA256(32)]
  // chunk: [type(1)] [fileIndex(4)] [chunkIndex(4)] [chunkSize(4)] [chunkSHA256(32)] [data...]
  // chunk-ack: [type(1)] [fileIndex(4)] [chunkIndex(4)] [ok(1)]
  // file-end: [type(1)] [fileIndex(4)] [verified(1)]
  // resume-request: [type(1)] [fileIndex(4)] [lastAckedChunk(4)]
  // resume-response: [type(1)] [fileIndex(4)] [nextChunk(4)]
  // error: [type(1)] [code(2)] [messageLen(2)] [message]

  const MSG_TYPES = {
    FILE_START: 0, CHUNK: 1, CHUNK_ACK: 2, FILE_END: 3,
    RESUME_REQ: 4, RESUME_RESP: 5, ERROR: 6
  };
  const ERROR_CODES = { VERIFY_FAILED: 1, WRITE_FAILED: 2, ROOM_CLOSED: 3, CANCELLED: 4 };

  // State
  let files = [];           // {file, name, size, type, folderPath?, chunks?, uploaded?, sha256?, verified?}
  let room = null;          // {id, code, hostToken, guestToken?, fallbackUrl?, expiry?}
  let ws = null;            // WebRTC data channel
  let peerConn = null;
  let isHost = false;
  let currentStep = 1;
  let transferStartTime = 0;
  let bytesSentTotal = 0;
  let lastSpeedCalc = { time: 0, bytes: 0 };
  let dataChannel = null;
  let pendingAcks = new Map(); // key: "fileIndex:chunkIndex" -> {resolve, reject, timeout}
  let receiverState = { currentFile: null, fileHandle: null, writer: null, expectedChunks: 0, receivedChunks: new Set() };
  let isTransferring = false;

  // IndexedDB for resume
  const DB_NAME = 'PhoneServerShares';
  const DB_VERSION = 1;
  let db = null;

  // DOM
  const panels = {1: $('#step1'), 2: $('#step2'), 3: $('#step3')};
  const steppers = $$('.step');
  const fileInput = $('#fileInput');
  const dropzone = $('#dropzone');
  const fileList = $('#fileList');
  const clearAllBtn = $('#clearAllBtn');
  const next1Btn = $('#next1Btn');
  const pickFilesBtn = $('#pickFilesBtn');
  const pickFolderBtn = $('#pickFolderBtn');
  const nearbyList = $('#nearbyList');
  const qrBox = $('#qrBox');
  const inviteCodeEl = $('#inviteCode');
  const copyCodeBtn = $('#copyCodeBtn');
  const refreshCodeBtn = $('#refreshCodeBtn');
  const enableFallbackBtn = $('#enableFallbackBtn');
  const fallbackLink = $('#fallbackLink');
  const fallbackUrl = $('#fallbackUrl');
  const copyFallbackBtn = $('#copyFallbackBtn');
  const back2Btn = $('#back2Btn');
  const next2Btn = $('#next2Btn');
  const progressRing = $('#progressRing');
  const progressText = $('#progressText');
  const transferTable = $('#transferTable');
  const transferBody = $('#transferBody');
  const transferDone = $('#transferDone');
  const transferStatus = $('#transferStatus');
  const back3Btn = $('#back3Btn');
  const newTransferBtn = $('#newTransferBtn');

  // Helpers
  function showStep(n) {
    Object.values(panels).forEach(p => p?.classList.add('hidden'));
    panels[n]?.classList.remove('hidden');
    steppers.forEach(s => { s.classList.remove('active','done'); });
    for (let i=1; i<=3; i++) {
      const el = steppers.find(s => s.dataset.step == i);
      if (i < n) el?.classList.add('done');
      else if (i === n) el?.classList.add('active');
    }
    currentStep = n;
  }

  function setHTML(el, html) { if (el) el.innerHTML = html; }
  function toast(msg, err) { if (window.toast) window.toast(msg, err); else console.log(err?'ERR':'', msg); }

  // SHA-256
  async function sha256(data) {
    const buf = await crypto.subtle.digest('SHA-256', data);
    return [...new Uint8Array(buf)].map(b => b.toString(16).padStart(2,'0')).join('');
  }

  // IndexedDB
  async function initDB() {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = e => {
        const database = e.target.result;
        if (!database.objectStoreNames.contains('transfers')) {
          database.createObjectStore('transfers', {keyPath: 'roomId'});
        }
      };
      req.onsuccess = e => { db = e.target.result; resolve(db); };
      req.onerror = e => reject(e.target.error);
    });
  }

  async function saveTransferState() {
    if (!db || !room) return;
    const state = {
      roomId: room.id,
      files: files.map(f => ({
        name: f.name, size: f.size, type: f.type, folderPath: f.folderPath,
        uploaded: f.uploaded, sha256: f.sha256, verified: f.verified
      })),
      isHost,
      timestamp: Date.now()
    };
    return new Promise((resolve, reject) => {
      const tx = db.transaction('transfers', 'readwrite');
      tx.objectStore('transfers').put(state);
      tx.oncomplete = resolve;
      tx.onerror = e => reject(e.target.error);
    });
  }

  async function loadTransferState(roomId) {
    if (!db) return null;
    return new Promise((resolve, reject) => {
      const tx = db.transaction('transfers', 'readonly');
      const req = tx.objectStore('transfers').get(roomId);
      req.onsuccess = e => resolve(e.target.result);
      tx.onerror = e => reject(e.target.error);
    });
  }

  async function clearTransferState(roomId) {
    if (!db) return;
    return new Promise((resolve, reject) => {
      const tx = db.transaction('transfers', 'readwrite');
      tx.objectStore('transfers').delete(roomId);
      tx.oncomplete = resolve;
      tx.onerror = e => reject(e.target.error);
    });
  }

  // Chunk a file into 64 KiB pieces
  const CHUNK_SIZE = 64 * 1024;
  async function chunkFile(file) {
    const chunks = [];
    let offset = 0;
    while (offset < file.size) {
      const slice = file.slice(offset, offset + CHUNK_SIZE);
      const buf = await slice.arrayBuffer();
      const hash = await sha256(buf);
      chunks.push({index: chunks.length, offset, size: slice.size, hash, data: buf});
      offset += CHUNK_SIZE;
    }
    return chunks;
  }

  // Binary encoding helpers
  function writeUint8(view, offset, val) { view.setUint8(offset, val); }
  function writeUint16(view, offset, val) { view.setUint16(offset, val, true); }
  function writeUint32(view, offset, val) { view.setUint32(offset, val, true); }
  function writeUint64(view, offset, val) {
    view.setUint32(offset, Number(val & 0xffffffffn), true);
    view.setUint32(offset + 4, Number((val >> 32n) & 0xffffffffn), true);
  }
  function readUint8(view, offset) { return view.getUint8(offset); }
  function readUint16(view, offset) { return view.getUint16(offset, true); }
  function readUint32(view, offset) { return view.getUint32(offset, true); }
  function readUint64(view, offset) {
    return (BigInt(view.getUint32(offset, true)) | (BigInt(view.getUint32(offset + 4, true)) << 32n));
  }

  function encodeFileStart(fileIndex, file) {
    const nameBytes = new TextEncoder().encode(file.name);
    const hashBytes = hexToBytes(file.sha256);
    const size = 1 + 4 + 2 + nameBytes.length + 8 + 4 + 32;
    const buf = new ArrayBuffer(size);
    const view = new DataView(buf);
    let off = 0;
    writeUint8(view, off++, MSG_TYPES.FILE_START);
    writeUint32(view, off, fileIndex); off += 4;
    writeUint16(view, off, nameBytes.length); off += 2;
    new Uint8Array(buf, off, nameBytes.length).set(nameBytes); off += nameBytes.length;
    writeUint64(view, off, BigInt(file.size)); off += 8;
    writeUint32(view, off, file.chunks.length); off += 4;
    new Uint8Array(buf, off, 32).set(hashBytes);
    return buf;
  }

  function encodeChunk(fileIndex, chunk) {
    const hashBytes = hexToBytes(chunk.hash);
    const size = 1 + 4 + 4 + 4 + 32 + chunk.data.byteLength;
    const buf = new ArrayBuffer(size);
    const view = new DataView(buf);
    let off = 0;
    writeUint8(view, off++, MSG_TYPES.CHUNK);
    writeUint32(view, off, fileIndex); off += 4;
    writeUint32(view, off, chunk.index); off += 4;
    writeUint32(view, off, chunk.data.byteLength); off += 4;
    new Uint8Array(buf, off, 32).set(hashBytes); off += 32;
    new Uint8Array(buf, off).set(new Uint8Array(chunk.data));
    return buf;
  }

  function encodeChunkAck(fileIndex, chunkIndex, ok) {
    const buf = new ArrayBuffer(1 + 4 + 4 + 1);
    const view = new DataView(buf);
    let off = 0;
    writeUint8(view, off++, MSG_TYPES.CHUNK_ACK);
    writeUint32(view, off, fileIndex); off += 4;
    writeUint32(view, off, chunkIndex); off += 4;
    writeUint8(view, off, ok ? 1 : 0);
    return buf;
  }

  function encodeFileEnd(fileIndex, verified) {
    const buf = new ArrayBuffer(1 + 4 + 1);
    const view = new DataView(buf);
    let off = 0;
    writeUint8(view, off++, MSG_TYPES.FILE_END);
    writeUint32(view, off, fileIndex); off += 4;
    writeUint8(view, off, verified ? 1 : 0);
    return buf;
  }

  function encodeResumeRequest(fileIndex, lastAcked) {
    const buf = new ArrayBuffer(1 + 4 + 4);
    const view = new DataView(buf);
    let off = 0;
    writeUint8(view, off++, MSG_TYPES.RESUME_REQ);
    writeUint32(view, off, fileIndex); off += 4;
    writeUint32(view, off, lastAcked);
    return buf;
  }

  function encodeError(code, message) {
    const msgBytes = new TextEncoder().encode(message);
    const buf = new ArrayBuffer(1 + 2 + 2 + msgBytes.length);
    const view = new DataView(buf);
    let off = 0;
    writeUint8(view, off++, MSG_TYPES.ERROR);
    writeUint16(view, off, code); off += 2;
    writeUint16(view, off, msgBytes.length); off += 2;
    new Uint8Array(buf, off).set(msgBytes);
    return buf;
  }

  function hexToBytes(hex) {
    const bytes = new Uint8Array(hex.length / 2);
    for (let i = 0; i < hex.length; i += 2) bytes[i/2] = parseInt(hex.substr(i, 2), 16);
    return bytes;
  }

  // Step 1: Select
  function renderFileList() {
    if (!files.length) { fileList.hidden = true; clearAllBtn.hidden = true; return; }
    fileList.hidden = false; clearAllBtn.hidden = false;
    setHTML(fileList, files.map((f, i) => `
      <div class="file-item">
        <div class="thumb">${f.type?.startsWith('image/') ? '🖼' : f.type?.startsWith('video/') ? '🎬' : '📄'}</div>
        <div class="info"><div class="name">${esc(f.name)}</div><div class="size">${bytes(f.size)} ${f.folderPath ? ' · ' + esc(f.folderPath) : ''}</div></div>
        <button class="remove" data-idx="${i}" aria-label="Remove">${'✕'}</button>
      </div>
    `).join(''));
    $$('.remove', fileList).forEach(b => b.onclick = () => { files.splice(+b.dataset.idx, 1); renderFileList(); updateNext1(); });
  }

  function updateNext1() { next1Btn.disabled = !files.length; }

  function addFiles(list) {
    for (const f of list) {
      if (f.size > 2 * 1024 * 1024 * 1024) { toast(dt('share.err.tooLarge', 'File too large (max 2 GB)'), true); continue; }
      files.push({file: f, name: f.name, size: f.size, type: f.type || 'application/octet-stream', folderPath: f.webkitRelativePath || ''});
    }
    renderFileList(); updateNext1();
  }

  dropzone.addEventListener('dragover', e => { e.preventDefault(); dropzone.classList.add('active'); });
  dropzone.addEventListener('dragleave', e => { if (!dropzone.contains(e.relatedTarget)) dropzone.classList.remove('active'); });
  dropzone.addEventListener('drop', e => { e.preventDefault(); dropzone.classList.remove('active'); addFiles([...e.dataTransfer.files]); });
  dropzone.addEventListener('click', () => fileInput.click());
  dropzone.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); fileInput.click(); } });
  fileInput.addEventListener('change', e => { addFiles([...e.target.files]); e.target.value = ''; });
  pickFilesBtn.onclick = () => { fileInput.removeAttribute('webkitdirectory'); fileInput.removeAttribute('directory'); fileInput.click(); };
  pickFolderBtn.onclick = () => { fileInput.setAttribute('webkitdirectory', ''); fileInput.setAttribute('directory', ''); fileInput.click(); };
  clearAllBtn.onclick = () => { files = []; renderFileList(); updateNext1(); };
  next1Btn.onclick = () => { showStep(2); initStep2(); };

  // Step 2: Connect
  let nearbyPoll = null;

  async function initStep2() {
    await initDB();
    // Check for resume state
    const saved = await loadTransferState(room?.id);
    if (saved && saved.timestamp > Date.now() - 30*60*1000) { // 30 min
      if (confirm(dt('share.resumeFound', 'Resume previous transfer?'))) {
        // Restore state
        room = {...room, ...saved};
        files = saved.files.map((f, i) => ({...f, file: null, chunks: []}));
        // Would need to re-pick files - for now just clear
      }
    }

    // Create room
    try {
      const r = await fetch(apiBase() + '/shares/rooms', {method: 'POST', headers: {'Content-Type':'application/json', 'X-PhoneServer-Request':'1'}, body: JSON.stringify({fileCount: files.length, totalSize: files.reduce((s,f)=>s+f.size,0)})});
      if (!r.ok) throw new Error((await r.json()).error || 'Failed to create room');
      room = await r.json();
      isHost = true;
      renderInvite();
      startNearbyPoll();
      watchRoomEvents();
    } catch (e) { toast(e.message, true); }
  }

  async function renderInvite() {
    inviteCodeEl.textContent = room.code.match(/.{1,3}/g).join(' ');
    copyCodeBtn.hidden = false; refreshCodeBtn.hidden = false;
    // Generate QR
    const url = `${location.origin}/share/#${room.code}`;
    try {
      const qr = await generateQR(url);
      setHTML(qrBox, qr); qrBox.hidden = false;
    } catch (_) { qrBox.hidden = true; }
  }

  async function generateQR(text) {
    // Simple QR using a tiny library or API — here we use a placeholder SVG
    // In production, use a proper QR library. For now, return a placeholder.
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200" width="200" height="200"><rect width="200" height="200" style="fill:var(--surface)"/><text x="100" y="100" text-anchor="middle" font-size="12" style="fill:var(--muted)">QR: ${esc(text)}</text></svg>`;
  }

  copyCodeBtn.onclick = async () => { await navigator.clipboard.writeText(room.code); toast(dt('share.copied', 'Copied')); };
  refreshCodeBtn.onclick = async () => {
    try {
      const r = await fetch(apiBase() + `/shares/rooms/${room.id}/refresh`, {method: 'POST', headers: {'X-PhoneServer-Request':'1'}});
      if (!r.ok) throw new Error('Failed to refresh');
      room = await r.json();
      renderInvite();
      toast(dt('share.refreshed', 'New code generated'));
    } catch (e) { toast(e.message, true); }
  };

  // Nearby device discovery
  async function startNearbyPoll() {
    nearbyPoll = setInterval(async () => {
      try {
        const r = await fetch(apiBase() + '/shares/nearby', {headers: {'X-PhoneServer-Request':'1'}});
        if (!r.ok) return;
        const data = await r.json();
        renderNearby(data.devices || []);
      } catch (_) {}
    }, 3000);
    // Initial
    try {
      const r = await fetch(apiBase() + '/shares/nearby', {headers: {'X-PhoneServer-Request':'1'}});
      if (r.ok) renderNearby((await r.json()).devices || []);
    } catch (_) {}
  }

  function renderNearby(devices) {
    if (!devices.length) { setHTML(nearbyList, `<div class="hint">${dt('share.nearby.none', 'No nearby devices found. Make sure the other device has Phone Server open on the same network.')}</div>`); return; }
    setHTML(nearbyList, devices.map(d => `
      <div class="device" data-id="${esc(d.id)}" role="listitem">
        <div class="icon">${d.type === 'phone' ? '📱' : '💻'}</div>
        <div class="grow"><div class="name">${esc(d.name)}</div><div class="sub">${esc(d.model || '')} · ${esc(d.address)}</div></div>
      </div>
    `).join(''));
    $$('.device', nearbyList).forEach(el => {
      el.onclick = async () => {
        $$('.device', nearbyList).forEach(x => x.classList.remove('selected'));
        el.classList.add('selected');
        await joinAsGuest(el.dataset.id);
      };
    });
  }

  async function joinAsGuest(targetId) {
    try {
      const r = await fetch(apiBase() + `/shares/rooms/${room.id}/join`, {
        method: 'POST', headers: {'Content-Type':'application/json', 'X-PhoneServer-Request':'1'},
        body: JSON.stringify({target: targetId, code: room.code})
      });
      if (!r.ok) throw new Error((await r.json()).error || 'Join failed');
      const data = await r.json();
      room.guestToken = data.token;
      toast(dt('share.connected', 'Connected to ') + targetId);
      next2Btn.disabled = false;
    } catch (e) { toast(e.message, true); }
  }

  // Room events (SSE)
  function watchRoomEvents() {
    const es = new EventSource(apiBase() + `/shares/rooms/${room.id}/events`);
    es.onmessage = e => {
      const msg = JSON.parse(e.data);
      if (msg.type === 'guest_joined') {
        toast(dt('share.guestJoined', 'Guest joined'));
        next2Btn.disabled = false;
      } else if (msg.type === 'guest_left') {
        toast(dt('share.guestLeft', 'Guest left'), true);
        next2Btn.disabled = true;
      } else if (msg.type === 'cancelled') {
        es.close(); toast(dt('share.cancelled', 'Transfer cancelled'), true); resetAll();
      } else if (msg.type === 'signal') {
        handleSignal(msg).catch(e => console.error('Signal handling failed:', e));
      }
    };
    es.onerror = () => es.close();
    room._es = es;
  }

  // Fallback link
  enableFallbackBtn.onclick = async () => {
    try {
      const r = await fetch(apiBase() + `/shares/rooms/${room.id}/fallback`, {method: 'POST', headers: {'X-PhoneServer-Request':'1'}});
      if (!r.ok) throw new Error((await r.json()).error || 'Failed');
      const data = await r.json();
      fallbackUrl.value = data.url;
      fallbackLink.hidden = false;
      enableFallbackBtn.hidden = true;
      toast(dt('share.fallbackReady', 'Fallback link ready'));
    } catch (e) { toast(e.message, true); }
  };
  copyFallbackBtn.onclick = async () => { await navigator.clipboard.writeText(fallbackUrl.value); toast(dt('share.copied', 'Copied')); };

  // Step 3: Transfer
  async function initStep3() {
    showStep(3);
    await startTransfer();
  }

  next2Btn.onclick = initStep3;
  back2Btn.onclick = () => showStep(1);
  back3Btn.onclick = () => showStep(2);
  newTransferBtn.onclick = resetAll;

  async function startTransfer() {
    progressRing.hidden = false; progressText.hidden = false; transferTable.hidden = false; transferDone.hidden = true;
    setHTML(transferBody, '');
    setHTML(transferStatus, dt('share.step3.connecting', 'Establishing connection…'));

    // Prepare chunks for all files
    for (const f of files) {
      f.chunks = await chunkFile(f);
      f.uploaded = 0;
      f.sha256 = await sha256(await f.file.arrayBuffer());
      f.verified = false;
      addTransferRow(f);
    }

    // WebRTC setup
    try {
      peerConn = new RTCPeerConnection({iceServers: [{urls: 'stun:stun.l.google.com:19302'}]});

      // Set up data channel
      if (isHost) {
        dataChannel = peerConn.createDataChannel('transfer', {ordered: true, maxRetransmits: 0});
        setupDataChannel(dataChannel);
      } else {
        peerConn.ondatachannel = e => {
          dataChannel = e.channel;
          setupDataChannel(dataChannel);
        };
      }

      peerConn.onicecandidate = e => {
        if (e.candidate) {
          sendSignal({type: 'candidate', candidate: e.candidate.toJSON()});
        }
      };

      if (isHost) {
        const offer = await peerConn.createOffer();
        await peerConn.setLocalDescription(offer);
        await sendSignal({type: 'offer', sdp: offer.sdp});
      } else {
        // Guest waits for offer via SSE
      }
    } catch (e) { toast(e.message, true); }
  }

  function setupDataChannel(dc) {
    dc.binaryType = 'arraybuffer';
    dc.onopen = () => {
      setHTML(transferStatus, dt('share.step3.connected', 'Connected. Starting transfer…'));
      transferStartTime = Date.now();
      bytesSentTotal = 0;
      lastSpeedCalc = { time: transferStartTime, bytes: 0 };
      isTransferring = true;
      sendNextChunk();
    };
    dc.onclose = () => {
      if (isTransferring) {
        setHTML(transferStatus, dt('share.step3.disconnected', 'Connection closed'));
        // Attempt reconnection
        attemptReconnect();
      }
    };
    dc.onerror = e => { console.error('DC error', e); };
    dc.onmessage = e => handleDataChannelMessage(e.data).catch(err => console.error('Data channel message failed:', err));
  }

  async function sendSignal(msg) {
    try {
      await fetch(apiBase() + `/shares/rooms/${room.id}/signal`, {
        method: 'POST', headers: {'Content-Type':'application/json', 'X-PhoneServer-Request':'1'},
        body: JSON.stringify(msg)
      });
    } catch (e) { console.error('Signal send failed:', e); }
  }

  async function handleSignal(msg) {
    if (msg.type === 'offer' && !isHost) {
      peerConn.setRemoteDescription(new RTCSessionDescription(msg));
      const answer = await peerConn.createAnswer();
      await peerConn.setLocalDescription(answer);
      await sendSignal({type: 'answer', sdp: answer.sdp});
    } else if (msg.type === 'answer' && isHost) {
      await peerConn.setRemoteDescription(new RTCSessionDescription(msg));
    } else if (msg.type === 'candidate') {
      await peerConn.addIceCandidate(new RTCIceCandidate(msg.candidate));
    }
  }

  async function attemptReconnect() {
    toast(dt('share.reconnecting', 'Connection lost. Reconnecting…'), false);
    try {
      if (isHost) {
        const offer = await peerConn.createOffer();
        await peerConn.setLocalDescription(offer);
        await sendSignal({type: 'offer', sdp: offer.sdp});
      }
      // Wait for new data channel
      await new Promise(resolve => setTimeout(resolve, 5000));
      if (dataChannel && dataChannel.readyState === 'open') {
        toast(dt('share.reconnected', 'Reconnected! Resuming transfer…'), false);
        // Send resume requests for incomplete files
        for (let i = 0; i < files.length; i++) {
          const f = files[i];
          if (f.uploaded < f.chunks.length) {
            dataChannel.send(encodeResumeRequest(i, f.uploaded));
          }
        }
        sendNextChunk();
      } else {
        throw new Error('Reconnection timeout');
      }
    } catch (e) {
      toast(e.message, true);
      isTransferring = false;
    }
  }

  async function handleDataChannelMessage(data) {
    const buf = data instanceof ArrayBuffer ? data : (data instanceof Blob ? await data.arrayBuffer() : null);
    if (!buf) return;
    const view = new DataView(buf);
    const type = readUint8(view, 0);

    try {
      switch (type) {
        case MSG_TYPES.FILE_START:
          handleFileStart(view);
          break;
        case MSG_TYPES.CHUNK:
          handleChunk(view, buf);
          break;
        case MSG_TYPES.CHUNK_ACK:
          handleChunkAck(view);
          break;
        case MSG_TYPES.FILE_END:
          handleFileEnd(view);
          break;
        case MSG_TYPES.RESUME_REQ:
          handleResumeRequest(view);
          break;
        case MSG_TYPES.RESUME_RESP:
          handleResumeResponse(view);
          break;
        case MSG_TYPES.ERROR:
          handleError(view);
          break;
      }
    } catch (e) {
      console.error('Message handling error:', e);
      dataChannel?.send(encodeError(ERROR_CODES.WRITE_FAILED, e.message));
    }
  }

  function handleFileStart(view) {
    let off = 1;
    const fileIndex = readUint32(view, off); off += 4;
    const nameLen = readUint16(view, off); off += 2;
    const name = new TextDecoder().decode(new Uint8Array(view.buffer, off, nameLen)); off += nameLen;
    const fileSize = readUint64(view, off); off += 8;
    const totalChunks = readUint32(view, off); off += 4;
    const fileHash = bytesToHex(new Uint8Array(view.buffer, off, 32));

    receiverState.currentFile = {fileIndex, name, fileSize, totalChunks, fileHash, chunksReceived: 0};
    receiverState.receivedChunks.clear();

    // Create file in browser (using File System Access API or download)
    // For now, we'll accumulate in memory and download at the end
    receiverState.chunksBuffer = new Array(totalChunks);
  }

  async function handleChunk(view, fullBuf) {
    let off = 1;
    const fileIndex = readUint32(view, off); off += 4;
    const chunkIndex = readUint32(view, off); off += 4;
    const chunkSize = readUint32(view, off); off += 4;
    const chunkHash = bytesToHex(new Uint8Array(view.buffer, off, 32)); off += 32;
    const chunkData = fullBuf.slice(off, off + chunkSize);

    // Verify chunk hash
    const computedHash = await sha256(chunkData);
    if (computedHash !== chunkHash) {
      dataChannel.send(encodeChunkAck(fileIndex, chunkIndex, false));
      dataChannel.send(encodeError(ERROR_CODES.VERIFY_FAILED, `Chunk ${chunkIndex} hash mismatch`));
      return;
    }

    // Store chunk
    receiverState.receivedChunks.add(chunkIndex);
    receiverState.chunksBuffer[chunkIndex] = chunkData;
    receiverState.currentFile.chunksReceived++;

    // Send ack
    dataChannel.send(encodeChunkAck(fileIndex, chunkIndex, true));

    // Update progress if we're the receiver
    if (!isHost) {
      const f = files[fileIndex];
      if (f) {
        f.uploaded = receiverState.currentFile.chunksReceived;
        const pct = Math.round(100 * f.uploaded / f.chunks.length);
        updateTransferRow(f, pct, calculateSpeed(chunkSize));
        setHTML(transferStatus, `${dt('share.step3.sending', 'Receiving')} ${esc(f.name)} (${pct}%)`);
      }
    }
  }

  function handleChunkAck(view) {
    let off = 1;
    const fileIndex = readUint32(view, off); off += 4;
    const chunkIndex = readUint32(view, off); off += 4;
    const ok = readUint8(view, off) === 1;

    const key = `${fileIndex}:${chunkIndex}`;
    const pending = pendingAcks.get(key);
    if (pending) {
      clearTimeout(pending.timeout);
      pendingAcks.delete(key);
      if (ok) {
        pending.resolve();
      } else {
        pending.reject(new Error('Chunk rejected by receiver'));
      }
    }
  }

  async function handleFileEnd(view) {
    let off = 1;
    const fileIndex = readUint32(view, off); off += 4;
    const verified = readUint8(view, off) === 1;

    if (!isHost) {
      // Verify complete file
      const f = files[fileIndex];
      if (f && receiverState.chunksBuffer) {
        const completeData = new Blob(receiverState.chunksBuffer);
        const computedHash = await sha256(await completeData.arrayBuffer());
        if (computedHash === f.sha256) {
          f.verified = true;
          // Trigger download
          downloadBlob(completeData, f.name);
          updateTransferRow(f, 100, 0);
          setHTML(transferStatus, `${dt('share.step3.done', 'Received')} ${esc(f.name)}`);
        } else {
          dataChannel.send(encodeError(ERROR_CODES.VERIFY_FAILED, `File ${f.name} hash mismatch`));
        }
      }
    } else {
      // Host: file transfer complete
      const f = files[fileIndex];
      if (f) f.verified = verified;
      saveTransferState();
      sendNextChunk();
    }
  }

  function handleResumeRequest(view) {
    let off = 1;
    const fileIndex = readUint32(view, off); off += 4;
    const lastAcked = readUint32(view, off);

    const f = files[fileIndex];
    if (f) {
      // Update uploaded count based on ack
      f.uploaded = Math.max(f.uploaded, lastAcked + 1);
      dataChannel.send(encodeResumeResponse(fileIndex, f.uploaded));
    }
  }

  function handleResumeResponse(view) {
    let off = 1;
    const fileIndex = readUint32(view, off); off += 4;
    const nextChunk = readUint32(view, off);

    const f = files[fileIndex];
    if (f) {
      f.uploaded = nextChunk;
      sendNextChunk();
    }
  }

  function handleError(view) {
    let off = 1;
    const code = readUint16(view, off); off += 2;
    const msgLen = readUint16(view, off); off += 2;
    const message = new TextDecoder().decode(new Uint8Array(view.buffer, off, msgLen));
    toast(`Transfer error (${code}): ${message}`, true);
  }

  function bytesToHex(bytes) {
    return [...bytes].map(b => b.toString(16).padStart(2,'0')).join('');
  }

  function calculateSpeed(bytes) {
    const now = Date.now();
    const elapsed = (now - lastSpeedCalc.time) / 1000;
    if (elapsed >= 0.5) {
      const speed = (bytesSentTotal - lastSpeedCalc.bytes) / elapsed;
      lastSpeedCalc = { time: now, bytes: bytesSentTotal };
      return speed;
    }
    return (bytesSentTotal - lastSpeedCalc.bytes) / ((now - lastSpeedCalc.time) / 1000 || 1);
  }

  async function sendNextChunk() {
    if (!isTransferring || !dataChannel || dataChannel.readyState !== 'open') return;

    // Find next file with pending chunks
    const f = files.find(x => x.uploaded < x.chunks.length);
    if (!f) {
      isTransferring = false;
      transferDone.hidden = false; newTransferBtn.hidden = false;
      setHTML(transferStatus, dt('share.step3.done', 'All files transferred successfully.'));
      await clearTransferState(room?.id);
      return;
    }

    const fileIndex = files.indexOf(f);
    const chunk = f.chunks[f.uploaded];

    // Send file-start if first chunk
    if (f.uploaded === 0) {
      dataChannel.send(encodeFileStart(fileIndex, f));
    }

    // Send chunk
    dataChannel.send(encodeChunk(fileIndex, chunk));

    // Wait for ack with timeout
    const key = `${fileIndex}:${chunk.index}`;
    await new Promise((resolve, reject) => {
      const timeout = setTimeout(() => {
        pendingAcks.delete(key);
        reject(new Error('Ack timeout'));
      }, 30000);
      pendingAcks.set(key, {resolve, reject, timeout});
    });

    // Update progress
    f.uploaded++;
    bytesSentTotal += chunk.size;
    const pct = Math.round(100 * f.uploaded / f.chunks.length);
    const speed = calculateSpeed(chunk.size);
    updateTransferRow(f, pct, speed);
    setHTML(transferStatus, `${dt('share.step3.sending', 'Sending')} ${esc(f.name)} (${pct}%)`);

    // Save state periodically
    if (f.uploaded % 10 === 0) await saveTransferState();

    // Small delay to not overwhelm the channel
    await sleep(10);
    sendNextChunk();
  }

  function downloadBlob(blob, name) {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url; a.download = name;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  }

  function addTransferRow(f) {
    const row = document.createElement('tr');
    row.id = `tr-${files.indexOf(f)}`;
    row.innerHTML = `<td>${esc(f.name)}</td><td>${bytes(f.size)}</td><td><div class="bar"><div style="width:0%"></div></div></td><td class="speed">—</td><td><button class="btn ghost sm" disabled>${dt('share.step3.cancel')}</button></td>`;
    transferBody.appendChild(row);
  }

  function updateTransferRow(f, progress, speed) {
    const row = $('#tr-' + files.indexOf(f));
    if (!row) return;
    row.querySelector('.bar > div').style.width = progress + '%';
    row.querySelector('.speed').textContent = speed ? bytes(speed) + '/s' : '—';
  }

  // Cleanup
  function resetAll() {
    if (room?._es) room._es.close();
    if (peerConn) { peerConn.close(); peerConn = null; }
    if (dataChannel) { dataChannel.close(); dataChannel = null; }
    if (nearbyPoll) clearInterval(nearbyPoll);
    pendingAcks.forEach(p => clearTimeout(p.timeout));
    pendingAcks.clear();
    files = []; room = null; isHost = false; isTransferring = false;
    receiverState = { currentFile: null, fileHandle: null, writer: null, expectedChunks: 0, receivedChunks: new Set() };
    renderFileList(); updateNext1();
    setHTML(nearbyList, ''); setHTML(qrBox, ''); qrBox.hidden = true;
    inviteCodeEl.textContent = ''; copyCodeBtn.hidden = true; refreshCodeBtn.hidden = true;
    fallbackLink.hidden = true; enableFallbackBtn.hidden = false;
    progressRing.hidden = true; progressText.hidden = true; transferTable.hidden = true; transferDone.hidden = true; newTransferBtn.hidden = true;
    showStep(1);
  }

  // Expose for debugging
  window.SharesDebug = { files, room, peerConn, dataChannel };

  // Initialize
  await initDB();
})();