# Future Windows Compatibility Research — Crossworlds (Android ARM64)

> **Status: Research & Architecture Evaluation Only.**  
> Crossworlds does **not** currently execute general Windows `.exe` or PC Unity binaries on Android. Existing PE32/PE32+ and Unity support is strictly read-only inspection, metadata extraction, save/backup tracking, and profile management. The working **Butterscotch GameMaker runtime (`libbutterscotch.so`)** remains completely isolated and unaffected.

## 1. Technologies Under Evaluation

| Layer | Role | License | Android ARM64 Reality |
| --- | --- | --- | --- |
| **Wine** (WoW64 / ARM64) | Win32/Win64 API & PE loader translation to POSIX/Linux | LGPL-2.1+ | Requires a full Wine prefix (~300–600 MB), glibc or Bionic-patched build, X11/Wayland/Android surface bridge, and audio bridge (AAudio/PulseAudio/OpenSL). |
| **Box64** (with WoW64 / Box32) | Dynamic x86_64 → ARM64 (and 32-bit x86 via WoW64/Box32) CPU instruction translation | MIT | Strong performance on ARM64 SoCs with fast cores and writable-executable JIT memory; sensitive to Android SELinux W^X restrictions and 4K/16K page-size differences (Android 15/16). |
| **DXVK** | Direct3D 8/9/10/11 → Vulkan translation | Zlib | Best suited for Snapdragon/Adreno GPUs using Mesa **Turnip** Vulkan drivers; struggles on GPUs lacking `VK_EXT_transform_feedback` or robust descriptor indexing (e.g., older Mali/PowerVR). |
| **VKD3D-Proton** | Direct3D 12 → Vulkan 1.3 translation | LGPL-2.1+ | High shader-compilation overhead and strict Vulkan 1.3 feature requirements; impractical on mid-range/older Android GPUs and requires generous RAM. |

## 2. Key Android Constraints

1. **CPU Architecture & Page Sizes**: Most Android devices run `arm64-v8a`. Executing `x86`/`x86_64` Windows binaries requires JIT translation (Box64/FEX). Android 15+ devices increasingly use **16 KB memory page sizes**, which can break x86 4 KB page assumptions in Wine/Box64 without emulation overhead.
2. **Graphics Drivers (Vulkan)**: Adreno (Snapdragon) with Turnip provides strong DXVK compatibility. Mali and PowerVR proprietary Vulkan drivers often have missing extensions, rendering bugs, or driver crashes under DXVK/VKD3D-Proton.
3. **Memory Footprint**: Wine + Box64 + DXVK shader caches + PC game assets typically require **2–4 GB+ free RAM** beyond Android OS overhead.
4. **Google Play Policy & Dynamic Code Loading (DCL)**: Shipping an app that downloads and executes remote native binaries (`.so`, `.exe`, Wine prefixes, Box64 blobs) violates Google Play's DCL policy. Any future distribution channel would need full compliance review or separate sideload/developer-build packaging.
5. **Licensing Compliance**: Crossworlds is AGPL-3.0; Wine/VKD3D-Proton (LGPL-2.1+), Box64 (MIT), and DXVK (Zlib) require explicit source-offer/attribution handling and careful dynamic-linking compliance.

## 3. Recommended Phased Roadmap (Non-Breaking)

1. **Current State (Implemented)**: Read-only PE32/PE32+ header parsing (`PeExecutableInspector`), Unity metadata parsing (`GameDataInspector`), modular `EngineAdapter` interface, per-game profiles, playtime stats, and honest status screens.
2. **Phase R1 (Offline Research Harness)**: Prototype Box64 + Wine WoW64 in an **isolated test branch / non-Play build** on physical ARM64 Snapdragon hardware targeting lightweight 2D/D3D9 indie executables first.
3. **Phase R2 (Driver & Memory Profiling)**: Measure cold launch time, shader stutter, thermal throttling, battery drain, and peak PSS memory across Adreno vs. Mali hardware.
4. **Phase R3 (Adapter Integration)**: Only after reproducible hardware verification, implement a dedicated `WineBox64Adapter` conforming to `EngineAdapter` without touching `ButterscotchGameMakerAdapter`.
