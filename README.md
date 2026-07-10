# bFan — Android MVP (React Native CLI + native BroadLink LAN bridge)

MVP scope (per brief): **Discover a BroadLink RM on Wi‑Fi → Pair (local auth) →
Learn only the Power button (IR *and* RF) → Replay Power successfully.** No
backend, login, schedule, cloud, or full remote UI yet. React Native drives
**only UI + state**; all BroadLink communication lives in a Kotlin native module
named **`BroadLinkNativeModule`**.

> ⚠️ **This is a code-complete scaffold, not a compiled APK.** It was authored in an
> environment without the Android SDK, so the native side has **not** been compiled
> or run on hardware. The React Native / TypeScript layer is type-checked. You must
> open it in Android Studio and run it on a **real phone + real RM4 Pro on 2.4 GHz
> Wi‑Fi** to validate (see *Hardware validation gate* below).

> 🔓 **No BroadLink App SDK, no licence, no JitPack, no cloud.** The MVP talks to the
> RM directly over the reverse-engineered **local BroadLink LAN protocol** (UDP +
> AES‑128‑CBC). There are **no external AARs to download** and **no `BROADLINK_LICENSE`**
> to set — `npx react-native run-android` builds and runs as‑is.

---

## 1. Prerequisites

- Android Studio (Hedgehog+), Android SDK 34+, a **real Android phone** (emulators
  cannot do Wi‑Fi LAN broadcast discovery or real RF — see warnings).
- A **BroadLink RM4 Pro** (IR + 433 MHz RF) on the **same 2.4 GHz Wi‑Fi** as the phone.
- Node 22+ for the RN toolchain (the RN CLI scaffold targets React Native 0.86).

## 2. Build & run (no SDK setup needed)

```bash
npm install                 # already done in this workspace
npx react-native run-android
```

That's it. There is no licence to paste and no AARs to fetch. The app builds against
plain React Native + the in‑tree local‑protocol implementation.

## 3. Native module contract (the 7 required methods)

Exposed from `BroadLinkNativeModule` (Kotlin) and bridged in
`src/broadlink/BroadLinkNative.ts`:

| Method | Args | Returns | Local protocol action |
|---|---|---|---|
| `initializeSdk()` | – | `Promise<void>` | prepare the local adapter + restore any paired device |
| `startDiscovery()` | – | `Promise<void>` | UDP broadcast scan on :80; emits `BroadLinkDeviceFound` events |
| `stopDiscovery()` | – | `Promise<void>` | stop the scan |
| `pairDevice(did)` | `did: string` | `Promise<{did,mac,pid,ip,controlId,controlKey}>` | local auth (cmd `0x65`) → id + AES key |
| `learnPowerIr()` | – | `Promise<{code,commandType,frequency,strategy}>` | enter IR study (`0x03`), poll capture (`0x04`) |
| `learnPowerRf()` | – | `Promise<{code,commandType,frequency,strategy}>` | RF sweep (`0x19`) → find freq (`0x1a`) → capture (`0x1b`) |
| `sendPowerCommand(code, commandType, frequency)` | `code:string`, `commandType:'IR'|'RF'`, `frequency:number` | `Promise<boolean>` | replay the learned Power command (`0x02`) |

Bonus helpers (local storage / diagnostics): `getStoredDeviceInfo`,
`getStoredPowerCommand`, `setStrategy('local'|'official')`, `debugKeyInfo`, `resetSetup`.

Discovery results arrive as React Native events, not return values:
```ts
import BroadLink, { broadLinkEmitter, DEVICE_FOUND_EVENT } from './src/broadlink/BroadLinkNative';
const sub = broadLinkEmitter.addListener(DEVICE_FOUND_EVENT, (d) => console.log(d.did, d.mac, d.pid, d.ip));
```

## 4. Architecture

```
React Native (UI + state)        Kotlin native module              BroadLink RM4 Pro
-------------------------        ---------------------              -----------------
src/screens/SetupFlow.tsx  ─▶  BroadLinkNativeModule.kt  ─▶  broadlink/local/BroadLinkLocalProtocolManager.kt
src/state/useBroadLink.ts        (7 @ReactMethod promises)        ├─ UDP discovery (broadcast :80)
src/broadlink/BroadLinkNative.ts                                 ├─ local auth / pairing (0x65)
                               BroadLinkAdapter (interface)       ├─ IR learn 0x03 / 0x04
                               ├─ LocalProtocolAdapter (ACTIVE)   ├─ RF sweep 0x19 / 0x1a / 0x1b
                               └─ OfficialSdkAdapter (reserved)   └─ send 0x02  ─▶  bFan fan
                                                                  (+ LocalDeviceStore.kt)
```

The manager (`broadlink/local/BroadLinkLocalProtocolManager.kt`) exposes granular
methods (authenticate, enterIrLearningMode, readLearnedIrCode, startRfFrequencySweep,
checkRfFrequency, enterRfLearningMode, readLearnedRfCode, sendIrCode, sendRfCode) that
`LocalProtocolAdapter` orchestrates into the higher-level learn/send flows.

