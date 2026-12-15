//! Mesh kubus isometrik untuk thumbnail skin. Java tetap memakai Canvas.drawBitmapMesh.

const ISO: [[f32; 2]; 7] = [
    [0.5, 1.0],
    [0.9330127, 0.75],
    [0.066987306, 0.75],
    [0.5, 0.0],
    [0.9330127, 0.25],
    [0.066987306, 0.25],
    [0.5, 0.5],
];

const FACES: [[usize; 4]; 6] = [
    [5, 6, 2, 0], // left
    [6, 4, 0, 1], // right
    [5, 3, 6, 4], // top
    [3, 4, 6, 1], // rear right
    [5, 3, 2, 6], // rear left
    [2, 6, 0, 1], // bottom
];

#[no_mangle]
pub extern "C" fn mojo_skin_mesh(face: i32, multiplier: f32, offset: f32, out: *mut f32) {
    if face < 0 || face as usize >= FACES.len() || out.is_null() {
        return;
    }
    for (i, &point) in FACES[face as usize].iter().enumerate() {
        unsafe {
            *out.add(i * 2) = ISO[point][0] * multiplier + offset;
            *out.add(i * 2 + 1) = ISO[point][1] * multiplier + offset;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn left_face_mesh() {
        let mut out = [0f32; 8];
        mojo_skin_mesh(0, 64.0, 0.0, out.as_mut_ptr());
        assert_eq!(out[0], 0.066987306 * 64.0);
        assert_eq!(out[1], 0.25 * 64.0);
        assert_eq!(out[7], 64.0);
    }
}
