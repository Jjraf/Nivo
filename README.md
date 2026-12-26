# Nivo

A personal Android ski tracker. **Keep this repo private.**

## What it does

- **Record:** GPS in a foreground service, once a second, with the screen off. Pause, resume and finish. If Android kills the app, opening it continues the recording.
- **Runs and lifts:** `Tracks.kt` splits a day by smoothed altitude. A 15 m reversal ends a run or lift. Raise `STATS_VERSION` in `Days.kt` when changing it.
- **Logbook:** season totals, then each day with stats, route, altitude and run list. GPX export.
- **Map:** Mapbox (dark, topo, satellite, 3D), token from the `MAPBOX_TOKEN` repo secret. Without it the app still records.
- **Satellite:** Sentinel-2 photos from EOxCloudless (free for non-commercial use). Mapbox satellite needs a card on the account.
- **Guide:** resort search (Nominatim), lifts and trails (Overpass, kept on the phone), snow forecast (Open-Meteo), offline map downloads.
- Recordings stay on the phone (`files/days/*.csv`). Uninstalling Nivo deletes them.

Not built yet: saved places and routes, trips, manual entries, friends.

## Testing

Push to the `phone-test` branch to run **Phone test**: it drives the app on an emulator and prints screenshots into the log.
Do this before pushing to `main`, which goes to phones.

## Updates

1. Every push to `main` runs **Actions → Build Nivo**, which builds a signed APK and publishes it as release `v1.0.<build number>`.
2. The app checks the latest release when it opens and offers to install a newer one.
3. It reads releases with a read-only, fine-grained GitHub token (this repo, Contents: read), pasted once in the app.

Put `[draft]` in a commit message to build a hidden draft release that phones don't see until it's published.

## Signing

Builds use one permanent key, stored only as the repo secrets `SKI_KEYSTORE_B64` and `SKI_KEY_PASSWORD`.
Keep a backup: without it, a new version can't install over the old one.

Kotlin + Jetpack Compose, minSdk 26, package id `com.jjraf.nivo` (never change it).
