//! Decode static GLB triangle meshes into interleaved xyz+rgb (bind pose, baked light).
use crate::glb_import::parse_glb;
use serde_json::Value;
type M = [f32; 16]; // column-major
const MAX_VERTS: usize = 600_000;

fn nums<const N: usize>(v: &Value, d: [f32; N]) -> [f32; N] {
    std::array::from_fn(|i| v.get(i).and_then(Value::as_f64).map_or(d[i], |x| x as f32))
}
fn mul(a: &M, b: &M) -> M {
    std::array::from_fn(|i| (0..4).map(|k| a[k * 4 + i % 4] * b[i / 4 * 4 + k]).sum())
}
fn local(n: &Value) -> M {
    if n["matrix"].is_array() { return nums(&n["matrix"], [0.0; 16]); }
    let t = nums(&n["translation"], [0.0; 3]);
    let [x, y, z, w] = nums(&n["rotation"], [0.0, 0.0, 0.0, 1.0]);
    let s = nums(&n["scale"], [1.0; 3]);
    [(1.0-2.0*(y*y+z*z))*s[0], 2.0*(x*y+z*w)*s[0], 2.0*(x*z-y*w)*s[0], 0.0,
     2.0*(x*y-z*w)*s[1], (1.0-2.0*(x*x+z*z))*s[1], 2.0*(y*z+x*w)*s[1], 0.0,
     2.0*(x*z+y*w)*s[2], 2.0*(y*z-x*w)*s[2], (1.0-2.0*(x*x+y*y))*s[2], 0.0,
     t[0], t[1], t[2], 1.0]
}
/// Read accessor as rows of `width` numbers. Supports f32 and unsigned ints.
fn read(doc: &Value, bin: &[u8], index: &Value, width: usize) -> Result<Vec<f64>, String> {
    let a = &doc["accessors"][index.as_u64().ok_or("missing accessor")? as usize];
    if !a["sparse"].is_null() { return Err("sparse accessor belum didukung".into()); }
    let view = &doc["bufferViews"][a["bufferView"].as_u64().ok_or("accessor tanpa bufferView (Draco?)")? as usize];
    let kind = a["componentType"].as_u64().unwrap_or(0);
    let size = match kind { 5121 => 1, 5123 => 2, 5125 | 5126 => 4, _ => return Err("componentType tidak didukung".into()) };
    let count = a["count"].as_u64().unwrap_or(0) as usize;
    if count > MAX_VERTS { return Err("model terlalu besar".into()); }
    let stride = view["byteStride"].as_u64().map_or(size * width, |s| s as usize);
    let start = (view["byteOffset"].as_u64().unwrap_or(0) + a["byteOffset"].as_u64().unwrap_or(0)) as usize;
    let mut out = Vec::with_capacity(count * width);
    for i in 0..count {
        for c in 0..width {
            let at = i.checked_mul(stride).and_then(|v| v.checked_add(start)).and_then(|v| v.checked_add(c * size)).ok_or("offset overflow")?;
            let b = bin.get(at..at.saturating_add(size)).ok_or("accessor di luar buffer")?;
            out.push(match kind {
                5121 => b[0] as f64,
                5123 => u16::from_le_bytes([b[0], b[1]]) as f64,
                5125 => u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as f64,
                _ => f32::from_le_bytes([b[0], b[1], b[2], b[3]]) as f64,
            });
        }
    }
    Ok(out)
}
fn walk(doc: &Value, bin: &[u8], id: usize, parent: &M, depth: u32, out: &mut Vec<f32>) -> Result<(), String> {
    if depth > 64 { return Err("hierarki node terlalu dalam".into()); }
    let node = &doc["nodes"][id];
    let m = mul(parent, &local(node));
    if let Some(mesh) = node["mesh"].as_u64() {
        for p in doc["meshes"][mesh as usize]["primitives"].as_array().into_iter().flatten() {
            if p["mode"].as_u64().unwrap_or(4) != 4 { continue; }
            let pos = read(doc, bin, &p["attributes"]["POSITION"], 3)?;
            let idx: Vec<usize> = if p["indices"].is_null() { (0..pos.len() / 3).collect() }
                else { read(doc, bin, &p["indices"], 1)?.into_iter().map(|v| v as usize).collect() };
            let material = p["material"].as_u64().map_or(&Value::Null, |i| &doc["materials"][i as usize]);
            let color = nums(&material["pbrMetallicRoughness"]["baseColorFactor"], [0.8; 3]);
            for tri in idx.chunks_exact(3) {
                let mut v = [[0f32; 3]; 3];
                for (k, &i) in tri.iter().enumerate() {
                    let q = pos.get(i * 3..i * 3 + 3).ok_or("index di luar batas")?;
                    v[k] = std::array::from_fn(|r| m[r] * q[0] as f32 + m[4 + r] * q[1] as f32 + m[8 + r] * q[2] as f32 + m[12 + r]);
                }
                let e: [[f32; 3]; 2] = std::array::from_fn(|j| std::array::from_fn(|r| v[j + 1][r] - v[0][r]));
                let n = [e[0][1]*e[1][2]-e[0][2]*e[1][1], e[0][2]*e[1][0]-e[0][0]*e[1][2], e[0][0]*e[1][1]-e[0][1]*e[1][0]];
                let len = (n[0]*n[0] + n[1]*n[1] + n[2]*n[2]).sqrt().max(1e-20);
                let light = 0.35 + 0.65 * ((n[0]*0.4 + n[1]*0.8 + n[2]*0.45) / len).abs().min(1.0);
                for q in v { out.extend_from_slice(&q); out.extend(color.map(|c| c * light)); }
                if out.len() > MAX_VERTS * 6 { return Err("model melebihi 200k segitiga".into()); }
            }
        }
    }
    for child in node["children"].as_array().into_iter().flatten().filter_map(Value::as_u64) {
        walk(doc, bin, child as usize, &m, depth + 1, out)?;
    }
    Ok(())
}
pub fn decode(bytes: &[u8]) -> Result<Vec<f32>, String> {
    let (doc, bin_len) = parse_glb(bytes)?;
    // BIN is located right after the JSON chunk header and payload.
    let json_len = u32::from_le_bytes([bytes[12], bytes[13], bytes[14], bytes[15]]) as usize;
    let start = 28 + json_len;
    let bin = bytes.get(start..start + bin_len).ok_or("BIN chunk tidak ditemukan")?;
    let identity: M = std::array::from_fn(|i| if i % 5 == 0 { 1.0 } else { 0.0 });
    let mut out = Vec::new();
    let scene = doc["scene"].as_u64().unwrap_or(0) as usize;
    for root in doc["scenes"][scene]["nodes"].as_array().into_iter().flatten().filter_map(Value::as_u64) {
        walk(&doc, bin, root as usize, &identity, 0, &mut out)?;
    }
    if out.is_empty() { return Err("tidak ada mesh segitiga".into()); }
    // Fit into 2 units, centred on X/Z, resting on the grid.
    let (mut lo, mut hi) = ([f32::MAX; 3], [f32::MIN; 3]);
    for v in out.chunks(6) { for a in 0..3 { lo[a] = lo[a].min(v[a]); hi[a] = hi[a].max(v[a]); } }
    let scale = 2.0 / (0..3).map(|a| hi[a] - lo[a]).fold(1e-6, f32::max);
    for v in out.chunks_mut(6) {
        v[0] = (v[0] - (lo[0] + hi[0]) / 2.0) * scale;
        v[1] = (v[1] - lo[1]) * scale - 0.54;
        v[2] = (v[2] - (lo[2] + hi[2]) / 2.0) * scale;
    }
    Ok(out)
}
#[cfg(test)]
mod tests {
    #[test]
    fn decodes_own_export_fixture_or_rejects_garbage() {
        assert!(super::decode(b"nope").is_err());
        if let Ok(bytes) = std::fs::read("target/astra-smoke.glb") {
            assert_eq!(super::decode(&bytes).unwrap().len() % 18, 0);
        }
    }
}
