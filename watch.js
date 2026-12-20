(function () {
  const pairingInput = document.getElementById('pairingInput');
  const btnConnect = document.getElementById('btnConnect');
  const connStatusEl = document.getElementById('connStatus');
  const savedListEl = document.getElementById('savedList');
  const viewerCard = document.getElementById('viewerCard');
  const deviceNameEl = document.getElementById('deviceName');
  const onlineStatusEl = document.getElementById('onlineStatus');
  const remoteVideo = document.getElementById('remoteVideo');
  const videoPlaceholder = document.getElementById('videoPlaceholder');
  const btnViewScreen = document.getElementById('btnViewScreen');
  const btnViewFront = document.getElementById('btnViewFront');
  const btnViewBack = document.getElementById('btnViewBack');
  const btnStopView = document.getElementById('btnStopView');
  const btnDisconnect = document.getElementById('btnDisconnect');

  let currentDevice = null;

  const socket = io();
  const rtc = new WebRTCClient(socket, {
    onTrack: (stream) => {
      remoteVideo.srcObject = stream;
      videoPlaceholder.style.display = 'none';
      btnStopView.disabled = false;
    },
    onStateChange: (state) => {
      if (state === 'disconnected' || state === 'failed' || state === 'closed') {
        videoPlaceholder.style.display = 'block';
        videoPlaceholder.textContent = 'Stream ended';
        btnStopView.disabled = true;
      }
    },
  });

  function loadSaved() {
    try {
      return JSON.parse(localStorage.getItem('fss_saved_devices') || '[]');
    } catch (_) {
      return [];
    }
  }

  function saveDevice(device) {
    const list = loadSaved().filter((d) => d.pairingCode !== device.pairingCode);
    list.unshift({ name: device.name, pairingCode: device.pairingCode });
    try {
      localStorage.setItem('fss_saved_devices', JSON.stringify(list.slice(0, 10)));
    } catch (_) {}
    renderSaved();
  }

  function renderSaved() {
    const list = loadSaved();
    if (!list.length) {
      savedListEl.innerHTML = 'No saved devices';
      return;
    }
    savedListEl.innerHTML = '';
    list.forEach((d) => {
      const row = document.createElement('div');
      row.className = 'pairing-item';
      row.innerHTML = `<div class="pairing-meta"><strong>${d.name}</strong><span>${d.pairingCode}</span></div>`;
      const btn = document.createElement('button');
      btn.className = 'primary';
      btn.textContent = 'Connect';
      btn.addEventListener('click', () => {
        pairingInput.value = d.pairingCode;
        connectToCode(d.pairingCode);
      });
      row.appendChild(btn);
      savedListEl.appendChild(row);
    });
  }

  function setConnStatus(online, text) {
    connStatusEl.innerHTML = `<span class="status ${online ? 'online' : 'offline'}">${text}</span>`;
  }

  function setDeviceOnline(online) {
    onlineStatusEl.className = `status ${online ? 'online' : 'offline'}`;
    onlineStatusEl.textContent = online ? 'Online' : 'Offline';
  }

  function connectToCode(raw) {
    const code = String(raw || '').trim().toUpperCase();
    if (!code) return;
    setConnStatus(false, `Connecting to ${code}...`);
    socket.emit('viewer:join', { pairingCode: code });
  }

  function requestSource(source) {
    if (!currentDevice) return;
    videoPlaceholder.style.display = 'block';
    videoPlaceholder.textContent = `Requesting ${source}...`;
    socket.emit('viewer:request', { deviceId: currentDevice.deviceId, source });
  }

  function stopViewing() {
    if (currentDevice) {
      socket.emit('viewer:stop', { deviceId: currentDevice.deviceId });
    }
    rtc.close();
    remoteVideo.srcObject = null;
    videoPlaceholder.style.display = 'block';
    videoPlaceholder.textContent = 'Select a source below';
    btnStopView.disabled = true;
  }

  socket.on('viewer:joined', (data) => {
    currentDevice = data;
    viewerCard.style.display = 'block';
    deviceNameEl.textContent = data.name;
    setDeviceOnline(data.online);
    setConnStatus(true, `Connected to ${data.pairingCode}`);
    saveDevice(data);
  });

  socket.on('viewer:error', (err) => {
    setConnStatus(false, err.message || 'Unable to connect');
  });

  socket.on('device:status', ({ deviceId, online }) => {
    if (currentDevice && currentDevice.deviceId === deviceId) {
      setDeviceOnline(online);
    }
  });

  socket.on('device:stopped', () => {
    rtc.close();
    remoteVideo.srcObject = null;
    videoPlaceholder.style.display = 'block';
    videoPlaceholder.textContent = 'Device stopped sharing';
    btnStopView.disabled = true;
  });

  socket.on('signal:offer', ({ from, sdp }) => {
    if (!currentDevice) return;
    rtc.handleOffer(sdp, from, currentDevice.deviceId);
  });

  socket.on('signal:ice', ({ candidate }) => {
    rtc.handleIce(candidate);
  });

  btnConnect.addEventListener('click', () => connectToCode(pairingInput.value));
  pairingInput.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') connectToCode(pairingInput.value);
  });
  btnViewScreen.addEventListener('click', () => requestSource('screen'));
  btnViewFront.addEventListener('click', () => requestSource('front'));
  btnViewBack.addEventListener('click', () => requestSource('back'));
  btnStopView.addEventListener('click', stopViewing);
  btnDisconnect.addEventListener('click', () => {
    stopViewing();
    currentDevice = null;
    viewerCard.style.display = 'none';
    setConnStatus(false, 'Not connected');
  });

  renderSaved();
})();
