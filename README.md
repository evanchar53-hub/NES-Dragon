# NES Dragon — Fire TV 8-Bit Emulator Project

## Included Features
- **NES Core (`NesCore.kt`)**: MOS 6502 CPU, `256x240` PPU scanline renderer, 2A03 APU audio (`Pulse 1`, `Pulse 2`, `Triangle`, `Noise` via `AudioTrack`), plus **Mapper 0 (NROM)**, **Mapper 1 (MMC1)**, and **Mapper 4 (MMC3 + scanline IRQ)**.
- **Built-in ROM Cartridge Bay**: Place `.nes` files inside `app/src/main/assets/roms/` before building.
- **Custom 8-Bit Dragon Logos**: Includes launcher icons (`mipmap-*`), 16:9 Fire TV Leanback banner (`drawable-xhdpi/nes_dragon_banner.png`), and crisp in-menu pixel art (`drawable-nodpi/`).
- **Luna Controller Mapping & Save States (`EmulatorPersistence.kt`)**: Remap any button on a Bluetooth-paired Amazon Luna Controller and save/load instant `.ndr` state snapshots per game.
- **GitHub Actions CI (`.github/workflows/build-nes-dragon-apk.yml`)**: Automatically compiles `app-debug.apk` on push or manual dispatch.

## How to Build the APK
1. Drop your `.nes` ROM files into `app/src/main/assets/roms/`.
2. **Build via GitHub Actions:** Push this folder to a GitHub repository and run **Build NES Dragon Debug APK** under the **Actions** tab to download `NES-Dragon-FireTV-debug-apk`.
3. **Or build locally on Windows PowerShell:**
   ```powershell
   gradle assembleDebug
   adb connect <FIRE_TV_IP>:5555
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
