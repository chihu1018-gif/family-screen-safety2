const db = require('./db');

function setupSignaling(io) {
  // deviceId -> socket.id
  const onlineDevices = new Map();

  function emitDevicePresence(deviceId, online) {
    io.to(`watch:${deviceId}`).emit('device:status', {
      deviceId,
      online,
    });
  }

  io.on('connection', (socket) => {
    socket.data.role = null;
    socket.data.deviceId = null;

    // Device (share.html or Android APK) joins its room
    socket.on('device:join', (payload = {}) => {
      const { deviceId, ownerToken } = payload;
      if (!db.verifyDeviceOwner(deviceId, ownerToken)) {
        socket.emit('error:message', { message: 'Invalid device credentials' });
        return;
      }

      socket.data.role = 'device';
      socket.data.deviceId = deviceId;
      socket.join(`device:${deviceId}`);
      onlineDevices.set(deviceId, socket.id);
      db.touchDevice(deviceId);

      const device = db.getDeviceById(deviceId);
      socket.emit('device:ready', {
        deviceId: device.deviceId,
        pairingCode: device.pairingCode,
        name: device.name,
      });

      emitDevicePresence(deviceId, true);
    });

    // Viewer (watch.html) connects by pairing code
    socket.on('viewer:join', (payload = {}) => {
      const code = db.normalizeCode(payload.pairingCode);
      const device = db.getDeviceByCode(code);
      if (!device) {
        socket.emit('viewer:error', { message: 'Pairing code not found' });
        return;
      }

      if (socket.data.deviceId) {
        socket.leave(`watch:${socket.data.deviceId}`);
      }

      socket.data.role = 'viewer';
      socket.data.deviceId = device.deviceId;
      socket.join(`watch:${device.deviceId}`);

      const online = onlineDevices.has(device.deviceId);
      socket.emit('viewer:joined', {
        deviceId: device.deviceId,
        name: device.name,
        pairingCode: device.pairingCode,
        online,
      });
    });

    // Viewer requests screen / front / back stream
    socket.on('viewer:request', (payload = {}) => {
      const deviceId = payload.deviceId || socket.data.deviceId;
      const source = payload.source;
      if (!deviceId || !['screen', 'front', 'back'].includes(source)) return;
      io.to(`device:${deviceId}`).emit('viewer:request', {
        source,
        viewerId: socket.id,
      });
    });

    // Viewer requests stop
    socket.on('viewer:stop', (payload = {}) => {
      const deviceId = payload.deviceId || socket.data.deviceId;
      if (!deviceId) return;
      io.to(`device:${deviceId}`).emit('viewer:stop', {
        viewerId: socket.id,
      });
    });

    // Device notifies viewers that sharing stopped
    socket.on('device:stopped', () => {
      if (socket.data.role !== 'device' || !socket.data.deviceId) return;
      io.to(`watch:${socket.data.deviceId}`).emit('device:stopped', {
        deviceId: socket.data.deviceId,
      });
    });

    // WebRTC signaling relay
    socket.on('signal:offer', ({ targetId, deviceId, sdp }) => {
      if (targetId) {
        io.to(targetId).emit('signal:offer', { from: socket.id, sdp });
      } else if (deviceId) {
        io.to(`watch:${deviceId}`).emit('signal:offer', { from: socket.id, sdp });
      }
    });

    socket.on('signal:answer', ({ targetId, deviceId, sdp }) => {
      if (targetId) {
        io.to(targetId).emit('signal:answer', { from: socket.id, sdp });
      } else if (deviceId) {
        io.to(`device:${deviceId}`).emit('signal:answer', { from: socket.id, sdp });
      }
    });

    socket.on('signal:ice', ({ targetId, deviceId, candidate }) => {
      if (targetId) {
        io.to(targetId).emit('signal:ice', { from: socket.id, candidate });
      } else if (socket.data.role === 'device' && deviceId) {
        io.to(`watch:${deviceId}`).emit('signal:ice', { from: socket.id, candidate });
      } else if (socket.data.role === 'viewer' && deviceId) {
        io.to(`device:${deviceId}`).emit('signal:ice', { from: socket.id, candidate });
      }
    });

    socket.on('disconnect', () => {
      if (socket.data.role === 'device' && socket.data.deviceId) {
        const currentSocketId = onlineDevices.get(socket.data.deviceId);
        if (currentSocketId === socket.id) {
          onlineDevices.delete(socket.data.deviceId);
          emitDevicePresence(socket.data.deviceId, false);
        }
      }
    });
  });

  return { onlineDevices };
}

module.exports = { setupSignaling };
