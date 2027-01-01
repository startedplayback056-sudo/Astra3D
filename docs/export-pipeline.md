# Project and Export Pipelines

## Native `.astra` project

The editor uses a versioned JSON container with `format: astra3d-project` and `schemaVersion: 1`. It stores project name, object IDs/names/primitive kinds, per-object translation/rotation/scale, the current shared material, optional embedded PNG/JPEG base-color texture, and preview/video preferences.

The loader rejects unknown schema versions, empty/oversized object lists, duplicate or invalid IDs, unsupported primitive kinds, non-finite/out-of-range transforms, invalid material values, and malformed, oversized, or MIME-mismatched embedded texture payloads. Project files are opened and saved through Android's Storage Access Framework. The current file-size cap is 48 MiB and the embedded texture cap is 32 MiB.

## GLB 2.0

The Kotlin layer sends a compact JSON scene snapshot to Rust:

```json
{
  "assetName": "Astra3D Project",
  "nodes": [{
    "name": "Cube",
    "kind": 0,
    "parentIndex": null,
    "translation": [0, 0, 0],
    "rotation": [0, 0, 0, 1],
    "scale": [1, 1, 1],
    "materialIndex": 0
  }],
  "materials": [{
    "name": "Astra PBR Surface",
    "baseColor": [0.55, 0.84, 0.71, 1],
    "metallic": 0.08,
    "roughness": 0.58
  }],
  "animations": []
}
```

Rust builds the GLB header, aligned JSON chunk and BIN chunk. Each supported primitive exports POSITION, NORMAL, COLOR_0 and TEXCOORD_0. Scene nodes carry translation, quaternion rotation, scale, and any valid parent/child relationship. Material export includes PBR factors and optional embedded PNG/JPEG base-color image data. The exporter contract also accepts translation/rotation/scale animation channels with LINEAR or STEP interpolation; the current editor UI does not create editable keyframe tracks.

## MP4

1. Android's `CreateDocument("video/mp4")` chooses the output URI.
2. `MediaCodec` is configured for AVC/H.264 surface input.
3. EGL creates a recordable GLES2 surface connected to the codec input surface.
4. The encoder renderer calculates scene bounds, frames the transformed scene, and rotates it around its bounding-box center.
5. Presentation timestamps are assigned per frame.
6. `MediaCodec` emits H.264 access units and `MediaMuxer` writes the MP4 video track.
7. Codec, surface, EGL, muxer, and file descriptors are released in `finally` cleanup.

The result is a silent turntable preview at 720p or 1080p, 24/30/60 FPS, 3–20 seconds. It does not evaluate skeletal/timeline animation, sample image textures, render PBR lighting, or include audio.