The JS side **never** imports a BroadLink type — every result is flattened to a plain
map, and discovery devices are streamed via `Promise` / `sendEvent`.

### Adapter seam (per the brief)
- **`LocalProtocolAdapter`** — ACTIVE in the MVP. Wraps `BroadLinkLocalProtocolManager`,
  which speaks the raw BroadLink LAN protocol. No SDK, no licence, no cloud, no root.
- **`OfficialSdkAdapter`** — RESERVED for a possible future BroadLink App SDK
  integration; intentionally disabled (every method throws `ERR_NOT_SUPPORTED`).

## 5. The local protocol (what `BroadLinkLocalProtocolManager` does)

A faithful Kotlin port of the reverse‑engineered python‑broadlink protocol
(https://github.com/mjg59/python-broadlink):

- **AES‑128‑CBC**, IV `562e17996d093d28ddb3ba695a2e6f58` (constant).
- **Pre‑auth key** `097628343fe99e23765c1513accf8b02` (constant).
- **Packet checksum** = `(0xBEAF + sum of all bytes) & 0xFFFF`.
- **Discovery**: 48‑byte UDP broadcast to `255.255.255.255:80` (plus each subnet
  broadcast). Response carries `devtype` @0x34 and MAC @0x3a.
- **Pairing (local auth)**: command `0x65` → decrypted payload yields `controlId`
  @0..4 and the 16‑byte AES `controlKey` @4..20.
- **RM control**: command `0x6A` with sub‑commands `0x02` send, `0x03` enter IR
  learn, `0x04` read learned, `0x19` RF sweep, `0x1a` RF check‑freq, `0x1b` RF find.
- **RM4 framing**: the RM4 family uses the *rmminib* wire framing (2‑byte length
  prefix on the `0x6A` body, 16‑bit `p_len` on the response); older RM2 / RM‑mini
  use the *rmmini* framing. Framing is auto‑selected from `deviceType`.

The learned IR/RF code bytes are **self‑describing** (they embed the type byte,
repeat count and pulse data), so `learnPowerX()` returns the raw bytes and
`sendPowerCommand()` simply re‑sends them — no re‑encoding.

## 6. Local storage (per brief)

`LocalDeviceStore` (plain private `SharedPreferences`, no external dependency)
persists: **DID, MAC, PID, IP, controlId, controlKey** of the paired device, plus
the single **learned Power command** (code, type, frequency, repeatCount). On launch
the paired device is re‑hydrated so replay works without re‑pairing. (Swap to
Keystore‑backed `EncryptedSharedPreferences` later if you want the control key at rest
encrypted — the data model does not change.)

## 7. First‑objective flow (UI)

`src/screens/SetupFlow.tsx` is a minimal, single‑screen wizard:
**Initialize → Start Discovery → select device → Pair → Learn Power IR →
Learn Power RF → Send IR / Send RF.** A live log shows every step. This is the
*only* UI for now — full remote UI is intentionally deferred until the physical test
proves Power replay works.

## 8. Hardware validation gate

Before building the full remote UI, prove on **real RM4 Pro + real fan**:

1. `initializeSdk()` → resolves (no licence needed).
2. `startDiscovery()` → RM4 Pro appears within ~15 s (check logcat / UI log).
3. `pairDevice(did)` → returns `controlId` + `controlKey`.
4. `learnPowerIr()` → point the fan's original remote at the RM, press Power; returns a
   non‑empty `code`.
5. `learnPowerRf()` (if the fan remote is RF) → hold the button for the sweep, then
   press again; returns a `code` + `frequency` (~433.92 MHz).
6. `sendPowerCommand(code, 'IR'|'RF', frequency)` → **the fan actually powers on/off.**

### Known unknowns to verify / tune on hardware
- **RF framing/frequency**: the RF learn flow assumes the RM4 `0x19/0x1a/0x1b` sweep→
  capture sequence. Rolling‑code RF remotes **cannot** be learned. Fixed‑code 433 MHz
  fan remotes usually work.
- **`0xBEAF` checksum / IV / key**: all centralized constants in
  `BroadLinkLocalProtocolManager`. If a specific firmware rejects auth, re‑check the
  auth payload layout (80 bytes, `0x31`×16 at 0x04, `0x01` at 0x1e/0x2d, name at 0x30).
- **Network**: phone + RM must be on the **same 2.4 GHz LAN**; router guest‑network /
  AP isolation breaks discovery. Emulators **cannot** validate discovery — use a real phone.

## 9. Testing plan (from the bFan design doc, §25)

- *Unit (no hardware)*: data‑model + hook state transitions (add later).
- *Integration (RM4 Pro on same Wi‑Fi)*: init resolves; discovery <15 s; pairing
  returns valid id/key <5 s; IR learn captures non‑empty data; RF sweep finds
  ~433.92 MHz; learned replay moves the fan within 3 s.
- *End‑to‑end*: fresh setup → learn Power → fan responds; app restart → replay still works.

## 10. Deferred (explicitly out of MVP scope)

Backend, account/login, cloud control, schedule, full remote UI, Room DB for command
libraries, and multi‑device management. The `BroadLinkAdapter` seam is shaped so those
can be layered on without touching the React side.
