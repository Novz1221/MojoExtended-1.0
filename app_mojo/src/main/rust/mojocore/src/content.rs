//! Helper murni dari `ContentApi.java`: capitalize, compact, dan parseTime.

use crate::datetime::days_from_civil;

pub fn capitalize(value: &str) -> String {
    if value.is_empty() {
        return String::new();
    }
    let mut chars = value.chars();
    let first = chars.next().unwrap();
    let mut out: String = first.to_uppercase().collect();
    out.push_str(&value[first.len_utf8()..].replace('-', " "));
    out
}

pub fn compact(value: i64) -> String {
    if value >= 1_000_000_000 {
        format!("{}B", value / 1_000_000_000)
    } else if value >= 1_000_000 {
        format!("{}M", value / 1_000_000)
    } else if value >= 1_000 {
        format!("{}K", value / 1_000)
    } else {
        value.to_string()
    }
}

/// `yyyy-MM-dd'T'HH:mm:ss` (19 char) dalam UTC -> epoch millis.
/// Mengembalikan 0 untuk input yang tidak valid, sama seperti Java.
pub fn parse_time(iso: &str) -> i64 {
    if iso.len() < 19 {
        return 0;
    }
    let bytes = iso.as_bytes();
    for &i in &[0usize, 1, 2, 3, 5, 6, 8, 9, 11, 12, 14, 15, 17, 18] {
        if !bytes[i].is_ascii_digit() {
            return 0;
        }
    }
    if bytes[4] != b'-' || bytes[7] != b'-' || bytes[10] != b'T' || bytes[13] != b':' || bytes[16] != b':' {
        return 0;
    }
    let number = |start: usize, end: usize| -> Option<u32> { iso[start..end].parse().ok() };
    let year = match number(0, 4) {
        Some(value) => value as i32,
        None => return 0,
    };
    let month = match number(5, 7) {
        Some(value) => value,
        None => return 0,
    };
    let day = match number(8, 10) {
        Some(value) => value,
        None => return 0,
    };
    let hour = match number(11, 13) {
        Some(value) => value,
        None => return 0,
    };
    let minute = match number(14, 16) {
        Some(value) => value,
        None => return 0,
    };
    let second = match number(17, 19) {
        Some(value) => value,
        None => return 0,
    };
    if !(1..=12).contains(&month)
        || !(1..=31).contains(&day)
        || hour > 23
        || minute > 59
        || second > 59
    {
        return 0;
    }
    days_from_civil(year, month, day) * 86_400_000
        + i64::from(hour) * 3_600_000
        + i64::from(minute) * 60_000
        + i64::from(second) * 1_000
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => Some(capitalize(input).into_bytes()),
        1 => Some(compact(input.parse::<i64>().ok()?).into_bytes()),
        2 => Some(parse_time(input).to_string().into_bytes()),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn capitalize_replaces_dashes() {
        assert_eq!(capitalize("fabric-loader"), "Fabric loader");
        assert_eq!(capitalize(""), "");
        assert_eq!(capitalize("forge"), "Forge");
    }

    #[test]
    fn compact_units() {
        assert_eq!(compact(999), "999");
        assert_eq!(compact(1_500), "1K");
        assert_eq!(compact(2_400_000), "2M");
        assert_eq!(compact(3_000_000_000), "3B");
    }

    #[test]
    fn parse_iso_utc() {
        assert_eq!(parse_time("2025-02-25T10:30:15+00:00"), 1_740_479_415_000);
        assert_eq!(parse_time("2025-02-25"), 0);
        assert_eq!(parse_time("garbage-garbage"), 0);
    }

    #[test]
    fn wire_format() {
        assert_eq!(op(0, "fabric-loader").unwrap(), b"Fabric loader");
        assert_eq!(op(1, "1500").unwrap(), b"1K");
        assert_eq!(op(2, "2025-02-25T10:30:15+00:00").unwrap(), b"1740479415000");
    }
}
