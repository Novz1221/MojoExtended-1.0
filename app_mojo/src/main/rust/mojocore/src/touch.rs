// Layout order determines precedence. Keep the original strict edge checks.
fn hit(bounds: &[[f32; 4]], x: f32, y: f32) -> i32 {
    bounds.iter().position(|&[l, t, r, b]| x > l && x < r && y > t && y < b)
        .map_or(-1, |index| index as i32)
}

#[repr(C)]
pub struct Point {
    x: f32,
    y: f32,
    result: i32,
}

/// JNI supplies separate, aligned buffers in native byte order for one UI event.
#[no_mangle]
pub unsafe extern "C" fn mojo_touch_batch(bounds: *const [f32; 4], count: usize,
                                          points: *mut Point, len: usize) {
    let rects = std::slice::from_raw_parts(bounds, count);
    for point in std::slice::from_raw_parts_mut(points, len) {
        point.result = hit(rects, point.x, point.y);
    }
}

#[test]
fn multiple_fingers() {
    let rects = [[0., 0., 10., 10.], [10., 0., 20., 10.]];
    let mut points = [15., 5., 10.].map(|x| Point { x, y: 4., result: -2 });
    unsafe { mojo_touch_batch(rects.as_ptr(), 2, points.as_mut_ptr(), 3) };
    assert_eq!(points.map(|p| p.result), [1, 0, -1]);
}

#[test]
fn overlap_and_edges() {
    let rects = [[0., 0., 10., 10.], [5., 0., 15., 10.]];
    assert_eq!(hit(&rects, 7., 5.), 0);
    assert_eq!(hit(&rects, 10., 5.), 1);
    assert_eq!(hit(&rects, 7., 10.), -1);
    assert_eq!(hit(&rects, f32::NAN, 5.), -1);
    assert_eq!(hit(&[], 7., 5.), -1);
}
