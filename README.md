<div align="center">
  <img src="app/src/main/res/drawable-nodpi/ic_app_logo.png" width="88" alt="ZukaTune Logo" />
  <h1>ZukaTune</h1>
  <p>YouTube Music player for Android with time-synced lyrics, Furigana, Romaji, Indonesian translations, and offline playback.</p>

  <p>
    <img src="https://img.shields.io/badge/Android-v2.3.5-FF5A5F?style=flat-square&logo=android&logoColor=white" alt="Android v2.3.5" />
    <img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.0.21" />
    <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
    <img src="https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-3DDC84?style=flat-square" alt="Min SDK 24" />
  </p>
</div>

## Download Android v2.3.5

Pick the APK that matches your device architecture (`versionCode = 8`, target SDK 35):

| Variant | Size | Notes | Download |
|---|---|---|---|
| `arm64-v8a` | 3.71 MB | Recommended for modern 64-bit Android devices | [Download APK](release/ZukaTune-v2.3.5-arm64-v8a-release.apk) |
| `armeabi-v7a` | 3.70 MB | For older 32-bit Android devices | [Download APK](release/ZukaTune-v2.3.5-armeabi-v7a-release.apk) |
| `universal` | 3.76 MB | Works across all CPU architectures | [Download APK](release/ZukaTune-v2.3.5-universal-release.apk) |

- SHA-256 checksums: [release/SHA256SUMS-v2.3.5.txt](release/SHA256SUMS-v2.3.5.txt)
- Release notes: [release/RELEASE_NOTES.md](release/RELEASE_NOTES.md)
- Signing note: Release APKs are signed with the default Gradle debug key (no dedicated release keystore yet).

## Features

- **Unified Instant Search & Responsive Edge-to-Edge UI:** `InnerTubeClient.searchUnified` surfaces artists, albums, singles/EPs, and songs together with instant filter chips (`Semua`, `Lagu`, `Artis`, `Album`, `Single & EP`) and in-place `AlbumTracksBottomSheet` playback, paired with safe `WindowInsets` (`navigationBarsPadding`, `imePadding`, `displayCutout`), wide-screen `NavigationRail`, and adaptive 2-column `PlayerScreen` layouts.
- **YouTube Music Playback & Auto-Radio:** `StreamResolver` resolves audio streams with multi-client fallback (`VISIONOS`, `ANDROID_VR`, `IOS`, `TV_EMBEDDED`, and NewPipe), streams in chunks via `ChunkedStreamSession`, and builds auto-radio queues in `RadioQueueEngine` using genre guardrails and anti-drift scoring.
- **Google Account & YT Music Sync:** Sign in with your Google account to sync Likes, YouTube Music playlists, and cross-device `FEmusic_history`, and report authenticated playback events (`stats/playback` and `stats/watchtime`) to your YT Music history and Recap.
- **Synced Lyrics, Furigana, Romaji & Translations:** Fetches lyrics across 3 providers in parallel with strict auto-lyrics eligibility checks (`LyricsQueryCleaner.checkAutoLyricsEligibility`, `LyricsMatcher`). `JapaneseRomajiEngine` processes Japanese lyrics in 5 layers (inline ateji, 106 poetic overrides, okurigana stem splitting, `NetEaseRomajiProvider` validation, and Google `dt=rm` fallback), alongside batch Indonesian translation, custom Kanji override editing, and per-song Sync Offset adjustment.
- **1-Line Notification Lyrics & Sharp Artwork:** `NotificationLyricsManager` and `NotificationLyricsFormatter` display live lyrics only for time-synced tracks, show Romaji exclusively for Japanese lines, and drop CPU wakeups when paused. `CoilBitmapLoader` center-crops artwork to 1:1 `512x512` and preloads upcoming track covers.
- **Offline Cache & Downloads:** The Offline tab surfaces fully cached tracks, configurable LRU cache limits run from 100 MB to 5 GB, Room stores lyrics and translations locally, and playlists or liked tracks download for offline playback.

## Module Structure

| Directory | Purpose |
|---|---|
| `:core` | Shared Kotlin engine: InnerTube client, parsers, `StreamResolver`, `ChunkedStreamSession`, `RadioQueueEngine`, lyrics providers, `JapaneseRomajiEngine`, `LyricsTranslator`, and `NotificationLyricsFormatter`. |
| `:app` | Android app built with Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, Room Database, and Coil. |
| `release/` | Latest release APKs (`v2.3.5`), SHA-256 checksums, and release notes. |

## Build from Source

### Prerequisites

- JDK 17
- Android SDK with API 35 platform
- A `local.properties` file at the project root pointing to your Android SDK (`sdk.dir=C\:\\path\\to\\Android\\Sdk`)

### Gradle Commands

Run Android unit tests:

```powershell
.\gradlew.bat :app:testDebugUnitTest --console=plain
```

Build Android release APKs (outputs to `app/build/outputs/apk/release/`):

```powershell
.\gradlew.bat :app:assembleRelease --console=plain
```

## Author

Designed by **Forby Zuka**.
