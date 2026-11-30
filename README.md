# MarshalWatch (`aug-watch`)

> **A glove-friendly tactical quick-action layer, WearTAK plugin, and always-on Watch Face Format face for the Samsung Galaxy Watch 4 — built for safety marshals running ATAK-CIV.**

![MarshalWatch Overview](docs/images/marshalwatch-overview.jpg)

---

## What is MarshalWatch?

In live field trials, safety marshals carry an Android phone running **ATAK-CIV** (the brain of the operation) paired over Bluetooth to a **Samsung Galaxy Watch 4**. Fumbling with tiny watch menus while wearing gloves or in the rain is slow and error-prone.

**MarshalWatch** solves this by sitting directly on top of **WearTAK** as a native WearTAK Plugin (API v3) and full-screen soft launcher:

- **No-look, glove-friendly actions:** A 6-sector (`6 × 60°`) radial dial around a central **SOS** hold button — no physical rotating bezel required.
- **Full-shift battery life:** Designed around the 40 mm Galaxy Watch 4 (~210 mAh usable) to survive a **14–17 hour patrol shift**. Watch GPS stays off when tethered (the phone supplies position via WearTAK Companion), and the custom Watch Face Format (WFF) face keeps Always-On Display power draw under 5% OPR.
- **No custom phone app needed:** WearTAK owns the TAK/CoT stack (server link, PLI, map, chat). MarshalWatch plugs into it over Android Binder IPC and sends 100% standard Cursor-on-Target (CoT) / GeoChat messages.
- **Day & Red Night modes:** Instant toggle between high-contrast daylight and low-lumen red night palettes (window brightness floored to `0.01`).

---

## Field Controls & Quick Reference

![MarshalWatch Controls and Canned Comms Quick Reference](docs/images/controls-quick-reference.jpg)

### Hardware Buttons (Samsung Galaxy Watch 4 — One UI Watch 5)
Because the standard 40 mm / 44 mm Galaxy Watch 4 has no physical rotating bezel (and touch bezels fail when gloved or wet), every critical action is tap- or button-reachable:

| Input | Action |
| --- | --- |
| **Double-Press Home** | Launch MarshalWatch from anywhere / toggle between Squad View (`S0`) and Radial Dial (`S1`) |
| **Back (Short Press)** | Go up one screen (from `S0`, returns to the watch face while keeping the foreground service active) |
| **Back (Hold 1.5 s)** | Jump straight to the SOS Arm screen (fallback: centre SOS button on the radial dial) |

### 6-Sector Radial Dial (`S1`)
Fixed clock positions for muscle memory — touch-up inside the same sector confirms, or slide off to abort with gloves:

| Clock Position | Sector | Function |
| --- | --- | --- |
| **12 o'clock** | `COMMS` | Send one of 7 canned radio messages (`CEASE FIRE` is instant; all others have a 3 s undo window) |
| **2 o'clock** | `WAYPT` | Drop a tagged waypoint marker on ATAK at your current position |
| **4 o'clock** | `CHECK` | Send `CHECK-IN OK` (or respond to a Check-In roll call) |
| **6 o'clock** | `SQUAD` | Squad bearing & distance view / pin a teammate or alert to navigate |
| **8 o'clock** | `MODE` | Toggle **Day** ↔ **Red Night** palette |
| **10 o'clock** | `WEARTAK` | Jump directly into WearTAK (Map / Chat / Main) |
| **Centre** | **SOS** | **Hold 3 s** → 5 s cancel countdown → fires SOS over chat + raw CoT + opens WearTAK SOS screen |

### Canned Comms Grammar
| Message | Send Behavior | Raises Alert on Peer Watches |
| --- | --- | --- |
| `CEASE FIRE` | **Instant** (no undo delay) | Yes — full-screen takeover |
| `NEED MEDIC` | 3 s undo | Yes — high-priority alert |
| `NEED BACKUP` | 3 s undo | Yes — high-priority alert |
| `ON POSITION` | 3 s undo | No (chat log) |
| `MOVING` | 3 s undo | No (chat log) |
| `ALL CLEAR` | 3 s undo | No (chat log) |
| `RTB` | 3 s undo | No (chat log) |

---

## System Architecture

![MarshalWatch System Architecture](docs/images/architecture-flow.jpg)

