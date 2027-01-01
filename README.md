# Astra3D Studio — Android 0.4 Editor Foundation

Astra3D is an Android-first 3D editor foundation with a native Rust geometry/export core. This package is an improved continuation of the previous Android build; it is **not** the planned full Rust rewrite. The mobile UI and Android platform adapters are still Kotlin/Jetpack Compose, while geometry generation and GLB serialization run in Rust over JNI.

## What's included in 0.4

### Editor and viewport
- Dark mobile studio shell with Modeling, Sculpt, UV Edit, Materials, Animation, and Render workspaces.
- OpenGL ES 2 viewport with ground grid, one-finger orbit, two-finger pan + pinch zoom, automatic scene framing, and reset-view control.
- Add, select, duplicate, rename, and delete Cube, UV Sphere, and Cylinder objects through the mobile Outliner and object menu.
- Per-object **Move X/Y/Z**, **Rotate X/Y/Z**, and **Scale X/Y/Z** controls with sliders and direct numeric entry. The same transforms are applied to preview geometry and exported GLB node transforms.
- Rust-backed bounded undo/redo history for scene objects and selection (64 snapshots; new edits clear the redo branch).
- Scene statistics and contextual panels.

### Native project files
- Save and open portable `.astra` project files through Android's Storage Access Framework.
- Versioned JSON project schema (`schemaVersion: 1`).
- Stores primitive objects, per-object transforms, material factors, optional embedded PNG/JPEG base-color texture, and video preview preferences.
- Input size capped at 48 MiB; embedded image data capped at 32 MiB. The loader validates schema version, unique object IDs, supported primitive kinds, transform ranges, material values, and texture MIME/data.
- A sample project is included at `examples/sample.astra` and checked by `scripts/validate-project.cjs`.

### GLB 2.0 export
- Rust serializes a binary glTF 2.0 `.glb` file.
- Exports supported primitive geometry, POSITION, calculated face normals, vertex colors, procedural UV0, node translation/quaternion rotation/scale, scene hierarchy, PBR material factors, and optional embedded PNG/JPEG base-color images.
- The Rust exporter contract also supports translation, rotation, and scale animation channels using LINEAR or STEP interpolation; the current editor does not provide an editable keyframe UI.
- CI creates a textured / hierarchical / animated GLB fixture and validates it with the Khronos glTF Validator.

### MP4 export
- Android `MediaCodec` surface-input H.264 encoder + EGL renderer + `MediaMuxer`.
- Exports a silent 360-degree turntable preview of the current transformed primitive scene.
- Configurable 720p / 1080p, 24 / 30 / 60 FPS, and 3–20 seconds.
- The export camera frames the scene bounds and rotates around the scene center.
- Uses Android's document picker; no broad storage permission is requested.

## Current limits

This is an editor foundation, not yet a complete Prisma3D or Blender replacement. The modeling workspace supports primitive objects and object-level transforms, numeric entry, and scene undo/redo. It does not yet include vertex/edge/face topology, extrude, inset, bevel, loop cut, merge, modifiers, on-object axis gizmos, snapping, or multi-object transforms. Sculpt brush labels and UV workspace are staged UI, not active deformation or unwrap tools. The app does not import GLB yet. Selection is currently driven by the Outliner rather than tapping an object in the viewport. It has one shared material in the UI, and the viewport/video shader does not sample imported image textures or provide full PBR lighting. Rigging, skinning, skeletal animation, editable keyframe timeline, audio muxing, and MCP are not implemented. Undo/redo currently tracks scene objects and selection, not material or animation settings.

The GLB exporter does not currently write skin joints, morph targets, cameras, lights, or the full range of glTF extensions. MP4 is a silent GLES turntable preview, not a final PBR render or timeline animation render. Validate exported assets in Blender or another glTF viewer before production use.

## Architecture

- **Kotlin + Jetpack Compose / Material 3** — Android UI, editor state, document pickers.
- **Rust + JNI** — primitive geometry generation and GLB scene serialization.
- **OpenGL ES 2.0** — bootstrap viewport and turntable frame rendering.
- **Android MediaCodec + EGL + MediaMuxer** — local H.264 / MP4 export.
- **Khronos glTF 2.0 + glTF Validator** — interchange format and CI validation.

Filament/gltfio, wgpu/Vulkan, and Bevy ECS remain future evaluation candidates, not dependencies of this 0.4 build. See `docs/architecture.md`, `docs/export-pipeline.md`, and `docs/feature-matrix.md` for implementation boundaries.

## GitHub Actions build

1. Create a GitHub repository and push the complete contents of this folder to `main`.
2. Open **Actions** and run **Astra3D Android APK + GLB validation**.
3. CI validates the included `.astra` sample, runs Rust tests, generates and validates a GLB fixture, builds the Rust ARM64 native library, then builds the Android debug APK.
4. Download the `Astra3D-Studio-Android-0.4` artifact from the successful workflow run.

The workflow is configured for ARM64 (`arm64-v8a`), which is the first target for the Samsung Galaxy A26.

## Local build

Requirements: JDK 17, Gradle 8.9, Android SDK Platform 35, Android NDK 27.2.12479018, Rust stable, and `cargo-ndk`.

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk

cd rust
cargo test
cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release
cd ..

gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Repository map

```text
Astra3D/
├── .github/workflows/android.yml
├── app/src/main/
│   ├── AndroidManifest.xml
│   └── java/com/astra3d/app/
│       ├── MainActivity.kt
│       ├── EditorHistory.kt
│       ├── AstraGLView.kt
│       ├── AstraRenderer.kt
│       ├── AstraVideoExporter.kt
│       ├── AstraProject.kt
│       └── NativeBridge.kt
├── rust/
│   ├── Cargo.toml
│   ├── src/lib.rs
│   ├── src/editor_history.rs
│   └── examples/export_smoke.rs
├── examples/sample.astra
├── scripts/
│   ├── validate-project.cjs
│   └── validate-glb.cjs
└── docs/
```

## Test status

The included sample `.astra` file passes the Node project validator in this environment. A full Android APK build and Rust compilation were not executed here because Android SDK/Gradle and Cargo toolchains are not installed in the active build environment; use the included GitHub Actions workflow to perform the actual ARM64 build and GLB validation.
