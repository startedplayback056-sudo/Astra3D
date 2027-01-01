//! Armature, automatic weights, linear blend skinning and bone rotation keyframes.
pub type V3 = [f32; 3];
pub type Quat = [f32; 4]; // x, y, z, w

pub struct Bone { pub parent: Option<usize>, pub head: V3, pub tail: V3 }
#[derive(Clone, Copy, Debug)]
pub struct Influence { pub bone: usize, pub weight: f32 }
/// Keys must be sorted by time.
pub struct Track { pub bone: usize, pub keys: Vec<(f32, Quat)> }

fn add(a: V3, b: V3) -> V3 { [a[0] + b[0], a[1] + b[1], a[2] + b[2]] }
fn sub(a: V3, b: V3) -> V3 { [a[0] - b[0], a[1] - b[1], a[2] - b[2]] }
fn mul(a: V3, s: f32) -> V3 { [a[0] * s, a[1] * s, a[2] * s] }
fn dot(a: V3, b: V3) -> f32 { a[0] * b[0] + a[1] * b[1] + a[2] * b[2] }
fn cross(a: V3, b: V3) -> V3 {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}
fn rotate(q: Quat, v: V3) -> V3 {
    let u = [q[0], q[1], q[2]];
    let t = mul(cross(u, v), 2.0);
    add(add(v, mul(t, q[3])), cross(u, t))
}
fn qmul(a: Quat, b: Quat) -> Quat {
    let (u, v) = ([a[0], a[1], a[2]], [b[0], b[1], b[2]]);
    let r = add(add(mul(v, a[3]), mul(u, b[3])), cross(u, v));
    [r[0], r[1], r[2], a[3] * b[3] - dot(u, v)]
}
fn normalize(q: Quat) -> Quat {
    let n = q.iter().map(|x| x * x).sum::<f32>().sqrt();
    if n < 1e-8 { [0.0, 0.0, 0.0, 1.0] } else { q.map(|x| x / n) }
}
fn segment_distance(p: V3, a: V3, b: V3) -> f32 {
    let ab = sub(b, a);
    let t = (dot(sub(p, a), ab) / dot(ab, ab).max(1e-8)).clamp(0.0, 1.0);
    let d = sub(p, add(a, mul(ab, t)));
    dot(d, d).sqrt()
}

/// Inverse-distance weights, at most 4 bones per vertex (the glTF JOINTS_0 limit).
pub fn auto_weights(vertices: &[V3], bones: &[Bone]) -> Vec<Vec<Influence>> {
    vertices.iter().map(|&p| {
        let mut w: Vec<Influence> = bones.iter().enumerate().map(|(bone, b)| {
            let d = segment_distance(p, b.head, b.tail).max(1e-4);
            Influence { bone, weight: d.powi(-4) }
        }).collect();
        w.sort_by(|a, b| b.weight.total_cmp(&a.weight));
        w.truncate(4);
        let sum: f32 = w.iter().map(|i| i.weight).sum();
        w.iter_mut().for_each(|i| i.weight /= sum);
        w
    }).collect()
}

/// Sample tracks into one local rotation per bone (shortest-path nlerp).
pub fn sample_pose(tracks: &[Track], bone_count: usize, time: f32) -> Vec<Quat> {
    let mut pose = vec![[0.0, 0.0, 0.0, 1.0]; bone_count];
    for track in tracks {
        let k = &track.keys;
        if track.bone >= bone_count || k.is_empty() { continue; }
        let next = k.partition_point(|key| key.0 <= time);
        let q = if next == 0 { k[0].1 } else if next == k.len() { k[next - 1].1 } else {
            let ((t0, a), (t1, b)) = (k[next - 1], k[next]);
            let f = (time - t0) / (t1 - t0);
            let s = if a.iter().zip(b).map(|(x, y)| x * y).sum::<f32>() < 0.0 { -1.0 } else { 1.0 };
            std::array::from_fn(|i| a[i] + (s * b[i] - a[i]) * f)
        };
        pose[track.bone] = normalize(q);
    }
    pose
}

