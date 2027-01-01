# Astra3D Feature Matrix — Android 0.3

This matrix distinguishes working editor functions from staged interface areas. A visible workspace tab is not, by itself, evidence that its full toolset is implemented.

| Area | 0.3 status | Known boundary |
|---|---|---|
| Android shell | Dark mobile studio UI, workspace navigation, scene/material/animation/export panels | Panels are mobile-first and not user-dockable |
| Viewport | GLES2 scene preview, grid, orbit, pinch zoom, camera auto-framing around transformed objects | No object picking, selection outline, shadows, or production PBR lighting |
| Scene | Add/select/remove Cube, UV Sphere, Cylinder; per-object transform values | No collections, editable parent hierarchy, camera/light authoring, or mesh import |
| Native project | Save/open versioned `.astra` JSON project files; embeds base-color texture data | Schema v1; no autosave, merge, or backward-compatibility migration yet |
| Transform | Per-object Move X/Y/Z, Rotate X/Y/Z, Scale X/Y/Z; transforms are reflected in preview and GLB node transforms | No touch gizmo, snapping, pivot modes, numeric keyboard entry, or undo stack |
| Modeling | Primitive object creation | Vertex/edge/face topology, extrude, inset, bevel, loop cut, merge, and modifiers are not implemented |
| Sculpt | Workspace shell and tool labels | No brush deformation, remesh, or dynamic topology |
| UV | Procedural UV coordinates generated for supported primitives | No UV editor, seams, unwrap, or island packing |
| Materials | Base color, metallic/roughness factors, optional embedded PNG/JPEG base-color map in GLB | One shared material in current UI; preview uses tint, not sampled image/PBR shading |
| Animation | Turntable preview and silent MP4 export | No editable keyframe timeline, graph editor, skeletal animation, or audio muxing |
| Rendering | H.264 MP4 turntable, 720p/1080p, 24/30/60 FPS, 3–20 seconds | Lightweight GLES shader; not a PBR/path-traced render |
| Interchange | Rust GLB 2.0 export: primitive meshes, normals, vertex colors, UV0, PBR factors, embedded base-color image, transforms, hierarchy, LINEAR/STEP transform animation channels | No GLB import, skin/joints, morph targets, cameras, lights, or broad extension coverage |
| MCP | Not included | Planned for later milestone |

## Format roles

- `.astra` is the editable editor project format for current app state and texture payload.
- `.glb` is the interchange/delivery format. It does not replace a native project document.
- `.mp4` is a rendered silent turntable preview, not an editable animation document.

## Next engineering gates

1. Mesh topology and undo/redo.
2. GLB import with external/embedded assets and hierarchy.
3. Material slots and texture sampling in the viewport.
4. UV tools, then sculpt operations.
5. Armature, skin weights, animation timeline, and timeline-driven MP4.
6. Native Rust UI/renderer migration only after the Android user experience is proven on device.
