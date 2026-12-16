//! Operasi matriks `float[9]` dari `MatrixUtils.java`, tanpa Android.

fn floats(input: &str, expected: usize) -> Option<Vec<f32>> {
    let values: Vec<f32> = input
        .split('\0')
        .map(|part| part.parse::<f32>().ok())
        .collect::<Option<Vec<_>>>()?;
    (values.len() == expected).then_some(values)
}

fn join(values: &[f32]) -> Vec<u8> {
    values
        .iter()
        .map(|value| value.to_string())
        .collect::<Vec<_>>()
        .join("\0")
        .into_bytes()
}

/// `Matrix.mapPoints` untuk dua titik: (left, top) dan (right, bottom).
fn map_point(matrix: &[f32; 9], x: f32, y: f32) -> (f32, f32) {
    let persp = matrix[6] * x + matrix[7] * y + matrix[8];
    let (mut px, mut py) = (
        matrix[0] * x + matrix[1] * y + matrix[2],
        matrix[3] * x + matrix[4] * y + matrix[5],
    );
    if matrix[6] != 0.0 || matrix[7] != 0.0 {
        if persp != 0.0 {
            let w = 1.0 / persp;
            px *= w;
            py *= w;
        }
    }
    (px, py)
}

/// Mengubah dua sudut rect dan mengembalikan empat koordinat hasil.
pub fn transform_rect(matrix: &[f32; 9], rect: &[f32; 4]) -> [f32; 4] {
    let (x0, y0) = map_point(matrix, rect[0], rect[1]);
    let (x1, y1) = map_point(matrix, rect[2], rect[3]);
    [x0, y0, x1, y1]
}

/// Invers 3x3 manual, sama persis dengan urutan operasi `inverseMatrix` di Java.
/// `None` berarti determinan nol (matrix tidak bisa di-invers).
pub fn inverse(matrix: &[f32; 9]) -> Option<[f32; 9]> {
    let determinant = matrix[0] * (matrix[4] * matrix[8] - matrix[5] * matrix[7])
        - matrix[1] * (matrix[3] * matrix[8] - matrix[5] * matrix[6])
        + matrix[2] * (matrix[3] * matrix[7] - matrix[4] * matrix[6]);
    if determinant == 0.0 {
        return None;
    }
    let inv_det = 1.0 / determinant;
    let temp = [
        matrix[4] * matrix[8] - matrix[5] * matrix[7],
        matrix[2] * matrix[7] - matrix[1] * matrix[8],
        matrix[1] * matrix[5] - matrix[2] * matrix[4],
        matrix[5] * matrix[6] - matrix[3] * matrix[8],
        matrix[0] * matrix[8] - matrix[2] * matrix[6],
        matrix[2] * matrix[3] - matrix[0] * matrix[5],
        matrix[3] * matrix[7] - matrix[4] * matrix[6],
        matrix[1] * matrix[6] - matrix[0] * matrix[7],
        matrix[0] * matrix[4] - matrix[1] * matrix[3],
    ];
    let mut out = [0f32; 9];
    for i in 0..9 {
        out[i] = temp[i] * inv_det;
    }
    Some(out)
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => {
            let values = floats(input, 13)?;
            let matrix: [f32; 9] = values[..9].try_into().ok()?;
            let rect: [f32; 4] = values[9..].try_into().ok()?;
            Some(join(&transform_rect(&matrix, &rect)))
        }
        1 => {
            let values = floats(input, 9)?;
            let matrix: [f32; 9] = values.try_into().ok()?;
            Some(join(&inverse(&matrix)?))
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn wire(parts: &[&str]) -> String {
        parts.join("\0")
    }

    #[test]
    fn translate_and_scale_rect() {
        let matrix = [2.0, 0.0, 10.0, 0.0, 2.0, 20.0, 0.0, 0.0, 1.0];
        let rect = [1.0, 2.0, 3.0, 4.0];
        assert_eq!(transform_rect(&matrix, &rect), [12.0, 24.0, 16.0, 28.0]);
    }

    #[test]
    fn inverse_affine() {
        let matrix = [2.0, 0.0, 5.0, 0.0, 4.0, 7.0, 0.0, 0.0, 1.0];
        let inv = inverse(&matrix).unwrap();
        assert_eq!(inv, [0.5, 0.0, -2.5, 0.0, 0.25, -1.75, 0.0, 0.0, 1.0]);
    }

    #[test]
    fn singular_matrix() {
        let matrix = [1.0, 2.0, 3.0, 2.0, 4.0, 6.0, 0.0, 0.0, 1.0];
        assert!(inverse(&matrix).is_none());
    }

    #[test]
    fn wire_format() {
        let mut parts = vec!["2", "0", "10", "0", "2", "20", "0", "0", "1"];
        parts.extend_from_slice(&["1", "2", "3", "4"]);
        assert_eq!(
            op(0, &wire(&parts)).unwrap(),
            wire(&["12", "24", "16", "28"]).into_bytes()
        );
        assert!(op(1, &wire(&["1", "2", "3", "2", "4", "6", "0", "0", "1"])).is_none());
    }
}