/// Deform rest-pose vertices. Parents must precede their children.
pub fn skin(vertices: &[V3], weights: &[Vec<Influence>], bones: &[Bone], pose: &[Quat])
    -> Result<Vec<V3>, String> {
    if weights.len() != vertices.len() || pose.len() != bones.len() {
        return Err("weights/pose length mismatch".into());
    }
    let mut world: Vec<(Quat, V3)> = Vec::with_capacity(bones.len());
    for (i, b) in bones.iter().enumerate() {
        let q = normalize(pose[i]);
        let t = sub(b.head, rotate(q, b.head));
        world.push(match b.parent {
            None => (q, t),
            Some(p) if p < i => {
                let (pq, pt) = world[p];
                (qmul(pq, q), add(rotate(pq, t), pt))
            }
            Some(_) => return Err(format!("bone {i}: parent must come first")),
        });
    }
    vertices.iter().zip(weights).map(|(&v, w)| {
        w.iter().try_fold([0.0; 3], |acc, inf| {
            let (q, t) = world.get(inf.bone).ok_or("unknown bone")?;
            Ok(add(acc, mul(add(rotate(*q, v), *t), inf.weight)))
        })
    }).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn bend_second_bone() {
        let bones = [
            Bone { parent: None, head: [0.0; 3], tail: [0.0, 1.0, 0.0] },
            Bone { parent: Some(0), head: [0.0, 1.0, 0.0], tail: [0.0, 2.0, 0.0] },
        ];
        let verts = [[0.0, 0.0, 0.0], [0.0, 2.0, 0.0]];
        let h = std::f32::consts::FRAC_1_SQRT_2;
        let tracks = [Track { bone: 1, keys: vec![(0.0, [0.0, 0.0, 0.0, 1.0]), (1.0, [0.0, 0.0, h, h])] }];
        let out = skin(&verts, &auto_weights(&verts, &bones), &bones, &sample_pose(&tracks, 2, 1.0)).unwrap();
        assert!(out[0][1].abs() < 0.01);
        assert!((out[1][0] + 1.0).abs() < 0.01 && (out[1][1] - 1.0).abs() < 0.01);
    }
}

/// Auto-rig a chain along Y and bend each joint around Z. `data` is interleaved xyz+rgb.
pub fn bend(data: &[f32], degrees: &[f32]) -> Result<Vec<f32>, String> {
    if data.is_empty() || data.len() % 6 != 0 || degrees.len() > 31 {
        return Err("data rig tidak valid".into());
    }
    let verts: Vec<V3> = data.chunks_exact(6).map(|c| [c[0], c[1], c[2]]).collect();
    let (mut lo, mut hi) = ([f32::MAX; 3], [f32::MIN; 3]);
    for v in &verts {
        for i in 0..3 { lo[i] = lo[i].min(v[i]); hi[i] = hi[i].max(v[i]); }
    }
    let n = degrees.len() + 1;
    let at = |k: usize| [(lo[0] + hi[0]) / 2.0, lo[1] + (hi[1] - lo[1]) * k as f32 / n as f32, (lo[2] + hi[2]) / 2.0];
    let bones: Vec<Bone> = (0..n).map(|i| Bone { parent: i.checked_sub(1), head: at(i), tail: at(i + 1) }).collect();
    let pose: Vec<Quat> = (0..n).map(|i| {
        let h = if i == 0 { 0.0 } else { degrees[i - 1].to_radians() / 2.0 };
        [0.0, 0.0, h.sin(), h.cos()]
    }).collect();
    let moved = skin(&verts, &auto_weights(&verts, &bones), &bones, &pose)?;
    let mut out = data.to_vec();
    for (c, v) in out.chunks_exact_mut(6).zip(moved) { c[..3].copy_from_slice(&v); }
    Ok(out)
}
