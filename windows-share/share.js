const sending = document.body.dataset.mode === 'send';
const endpoint = sending ? '/send' : location.pathname + '/signal';
const status = document.querySelector('#status');
const pause = (ms) => new Promise(resolve => setTimeout(resolve, ms));
let peer = null;
let capture = null;

async function signal(method = 'GET', payload) {
  const response = await fetch(endpoint, { method, cache: 'no-store',
    headers: payload ? { 'Content-Type': 'application/json' } : undefined,
    body: payload ? JSON.stringify(payload) : undefined,
    keepalive: method === 'DELETE' });
  if (!response.ok) throw new Error('Signaling request failed (' + response.status + ')');
  if (method === 'GET') return response.json();
}

function createPeer() {
  return new RTCPeerConnection({ iceServers: [] });
}

async function localDescription(connection, description, id) {
  await connection.setLocalDescription(description);
  await new Promise(resolve => {
    const done = () => {
      clearTimeout(timer);
      connection.removeEventListener('icegatheringstatechange', check);
      resolve();
    };
    const check = () => { if (connection.iceGatheringState === 'complete') done(); };
    const timer = setTimeout(done, 2500);
    connection.addEventListener('icegatheringstatechange', check);
    check();
  });
  return { ...connection.localDescription.toJSON(), id };
}

if (sending) {
  const start = document.querySelector('#start');
  const stop = document.querySelector('#stop');
  async function end(message) {
    const current = peer;
    peer = null;
    current?.close();
    capture?.getTracks().forEach(track => track.stop());
    capture = null;
    stop.disabled = true;
    try { await signal('DELETE'); } catch { /* The local sender may have closed. */ }
    status.textContent = message;
    start.disabled = false;
  }

  start.onclick = async () => {
    start.disabled = true;
    try {
      capture = await navigator.mediaDevices.getDisplayMedia({
        video: { width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 30, max: 30 } },
        audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false },
        systemAudio: 'include'
      });
      const connection = peer = createPeer();
      const id = crypto.randomUUID();
      capture.getVideoTracks()[0].onended = () => { if (peer === connection) end('Sharing stopped'); };
      stop.disabled = false;
      for (const track of capture.getTracks()) connection.addTrack(track, capture);
      const hasAudio = capture.getAudioTracks().length > 0;
      const audioHint = hasAudio ? '' : ' System audio was not selected.';
      const offer = await localDescription(connection, await connection.createOffer(), id);
      if (peer !== connection) return;
      await signal('POST', offer);
      if (peer !== connection) return;
      status.textContent = 'Waiting for the TV…' + audioHint;
      const deadline = Date.now() + 90000;
      while (peer === connection && Date.now() < deadline) {
        const reply = await signal();
        if (reply?.id === id) {
          await connection.setRemoteDescription(reply);
          connection.onconnectionstatechange = () => {
            if (peer !== connection) return;
            if (connection.connectionState === 'connected') status.textContent = 'Sharing to the TV.' + audioHint;
            if (connection.connectionState === 'failed') end('Could not reach the TV. Check that both devices are on the same network.');
          };
          return;
        }
        await pause(500);
      }
      if (peer === connection) await end('Timed out waiting for the TV.');
    } catch (error) {
      if (capture || peer) await end(error.message);
      else { status.textContent = error.message; start.disabled = false; }
    }
  };
  stop.onclick = () => end('Sharing stopped');
  window.addEventListener('pagehide', () => { if (peer) signal('DELETE').catch(() => {}); });
} else {
  const video = document.querySelector('video');
  let currentId = null;
  let active = true;
  window.addEventListener('pagehide', () => { active = false; peer?.close(); });
  async function receive() {
    while (active) {
      try {
        const offer = await signal();
        const id = offer?.id ?? null;
        if (id !== currentId) {
          peer?.close();
          peer = null;
          currentId = id;
          video.srcObject = null;
          document.body.classList.remove('receiving');
          status.hidden = false;
          status.textContent = offer ? 'Connecting to Windows…' : 'Waiting for Windows to share its screen…';
          if (offer) {
            const connection = peer = createPeer();
            connection.ontrack = event => {
              video.srcObject = event.streams[0];
              document.body.classList.add('receiving');
              video.play().then(() => { status.hidden = true; }).catch(() => {
                status.textContent = 'This TV could not start playback.';
              });
            };
            await connection.setRemoteDescription(offer);
            await signal('POST', await localDescription(connection, await connection.createAnswer(), id));
          }
        }
      } catch (error) {
        peer?.close();
        peer = null;
        currentId = null;
        status.hidden = false;
        status.textContent = 'Waiting for the Windows sender…';
      }
      await pause(700);
    }
  }
  receive();
}
