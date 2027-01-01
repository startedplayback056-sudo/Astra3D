# Astra3D Architecture — Android 0.4 Foundation

## Layers

1. **Android shell (Kotlin / Jetpack Compose)** — editor UI, workspace navigation, scene/material controls, SAF project and export dialogs.
2. **Viewport adapter (GLSurfaceView)** — GLES2 lifecycle, one-finger orbit, two-finger pan/pinch, camera reset/framing, and GPU buffer updates.
3. **Rust core (JNI)** — procedural primitive geometry, scene-snapshot-to-GLB serialization, and bounded scene undo/redo history.
4. **Project codec (Kotlin)** — versioned `.astra` JSON persistence with bounded file/texture sizes and validation.
5. **Export adapters** — Rust produces GLB bytes; Android MediaCodec + EGL + MediaMuxer produces H.264 MP4 turntable output.
6. **CI validation** — Rust tests, generated textured/hierarchical/animated GLB fixture, Khronos glTF Validator, `.astra` sample validation, and ARM64 APK build.

## Ownership boundaries

- Compose currently owns presentation/project state and emits scene snapshots to the Rust history service, renderer, and exporter. Rust owns the bounded undo/redo stack; the final Rust-native UI migration is not part of this milestone.
- Each `StudioObject` owns its translation, Euler rotation, and scale. The viewport applies those transforms to preview vertices; the GLB writer receives translation, quaternion rotation, and scale.
- The GL thread owns GLES resources and receives new vertex buffers via `GLSurfaceView.queueEvent`.
- Rust owns primitive mesh generation and GLB binary serialization.
- The project codec owns native `.astra` persistence. It validates schema version, object count, unique IDs, transform bounds, material values, texture MIME type, and embedded texture size before applying a loaded project.
- Android SAF owns user-selected destinations; the app does not request broad storage access.
- Android MediaCodec owns H.264 encoding; MediaMuxer owns MP4 track/container writing.

## Multiple-source implementation strategy

No one framework is expected to provide the whole editor. Compose builds the initial Android UI, Rust handles geometry and interchange serialization, GLES2 bootstraps the viewport, Android media APIs encode video, and Khronos glTF defines the export contract. Filament/gltfio and wgpu/Vulkan remain renderer candidates for a later migration; they are not active dependencies in 0.4.

## Device validation target

Initial target: Samsung Galaxy A26, ARM64. Confirm app startup and JNI loading; add primitives; transform all axes; save and reopen `.astra`; export and validate `.glb`; export MP4 at 720p/30 FPS before higher settings; background/resume the app; inspect memory, thermal behavior, and video encoder compatibility.

## Important limits

This remains a primitive-scene editor foundation, not a Prisma3D/Blender replacement. There is no topology editing, sculpt deformation, GLB import, UV editor, rigging/skinning, editable keyframe timeline, or PBR render pipeline. The Rust rewrite discussed as a future direction is not what this Android 0.4 package contains: UI and platform integration remain Kotlin/Android in this build.


## 0.4 editor history boundary

The Rust crate now owns a bounded `EditorHistory` (64 scene snapshots), exposed via JNI. Kotlin serializes only scene objects plus the active object ID at the UI boundary. Undo/redo restores that scene snapshot and updates the Outliner and viewport. Material, animation, and camera state are not part of this history yet. The Android UI is still Kotlin/Compose in 0.4; this is an incremental native-core step, not a claim that the complete application has already been rewritten in Rust.
