require('dotenv').config();
const http = require('http');
const path = require('path');
const express = require('express');
const cors = require('cors');
const { Server } = require('socket.io');
const db = require('./db');
const { setupSignaling } = require('./signaling');

const app = express();
const server = http.createServer(app);
const io = new Server(server, {
  cors: {
    origin: '*',
    methods: ['GET', 'POST'],
  },
});

const { onlineDevices } = setupSignaling(io);

app.use(cors());
app.use(express.json());

// Static frontend
const frontendDir = path.join(__dirname, '..', 'frontend');
app.use(express.static(frontendDir));

app.get('/', (_req, res) => {
  res.redirect('/watch.html');
});

app.get('/share', (_req, res) => {
  res.sendFile(path.join(frontendDir, 'share.html'));
});

app.get('/watch', (_req, res) => {
  res.sendFile(path.join(frontendDir, 'watch.html'));
});

// REST API
app.get('/api/health', (_req, res) => {
  res.json({ ok: true, time: new Date().toISOString() });
});

app.post('/api/device/register', (req, res) => {
  const { name } = req.body || {};
  const device = db.registerDevice(name || 'Web Device');
  res.status(201).json(device);
});

app.post('/api/device/regen', (req, res) => {
  const { deviceId, ownerToken } = req.body || {};
  const updated = db.regenerateCode(deviceId, ownerToken);
  if (!updated) {
    return res.status(401).json({ error: 'Unauthorized device' });
  }
  return res.json(updated);
});

app.get('/api/device/:code', (req, res) => {
  const device = db.getDeviceByCode(req.params.code);
  if (!device) {
    return res.status(404).json({ error: 'Device not found' });
  }
  return res.json({
    deviceId: device.deviceId,
    name: device.name,
    pairingCode: device.pairingCode,
    online: onlineDevices.has(device.deviceId),
  });
});

const PORT = Number(process.env.PORT) || 3000;
server.listen(PORT, () => {
  console.log(`Family Screen Safety listening on http://localhost:${PORT}`);
  console.log(`- Share page: http://localhost:${PORT}/share`);
  console.log(`- Watch page: http://localhost:${PORT}/watch`);
});
