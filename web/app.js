import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  onAuthStateChanged,
  signInWithPopup,
  signInWithRedirect,
  signOut
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import {
  arrayRemove,
  arrayUnion,
  collection,
  deleteDoc,
  doc,
  getDoc,
  initializeFirestore,
  onSnapshot,
  query,
  runTransaction,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
  writeBatch
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";

const DB_ID = "ai-studio-android-escondit-0a02e415-0272-442a-8dd2-6ac4df27249b";
const DEFAULT_FIREBASE_CONFIG = {
  apiKey: "AIzaSyBZBQckHEDOuPECRXot9-PXPVi4VJhzE-0",
  authDomain: "gen-lang-client-0245716167.firebaseapp.com",
  projectId: "gen-lang-client-0245716167",
  storageBucket: "gen-lang-client-0245716167.firebasestorage.app",
  messagingSenderId: "439185238758"
};
const FIREBASE_CONFIG = window.HIDELOCATE_FIREBASE_CONFIG || DEFAULT_FIREBASE_CONFIG;

const app = initializeApp(FIREBASE_CONFIG);
const auth = getAuth(app);
const db = initializeFirestore(app, {}, DB_ID);

const SHOP_ITEMS = [
  { id: "FLASH_SHRINK", title: "Cierre Relámpago", desc: "Adelanta el cierre un 20% ahora mismo.", cost: 2, roleFilter: null, requiresShrink: true },
  { id: "SHADOW_ZONE", title: "Zona de Sombra", desc: "Crea un Círculo de Sigilo protector durante 35 s.", cost: 2, roleFilter: "HIDER", requiresShrink: false },
  { id: "RADAR_BLACKOUT", title: "Apagón de Radar", desc: "Bloquea el radar enemigo durante 45 s.", cost: 3, roleFilter: "HIDER", requiresShrink: false },
  { id: "RECHARGE_POWERUP", title: "Recargar power-up", desc: "+1 uso adicional de tu power-up principal.", cost: 2, roleFilter: null, requiresShrink: false }
];

const state = {
  theme: localStorage.getItem("hl_theme") || "system",
  user: null,
  playerName: localStorage.getItem("hl_name") || "",
  myFix: null,
  gpsWatchId: null,
  roomCode: null,
  isHost: false,
  room: null,
  players: [],
  positions: new Map(),
  decoys: [],
  coins: [],
  messages: [],
  msgBuckets: { general: [], team: [] },
  activeLocalPlayerId: null,
  joinExtraQueue: [],
  createRole: "HIDER",
  createShrinkDir: "RANDOM",
  createCenter: null,
  createMap: null,
  createCircle: null,
  joinRole: "HIDER",
  joinExtraRole: "HIDER",
  lobbyCompRole: "HIDER",
  chatChannel: "GENERAL",
  unreadCount: 0,
  chatOpen: false,
  bottomExpanded: true,
  voiceEnabled: localStorage.getItem("hl_voice") !== "0",
  lastAlarmId: 0,
  lastFlashId: 0,
  lastShopId: 0,
  lastCompassReplyId: 0,
  posSubKey: "",
  posUnsubs: [],
  msgSubKey: "",
  msgUnsubs: [],
  decoySubKey: "",
  decoyUnsubs: [],
  unsubs: [],
  hostTickTimer: null,
  map: null,
  mapCenteredOnce: false,
  mapLayers: [],
  tileLayer: null,
  toastTimer: null,
  lastGpsPushMs: 0,
  lastPlayerMetaKey: "",
  mediaRecorder: null,
  recChunks: [],
  recStartMs: 0
};

const $ = (id) => document.getElementById(id);

function showScreen(id) {
  ["screenAuth", "screenHome", "screenCreate", "screenJoin", "screenLobby", "screenGame"].forEach((s) => {
    $(s).classList.toggle("hidden", s !== id);
  });
  if (id === "screenGame") {
    requestAnimationFrame(() => initOrResizeMap());
  } else if (id === "screenCreate") {
    requestAnimationFrame(() => initOrUpdateCreateMap());
  }
}

function toast(msg, ms = 3200) {
  const el = $("toast");
  el.textContent = msg;
  el.classList.remove("hidden");
  clearTimeout(state.toastTimer);
  state.toastTimer = setTimeout(() => el.classList.add("hidden"), ms);
}

function speak(text) {
  if (!state.voiceEnabled || !("speechSynthesis" in window)) return;
  try {
    const u = new SpeechSynthesisUtterance(text);
    u.lang = "es-ES";
    u.rate = 1.05;
    window.speechSynthesis.cancel();
    window.speechSynthesis.speak(u);
  } catch (_) {}
}

function playSiren() {
  try {
    const AC = window.AudioContext || window.webkitAudioContext;
    const ctx = new AC();
    for (let i = 0; i < 4; i++) {
      const o = ctx.createOscillator();
      const g = ctx.createGain();
      o.type = "sawtooth";
      o.frequency.value = i % 2 === 0 ? 880 : 620;
      g.gain.value = 0.25;
      o.connect(g);
      g.connect(ctx.destination);
      o.start(ctx.currentTime + i * 0.42);
      o.stop(ctx.currentTime + i * 0.42 + 0.34);
    }
  } catch (_) {}
  if (navigator.vibrate) navigator.vibrate([300, 120, 300, 120, 450]);
}

function applyTheme(mode) {
  state.theme = mode;
  localStorage.setItem("hl_theme", mode);
  const sysDark = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
  const resolved = mode === "system" ? (sysDark ? "dark" : "light") : mode;
  document.documentElement.setAttribute("data-theme", resolved);
  document.querySelectorAll("[data-theme-set]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.themeSet === mode);
  });
  const icon = resolved === "dark" ? "☀" : "☾";
  ["authThemeBtn", "homeThemeBtn", "lobbyThemeBtn", "gameThemeBtn"].forEach((id) => {
    const el = $(id);
    if (el) el.textContent = icon;
  });
}

function cycleTheme() {
  const next = state.theme === "dark" ? "light" : state.theme === "light" ? "dark" : "light";
  applyTheme(next);
}

