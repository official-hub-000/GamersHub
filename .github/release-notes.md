Installs Tencent's AI frame-generation shim (`libGameScopeVK.so`, from GameHub 6.0.1) and writes
GameHub's own 10-byte control block. Not a reimplementation.

**Read this before installing.** The app measures your device and states which limit blocks it:

- The shim's `DT_NEEDED` includes `libX11`, `libX11-xcb`, `libxcb`, `libxcb-dri3` and
  `libxcb-present`. None of these exist in Android outside GameHub's own Linux container, so a plain
  Android process cannot `dlopen` the shim.
- Its motion estimation calls `VK_NV_optical_flow`, which on Android only Mesa Turnip implements,
  and Turnip is Adreno-only. On Mali (including the MediaTek Dimensity in a Poco X6 Pro) it cannot run.
- A Vulkan ICD is chosen by the environment a process starts with, so this can only reach a game it
  launches, through a host (Termux, Winlator, GameHub, GameNative, Bannerlator).
