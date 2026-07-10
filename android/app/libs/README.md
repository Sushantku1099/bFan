# android/app/libs

**Not needed for the bFan MVP.**

The MVP uses the **direct BroadLink LAN protocol** implemented in
`BroadLinkLocalProtocolManager.kt` (UDP + AES‑128‑CBC). There is **no BroadLink App
SDK dependency**, so there are **no AARs to drop in here** and no `broadlinkSdk`
flag to flip. `npx react-native run-android` builds and runs as‑is.

This folder is left in place only as a convenient location should you later choose to
add a first‑party native library that is delivered as an AAR.
