const { describe, it, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} = require("@firebase/rules-unit-testing");

const ROOM_CODE = "48291";
let testEnv;

function tsNow() {
  return new Date(Date.now() - 1000);
}

function validRoomData(hostUid, overrides = {}) {
  const now = tsNow();
  return {
    hostUid,
    memberUids: [hostUid],
    phase: "LOBBY",
    area: {
      type: "CIRCLE",
      label: "Centro Comercial",
      initialRadiusMeters: 350,
      finalRadiusMeters: 60,
    },
    rules: {
      hideDurationSeconds: 300,
      matchDurationSeconds: 1800,
      revealIntervalSeconds: 300,
      revealDurationSeconds: 30,
      soundPowerUpEnabled: true,
      soundPowerUpUsesPerHunter: 2,
      soundPowerUpUnlockAfterSeconds: 0,
      minPlayersPerTeam: 2,
      hunterSeparationEnabled: true,
      maxHunterSeparationMeters: 50,
      compassPowerUpEnabled: true,
      compassPowerUpUsesPerHunter: 2,
      compassDurationSeconds: 20,
      multiCloneEnabled: true,
      multiCloneUsesPerHider: 1,
      multiCloneUnlockAfterSeconds: 0,
      coinsShopEnabled: true,
    },
    phaseStartMs: 0,
    pausedAtElapsedMs: 0,
    phaseRemainingSeconds: 300,
    seekingElapsedSeconds: 0,
    revealActive: false,
    revealRemainingSeconds: 0,
    nextRevealInSeconds: 300,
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
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validPlayerData(uid, name, role, host = false) {
  const now = tsNow();
  return {
    userId: uid,
    name,
    role,
    host,
    found: false,
    outOfZone: false,
    powerUpUsesLeft: 2,
    compassUsesLeft: 2,
    multiCloneUsesLeft: 1,
    multiCloneArmed: false,
    inStealthZone: false,
    coins: 0,
    separatedFromHunters: false,
    maxHunterDistanceMeters: 0,
    createdAt: now,
    updatedAt: now,
  };
}

function validPositionData(uid, role, lat = 40.4168, lng = -3.7038, found = false, inStealthZone = false) {
  return {
    userId: uid,
    role,
    found,
    inStealthZone,
    lat,
    lng,
    accuracyMeters: 8.5,
    updatedAt: tsNow(),
  };
}

describe("Escondite GPS Firestore Rules", () => {
  before(async () => {
    const rules = fs.readFileSync("firestore.rules", "utf8");
    const hostPort = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
    testEnv = await initializeTestEnvironment({
      projectId: "demo-escondite-gps",
      firestore: {
        rules,
        host: hostPort[0],
        port: Number(hostPort[1]),
      },
    });
  });

  after(async () => {
    await testEnv.cleanup();
  });

  beforeEach(async () => {
    await testEnv.clearFirestore();
  });

  it("denies unauthenticated access to rooms and users", async () => {
    const unauth = testEnv.unauthenticatedContext().firestore();
    await assertFails(unauth.collection("rooms").doc(ROOM_CODE).get());
    await assertFails(unauth.collection("users").doc("u1").get());
  });

  it("allows host to create a 5-digit room and denies invalid room codes", async () => {
    const host = testEnv.authenticatedContext("host1").firestore();
    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("host1")));
    await assertFails(host.collection("rooms").doc("ABC12").set(validRoomData("host1")));
    await assertFails(host.collection("rooms").doc("1234").set(validRoomData("host1")));
  });

  it("allows new player to join in LOBBY and locks out new players after match starts", async () => {
    const host = testEnv.authenticatedContext("host1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();
    const late = testEnv.authenticatedContext("late1").firestore();

    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("host1")));
    await assertSucceeds(hider.collection("rooms").doc(ROOM_CODE).get());
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["host1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("players")
        .doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );

    // Start match
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        updatedAt: tsNow(),
      })
    );

    // Late newcomer must be rejected
    await assertFails(
      late.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["host1", "hider1", "late1"],
        updatedAt: tsNow(),
      })
    );
  });

  it("denies blanket room listing and allows member-scoped room listing", async () => {
    const host = testEnv.authenticatedContext("host1").firestore();
    const stranger = testEnv.authenticatedContext("stranger").firestore();
    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("host1")));

    await assertFails(stranger.collection("rooms").get());
    await assertSucceeds(
      host.collection("rooms").where("memberUids", "array-contains", "host1").get()
    );
  });

  it("enforces reveal-window privacy on hidden hider positions", async () => {
    const host = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();

    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      host
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("players")
        .doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("players")
        .doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );
    await assertSucceeds(
      hider
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("positions")
        .doc("hider1")
        .set(validPositionData("hider1", "HIDER"))
    );

    // Move to SEEKING with revealActive = false
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        revealActive: false,
        updatedAt: tsNow(),
      })
    );

    // Hunter cannot read hidden hider's coordinates while revealActive == false
    await assertFails(
      host.collection("rooms").doc(ROOM_CODE).collection("positions").doc("hider1").get()
    );
    await assertFails(host.collection("rooms").doc(ROOM_CODE).collection("positions").get());
    // Hider can always read their own position
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("positions").doc("hider1").get()
    );
    // Hunter can query hunter positions
    await assertSucceeds(
      host
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("positions")
        .where("role", "==", "HUNTER")
        .get()
    );

    // Reveal window activates -> hunter can read all positions
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        revealActive: true,
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).collection("positions").doc("hider1").get()
    );
    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).collection("positions").get());
  });

  it("isolates team chat and walkie-talkie voice bursts by team role", async () => {
    const hunter = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();

    await assertSucceeds(hunter.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      hunter
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("players")
        .doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("players")
        .doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );

    // Hider sends private TEAM message
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("messages").doc("m1").set({
        channel: "TEAM",
        team: "HIDER",
        type: "TEXT",
        senderUid: "hider1",
        senderName: "Marta",
        senderRole: "HIDER",
        text: "Estoy en la planta 2",
        audioDurationMs: 0,
        createdAt: tsNow(),
      })
    );

    // Hunter cannot read hider team message
    await assertFails(
      hunter.collection("rooms").doc(ROOM_CODE).collection("messages").doc("m1").get()
    );
    // Hider CAN query own team messages
    await assertSucceeds(
      hider
        .collection("rooms")
        .doc(ROOM_CODE)
        .collection("messages")
        .where("channel", "==", "TEAM")
        .where("team", "==", "HIDER")
        .get()
    );

    // General voice burst works for everyone in room
    const fakeBase64 = "A".repeat(128);
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("voiceBursts").doc("vb1").set({
        channel: "GENERAL",
        senderUid: "hider1",
        senderName: "Marta",
        senderRole: "HIDER",
        audioBase64: fakeBase64,
        durationMs: 1200,
        createdAt: tsNow(),
      })
    );
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).collection("voiceBursts").doc("vb1").get()
    );

    // Private team voice burst cannot be read by opposing team
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("voiceBursts").doc("vb2").set({
        channel: "TEAM",
        team: "HIDER",
        senderUid: "hider1",
        senderName: "Marta",
        senderRole: "HIDER",
        audioBase64: fakeBase64,
        durationMs: 1500,
        createdAt: tsNow(),
      })
    );
    await assertFails(
      hunter.collection("rooms").doc(ROOM_CODE).collection("voiceBursts").doc("vb2").get()
    );
  });

  it("allows member alarm trigger during SEEKING and rejects invalid payloads", async () => {
    const host = testEnv.authenticatedContext("hunter1").firestore();
    const h2 = testEnv.authenticatedContext("hunter2").firestore();

    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      h2.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hunter2"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        updatedAt: tsNow(),
      })
    );

    await assertSucceeds(
      h2.collection("rooms").doc(ROOM_CODE).update({
        lastAlarmId: 1001,
        lastAlarmBy: "Carlos",
        lastAlarmAtMs: 123456789,
        updatedAt: tsNow(),
      })
    );
    // Reject non-increasing alarmId
    await assertFails(
      h2.collection("rooms").doc(ROOM_CODE).update({
        lastAlarmId: 900,
        lastAlarmBy: "Carlos",
        lastAlarmAtMs: 123456790,
        updatedAt: tsNow(),
      })
    );
  });

  it("restricts /users/{userId} to owner only", async () => {
    const u1 = testEnv.authenticatedContext("u1").firestore();
    const u2 = testEnv.authenticatedContext("u2").firestore();
    const now = tsNow();
    await assertSucceeds(
      u1.collection("users").doc("u1").set({
        displayName: "Alex",
        createdAt: now,
        updatedAt: now,
      })
    );
    await assertFails(u2.collection("users").doc("u1").get());
    await assertFails(u1.collection("users").get());
  });

  it("enforces one-at-a-time walkie-talkie floor lock and team isolation", async () => {
    const hunter = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();

    await assertSucceeds(hunter.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).collection("players").doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("players").doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );

    const generalLockHider = hider.collection("rooms").doc(ROOM_CODE).collection("walkieState").doc("GENERAL");
    const generalLockHunter = hunter.collection("rooms").doc(ROOM_CODE).collection("walkieState").doc("GENERAL");

    // Hider acquires GENERAL floor lock
    await assertSucceeds(
      generalLockHider.set({
        channel: "GENERAL",
        speakerUid: "hider1",
        speakerName: "Marta",
        speakerRole: "HIDER",
        updatedAt: tsNow(),
      })
    );

    // Hunter CANNOT steal active lock while hider holds it (neither set nor update)
    await assertFails(
      generalLockHunter.update({
        channel: "GENERAL",
        speakerUid: "hunter1",
        speakerName: "Alex",
        speakerRole: "HUNTER",
        updatedAt: tsNow(),
      })
    );

    // Hider releases lock
    await assertSucceeds(
      generalLockHider.update({
        speakerUid: "",
        speakerName: "",
        updatedAt: tsNow(),
      })
    );

    // Now hunter CAN acquire the free lock
    await assertSucceeds(
      generalLockHunter.update({
        speakerUid: "hunter1",
        speakerName: "Alex",
        speakerRole: "HUNTER",
        updatedAt: tsNow(),
      })
    );

    // Simulate stale lock (>12s old) and verify hider CAN reclaim it
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await adminDb.collection("rooms").doc(ROOM_CODE).collection("walkieState").doc("GENERAL").update({
        updatedAt: new Date(Date.now() - 15000),
      });
    });
    await assertSucceeds(
      generalLockHider.update({
        speakerUid: "hider1",
        speakerName: "Marta",
        speakerRole: "HIDER",
        updatedAt: tsNow(),
      })
    );

    // Team lock privacy: hider creates TEAM_HIDER, hunter cannot read it
    const teamHiderLock = hider.collection("rooms").doc(ROOM_CODE).collection("walkieState").doc("TEAM_HIDER");
    await assertSucceeds(
      teamHiderLock.set({
        channel: "TEAM",
        team: "HIDER",
        speakerUid: "hider1",
        speakerName: "Marta",
        speakerRole: "HIDER",
        updatedAt: tsNow(),
      })
    );
    await assertFails(
      hunter.collection("rooms").doc(ROOM_CODE).collection("walkieState").doc("TEAM_HIDER").get()
    );
  });

  it("enforces proximity compass 2/3 match cutoff and reply privacy", async () => {
    const host = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();

    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).collection("players").doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("players").doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        seekingElapsedSeconds: 600,
        updatedAt: tsNow(),
      })
    );

    // Before 2/3 (600 < 1200): hunter CAN trigger compass
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        lastCompassId: 1001,
        lastCompassBy: "Alex",
        lastCompassUid: "hunter1",
        lastCompassLat: 40.4168,
        lastCompassLng: -3.7038,
        lastCompassExpiresAtMs: Date.now() + 20000,
        updatedAt: tsNow(),
      })
    );

    // Hider writes compass reply; hunter can read it
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("compassReplies").doc("1001_hider1").set({
        requestId: 1001,
        hiderUid: "hider1",
        bearingDeg: 132.5,
        distanceMeters: 48.2,
        createdAt: tsNow(),
      })
    );
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).collection("compassReplies").doc("1001_hider1").get()
    );

    // After 2/3 (1200 >= 1200): non-host hunter CANNOT trigger compass
    const hunter2 = testEnv.authenticatedContext("hunter2").firestore();
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1", "hunter2"],
        seekingElapsedSeconds: 1200,
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).collection("players").doc("hunter2")
        .set(validPlayerData("hunter2", "Luis", "HUNTER", false))
    );
    await assertFails(
      hunter2.collection("rooms").doc(ROOM_CODE).update({
        lastCompassId: 1002,
        lastCompassBy: "Luis",
        lastCompassUid: "hunter2",
        lastCompassLat: 40.4168,
        lastCompassLng: -3.7038,
        lastCompassExpiresAtMs: Date.now() + 20000,
        updatedAt: tsNow(),
      })
    );
  });

  it("hides hiders inside active stealth circle during radar reveal", async () => {
    const hunter = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();

    await assertSucceeds(hunter.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).collection("players").doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("players").doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("positions").doc("hider1")
        .set(validPositionData("hider1", "HIDER", 40.4168, -3.7038, false, true))
    );

    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        revealActive: true,
        stealthZonePresent: true,
        stealthZoneActive: true,
        stealthZoneLat: 40.4168,
        stealthZoneLng: -3.7038,
        stealthZoneRadiusMeters: 35,
        stealthZoneRevealCycle: 0,
        updatedAt: tsNow(),
      })
    );

    // Hunter CANNOT read stealth-shielded hider even while revealActive == true
    await assertFails(
      hunter.collection("rooms").doc(ROOM_CODE).collection("positions").doc("hider1").get()
    );
    // Hider can still read own position
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("positions").doc("hider1").get()
    );
    // Query filtered to inStealthZone == false succeeds
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).collection("positions")
        .where("inStealthZone", "==", false).get()
    );
  });

  it("controls GPS multi-clone decoy burst visibility for hunters", async () => {
    const hunter = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();

    await assertSucceeds(hunter.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).collection("players").doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("players").doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );

    const points = Array.from({ length: 10 }, (_, i) => ({
      lat: 40.4168 + i * 0.0002,
      lng: -3.7038 + i * 0.0002,
    }));

    // Armed for next radar (showNow=false, revealActive=false): hunter CANNOT peek yet
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("decoyBursts").doc("hider1").set({
        ownerUid: "hider1",
        ownerName: "Marta",
        armed: true,
        showNow: false,
        activeUntilMs: 0,
        points,
        updatedAt: tsNow(),
      })
    );
    await assertFails(
      hunter.collection("rooms").doc(ROOM_CODE).collection("decoyBursts").doc("hider1").get()
    );

    // When reveal opens, hunter CAN read armed decoys
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        revealActive: true,
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hunter.collection("rooms").doc(ROOM_CODE).collection("decoyBursts").doc("hider1").get()
    );

    // Hider can announce multi-clone trigger on room doc
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        lastMultiCloneId: 5001,
        lastMultiCloneAtMs: Date.now(),
        updatedAt: tsNow(),
      })
    );
  });

  it("controls map coin spawning, claiming, and tactical shop events", async () => {
    const host = testEnv.authenticatedContext("hunter1").firestore();
    const hider = testEnv.authenticatedContext("hider1").firestore();
    const stranger = testEnv.authenticatedContext("stranger").firestore();

    await assertSucceeds(host.collection("rooms").doc(ROOM_CODE).set(validRoomData("hunter1")));
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).collection("players").doc("hunter1")
        .set(validPlayerData("hunter1", "Alex", "HUNTER", true))
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        memberUids: ["hunter1", "hider1"],
        updatedAt: tsNow(),
      })
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("players").doc("hider1")
        .set(validPlayerData("hider1", "Marta", "HIDER", false))
    );
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).update({
        phase: "SEEKING",
        invertedShrinkActive: true,
        flashShrinkEnabled: true,
        flashShrinkTriggerAtSec: 300,
        updatedAt: tsNow(),
      })
    );

    const coinData = {
      lat: 40.4172,
      lng: -3.7042,
      value: 1,
      spawnedAtMs: Date.now(),
      createdAt: tsNow(),
    };
    // Non-host CANNOT spawn coins
    await assertFails(
      hider.collection("rooms").doc(ROOM_CODE).collection("coins").doc("c1").set(coinData)
    );
    // Host CAN spawn coins
    await assertSucceeds(
      host.collection("rooms").doc(ROOM_CODE).collection("coins").doc("c1").set(coinData)
    );
    // Stranger CANNOT read coins
    await assertFails(
      stranger.collection("rooms").doc(ROOM_CODE).collection("coins").doc("c1").get()
    );
    // Member CAN read and claim (delete) coin + increment own coins
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("coins").doc("c1").get()
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("coins").doc("c1").delete()
    );
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).collection("players").doc("hider1").update({
        coins: 2,
        updatedAt: tsNow(),
      })
    );

    // Member invokes shop event (e.g. Flash Shrink + Radar Blackout)
    await assertSucceeds(
      hider.collection("rooms").doc(ROOM_CODE).update({
        flashShrinkBonusProgress: 0.2,
        lastFlashShrinkId: 7001,
        lastFlashShrinkBy: "Marta",
        lastShopEventId: 7001,
        lastShopEventBy: "Marta",
        lastShopEventLabel: "Cierre Relámpago",
        updatedAt: tsNow(),
      })
    );
    // Reject decreasing flashShrinkBonusProgress from non-host
    await assertFails(
      hider.collection("rooms").doc(ROOM_CODE).update({
        flashShrinkBonusProgress: 0.05,
        lastShopEventId: 7002,
        lastShopEventBy: "Marta",
        lastShopEventLabel: "Hack",
        updatedAt: tsNow(),
      })
    );
  });
});
