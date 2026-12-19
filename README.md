# LogHub — Log Suite Auto-Updater & Launcher

Central Android updater, integrity verifier, and launcher for the **Log Suite** (12 apps: LogHub + 11 managed domain apps):
- **VoltLog** (`com.voltlog.battery`) — 100% offline battery telemetry & charger lab (`0 INTERNET`)
- **WiCellLog** (`com.wicelllog.analyzer`) — Wi-Fi, cellular RF & LAN analyzer
- **VektorLog** (`com.vektorlog.gps`) — offline tactical GPS & GNSS logger
- **FlightLog** (`com.flightlog.aviation`) — offline in-flight cockpit, 3D planet globe & personal flight passport
- **VitalLog** (`com.vitallog.health`) — 100% offline biometrics, HRV recovery & encrypted medical vault (`0 INTERNET`)
- **MacroLog** (`com.macrolog.nutrition`) — 100% offline nutrition, macro tracker & barcode food diary (`0 INTERNET`)
- **LedgerLog** (`com.ledgerlog.finance`) — 100% offline personal finance, budgets & encrypted expense ledger (`0 INTERNET`)
- **SonicLog** (`com.soniclog.acoustics`) — 100% offline SPL sound meter, FFT spectrum & acoustic analyzer (`0 INTERNET`)
- **OrbitLog** (`com.orbitlog.cosmos`) — satellite pass tracker, sky map & space weather observatory
- **GridLog** (`com.gridlog.energy`) — electricity tariffs, grid carbon intensity & energy planner
- **LatviaLog** (`com.latvialog.heritage`) — 100% offline Latvian traditions, historic churches, castles & heritage passport (`0 INTERNET`)
- **LogHub** (`com.loghub.suite`) — self-updating hub for all suite apps

## Why a Shared Hub App?
1. **Zero-internet suite apps stay 100% offline:** `VoltLog`, `VitalLog`, `MacroLog`, `LedgerLog`, `SonicLog`, and `LatviaLog` have zero `INTERNET` permission.
2. **Play-Store-clean core apps:** none of the 11 managed Log Suite apps needs `REQUEST_INSTALL_PACKAGES`.
3. **True silent auto-updates on Android 12–16:** when suite apps are first installed through **LogHub**, Android recognizes LogHub as their *installer of record* (`UPDATE_PACKAGES_WITHOUT_USER_ACTION` + `setRequestUpdateOwnership(true)`). Future background checks via `WorkManager` can update all installed managed apps automatically without confirmation prompts, while batch updates serialize PackageInstaller sessions cleanly.
4. **Zero GitHub API rate-limit issues:** LogHub reads each repo's `releases/latest/download/update.json` directly over HTTPS with bounded concurrency (falling back to the GitHub Releases API only when `update.json` isn't present yet or an explicit channel override is requested, and treating HTTP 404 on brand-new repos calmly as "Not released yet").
5. **Security & Data Safety:** verifies APK `SHA-256` checksums and pre-checks APK signing certificates against the installed app *before* committing, warning you before a key change could fail an in-place update, and immediately cleans staged cache APKs after session commit.

## Calling LogHub from Suite Apps
Any of the managed suite apps (including zero-internet apps) can open LogHub directly via:
```kotlin
Intent("com.loghub.suite.ACTION_CHECK_UPDATES").apply {
    putExtra("extra_package_id", context.packageName)
    putExtra("extra_auto_check", true)
}
```

## Permanent Release Keystore Setup (Recommended Once)
To ensure smooth in-place updates forever (without losing Room SQLite data), generate one permanent release keystore and add the 4 secrets to all 12 GitHub repositories (`VoltLog`, `WiCellLog`, `VektorLog`, `FlightLog`, `VitalLog`, `MacroLog`, `LedgerLog`, `SonicLog`, `OrbitLog`, `GridLog`, `LatviaLog`, `LogHub`):
```bash
chmod +x scripts/generate-release-keystore.sh
./scripts/generate-release-keystore.sh ~/logsuite-release.jks
```
Set `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` in each repository's **Settings → Secrets and variables → Actions**.

## Local Build & Verification
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon
```
