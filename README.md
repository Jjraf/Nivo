# Ski Tracker (working name)

A personal Android ski tracker. **Keep this repo private.**

## Updates

1. Every push to `main` runs **Actions → Build Ski Tracker**, which builds a signed APK and publishes it as release `v1.0.<build number>`.
2. The app checks the latest release when it opens and offers to install a newer one.
3. It reads releases with a read-only, fine-grained GitHub token (this repo, Contents: read), pasted once in the app.

Put `[draft]` in a commit message to build a hidden draft release that phones don't see until it's published.

## Signing

Builds use one permanent key, stored only as the repo secrets `SKI_KEYSTORE_B64` and `SKI_KEY_PASSWORD`.
Keep a backup: without it, a new version can't install over the old one.

Kotlin + Jetpack Compose, minSdk 26, package id `com.jjraf.ski` (never change it).
