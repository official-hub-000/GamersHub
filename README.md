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

- **Language & UI**: Kotlin, Jetpack Compose, Material Design 3, Type-safe Navigation Compose, Edge-to-Edge adaptive `NavigationBar` / `NavigationRail`.
- **Networking & Archives**: OkHttp, Coil, Apache Commons Compress, `zstd-jni`, and `xz`.
- **Standalone Scope**: Wine/Winlator process launch hooks tied to external obfuscated host APKs are replaced with standalone local storage (`filesDir/usr/home/components`), binary `gamescope.control` generation, and SAF container file/folder linking.
