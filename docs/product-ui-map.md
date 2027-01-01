# Astra3D Studio UI Map

The mobile editor adopts the task-oriented workspace pattern used by established 3D tools, but keeps one persistent viewport and a compact context panel for phone-sized screens.

## Global shell

1. **Project header** — app mark, active object, scene object count, New Scene, Open Project, Save Project, and export menu.
2. **Workspace strip** — Modeling, Sculpt, UV Edit, Materials, Animation and Render.
3. **Viewport** — touch orbit, pinch zoom, ground grid, object preview, workspace/mode badges and triangle count.
4. **Transform strip** — Select / Move / Rotate / Scale mode selectors, primitive creation menu and scene hierarchy shortcut.
5. **Context panel** — panel body changes by the bottom navigation selection.
6. **Bottom navigation** — Scene, Tools, Material, Animate and Export.

## Workspace responsibilities and status

| Workspace | Intended responsibility | Available in 0.4 |
|---|---|---|
| Modeling | Scene assembly, primitive creation and object selection | Primitive cube/sphere/cylinder, object list, select/remove, per-object Move/Rotate/Scale and orbit/zoom |
| Sculpt | Draw, Clay, Smooth, Grab and Crease brushes | UI map only; mesh deformation is not active |
| UV Edit | Unwrap, seams, pinning and pack islands | Basic UV coordinates are written on export; editor tools are not active |
| Materials | Base color, metallic, roughness and texture maps | Base color palette, metallic/roughness values, PNG/JPEG base-color image for GLB |
| Animation | Timeline, keyframes, rigging and playback | Turntable preview and MP4 settings; timeline/keyframes/rigging are not active |
| Render | Preview, output size, frame rate and export | GLB export and MP4 turntable export |

## Project menu

- **New Scene** resets the current primitive scene and default material.
- **Open Project / Save Project** load or write the current editable `.astra` project through Android's document picker.
- **Export GLB** builds the scene snapshot in Rust and opens Android's document picker.
- **Export MP4** renders the current scene as a silent 360-degree turntable and opens the document picker.

## Transform panel

- `MOVE` exposes X/Y/Z location sliders.
- `ROTATE` exposes X/Y/Z Euler-angle sliders.
- `SCALE` exposes X/Y/Z scale sliders.
- Changes are applied to viewport preview vertices and serialized as glTF node translation, quaternion rotation, and scale.

## Scene panel

- Shows scene objects as selectable chips.
- Primitive quick-add creates Cube, UV Sphere and Cylinder objects.
- Remove deletes the selected object, but keeps at least one object in the scene.
- Reports object count, triangle count, one active material and current animation count.

## Material panel

- Seven quick base-color swatches.
- Metallic and roughness sliders.
- PNG/JPEG base-color image import, capped at 32 MiB.
- Imported image bytes are embedded in the exported GLB and referenced through a generated UV layer.
- The bootstrap GLES viewport currently previews vertex colors multiplied by base color; it does not sample the imported bitmap as a real-time PBR texture yet.

## Export panel

### GLB 2.0
- Calls `NativeBridge.nativeExportGlb(sceneJson)` and the Rust serializer.
- Produces one binary GLB containing scene nodes, mesh geometry, calculated normals, vertex colors, basic UVs, transforms, PBR base color/metallic/roughness, and optional embedded PNG/JPEG base-color image.
- The Rust scene contract can also write node translation/rotation/scale animation channels, although the present UI does not author keyframes.
- Android's Storage Access Framework asks where to save the `.glb` file.

### MP4
- Uses Android `MediaCodec` with surface input, an EGL recordable surface and `MediaMuxer`.
- Renders a deterministic 360-degree turntable of the current combined mesh.
- Options: 720p / 1080p, 24 / 30 / 60 FPS, 3–20 seconds.
- Output is H.264 in an MP4 container, without audio.
- Android's Storage Access Framework asks where to save the `.mp4` file.

## Accessibility and mobile behavior

- Main controls are touch-sized and use text labels alongside icons.
- Workspace and bottom-panel strips scroll horizontally when needed.
- Texture reading, GLB generation, GLB file writing and MP4 encoding run off the Compose UI thread.
- Viewport geometry updates are queued to the GL rendering thread.
- No broad storage permission is needed because file access uses Android's document picker.


## 0.4 editor interactions

- Top bar: Rust-backed Undo and Redo actions.
- Object menu: Duplicate, Rename, and Delete Selected.
- Transform tools: Move / Rotate / Scale sliders plus numeric value entry.
- Viewport: one-finger orbit; two-finger pan and pinch zoom; reset camera.
- Outliner: tap an object row to make it active.
