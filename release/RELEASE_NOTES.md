# ZukaTune v2.3.5 - Release Notes (Android)

**Package:** `com.zukatune.app`
**Version:** `2.3.5` (`versionCode = 8`)
**Min / Target SDK:** Android 7.0 (API 24) / Android 15 (API 35)

## Yang Baru di v2.3.5

- **Identitas & Ikon Aplikasi `ZUKA` Baru:** Paket aplikasi `com.zukatune.app`, `ZukaTuneApp`, database `zukatune.db`, serta pembaruan seluruh aset ikon `ZUKA` meliputi `ic_app_logo.png`, adaptive icon (`ic_launcher_foreground.png`, latar `#151518` pada `ic_launcher_background.xml`, & `ic_launcher_monochrome.png`), legacy mipmap `mdpi`–`xxxhdpi`, fallback artwork `CoilBitmapLoader`, serta `web/icon.png` dan `DesktopIconGenerator`.
- **Pencarian Terpadu Instan (*Unified Search*):** `InnerTubeClient.searchUnified` dan `InnerTubeParsers.parseUnifiedSearch` menghadirkan hasil pencarian terpadu beserta filter chip `Semua`, `Lagu`, `Artis`, `Album`, dan `Single & EP`, pengayaan diskografi artis secara paralel, serta komponen bersama `AlbumCard` dan `AlbumTracksBottomSheet` di `HomeScreen` maupun `ArtistScreen`.
- **UI Responsif & Aman Inset Navigasi:** Penambahan `WindowInsets.safeDrawing`, `WindowInsets.displayCutout`, `navigationBarsPadding()`, dan `imePadding()` di `HomeScreen`, `PlayerScreen`, `LyricsScreen`, `ArtistScreen`, serta seluruh `ModalBottomSheet` (`AccountSettingsSheet`, `SongComponents`); dukungan `NavigationRail` pada layar lebar dan tata letak 2-kolom adaptif pada `PlayerScreen` (`BoxWithConstraints`) untuk mode landscape, split-screen, maupun floating window.
- **Validasi Kelayakan & Pencocokan Lirik Otomatis Lebih Ketat:** `LyricsQueryCleaner.checkAutoLyricsEligibility`, `LyricsMatcher`, dan `LyricsRepository` memfilter remix/edit tidak resmi agar lirik yang salah tidak terpasang otomatis, disertai migrasi Room `MIGRATION_3_4` (versi DB `4`) untuk membersihkan cache lirik otomatis lama sambil tetap menjaga lirik manual dan seluruh data pustaka pengguna.
- **Peningkatan Keamanan Akun & Penyimpanan Sesi:** Enkripsi cookie Android menggunakan `AndroidKeyStore` (`AES/GCM/NoPadding` di `AndroidAuthCrypto` & `AccountStore`), pembersihan cookie/cache WebView otomatis setelah login maupun logout serta pengecualian folder WebView dari backup (`backup_rules.xml`, `data_extraction_rules.xml`), pengetatan ping tracking HTTPS `youtube.com` di `InnerTubeClient`, serta pengamanan desktop (enkripsi DPAPI `DesktopSecretCrypto`, penghapusan `--remote-allow-origins=*` pada CDP, dan validasi `Host`/`Origin`/`Sec-Fetch-Site` di `DesktopApiServer`).

## Verifikasi Build & Pengujian v2.3.5

- **Unit Test Offline Android (`.\gradlew.bat :app:testDebugUnitTest`):** **92/92** unit test offline di **16** suite aktif (`17` suite XML total) lulus, `0` failure, `0` error (`1` live test dilewati tanpa `-DrunLiveTests=true`).
- **Unit Test Desktop (`.\gradlew.bat :desktop:test`):** **11/11** unit test di **4** suite (`DesktopApiServerTest`, `DesktopAudioCacheTest`, `DesktopDatabaseTest`, `DesktopGoogleLoginManagerTest`) lulus, `0` failure, `0` error.
- **Release Build (`.\gradlew.bat :app:assembleRelease --console=plain`):** R8 minification & `lintVitalRelease` bersih (`BUILD SUCCESSFUL`).

## Artefak Rilis v2.3.5

Checksums: `SHA256SUMS-v2.3.5.txt`

| File | Ukuran | SHA-256 |
|---|---|---|
| ZukaTune-v2.3.5-arm64-v8a-release.apk | 3707601 | 4cf5f241908253ece70651d3a57e30ef02897a3a3e92dc3d6c39ca542cf1d95f |
| ZukaTune-v2.3.5-armeabi-v7a-release.apk | 3704759 | 15baaf468e16349f79250cdcd8c0f819e8e35af4fd046f35c47bd373e5b1be86 |
| ZukaTune-v2.3.5-universal-release.apk | 3757674 | 1e444a76f346dcbeec003d5ff46e3520ffeb259bc3897d0b507161b17f87a31a |

Catatan: APK ditandatangani dengan debug key (belum ada keystore rilis).
