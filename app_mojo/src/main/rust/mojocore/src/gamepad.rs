//! Matematika stick gamepad dan delta mouse. Dipanggil dari loop Choreographer.

#[no_mangle]
pub extern "C" fn mojo_gamepad_joystick(x: f32, y: f32, out: *mut f32) {
    if out.is_null() {
        return;
    }
    let angle = -(y as f64).atan2(x as f64);
    let magnitude = ((x.abs() as f64).powi(2) + (y.abs() as f64).powi(2)).sqrt();
    let direction = if magnitude == 0.0 {
        -1.0
    } else {
        let degrees = angle.to_degrees();
        let mut value = ((degrees + 22.5) / 45.0) as i32 % 8;
        if value < 0 {
            value += 8;
        }
        value as f32
    };
    unsafe {
        *out = angle as f32;
        *out.add(1) = magnitude as f32;
        *out.add(2) = direction;
    }
}

#[no_mangle]
pub extern "C" fn mojo_gamepad_delta(
    magnitude: f64,
    angle: f64,
    sensitivity: f64,
    max_acceleration: f64,
    delta_nanos: f64,
    out: *mut f32,
) {
    if out.is_null() {
        return;
    }
    let mut acceleration = magnitude.powf(max_acceleration);
    if acceleration > 1.0 {
        acceleration = 1.0;
    }
    let scale = delta_nanos / 16_666_666.0;
    unsafe {
        *out = (angle.cos() * acceleration * sensitivity * scale) as f32;
        *out.add(1) = (angle.sin() * acceleration * sensitivity * scale) as f32;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn joystick_angle_and_direction() {
        let mut out = [0f32; 3];
        mojo_gamepad_joystick(1.0, 0.0, out.as_mut_ptr());
        assert_eq!(out[0], 0.0);
        assert_eq!(out[1], 1.0);
        assert_eq!(out[2], 0.0); // east
        mojo_gamepad_joystick(0.0, 0.0, out.as_mut_ptr());
        assert_eq!(out[2], -1.0);
        mojo_gamepad_joystick(0.0, -1.0, out.as_mut_ptr());
        assert_eq!(out[2], 2.0); // north
    }

    #[test]
    fn delta_matches_java_math() {
        let mut out = [0f32; 3];
        mojo_gamepad_delta(1.0, 0.0, 19.0, 2.0, 16_666_666.0, out.as_mut_ptr());
        assert!((out[0] - 19.0).abs() < 0.001);
        assert!(out[1].abs() < 0.001);
    }
}