### How SOS & Man-Down Work
MarshalWatch layers multiple CoT paths so emergencies get through whether the watch is tethered over Bluetooth to ATAK-CIV or connected directly to OpenTAKServer:

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> COUNTDOWN : Manual Hold 3s (5s timer)\nor Fall Detect Man-Down (20s timer)
    COUNTDOWN --> IDLE : Marshal taps Cancel
    COUNTDOWN --> QUEUED : Timer expires\n(enqueues Chat + Raw CoT b-a-o-tbl\n+ WearTAK SOS screen if tethered)
    QUEUED --> SENT : Outbound echo seen\nor Server echo on live link
    QUEUED --> DELIVERED : ACK from CONTROL\nor ACK #id from peer
    SENT --> DELIVERED : ACK from CONTROL\nor ACK #id from peer
    QUEUED --> CANCELLING : Hold Cancel SOS (2s)
    SENT --> CANCELLING : Hold Cancel SOS (2s)
    DELIVERED --> CANCELLING : Hold Cancel SOS (2s)
    CANCELLING --> IDLE : Cancel CoT/Chat sent\n(or 10 min give-up)
```

- **Mid-alert crash resilience:** Active SOS state is persisted to protobuf (`sos.pb`) on every transition, backed by a 60 s `AlarmManager.setAlarmClock()` safety net so `:svc` recovers even if killed during an unacknowledged alert.
- **Why not a `CATEGORY_HOME` replacement?** Samsung One UI Watch reasserts Samsung Home after reboot. MarshalWatch uses a **soft launcher** pattern instead: full-screen foreground app + Wear OS Ongoing Activity + Double-Press Home binding + native Watch Face Format watch face.

### Repository & Gradle Module Map

| Module | Artifact / Output | Responsibility |
| --- | --- | --- |
| [`:shared-cot-protocol`](shared-cot-protocol/) | Pure JVM library | CoT XML parser/builder (`b-a-o-tbl`, `b-a-o-can`, GeoChat, PLI), chat grammar, spherical geo math, protobuf IPC codecs. Tested directly on JVM. |
| [`:weartak-plugin-bridge`](weartak-plugin-bridge/) | Android library | WearTAK Plugin Service (`PLUGIN_SERVICE` + `CATEGORY_DEFAULT`), Binder IPC (API v3), explicit WearTAK Activity launcher with Android 14–16 BAL guards. |
| [`:wear-launcher`](wear-launcher/) | **APK 1** (`net.marshalwatch.launcher`) | Two-process Wear OS app: Compose UI process + `:svc` foreground service (`health\|specialUse`), SOS/Outbox/Squad/Alert engine, HR & fall monitors, complication data providers, debug smoke suite (T1–T8). |
| [`:watchface`](watchface/) | **APK 2** (`net.marshalwatch.watchface`) | Pure resource-only **Watch Face Format v1** (`res/raw/watchface.xml`, `hasCode=false`, zero `.dex` files in release) with 5 tactical complication slots (`Alert`, `Squad`, `Target`, `HR`, `Link`). |
| [`smoke/`](smoke/) | Shell runner | On-device integration smoke-test runner (`./smoke/run-smoke.sh`) for T1–T8. |

---

## Deploying to a Samsung Galaxy Watch 4

Pre-built, fleet-signed release APKs and AABs are published on the [**Releases**](../../releases) page.

### 1. Prerequisites on the Watch
1. Pair the Galaxy Watch 4 to its marshal's Android phone **first** (re-pairing later factory-resets the watch).
2. Install **WearTAK** (`com.aitech.weartak_civ`) on the watch and **ATAK-CIV + WearTAK Companion** on the phone.
3. Enable Wireless Debugging on the watch:
   - `Settings → About watch → Software → tap Software version 5×`
   - `Settings → Developer options → ADB debugging` + `Wireless debugging`
   - Set `Settings → Connections → Wi-Fi → Always on` during setup so ADB doesn't drop when the screen turns off.

### 2. Sideload & Grant Required Permissions / AppOps
```bash
# Connect to the watch over Wi-Fi ADB
adb connect <watch-ip>:<port>

# Install both signed release APKs
adb install -r wear-launcher-release.apk
adb install -r watchface-release.apk

