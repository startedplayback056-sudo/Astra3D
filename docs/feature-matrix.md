# Astra3D Feature Matrix — Android 0.4.0

This matrix separates working functionality from staged UI and future engineering work.

| Area | 0.4 status | Known boundary |
|---|---|---|
| Android shell | Dark mobile studio UI, workspace navigation, scene/material/animation/export panels | The Android presentation layer is still Kotlin/Jetpack Compose; this release is not the completed Rust-native UI rewrite |
| Viewport | GLES2 scene preview, ground grid, one-finger orbit, two-finger pan + pinch zoom, reset-view control, scene auto-framing | No direct object picking, transform handles drawn over objects, selection outline, shadows, or production PBR lighting |
| Scene / Outliner | Add, select, duplicate, rename, and delete Cube, UV Sphere, and Cylinder objects | Selection is currently through the Outliner; no collections, multi-select, or editable parent hierarchy |
| Transform | Move / Rotate / Scale per object, slider controls, direct numeric entry, Rust-backed bounded undo/redo history | No axis drag handles, snapping, pivot modes, or multi-object transforms |
| Native history | Rust `EditorHistory` stores up to 64 scene snapshots and exposes undo/redo through JNI; new edits clear the redo branch | History currently covers scene objects and selection, not material settings, viewport camera state, or animation settings |
| Native project | Save/open versioned `.astra` JSON project files; embeds base-color texture data | Schema v1; no autosave, merge, or schema migration yet |
| Modeling | Primitive object creation and object-level transforms | Vertex/edge/face topology, extrude, inset, bevel, loop cut, merge, and modifiers are not implemented |
| Sculpt | Workspace shell and tool labels | No brush deformation, remesh, or dynamic topology |
| UV | Procedural UV coordinates generated for supported primitives | No UV editor, seams, unwrap, or island packing |
| Materials | Base color, metallic/roughness factors, optional embedded PNG/JPEG base-color map in GLB | One shared material in current UI; preview uses tint, not sampled image/PBR shading |
| Animation | Turntable preview and silent MP4 export | No editable keyframe timeline, graph editor, skeletal animation, or audio muxing |
| Rendering | H.264 MP4 turntable, 720p/1080p, 24/30/60 FPS, 3–20 seconds | Lightweight GLES shader; not a PBR/path-traced render |
| Interchange | Rust GLB 2.0 export: primitive meshes, normals, vertex colors, UV0, PBR factors, embedded base-color image, transforms, hierarchy, LINEAR/STEP transform animation channels | GLB import, skin/joints, morph targets, cameras, lights, and broad extension coverage are not implemented |
| MCP | Not included | Planned after the core editor scene model and asset pipeline stabilize |

## Format roles

- `.astra` is the editable editor project format for current app state and texture payload.
- `.glb` is the interchange/delivery format. It does not replace a native project document.
- `.mp4` is a rendered silent turntable preview, not an editable animation document.

## Next engineering gates

1. Interactive viewport picking and real axis transform gizmos.
2. GLB import with embedded/external images, PBR materials, and scene hierarchy.
3. Mesh topology and edit mode: vertex / edge / face selection, extrude, inset, bevel, loop cut, merge, and subdivision.
4. Material slots, texture sampling, and improved viewport lighting.
5. UV tools, then sculpt operations.
6. Armature, skin weights, animation timeline, and timeline-driven MP4.
7. MCP server and AI-accessible scene/project operations.
8. Rust-native UI and renderer migration; the 0.4 presentation layer remains Kotlin/Compose.
