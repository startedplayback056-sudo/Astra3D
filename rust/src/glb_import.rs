//! Bounded GLB 2.0 container reader used by the 0.5 native inspection bridge.
//!
//! This module validates the GLB container and parses its glTF JSON document.
//! It deliberately preserves the source file as an input-side asset: decoding
//! arbitrary accessors into the current 0.4 primitive-only viewport is a later
//! integration step, not something this inspector claims to do.

use serde_json::{json, Value};

const GLB_MAGIC: &[u8; 4] = b"glTF";
const GLB_VERSION: u32 = 2;
const JSON_CHUNK_TYPE: u32 = 0x4E4F534A;
const BIN_CHUNK_TYPE: u32 = 0x004E4942;
const MAX_GLB_BYTES: usize = 64 * 1024 * 1024;

fn read_u32_le(bytes: &[u8], offset: usize) -> Result<u32, String> {
    let end = offset.checked_add(4).ok_or("GLB offset overflow")?;
    let slice = bytes.get(offset..end).ok_or("Truncated GLB header or chunk header")?;
    Ok(u32::from_le_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

/// Parse a binary glTF container and return its JSON document and BIN chunk size.
pub fn parse_glb(bytes: &[u8]) -> Result<(Value, usize), String> {
    if bytes.len() < 12 {
        return Err("GLB is shorter than the 12-byte header".to_string());
    }
    if bytes.len() > MAX_GLB_BYTES {
        return Err("GLB exceeds the 64 MiB inspection limit".to_string());
    }
    if bytes.get(0..4) != Some(GLB_MAGIC.as_slice()) {
        return Err("Invalid GLB magic; expected 'glTF'".to_string());
    }

    let version = read_u32_le(bytes, 4)?;
    if version != GLB_VERSION {
        return Err(format!("Unsupported GLB container version {version}; expected 2"));
    }

    let declared_length = read_u32_le(bytes, 8)? as usize;
    if declared_length != bytes.len() {
        return Err(format!(
            "GLB length mismatch: header says {declared_length} bytes, received {}",
            bytes.len()
        ));
    }

    let mut cursor = 12usize;
    let mut document: Option<Value> = None;
    let mut binary_length = 0usize;
    let mut binary_seen = false;

    while cursor < bytes.len() {
        let chunk_length = read_u32_le(bytes, cursor)? as usize;
        let chunk_type = read_u32_le(bytes, cursor + 4)?;
        cursor = cursor.checked_add(8).ok_or("GLB chunk offset overflow")?;
        let chunk_end = cursor
            .checked_add(chunk_length)
            .ok_or("GLB chunk length overflow")?;
        if chunk_end > bytes.len() {
            return Err("GLB chunk extends beyond the declared file length".to_string());
        }
        if chunk_length % 4 != 0 {
            return Err("GLB chunk length is not 4-byte aligned".to_string());
        }

        match chunk_type {
            JSON_CHUNK_TYPE => {
                if document.is_some() {
                    return Err("GLB contains more than one JSON chunk".to_string());
                }
                if cursor != 20 {
                    return Err("The GLB JSON chunk must be the first chunk".to_string());
                }
                let mut end = chunk_end;
                while end > cursor && (bytes[end - 1] == 0 || bytes[end - 1].is_ascii_whitespace()) {
                    end -= 1;
                }
                let json_bytes = &bytes[cursor..end];
                let parsed: Value = serde_json::from_slice(json_bytes)
                    .map_err(|error| format!("Invalid glTF JSON chunk: {error}"))?;
                let asset_version = parsed
                    .get("asset")
                    .and_then(|asset| asset.get("version"))
                    .and_then(Value::as_str)
                    .ok_or("glTF document is missing asset.version")?;
                if asset_version != "2.0" {
                    return Err(format!("Unsupported glTF asset version '{asset_version}'"));
                }
                document = Some(parsed);
            }
            BIN_CHUNK_TYPE => {
                if document.is_none() {
                    return Err("GLB BIN chunk appeared before the JSON chunk".to_string());
                }
                if binary_seen {
                    return Err("GLB contains more than one BIN chunk".to_string());
                }
                binary_seen = true;
                binary_length = chunk_length;
            }
            _ => {
                // Unknown extension chunks are permitted by the GLB container
                // specification. They are skipped but not interpreted here.
            }
        }
        cursor = chunk_end;
    }

    let document = document.ok_or("GLB does not contain a JSON chunk")?;
    if let Some(buffers) = document.get("buffers").and_then(Value::as_array) {
        for buffer in buffers {
            let byte_length = buffer.get("byteLength").and_then(Value::as_u64).unwrap_or(0) as usize;
            let has_uri = buffer.get("uri").and_then(Value::as_str).is_some();
            if !has_uri && byte_length > binary_length {
                return Err(format!(
                    "glTF buffer requires {byte_length} bytes but the GLB BIN chunk has {binary_length}"
                ));
            }
        }
    }

    Ok((document, binary_length))
}

fn array_len(document: &Value, key: &str) -> usize {
    document.get(key).and_then(Value::as_array).map_or(0, Vec::len)
}

/// Return a compact JSON report suitable for the Android JNI bridge.
pub fn inspect_glb_json(bytes: &[u8]) -> Result<String, String> {
    let (document, binary_length) = parse_glb(bytes)?;
    let mut warnings = Vec::<String>::new();

    if let Some(buffers) = document.get("buffers").and_then(Value::as_array) {
        if buffers.iter().any(|buffer| buffer.get("uri").and_then(Value::as_str).is_some()) {
            warnings.push("The document references external or data-URI buffers; they are not embedded in the GLB BIN chunk.".to_string());
        }
    }
    if let Some(images) = document.get("images").and_then(Value::as_array) {
        if images.iter().any(|image| image.get("uri").and_then(Value::as_str).is_some()) {
            warnings.push("One or more images use URI references. The Android importer must resolve those assets separately.".to_string());
        }
    }
    if let Some(extensions) = document.get("extensionsRequired").and_then(Value::as_array) {
        if !extensions.is_empty() {
            let names = extensions.iter().filter_map(Value::as_str).collect::<Vec<_>>().join(", ");
            warnings.push(format!("Required glTF extensions need dedicated support: {names}"));
        }
    }

    let report = json!({
        "ok": true,
        "container": "GLB",
        "containerVersion": 2,
        "assetVersion": "2.0",
        "fileBytes": bytes.len(),
        "binaryChunkBytes": binary_length,
        "counts": {
            "scenes": array_len(&document, "scenes"),
            "nodes": array_len(&document, "nodes"),
            "meshes": array_len(&document, "meshes"),
            "materials": array_len(&document, "materials"),
            "textures": array_len(&document, "textures"),
            "images": array_len(&document, "images"),
            "skins": array_len(&document, "skins"),
            "animations": array_len(&document, "animations"),
            "accessors": array_len(&document, "accessors")
        },
        "warnings": warnings,
        "gltf": document
    });

    serde_json::to_string(&report).map_err(|error| format!("Could not serialize GLB report: {error}"))
}

#[cfg(test)]
mod tests {
    use super::{inspect_glb_json, parse_glb};
    use serde_json::Value;

    fn fixture() -> Vec<u8> {
        let json = br#"{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"name":"Cube"}],"buffers":[{"byteLength":4}]}"#;
        let mut padded = json.to_vec();
        while padded.len() % 4 != 0 { padded.push(b' '); }
        let total = 12 + 8 + padded.len() + 8 + 4;
        let mut bytes = Vec::with_capacity(total);
        bytes.extend_from_slice(b"glTF");
        bytes.extend_from_slice(&2u32.to_le_bytes());
        bytes.extend_from_slice(&(total as u32).to_le_bytes());
        bytes.extend_from_slice(&(padded.len() as u32).to_le_bytes());
        bytes.extend_from_slice(&0x4E4F534Au32.to_le_bytes());
        bytes.extend_from_slice(&padded);
        bytes.extend_from_slice(&4u32.to_le_bytes());
        bytes.extend_from_slice(&0x004E4942u32.to_le_bytes());
        bytes.extend_from_slice(&[0, 0, 0, 0]);
        bytes
    }

    #[test]
    fn parses_glb_v2_and_counts_nodes() {
        let bytes = fixture();
        let (document, binary_length) = parse_glb(&bytes).expect("valid fixture");
        assert_eq!(binary_length, 4);
        assert_eq!(document["nodes"].as_array().unwrap().len(), 1);
        let report: Value = serde_json::from_str(&inspect_glb_json(&bytes).unwrap()).unwrap();
        assert_eq!(report["counts"]["nodes"], 1);
    }

    #[test]
    fn rejects_bad_magic_and_length() {
        let mut bytes = fixture();
        bytes[0] = b'X';
        assert!(parse_glb(&bytes).unwrap_err().contains("magic"));
        let mut bytes = fixture();
        bytes[8] = 0;
        assert!(parse_glb(&bytes).unwrap_err().contains("length mismatch"));
    }

    #[test]
    fn rejects_missing_bin_data_for_declared_buffer() {
        let mut bytes = fixture();
        // Remove the final BIN chunk and update the total file length.
        bytes.truncate(bytes.len() - 12);
        let new_len = bytes.len() as u32;
        bytes[8..12].copy_from_slice(&new_len.to_le_bytes());
        assert!(parse_glb(&bytes).unwrap_err().contains("requires 4 bytes"));
    }
}
