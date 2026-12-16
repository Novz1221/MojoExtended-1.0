//! Operasi matematika murni dari `git.artdeell.mojo.utils.MathUtils`.
//! Tidak bergantung Android sehingga bisa di-unit-test langsung.

/// Port dari Arduino `map`: pemetaan linear dari rentang input ke rentang output.
pub fn map(x: f32, in_min: f32, in_max: f32, out_min: f32, out_max: f32) -> f32 {
    (x - in_min) * (out_max - out_min) / (in_max - in_min) + out_min
}

/// Jarak dua titik. Java memakai `Math.hypot` (double) lalu cast ke float;
/// kita lakukan hal yang sama supaya hasilnya identik.
pub fn dist4(x1: f32, y1: f32, x2: f32, y2: f32) -> f32 {
    dist2(x2 - x1, y2 - y1)
}

pub fn dist2(dx: f32, dy: f32) -> f32 {
    (f64::from(dx)).hypot(f64::from(dy)) as f32
}

/// Hasil `findNearestPositive`: index objek di list asli dan selisihnya.
pub struct Ranked {
    pub index: usize,
    pub rank: i32,
}

/// Cari nilai pertama yang >= target dengan selisih terkecil.
/// Objek dengan nilai < target dilewati. `None` bila semua nilai < target.
pub fn find_nearest_positive(target: i32, values: &[i32]) -> Option<Ranked> {
    let mut delta = i32::MAX;
    let mut selected: Option<usize> = None;
    for (index, &value) in values.iter().enumerate() {
        if value < target {
            continue;
        }
        let current = value.wrapping_sub(target);
        if current == 0 {
            return Some(Ranked { index, rank: 0 });
        }
        if current >= delta {
            continue;
        }
        delta = current;
        selected = Some(index);
    }
    selected.map(|index| Ranked { index, rank: delta })
}

/// 0 bila nilai pertama <= nilai kedua, jika tidak 1 (sama seperti Java).
pub fn object_min(first: i32, second: i32) -> usize {
    usize::from(first > second)
}

fn floats(input: &str, expected: usize) -> Option<Vec<f32>> {
    let values: Vec<f32> = input
        .split('\0')
        .map(|part| part.parse::<f32>().ok())
        .collect::<Option<Vec<_>>>()?;
    if values.len() == expected {
        Some(values)
    } else {
        None
    }
}

/// Wire format untuk JNI (`catalog` op 15..19).
///
/// - 0: `x\in_min\in_max\out_min\out_max` -> float
/// - 1: `x1\y1\x2\y2` -> float
/// - 2: `dx\dy` -> float
/// - 3: `target\count\v0\...` -> `index\rank`, atau kosong bila tidak ada
/// - 4: `v1\v2` -> `0` atau `1`
pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => {
            let v = floats(input, 5)?;
            Some(map(v[0], v[1], v[2], v[3], v[4]).to_string().into_bytes())
        }
        1 => {
            let v = floats(input, 4)?;
            Some(dist4(v[0], v[1], v[2], v[3]).to_string().into_bytes())
        }
        2 => {
            let v = floats(input, 2)?;
            Some(dist2(v[0], v[1]).to_string().into_bytes())
        }
        3 => {
            let mut fields = input.split('\0');
            let target: i32 = fields.next()?.parse().ok()?;
            let count: usize = fields.next()?.parse().ok()?;
            let values: Vec<i32> = fields
                .take(count)
                .map(|part| part.parse::<i32>().ok())
                .collect::<Option<Vec<_>>>()?;
            if values.len() != count {
                return None;
            }
            match find_nearest_positive(target, &values) {
                Some(ranked) => Some(format!("{}\0{}", ranked.index, ranked.rank).into_bytes()),
                None => Some(Vec::new()),
            }
        }
        4 => {
            let mut fields = input.split('\0');
            let first: i32 = fields.next()?.parse().ok()?;
            let second: i32 = fields.next()?.parse().ok()?;
            Some(object_min(first, second).to_string().into_bytes())
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn map_linear() {
        assert_eq!(map(50.0, 0.0, 100.0, 0.0, 1.0), 0.5);
        assert_eq!(map(0.0, 0.0, 100.0, -10.0, 10.0), -10.0);
        assert_eq!(map(100.0, 0.0, 100.0, -10.0, 10.0), 10.0);
    }

    #[test]
    fn distance() {
        assert_eq!(dist2(3.0, 4.0), 5.0);
        assert_eq!(dist4(0.0, 0.0, 3.0, 4.0), 5.0);
        assert_eq!(dist2(0.0, 0.0), 0.0);
    }

    #[test]
    fn nearest_positive_skips_smaller_values() {
        let values = [1, 3, 5, 7];
        let picked = find_nearest_positive(4, &values).unwrap();
        assert_eq!((picked.index, picked.rank), (2, 1));
    }

    #[test]
    fn nearest_positive_exact_match_returns_first() {
        let values = [3, 3, 5];
        let picked = find_nearest_positive(3, &values).unwrap();
        assert_eq!((picked.index, picked.rank), (0, 0));
    }

    #[test]
    fn nearest_positive_none_when_all_smaller() {
        assert!(find_nearest_positive(10, &[1, 3, 5]).is_none());
    }

    #[test]
    fn object_min_ties_choose_first() {
        assert_eq!(object_min(2, 3), 0);
        assert_eq!(object_min(3, 2), 1);
        assert_eq!(object_min(2, 2), 0);
    }

    fn wire(parts: &[&str]) -> String {
        parts.join("\0")
    }

    #[test]
    fn wire_format() {
        assert!(op(0, &wire(&["50", "0"])).is_none()); // field kurang
        assert_eq!(
            op(0, &wire(&["50", "0", "100", "0", "1"])).unwrap(),
            b"0.5".to_vec()
        );
        assert_eq!(op(2, &wire(&["3", "4"])).unwrap(), b"5".to_vec());
        assert_eq!(
            op(3, &wire(&["4", "4", "1", "3", "5", "7"])).unwrap(),
            wire(&["2", "1"]).into_bytes()
        );
        assert!(op(3, &wire(&["10", "3", "1", "3", "5"]))
            .unwrap()
            .is_empty());
        assert_eq!(op(4, &wire(&["2", "3"])).unwrap(), b"0".to_vec());
    }
}
