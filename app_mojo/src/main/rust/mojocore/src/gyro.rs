// SensorManager.getAngleChange only needs row 2 of previous.transpose() * current
// for pitch and roll. Keep the previous Z column, two angles, residuals and output.
fn step(s: &mut [f32; 9], [x, y, z, w]: [f32; 4], gain: f32, smooth: bool, warmup: bool) -> i32 {
    let axis = [2. * (x*z + w*y), 2. * (y*z - w*x), 1. - 2. * (x*x + y*y)];
    let (a, b, c) = (s[0], s[1], s[2]);
    s[..3].copy_from_slice(&axis);
    if warmup {
        s[3..].fill(0.);
        return 0;
    }
    let r20 = a*(1. - 2.*(y*y + z*z)) + b*2.*(x*y + w*z) + c*2.*(x*z - w*y);
    let r21 = a*2.*(x*y - w*z) + b*(1. - 2.*(x*x + z*z)) + c*2.*(y*z + w*x);
    let r22 = a*axis[0] + b*axis[1] + c*axis[2];
    let angles = [(-r21).clamp(-1., 1.).asin(), (-r20).atan2(r22)];
    for (i, angle) in angles.into_iter().enumerate() {
        let value = if smooth { (angle + s[3+i]) * 0.5 } else { angle };
        s[3+i] = angle;
        s[5+i] += value * gain;
    }
    let both = s[5].abs() + s[6].abs() > 0.0013;
    for i in 5..7 {
        s[i+2] = if both || s[i].abs() > 0.00113 { std::mem::take(&mut s[i]) } else { 0. };
    }
    i32::from(s[7] != 0. || s[8] != 0.)
}

#[no_mangle]
pub unsafe extern "C" fn mojo_gyro_step(state: *mut [f32; 9], x: f32, y: f32, z: f32, w: f32,
                                        gain: f32, smooth: i32, warmup: i32) -> i32 {
    if ![x, y, z, w, gain].iter().all(|v| v.is_finite()) { return 0; }
    step(&mut *state, [x, y, z, w], gain, smooth != 0, warmup != 0)
}

#[test]
fn pitch_smoothing_and_reset() {
    let mut s = [0.; 9];
    let flat = [0., 0., 0., 1.];
    let tilt = [0.05_f32.sin(), 0., 0., 0.05_f32.cos()];
    assert_eq!(step(&mut s, flat, 1., true, true), 0);
    assert_eq!(step(&mut s, tilt, 1., true, false), 1);
    assert!((s[7] + 0.05).abs() < 1e-6 && s[8] == 0.);
    step(&mut s, flat, 1., true, true);
    assert_eq!(step(&mut s, flat, 1., true, false), 0);
}
