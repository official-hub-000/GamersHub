# GH Frame Gen

An app that runs **GameHub's own AI frame-generation shim** (`libGameScopeVK.so`) on a device
directly, using GameHub's control-block format.

Built from files in this repository — see `BannerHub/bundled/libGameScopeVK.so` and
`BannerHub/extension/BhFrameGenWriter.java`. Nothing in `app/` is a reimplementation; the shim is the
same binary GameHub 6.0.1 ships.

## What it does

1. **Installs the shim** into this app's private storage and writes a Vulkan ICD manifest whose
   `library_path` is an absolute path to it. Validates the ELF is AArch64 before handing it to a
   loader.
2. **Writes GameHub's 10-byte control block**, same layout, same byte positions:

   ```
    0-1  uint16  FPS limit            (left alone — the launcher owns it)
    2    uint8   enabled
    3    uint8   NativeRenderingMode  (left alone)
    4-7  float32 flowScale, 0.2 .. 1.0
    8    uint8   model (0 standard, 1 clear)
    9    uint8   multiplier
   ```

3. **Reports the GPU family** from the renderer string the driver itself returns, and says whether
   the shim's optical-flow path can engage.
4. **Hands the environment to a host** that can pass it into a game: Winlator, Termux or GameHub.

## What it cannot do, and says so on screen

- **It cannot reach a game started from the home screen.** A Vulkan ICD is selected by the
  environment a process starts with. Android has no API to set another app's environment without
  root. GameHub does not have this problem because it runs games itself.
- **It cannot run on Mali.** The shim's optical-flow path is served by XiaoJi's Mesa Turnip
  (`libvulkan_freedreno.so` — `freedreno` is Adreno). On a MediaTek Dimensity, Exynos or Tensor the
  shim will load and then fail or do nothing. The app names your GPU family before you start.
- **It does not redistribute the shim by permission.** `libGameScopeVK.so` is Tencent's file,
  extracted from GameHub 6.0.1 firmware. It is bundled here because it is in the source repository
  this project was built from (`BannerHub/AI_FRAME_GENERATION_REPORT.md` §3).

## Build

```
gradle :app:assembleRelease
```

CI builds it on every push and attaches `app-release.apk` as an artifact.