function fmtClock(sec) {
  const s = Math.max(0, Math.floor(sec || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  return h > 0
    ? `${h}:${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`
    : `${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
}

function fmtDist(m) {
  if (m >= 1000) return `${(m / 1000).toFixed(2)} km`;
  return `${Math.round(m)} m`;
}

function distMeters(a, b) {
  const R = 6371000;
  const dLat = (b.lat - a.lat) * Math.PI / 180;
  const dLng = (b.lng - a.lng) * Math.PI / 180;
  const h = Math.sin(dLat / 2) ** 2 +
    Math.cos(a.lat * Math.PI / 180) * Math.cos(b.lat * Math.PI / 180) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0, 1 - h)));
}

function effectiveShrinkProgress(room) {
  if (!room || !room.area?.shrinkEnabled) return 0;
  const raw = Math.min(1, Math.max(0, (room.shrinkProgress || 0) + (room.flashShrinkBonusProgress || 0)));
  if (room.area.shrinkMode === "STEPPED") {
    const steps = Math.max(1, Math.round((room.area.shrinkDurationSeconds || 1800) / 300));
    return Math.min(1, Math.floor(raw * steps) / steps);
  }
  return raw;
}

function bearingDeg(from, to) {
  const dLng = (to.lng - from.lng) * Math.PI / 180;
  const lat1 = from.lat * Math.PI / 180;
  const lat2 = to.lat * Math.PI / 180;
  const y = Math.sin(dLng) * Math.cos(lat2);
  const x = Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLng);
  return ((Math.atan2(y, x) * 180 / Math.PI) + 360) % 360;
}

function polyCentroid(poly) {
  if (!poly || poly.length === 0) return { lat: 40.4168, lng: -3.7038 };
  let lat = 0, lng = 0;
  poly.forEach((p) => { lat += p.lat; lng += p.lng; });
  return { lat: lat / poly.length, lng: lng / poly.length };
}

function currentPolygon(area, prog) {
  const poly = Array.isArray(area?.polygon) ? area.polygon : [];
  if (poly.length < 3 || !area?.shrinkEnabled || prog <= 0) return poly;
  const scale = 1 - (1 - (area.customFinalScale ?? 0.3)) * prog;
  const target = (area.shrinkTargetLat != null && area.shrinkTargetLng != null)
    ? { lat: area.shrinkTargetLat, lng: area.shrinkTargetLng }
    : polyCentroid(poly);
  return poly.map((p) => ({
    lat: target.lat + (p.lat - target.lat) * scale,
    lng: target.lng + (p.lng - target.lng) * scale
  }));
}

function finalPolygon(area) {
  const poly = Array.isArray(area?.polygon) ? area.polygon : [];
  if (poly.length < 3) return poly;
  const scale = area.customFinalScale ?? 0.3;
  const target = (area.shrinkTargetLat != null && area.shrinkTargetLng != null)
    ? { lat: area.shrinkTargetLat, lng: area.shrinkTargetLng }
    : polyCentroid(poly);
  return poly.map((p) => ({
    lat: target.lat + (p.lat - target.lat) * scale,
    lng: target.lng + (p.lng - target.lng) * scale
  }));
}

function isPointInPolygon(pt, poly) {
  if (!poly || poly.length < 3) return true;
  let inside = false;
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const xi = poly[i].lng, yi = poly[i].lat;
    const xj = poly[j].lng, yj = poly[j].lat;
    const intersect = ((yi > pt.lat) !== (yj > pt.lat)) &&
      (pt.lng < ((xj - xi) * (pt.lat - yi)) / ((yj - yi) || 1e-12) + xi);
    if (intersect) inside = !inside;
  }
  return inside;
}

function invertedAnchor(area) {
  if (area?.type === "CUSTOM" && Array.isArray(area.polygon) && area.polygon.length >= 3) {
    if (area.shrinkTargetLat != null && area.shrinkTargetLng != null) {
      return { lat: area.shrinkTargetLat, lng: area.shrinkTargetLng };
    }
    return polyCentroid(area.polygon);
  }
  return { lat: area?.centerLat ?? 40.4168, lng: area?.centerLng ?? -3.7038 };
}

function currentOuterRadius(room) {
  const area = room.area || {};
  const r0 = area.initialRadiusMeters || 350;
  const rf = Math.min(r0, area.finalRadiusMeters || 60);
  if (!area.shrinkEnabled || room.invertedShrinkActive) return r0;
  return r0 + (rf - r0) * effectiveShrinkProgress(room);
}

function currentInnerForbiddenRadius(room) {
  if (!room.invertedShrinkActive || !room.area?.shrinkEnabled) return 0;
  const area = room.area;
  let maxInner = (area.initialRadiusMeters || 350) * 0.68;
  if (area.type === "CUSTOM" && Array.isArray(area.polygon) && area.polygon.length >= 3) {
    const anchor = invertedAnchor(area);
    const avg = area.polygon.reduce((acc, p) => acc + distMeters(anchor, p), 0) / area.polygon.length;
    maxInner = Math.max(20, avg * 0.68);
  }
  const p = effectiveShrinkProgress(room);
  return Math.max(0, maxInner * p);
}

function isInsideZone(point, room) {
  if (!point || !room?.area) return true;
  const area = room.area;
  const center = { lat: area.centerLat, lng: area.centerLng };
  if (area.type === "CITY") return true;
  if (area.type === "CIRCLE") {
    const d = distMeters(point, center);
    if (d > currentOuterRadius(room)) return false;
    if (room.invertedShrinkActive && d < currentInnerForbiddenRadius(room)) return false;
    return true;
  }
  if (area.type === "CUSTOM") {
    const poly = room.invertedShrinkActive
      ? (area.polygon || [])
      : currentPolygon(area, effectiveShrinkProgress(room));
    if (!isPointInPolygon(point, poly)) return false;
    if (room.invertedShrinkActive) {
      const d = distMeters(point, invertedAnchor(area));
      if (d < currentInnerForbiddenRadius(room)) return false;
    }
    return true;
  }
  return true;
}

function isInsideStealthZone(point, room) {
  if (!point || !room || !room.stealthZoneActive || !room.stealthZonePresent) return false;
  const d = distMeters(point, { lat: room.stealthZoneLat, lng: room.stealthZoneLng });
  return d <= (room.stealthZoneRadiusMeters || 35);
}

function myLocalPlayers() {
  const uid = state.user?.uid;
  if (!uid) return [];
  return state.players.filter((p) => p.userId === uid || p.userId.startsWith(`${uid}_c`));
}

function activePlayer() {
  const locals = myLocalPlayers();
  return locals.find((p) => p.userId === state.activeLocalPlayerId) || locals[0] || null;
}

function isOwnCompanion(playerUid) {
  const uid = state.user?.uid;
  return Boolean(uid && playerUid.startsWith(`${uid}_c`));
}

function generateRoomCode() {
  return String(Math.floor(10000 + Math.random() * 90000));
}

function clearSessionListeners() {
  state.unsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.unsubs = [];
  state.posUnsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.posUnsubs = [];
  state.posSubKey = "";
  state.msgUnsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.msgUnsubs = [];
  state.msgSubKey = "";
  state.decoyUnsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.decoyUnsubs = [];
  state.decoySubKey = "";
  if (state.hostTickTimer) {
    clearInterval(state.hostTickTimer);
    state.hostTickTimer = null;
  }
}

function startGpsWatch() {
  if (!navigator.geolocation) {
    $("homeGpsStatus").textContent = "GPS: no disponible en este navegador";
    return;
  }
  if (state.gpsWatchId != null) return;
  $("homeGpsStatus").textContent = "GPS: obteniendo señal...";
  state.gpsWatchId = navigator.geolocation.watchPosition(
    (pos) => {
      state.myFix = {
        lat: pos.coords.latitude,
        lng: pos.coords.longitude,
        accuracyMeters: Math.max(1, pos.coords.accuracy || 10)
      };
      $("homeGpsStatus").textContent = `GPS activo (±${Math.round(state.myFix.accuracyMeters)} m)`;
      maybePushLocations(false);
      if (state.roomCode && state.room) renderGame();
    },
    () => {
      $("homeGpsStatus").textContent = "GPS: activa permiso de ubicación";
    },
    { enableHighAccuracy: true, maximumAge: 2500, timeout: 10000 }
  );
}

async function maybePushLocations(force = false) {
  if (!state.roomCode || !state.user || !state.myFix) return;
  const now = Date.now();
  if (!force && now - state.lastGpsPushMs < 3800) return;
  state.lastGpsPushMs = now;
  const locals = myLocalPlayers();
  const r = state.room;
  const inStealth = r ? isInsideStealthZone(state.myFix, r) : false;
  const outOfZone = r && r.phase !== "LOBBY" && r.phase !== "FINISHED" ? !isInsideZone(state.myFix, r) : false;
  for (const p of locals) {
    try {
      await setDoc(doc(db, "rooms", state.roomCode, "positions", p.userId), {
        userId: p.userId,
        role: p.role,
        found: Boolean(p.found),
        inStealthZone: Boolean(inStealth && p.role === "HIDER"),
        lat: state.myFix.lat,
        lng: state.myFix.lng,
        accuracyMeters: Math.min(5000, state.myFix.accuracyMeters),
        updatedAt: serverTimestamp()
      });
      const targetStealth = Boolean(inStealth && p.role === "HIDER");
      if (r && r.phase !== "LOBBY" && (Boolean(p.inStealthZone) !== targetStealth || Boolean(p.outOfZone) !== outOfZone)) {
        await updateDoc(doc(db, "rooms", state.roomCode, "players", p.userId), {
          inStealthZone: targetStealth,
          outOfZone,
          updatedAt: serverTimestamp()
        });
      }
    } catch (_) {}
  }
}

async function maybeReplyToCompass(room) {
  if (!room || !state.roomCode || !state.user || !state.myFix) return;
  const reqId = room.lastCompassId || 0;
  if (reqId <= 0 || reqId <= state.lastCompassReplyId || room.phase !== "SEEKING") return;
  if ((room.lastCompassExpiresAtMs || 0) < Date.now()) return;
  const primary = state.players.find((p) => p.userId === state.user.uid);
  if (!primary || primary.role !== "HIDER" || primary.found) return;
  state.lastCompassReplyId = reqId;
  const origin = { lat: room.lastCompassLat, lng: room.lastCompassLng };
  const bearing = bearingDeg(origin, state.myFix);
  const dist = distMeters(origin, state.myFix);
  try {
    await setDoc(doc(db, "rooms", state.roomCode, "compassReplies", `${reqId}_${state.user.uid}`), {
      requestId: reqId,
      hiderUid: state.user.uid,
      bearingDeg: Math.min(360, Math.max(0, bearing)),
      distanceMeters: Math.min(200000, Math.max(0, dist)),
      createdAt: serverTimestamp()
    });
  } catch (_) {}
}

function buildPlayerDoc(playerUid, name, role, isHost, rules) {
  return {
    userId: playerUid,
    name: (name || "Jugador").trim().slice(0, 32),
    role,
    host: Boolean(isHost),
    found: false,
    outOfZone: false,
    powerUpUsesLeft: rules.soundPowerUpEnabled ? Math.min(15, Math.max(0, rules.soundPowerUpUsesPerHunter ?? 2)) : 0,
    compassUsesLeft: rules.compassPowerUpEnabled ? Math.min(15, Math.max(0, rules.compassPowerUpUsesPerHunter ?? 2)) : 0,
    multiCloneUsesLeft: rules.multiCloneEnabled ? Math.min(5, Math.max(0, rules.multiCloneUsesPerHider ?? 1)) : 0,
    multiCloneArmed: false,
    inStealthZone: false,
    coins: 0,
    separatedFromHunters: false,
    maxHunterDistanceMeters: 0,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  };
}

async function createRoomFromWeb() {
  if (!state.user) return toast("Inicia sesión con Google primero");
  const code = generateRoomCode();
  const center = state.createCenter || (state.myFix ? { lat: state.myFix.lat, lng: state.myFix.lng } : { lat: 40.4168, lng: -3.7038 });
  const initRadius = Number($("rngInitRadius").value);
  const hideMin = Number($("rngHideMin").value);
  const totalMin = Number($("rngTotalMin").value);
  const revealIntMin = Number($("rngRevealInt").value);
  const revealDur = Number($("rngRevealDur").value);
  const shrinkEnabled = $("chkShrink").checked;

  const area = {
    type: "CIRCLE",
    label: $("createAreaLabel").value.trim().slice(0, 36),
    centerLat: center.lat,
    centerLng: center.lng,
    initialRadiusMeters: initRadius,
    finalRadiusMeters: Math.max(30, Math.round(initRadius * 0.2)),
    polygon: [],
    shrinkEnabled,
    shrinkMode: "CONTINUOUS",
    shrinkDirection: state.createShrinkDir,
    customFinalScale: 0.30,
    shrinkDurationSeconds: Math.max(300, totalMin * 60),
    meetingZoneEnabled: false,
    meetingRadiusMeters: 30,
    meetingLabel: "Zona de reunión"
  };
  const rules = {
    hideDurationSeconds: hideMin * 60,
    matchDurationSeconds: totalMin * 60,
    revealIntervalSeconds: revealIntMin * 60,
    revealDurationSeconds: revealDur,
    soundPowerUpEnabled: $("chkAlarm").checked,
    soundPowerUpUsesPerHunter: $("chkAlarm").checked ? 2 : 0,
    soundPowerUpUnlockAfterSeconds: 0,
    minPlayersPerTeam: 0,
    hunterSeparationEnabled: false,
    maxHunterSeparationMeters: 120,
    briefingEnabled: false,
    compassPowerUpEnabled: $("chkCompass").checked,
    compassPowerUpUsesPerHunter: $("chkCompass").checked ? 2 : 0,
    compassDurationSeconds: 20,
    multiCloneEnabled: $("chkMultiClone").checked,
    multiCloneUsesPerHider: $("chkMultiClone").checked ? 1 : 0,
    multiCloneUnlockAfterSeconds: 0,
    coinsShopEnabled: $("chkCoins").checked
  };

  try {
    const roomRef = doc(db, "rooms", code);
    const ex = await getDoc(roomRef);
    if (ex.exists()) return createRoomFromWeb();
    await setDoc(roomRef, {
      hostUid: state.user.uid,
      memberUids: [state.user.uid],
      phase: "LOBBY",
      area,
      rules,
      phaseStartMs: 0,
      pausedAtElapsedMs: 0,
      phaseRemainingSeconds: hideMin * 60,
      seekingElapsedSeconds: 0,
      revealActive: false,
      revealRemainingSeconds: 0,
      nextRevealInSeconds: hideMin * 60,
      shrinkProgress: 0,
      paused: false,
      winner: "NONE",
      lastAlarmId: 0,
      lastAlarmBy: "",
      lastAlarmAtMs: 0,
      lastCompassId: 0,
      lastCompassBy: "",
      lastCompassUid: "",
      lastCompassLat: 0,
      lastCompassLng: 0,
      lastCompassExpiresAtMs: 0,
      stealthZonePresent: false,
      stealthZoneLat: 0,
      stealthZoneLng: 0,
      stealthZoneRadiusMeters: 35,
      stealthZoneRevealCycle: -1,
      stealthZoneActive: false,
      lastMultiCloneId: 0,
      lastMultiCloneAtMs: 0,
      invertedShrinkActive: false,
      flashShrinkEnabled: false,
      flashShrinkTriggerAtSec: -1,
      flashShrinkBonusProgress: 0,
      lastFlashShrinkId: 0,
      lastFlashShrinkBy: "",
      radarBlackoutUntilMs: 0,
      shadowZoneUntilMs: 0,
      lastShopEventId: 0,
      lastShopEventBy: "",
      lastShopEventLabel: "",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    await setDoc(
      doc(db, "rooms", code, "players", state.user.uid),
      buildPlayerDoc(state.user.uid, state.playerName || "Admin", state.createRole, true, rules)
    );
    enterRoom(code, true);
    toast(`Sala ${code} creada`);
  } catch (err) {
    toast(err?.message || "No se pudo crear la sala");
  }
}

async function joinRoomFromWeb() {
  const code = $("joinCodeInput").value.replace(/\D/g, "").slice(0, 5);
  $("joinError").textContent = "";
  if (code.length !== 5) {
    $("joinError").textContent = "Introduce un código numérico de 5 dígitos.";
    return;
  }
  if (!state.user) return toast("Inicia sesión con Google primero");
  $("joinSubmitBtn").disabled = true;
  try {
    const roomRef = doc(db, "rooms", code);
    const snap = await getDoc(roomRef);
    if (!snap.exists()) {
      $("joinError").textContent = `No existe la sala ${code}.`;
      return;
    }
    const room = snap.data();
    const uid = state.user.uid;
    const isAlreadyMember = Array.isArray(room.memberUids) && room.memberUids.includes(uid);
    if (room.phase !== "LOBBY" && !isAlreadyMember) {
      $("joinError").textContent = "La partida ya ha empezado. Solo se permite reconexión.";
      return;
    }
    if (!isAlreadyMember) {
      await updateDoc(roomRef, {
        memberUids: arrayUnion(uid),
        updatedAt: serverTimestamp()
      });
    }
    const pRef = doc(db, "rooms", code, "players", uid);
    const pSnap = await getDoc(pRef);
    if (!pSnap.exists()) {
      await setDoc(pRef, buildPlayerDoc(uid, state.playerName || "Jugador", state.joinRole, room.hostUid === uid, room.rules || {}));
    } else if (room.phase === "LOBBY") {
      await updateDoc(pRef, {
        name: (state.playerName || "Jugador").slice(0, 32),
        role: state.joinRole,
        updatedAt: serverTimestamp()
      });
    }
    // Add any queued local companions
    if (room.phase === "LOBBY" && state.joinExtraQueue.length > 0) {
      for (const extra of state.joinExtraQueue.slice(0, 6)) {
        await addLocalCompanion(extra.name, extra.role, code, room.rules || {});
      }
      state.joinExtraQueue = [];
      renderJoinExtras();
    }
    enterRoom(code, room.hostUid === uid);
    toast(`Conectado a la sala ${code}`);
  } catch (err) {
    $("joinError").textContent = err?.message || "No se pudo unir a la sala.";
  } finally {
    $("joinSubmitBtn").disabled = false;
  }
}

async function addLocalCompanion(name, role, codeOverride = null, rulesOverride = null) {
  const code = codeOverride || state.roomCode;
  const uid = state.user?.uid;
  const rules = rulesOverride || state.room?.rules || {};
  if (!code || !uid) return;
  const clean = (name || "").trim().slice(0, 24);
  if (!clean) return;
  const existing = state.players.filter((p) => p.userId.startsWith(`${uid}_c`));
  if (existing.length >= 6) return toast("Máximo 6 jugadores extra en el mismo móvil.");
  const used = new Set(existing.map((p) => p.userId));
  let idx = 1;
  while (used.has(`${uid}_c${idx}`)) idx++;
  const compId = `${uid}_c${idx}`;
  try {
    await setDoc(doc(db, "rooms", code, "players", compId), buildPlayerDoc(compId, clean, role, false, rules));
    toast(`${clean} añadido a este móvil`);
  } catch (err) {
    toast(err?.message || "No se pudo añadir el jugador extra");
  }
}

function primaryPlayerRole() {
  const uid = state.user?.uid;
  return state.players.find((p) => p.userId === uid)?.role || "HIDER";
}

function resubscribePositions() {
  const code = state.roomCode;
  const uid = state.user?.uid;
  const r = state.room;
  if (!code || !uid || !r) return;
  const role = primaryPlayerRole();
  const fullVis = r.phase === "LOBBY" || r.phase === "FINISHED" || Boolean(r.revealActive);
  const stealthFilter = Boolean(r.stealthZoneActive && role === "HUNTER");
  const localIds = myLocalPlayers().map((p) => p.userId).sort().join(",");
  const key = `${code}|${role}|${fullVis}|${stealthFilter}|${localIds}`;
  if (key === state.posSubKey) return;
  state.posSubKey = key;
  state.posUnsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.posUnsubs = [];

  const col = collection(db, "rooms", code, "positions");
  if (fullVis && !stealthFilter) {
    state.posUnsubs.push(onSnapshot(col, (snap) => {
      const m = new Map();
      snap.docs.forEach((d) => m.set(d.id, d.data()));
      state.positions = m;
      if (state.room && state.room.phase !== "LOBBY") renderGame();
    }, () => {}));
    return;
  }

  const buckets = new Map();
  const rebuild = (bk, list) => {
    buckets.set(bk, list);
    const m = new Map();
    buckets.forEach((items) => items.forEach((it) => m.set(it.userId, it)));
    state.positions = m;
    if (state.room && state.room.phase !== "LOBBY") renderGame();
  };

  // Own + local companion position docs (always permitted by isOwnCompanion rule)
  const ownIds = new Set([uid, ...myLocalPlayers().map((p) => p.userId)]);
  ownIds.forEach((pid) => {
    state.posUnsubs.push(onSnapshot(doc(col, pid), (d) => {
      rebuild(`self_${pid}`, d.exists() ? [d.data()] : []);
    }, () => {}));
  });
  state.posUnsubs.push(onSnapshot(query(col, where("role", "==", "HUNTER")), (snap) => {
    rebuild("hunters", snap.docs.map((d) => d.data()));
  }, () => {}));
  state.posUnsubs.push(onSnapshot(query(col, where("found", "==", true)), (snap) => {
    rebuild("found", snap.docs.map((d) => d.data()));
  }, () => {}));

  if (role === "HIDER") {
    state.posUnsubs.push(onSnapshot(query(col, where("role", "==", "HIDER")), (snap) => {
      rebuild("hiders", snap.docs.map((d) => d.data()));
    }, () => {}));
  } else if (fullVis && stealthFilter) {
    state.posUnsubs.push(onSnapshot(query(col, where("inStealthZone", "==", false)), (snap) => {
      rebuild("revealed_non_stealth", snap.docs.map((d) => d.data()));
    }, () => {}));
  }
}

function resubscribeMessages() {
  const code = state.roomCode;
  const uid = state.user?.uid;
  if (!code || !uid) return;
  const role = primaryPlayerRole();
  const key = `${code}|${role}`;
  if (key === state.msgSubKey) return;
  state.msgSubKey = key;
  state.msgUnsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.msgUnsubs = [];
  state.msgBuckets = { general: [], team: [] };

  const col = collection(db, "rooms", code, "messages");
  const mergeAndEmit = () => {
    const map = new Map();
    [...state.msgBuckets.general, ...state.msgBuckets.team].forEach((m) => map.set(m.id, m));
    const sorted = Array.from(map.values()).sort((a, b) => {
      const ta = a.createdAt?.toMillis?.() ?? 0;
      const tb = b.createdAt?.toMillis?.() ?? 0;
      return ta - tb;
    }).slice(-150);
    if (!state.chatOpen && sorted.length > state.messages.length && state.messages.length > 0) {
      state.unreadCount += (sorted.length - state.messages.length);
    }
    state.messages = sorted;
    updateUnreadDots();
    if (state.chatOpen) renderChat();
  };

  state.msgUnsubs.push(onSnapshot(query(col, where("channel", "==", "GENERAL")), (snap) => {
    state.msgBuckets.general = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    mergeAndEmit();
  }, () => {}));

  state.msgUnsubs.push(onSnapshot(query(col, where("channel", "==", "TEAM"), where("team", "==", role)), (snap) => {
    state.msgBuckets.team = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    mergeAndEmit();
  }, () => {}));
}

function resubscribeDecoys() {
  const code = state.roomCode;
  const r = state.room;
  if (!code || !r) return;
  const role = primaryPlayerRole();
  const reveal = Boolean(r.revealActive);
  const key = `${code}|${role}|${reveal}`;
  if (key === state.decoySubKey) return;
  state.decoySubKey = key;
  state.decoyUnsubs.forEach((fn) => { try { fn(); } catch (_) {} });
  state.decoyUnsubs = [];

  const col = collection(db, "rooms", code, "decoyBursts");
  if (role === "HIDER") {
    state.decoyUnsubs.push(onSnapshot(col, (snap) => {
      state.decoys = snap.docs.map((d) => d.data());
      if (state.room && state.room.phase !== "LOBBY") renderGame();
    }, () => {}));
  } else {
    const buckets = new Map();
    const emit = () => {
      const m = new Map();
      buckets.forEach((arr) => arr.forEach((it) => m.set(it.ownerUid, it)));
      state.decoys = Array.from(m.values());
      if (state.room && state.room.phase !== "LOBBY") renderGame();
    };
    state.decoyUnsubs.push(onSnapshot(query(col, where("showNow", "==", true)), (snap) => {
      buckets.set("now", snap.docs.map((d) => d.data()));
      emit();
    }, () => {}));
    if (reveal) {
      state.decoyUnsubs.push(onSnapshot(query(col, where("armed", "==", true)), (snap) => {
        buckets.set("armed", snap.docs.map((d) => d.data()));
        emit();
      }, () => {}));
    }
  }
}

function enterRoom(code, isHost) {
  clearSessionListeners();
  state.roomCode = code;
  state.isHost = isHost;
  state.activeLocalPlayerId = state.user?.uid || null;
  state.players = [];
  state.positions = new Map();
  state.decoys = [];
  state.coins = [];
  state.messages = [];
  state.msgBuckets = { general: [], team: [] };
  state.unreadCount = 0;
  state.mapCenteredOnce = false;
  state.lastCompassReplyId = 0;

  const roomRef = doc(db, "rooms", code);
  state.unsubs.push(onSnapshot(roomRef, (snap) => {
    if (!snap.exists()) {
      toast("La sala fue cerrada.");
      leaveRoom(false);
      return;
    }
    const data = snap.data();
    state.room = data;
    state.isHost = data.hostUid === state.user?.uid;

    if (data.lastAlarmId && data.lastAlarmId > state.lastAlarmId && state.lastAlarmId > 0) {
      const me = activePlayer();
      if (me && me.role === "HIDER" && !me.found) {
        playSiren();
        speak(`${data.lastAlarmBy || "Un cazador"} ha activado la alarma sonora.`);
        toast(`¡Alarma sonora activada por ${data.lastAlarmBy || "cazador"}!`, 4500);
      }
    }
    state.lastAlarmId = data.lastAlarmId || 0;

    if (data.lastFlashShrinkId && data.lastFlashShrinkId > state.lastFlashId && state.lastFlashId > 0) {
      speak("¡Cierre relámpago activado! La zona se cierra de golpe.");
      toast("¡Cierre Relámpago activado!", 4000);
    }
    state.lastFlashId = data.lastFlashShrinkId || 0;

    if (data.lastShopEventId && data.lastShopEventId > state.lastShopId && state.lastShopId > 0 && data.lastShopEventLabel) {
      speak(`${data.lastShopEventBy || "Un jugador"} ha invocado ${data.lastShopEventLabel}.`);
      toast(`${data.lastShopEventBy || "Jugador"} invocó ${data.lastShopEventLabel}`, 4000);
    }
    state.lastShopId = data.lastShopEventId || 0;

    if (state.players.length > 0) {
      resubscribePositions();
      resubscribeDecoys();
      maybeReplyToCompass(data);
    }

    if (data.phase === "LOBBY") {
      showScreen("screenLobby");
      renderLobby();
    } else {
      showScreen("screenGame");
      renderGame();
    }
    if (state.isHost && !state.hostTickTimer) {
      state.hostTickTimer = setInterval(hostTick, 1000);
    }
  }));

  state.unsubs.push(onSnapshot(collection(db, "rooms", code, "players"), (snap) => {
    state.players = snap.docs.map((d) => d.data());
    resubscribePositions();
    resubscribeMessages();
    resubscribeDecoys();
    if (state.room) maybeReplyToCompass(state.room);
    if (state.room?.phase === "LOBBY") renderLobby();
    else renderGame();
  }));

  state.unsubs.push(onSnapshot(collection(db, "rooms", code, "coins"), (snap) => {
    state.coins = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    if (state.room && state.room.phase !== "LOBBY") renderGame();
  }, () => {}));

  startGpsWatch();
  maybePushLocations(true);
}

async function hostTick() {
  if (!state.isHost || !state.roomCode || !state.room) return;
  const r = state.room;
  if (r.paused || r.phase === "LOBBY" || r.phase === "FINISHED") return;
  const now = Date.now();
  const elapsedSec = Math.max(0, Math.floor((now - (r.phaseStartMs || now)) / 1000));
  const rules = r.rules || {};
  const roomRef = doc(db, "rooms", state.roomCode);

  if (r.phase === "HIDING") {
    const rem = Math.max(0, (rules.hideDurationSeconds || 300) - elapsedSec);
    if (rem <= 0) {
      const dir = r.area?.shrinkDirection || "RANDOM";
      const invert = Boolean(r.area?.shrinkEnabled && (dir === "INVERTED" || (dir === "RANDOM" && Math.random() < 0.2)));
      const flash = Boolean(r.area?.shrinkEnabled && Math.random() < 0.25);
      const totalSec = rules.matchDurationSeconds || 1800;
      const revInt = rules.revealIntervalSeconds || 300;
      const maxCycles = Math.max(1, Math.floor(totalSec / revInt));
      const stealthPresent = Math.random() < (1 / 3);
      const stealthAngle = Math.random() * Math.PI * 2;
      const r0 = r.area?.initialRadiusMeters || 350;
      const stealthDist = r0 * (invert ? 0.65 : 0.35);
      const sLat = (r.area?.centerLat || 40.4168) + (Math.cos(stealthAngle) * stealthDist) / 111320;
      const sLng = (r.area?.centerLng || -3.7038) + (Math.sin(stealthAngle) * stealthDist) / (111320 * Math.cos((r.area?.centerLat || 40.4168) * Math.PI / 180));
      await updateDoc(roomRef, {
        phase: "SEEKING",
        phaseStartMs: now,
        pausedAtElapsedMs: 0,
        phaseRemainingSeconds: totalSec,
        seekingElapsedSeconds: 0,
        revealActive: false,
        revealRemainingSeconds: 0,
        nextRevealInSeconds: revInt,
        shrinkProgress: 0,
        invertedShrinkActive: invert,
        flashShrinkEnabled: flash,
        flashShrinkTriggerAtSec: flash ? Math.floor(totalSec * (0.25 + Math.random() * 0.4)) : -1,
        flashShrinkBonusProgress: 0,
        stealthZonePresent: stealthPresent,
        stealthZoneLat: stealthPresent ? sLat : 0,
        stealthZoneLng: stealthPresent ? sLng : 0,
        stealthZoneRadiusMeters: 35,
        stealthZoneRevealCycle: stealthPresent ? (1 + Math.floor(Math.random() * maxCycles)) : -1,
        stealthZoneActive: false,
        shadowZoneUntilMs: 0,
        radarBlackoutUntilMs: 0,
        updatedAt: serverTimestamp()
      });
      speak(invert ? "¡Comienza la búsqueda con anillo invertido!" : "¡Comienza la búsqueda!");
      if (rules.coinsShopEnabled) spawnInitialCoins(r.area, invert);
    } else if (rem !== r.phaseRemainingSeconds) {
      await updateDoc(roomRef, { phaseRemainingSeconds: rem, updatedAt: serverTimestamp() });
    }
  } else if (r.phase === "SEEKING") {
    const total = rules.matchDurationSeconds || 1800;
    const rem = Math.max(0, total - elapsedSec);
    const hiders = state.players.filter((p) => p.role === "HIDER");
    if (rem <= 0 || (hiders.length > 0 && hiders.every((h) => h.found))) {
      await updateDoc(roomRef, {
        phase: "FINISHED",
        winner: hiders.length > 0 && hiders.every((h) => h.found) ? "HUNTERS" : "HIDERS",
        revealActive: true,
        phaseRemainingSeconds: 0,
        updatedAt: serverTimestamp()
      });
      speak(hiders.every((h) => h.found) ? "Ganan los cazadores." : "Ganan los escondidos.");
      return;
    }
    const interval = rules.revealIntervalSeconds || 300;
    const dur = rules.revealDurationSeconds || 30;
    const blackout = (r.radarBlackoutUntilMs || 0) > now;
    const cycle = elapsedSec >= interval ? Math.floor(elapsedSec / interval) : 0;
    const mod = elapsedSec % interval;
    const revealActive = !blackout && elapsedSec >= interval && mod < dur;
    const revealRem = revealActive ? Math.max(0, dur - mod) : 0;
    const nextIn = revealActive ? 0 : Math.max(0, interval - mod);
    const shrinkProg = r.area?.shrinkEnabled
      ? Math.min(1, elapsedSec / Math.max(60, r.area.shrinkDurationSeconds || total))
      : 0;
    const shadowActive = (r.shadowZoneUntilMs || 0) > now;
    const naturalStealth = Boolean(r.stealthZonePresent && revealActive && cycle === r.stealthZoneRevealCycle);
    const update = {
      phaseRemainingSeconds: rem,
      seekingElapsedSeconds: elapsedSec,
      revealActive,
      revealRemainingSeconds: revealRem,
      nextRevealInSeconds: nextIn,
      shrinkProgress: shrinkProg,
      stealthZoneActive: shadowActive || naturalStealth,
      updatedAt: serverTimestamp()
    };
    if (r.flashShrinkEnabled && r.flashShrinkTriggerAtSec > 0 && elapsedSec >= r.flashShrinkTriggerAtSec) {
      update.flashShrinkBonusProgress = Math.min(1, (r.flashShrinkBonusProgress || 0) + 0.2);
      update.flashShrinkTriggerAtSec = -1;
      update.lastFlashShrinkId = now;
      update.lastFlashShrinkBy = "Sistema";
    }
    await updateDoc(roomRef, update);
  }
}

async function spawnInitialCoins(area, inverted) {
  if (!area || !state.roomCode) return;
  const r0 = area.initialRadiusMeters || 350;
  const count = 4;
  const batch = writeBatch(db);
  for (let i = 0; i < count; i++) {
    const angle = Math.random() * Math.PI * 2;
    const minFrac = inverted ? 0.62 : 0.2;
    const frac = minFrac + Math.random() * (0.85 - minFrac);
    const d = r0 * frac;
    const lat = area.centerLat + (Math.cos(angle) * d) / 111320;
    const lng = area.centerLng + (Math.sin(angle) * d) / (111320 * Math.cos(area.centerLat * Math.PI / 180));
    batch.set(doc(db, "rooms", state.roomCode, "coins", `coin_${Date.now()}_${i}`), {
      lat, lng, value: 1, spawnedAtMs: Date.now(), createdAt: serverTimestamp()
    });
  }
  await batch.commit().catch(() => {});
}

async function leaveRoom(removeFromCloud = true) {
  const code = state.roomCode;
  const uid = state.user?.uid;
  clearSessionListeners();
  if (removeFromCloud && code && uid && !state.isHost) {
    try {
      await updateDoc(doc(db, "rooms", code), { memberUids: arrayRemove(uid), updatedAt: serverTimestamp() });
    } catch (_) {}
  }
  state.roomCode = null;
  state.room = null;
  state.players = [];
  state.positions = new Map();
  state.coins = [];
  state.messages = [];
  showScreen("screenHome");
}

function updateUnreadDots() {
  ["lobbyUnreadDot", "gameUnreadDot"].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.textContent = state.unreadCount > 99 ? "99+" : String(state.unreadCount);
    el.classList.toggle("hidden", state.unreadCount <= 0);
  });
}

function renderJoinExtras() {
  $("joinExtraCountBadge").textContent = `${state.joinExtraQueue.length}/6`;
  const box = $("joinExtraList");
  box.innerHTML = "";
  state.joinExtraQueue.forEach((p, idx) => {
    const row = document.createElement("div");
    row.className = "player-item";
    const info = document.createElement("div");
    info.style.flex = "1";
    info.textContent = `${p.name} · ${p.role === "HUNTER" ? "Cazador" : "Escondido"}`;
    const rm = document.createElement("button");
    rm.className = "btn-ghost";
    rm.textContent = "✕";
    rm.setAttribute("aria-label", `Quitar ${p.name}`);
    rm.onclick = () => {
      state.joinExtraQueue.splice(idx, 1);
      renderJoinExtras();
    };
    row.append(info, rm);
    box.appendChild(row);
  });
}

function renderLobby() {
  const r = state.room;
  if (!r) return;
  $("lobbyTitle").textContent = `Sala ${state.roomCode}`;
  $("lobbyCodeValue").textContent = state.roomCode;
  $("lobbySubtitle").textContent = state.isHost ? "Eres administrador · Nube activa" : "Conectado en la nube";
  const r0 = Math.round(r.area?.initialRadiusMeters || 350);
  $("lobbyAreaSummary").textContent = `${r.area?.label || "Zona circular"} · Radio ${fmtDist(r0)} · Escondite ${Math.round((r.rules?.hideDurationSeconds || 300) / 60)}m · Total ${Math.round((r.rules?.matchDurationSeconds || 1800) / 60)}m`;

  const hiders = state.players.filter((p) => p.role === "HIDER").length;
  const hunters = state.players.filter((p) => p.role === "HUNTER").length;
  $("lobbyHidersCount").textContent = String(hiders);
  $("lobbyHuntersCount").textContent = String(hunters);
  $("lobbyLocalCount").textContent = `${myLocalPlayers().length}/7`;
  $("lobbyPlayersTitle").textContent = `Participantes (${state.players.length})`;

  const list = $("lobbyPlayersList");
  list.innerHTML = "";
  state.players.forEach((p) => {
    const isHunter = p.role === "HUNTER";
    const isComp = isOwnCompanion(p.userId);
    const item = document.createElement("div");
    item.className = "player-item" + (isComp ? " is-local" : "");

    const av = document.createElement("div");
    av.className = "avatar " + (isHunter ? "avatar-hunter" : "avatar-hider");
    av.textContent = (p.name || "?").charAt(0).toUpperCase();

    const meta = document.createElement("div");
    meta.style.flex = "1";
    const top = document.createElement("div");
    top.className = "row";
    const nameSpan = document.createElement("strong");
    nameSpan.textContent = `${p.name}${p.host ? " (Admin)" : ""}`;
    top.appendChild(nameSpan);
    if (isComp) {
      const tag = document.createElement("span");
      tag.className = "badge badge-cyan";
      tag.textContent = "Este móvil";
      top.appendChild(tag);
    }
    const sub = document.createElement("div");
    sub.className = "small";
    sub.style.color = isHunter ? "var(--coral)" : "var(--green)";
    sub.textContent = isHunter ? "Cazador" : "Escondido";
    meta.append(top, sub);

    item.append(av, meta);

    if (state.isHost || isComp) {
      const swap = document.createElement("button");
      swap.className = "btn-ghost";
      swap.textContent = "⇄";
      swap.title = "Cambiar rol";
      swap.onclick = () => togglePlayerRole(p);
      item.appendChild(swap);
    }
    if ((state.isHost && !p.host) || isComp) {
      const del = document.createElement("button");
      del.className = "btn-ghost";
      del.textContent = "✕";
      del.title = "Quitar";
      del.onclick = () => removePlayer(p);
      item.appendChild(del);
    }
    list.appendChild(item);
  });

  $("lobbyStartBtn").classList.toggle("hidden", !state.isHost);
  $("lobbyWaitText").classList.toggle("hidden", state.isHost);
}

async function togglePlayerRole(p) {
  const next = p.role === "HIDER" ? "HUNTER" : "HIDER";
  try {
    await updateDoc(doc(db, "rooms", state.roomCode, "players", p.userId), {
      role: next,
      updatedAt: serverTimestamp()
    });
  } catch (err) {
    toast(err?.message || "No se pudo cambiar el rol");
  }
}

async function removePlayer(p) {
  try {
    await deleteDoc(doc(db, "rooms", state.roomCode, "players", p.userId));
    if (state.activeLocalPlayerId === p.userId) state.activeLocalPlayerId = state.user.uid;
  } catch (err) {
    toast(err?.message || "No se pudo quitar el jugador");
  }
}

function renderGame() {
  const r = state.room;
  if (!r) return;
  const me = activePlayer();
  const now = Date.now();
  const blackout = (r.radarBlackoutUntilMs || 0) > now;
  const hidersTotal = state.players.filter((p) => p.role === "HIDER").length;
  const hidersAlive = state.players.filter((p) => p.role === "HIDER" && !p.found).length;

  const island = $("topIsland");
  island.className = "top-island" + (blackout ? " blackout" : r.revealActive ? " reveal" : r.phase === "HIDING" ? " hiding" : "");

  const pLabel = r.phase === "FINISHED" ? "FINALIZADA"
    : blackout ? `APAGÓN · ${Math.max(0, Math.ceil((r.radarBlackoutUntilMs - now) / 1000))}s`
    : r.revealActive ? `RADAR · ${r.revealRemainingSeconds || 0}s`
    : r.phase === "HIDING" ? "ESCONDITE"
    : r.paused ? "EN PAUSA" : "BÚSQUEDA";
  const pColor = blackout ? "var(--cyan)" : r.revealActive ? "var(--coral)" : r.phase === "HIDING" ? "var(--amber)" : "var(--green)";
  $("phaseLabel").textContent = pLabel;
  $("phaseLabel").style.color = pColor;
  $("phaseDot").style.background = pColor;
  $("mainClock").textContent = fmtClock(r.phaseRemainingSeconds);
  $("hidersAliveText").textContent = `${hidersAlive}/${hidersTotal} ocultos`;
  $("radarSubText").textContent = r.phase === "HIDING" ? "Escondiéndose"
    : blackout ? "Radar bloqueado"
    : r.revealActive ? "En tiempo real"
    : r.phase === "FINISHED" ? (r.winner === "HUNTERS" ? "Ganan cazadores" : "Ganan escondidos")
    : `Radar: ${fmtClock(r.nextRevealInSeconds)}`;
  $("gameVoiceBtn").textContent = state.voiceEnabled ? "🔊" : "🔇";

  // Local player switcher chips when >1 person plays on this phone
  const locals = myLocalPlayers();
  const swRow = $("localSwitcherRow");
  swRow.classList.toggle("hidden", locals.length <= 1);
  if (locals.length > 1) {
    swRow.innerHTML = "";
    locals.forEach((lp) => {
      const btn = document.createElement("button");
      const active = lp.userId === me?.userId;
      btn.className = "chip" + (active ? (lp.role === "HUNTER" ? " active-coral" : " active") : "");
      btn.textContent = `${lp.name}${lp.found ? " ✓" : ""}`;
      btn.onclick = () => {
        state.activeLocalPlayerId = lp.userId;
        renderGame();
      };
      swRow.appendChild(btn);
    });
  }

  // Event Pills
  const pills = $("eventPillsRow");
  pills.innerHTML = "";
  const addPill = (txt, cls) => {
    const span = document.createElement("span");
    span.className = `badge ${cls}`;
    span.textContent = txt;
    pills.appendChild(span);
  };
  if (r.phase === "SEEKING" && r.area?.shrinkEnabled) {
    if (r.invertedShrinkActive) {
      addPill(`Anillo prohibido: ${fmtDist(currentInnerForbiddenRadius(r))}`, "badge-coral");
    } else {
      addPill(`Zona: ${fmtDist(currentOuterRadius(r))}`, "badge-amber");
    }
  }
  if (r.lastFlashShrinkId > 0 && r.phase === "SEEKING") addPill("Cierre Relámpago", "badge-flash");
  if (blackout) addPill("Apagón de Radar", "badge-cyan");
  if (r.stealthZoneActive && r.phase === "SEEKING") addPill("Círculo de Sigilo", "badge-violet");
  pills.classList.toggle("hidden", pills.children.length === 0);

  // Out-of-zone alert
  const oob = state.myFix && r.phase !== "FINISHED" && !isInsideZone(state.myFix, r);
  $("outOfZoneBanner").classList.toggle("hidden", !oob);
  if (oob) {
    $("outOfZoneBanner").textContent = r.invertedShrinkActive
      ? "¡Sal del anillo prohibido o vuelve a la zona segura!"
      : "¡Fuera de la zona segura! Regresa.";
  }

  // Meeting Zone Banner
  const mActive = Boolean(r.area?.meetingZoneEnabled && r.area?.meetingLat != null && r.area?.meetingLng != null);
  $("meetingBanner").classList.toggle("hidden", !mActive);
  if (mActive) {
    const label = r.area.meetingLabel || "Zona de reunión";
    const dStr = state.myFix
      ? ` · a ${fmtDist(distMeters(state.myFix, { lat: r.area.meetingLat, lng: r.area.meetingLng }))}`
      : "";
    $("meetingBanner").textContent = `Punto de reunión: ${label}${dStr}`;
  }

  // Nearby coin quick-collect button
  let nearbyCoin = null;
  if (state.myFix && r.rules?.coinsShopEnabled && r.phase === "SEEKING") {
    nearbyCoin = state.coins.find((c) => distMeters(state.myFix, { lat: c.lat, lng: c.lng }) <= 18) || null;
  }
  $("collectCoinBtn").classList.toggle("hidden", !nearbyCoin);
  $("collectCoinBtn").onclick = () => nearbyCoin && collectCoin(nearbyCoin);

  // Lateral Power-Up Rails (strictly under top island, separated from chat!)
  const seeking = r.phase === "SEEKING";
  $("lateralRails").classList.toggle("hidden", !seeking);
  if (seeking && me) {
    const showShop = Boolean(r.rules?.coinsShopEnabled);
    $("railShopBtn").classList.toggle("hidden", !showShop);
    $("railCoinsLabel").textContent = String(me.coins || 0);

    const showClone = me.role === "HIDER" && !me.found && r.rules?.multiCloneEnabled && (r.rules?.multiCloneUsesPerHider || 0) > 0;
    $("railCloneBtn").classList.toggle("hidden", !showClone);
    $("railCloneBadge").textContent = String(me.multiCloneUsesLeft || 0);
    $("railCloneBtn").disabled = (me.multiCloneUsesLeft || 0) <= 0;

    // Gyroscope proximity compass is Android-exclusive; keep hidden on web to avoid dead-end buttons
    $("railCompassBtn").classList.add("hidden");

    const showAlarm = me.role === "HUNTER" && r.rules?.soundPowerUpEnabled && (r.rules?.soundPowerUpUsesPerHunter || 0) > 0;
    $("railAlarmBtn").classList.toggle("hidden", !showAlarm);
    $("railAlarmBadge").textContent = String(me.powerUpUsesLeft || 0);
    $("railAlarmBtn").disabled = (me.powerUpUsesLeft || 0) <= 0;
  }

  // Bottom controls
  const finished = r.phase === "FINISHED";
  $("finishedBox").classList.toggle("hidden", !finished);
  $("liveActionsBox").classList.toggle("hidden", finished);
  if (finished) {
    $("winnerText").textContent = r.winner === "HUNTERS" ? "¡Ganan los cazadores!" : "¡Ganan los escondidos!";
    $("rematchBtn").classList.toggle("hidden", !state.isHost);
  } else {
    const canMarkFound = me && me.role === "HIDER" && !me.found;
    $("markSelfFoundBtn").classList.toggle("hidden", !canMarkFound);
    if (canMarkFound) {
      $("markSelfFoundBtn").textContent = locals.length > 1 ? `Han encontrado a ${me.name}` : "Me han encontrado";
    }
  }

  renderMap(r, me);
}

function initOrUpdateCreateMap() {
  if (typeof window.L === "undefined") return;
  const fallback = state.myFix ? { lat: state.myFix.lat, lng: state.myFix.lng } : { lat: 40.4168, lng: -3.7038 };
  if (!state.createCenter) state.createCenter = fallback;
  const r0 = Number($("rngInitRadius").value) || 350;
  if (!state.createMap) {
    state.createMap = L.map("createMapPreview", {
      zoomControl: false,
      attributionControl: false,
      touchZoom: true,
      scrollWheelZoom: true,
      doubleClickZoom: true
    }).setView([state.createCenter.lat, state.createCenter.lng], 15);
    L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19 }).addTo(state.createMap);
    state.createCircle = L.circle([state.createCenter.lat, state.createCenter.lng], {
      radius: r0,
      color: "#0A9B64",
      weight: 2.5,
      fillOpacity: 0.14
    }).addTo(state.createMap);
    state.createMap.on("click", (e) => {
      state.createCenter = { lat: e.latlng.lat, lng: e.latlng.lng };
      state.createCircle.setLatLng(e.latlng);
    });
  } else {
    state.createCircle.setLatLng([state.createCenter.lat, state.createCenter.lng]);
    state.createCircle.setRadius(r0);
  }
  state.createMap.invalidateSize();
}

function initOrResizeMap() {
  if (typeof window.L === "undefined") {
    $("gameMap").classList.add("hidden");
    $("fallbackRadar").classList.remove("hidden");
    return;
  }
  $("gameMap").classList.remove("hidden");
  $("fallbackRadar").classList.add("hidden");
  if (!state.map) {
    const c = state.room?.area ? [state.room.area.centerLat, state.room.area.centerLng] : [40.4168, -3.7038];
    state.map = L.map("gameMap", {
      zoomControl: false,
      attributionControl: true,
      touchZoom: true,
      scrollWheelZoom: true,
      doubleClickZoom: true,
      dragging: true
    }).setView(c, 16);
    state.tileLayer = L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19,
      attribution: "© OpenStreetMap"
    }).addTo(state.map);
    state.mapCenteredOnce = Boolean(state.room?.area);
  } else if (!state.mapCenteredOnce && state.room?.area) {
    state.map.setView([state.room.area.centerLat, state.room.area.centerLng], 16);
    state.mapCenteredOnce = true;
  }
  state.map.invalidateSize();
}

function renderMap(r, me) {
  if (state.map && typeof window.L !== "undefined") {
    state.mapLayers.forEach((l) => state.map.removeLayer(l));
    state.mapLayers = [];
    const area = r.area;
    if (area) {
      const center = [area.centerLat, area.centerLng];
      if (area.type === "CITY") {
        state.mapLayers.push(L.circle(center, {
          radius: 500,
          color: "#43C6FF",
          weight: 2,
          dashArray: "8 6",
          fillOpacity: 0.06
        }).addTo(state.map));
      } else if (area.type === "CIRCLE") {
        state.mapLayers.push(L.circle(center, {
          radius: currentOuterRadius(r),
          color: "#0A9B64",
          weight: 2.5,
          fillOpacity: 0.08
        }).addTo(state.map));
        if (r.invertedShrinkActive && area.shrinkEnabled) {
          const innerR = currentInnerForbiddenRadius(r);
          if (innerR > 1) {
            state.mapLayers.push(L.circle(center, {
              radius: innerR,
              color: "#FF5263",
              weight: 2.5,
              dashArray: "6 6",
              fillColor: "#FF5263",
              fillOpacity: 0.24
            }).addTo(state.map));
          }
        } else if (area.shrinkEnabled) {
          state.mapLayers.push(L.circle(center, {
            radius: Math.min(area.initialRadiusMeters || 350, area.finalRadiusMeters || 60),
            color: "#FFB84D",
            weight: 1.8,
            dashArray: "6 6",
            fill: false
          }).addTo(state.map));
        }
      } else if (area.type === "CUSTOM" && Array.isArray(area.polygon) && area.polygon.length >= 3) {
        const curPoly = r.invertedShrinkActive ? area.polygon : currentPolygon(area, effectiveShrinkProgress(r));
        state.mapLayers.push(L.polygon(curPoly.map((p) => [p.lat, p.lng]), {
          color: "#0A9B64",
          weight: 2.5,
          fillColor: "#35E694",
          fillOpacity: 0.1
        }).addTo(state.map));
        if (r.invertedShrinkActive && area.shrinkEnabled) {
          const anchor = invertedAnchor(area);
          const innerR = currentInnerForbiddenRadius(r);
          if (innerR > 1) {
            state.mapLayers.push(L.circle([anchor.lat, anchor.lng], {
              radius: innerR,
              color: "#FF5263",
              weight: 2.5,
              dashArray: "6 6",
              fillColor: "#FF5263",
              fillOpacity: 0.24
            }).addTo(state.map));
          }
        } else if (area.shrinkEnabled) {
          const finPoly = finalPolygon(area);
          state.mapLayers.push(L.polygon(finPoly.map((p) => [p.lat, p.lng]), {
            color: "#FFB84D",
            weight: 1.8,
            dashArray: "6 6",
            fill: false
          }).addTo(state.map));
        }
      }
      if (area.meetingZoneEnabled && area.meetingLat != null && area.meetingLng != null) {
        state.mapLayers.push(L.circle([area.meetingLat, area.meetingLng], {
          radius: area.meetingRadiusMeters || 30,
          color: "#43C6FF",
          weight: 2.2,
          dashArray: "6 5",
          fillColor: "#43C6FF",
          fillOpacity: 0.16
        }).bindTooltip(area.meetingLabel || "Reunión", { permanent: true, direction: "top" }).addTo(state.map));
      }
      if (r.stealthZoneActive && r.stealthZonePresent) {
        state.mapLayers.push(L.circle([r.stealthZoneLat, r.stealthZoneLng], {
          radius: r.stealthZoneRadiusMeters || 35,
          color: "#9C7CFF",
          weight: 2,
          fillColor: "#9C7CFF",
          fillOpacity: 0.22
        }).bindTooltip("SIGILO", { permanent: true, direction: "top" }).addTo(state.map));
      }
    }
    state.coins.forEach((c) => {
      state.mapLayers.push(L.circleMarker([c.lat, c.lng], {
        radius: 7,
        color: "#805B00",
        weight: 2,
        fillColor: "#FFCA28",
        fillOpacity: 0.95
      }).bindTooltip(`+${c.value || 1} ¢`).addTo(state.map));
    });

    const now = Date.now();
    const viewerIsHunterLive = me?.role === "HUNTER" && r.phase !== "LOBBY" && r.phase !== "FINISHED";
    const activeDecoys = state.decoys.filter((b) => (r.revealActive && b.armed) || (b.showNow && (b.activeUntilMs || 0) > now));

    if (viewerIsHunterLive) {
      state.players.forEach((p) => {
        if (p.role === "HIDER" && !p.found) return;
        const pos = state.positions.get(p.userId);
        if (!pos) return;
        const isMine = p.userId === state.user?.uid || isOwnCompanion(p.userId);
        const color = p.found ? "#7A8E9E" : isMine ? "#43C6FF" : "#FF5263";
        state.mapLayers.push(L.circleMarker([pos.lat, pos.lng], {
          radius: isMine ? 9 : 7,
          color: "#0B1117",
          weight: 2,
          fillColor: color,
          fillOpacity: 0.96
        }).bindTooltip(p.name, { permanent: true, direction: "top", offset: [0, -8] }).addTo(state.map));
      });
      // Merge real revealed hiders + active decoy clones identically so draw order never leaks who is real
      const dots = [];
      state.players.forEach((p) => {
        if (p.role !== "HIDER" || p.found) return;
        const pos = state.positions.get(p.userId);
        if (!pos) return;
        const shielded = r.stealthZoneActive && pos.inStealthZone;
        if (!r.revealActive || shielded) return;
        dots.push({ lat: pos.lat, lng: pos.lng, name: p.name });
      });
      activeDecoys.forEach((b) => {
        if (!r.revealActive && !(b.showNow && (b.activeUntilMs || 0) > now)) return;
        (b.points || []).forEach((pt) => dots.push({ lat: pt.lat, lng: pt.lng, name: b.ownerName || "Escondido" }));
      });
      dots.sort((a, b) => {
        const ha = (Math.round(a.lat * 10000) * 73856093) ^ (Math.round(a.lng * 10000) * 19349663);
        const hb = (Math.round(b.lat * 10000) * 73856093) ^ (Math.round(b.lng * 10000) * 19349663);
        return ha - hb;
      });
      dots.forEach((d) => {
        state.mapLayers.push(L.circleMarker([d.lat, d.lng], {
          radius: 7,
          color: "#0B1117",
          weight: 2,
          fillColor: "#35E694",
          fillOpacity: 0.96
        }).bindTooltip(d.name, { permanent: true, direction: "top", offset: [0, -8] }).addTo(state.map));
      });
    } else {
      // Hiders / lobby / finished: show decoy bursts distinctly as dashed clones
      activeDecoys.forEach((b) => {
        (b.points || []).forEach((pt) => {
          state.mapLayers.push(L.circleMarker([pt.lat, pt.lng], {
            radius: 7,
            color: "#35E694",
            weight: 1.5,
            dashArray: "3 3",
            fillColor: "#35E694",
            fillOpacity: 0.35
          }).bindTooltip("Clon", { permanent: false }).addTo(state.map));
        });
      });
      state.players.forEach((p) => {
        const isMine = p.userId === state.user?.uid || isOwnCompanion(p.userId);
        const pos = state.positions.get(p.userId) || (isMine && state.myFix ? state.myFix : null);
        if (!pos) return;
        const visible = isMine || r.phase === "FINISHED" || r.phase === "LOBBY" || p.role === "HUNTER" || p.found || p.role === me?.role || r.revealActive;
        if (!visible) return;
        const color = p.found ? "#7A8E9E" : isMine ? "#43C6FF" : p.role === "HUNTER" ? "#FF5263" : "#35E694";
        state.mapLayers.push(L.circleMarker([pos.lat, pos.lng], {
          radius: isMine ? 9 : 7,
          color: "#0B1117",
          weight: 2,
          fillColor: color,
          fillOpacity: 0.96
        }).bindTooltip(p.name, { permanent: true, direction: "top", offset: [0, -8] }).addTo(state.map));
      });
    }
  } else {
    drawFallbackRadar(r, me);
  }
}

let fallbackRadarZoom = 1;
let fallbackRadarPanX = 0;
let fallbackRadarPanY = 0;
let fallbackRadarBound = false;

function bindFallbackRadarGestures() {
  if (fallbackRadarBound) return;
  const c = $("fallbackRadar");
  if (!c) return;
  fallbackRadarBound = true;
  let lastDist = 0;
  let lastMid = null;
  let lastSingle = null;
  let lastTap = 0;
  const touchDist = (t1, t2) => Math.hypot(t2.clientX - t1.clientX, t2.clientY - t1.clientY);
  const touchMid = (t1, t2) => ({ x: (t1.clientX + t2.clientX) / 2, y: (t1.clientY + t2.clientY) / 2 });
  const redraw = () => { if (state.room) drawFallbackRadar(state.room, activePlayer()); };

  c.addEventListener("touchstart", (e) => {
    if (e.touches.length === 2) {
      e.preventDefault();
      lastDist = touchDist(e.touches[0], e.touches[1]);
      lastMid = touchMid(e.touches[0], e.touches[1]);
      lastSingle = null;
    } else if (e.touches.length === 1) {
      const now = Date.now();
      if (now - lastTap < 280) {
        fallbackRadarZoom = 1;
        fallbackRadarPanX = 0;
        fallbackRadarPanY = 0;
        redraw();
      }
      lastTap = now;
      lastSingle = { x: e.touches[0].clientX, y: e.touches[0].clientY };
      lastDist = 0;
    }
  }, { passive: false });

  c.addEventListener("touchmove", (e) => {
    if (e.touches.length === 2) {
      e.preventDefault();
      const d = touchDist(e.touches[0], e.touches[1]);
      const m = touchMid(e.touches[0], e.touches[1]);
      if (lastDist > 0) {
        fallbackRadarZoom = Math.max(0.5, Math.min(8, fallbackRadarZoom * (d / lastDist)));
      }
      if (lastMid) {
        fallbackRadarPanX += m.x - lastMid.x;
        fallbackRadarPanY += m.y - lastMid.y;
      }
      lastDist = d;
      lastMid = m;
      redraw();
    } else if (e.touches.length === 1 && lastSingle) {
      e.preventDefault();
      fallbackRadarPanX += e.touches[0].clientX - lastSingle.x;
      fallbackRadarPanY += e.touches[0].clientY - lastSingle.y;
      lastSingle = { x: e.touches[0].clientX, y: e.touches[0].clientY };
      redraw();
    }
  }, { passive: false });

  c.addEventListener("touchend", () => { lastDist = 0; lastMid = null; lastSingle = null; });
  c.addEventListener("wheel", (e) => {
    e.preventDefault();
    const factor = e.deltaY < 0 ? 1.15 : 0.87;
    fallbackRadarZoom = Math.max(0.5, Math.min(8, fallbackRadarZoom * factor));
    redraw();
  }, { passive: false });
}

function drawFallbackRadar(r, me) {
  bindFallbackRadarGestures();
  const c = $("fallbackRadar");
  const ctx = c.getContext("2d");
  const w = c.width = c.clientWidth || 380;
  const h = c.height = c.clientHeight || 640;
  ctx.fillStyle = getComputedStyle(document.documentElement).getPropertyValue("--bg");
  ctx.fillRect(0, 0, w, h);
  const cx = w / 2 + fallbackRadarPanX, cy = h / 2 + fallbackRadarPanY;
  const R = Math.min(w, h) * 0.36 * fallbackRadarZoom;
  ctx.strokeStyle = "rgba(53,230,148,0.6)";
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.arc(cx, cy, R, 0, Math.PI * 2);
  ctx.stroke();
  if (r.invertedShrinkActive) {
    const innerFrac = currentInnerForbiddenRadius(r) / Math.max(1, r.area?.initialRadiusMeters || 350);
    ctx.fillStyle = "rgba(255,82,99,0.28)";
    ctx.beginPath();
    ctx.arc(cx, cy, R * innerFrac, 0, Math.PI * 2);
    ctx.fill();
  }
}

async function triggerAlarm() {
  const me = activePlayer();
  if (!me || me.role !== "HUNTER" || (me.powerUpUsesLeft || 0) <= 0) return;
  try {
    await updateDoc(doc(db, "rooms", state.roomCode, "players", me.userId), {
      powerUpUsesLeft: Math.max(0, (me.powerUpUsesLeft || 0) - 1),
      updatedAt: serverTimestamp()
    });
    await updateDoc(doc(db, "rooms", state.roomCode), {
      lastAlarmId: Date.now(),
      lastAlarmBy: me.name,
      lastAlarmAtMs: Date.now(),
      updatedAt: serverTimestamp()
    });
    toast("¡Alarma sonora activada!");
  } catch (err) {
    toast(err?.message || "No se pudo activar la alarma");
  }
}

async function triggerMultiClone() {
  const me = activePlayer();
  const r = state.room;
  if (!me || !r || me.role !== "HIDER" || me.found || (me.multiCloneUsesLeft || 0) <= 0) return;
  const r0 = currentOuterRadius(r);
  const inner = currentInnerForbiddenRadius(r);
  const pts = [];
  for (let i = 0; i < 40 && pts.length < 10; i++) {
    const ang = Math.random() * Math.PI * 2;
    const minD = r.invertedShrinkActive ? Math.min(r0 * 0.85, inner + 18) : r0 * 0.15;
    const maxD = r0 * 0.88;
    const d = minD + Math.random() * Math.max(10, maxD - minD);
    const pt = {
      lat: r.area.centerLat + (Math.cos(ang) * d) / 111320,
      lng: r.area.centerLng + (Math.sin(ang) * d) / (111320 * Math.cos(r.area.centerLat * Math.PI / 180))
    };
    if (pts.every((p) => distMeters(p, pt) >= Math.max(18, r0 * 0.12))) pts.push(pt);
  }
  if (pts.length === 0) return toast("No hay espacio suficiente para clones");
  const now = Date.now();
  const midScan = Boolean(r.revealActive);
  try {
    await setDoc(doc(db, "rooms", state.roomCode, "decoyBursts", state.user.uid), {
      ownerUid: state.user.uid,
      ownerName: me.name,
      armed: !midScan,
      showNow: midScan,
      activeUntilMs: midScan ? now + 18000 : 0,
      points: pts,
      updatedAt: serverTimestamp()
    });
    await updateDoc(doc(db, "rooms", state.roomCode, "players", me.userId), {
      multiCloneUsesLeft: Math.max(0, (me.multiCloneUsesLeft || 0) - 1),
      multiCloneArmed: !midScan,
      updatedAt: serverTimestamp()
    });
    await updateDoc(doc(db, "rooms", state.roomCode), {
      lastMultiCloneId: now,
      lastMultiCloneAtMs: now,
      updatedAt: serverTimestamp()
    });
    speak(midScan ? "¡Multiclón GPS desplegado ahora!" : "Multiclón GPS armado para el próximo radar.");
    toast(midScan ? "¡10 clones falsos visibles durante 18 s!" : "Multiclón armado para el próximo radar");
  } catch (err) {
    toast(err?.message || "No se pudo activar el Multiclón GPS");
  }
}

async function collectCoin(coin) {
  const me = activePlayer();
  if (!me || !state.roomCode) return;
  try {
    await runTransaction(db, async (tx) => {
      const cRef = doc(db, "rooms", state.roomCode, "coins", coin.id);
      const pRef = doc(db, "rooms", state.roomCode, "players", me.userId);
      const cSnap = await tx.get(cRef);
      if (!cSnap.exists()) return;
      const pSnap = await tx.get(pRef);
      const curCoins = pSnap.data()?.coins || 0;
      const gain = cSnap.data()?.value || 1;
      tx.delete(cRef);
      tx.update(pRef, { coins: Math.min(99, curCoins + gain), updatedAt: serverTimestamp() });
    });
    toast("+1 moneda recogida");
  } catch (_) {}
}

function openShopModal() {
  const me = activePlayer();
  const r = state.room;
  if (!me || !r) return;
  $("shopCoinsBadge").textContent = `${me.coins || 0} ¢`;
  const list = $("shopItemsList");
  list.innerHTML = "";
  // Strictly hide items unavailable for this player's team or match rules!
  const visible = SHOP_ITEMS.filter((item) => {
    if (item.roleFilter && item.roleFilter !== me.role) return false;
    if (item.requiresShrink && !r.area?.shrinkEnabled) return false;
    return true;
  });
  visible.forEach((item) => {
    const canAfford = (me.coins || 0) >= item.cost;
    const card = document.createElement("div");
    card.className = "player-item";
    const meta = document.createElement("div");
    meta.style.flex = "1";
    const t = document.createElement("strong");
    t.textContent = item.title;
    const d = document.createElement("div");
    d.className = "muted small";
    d.textContent = item.desc;
    meta.append(t, d);
    const btn = document.createElement("button");
    btn.className = canAfford ? "btn-primary" : "btn-outline";
    btn.style.width = "auto";
    btn.disabled = !canAfford;
    btn.textContent = `${item.cost} ¢`;
    btn.onclick = () => buyShopItem(item);
    card.append(meta, btn);
    list.appendChild(card);
  });
  $("shopModal").classList.remove("hidden");
}

async function buyShopItem(item) {
  const me = activePlayer();
  const r = state.room;
  if (!me || !r || (me.coins || 0) < item.cost) return;
  const now = Date.now();
  try {
    await runTransaction(db, async (tx) => {
      const pRef = doc(db, "rooms", state.roomCode, "players", me.userId);
      const rRef = doc(db, "rooms", state.roomCode);
      const pSnap = await tx.get(pRef);
      const curCoins = pSnap.data()?.coins || 0;
      if (curCoins < item.cost) throw new Error("No tienes suficientes monedas");
      const pUpdate = { coins: curCoins - item.cost, updatedAt: serverTimestamp() };
      if (item.id === "RECHARGE_POWERUP") {
        if (me.role === "HIDER") {
          pUpdate.multiCloneUsesLeft = Math.min(5, (pSnap.data()?.multiCloneUsesLeft || 0) + 1);
        } else {
          pUpdate.powerUpUsesLeft = Math.min(15, (pSnap.data()?.powerUpUsesLeft || 0) + 1);
          pUpdate.compassUsesLeft = Math.min(15, (pSnap.data()?.compassUsesLeft || 0) + 1);
        }
      }
      tx.update(pRef, pUpdate);
      if (item.id !== "RECHARGE_POWERUP") {
        const roomUpdate = {
          lastShopEventId: now,
          lastShopEventBy: me.name,
          lastShopEventLabel: item.title,
          updatedAt: serverTimestamp()
        };
        if (item.id === "FLASH_SHRINK") {
          roomUpdate.flashShrinkBonusProgress = Math.min(1, (r.flashShrinkBonusProgress || 0) + 0.2);
          roomUpdate.lastFlashShrinkId = now;
          roomUpdate.lastFlashShrinkBy = me.name;
        } else if (item.id === "RADAR_BLACKOUT") {
          roomUpdate.radarBlackoutUntilMs = now + 45000;
          roomUpdate.revealActive = false;
          roomUpdate.revealRemainingSeconds = 0;
        } else if (item.id === "SHADOW_ZONE") {
          roomUpdate.shadowZoneUntilMs = now + 35000;
          roomUpdate.stealthZonePresent = true;
          roomUpdate.stealthZoneLat = state.myFix?.lat ?? r.area.centerLat;
          roomUpdate.stealthZoneLng = state.myFix?.lng ?? r.area.centerLng;
          roomUpdate.stealthZoneRadiusMeters = 35;
          roomUpdate.stealthZoneActive = true;
        }
        tx.update(rRef, roomUpdate);
      }
    });
    $("shopModal").classList.add("hidden");
    toast(`Activaste «${item.title}»`);
  } catch (err) {
    toast(err?.message || "No se pudo completar la compra");
  }
}

function openRosterModal() {
  const list = $("rosterPlayersList");
  list.innerHTML = "";
  const me = activePlayer();
  state.players.forEach((p) => {
    const isMine = p.userId === state.user?.uid || isOwnCompanion(p.userId);
    const row = document.createElement("div");
    row.className = "player-item" + (isMine ? " is-local" : "");
    const meta = document.createElement("div");
    meta.style.flex = "1";
    const t = document.createElement("strong");
    t.textContent = p.name + (isOwnCompanion(p.userId) ? " (este móvil)" : "");
    const s = document.createElement("div");
    s.className = "muted small";
    s.textContent = `${p.role === "HUNTER" ? "Cazador" : "Escondido"} · ${p.coins || 0} ¢ · ${p.found ? "Encontrado" : "En juego"}`;
    meta.append(t, s);
    row.appendChild(meta);
    if (p.role === "HIDER" && (state.isHost || isMine || me?.role === "HUNTER")) {
      const btn = document.createElement("button");
      btn.className = p.found ? "btn-outline" : "btn-coral";
      btn.style.width = "auto";
      btn.style.minHeight = "40px";
      btn.style.fontSize = "12px";
      btn.textContent = p.found ? "Desmarcar" : "Encontrado";
      btn.onclick = () => markFound(p, !p.found);
      row.appendChild(btn);
    }
    list.appendChild(row);
  });
  $("hostGameControls").classList.toggle("hidden", !state.isHost);
  $("pauseBtn").textContent = state.room?.paused ? "Reanudar" : "Pausar";
  $("rosterModal").classList.remove("hidden");
}

async function markFound(p, found) {
  try {
    await updateDoc(doc(db, "rooms", state.roomCode, "players", p.userId), {
      found,
      updatedAt: serverTimestamp()
    });
    if ($("rosterModal").classList.contains("hidden") === false) openRosterModal();
  } catch (err) {
    toast(err?.message || "No se pudo actualizar estado");
  }
}

function renderChat() {
  const box = $("chatMessages");
  const me = activePlayer();
  const filtered = state.messages.filter((m) =>
    m.channel === state.chatChannel && (m.channel === "GENERAL" || m.team === me?.role)
  );
  box.innerHTML = "";
  if (filtered.length === 0) {
    const empty = document.createElement("p");
    empty.className = "muted small";
    empty.textContent = "Sin mensajes en este canal todavía.";
    box.appendChild(empty);
    return;
  }
  filtered.forEach((m) => {
    const b = document.createElement("div");
    b.className = "bubble" + (m.senderUid === state.user?.uid ? " mine" : "");
    const sm = document.createElement("small");
    sm.textContent = `${m.senderName} · ${m.senderRole === "HUNTER" ? "Cazador" : "Escondido"}`;
    b.appendChild(sm);
    if (m.type === "VOICE" && m.audioBase64) {
      const audio = document.createElement("audio");
      audio.controls = true;
      audio.preload = "none";
      const mime = m.audioMimeType || "audio/mp4";
      audio.src = `data:${mime};base64,${m.audioBase64}`;
      b.appendChild(audio);
      if (m.audioDurationMs) {
        const dur = document.createElement("div");
        dur.className = "small muted";
        dur.textContent = `Nota de voz (${Math.max(1, Math.round(m.audioDurationMs / 1000))} s)`;
        b.appendChild(dur);
      }
    } else {
      const txt = document.createElement("div");
      txt.textContent = m.type === "VOICE" ? "🎤 Nota de voz" : (m.text || "");
      b.appendChild(txt);
    }
    box.appendChild(b);
  });
  box.scrollTop = box.scrollHeight;
}

async function toggleVoiceRecord() {
  const btn = $("chatRecordBtn");
  if (state.mediaRecorder && state.mediaRecorder.state === "recording") {
    state.mediaRecorder.stop();
    btn.classList.remove("btn-rec-active");
    btn.textContent = "🎤";
    return;
  }
  if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
    return toast("Tu navegador no admite grabación de audio.");
  }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    const mime = MediaRecorder.isTypeSupported("audio/webm;codecs=opus")
      ? "audio/webm"
      : MediaRecorder.isTypeSupported("audio/mp4") ? "audio/mp4" : "";
    const mr = new MediaRecorder(stream, mime ? { mimeType: mime } : undefined);
    state.recChunks = [];
    state.recStartMs = Date.now();
    state.mediaRecorder = mr;
    mr.ondataavailable = (e) => { if (e.data && e.data.size > 0) state.recChunks.push(e.data); };
    mr.onstop = async () => {
      stream.getTracks().forEach((t) => t.stop());
      const durationMs = Math.min(35000, Math.max(250, Date.now() - state.recStartMs));
      const blob = new Blob(state.recChunks, { type: mime || mr.mimeType || "audio/webm" });
      if (blob.size > 500000) return toast("Nota demasiado larga (máx. ~20 s).");
      const reader = new FileReader();
      reader.onloadend = async () => {
        const res = String(reader.result || "");
        const b64 = res.includes(",") ? res.split(",")[1] : res;
        if (!b64 || b64.length > 690000) return toast("No se pudo enviar el audio (demasiado grande).");
        const primary = state.players.find((p) => p.userId === state.user?.uid);
        const senderRole = primary?.role || "HIDER";
        const senderName = (activePlayer()?.name || primary?.name || "Jugador").slice(0, 32);
        const msg = {
          channel: state.chatChannel,
          type: "VOICE",
          senderUid: state.user.uid,
          senderName,
          senderRole,
          text: "",
          audioBase64: b64,
          audioDurationMs: durationMs,
          audioMimeType: (mime || "audio/webm").slice(0, 40),
          createdAt: serverTimestamp()
        };
        if (state.chatChannel === "TEAM") msg.team = senderRole;
        try {
          await setDoc(doc(db, "rooms", state.roomCode, "messages", `v_${Date.now()}_${Math.floor(Math.random() * 999)}`), msg);
        } catch (err) {
          toast(err?.message || "No se pudo enviar la nota de voz");
        }
      };
      reader.readAsDataURL(blob);
    };
    mr.start();
    btn.classList.add("btn-rec-active");
    btn.textContent = "⏹";
    toast("Grabando... pulsa de nuevo para enviar", 2400);
    setTimeout(() => {
      if (state.mediaRecorder === mr && mr.state === "recording") {
        mr.stop();
        btn.classList.remove("btn-rec-active");
        btn.textContent = "🎤";
      }
    }, 20000);
  } catch (_) {
    toast("Permite el micrófono para enviar notas de voz.");
  }
}

async function sendChatText() {
  const me = activePlayer();
  const primary = state.players.find((p) => p.userId === state.user?.uid);
  const txt = $("chatInput").value.trim().slice(0, 320);
  if (!me || !primary || !txt || !state.roomCode) return;
  $("chatInput").value = "";
  const msg = {
    channel: state.chatChannel,
    type: "TEXT",
    senderUid: state.user.uid,
    senderName: me.name.slice(0, 32),
    senderRole: primary.role,
    text: txt,
    audioDurationMs: 0,
    createdAt: serverTimestamp()
  };
  if (state.chatChannel === "TEAM") msg.team = primary.role;
  try {
    await setDoc(doc(db, "rooms", state.roomCode, "messages", `m_${Date.now()}_${Math.floor(Math.random() * 999)}`), msg);
  } catch (err) {
    toast(err?.message || "No se pudo enviar el mensaje");
  }
}

// Wire UI events
function bindEvents() {
  document.querySelectorAll("[data-theme-set]").forEach((btn) => {
    btn.onclick = () => applyTheme(btn.dataset.themeSet);
  });
  ["authThemeBtn", "homeThemeBtn", "lobbyThemeBtn", "gameThemeBtn"].forEach((id) => {
    $(id).onclick = cycleTheme;
  });

  $("googleSignInBtn").onclick = async () => {
    $("authError").textContent = "";
    const provider = new GoogleAuthProvider();
    try {
      await signInWithPopup(auth, provider);
    } catch (e) {
      if (e?.code === "auth/popup-blocked") {
        await signInWithRedirect(auth, provider);
      } else {
        $("authError").textContent = e?.message || "Error al iniciar sesión con Google.";
      }
    }
  };
  $("signOutBtn").onclick = async () => {
    await leaveRoom(true);
    await signOut(auth);
  };

  $("playerNameInput").value = state.playerName;
  $("playerNameInput").oninput = (e) => {
    state.playerName = e.target.value.slice(0, 24);
    localStorage.setItem("hl_name", state.playerName);
  };
  $("requestGpsBtn").onclick = startGpsWatch;
  $("goCreateBtn").onclick = () => showScreen("screenCreate");
  $("goJoinBtn").onclick = () => showScreen("screenJoin");
  $("createBackBtn").onclick = () => showScreen("screenHome");
  $("joinBackBtn").onclick = () => showScreen("screenHome");

  const updateCreateLabels = () => {
    $("lblInitRadius").textContent = `${$("rngInitRadius").value} m`;
    $("lblHideMin").textContent = `${$("rngHideMin").value} min`;
    $("lblTotalMin").textContent = `${$("rngTotalMin").value} min`;
    $("lblRevealInt").textContent = `${$("rngRevealInt").value} min`;
    $("lblRevealDur").textContent = `${$("rngRevealDur").value} s`;
    $("createSummaryBadge").textContent = `${$("rngHideMin").value}m · ${$("rngRevealDur").value}s · ${$("rngTotalMin").value}m`;
    if (state.createCircle) state.createCircle.setRadius(Number($("rngInitRadius").value) || 350);
  };
  $("createCenterGpsBtn").onclick = () => {
    startGpsWatch();
    if (state.myFix) {
      state.createCenter = { lat: state.myFix.lat, lng: state.myFix.lng };
      if (state.createMap) {
        state.createMap.setView([state.createCenter.lat, state.createCenter.lng], 16);
        state.createCircle?.setLatLng([state.createCenter.lat, state.createCenter.lng]);
      }
      toast("Centro fijado en tu GPS");
    } else {
      toast("Activa el permiso GPS para centrar en tu posición");
    }
  };
  ["rngInitRadius", "rngHideMin", "rngTotalMin", "rngRevealInt", "rngRevealDur"].forEach((id) => {
    $(id).oninput = updateCreateLabels;
  });
  document.querySelectorAll("#createShrinkDirChips button").forEach((btn) => {
    btn.onclick = () => {
      state.createShrinkDir = btn.dataset.dir;
      document.querySelectorAll("#createShrinkDirChips button").forEach((b) => b.classList.toggle("active", b === btn));
    };
  });
  $("createRoleHider").onclick = () => {
    state.createRole = "HIDER";
    $("createRoleHider").classList.add("active");
    $("createRoleHunter").classList.remove("active-coral");
  };
  $("createRoleHunter").onclick = () => {
    state.createRole = "HUNTER";
    $("createRoleHunter").classList.add("active-coral");
    $("createRoleHider").classList.remove("active");
  };
  $("launchRoomBtn").onclick = createRoomFromWeb;

  // Join + multi-player queue
  $("joinRoleHider").onclick = () => {
    state.joinRole = "HIDER";
    $("joinRoleHider").classList.add("active");
    $("joinRoleHunter").classList.remove("active-coral");
  };
  $("joinRoleHunter").onclick = () => {
    state.joinRole = "HUNTER";
    $("joinRoleHunter").classList.add("active-coral");
    $("joinRoleHider").classList.remove("active");
  };
  $("joinExtraHider").onclick = () => {
    state.joinExtraRole = "HIDER";
    $("joinExtraHider").classList.add("active");
    $("joinExtraHunter").classList.remove("active-coral");
  };
  $("joinExtraHunter").onclick = () => {
    state.joinExtraRole = "HUNTER";
    $("joinExtraHunter").classList.add("active-coral");
    $("joinExtraHider").classList.remove("active");
  };
  $("joinAddExtraBtn").onclick = () => {
    const n = $("joinExtraName").value.trim();
    if (!n || state.joinExtraQueue.length >= 6) return;
    state.joinExtraQueue.push({ name: n, role: state.joinExtraRole });
    $("joinExtraName").value = "";
    renderJoinExtras();
  };
  $("joinSubmitBtn").onclick = joinRoomFromWeb;

  // Lobby
  $("lobbyLeaveBtn").onclick = () => leaveRoom(true);
  $("copyCodeBtn").onclick = () => {
    navigator.clipboard?.writeText(state.roomCode || "");
    toast(`Código ${state.roomCode} copiado`);
  };
  $("shareLinkBtn").onclick = async () => {
    const url = `${location.origin}${location.pathname}?code=${encodeURIComponent(state.roomCode || "")}`;
    if (navigator.share) {
      try {
        await navigator.share({ title: `HideLocate · Sala ${state.roomCode}`, text: `Únete a mi partida en HideLocate (código ${state.roomCode})`, url });
        return;
      } catch (_) {}
    }
    navigator.clipboard?.writeText(url);
    toast("Enlace de invitación copiado");
  };
  $("lobbyCompHider").onclick = () => {
    state.lobbyCompRole = "HIDER";
    $("lobbyCompHider").classList.add("active");
    $("lobbyCompHunter").classList.remove("active-coral");
  };
  $("lobbyCompHunter").onclick = () => {
    state.lobbyCompRole = "HUNTER";
    $("lobbyCompHunter").classList.add("active-coral");
    $("lobbyCompHider").classList.remove("active");
  };
  $("lobbyAddCompBtn").onclick = async () => {
    const n = $("lobbyCompName").value.trim();
    if (!n) return;
    $("lobbyCompName").value = "";
    await addLocalCompanion(n, state.lobbyCompRole);
  };
  $("lobbyStartBtn").onclick = async () => {
    if (!state.isHost || !state.roomCode) return;
    await updateDoc(doc(db, "rooms", state.roomCode), {
      phase: "HIDING",
      phaseStartMs: Date.now(),
      pausedAtElapsedMs: 0,
      phaseRemainingSeconds: state.room.rules?.hideDurationSeconds || 300,
      winner: "NONE",
      paused: false,
      updatedAt: serverTimestamp()
    });
    speak("¡Empieza el tiempo para esconderse!");
  };

  // Game HUD
  $("gameVoiceBtn").onclick = () => {
    state.voiceEnabled = !state.voiceEnabled;
    localStorage.setItem("hl_voice", state.voiceEnabled ? "1" : "0");
    renderGame();
  };
  $("toggleBottomBtn").onclick = () => {
    state.bottomExpanded = !state.bottomExpanded;
    $("bottomPanel").classList.toggle("hidden", !state.bottomExpanded);
    $("toggleBottomBtn").textContent = state.bottomExpanded ? "▼ Ocultar panel" : "▲ Mostrar panel";
  };
  $("railShopBtn").onclick = openShopModal;
  $("closeShopBtn").onclick = () => $("shopModal").classList.add("hidden");
  $("railAlarmBtn").onclick = triggerAlarm;
  $("railCloneBtn").onclick = triggerMultiClone;
  $("openRosterBtn").onclick = openRosterModal;
  $("closeRosterBtn").onclick = () => $("rosterModal").classList.add("hidden");
  $("markSelfFoundBtn").onclick = () => {
    const me = activePlayer();
    if (me && confirm(`¿Confirmas que han encontrado a ${me.name}?`)) markFound(me, true);
  };
  $("mapZoomInBtn").onclick = () => state.map && state.map.zoomIn();
  $("mapZoomOutBtn").onclick = () => state.map && state.map.zoomOut();
  $("mapCenterBtn").onclick = () => {
    if (!state.map) return;
    const target = state.myFix
      ? [state.myFix.lat, state.myFix.lng]
      : state.room?.area ? [state.room.area.centerLat, state.room.area.centerLng] : null;
    if (target) state.map.setView(target, Math.max(16, state.map.getZoom()));
  };
  $("pauseBtn").onclick = async () => {
    if (!state.isHost || !state.room) return;
    const now = Date.now();
    if (!state.room.paused) {
      const elapsedMs = Math.max(0, now - (state.room.phaseStartMs || now));
      await updateDoc(doc(db, "rooms", state.roomCode), {
        paused: true,
        pausedAtElapsedMs: elapsedMs,
        updatedAt: serverTimestamp()
      });
    } else {
      const elapsedMs = state.room.pausedAtElapsedMs || 0;
      await updateDoc(doc(db, "rooms", state.roomCode), {
        paused: false,
        phaseStartMs: now - elapsedMs,
        pausedAtElapsedMs: 0,
        updatedAt: serverTimestamp()
      });
    }
  };
  $("finishBtn").onclick = async () => {
    if (!state.isHost) return;
    await updateDoc(doc(db, "rooms", state.roomCode), {
      phase: "FINISHED",
      revealActive: true,
      updatedAt: serverTimestamp()
    });
    $("rosterModal").classList.add("hidden");
  };
  $("rematchBtn").onclick = async () => {
    if (!state.isHost) return;
    const rules = state.room?.rules || {};
    await updateDoc(doc(db, "rooms", state.roomCode), {
      phase: "LOBBY",
      phaseStartMs: 0,
      pausedAtElapsedMs: 0,
      phaseRemainingSeconds: rules.hideDurationSeconds || 300,
      seekingElapsedSeconds: 0,
      shrinkProgress: 0,
      flashShrinkEnabled: false,
      flashShrinkTriggerAtSec: -1,
      flashShrinkBonusProgress: 0,
      invertedShrinkActive: false,
      stealthZonePresent: false,
      stealthZoneActive: false,
      stealthZoneRevealCycle: -1,
      radarBlackoutUntilMs: 0,
      shadowZoneUntilMs: 0,
      winner: "NONE",
      paused: false,
      revealActive: false,
      revealRemainingSeconds: 0,
      nextRevealInSeconds: rules.hideDurationSeconds || 300,
      updatedAt: serverTimestamp()
    });
    for (const c of state.coins) {
      await deleteDoc(doc(db, "rooms", state.roomCode, "coins", c.id)).catch(() => {});
    }
    for (const d of state.decoys) {
      if (d.ownerUid) await deleteDoc(doc(db, "rooms", state.roomCode, "decoyBursts", d.ownerUid)).catch(() => {});
    }
    for (const p of state.players) {
      await updateDoc(doc(db, "rooms", state.roomCode, "players", p.userId), {
        found: false,
        outOfZone: false,
        inStealthZone: false,
        multiCloneArmed: false,
        coins: 0,
        powerUpUsesLeft: rules.soundPowerUpEnabled ? Math.min(15, Math.max(0, rules.soundPowerUpUsesPerHunter ?? 2)) : 0,
        compassUsesLeft: rules.compassPowerUpEnabled ? Math.min(15, Math.max(0, rules.compassPowerUpUsesPerHunter ?? 2)) : 0,
        multiCloneUsesLeft: rules.multiCloneEnabled ? Math.min(5, Math.max(0, rules.multiCloneUsesPerHider ?? 1)) : 0,
        updatedAt: serverTimestamp()
      }).catch(() => {});
    }
  };
  $("finishedHomeBtn").onclick = () => leaveRoom(true);
  $("leaveGameBtn").onclick = () => {
    $("rosterModal").classList.add("hidden");
    leaveRoom(true);
  };

  // Chat
  const openChat = () => {
    state.chatOpen = true;
    state.unreadCount = 0;
    updateUnreadDots();
    $("chatModal").classList.remove("hidden");
    renderChat();
  };
  $("lobbyChatBtn").onclick = openChat;
  $("openChatBtn").onclick = openChat;
  $("closeChatBtn").onclick = () => {
    state.chatOpen = false;
    $("chatModal").classList.add("hidden");
  };
  $("chatTabGeneral").onclick = () => {
    state.chatChannel = "GENERAL";
    $("chatTabGeneral").classList.add("active");
    $("chatTabTeam").classList.remove("active");
    renderChat();
  };
  $("chatTabTeam").onclick = () => {
    state.chatChannel = "TEAM";
    $("chatTabTeam").classList.add("active");
    $("chatTabGeneral").classList.remove("active");
    renderChat();
  };
  $("chatRecordBtn").onclick = toggleVoiceRecord;
  $("chatSendBtn").onclick = sendChatText;
  $("chatInput").onkeydown = (e) => { if (e.key === "Enter") sendChatText(); };

  // Pre-fill ?code=12345 from QR links
  const qs = new URLSearchParams(location.search);
  const preCode = (qs.get("code") || "").replace(/\D/g, "").slice(0, 5);
  if (preCode) {
    $("joinCodeInput").value = preCode;
  }
}

applyTheme(state.theme);
bindEvents();

onAuthStateChanged(auth, (user) => {
  state.user = user;
  if (user) {
    if (!state.playerName && user.displayName) {
      state.playerName = user.displayName.slice(0, 24);
      $("playerNameInput").value = state.playerName;
    }
    $("homeUserEmail").textContent = user.email || user.displayName || "Conectado";
    const qs = new URLSearchParams(location.search);
    if ((qs.get("code") || "").replace(/\D/g, "").length === 5 && !state.roomCode) {
      showScreen("screenJoin");
    } else if (!state.roomCode) {
      showScreen("screenHome");
    }
  } else {
    clearSessionListeners();
    showScreen("screenAuth");
  }
});
