# LogHub — Log Suite Auto-Updater & Launcher

Central Android updater, integrity verifier, and launcher for the **Log Suite**:
- **VoltLog** (`com.voltlog.battery`) — 100% offline battery telemetry & charger lab
- **WiCellLog** (`com.wicelllog.analyzer`) — Wi-Fi, cellular RF & LAN analyzer
- **VektorLog** (`com.vektorlog.gps`) — offline tactical GPS & GNSS logger
- **FlightLog** (`com.flightlog.aviation`) — offline in-flight cockpit, 3D planet globe & personal flight passport
- **LogHub** (`com.loghub.suite`) — self-updating hub for all suite apps

## Why a Shared Hub App?
1. **VoltLog stays 100% offline** with zero `INTERNET` permission.
2. **Play-Store-clean core apps:** neither VoltLog, WiCellLog, nor VektorLog needs `REQUEST_INSTALL_PACKAGES`.
3. **True silent auto-updates on Android 12–16:** when VoltLog, WiCellLog, and VektorLog are first installed through **LogHub**, Android recognizes LogHub as their *installer of record* (`UPDATE_PACKAGES_WITHOUT_USER_ACTION` + `setRequestUpdateOwnership(true)`). Future background checks via `WorkManager` can update all three apps automatically without confirmation prompts.
4. **Zero GitHub API rate-limit issues:** LogHub reads each repo's `releases/latest/download/update.json` directly over HTTPS (falling back to the GitHub Releases API if `update.json` isn't present yet).
5. **Security & Data Safety:** verifies APK `SHA-256` checksums and pre-checks APK signing certificates against the installed app *before* committing, warning you before a key change could fail an in-place update.

## Calling LogHub from VoltLog / WiCellLog / VektorLog
Any of the three suite apps can open LogHub directly (without needing `INTERNET` permission!) via:
```kotlin
Intent("com.loghub.suite.ACTION_CHECK_UPDATES").apply {
    putExtra("extra_package_id", context.packageName)
    putExtra("extra_auto_check", true)
}
```

## Permanent Release Keystore Setup (Recommended Once)
To ensure smooth in-place updates forever (without losing Room SQLite data), generate one permanent release keystore and add the 4 secrets to all 4 GitHub repositories (`VoltLog`, `WiCellLog`, `VektorLog`, `LogHub`):
```bash
chmod +x scripts/generate-release-keystore.sh
./scripts/generate-release-keystore.sh ~/logsuite-release.jks
```
Set `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` in each repository's **Settings → Secrets and variables → Actions**.

## Local Build & Verification
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon
```
