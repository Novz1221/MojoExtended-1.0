// Sample once per curve, keeping JNI off the Android frame loop.
fn ease(kind: i32, factor: f32, t: f32) -> f32 {
    match kind {
        0 => t.powf(2.0 * factor),
        1 => 1.0 - (1.0 - t).powf(2.0 * factor),
        _ => {
            let u = t - 1.0;
            1.0 + u * u * ((factor + 1.0) * u + factor)
        }
    }
}

#[no_mangle]
pub unsafe extern "C" fn mojo_motion(kind: i32, factor: f32, out: *mut f32, count: usize) {
    if count < 2 {
        return;
    }
    let samples = std::slice::from_raw_parts_mut(out, count);
    for (i, value) in samples.iter_mut().enumerate() {
        *value = ease(kind, factor, i as f32 / (count - 1) as f32);
    }
    samples[0] = 0.0;
    samples[count - 1] = 1.0;
}

#[test]
fn curves() {
    assert_eq!(ease(0, 1.0, 0.5), 0.25);
    assert_eq!(ease(1, 1.0, 0.5), 0.75);
    assert!(ease(2, 2.4, 0.8) > 1.0);
}
