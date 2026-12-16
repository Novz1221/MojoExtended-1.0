//! Bagian murni dari `DateUtils.java`: parsing tanggal rilis dan perbandingan.
//! Semua waktu dihitung sebagai UTC epoch millis, jadi konsisten antara
//! tanggal rilis dan tanggal pembanding yang sama-sama dibuat di sini.

/// Hari sejak 1970-01-01 untuk tanggal Gregorian (algoritma Hinnant).
/// `month` 1-based, `day` 1-based.
pub fn days_from_civil(year: i32, month: u32, day: u32) -> i64 {
    let mut y = i64::from(year);
    if month <= 2 {
        y -= 1;
    }
    let m = i64::from(month);
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = if m > 2 { m - 3 } else { m + 9 };
    let doy = (153 * mp + 2) / 5 + i64::from(day) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146097 + doe - 719468
}

fn millis_from_date(year: i32, month: u32, day: u32) -> Option<i64> {
    if !(1..=12).contains(&month) || !(1..=31).contains(&day) {
        return None;
    }
    Some(days_from_civil(year, month, day) * 86_400_000)
}

/// Ambil `yyyy-MM-dd` dari awal string (bagian sebelum 'T'), kembalikan epoch millis.
pub fn parse_release_millis(release_time: &str) -> Option<i64> {
    let date = release_time.split('T').next()?;
    let bytes = date.as_bytes();
    if bytes.len() != 10 || bytes[4] != b'-' || bytes[7] != b'-' {
        return None;
    }
    if ![0usize, 1, 2, 3, 5, 6, 8, 9]
        .iter()
        .all(|&i| bytes[i].is_ascii_digit())
    {
        return None;
    }
    let year: i32 = date[0..4].parse().ok()?;
    let month: u32 = date[5..7].parse().ok()?;
    let day: u32 = date[8..10].parse().ok()?;
    millis_from_date(year, month, day)
}

/// `month` di sini zero-based, sama seperti `GregorianCalendar(year, month, dayOfMonth)`.
pub fn date_before(date_millis: i64, year: i32, month: i32, day: i32) -> Option<bool> {
    if month < 0 || day < 1 {
        return None;
    }
    let target = millis_from_date(year, (month + 1) as u32, day as u32)?;
    Some(date_millis < target)
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => match parse_release_millis(input) {
            Some(millis) => Some(millis.to_string().into_bytes()),
            None => Some(Vec::new()),
        },
        1 => {
            let mut fields = input.split('\0');
            let millis: i64 = fields.next()?.parse().ok()?;
            let year: i32 = fields.next()?.parse().ok()?;
            let month: i32 = fields.next()?.parse().ok()?;
            let day: i32 = fields.next()?.parse().ok()?;
            match date_before(millis, year, month, day)? {
                true => Some(b"1".to_vec()),
                false => Some(b"0".to_vec()),
            }
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn epoch_basics() {
        assert_eq!(days_from_civil(1970, 1, 1), 0);
        assert_eq!(days_from_civil(2000, 1, 1) * 86_400_000, 946_684_800_000);
    }

    #[test]
    fn parse_iso_release() {
        let millis = parse_release_millis("2011-09-15T09:00:00+00:00").unwrap();
        assert_eq!(millis, days_from_civil(2011, 9, 15) * 86_400_000);
        assert_eq!(parse_release_millis("garbage"), None);
    }

    #[test]
    fn compare_month_is_zero_based() {
        let millis = parse_release_millis("2011-07-08T00:00:00+00:00").unwrap();
        // month = 6 (zero-based) berarti Juli.
        assert_eq!(date_before(millis, 2011, 6, 8), Some(false));
        assert_eq!(date_before(millis, 2011, 6, 9), Some(true));
    }

    #[test]
    fn wire_format() {
        assert_eq!(
            op(0, "2025-02-25T10:00:00+00:00").unwrap(),
            (days_from_civil(2025, 2, 25) * 86_400_000).to_string().into_bytes()
        );
        let m = parse_release_millis("2021-03-09T00:00:00+00:00").unwrap();
        let input = format!("{}\0{}\0{}\0{}", m, 2021, 2, 9);
        assert_eq!(op(1, &input).unwrap(), b"0");
    }
}
