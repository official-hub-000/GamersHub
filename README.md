# GH Frame Gen

An Android app that installs **GameHub's own AI frame-generation shim** (`libGameScopeVK.so`) and
drives it through **GameHub's own control block**, using the files in this repository:
`BannerHub/bundled/libGameScopeVK.so` and `BannerHub/extension/BhFrameGenWriter.java`.

Nothing in `app/` reimplements the frame generator. The `.so` is the same 2,219,144-byte binary that
ships in GameHub 6.0.1 (verified in CI on every build).

**Download:** the newest APK is always at
[`releases/tag/fg-app-latest`](../../releases/tag/fg-app-latest). One tag, overwritten each build, so
the link never rots. Requires arm64 Android 10+.

---

## What the app actually does

1. **Extracts the shim** from its assets into private storage, checks the ELF header is AArch64, and
   writes a Vulkan ICD manifest whose `library_path` is the absolute path to it.
2. **Creates the 10-byte control block** at startup with GameHub's defaults, then writes only the
   bytes this app owns when you move a control:

   ```
    0-1  uint16  FPS limit            (never touched — the launcher owns it)
    2    uint8   enabled
    3    uint8   NativeRenderingMode  (never touched)
    4-7  float32 flowScale, 0.2 .. 1.0
    8    uint8   model (0 standard, 1 clear)
    9    uint8   multiplier
   ```

   After every write it **reads the file back** and shows what a consumer would see, including the
   shim's own clamping — it does not echo what it intended to write.
3. **Reads the GPU** from the GL renderer string and the Vulkan version/feature level from
   `PackageManager`, and states the GPU family.
4. **Checks the shim's real `DT_NEEDED` list** against the device, and reports which libraries are
   missing by name.
5. **Builds the environment chain** and hands it to a host that can carry it into a game — Termux
   gets a real `RUN_COMMAND` with the exports; container hosts get the block on the clipboard and the
   app says plainly that nothing is set until you paste it.

## The environment chain, exactly

Two variables, not one, and both are needed:

```
target process
  VK_ICD_FILENAMES        -> GameScopeVK_icd.json -> library_path = libGameScopeVK.so
                             shim init: dlopen(getenv("GAMESCOPE_DRIVER_PATH"))
                                                       -> the real driver (Turnip), NOT the shim
                             shim per frame: open(getenv("GAMESCOPE_CONTROL_PATH"))
                                                       -> the 10-byte control block
  GAMESCOPE_DUMP_FAILURES=1   -> otherwise a failed backend init is one silent log line
```

Pointing `GAMESCOPE_DRIVER_PATH` at the shim makes the shim load itself; omitting
`GAMESCOPE_CONTROL_PATH` leaves the shim reading nothing, which turns every slider into decoration.
Both are handled in `Launcher.environment()`.

## What it cannot do — and says so on screen

These are measured on your device, not assumed:

- **It cannot run in a plain Android process at all.** `libGameScopeVK.so` links `libX11`,
  `libX11-xcb`, `libxcb`, `libxcb-dri3` and `libxcb-present`. There is no X11 in Android, and none of
  those libraries ship in this repository's graphics bundles either. They exist only inside GameHub's
  own Linux container — which is precisely why GameHub is a container and not an ordinary app.
  The CI gate parses `DT_NEEDED` from the binary and fails if the app's declared list drifts from it.
- **It cannot work on Mali.** Motion estimation calls `VK_NV_optical_flow`, which on Android only
  Mesa Turnip implements, and Turnip is Adreno-only. `extra_libs.tzst` in this repo shows the truth:
  `libvulkan_freedreno.so` itself needs `libxcb-dri3`, `libxcb-present` and friends. On a MediaTek
  Dimensity, Exynos or Tensor the shim loads, fails backend init, and no-ops.
- **It cannot reach a game started from the home screen.** A Vulkan ICD is chosen by the environment
  a process starts with. Android has no API to set another app's environment without root.
- **It does not redistribute the shim by permission.** `libGameScopeVK.so` is Tencent's file,
  extracted from GameHub 6.0.1 firmware. It is bundled here because it is in the source repository
  this project was built from — see `BannerHub/AI_FRAME_GENERATION_REPORT.md` §3.

What that leaves is a real tool: it puts the genuine shim, a correct ICD manifest, a correct control
block and a correct driver chain in one place, verifies each step against the binary, and tells you
exactly which precondition your device fails. On an Adreno device inside a container that supplies
X11 and Turnip, that chain is the one GameHub itself uses.

## Building

CI (`.github/workflows/app.yml`) does it: verifies the shim, runs `gradle :app:assembleRelease`,
publishes `build-report.txt` to the branch, and uploads the APK to `fg-app-latest`. Every build
prints `gradle exit`, the APK size and its sha256 into `build-report.txt`.

Local: Android SDK with compileSdk 35 and JDK 17, then `gradle :app:assembleRelease`.

## Layout

```
app/src/main/java/com/gamehub/fg/
  MainActivity.kt    one screen; every row is a control or a measurement
  ControlBlock.kt    the 10-byte mmap, byte for byte from GameHub 6.0.1
  ShimInstaller.kt   asset -> files dir, ELF check, ICD JSON, control-file creation
  Drivers.kt         DT_NEEDED list, Turnip lookup, the verdict
  GpuSupport.kt      GL renderer-string probe (Adreno / Mali)
  VulkanProbe.kt     Vulkan version and feature level from PackageManager
  Launcher.kt        the environment chain, Termux RUN_COMMAND, clipboard for containers
  Paths.kt           every path, and why it is that path
app/src/main/assets/fg/libGameScopeVK.so   the shim, from BannerHub/bundled/
```
