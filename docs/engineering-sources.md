# Engineering Sources and Component Strategy

Astra3D intentionally uses a set of independent, replaceable building blocks rather than treating one engine as the whole application.

## Product and editor research

- Prisma3D Google Play feature listing: https://play.google.com/store/apps/details?id=com.prisma3D.prisma3D — feature baseline for mobile modeling, sculpting, material/texture authoring, scene cameras/lights, keyframe animation, rigging, video output and model interchange.
- Blender Manual — Workspaces: https://docs.blender.org/manual/en/latest/interface/window_system/workspaces.html — reference for task-oriented Modeling, Sculpting, UV Editing, Shading, Animation and Rendering workspaces, plus the viewport / Outliner / Properties / Timeline composition.

## Standards and Android platform

- Khronos glTF 2.0 Specification: https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html
- Khronos GLB layout and embedded resource model: https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html#binary-gltf
- Khronos glTF Validator: https://github.com/KhronosGroup/glTF-Validator
- Android MediaCodec: https://developer.android.com/reference/android/media/MediaCodec
- Android MediaMuxer: https://developer.android.com/reference/android/media/MediaMuxer
- Android Storage Access Framework: https://developer.android.com/guide/topics/providers/document-provider
- Android OpenGL ES: https://developer.android.com/develop/ui/views/graphics/opengl/about-opengl

## Renderer and runtime options

- Google Filament: https://github.com/google/filament — candidate for real-time PBR rendering and GLB runtime loading through gltfio.
- wgpu: https://wgpu.rs/ — candidate for a Rust-native renderer backend.
- Bevy: https://bevyengine.org/ — candidate ECS and engine infrastructure, not the editor document model itself.

## Additional implementation references

- BeautifulRust skills repository: https://github.com/morganlinton/BeautifulRust — coding-agent guidance for Rust best practices, review, and porting. It is a development-quality reference, not a rendering engine or runtime dependency.
- Prisma Engine: https://github.com/deni2312/prisma-engine — architecture study reference for scene/rendering/animation concepts. Its C++ engine code is not linked into this Android app.

## Libraries used in this milestone

- Rust `jni`: native bridge between Android/Kotlin and Rust.
- Rust `serde_json`: structured scene snapshot parsing and glTF JSON serialization.
- Rust `base64`: embedded image texture decoding for GLB binary output.
- Kotlin / Jetpack Compose + Material 3: mobile editor interface.
- Android `MediaCodec`, EGL14 and `MediaMuxer`: local H.264 MP4 generation.
- Khronos `gltf-validator`: CI validation of generated GLB fixture assets.

## Why these boundaries

- glTF / GLB is an interchange format, not the native authoring document. Astra3D will eventually retain editable topology, modifier stacks, and authoring metadata in its own project format.
- `MediaCodec` and `MediaMuxer` avoid introducing a separate FFmpeg build for basic H.264/MP4 output on Android.
- Filament is a runtime renderer, not a substitute for mesh-editing topology or the Rust scene model.
- wgpu/Vulkan should be added after device profiling; the initial GLES renderer keeps the first Android surface path small and testable.
