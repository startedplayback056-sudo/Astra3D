//! Validation helpers for the versioned Astra3D scene interchange document.

use serde_json::{json, Value};
use std::collections::HashSet;

const MAX_SCENE_JSON_BYTES: usize = 48 * 1024 * 1024;

fn required_array<'a>(root: &'a Value, key: &str) -> Result<&'a Vec<Value>, String> {
    root.get(key).and_then(Value::as_array)
        .ok_or_else(|| format!("Scene v2 requires '{key}' to be an array"))
}

fn number_at(value: &Value, index: usize, label: &str) -> Result<f64, String> {
    let number = value.as_array()
        .and_then(|array| array.get(index))
        .and_then(Value::as_f64)
        .ok_or_else(|| format!("{label}[{index}] must be numeric"))?;
    if !number.is_finite() {
        return Err(format!("{label}[{index}] must be finite"));
    }
    Ok(number)
}

fn validate_vector(value: Option<&Value>, expected: usize, label: &str) -> Result<(), String> {
    let Some(value) = value else { return Ok(()); };
    let array = value.as_array().ok_or_else(|| format!("{label} must be an array"))?;
    if array.len() != expected {
        return Err(format!("{label} must contain exactly {expected} values"));
    }
    for index in 0..expected { number_at(value, index, label)?; }
    Ok(())
}

fn optional_index(value: Option<&Value>, label: &str) -> Result<Option<usize>, String> {
    match value {
        None | Some(Value::Null) => Ok(None),
        Some(value) => value.as_u64().map(|index| Some(index as usize))
            .ok_or_else(|| format!("{label} must be a non-negative integer or null")),
    }
}

fn validate_nodes(nodes: &[Value], mesh_count: usize) -> Result<(), String> {
    let mut ids = HashSet::<String>::new();
    let mut parents = Vec::with_capacity(nodes.len());

    for (index, node) in nodes.iter().enumerate() {
        let object = node.as_object().ok_or_else(|| format!("nodes[{index}] must be an object"))?;
        let id = object.get("id").and_then(Value::as_str)
            .filter(|value| !value.trim().is_empty())
            .ok_or_else(|| format!("nodes[{index}].id must be a non-empty string"))?;
        if !ids.insert(id.to_string()) {
            return Err(format!("Duplicate node id '{id}'"));
        }
        if object.get("name").and_then(Value::as_str).is_none() {
            return Err(format!("nodes[{index}].name must be a string"));
        }
        validate_vector(object.get("translation"), 3, &format!("nodes[{index}].translation"))?;
        validate_vector(object.get("rotation"), 4, &format!("nodes[{index}].rotation"))?;
        validate_vector(object.get("scale"), 3, &format!("nodes[{index}].scale"))?;

        if let Some(mesh) = optional_index(object.get("mesh"), &format!("nodes[{index}].mesh"))? {
            if mesh >= mesh_count { return Err(format!("nodes[{index}].mesh references missing mesh {mesh}")); }
        }
        let parent = optional_index(object.get("parent"), &format!("nodes[{index}].parent"))?;
        if let Some(parent_index) = parent {
            if parent_index >= nodes.len() { return Err(format!("nodes[{index}].parent references missing node {parent_index}")); }
            if parent_index == index { return Err(format!("nodes[{index}] cannot be its own parent")); }
        }
        parents.push(parent);
    }

    // Parent links must form a forest. Detect cycles before the editor builds an outliner.
    for start in 0..nodes.len() {
        let mut visited = HashSet::<usize>::new();
        let mut current = Some(start);
        while let Some(index) = current {
            if !visited.insert(index) {
                return Err(format!("Node hierarchy contains a parent cycle near node {index}"));
            }
            current = parents[index];
        }
    }
    Ok(())
}

