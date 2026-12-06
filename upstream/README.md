# Upstream sources — complete clones

Six repositories, cloned in full on 2026-11-15: every file, every binary, the complete `.git`
history, and every branch.

| Directory | Upstream | Branch | HEAD | Tracked files | Branches |
|---|---|---|---|---|---|
| `BannerHub` | The412Banner/BannerHub | `main` | `3b9ca26853b15d95902c42de4a953c2337961e01` | 243 | 25 |
| `Bannerhub-Lite` | The412Banner/Bannerhub-Lite | `main` | `94f42d8f85e9ae473342571d5e9f3203e3f0f04f` | 85 | 6 |
| `Bannerlator` | The412Banner/Bannerlator | `main` | `3b051498ab468a589f138c4a45ef7eb9ec4a81d0` | 3,888 | 387 |
| `Banners-Turnip` | The412Banner/Banners-Turnip | `A8xx` | `85e29f93b4797c45c1218df3eb1a29948297e07d` | 94 | 62 |
| `bannerhub-revanced` | The412Banner/bannerhub-revanced | `gamehub-631-build` | `ee3c37e72e84321e54144cfa5f85f17123e528e9` | 317 | 57 |
| `gamehub-lite` | Producdevity/gamehub-lite | `master` | `9de742e3b53b3a2111e082cd5bca3c0ac3474064` | 3,161 | 4 |

**Totals: 2.7 GB, 7,788 tracked files, 541 branches.**

Bannerlator's submodule `app/src/main/cpp/vkbasalt` is initialised at
`4f97f09ffe91900e6ca136cc26cf7966f8f6970d` (v0.3.2.10).

`git status` is clean in all six trees — these are genuine clones, not flattened copies:
`git log`, `git diff`, `git checkout` and `git fetch` all work.

## Why this directory is not committed to the repo

It is 2.7 GB. Committing it would put the whole tree over the repository's practical size, and none
of it is this project's code. It is listed in `.gitignore`, so it lives in the workspace and is
reproducible with:

```bash
git clone https://github.com/The412Banner/BannerHub.git
git clone https://github.com/The412Banner/Banners-Turnip.git      # default branch is A8xx
git clone https://github.com/The412Banner/Bannerlator.git
git clone https://github.com/The412Banner/Bannerhub-Lite.git
git clone https://github.com/The412Banner/bannerhub-revanced.git  # gamehub-631-build
git clone https://github.com/Producdevity/gamehub-lite.git
```

## The mechanism these repos revealed

`BannerHub/extension/BhFrameGenWriter.java` writes a Vulkan ICD JSON whose `library_path` is the
host app's own shim, then points `VK_ICD_FILENAMES` at it before launching a game:

```
/data/data/<pkg>/files/usr/lib/libGameScopeVK.so
/data/data/<pkg>/files/usr/home/steamuser/.config/vulkan/icd.d/GameScopeVK_icd.json
```

The Vulkan loader loads that shim as the primary driver, and every Vulkan call from the game passes
through it. No injection, no repackaging, no root — because the host owns the environment it starts
games in. `libGameScopeVK.so` uses `VK_NV_optical_flow` for motion estimation and embeds its weights
as compute shaders in the `.so` itself.

Same idea, three times independently: Bannerlator's `win-fg` (MIT, FSR3-family optical flow, run in
the compositor rather than as an in-game layer), and `bionic-fg` in the Winglator/Upshot containers.

Two other things worth recording:

- `gamehub-lite/patch.sh` builds its performance variants (`pubg:com.tencent.ig`,
  `antutu:com.antutu.ABenchMark`) by **renaming the package** with apktool — the OEM allowlist trick,
  which only works on patched apps.
- Bannerlator's README records why an in-game layer loses frames: "it had been losing its generated
  frames — the in-game counter read 2× while the panel showed 1×." That is why `win-fg` moved into
  the compositor.
