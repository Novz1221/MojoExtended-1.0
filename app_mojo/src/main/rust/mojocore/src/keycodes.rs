//! Tabel pemetaan keycode Android dari `KeycodeUtils.java`.
//! Elemen terakhir sengaja 0/UNKNOWN: array Java dialokasikan 106 slot tetapi
//! static initializer mengisi 105, jadi slot terakhir tetap default.

pub const KEYCODES: [i32; 106] = [
    0, 4, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 18, 19, 20, 21, 22, 29, 30, 31, 32, 33, 34, 35,
    36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58,
    59, 60, 61, 62, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 77, 81, 92, 93, 111, 113, 114,
    115, 116, 122, 123, 124, 131, 132, 133, 134, 135, 136, 137, 138, 139, 140, 141, 142, 143,
    144, 145, 146, 147, 148, 149, 150, 151, 152, 153, 154, 155, 156, 157, 158, 159, 160, 161, 0,
];

pub const KEY_NAMES: [&str; 106] = [
    "UNKNOWN", "BACK", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "POUND", "DPAD_UP",
    "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J",
    "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "COMMA",
    "PERIOD", "ALT_LEFT", "ALT_RIGHT", "SHIFT_LEFT", "SHIFT_RIGHT", "TAB", "SPACE", "ENTER",
    "DEL", "GRAVE", "MINUS", "EQUALS", "LEFT_BRACKET", "RIGHT_BRACKET", "BACKSLASH", "SEMICOLON",
    "APOSTROPHE", "SLASH", "AT", "PLUS", "PAGE_UP", "PAGE_DOWN", "ESCAPE", "CTRL_LEFT",
    "CTRL_RIGHT", "CAPS_LOCK", "BREAK", "MOVE_HOME", "MOVE_END", "INSERT", "F1", "F2", "F3", "F4",
    "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "NUM_LOCK", "NUMPAD_0", "NUMPAD_1",
    "NUMPAD_2", "NUMPAD_3", "NUMPAD_4", "NUMPAD_5", "NUMPAD_6", "NUMPAD_7", "NUMPAD_8",
    "NUMPAD_9", "NUMPAD_DIVIDE", "NUMPAD_MULTIPLY", "NUMPAD_SUBTRACT", "NUMPAD_ADD", "NUMPAD_DOT",
    "NUMPAD_COMMA", "NUMPAD_ENTER", "NUMPAD_EQUALS", "UNKNOWN",
];

pub fn value_by_index(index: usize) -> Option<i32> {
    KEYCODES.get(index).copied()
}

/// Replikasi `Arrays.binarySearch` + `if (ret < 1) return 0` dari Java.
/// Array tidak sepenuhnya terurut karena slot terakhir 0, jadi pakai binary
/// search manual (bukan `slice::binary_search` yang mengasumsikan terurut).
pub fn index_by_value(key: i32) -> usize {
    let mut low: i32 = 0;
    let mut high: i32 = KEYCODES.len() as i32 - 1;
    while low <= high {
        let mid = ((low + high) / 2) as usize;
        let mid_value = KEYCODES[mid];
        if mid_value < key {
            low = mid as i32 + 1;
        } else if mid_value > key {
            high = mid as i32 - 1;
        } else {
            return if mid < 1 { 0 } else { mid };
        }
    }
    0
}

pub fn names() -> Vec<u8> {
    KEY_NAMES.join("\0").into_bytes()
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => Some(value_by_index(input.parse::<usize>().ok()?)?.to_string().into_bytes()),
        1 => Some(index_by_value(input.parse::<i32>().ok()?).to_string().into_bytes()),
        2 => Some(names()),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn table_shape() {
        assert_eq!(KEYCODES.len(), 106);
        assert_eq!(KEY_NAMES.len(), 106);
        assert_eq!(value_by_index(0), Some(0));
        assert_eq!(value_by_index(105), Some(0));
        assert_eq!(value_by_index(106), None);
    }

    #[test]
    fn lookup_forward_and_reverse() {
        assert_eq!(value_by_index(17), Some(29)); // A
        assert_eq!(index_by_value(29), 17);
        assert_eq!(value_by_index(104), Some(161)); // NUMPAD_EQUALS
        // Slot terakhir yang bernilai 0 mengganggu binary search untuk 161,
        // persis seperti perilaku Arrays.binarySearch di Java.
        assert_eq!(index_by_value(161), 0);
        assert_eq!(index_by_value(9999), 0);
    }

    #[test]
    fn names_match_java_key_code_to_string() {
        let all = names();
        let parts: Vec<&str> = std::str::from_utf8(&all).unwrap().split('\0').collect();
        assert_eq!(parts.len(), 106);
        assert_eq!(parts[1], "BACK");
        assert_eq!(parts[17], "A");
        assert_eq!(parts[104], "NUMPAD_EQUALS");
        assert_eq!(parts[105], "UNKNOWN");
    }

    #[test]
    fn wire_format() {
        assert_eq!(op(0, "17").unwrap(), b"29");
        assert_eq!(op(1, "29").unwrap(), b"17");
        let expected = KEY_NAMES.iter().map(|name| name.len()).sum::<usize>() + KEY_NAMES.len() - 1;
        assert_eq!(op(2, "").unwrap().len(), expected);
    }
}