fn validate_meshes(meshes: &[Value], material_count: usize) -> Result<(), String> {
    for (mesh_index, mesh) in meshes.iter().enumerate() {
        let primitives = mesh.get("primitives").and_then(Value::as_array)
            .ok_or_else(|| format!("meshes[{mesh_index}].primitives must be an array"))?;
        for (primitive_index, primitive) in primitives.iter().enumerate() {
            let label = format!("meshes[{mesh_index}].primitives[{primitive_index}]");
            let positions = primitive.get("positions").and_then(Value::as_array)
                .ok_or_else(|| format!("{label}.positions must be a flat numeric array"))?;
            if positions.is_empty() || positions.len() % 3 != 0 {
                return Err(format!("{label}.positions must contain xyz triplets"));
            }
            for (index, value) in positions.iter().enumerate() {
                let number = value.as_f64().ok_or_else(|| format!("{label}.positions[{index}] must be numeric"))?;
                if !number.is_finite() { return Err(format!("{label}.positions[{index}] must be finite")); }
            }
            let vertex_count = positions.len() / 3;
            if let Some(raw_normals) = primitive.get("normals") {
                let normals = raw_normals.as_array().ok_or_else(|| format!("{label}.normals must be an array"))?;
                if normals.len() != positions.len() { return Err(format!("{label}.normals length must match positions")); }
                for (index, value) in normals.iter().enumerate() {
                    if !value.as_f64().is_some_and(f64::is_finite) { return Err(format!("{label}.normals[{index}] must be finite numeric data")); }
                }
            }
            if let Some(raw_uvs) = primitive.get("uvs") {
                let uvs = raw_uvs.as_array().ok_or_else(|| format!("{label}.uvs must be an array"))?;
                if uvs.len() != vertex_count * 2 { return Err(format!("{label}.uvs must contain one uv pair per vertex")); }
                for (index, value) in uvs.iter().enumerate() {
                    if !value.as_f64().is_some_and(f64::is_finite) { return Err(format!("{label}.uvs[{index}] must be finite numeric data")); }
                }
            }
            if let Some(raw_indices) = primitive.get("indices") {
                let indices = raw_indices.as_array().ok_or_else(|| format!("{label}.indices must be an array"))?;
                if indices.len() % 3 != 0 { return Err(format!("{label}.indices must contain triangle triplets")); }
                for (index, value) in indices.iter().enumerate() {
                    let vertex = value.as_u64().ok_or_else(|| format!("{label}.indices[{index}] must be a non-negative integer"))? as usize;
                    if vertex >= vertex_count { return Err(format!("{label}.indices[{index}] is outside the vertex array")); }
                }
            }
            if let Some(material) = optional_index(primitive.get("material"), &format!("{label}.material"))? {
                if material >= material_count { return Err(format!("{label}.material references missing material {material}")); }
            }
        }
    }
    Ok(())
}

fn validate_materials(materials: &[Value]) -> Result<(), String> {
    for (index, material) in materials.iter().enumerate() {
        if !material.is_object() { return Err(format!("materials[{index}] must be an object")); }
        let label = format!("materials[{index}]");
        validate_vector(material.get("baseColor"), 4, &format!("{label}.baseColor"))?;
        for key in ["metallic", "roughness"] {
            if let Some(value) = material.get(key) {
                let number = value.as_f64().ok_or_else(|| format!("{label}.{key} must be numeric"))?;
                if !number.is_finite() || !(0.0..=1.0).contains(&number) {
                    return Err(format!("{label}.{key} must be between 0 and 1"));
                }
            }
        }
    }
    Ok(())
}

fn validate_animations(animations: &[Value], node_count: usize) -> Result<(), String> {
    for (animation_index, animation) in animations.iter().enumerate() {
        let tracks = animation.get("tracks").and_then(Value::as_array)
            .ok_or_else(|| format!("animations[{animation_index}].tracks must be an array"))?;
        for (track_index, track) in tracks.iter().enumerate() {
            let label = format!("animations[{animation_index}].tracks[{track_index}]");
            let node = track.get("node").and_then(Value::as_u64)
                .ok_or_else(|| format!("{label}.node must be a node index"))? as usize;
            if node >= node_count { return Err(format!("{label}.node references missing node {node}")); }
            let path = track.get("path").and_then(Value::as_str).ok_or_else(|| format!("{label}.path is required"))?;
            let value_size = match path {
                "translation" | "scale" => 3,
                "rotation" => 4,
                _ => return Err(format!("{label}.path '{path}' is not supported in scene v2")),
            };
            let interpolation = track.get("interpolation").and_then(Value::as_str).unwrap_or("LINEAR");
            if !matches!(interpolation, "STEP" | "LINEAR" | "BEZIER") {
                return Err(format!("{label}.interpolation '{interpolation}' is unsupported"));
            }
            let keys = track.get("keys").and_then(Value::as_array)
                .ok_or_else(|| format!("{label}.keys must be an array"))?;
            if keys.is_empty() || keys.len() > 100_000 { return Err(format!("{label}.keys must contain 1 to 100000 keys")); }
            let mut previous_time = f64::NEG_INFINITY;
            for (key_index, key) in keys.iter().enumerate() {
                let key_label = format!("{label}.keys[{key_index}]");
                let time = key.get("time").and_then(Value::as_f64)
                    .ok_or_else(|| format!("{key_label}.time must be numeric"))?;
                if !time.is_finite() || time < 0.0 || time <= previous_time {
                    return Err(format!("{key_label}.time values must be non-negative, finite, and strictly increasing"));
                }
                previous_time = time;
                if key.get("value").is_none() { return Err(format!("{key_label}.value is required")); }
                validate_vector(key.get("value"), value_size, &format!("{key_label}.value"))?;
                validate_vector(key.get("inHandle"), 2, &format!("{key_label}.inHandle"))?;
                validate_vector(key.get("outHandle"), 2, &format!("{key_label}.outHandle"))?;
            }
        }
    }
    Ok(())
}

