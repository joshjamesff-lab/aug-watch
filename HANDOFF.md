# MarshalWatch / Tactical Launcher — Engineering Handoff

- **Date:** 28 Nov 2026
- **Owner:** Josh
- **Phase:** Phase 4 (code & on-device smoke testing) in progress; Phases 1–3 complete and approved
- **Device under test:** Samsung Galaxy Watch4 SM-R860 (40mm) / SM-R870 (44mm), Android 16 (SDK 36) / One UI Watch 5, callsign `WEAROS-7909`, team Orange
- **OpenTAKServer (NUC):** `192.168.0.101`, DNS `augtak.duckdns.org`, SSL port `8089`
- **Build & ADB host:** NUC (`~/android-build/tactical-launcher/`, JDK 21 + Android SDK 36; wireless ADB driven from NUC because macOS Local Network privacy blocks Mac `adb`)
- **License:** GPL-3.0 (links WearTAK's GPL plugin SDK)

## Architecture Summary
- `:shared-cot-protocol` — Pure JVM CoT models, parser, builder, classifier, chat grammar, geo, protobuf codec (31/31 unit tests passing).
- `:weartak-plugin-bridge` — WearTAK plugin service (`PLUGIN_SERVICE` + `CATEGORY_DEFAULT`), Binder IPC (API v3 confirmed on device), `WearTakLauncher` explicit intents.
- `:wear-launcher` — APK 1 (`net.marshalwatch.launcher`, debug `.dev`), `:svc` foreground service (`health|specialUse`), engine (SOS controller, outbox, alert/squad stores, link health, fall detection), Compose UI, complication providers, smoke tests T1–T8 (15/15 engine tests passing).
- `:watchface` — APK 2, resource-only Watch Face Format v1 (`res/raw/watchface.xml`).

## Six Nov 28 Fixes Captured in Baseline Commit
1. `weartak-plugin-bridge/src/main/AndroidManifest.xml` — Added `android.intent.category.DEFAULT` to `PLUGIN_SERVICE` intent-filter (WearTAK queries with `MATCH_DEFAULT_ONLY`).
2. `watchface/src/main/res/raw/watchface.xml` — Fixed all 6 `DefaultProviderPolicy` default types so the face is selectable.
3. `watchface/src/main/res/raw/watchface.xml` — Changed `TimeText` format from `HH:mm` to `hh:mm` with `hourFormat="24"`.
4. `wear-launcher/src/debug/java/net/marshalwatch/launcher/smoke/SmokeTests.kt` — Fixed `t6ScreenOff()` to count screen-off via `ACTION_SCREEN_ON`/`ACTION_SCREEN_OFF` broadcasts.
5. `wear-launcher/src/main/java/net/marshalwatch/launcher/svc/engine/Engine.kt` — Local `val` copies for cross-module `d.lat`/`d.lon` smart-cast fix.
6. `wear-launcher/src/main/java/net/marshalwatch/launcher/ui/dial/RadialDialScreen.kt` — Resolved `DrawScope.size` shadowing (`this.size.minDimension`).

## Smoke Test Status (28 Nov 2026)
| Test | Status | Notes |
| --- | --- | --- |
| T1 Plugin + PLI | Partial | Binds API v3 (`WEAROS-7909`), needs OTS enrollment for inbound PLI |
| T2 Chat send | Pending | Blocked on OTS enrollment (`MW SMOKE T2 ...` not seen on Gray Knight) |
| T3 Drop marker | Pending | Blocked on OTS enrollment (`SMOKE RV` not seen on Gray Knight) |
| T4 Raise alert | PASS (watch) | Re-verify end-to-end after OTS enrollment |
| T5 Heart rate | PASS | 79 bpm in 14 s (with `ACTIVITY_RECOGNITION` revoked on WearTAK for skin-temp crash workaround) |
| T6 FGS 10 min | PASS | Screen off 98%, longest Doze tick gap 53 s |
| T7 Double-press Home | PASS | Settings → Buttons and gestures → Double press Home key → Marshal |
| T8 WFF complications | PASS | Squad, Target, HR active; Alert & Link slots still need manual assignment in Customise |

## Open Queue
1. **Enroll watch on OTS** (`augtak.duckdns.org` / `192.168.0.101`, port `8089` SSL) or import an OTS data package, then re-run T1–T4 and confirm on Gray Knight.
2. **Background activity launch (BAL)** — Ensure `SYSTEM_ALERT_WINDOW` + `USE_FULL_SCREEN_INTENT` appops are granted on device, route foreground UI launches through `MainActivity`, and fall back to notifications when BAL isn't available.
3. **Assign Alert + Link watchface slots** on Josh's watch (long-press face → Customise).
4. **Remaining verify-on-device checks** — Marker `markerId`/type (T3), `alertApiEmitsCot` (T4), `Transport.fromSource`, Back long-press 1.5 s on One UI Watch 5, WFF ambient OPR, `setAlarmClock()` 60 s mid-alert safety net.
5. **Provision watches #2 & #3** (SM-R860 #2, SM-R870): pair to marshal's phone first (re-pairing wipes watch), run `watch4-kit`, revoke WearTAK `ACTIVITY_RECOGNITION`, grant `SYSTEM_ALERT_WINDOW` + `USE_FULL_SCREEN_INTENT` appops, install both APKs, set double-press Home, select face, enroll on OTS.
