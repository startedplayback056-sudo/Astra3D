fn main() {
    // 2x2 RGBA PNG fixture: keeps the CI validator checking embedded GLB images too.
    let texture_png = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAFElEQVR4nGN021Lxn4GBgYGJAQoAJRYCdU5Hka8AAAAASUVORK5CYII=";
    let scene = serde_json::json!({
        "assetName": "Astra3D CI Smoke Scene",
        "nodes": [
            {"name":"Root Cube","kind":0,"parentIndex":null,"translation":[-0.2,0.0,0.0],"rotation":[0.0,0.0,0.0,1.0],"scale":[1.0,1.0,1.0],"materialIndex":0},
            {"name":"Child Sphere","kind":1,"parentIndex":0,"translation":[0.8,0.0,0.0],"rotation":[0.0,0.0,0.0,1.0],"scale":[1.0,1.0,1.0],"materialIndex":0}
        ],
        "materials": [{
            "name":"Astra PBR",
            "baseColor":[0.4,0.8,0.65,1.0],
            "metallic":0.12,
            "roughness":0.62,
            "baseColorTextureBase64":texture_png,
            "baseColorTextureMimeType":"image/png"
        }],
        "animations": [{
            "name":"Child Translate",
            "channels":[{"node":1,"path":"translation","times":[0.0,1.0],"values":[[0.8,0.0,0.0],[1.1,0.0,0.0]],"interpolation":"LINEAR"}]
        }]
    }).to_string();

    let bytes = astra3d_core::build_glb(&scene).expect("build smoke-test GLB");
    std::fs::create_dir_all("target").expect("create target directory");
    std::fs::write("target/astra-smoke.glb", &bytes).expect("write smoke-test GLB");
    println!("Wrote target/astra-smoke.glb ({} bytes)", bytes.len());
}
