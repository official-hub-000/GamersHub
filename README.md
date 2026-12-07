# GamersHub

Standalone native Android application rewritten in **Kotlin** and **Jetpack Compose** (Material Design 3), preserving the core features and business logic of the GamersHub / BannerHub ecosystem.

## Core Modules

- **Home & Live Hardware Telemetry**: Real-time Android `/proc/stat`, `/proc/meminfo`, `sysfs` CPU core clocks (`C0`–`C7`), GPU frequency/load, thermal zones, and `BatteryManager` wattage/temperature readouts alongside storefront status and Epic Free Games highlights.
- **PC Storefronts (GOG, Epic Games, Amazon Games) & Free Deals**:
  - Unauthenticated live **Epic Free Games** feed (`Free This Week` and `Free Coming Soon`).
  - Real WebView **OAuth2** authentication (GOG implicit + token refresh, Epic auth code exchange, Amazon PKCE device registration), library sync, search/poster views, GOG build checks, SAF cloud-save folder & `.exe` linking, and foreground package staging.
- **WCP & Driver Component Manager**: Inspects and manages components (`DXVK`, `VKD3D`, `Box64`, `FEXCore`, `GPU Driver`) with real `.zip`, `.wcp`, `.tar.zst`, and `.tar.xz` extraction, local backup/restore, and an online repository browser (Arihany WCPHub, The412Banner Nightlies, Kimchi/StevenMXZ/MTR/Whitebelyash Turnip drivers).
- **Community Game Configs & Profile Editor**: Connects to the BannerHub Cloudflare Worker API (`/games`, `/list`, `/download`, `/upload`, `/vote`, `/report`, `/comments`, `/comment`, `/desc`, `/describe`, `/delete`) with SoC matching, per-game settings (`VRAM Limit`, `CPU Affinity`, `Translator`, `AI FrameGen 2x` binary mmap + Vulkan ICD provisioning), and missing-component downloads.
- **HUD Preview, Voice Chat Rooms & Device Tools**: Configurable Normal/Detailed/Konkr telemetry HUD inspector, WebRTC voice chat room setup (`RECORD_AUDIO` runtime permission), `VibratorManager` haptic testing, audio pipeline modes, external SD storage preference, and a foreground `BhDownloadService` queue.

## Architecture & Build

The root Gradle project builds the standalone Android app in `app/`; the other top-level projects are separate upstream codebases, not Gradle modules of this app. To build a debug APK, install JDK 17 and Android SDK Platform 36, configure `ANDROID_HOME` or `local.properties`, then run `./gradlew :app:assembleDebug`. The APK is written to `app/build/outputs/apk/debug/`. Gradle uses the standard automatically generated Android debug keystore. Release builds are unsigned by default and require a separately configured release signing key for distribution.

Alternatively, pushing this branch triggers the **Build Android debug APK** GitHub Actions workflow. If the build succeeds, download the `gamershub-debug-apk` artifact from the workflow run. The workflow can also be run manually once its workflow file exists on the repository's default branch.

- **Language & UI**: Kotlin, Jetpack Compose, Material Design 3, Type-safe Navigation Compose, Edge-to-Edge adaptive `NavigationBar` / `NavigationRail`.
- **Networking & Archives**: OkHttp, Coil, Apache Commons Compress, `zstd-jni`, and `xz`.
- **Standalone Scope**: Wine/Winlator process launch hooks tied to external obfuscated host APKs are replaced with standalone local storage (`filesDir/usr/home/components`), binary `gamescope.control` generation, and SAF container file/folder linking.
