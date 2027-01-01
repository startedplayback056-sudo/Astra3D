//! Small deterministic animation-curve evaluator for the Astra3D 0.5 core.
//!
//! Bezier handles are absolute [time, value] control points. Missing handles
//! default to one-third / two-thirds points, which gives a linear-equivalent
//! cubic segment and makes serialization stable.

use serde_json::Value;

#[derive(Clone, Copy, Debug)]
struct CurveKey {
    time: f32,
    value: f32,
    in_handle: Option<[f32; 2]>,
    out_handle: Option<[f32; 2]>,
    interpolation: Option<&'static str>,
}

fn finite_number(value: Option<&Value>, label: &str) -> Result<f32, String> {
    let number = value
        .and_then(Value::as_f64)
        .ok_or_else(|| format!("Curve key is missing numeric {label}"))? as f32;
    if !number.is_finite() {
        return Err(format!("Curve {label} must be finite"));
    }
    Ok(number)
}

fn optional_handle(value: Option<&Value>, label: &str) -> Result<Option<[f32; 2]>, String> {
    let Some(value) = value else { return Ok(None); };
    let pair = value.as_array().ok_or_else(|| format!("{label} must be [time, value]"))?;
    if pair.len() != 2 {
        return Err(format!("{label} must contain exactly two numbers"));
    }
    let x = pair[0].as_f64().ok_or_else(|| format!("{label}[0] must be numeric"))? as f32;
    let y = pair[1].as_f64().ok_or_else(|| format!("{label}[1] must be numeric"))? as f32;
    if !x.is_finite() || !y.is_finite() {
        return Err(format!("{label} values must be finite"));
    }
    Ok(Some([x, y]))
}

fn cubic(a: f32, b: f32, c: f32, d: f32, t: f32) -> f32 {
    let inverse = 1.0 - t;
    inverse * inverse * inverse * a
        + 3.0 * inverse * inverse * t * b
        + 3.0 * inverse * t * t * c
        + t * t * t * d
}

fn evaluate_bezier(left: CurveKey, right: CurveKey, time: f32) -> f32 {
    let duration = right.time - left.time;
    let default_out = [left.time + duration / 3.0, left.value + (right.value - left.value) / 3.0];
    let default_in = [right.time - duration / 3.0, right.value - (right.value - left.value) / 3.0];
    let out = left.out_handle.unwrap_or(default_out);
    let input = right.in_handle.unwrap_or(default_in);

    // Keep the time controls in the segment so the x(t) curve stays monotonic.
    let x1 = out[0].clamp(left.time, right.time);
    let x2 = input[0].clamp(left.time, right.time);
    let mut low = 0.0f32;
    let mut high = 1.0f32;
    for _ in 0..28 {
        let middle = (low + high) * 0.5;
        let x = cubic(left.time, x1, x2, right.time, middle);
        if x < time { low = middle; } else { high = middle; }
    }
    let t = (low + high) * 0.5;
    cubic(left.value, out[1], input[1], right.value, t)
}

/// Evaluate a scalar curve JSON document at the requested timeline time.
///
/// Shape:
/// {"interpolation":"BEZIER","keys":[{"time":0,"value":0,
///   "outHandle":[0.25,0]},{"time":1,"value":1,"inHandle":[0.75,1]}]}
pub fn evaluate_curve_json(source: &str, time: f32) -> Result<f32, String> {
    if !time.is_finite() {
        return Err("Evaluation time must be finite".to_string());
    }
    let document: Value = serde_json::from_str(source)
        .map_err(|error| format!("Invalid animation curve JSON: {error}"))?;
    let default_interpolation = document
        .get("interpolation")
        .and_then(Value::as_str)
        .unwrap_or("LINEAR");
    if !matches!(default_interpolation, "STEP" | "LINEAR" | "BEZIER") {
        return Err(format!("Unsupported interpolation '{default_interpolation}'"));
    }

    let raw_keys = document.get("keys").and_then(Value::as_array)
        .ok_or("Animation curve must contain a keys array")?;
    if raw_keys.is_empty() || raw_keys.len() > 4096 {
        return Err("Animation curve must contain between 1 and 4096 keys".to_string());
    }

    let mut keys = Vec::with_capacity(raw_keys.len());
    for raw in raw_keys {
        let key = raw.as_object().ok_or("Animation curve keys must be objects")?;
        let interpolation = match key.get("interpolation").and_then(Value::as_str) {
            Some("STEP") => Some("STEP"),
            Some("LINEAR") => Some("LINEAR"),
            Some("BEZIER") => Some("BEZIER"),
            Some(other) => return Err(format!("Unsupported key interpolation '{other}'")),
            None => None,
        };
        keys.push(CurveKey {
            time: finite_number(key.get("time"), "time")?,
            value: finite_number(key.get("value"), "value")?,
            in_handle: optional_handle(key.get("inHandle"), "inHandle")?,
            out_handle: optional_handle(key.get("outHandle"), "outHandle")?,
            interpolation,
        });
    }

    for pair in keys.windows(2) {
        if pair[1].time <= pair[0].time {
            return Err("Animation key times must be strictly increasing".to_string());
        }
    }
    if time <= keys[0].time { return Ok(keys[0].value); }
    if time >= keys[keys.len() - 1].time { return Ok(keys[keys.len() - 1].value); }

    let segment = keys.windows(2).find(|pair| time >= pair[0].time && time <= pair[1].time)
        .ok_or("Could not find animation segment")?;
    let left = segment[0];
    let right = segment[1];
    let interpolation = left.interpolation.unwrap_or(default_interpolation);
    match interpolation {
        "STEP" => Ok(left.value),
        "LINEAR" => {
            let amount = (time - left.time) / (right.time - left.time);
            Ok(left.value + (right.value - left.value) * amount)
        }
        "BEZIER" => Ok(evaluate_bezier(left, right, time)),
        _ => Err(format!("Unsupported interpolation '{interpolation}'")),
    }
}

#[cfg(test)]
mod tests {
    use super::evaluate_curve_json;

    #[test]
    fn evaluates_linear_curve() {
        let curve = r#"{"interpolation":"LINEAR","keys":[{"time":0,"value":2},{"time":2,"value":6}]}"#;
        assert!((evaluate_curve_json(curve, 1.0).unwrap() - 4.0).abs() < 0.0001);
    }

    #[test]
    fn evaluates_step_curve() {
        let curve = r#"{"interpolation":"STEP","keys":[{"time":0,"value":3},{"time":1,"value":9}]}"#;
        assert_eq!(evaluate_curve_json(curve, 0.8).unwrap(), 3.0);
    }

    #[test]
    fn bezier_with_default_handles_is_linear_equivalent() {
        let curve = r#"{"interpolation":"BEZIER","keys":[{"time":0,"value":0},{"time":1,"value":1}]}"#;
        assert!((evaluate_curve_json(curve, 0.35).unwrap() - 0.35).abs() < 0.0001);
    }

    #[test]
    fn rejects_unsorted_keys() {
        let curve = r#"{"keys":[{"time":1,"value":1},{"time":0,"value":0}]}"#;
        assert!(evaluate_curve_json(curve, 0.5).unwrap_err().contains("strictly increasing"));
    }
}
