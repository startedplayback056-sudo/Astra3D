# Astra3D 0.4.0 — Editor foundation

## Added
- Rust-backed bounded scene undo/redo history (64 snapshots) exposed through JNI.
- Scene object duplicate, rename, and delete actions.
- Numeric transform entry alongside Move / Rotate / Scale sliders.
- One-finger viewport orbit, two-finger pan + pinch zoom, and reset-view action.
- Khronos GLB exporter fixes retained: animation accessors/bufferViews are included in the final document, and degenerate sphere-pole normals use a finite unit fallback.
- CI artifact name and Android version bumped to 0.4.0.

## Still not included
- GLB/GLTF import.
- On-object axis gizmos and viewport object picking.
- Vertex / edge / face topology editing, extrude, inset, bevel, loop cut, or modifiers.
- PBR texture sampling in the viewport.
- Rigging, keyframe timeline, or MCP server.
- Complete Rust-native UI migration; the Android presentation layer is still Kotlin/Compose.
