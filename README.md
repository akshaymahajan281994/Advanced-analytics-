# NSE Pulse — NSE EMA Scanner

Android app for read-only NSE market scanning using Upstox market-data APIs.

## Current capabilities
- NSE index and universe scans, including Nifty 50/100/200/500, sector indices, Midcap 150, Smallcap 250 and All NSE equities.
- Daily, weekly and monthly completed-candle scans with EMA 20/50/200, trend signals, Golden Cross and Death Cross detection.
- Relative volume, candle strength, breakout checks and multi-timeframe stock-strength scoring.
- Live LTP refresh, saved watchlist and index-wise top five gainers/losers for each cached universe.
- Encrypted Upstox access-token storage using Android Keystore.
- Scheduled background refresh and EMA crossover notifications.
- Read-only market data only; no order placement.

## Appearance
- 18 coordinated colour palettes, each with dedicated Light and Dark colour tokens.
- Default palette: Ivory Forest. Palette and mode selections persist locally.
- The native programmatic UI consumes semantic palette tokens directly; no Material Components dependency or XML theme overlay is required.

## Build artifacts
GitHub Actions always builds a debug APK. If persistent release-signing secrets are configured, it also builds and uploads a signed release APK.

## Configure persistent release signing (one time)
A stable signing identity is required to install future APK updates over an existing installation without uninstalling it. Uninstalling the app deletes its local preferences, cached scans and Android Keystore token key.

1. Generate a private Android upload/release keystore on a trusted computer. Keep a secure offline backup; never commit the keystore or passwords to this repository.
2. Base64-encode the keystore file (Linux/macOS: `base64 -w 0 nse-pulse-release.jks`; macOS may use `base64 nse-pulse-release.jks | tr -d '\\n'`).
3. In GitHub, open **Settings → Secrets and variables → Actions → New repository secret**.
4. Add these four secrets:
   - `ANDROID_KEYSTORE_BASE64`: base64 text of the keystore file.
   - `ANDROID_KEYSTORE_PASSWORD`: keystore password.
   - `ANDROID_KEY_ALIAS`: key alias.
   - `ANDROID_KEY_PASSWORD`: key password.
5. Push a commit or manually run the **Build NSE EMA Scanner APK** workflow. Download `nse-pulse-signed-release-apk` for future updates. Keep using this signed release APK for every subsequent update; do not switch back to debug APKs.

The GitHub connection used for code changes cannot create repository secrets. Until the four secrets are added, only the debug APK is produced.

## Local data and updates
- App preferences and scan caches are stored locally on the device.
- The Upstox token is encrypted with a key held in Android Keystore.
- Installing an APK update signed with the same key and retaining the same application ID preserves app data.
- Uninstalling the app, clearing app storage, or changing signing identity can remove access to local data. Back up important settings and keep the Upstox token available before reinstalling.

## API
Historical and live quote data are provided by Upstox. Availability, rate limits and token expiry are controlled by the provider.
