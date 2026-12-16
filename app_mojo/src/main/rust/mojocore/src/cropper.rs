//! Geometri crop murni dari paket `imgcropper`
//! (`BitmapCropBehaviour.computePrescaleMatrix`, `crop`, dan
//! `CropperView.pickDesiredDimension`). Bitmap/Canvas tetap di Java.

/// `setScale(ratio, ratio); postTranslate(shiftX, shiftY)` dari Java.
pub fn prescale_matrix(selection: [f32; 4], image_width: i32, image_height: i32) -> [f32; 9] {
    let width = (selection[2] - selection[0]).max(0.0);
    let height = (selection[3] - selection[1]).max(0.0);
    let h_ratio = width / image_width as f32;
    let v_ratio = height / image_height as f32;
    let ratio = h_ratio.min(v_ratio);
    let mut shift_x = (width - image_width as f32 * ratio) / 2.0 + selection[0];
    let mut shift_y = (height - image_height as f32 * ratio) / 2.0 + selection[1];
    if !shift_x.is_finite() {
        shift_x = 0.0;
    }
    if !shift_y.is_finite() {
        shift_y = 0.0;
    }
    [ratio, 0.0, shift_x, 0.0, ratio, shift_y, 0.0, 0.0, 1.0]
}

/// Ukur hasil crop: perkecil bila sisi terbesar melebihi `max_side`.
pub fn crop_target_size(width: i32, height: i32, max_side: i32) -> (i32, i32) {
    let min_dimension = width.min(height);
    if max_side < min_dimension && min_dimension > 0 {
        let ratio = max_side as f32 / min_dimension as f32;
        ((width as f32 * ratio) as i32, (height as f32 * ratio) as i32)
    } else {
        (width, height)
    }
}

/// MeasureSpec Android: UNSPECIFIED = 0, EXACTLY = 1 << 30, AT_MOST = 1 << 29.
pub fn pick_dimension(mode: i32, size: i32, desired: i32) -> i32 {
    if mode == 1 << 30 {
        size
    } else if mode == 1 << 29 {
        size.min(desired)
    } else {
        desired
    }
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    let fields: Vec<&str> = input.split('\0').collect();
    match kind {
        0 => {
            if fields.len() < 6 {
                return None;
            }
            let selection = [
                fields[0].parse::<f32>().ok()?,
                fields[1].parse::<f32>().ok()?,
                fields[2].parse::<f32>().ok()?,
                fields[3].parse::<f32>().ok()?,
            ];
            let width = fields[4].parse::<i32>().ok()?;
            let height = fields[5].parse::<i32>().ok()?;
            let matrix = prescale_matrix(selection, width, height);
            Some(
                matrix
                    .iter()
                    .map(|value| value.to_string())
                    .collect::<Vec<_>>()
                    .join("\0")
                    .into_bytes(),
            )
        }
        1 => {
            if fields.len() < 3 {
                return None;
            }
            let width = fields[0].parse::<i32>().ok()?;
            let height = fields[1].parse::<i32>().ok()?;
            let max_side = fields[2].parse::<i32>().ok()?;
            let (w, h) = crop_target_size(width, height, max_side);
            Some(format!("{}\0{}", w, h).into_bytes())
        }
        2 => {
            if fields.len() < 3 {
                return None;
            }
            let mode = fields[0].parse::<i32>().ok()?;
            let size = fields[1].parse::<i32>().ok()?;
            let desired = fields[2].parse::<i32>().ok()?;
            Some(pick_dimension(mode, size, desired).to_string().into_bytes())
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prescale_centers_image() {
        // Selection 100x100 di (0,0), gambar 200x50 -> ratio 0.5,
        // gambar diskalakan jadi 100x25 lalu ditempatkan di tengah.
        let matrix = prescale_matrix([0.0, 0.0, 100.0, 100.0], 200, 50);
        assert_eq!(matrix[0], 0.5);
        assert_eq!(matrix[4], 0.5);
        assert_eq!(matrix[2], 0.0);
        assert_eq!(matrix[5], 37.5);
    }

    #[test]
    fn prescale_with_offset_selection() {
        let matrix = prescale_matrix([10.0, 20.0, 210.0, 220.0], 200, 50);
        assert_eq!(matrix[2], 10.0);
        assert_eq!(matrix[5], 95.0);
    }

    #[test]
    fn crop_target_shrinks_by_min_side() {
        assert_eq!(crop_target_size(1920, 1080, 500), (888, 500));
        assert_eq!(crop_target_size(100, 200, 500), (100, 200));
    }

    #[test]
    fn measure_spec_modes() {
        assert_eq!(pick_dimension(1 << 30, 720, 300), 720); // EXACTLY
        assert_eq!(pick_dimension(1 << 29, 720, 300), 300); // AT_MOST
        assert_eq!(pick_dimension(0, 720, 300), 300); // UNSPECIFIED
    }

    fn wire(parts: &[&str]) -> String {
        parts.join("\0")
    }

    #[test]
    fn wire_format() {
        assert_eq!(
            op(1, &wire(&["1920", "1080", "500"])).unwrap(),
            wire(&["888", "500"]).into_bytes()
        );
        assert_eq!(op(2, &wire(&["1073741824", "720", "300"])).unwrap(), b"720");
        assert_eq!(op(2, &wire(&["536870912", "720", "300"])).unwrap(), b"300");
    }
}
