# ZukaTune v2.3.5 - Release Notes (Android)

**Package:** `com.zukatune.app`
**Version:** `2.3.5` (`versionCode = 8`)
**Min / Target SDK:** Android 7.0 (API 24) / Android 15 (API 35)

## Yang Baru di v2.3.5

- **Identitas & Ikon Aplikasi `ZUKA` Baru:** Paket aplikasi `com.zukatune.app`, `ZukaTuneApp`, database `zukatune.db`, serta pembaruan seluruh aset ikon `ZUKA` meliputi `ic_app_logo.png`, adaptive icon (`ic_launcher_foreground.png`, latar `#151518` pada `ic_launcher_background.xml`, & `ic_launcher_monochrome.png`), legacy mipmap `mdpi`–`xxxhdpi`, fallback artwork `CoilBitmapLoader`, serta `web/icon.png` dan `DesktopIconGenerator`.
- **Pencarian Terpadu Instan (*Unified Search*):** `InnerTubeClient.searchUnified` dan `InnerTubeParsers.parseUnifiedSearch` menghadirkan hasil pencarian terpadu beserta filter chip `Semua`, `Lagu`, `Artis`, `Album`, dan `Single & EP`, pengayaan diskografi artis secara paralel, serta komponen bersama `AlbumCard` dan `AlbumTracksBottomSheet` di `HomeScreen` maupun `ArtistScreen`.
- **UI Responsif & Aman Inset Navigasi:** Penambahan `WindowInsets.safeDrawing`, `WindowInsets.displayCutout`, `navigationBarsPadding()`, dan `imePadding()` di `HomeScreen`, `PlayerScreen`, `LyricsScreen`, `ArtistScreen`, serta seluruh `ModalBottomSheet` (`AccountSettingsSheet`, `SongComponents`); dukungan `NavigationRail` pada layar lebar dan tata letak 2-kolom adaptif pada `PlayerScreen` (`BoxWithConstraints`) untuk mode landscape, split-screen, maupun floating window.
- **Validasi Kelayakan & Pencocokan Lirik Otomatis Lebih Ketat:** `LyricsQueryCleaner.checkAutoLyricsEligibility`, `LyricsMatcher`, dan `LyricsRepository` memfilter remix/edit tidak resmi agar lirik yang salah tidak terpasang otomatis, disertai migrasi Room `MIGRATION_3_4` (versi DB `4`) untuk membersihkan cache lirik otomatis lama sambil tetap menjaga lirik manual dan seluruh data pustaka pengguna.

## Verifikasi Build & Pengujian v2.3.5

- **Unit Test Offline Android (`.\gradlew.bat :app:testDebugUnitTest --console=plain`):** **91/91** unit test offline di **16** suite aktif (`17` suite XML total) lulus, `0` failure, `0` error (`1` live test dilewati tanpa `-DrunLiveTests=true`; durasi eksekusi suite `1,967 detik`).
- **Unit Test Desktop (`.\gradlew.bat :desktop:test --console=plain`):** **9/9** unit test di **4** suite (`DesktopApiServerTest`, `DesktopAudioCacheTest`, `DesktopDatabaseTest`, `DesktopGoogleLoginManagerTest`) lulus, `0` failure, `0` error (durasi eksekusi suite `8,777 detik`).
- **Release Build (`.\gradlew.bat :app:assembleRelease --console=plain`):** R8 minification & `lintVitalRelease` bersih (`BUILD SUCCESSFUL`).

## Artefak Rilis v2.3.5

Checksums: `SHA256SUMS-v2.3.5.txt`

| File | Ukuran | SHA-256 |
|---|---|---|
| ZukaTune-v2.3.5-arm64-v8a-release.apk | 3707461 | 70f128e73b471be56f43ee537e1643cc394dc6252965c79dedb09f6def5853d2 |
| ZukaTune-v2.3.5-armeabi-v7a-release.apk | 3704619 | 804f074f056ff3b956021e9af26436a8c6ba492b28ab1c5cc1d6d48f1ff97a65 |
| ZukaTune-v2.3.5-universal-release.apk | 3757534 | 950a08acf4d2cd4d1850d6f63caaec6b803ebc4199cbe422975df38eaa575bd2 |

Catatan: APK ditandatangani dengan debug key (belum ada keystore rilis).
