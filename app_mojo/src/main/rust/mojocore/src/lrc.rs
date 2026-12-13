//! Parser LRC: "[mm:ss.xx] teks" (boleh banyak stempel) -> daftar (ms, teks) terurut.

pub struct Line {
    pub t: i64,
    pub text: String,
}

/// Baca stempel "[mm:ss(.fff)]" di awal s. Mengembalikan (ms, panjang byte) atau None.
fn stamp(s: &[u8]) -> Option<(i64, usize)> {
    if s.first() != Some(&b'[') {
        return None;
    }
    let mut i = 1;
    let digits = |i: &mut usize, min: usize, max: usize| -> Option<(i64, usize)> {
        let st = *i;
        while *i < s.len() && s[*i].is_ascii_digit() && *i - st < max {
            *i += 1;
        }
        let n = *i - st;
        if n < min {
            return None;
        }
        let v: i64 = std::str::from_utf8(&s[st..*i]).ok()?.parse().ok()?;
        Some((v, n))
    };
    let (min, _) = digits(&mut i, 1, 3)?;
    if s.get(i) != Some(&b':') {
        return None;
    }
    i += 1;
    let (sec, n) = digits(&mut i, 2, 2)?;
    let _ = n;
    let mut ms = 0;
    if matches!(s.get(i), Some(b'.') | Some(b':')) {
        let save = i;
        i += 1;
        match digits(&mut i, 1, 3) {
            Some((v, n)) => {
                ms = match n {
                    1 => v * 100,
                    2 => v * 10,
                    _ => v,
                }
            }
            None => i = save,
        }
    }
    if s.get(i) != Some(&b']') {
        return None;
    }
    Some((min * 60000 + sec * 1000 + ms, i + 1))
}

/// Hapus penanda kata "<mm:ss.xx>" dari teks.
fn strip_inline(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut rest = s;
    while let Some(p) = rest.find('<') {
        let tail = &rest[p..];
        if let Some(q) = tail.find('>') {
            let inner = &tail[1..q];
            let ok = !inner.is_empty()
                && inner.contains(':')
                && inner.bytes().all(|b| b.is_ascii_digit() || b == b':' || b == b'.');
            if ok {
                out.push_str(&rest[..p]);
                rest = &tail[q + 1..];
                continue;
            }
        }
        out.push_str(&rest[..p + 1]);
        rest = &rest[p + 1..];
    }
    out.push_str(rest);
    out
}

pub fn parse(lrc: &str) -> Vec<Line> {
    let mut out = Vec::new();
    for raw in lrc.split('\n') {
        let line = raw.trim();
        let b = line.as_bytes();
        let mut stamps = Vec::new();
        let mut pos = 0;
        while let Some((t, n)) = stamp(&b[pos..]) {
            stamps.push(t);
            pos += n;
        }
        if stamps.is_empty() {
            continue;
        }
        let text = strip_inline(&line[pos..]).trim().to_string();
        for t in stamps {
            out.push(Line { t, text: text.clone() });
        }
    }
    out.sort_by_key(|l| l.t); // stabil, sama seperti Collections.sort
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn basic() {
        let l = parse("[ti:x]\n[00:12.5]Halo\r\n[01:02.34][00:01.000] dua <00:01.10>kata\n[00:03]tanpa frac\n");
        let v: Vec<(i64, &str)> = l.iter().map(|x| (x.t, x.text.as_str())).collect();
        assert_eq!(
            v,
            vec![(1000, "dua kata"), (3000, "tanpa frac"), (12500, "Halo"), (62340, "dua kata")]
        );
    }
}
