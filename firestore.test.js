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
    separatedFromHunters: false,
    maxHunterDistanceMeters: 0,
    createdAt: now,
    updatedAt: now,
  };
}

function validPositionData(uid, role, lat = 40.4168, lng = -3.7038, found = false) {
  return {
    userId: uid,
    role,
    found,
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
});
