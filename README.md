# Y cam — Android Film Camera

**Y cam** is an Android film-camera app inspired by iOS DAZZ Cam. Instead of a long list of cryptic filters, it offers a small shelf of films and cameras, each with its own tone: pick one first, then shoot — what you see in the viewfinder is what you get.

Y cam 是一款仿 iOS DAZZ Cam 的 Android 胶片相机。没有一长串看不懂的滤镜名，只有十卷经典胶片和四台相机，每种都有自己的影调：先选胶片或相机，再按快门，取景器里看到的就是成片的样子。

## Modes / 三种模式

- **Original （原画）** — clean capture, with optional black-mist / white-mist / 4-point starburst lens effects.
- **Film （胶片）** — ten classic film stocks: PORTRA 400, GOLD 200, TRI-X 400, C200, PRO 400H, VELVIA 100, EKTAR 100, KODACHROME 64, PORTRA 800, NT16. Tones are baked from spectral film data and tuned against real sample photos of each stock.
- **Camera （相机）** — four camera looks: SX70 (instant-film blue), BIGSHOT (peel-apart green), GRF (positive-film street look), GOLD (disposable-camera warm flash look).

## Features / 功能

- Pick-first flow: choose a film or camera before the preview opens — no hunting through menus mid-shot
- GPU LUT viewfinder preview (WYSIWYG), full-resolution CPU rendering on save
- Focal-length strip, face-aware exposure, composition grid
- Film-strip and caption frames, optional date stamp
- Keep-original option: save the unfiltered negative and re-apply a different film later
- In-app update checks and notices

## Tech / 技术

- Kotlin + CameraX 1.7.0, View/XML UI
- Built on [GrapheneOS Camera](https://github.com/GrapheneOS/Camera) (MIT) as the capture base, with a self-built film pipeline (`com.lin.filmcam.film`: profiles, LUT processing, lens diffusion, frames)
- Film tones: offline-baked 3D LUTs (`.cube`) plus parametric curves, grain, vignette and halation

## Build / 构建

```bash
./gradlew assembleDebug
```

Requires Android SDK (API 37) and JDK 17. Output: `app/build/outputs/apk/debug/app-debug.apk` (arm64).

## License / 协议

MIT for the app code. `base/` retains GrapheneOS Camera's MIT license. Some baked LUTs derive from t3mujinpack (MIT) and spektrafilm data (CC BY-SA 4.0); instant-film looks derive from G'MIC film simulations by Pat David (CC BY-SA). Film and camera names are used descriptively to indicate the emulated look.
