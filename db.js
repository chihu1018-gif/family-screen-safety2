const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const DATA_FILE = path.join(__dirname, 'devices.json');

const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

function generatePairingCode() {
  const chunk = () =>
    Array.from({ length: 3 }, () => ALPHABET[crypto.randomInt(ALPHABET.length)]).join('');
  return `${chunk()}-${chunk()}-${chunk()}`;
}

function loadStore() {
  try {
    if (fs.existsSync(DATA_FILE)) {
      const raw = fs.readFileSync(DATA_FILE, 'utf8');
      return JSON.parse(raw);
    }
  } catch (err) {
    console.warn('Could not read devices.json, starting fresh:', err.message);
  }
  return { devices: {} };
}

function saveStore(store) {
  try {
    fs.writeFileSync(DATA_FILE, JSON.stringify(store, null, 2), 'utf8');
  } catch (err) {
    console.error('Could not save devices.json:', err.message);
  }
}

const store = loadStore();

function normalizeCode(code) {
  return String(code || '').trim().toUpperCase();
}

function uniqueCode() {
  const existing = new Set(Object.values(store.devices).map((d) => d.pairingCode));
  let code = generatePairingCode();
  while (existing.has(code)) {
    code = generatePairingCode();
  }
  return code;
}

function registerDevice(name = 'Family Device') {
  const deviceId = crypto.randomUUID();
  const ownerToken = crypto.randomBytes(24).toString('hex');
  const pairingCode = uniqueCode();
  const device = {
    deviceId,
    ownerToken,
    pairingCode,
    name: String(name || 'Family Device').slice(0, 64),
    createdAt: new Date().toISOString(),
    lastSeen: new Date().toISOString(),
  };
  store.devices[deviceId] = device;
  saveStore(store);
  return {
    deviceId: device.deviceId,
    ownerToken: device.ownerToken,
    pairingCode: device.pairingCode,
    name: device.name,
  };
}

function getDeviceById(deviceId) {
  return store.devices[deviceId] || null;
}

function verifyDeviceOwner(deviceId, ownerToken) {
  const device = store.devices[deviceId];
  if (!device || !ownerToken) return false;
  return device.ownerToken === ownerToken;
}

function getDeviceByCode(code) {
  const normalized = normalizeCode(code);
  if (!normalized) return null;
  return (
    Object.values(store.devices).find((d) => normalizeCode(d.pairingCode) === normalized) || null
  );
}

function regenerateCode(deviceId, ownerToken) {
  if (!verifyDeviceOwner(deviceId, ownerToken)) return null;
  const device = store.devices[deviceId];
  device.pairingCode = uniqueCode();
  device.lastSeen = new Date().toISOString();
  saveStore(store);
  return {
    deviceId: device.deviceId,
    pairingCode: device.pairingCode,
    name: device.name,
  };
}

function touchDevice(deviceId) {
  const device = store.devices[deviceId];
  if (!device) return;
  device.lastSeen = new Date().toISOString();
  saveStore(store);
}

module.exports = {
  registerDevice,
  getDeviceById,
  verifyDeviceOwner,
  getDeviceByCode,
  regenerateCode,
  touchDevice,
  normalizeCode,
};