/// Validate a scene-v2 JSON document and return a compact success/count report.
pub fn validate_scene_v2(source: &str) -> Result<String, String> {
    if source.len() > MAX_SCENE_JSON_BYTES {
        return Err("Scene JSON exceeds the 48 MiB validation limit".to_string());
    }
    let document: Value = serde_json::from_str(source)
        .map_err(|error| format!("Invalid scene JSON: {error}"))?;
    let schema_version = document.get("schemaVersion").and_then(Value::as_u64)
        .ok_or("Scene v2 requires numeric schemaVersion: 2")?;
    if schema_version != 2 { return Err(format!("Unsupported scene schemaVersion {schema_version}; expected 2")); }

    let nodes = required_array(&document, "nodes")?;
    let meshes = required_array(&document, "meshes")?;
    let materials = required_array(&document, "materials")?;
    let animations = required_array(&document, "animations")?;
    if nodes.len() > 100_000 || meshes.len() > 100_000 || materials.len() > 10_000 || animations.len() > 10_000 {
        return Err("Scene contains too many nodes, meshes, materials, or animations".to_string());
    }

    validate_nodes(nodes, meshes.len())?;
    validate_materials(materials)?;
    validate_meshes(meshes, materials.len())?;
    validate_animations(animations, nodes.len())?;

    let report = json!({
        "ok": true,
        "schemaVersion": 2,
        "counts": {
            "nodes": nodes.len(),
            "meshes": meshes.len(),
            "materials": materials.len(),
            "animations": animations.len()
        }
    });
    serde_json::to_string(&report).map_err(|error| format!("Could not serialize scene validation report: {error}"))
}

#[cfg(test)]
mod tests {
    use super::validate_scene_v2;

    const VALID: &str = r#"{
      "schemaVersion":2,
      "nodes":[{"id":"root","name":"Root","mesh":0,"parent":null,"translation":[0,0,0],"rotation":[0,0,0,1],"scale":[1,1,1]}],
      "meshes":[{"name":"Triangle","primitives":[{"positions":[0,0,0,1,0,0,0,1,0],"indices":[0,1,2],"material":0}]}],
      "materials":[{"name":"Default","baseColor":[1,1,1,1],"metallic":0,"roughness":0.7}],
      "animations":[{"name":"Move","tracks":[{"node":0,"path":"translation","interpolation":"BEZIER","keys":[{"time":0,"value":[0,0,0]},{"time":1,"value":[1,0,0]}]}]}]
    }"#;

    #[test]
    fn validates_scene_v2_document() {
        let report = validate_scene_v2(VALID).unwrap();
        assert!(report.contains("\"schemaVersion\":2"));
    }

    #[test]
    fn rejects_duplicate_node_ids() {
        let duplicate = "\"id\":\"root\",\"name\":\"Duplicate\",\"mesh\":null,\"parent\":null,\"translation\":[0,0,0],\"rotation\":[0,0,0,1],\"scale\":[1,1,1]";
        let source = VALID.replace("\"nodes\":[{", &format!("\"nodes\":[{{{duplicate}}},{{"));
        assert!(validate_scene_v2(&source).unwrap_err().contains("Duplicate node id"));
    }

    #[test]
    fn rejects_parent_cycles() {
        let source = VALID.replace("\"parent\":null", "\"parent\":0");
        assert!(validate_scene_v2(&source).unwrap_err().contains("own parent"));
    }
}
