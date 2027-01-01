pub mod rig;
pub mod glb_mesh;
use base64::Engine;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jbyte, jbyteArray, jboolean, jfloat, jfloatArray, jint, jstring};
use jni::JNIEnv;
use serde_json::{json, Value};
use std::collections::HashSet;
use std::sync::{Mutex, OnceLock};

mod editor_history;
mod animation;
mod glb_import;
mod scene_v2;
use editor_history::EditorHistory;

static EDITOR_HISTORY: OnceLock<Mutex<EditorHistory>> = OnceLock::new();

fn editor_history() -> &'static Mutex<EditorHistory> {
    EDITOR_HISTORY.get_or_init(|| Mutex::new(EditorHistory::default()))
}

const VERSION: &str = "Astra3D Rust Core 0.5.0";

fn read_java_string(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value).map(String::from).map_err(|error| error.to_string())
}

fn read_java_bytes(env: &mut JNIEnv, value: &JByteArray) -> Result<Vec<u8>, String> {
    let length = env.get_array_length(value).map_err(|error| error.to_string())?;
    if length <= 0 { return Err("GLB byte array is empty".to_string()); }
    let mut signed = vec![0 as jbyte; length as usize];
    env.get_byte_array_region(value, 0, &mut signed).map_err(|error| error.to_string())?;
    Ok(signed.into_iter().map(|byte| byte as u8).collect())
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeInspectGlb(
    mut env: JNIEnv,
    _this: JObject,
    payload: JByteArray,
) -> jstring {
    let result = read_java_bytes(&mut env, &payload)
        .and_then(|bytes| glb_import::inspect_glb_json(&bytes));
    match result {
        Ok(report) => env.new_string(report).expect("GLB report string").into_raw(),
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeValidateSceneV2(
    mut env: JNIEnv,
    _this: JObject,
    payload: JString,
) -> jstring {
    let result = read_java_string(&mut env, &payload)
        .and_then(|source| scene_v2::validate_scene_v2(&source));
    match result {
        Ok(report) => env.new_string(report).expect("scene validation report").into_raw(),
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeEvaluateCurve(
    mut env: JNIEnv,
    _this: JObject,
    payload: JString,
    time: jfloat,
) -> jfloat {
    let result = read_java_string(&mut env, &payload)
        .and_then(|source| animation::evaluate_curve_json(&source, time));
    match result {
        Ok(value) => value,
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            0.0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeVersion(
    mut env: JNIEnv,
    _this: JObject,
) -> jstring {
    env.new_string(VERSION).expect("Java string").into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativePrimitiveVertices(
    mut env: JNIEnv,
    _this: JObject,
    kind: jint,
) -> jfloatArray {
    let vertices = primitive_vertices(kind);
    let array = env
        .new_float_array(vertices.len() as i32)
        .expect("allocate vertex array");
    env.set_float_array_region(&array, 0, &vertices)
        .expect("write vertex data");
    array.into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeExportGlb(
    mut env: JNIEnv,
    _this: JObject,
    payload: JString,
) -> jbyteArray {
    let source: String = match env.get_string(&payload) {
        Ok(value) => value.into(),
        Err(error) => {
            let message = error.to_string();
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            return std::ptr::null_mut();
        }
    };

    let bytes = match build_glb(&source) {
        Ok(bytes) => bytes,
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            return std::ptr::null_mut();
        }
    };

    let signed: Vec<jbyte> = bytes.iter().map(|byte| *byte as jbyte).collect();
    let array = match env.new_byte_array(signed.len() as i32) {
        Ok(array) => array,
        Err(error) => {
            let message = error.to_string();
            let _ = env.throw_new("java/lang/OutOfMemoryError", message.as_str());
            return std::ptr::null_mut();
        }
    };
    if let Err(error) = env.set_byte_array_region(&array, 0, &signed) {
        let message = error.to_string();
        let _ = env.throw_new("java/lang/RuntimeException", message.as_str());
        return std::ptr::null_mut();
    }
    array.into_raw() as jbyteArray
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeHistoryPush(
    mut env: JNIEnv,
    _this: JObject,
    payload: JString,
) {
    let snapshot: String = match env.get_string(&payload) {
        Ok(value) => value.into(),
        Err(error) => {
            let message = error.to_string();
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            return;
        }
    };
    if let Ok(mut history) = editor_history().lock() {
        history.checkpoint(snapshot);
    } else {
        let _ = env.throw_new("java/lang/IllegalStateException", "Editor history lock is unavailable");
    }
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeHistoryUndo(
    mut env: JNIEnv,
    _this: JObject,
    current: JString,
) -> jstring {
    let snapshot: String = match env.get_string(&current) {
        Ok(value) => value.into(),
        Err(error) => {
            let message = error.to_string();
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            return std::ptr::null_mut();
        }
    };
    let restored = editor_history().lock().ok().and_then(|mut history| history.undo(snapshot));
    env.new_string(restored.unwrap_or_default()).expect("history result string").into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeHistoryRedo(
    mut env: JNIEnv,
    _this: JObject,
    current: JString,
) -> jstring {
    let snapshot: String = match env.get_string(&current) {
        Ok(value) => value.into(),
        Err(error) => {
            let message = error.to_string();
            let _ = env.throw_new("java/lang/IllegalArgumentException", message.as_str());
            return std::ptr::null_mut();
        }
    };
    let restored = editor_history().lock().ok().and_then(|mut history| history.redo(snapshot));
    env.new_string(restored.unwrap_or_default()).expect("history result string").into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeHistoryReset(
    _env: JNIEnv,
    _this: JObject,
) {
    if let Ok(mut history) = editor_history().lock() {
        history.clear();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeHistoryCanUndo(
    _env: JNIEnv,
    _this: JObject,
) -> jboolean {
    editor_history().lock().map(|history| if history.can_undo() { 1 } else { 0 }).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_astra3d_app_NativeBridge_nativeHistoryCanRedo(
    _env: JNIEnv,
    _this: JObject,
) -> jboolean {
    editor_history().lock().map(|history| if history.can_redo() { 1 } else { 0 }).unwrap_or(0)
}

fn primitive_vertices(kind: i32) -> Vec<f32> {
    match kind {
        1 => sphere(32, 20),
        2 => cylinder(40),
        _ => cube(),
    }
}

fn vertex(output: &mut Vec<f32>, position: [f32; 3], color: [f32; 3]) {
    output.extend_from_slice(&[
        position[0], position[1], position[2], color[0], color[1], color[2],
    ]);
}

fn triangle(
    output: &mut Vec<f32>,
    a: [f32; 3],
    b: [f32; 3],
    c: [f32; 3],
    color: [f32; 3],
) {
    vertex(output, a, color);
    vertex(output, b, color);
    vertex(output, c, color);
}

fn cube() -> Vec<f32> {
    let mut output = Vec::with_capacity(36 * 6);
    let faces = [
        ([-0.5, -0.5, 0.5], [0.5, -0.5, 0.5], [0.5, 0.5, 0.5], [-0.5, 0.5, 0.5], [0.25, 0.75, 0.58]),
        ([0.5, -0.5, -0.5], [-0.5, -0.5, -0.5], [-0.5, 0.5, -0.5], [0.5, 0.5, -0.5], [0.20, 0.58, 0.48]),
        ([-0.5, 0.5, 0.5], [0.5, 0.5, 0.5], [0.5, 0.5, -0.5], [-0.5, 0.5, -0.5], [0.38, 0.82, 0.65]),
        ([-0.5, -0.5, -0.5], [0.5, -0.5, -0.5], [0.5, -0.5, 0.5], [-0.5, -0.5, 0.5], [0.16, 0.48, 0.40]),
        ([0.5, -0.5, 0.5], [0.5, -0.5, -0.5], [0.5, 0.5, -0.5], [0.5, 0.5, 0.5], [0.29, 0.69, 0.54]),
        ([-0.5, -0.5, -0.5], [-0.5, -0.5, 0.5], [-0.5, 0.5, 0.5], [-0.5, 0.5, -0.5], [0.22, 0.55, 0.44]),
    ];
    for (a, b, c, d, color) in faces {
        triangle(&mut output, a, b, c, color);
        triangle(&mut output, a, c, d, color);
    }
    output
}

fn sphere(segments: usize, rings: usize) -> Vec<f32> {
    let mut output = Vec::new();
    for y in 0..rings {
        let p0 = std::f32::consts::PI * (y as f32 / rings as f32 - 0.5);
        let p1 = std::f32::consts::PI * ((y + 1) as f32 / rings as f32 - 0.5);
        for x in 0..segments {
            let t0 = x as f32 / segments as f32 * std::f32::consts::TAU;
            let t1 = (x + 1) as f32 / segments as f32 * std::f32::consts::TAU;
            let point = |p: f32, t: f32| [p.cos() * t.cos() * 0.65, p.sin() * 0.65, p.cos() * t.sin() * 0.65];
            let a = point(p0, t0);
            let b = point(p0, t1);
            let c = point(p1, t1);
            let d = point(p1, t0);
            let color = [0.34, 0.72, 0.88];
            triangle(&mut output, a, b, c, color);
            triangle(&mut output, a, c, d, color);
        }
    }
    output
}

fn cylinder(segments: usize) -> Vec<f32> {
    let mut output = Vec::new();
    for index in 0..segments {
        let a = index as f32 / segments as f32 * std::f32::consts::TAU;
        let b = (index + 1) as f32 / segments as f32 * std::f32::consts::TAU;
        let p0 = [a.cos() * 0.5, -0.6, a.sin() * 0.5];
        let p1 = [b.cos() * 0.5, -0.6, b.sin() * 0.5];
        let p2 = [b.cos() * 0.5, 0.6, b.sin() * 0.5];
        let p3 = [a.cos() * 0.5, 0.6, a.sin() * 0.5];
        triangle(&mut output, p0, p1, p2, [0.82, 0.56, 0.30]);
        triangle(&mut output, p0, p2, p3, [0.82, 0.56, 0.30]);
        triangle(&mut output, [0.0, 0.6, 0.0], p3, p2, [0.95, 0.72, 0.42]);
        triangle(&mut output, [0.0, -0.6, 0.0], p1, p0, [0.62, 0.38, 0.20]);
    }
    output
}

fn read_vec3(value: Option<&Value>, fallback: [f32; 3]) -> [f32; 3] {
    let Some(array) = value.and_then(Value::as_array) else { return fallback; };
    if array.len() != 3 { return fallback; }
    [
        array[0].as_f64().unwrap_or(fallback[0] as f64) as f32,
        array[1].as_f64().unwrap_or(fallback[1] as f64) as f32,
        array[2].as_f64().unwrap_or(fallback[2] as f64) as f32,
    ]
}

fn read_vec4(value: Option<&Value>, fallback: [f32; 4]) -> [f32; 4] {
    let Some(array) = value.and_then(Value::as_array) else { return fallback; };
    if array.len() != 4 { return fallback; }
    [
        array[0].as_f64().unwrap_or(fallback[0] as f64) as f32,
        array[1].as_f64().unwrap_or(fallback[1] as f64) as f32,
        array[2].as_f64().unwrap_or(fallback[2] as f64) as f32,
        array[3].as_f64().unwrap_or(fallback[3] as f64) as f32,
    ]
}

fn push_f32(buffer: &mut Vec<u8>, value: f32) {
    buffer.extend_from_slice(&value.to_le_bytes());
}

fn pad4(buffer: &mut Vec<u8>, pad: u8) {
    while buffer.len() % 4 != 0 { buffer.push(pad); }
}

fn append_float_attribute(buffer: &mut Vec<u8>, values: &[f32]) -> (usize, usize) {
    pad4(buffer, 0);
    let offset = buffer.len();
    for value in values { push_f32(buffer, *value); }
    (offset, buffer.len() - offset)
}

fn normal_for_triangle(a: [f32; 3], b: [f32; 3], c: [f32; 3]) -> [f32; 3] {
    let u = [b[0] - a[0], b[1] - a[1], b[2] - a[2]];
    let v = [c[0] - a[0], c[1] - a[1], c[2] - a[2]];
    let n = [u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]];
    let length = (n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt();
    if length.is_finite() && length > 1.0e-8 {
        return [n[0] / length, n[1] / length, n[2] / length];
    }

    // Pole triangles on UV spheres may be degenerate. Use the radial direction
    // so exported normals remain finite and unit length for glTF validators.
    let center = [a[0] + b[0] + c[0], a[1] + b[1] + c[1], a[2] + b[2] + c[2]];
    let center_length = (center[0] * center[0] + center[1] * center[1] + center[2] * center[2]).sqrt();
    if center_length.is_finite() && center_length > 1.0e-8 {
        return [center[0] / center_length, center[1] / center_length, center[2] / center_length];
    }

    [0.0, 1.0, 0.0]
}

fn uv_for_position(kind: i32, point: [f32; 3]) -> [f32; 2] {
    match kind {
        1 => {
            let u = 0.5 + point[2].atan2(point[0]) / std::f32::consts::TAU;
            let v = 0.5 + (point[1] / 0.65).clamp(-1.0, 1.0).asin() / std::f32::consts::PI;
            [u, v]
        }
        2 if point[1].abs() > 0.599 => [0.5 + point[0], 0.5 + point[2]],
        2 => [0.5 + point[2].atan2(point[0]) / std::f32::consts::TAU, (point[1] + 0.6) / 1.2],
        _ => {
            let ax = point[0].abs();
            let ay = point[1].abs();
            let az = point[2].abs();
            if ax >= ay && ax >= az { [point[2] + 0.5, point[1] + 0.5] }
            else if ay >= ax && ay >= az { [point[0] + 0.5, point[2] + 0.5] }
            else { [point[0] + 0.5, point[1] + 0.5] }
        }
    }
}

pub fn build_glb(source: &str) -> Result<Vec<u8>, String> {
    let document: Value = serde_json::from_str(source).map_err(|error| format!("Invalid scene JSON: {error}"))?;
    let nodes = document.get("nodes").and_then(Value::as_array).ok_or("Scene must contain a nodes array")?;
    if nodes.is_empty() { return Err("Scene contains no objects to export".to_string()); }
    if nodes.len() > 1000 { return Err("Export limit exceeded: maximum 1000 nodes".to_string()); }

    let materials = document.get("materials").and_then(Value::as_array).cloned().unwrap_or_default();
    let mut binary = Vec::<u8>::new();
    let mut buffer_views = Vec::<Value>::new();
    let mut accessors = Vec::<Value>::new();
    let mut meshes = Vec::<Value>::new();
    let mut gltf_nodes = Vec::<Value>::new();
    let mut images = Vec::<Value>::new();
    let mut textures = Vec::<Value>::new();
    let mut samplers = Vec::<Value>::new();
    let mut materials_out = Vec::<Value>::new();

    // Each object is kept as its own glTF mesh, preserving the scene object list.
    for (node_index, node) in nodes.iter().enumerate() {
        let kind = node.get("kind").and_then(Value::as_i64).unwrap_or(0) as i32;
        let raw = primitive_vertices(kind);
        if raw.is_empty() || raw.len() % 18 != 0 { return Err(format!("Object {node_index} has invalid triangle data")); }

        let mut positions = Vec::<f32>::with_capacity(raw.len() / 2);
        let mut colors = Vec::<f32>::with_capacity(raw.len() / 2);
        let mut normals = Vec::<f32>::with_capacity(raw.len() / 2);
        let mut uvs = Vec::<f32>::with_capacity(raw.len() / 3);
        let mut min = [f32::INFINITY; 3];
        let mut max = [f32::NEG_INFINITY; 3];

        for triangle in raw.chunks_exact(18) {
            let a = [triangle[0], triangle[1], triangle[2]];
            let b = [triangle[6], triangle[7], triangle[8]];
            let c = [triangle[12], triangle[13], triangle[14]];
            let normal = normal_for_triangle(a, b, c);
            for vertex in triangle.chunks_exact(6) {
                for axis in 0..3 {
                    positions.push(vertex[axis]);
                    min[axis] = min[axis].min(vertex[axis]);
                    max[axis] = max[axis].max(vertex[axis]);
                    normals.push(normal[axis]);
                    colors.push(vertex[axis + 3].clamp(0.0, 1.0));
                }
                let uv = uv_for_position(kind, [vertex[0], vertex[1], vertex[2]]);
                uvs.push(uv[0]);
                uvs.push(uv[1]);
            }
        }
        let vertex_count = (positions.len() / 3) as u64;
        let (position_offset, position_length) = append_float_attribute(&mut binary, &positions);
        let position_view = buffer_views.len();
        buffer_views.push(json!({"buffer":0,"byteOffset":position_offset,"byteLength":position_length,"target":34962}));
        let position_accessor = accessors.len();
        accessors.push(json!({"bufferView":position_view,"componentType":5126,"count":vertex_count,"type":"VEC3","min":min,"max":max}));

        let (normal_offset, normal_length) = append_float_attribute(&mut binary, &normals);
        let normal_view = buffer_views.len();
        buffer_views.push(json!({"buffer":0,"byteOffset":normal_offset,"byteLength":normal_length,"target":34962}));
        let normal_accessor = accessors.len();
        accessors.push(json!({"bufferView":normal_view,"componentType":5126,"count":vertex_count,"type":"VEC3"}));

        let (color_offset, color_length) = append_float_attribute(&mut binary, &colors);
        let color_view = buffer_views.len();
        buffer_views.push(json!({"buffer":0,"byteOffset":color_offset,"byteLength":color_length,"target":34962}));
        let color_accessor = accessors.len();
        accessors.push(json!({"bufferView":color_view,"componentType":5126,"count":vertex_count,"type":"VEC3"}));

        let (uv_offset, uv_length) = append_float_attribute(&mut binary, &uvs);
        let uv_view = buffer_views.len();
        buffer_views.push(json!({"buffer":0,"byteOffset":uv_offset,"byteLength":uv_length,"target":34962}));
        let uv_accessor = accessors.len();
        accessors.push(json!({"bufferView":uv_view,"componentType":5126,"count":vertex_count,"type":"VEC2"}));

        let material_index = node.get("materialIndex").and_then(Value::as_u64).unwrap_or(0) as usize;
        let material_index = material_index.min(materials.len().saturating_sub(1));
        meshes.push(json!({
            "name": node.get("name").and_then(Value::as_str).unwrap_or("Astra Mesh"),
            "primitives": [{
                "attributes": {"POSITION":position_accessor,"NORMAL":normal_accessor,"COLOR_0":color_accessor,"TEXCOORD_0":uv_accessor},
                "material": material_index,
                "mode": 4
            }]
        }));

        let mut gltf_node = json!({
            "name": node.get("name").and_then(Value::as_str).unwrap_or("Object"),
            "mesh": node_index
        });
        let translation = read_vec3(node.get("translation"), [0.0, 0.0, 0.0]);
        let rotation = read_vec4(node.get("rotation"), [0.0, 0.0, 0.0, 1.0]);
        let scale = read_vec3(node.get("scale"), [1.0, 1.0, 1.0]);
        if let Some(object) = gltf_node.as_object_mut() {
            object.insert("translation".to_string(), json!(translation));
            object.insert("rotation".to_string(), json!(rotation));
            object.insert("scale".to_string(), json!(scale));
        }
        gltf_nodes.push(gltf_node);
    }

    if materials.is_empty() {
        materials_out.push(json!({
            "name":"Astra Default PBR",
            "pbrMetallicRoughness":{"baseColorFactor":[0.82,0.90,0.86,1.0],"metallicFactor":0.05,"roughnessFactor":0.62}
        }));
    } else {
        for material in &materials {
            let base_color = read_vec4(material.get("baseColor"), [0.82, 0.90, 0.86, 1.0]);
            let metallic = material.get("metallic").and_then(Value::as_f64).unwrap_or(0.05).clamp(0.0, 1.0);
            let roughness = material.get("roughness").and_then(Value::as_f64).unwrap_or(0.62).clamp(0.0, 1.0);
            let mut pbr = json!({
                "baseColorFactor":base_color,
                "metallicFactor":metallic,
                "roughnessFactor":roughness
            });

            // A base-color image may be embedded directly in the GLB BIN chunk.
            if let Some(encoded) = material.get("baseColorTextureBase64").and_then(Value::as_str) {
                let mime = material.get("baseColorTextureMimeType").and_then(Value::as_str).unwrap_or("image/png");
                if mime != "image/png" && mime != "image/jpeg" { return Err("GLB base color texture must be PNG or JPEG".to_string()); }
                let decoded = base64::engine::general_purpose::STANDARD.decode(encoded)
                    .map_err(|error| format!("Invalid base color texture base64: {error}"))?;
                if decoded.is_empty() || decoded.len() > 32 * 1024 * 1024 { return Err("Texture must be between 1 byte and 32 MiB".to_string()); }
                let valid_png = decoded.starts_with(b"\x89PNG\r\n\x1a\n");
                let valid_jpeg = decoded.starts_with(&[0xFF, 0xD8, 0xFF]);
                if (mime == "image/png" && !valid_png) || (mime == "image/jpeg" && !valid_jpeg) {
                    return Err("Texture bytes do not match the declared PNG/JPEG MIME type".to_string());
                }
                pad4(&mut binary, 0);
                let offset = binary.len();
                binary.extend_from_slice(&decoded);
                let view_index = buffer_views.len();
                buffer_views.push(json!({"buffer":0,"byteOffset":offset,"byteLength":decoded.len()}));
                let image_index = images.len();
                images.push(json!({"name":format!("{} Base Color", material.get("name").and_then(Value::as_str).unwrap_or("Material")),"bufferView":view_index,"mimeType":mime}));
                if samplers.is_empty() { samplers.push(json!({"magFilter":9729,"minFilter":9987,"wrapS":10497,"wrapT":10497})); }
                let texture_index = textures.len();
                textures.push(json!({"sampler":0,"source":image_index}));
                pbr["baseColorTexture"] = json!({"index":texture_index,"texCoord":0});
            }

            let mut material_out = json!({
                "name":material.get("name").and_then(Value::as_str).unwrap_or("Astra Material"),
                "pbrMetallicRoughness":pbr,
                "doubleSided":material.get("doubleSided").and_then(Value::as_bool).unwrap_or(false)
            });
            if let Some(emissive) = material.get("emissive") {
                material_out["emissiveFactor"] = json!(read_vec3(Some(emissive), [0.0,0.0,0.0]));
            }
            materials_out.push(material_out);
        }
    }

    // Preserve parent/child relationships. Invalid parents are rejected instead of silently flattened.
    let mut children: Vec<Vec<usize>> = vec![Vec::new(); nodes.len()];
    let mut roots = Vec::<usize>::new();
    let mut parents = vec![None::<usize>; nodes.len()];
    for (index, node) in nodes.iter().enumerate() {
        match node.get("parentIndex") {
            None | Some(Value::Null) => roots.push(index),
            Some(value) => {
                let parent = value.as_u64().ok_or_else(|| format!("Object {index} has a non-integer parent index"))? as usize;
                if parent >= nodes.len() || parent == index { return Err(format!("Object {index} has an invalid parent index")); }
                parents[index] = Some(parent);
                children[parent].push(index);
            }
        }
    }
    // Reject cycles; glTF node hierarchies must form a directed forest.
    for start in 0..nodes.len() {
        let mut visited = HashSet::new();
        let mut cursor = Some(start);
        while let Some(index) = cursor {
            if !visited.insert(index) { return Err(format!("Scene hierarchy contains a cycle through node {index}")); }
            cursor = parents[index];
        }
    }
    for (index, child_list) in children.iter().enumerate() {
        if !child_list.is_empty() { gltf_nodes[index]["children"] = json!(child_list); }
    }

    let mut root = json!({
        "asset":{"version":"2.0","generator":"Astra3D Rust Scene Exporter 0.4.0","extras":{"projectName":document.get("assetName").and_then(Value::as_str).unwrap_or("Astra3D Scene")}},
        "scene":0,
        "scenes":[{"name":"Astra3D Scene","nodes":roots}],
        "nodes":gltf_nodes,
        "meshes":meshes,
        "materials":materials_out,
        "accessors":accessors,
        "bufferViews":buffer_views,
        "buffers":[{"byteLength":0}]
    });

    if !images.is_empty() { root["images"] = json!(images); root["textures"] = json!(textures); root["samplers"] = json!(samplers); }

    // Optional transform animation channels: input times and output values are written as accessors.
    let animation_values = document.get("animations").and_then(Value::as_array).cloned().unwrap_or_default();
    let mut animations_out = Vec::<Value>::new();
    for animation in animation_values {
        let channels_in = animation.get("channels").and_then(Value::as_array).cloned().unwrap_or_default();
        let mut samplers_out = Vec::<Value>::new();
        let mut channels_out = Vec::<Value>::new();
        for channel in channels_in {
            let node_index = channel.get("node").and_then(Value::as_u64).unwrap_or(0) as usize;
            if node_index >= nodes.len() { return Err("Animation channel refers to a missing node".to_string()); }
            let path = channel.get("path").and_then(Value::as_str).unwrap_or("rotation");
            let dimensions = match path { "translation" | "scale" => 3, "rotation" => 4, _ => continue };
            let times = channel.get("times").and_then(Value::as_array).ok_or("Animation channel has no times")?;
            let values = channel.get("values").and_then(Value::as_array).ok_or("Animation channel has no values")?;
            if times.is_empty() || times.len() != values.len() { return Err("Animation input/output key counts do not match".to_string()); }
            let mut input = Vec::<f32>::new();
            for time in times { input.push(time.as_f64().unwrap_or(0.0) as f32); }
            if input.iter().any(|time| !time.is_finite()) || input.windows(2).any(|pair| pair[1] <= pair[0]) { return Err("Animation key times must be finite and strictly ascending".to_string()); }
            let interpolation = channel.get("interpolation").and_then(Value::as_str).unwrap_or("LINEAR");
            if interpolation != "LINEAR" && interpolation != "STEP" { return Err("This exporter currently supports LINEAR and STEP interpolation".to_string()); }
            let mut output = Vec::<f32>::new();
            for value in values {
                let array = value.as_array().ok_or("Animation output value must be an array")?;
                if array.len() != dimensions { return Err("Animation output vector has the wrong dimension".to_string()); }
                for component in array { output.push(component.as_f64().unwrap_or(0.0) as f32); }
            }
            let (input_offset, input_length) = append_float_attribute(&mut binary, &input);
            let input_view = buffer_views.len(); buffer_views.push(json!({"buffer":0,"byteOffset":input_offset,"byteLength":input_length}));
            let input_accessor = accessors.len(); accessors.push(json!({"bufferView":input_view,"componentType":5126,"count":input.len(),"type":"SCALAR","min":[input[0]],"max":[*input.last().unwrap()]}));
            let (output_offset, output_length) = append_float_attribute(&mut binary, &output);
            let output_view = buffer_views.len(); buffer_views.push(json!({"buffer":0,"byteOffset":output_offset,"byteLength":output_length}));
            let output_accessor = accessors.len(); accessors.push(json!({"bufferView":output_view,"componentType":5126,"count":values.len(),"type":if dimensions==4 {"VEC4"} else {"VEC3"}}));
            let sampler_index = samplers_out.len();
            samplers_out.push(json!({"input":input_accessor,"output":output_accessor,"interpolation":interpolation}));
            channels_out.push(json!({"sampler":sampler_index,"target":{"node":node_index,"path":path}}));
        }
        if !channels_out.is_empty() {
            animations_out.push(json!({"name":animation.get("name").and_then(Value::as_str).unwrap_or("Astra Animation"),"samplers":samplers_out,"channels":channels_out}));
        }
    }
    if !animations_out.is_empty() { root["animations"] = json!(animations_out); }

    // Animation channels may append accessors and buffer views after mesh data.
    root["accessors"] = json!(accessors);
    root["bufferViews"] = json!(buffer_views);
    root["buffers"][0]["byteLength"] = json!(binary.len());
    let mut json_bytes = serde_json::to_vec(&root).map_err(|error| format!("Could not encode glTF JSON: {error}"))?;
    pad4(&mut json_bytes, b' ');
    pad4(&mut binary, 0);

    let total_length = 12usize + 8 + json_bytes.len() + 8 + binary.len();
    let total_length_u32 = u32::try_from(total_length).map_err(|_| "GLB exceeds 4 GiB".to_string())?;
    let mut glb = Vec::<u8>::with_capacity(total_length);
    glb.extend_from_slice(&0x4654_6C67u32.to_le_bytes()); // 'glTF'
    glb.extend_from_slice(&2u32.to_le_bytes());
    glb.extend_from_slice(&total_length_u32.to_le_bytes());
    glb.extend_from_slice(&(json_bytes.len() as u32).to_le_bytes());
    glb.extend_from_slice(&0x4E4F_534Au32.to_le_bytes()); // JSON
    glb.extend_from_slice(&json_bytes);
    glb.extend_from_slice(&(binary.len() as u32).to_le_bytes());
    glb.extend_from_slice(&0x004E_4942u32.to_le_bytes()); // BIN
    glb.extend_from_slice(&binary);
    Ok(glb)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn primitive_vertex_layout_is_valid() {
        for mesh in [cube(), sphere(12, 8), cylinder(16)] {
            assert_eq!(mesh.len() % 6, 0);
            assert!(mesh.iter().all(|value| value.is_finite()));
        }
    }

    #[test]
    fn cube_has_36_vertices() { assert_eq!(cube().len(), 36 * 6); }

    #[test]
    fn degenerate_triangle_normal_is_unit_length() {
        let point = [0.0, 0.65, 0.0];
        let normal = normal_for_triangle(point, point, point);
        let length = (normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]).sqrt();
        assert!(length.is_finite());
        assert!((length - 1.0).abs() < 1.0e-5);
    }


    #[test]
    fn glb_rejects_parent_cycles() {
        let scene = r#"{"nodes":[{"name":"A","kind":0,"parentIndex":1},{"name":"B","kind":1,"parentIndex":0}],"materials":[]}"#;
        assert!(build_glb(scene).unwrap_err().contains("cycle"));
    }

    #[test]
    fn glb_header_and_length_are_valid() {
        let scene = r#"{"assetName":"Smoke Test","nodes":[{"name":"Cube","kind":0}],"materials":[{"name":"Green","baseColor":[0.2,0.8,0.5,1.0],"metallic":0.1,"roughness":0.5}]}"#;
        let glb = build_glb(scene).expect("GLB export");
        assert_eq!(&glb[0..4], b"glTF");
        assert_eq!(u32::from_le_bytes(glb[4..8].try_into().unwrap()), 2);
        assert_eq!(u32::from_le_bytes(glb[8..12].try_into().unwrap()) as usize, glb.len());
    }
}
