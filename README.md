# Panoramod

A small NeoForge 1.21.1 client mod that captures Minecraft main-menu-style panoramas from the player's current position.

## How it works

- Press **F9** in-game.
- The mod hides the HUD, forces FOV to 90°, resizes the main render target to a 1024×1024 square, and renders 6 consecutive frames at yaw offsets 0/90/180/270 and pitches -90/+90.
- Each frame is read back from the framebuffer with vanilla's `Screenshot.takeScreenshot` and written as `panorama_0.png` … `panorama_5.png`.
- Files are saved under `<minecraft>/panorama/<timestamp>/`.
- The HUD, FOV, view angles, and render-target size are restored when the 6th frame is done.

Because the mod uses the regular game render path (just driven through 6 successive frames with a different camera each time), it remains compatible with shader packs (Iris/Oculus, etc.) and Distant Horizons — no custom render passes, no off-screen render buffers, no pipeline injection.

## Using the panorama in a resource pack

Drop the 6 files into a resource pack at:
```
assets/minecraft/textures/gui/title/background/panorama_0.png
...
assets/minecraft/textures/gui/title/background/panorama_5.png
```

## Building

Requires JDK 21.

```
gradle wrapper --gradle-version 8.8
./gradlew build
```

The built jar lands in `build/libs/`.

## Notes

- F9 is the default keybind and has no vanilla conflict in 1.21.1. You can rebind it in Controls → Panoramod.
- The capture takes 6 frames (~100ms on a normal machine), during which the player's view spins. Stand still while pressing F9.
- Mobs / particles will move slightly between the 6 frames; for a perfectly static panorama, capture in a paused single-player world with pause-on-lost-focus disabled, or in a creative spectator vantage with no nearby movement.