# Grant runtime permissions, Doze allowlist, and Android 14-16 BAL/FSI appops
PKG=net.marshalwatch.launcher
for p in android.permission.BODY_SENSORS \
         android.permission.health.READ_HEART_RATE \
         android.permission.ACTIVITY_RECOGNITION \
         android.permission.POST_NOTIFICATIONS; do
  adb shell pm grant "$PKG" "$p" 2>/dev/null || true
done
adb shell dumpsys deviceidle whitelist +"$PKG"
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb shell appops set "$PKG" USE_FULL_SCREEN_INTENT allow

# Galaxy Watch 4 WearTAK crash workaround:
# WearTAK's SkinTempService crashes on Watch4 (no skin-temp sensor) when ACTIVITY_RECOGNITION is granted.
# Revoking it prevents the crash while keeping heart-rate monitoring working.
adb shell pm revoke com.aitech.weartak_civ android.permission.ACTIVITY_RECOGNITION

# Launch MarshalWatch
adb shell am start -n net.marshalwatch.launcher/.ui.MainActivity
```

### 3. On-Watch Final Steps
1. **Bind Double-Press Home:** `Settings → Buttons and gestures → Double press Home key → Marshal`
2. **Activate Watch Face:** Long-press the current watch face → select **Marshal** → tap **Customise** to confirm slots (`Alert`, `Squad`, `Target`, `HR`, `Link`).
3. **Enroll on OpenTAKServer (if direct-connecting):** In WearTAK → Server Settings → Add Server (Enroll) → enter your OTS host, port `8089` (SSL), and credentials.

---

## Building & Signing From Source

### Requirements
- **JDK 21**
- **Android SDK 36** (`platforms;android-36`, `build-tools;36.0.0`, `platform-tools`)
- Gradle Wrapper `8.14.3` (included)

### Build & Run Unit Tests
```bash
# Run all JVM unit tests (CoT protocol + SOS/Outbox engine)
./gradlew test

# Build debug APKs (uses .dev suffix so debug installs don't disturb release cert pinning)
./gradlew assembleDebug

# Build R8-minified release APKs and Android App Bundles (.aab)
./gradlew assembleRelease bundleRelease
```

### Release Signing Configuration
Release builds read signing credentials from a gitignored `keystore.properties` file in the repo root (or `MW_STORE_FILE`, `MW_STORE_PASSWORD`, `MW_KEY_ALIAS`, `MW_KEY_PASSWORD` environment variables):

```properties
storeFile=/path/to/marshalwatch-fleet.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=marshalwatch
keyPassword=YOUR_KEY_PASSWORD
```

> **Important:** Never commit `keystore.properties` or `*.jks` files to Git, and **never rotate your fleet signing key** once deployed across watches.

---

## Verification & Smoke Test Status

On-device verification run on Galaxy Watch 4 (One UI Watch 5 / Android 16 SDK 36):

| Test | Scope | Status |
| --- | --- | --- |
| **Unit Tests** | CoT parser/builder/classifier, chat grammar, geo, protobuf IPC, SOS & outbox state machine | **PASS** |
| **Release Build** | R8-minified `wear-launcher-release.apk` (3.4 MB), zero-dex WFF `watchface-release.apk` (15 KB), signed `.aab` bundles, `lintVitalRelease` | **PASS** |
| **T1** | WearTAK Plugin binding (API v3) + inbound PLI | **Partial** (binds API v3; awaiting OTS cert enrollment for inbound PLI) |
| **T2 / T3** | End-to-end GeoChat send & Waypoint marker drop | **Pending** (blocked on watch OTS enrollment) |
| **T4** | Raise alert on watch | **PASS** (watch side; re-confirm end-to-end after OTS enrollment) |
| **T5** | Passive Heart Rate without Samsung Health | **PASS** (79 bpm in 14 s) |
| **T6** | Foreground service 10 min screen-off / Doze survival | **PASS** (98% screen-off, max tick gap 53 s) |
| **T7** | Double-press Home launch | **PASS** |
| **T8** | Watch Face Format complications & rendering | **PASS** |

See [HANDOFF.md](HANDOFF.md) for the full engineering log, known quirks, and remaining field verification checklist.

---

## License

This project is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE) for details. This aligns with WearTAK's GPL-3.0 plugin SDK.
