use crate::contentmeta;
use crate::maven;
use crate::sha::{hash_file, Kind};
use std::{
    collections::HashSet,
    fs, io,
    path::{Component, Path},
};

fn mod_state(name: &str) -> Option<bool> {
    if name.starts_with('.') || name.contains('/') {
        return None;
    }
    let suffix = |ext: &[u8]| name.as_bytes()[name.len().saturating_sub(ext.len())..]
        .eq_ignore_ascii_case(ext);
    if suffix(b".jar") {
        Some(true)
    } else if suffix(b".jar.disabled") {
        Some(false)
    } else {
        None
    }
}

pub(crate) fn mods(dir: &Path) -> Option<Vec<u8>> {
    let mut entries = Vec::new();
    let mut bytes = 0;
    for file in fs::read_dir(dir).ok()? {
        let file = file.ok()?;
        let name = file.file_name().into_string().ok()?;
        if let Some(active) = mod_state(&name) {
            let kind = file.file_type().ok()?;
            if kind.is_file() || (kind.is_symlink() && file.path().is_file()) {
                bytes += name.len() + 2;
                let base = if active {
                    &name
                } else {
                    &name[..name.len() - 9]
                };
                entries.push((base.to_lowercase(), active, name));
            }
        }
    }
    entries.sort_unstable();
    let mut out = Vec::with_capacity(bytes);
    for (_, active, name) in entries {
        out.push(if active { b'1' } else { b'0' });
        out.extend_from_slice(name.as_bytes());
        out.push(0);
    }
    Some(out)
}

// Same version boundary as ModFiles.baseName: [-_+]v? followed by a digit.
fn base_name(name: &str) -> &str {
    let bytes = name.as_bytes();
    for i in 1..bytes.len() {
        if matches!(bytes[i], b'-' | b'_' | b'+') {
            let tail = &bytes[i+1..];
            if tail.strip_prefix(b"v").unwrap_or(tail).first().is_some_and(u8::is_ascii_digit) {
                return &name[..i];
            }
        }
    }
    name.rsplit_once('.').filter(|(base, _)| !base.is_empty()).map_or(name, |(base, _)| base)
}

fn installed(dir: &Path, base: &str) -> Option<bool> {
    for entry in fs::read_dir(dir).ok()? {
        let name = entry.ok()?.file_name();
        let name = name.to_str()?;
        if !name.ends_with(".jar") { continue; }
        let candidate = base_name(name);
        if candidate.eq_ignore_ascii_case(base) || (!candidate.is_ascii() && candidate.to_lowercase() == base) {
            return Some(true);
        }
    }
    Some(false)
}

fn toggle(path: &Path) -> io::Result<()> {
    let name = path.file_name().and_then(|s| s.to_str()).unwrap_or("");
    let target = match mod_state(name) {
        Some(true) => path.with_file_name(format!("{name}.disabled")),
        Some(false) => path.with_file_name(&name[..name.len() - 9]),
        None => return Err(io::ErrorKind::InvalidInput.into()),
    };
    if !path.is_file() {
        return Err(io::ErrorKind::NotFound.into());
    }
    match target.symlink_metadata() {
        Err(e) if e.kind() == io::ErrorKind::NotFound => fs::rename(path, target),
        Err(e) => Err(e),
        Ok(_) => Err(io::ErrorKind::AlreadyExists.into()),
    }
}

// One batch per index. NUL separates the UTF-8 fields; names can contain tabs and newlines.
// Emit only pending objects as (relative path, remote path, size) triples.
fn assets(input: &str) -> Option<Vec<u8>> {
    let mut fields = input.split_terminator('\0');
    let base = Path::new(fields.next()?);
    let hashed = fields.next()? == "1";
    let mode = fields.next()?;
    let mut seen = HashSet::new();
    let mut pending = Vec::new();
    while let Some(hash) = fields.next() {
        let size = fields.next()?;
        let name = fields.next()?;
        let expected = crate::download::decode_sha1(hash.as_bytes().try_into().ok()?)?;
        let length = size.parse::<u64>().ok()?;
        if hashed && !seen.insert(hash) {
            continue;
        }
        let remote = format!("{}/{hash}", &hash[..2]);
        let relative = if hashed { remote.as_str() } else { name };
        if relative.is_empty()
            || !Path::new(relative)
                .components()
                .all(|c| matches!(c, Component::Normal(_)))
        {
            return None;
        }
        let path = base.join(relative);
        let valid = path.metadata().is_ok_and(|m| {
            m.is_file()
                && (mode == "exists"
                    || (m.len() == length
                        && (mode == "size"
                            || hash_file(Kind::Sha1, &path).is_ok_and(|h| h == expected))))
        });
        if !valid {
            pending.push((relative.to_owned(), remote, size));
        }
    }
    let mut dirs = HashSet::new();
    let mut result = Vec::new();
    for (relative, remote, size) in &pending {
        let parent = Path::new(relative).parent()?;
        if dirs.insert(parent) {
            fs::create_dir_all(base.join(parent)).ok()?;
        }
        for field in [relative.as_str(), remote.as_str(), *size] {
            result.extend_from_slice(field.as_bytes());
            result.push(0);
        }
    }
    Some(result)
}

/// op 13: substitusi `${key}` pada argument. `template\0key\0value\0...\0END`.
fn insert_json_variables(input: &str) -> Option<Vec<u8>> {
    let mut fields = input.split('\0');
    let mut result = fields.next()?.to_string();
    while let (Some(key), Some(value)) = (fields.next(), fields.next()) {
        if key == "END" { break; }
        result = result.replace(&format!("${{{key}}}"), value);
    }
    Some(result.into_bytes())
}

/// op 12: tanggal rilis `yyyy-MM-dd` (atau awalan ISO) → `year\0month\0day\0END`.
fn date_parts(input: &str) -> Option<Vec<u8>> {
    let date = input.split('T').next()?;
    let bytes = date.as_bytes();
    if bytes.len() != 10 || bytes[4] != b'-' || bytes[7] != b'-' {
        return None;
    }
    let digits = [0usize, 1, 2, 3, 5, 6, 8, 9];
    if digits.iter().any(|&i| !bytes[i].is_ascii_digit()) {
        return None;
    }
    let year = &date[..4];
    let month = &date[5..7];
    let day = &date[8..10];
    let month_value: u32 = month.parse().ok()?;
    let day_value: u32 = day.parse().ok()?;
    if !(1..=12).contains(&month_value) || !(1..=31).contains(&day_value) {
        return None;
    }
    let mut out = push_fields(&[year, month, day]);
    out.extend_from_slice(b"END\0");
    Some(out)
}

/// op 8: daftar versi Minecraft. `release\0snapshot\0` lalu 7 field per versi
/// (id, type, time, releaseTime, sha1, url, size), diakhiri penanda `END`.
fn version_list_query(input: &str) -> Option<Vec<u8>> {
    let json: serde_json::Value = serde_json::from_str(input).ok()?;
    let latest = json.get("latest")?;
    let release = latest.get("release")?.as_str()?;
    let snapshot = latest.get("snapshot")?.as_str()?;
    let mut out = push_fields(&[release, snapshot]);
    for version in json.get("versions")?.as_array()? {
        let get = |key: &str| version.get(key).and_then(serde_json::Value::as_str).unwrap_or("");
        let size = version.get("size").map(|v| match v {
            serde_json::Value::String(s) => s.clone(),
            other => other.to_string(),
        }).unwrap_or_else(|| "0".to_string());
        for field in [get("id"), get("type"), get("time"), get("releaseTime"), get("sha1"), get("url"), size.as_str()] {
            out.extend_from_slice(field.as_bytes());
            out.push(0);
        }
    }
    out.extend_from_slice(b"END\0");
    Some(out)
}

/// op 9: parse file versi individual + gabung inheritsFrom di Rust.
/// Hasilnya JSON kanonik yang masih di-bind Gson di Java (tahap 2).
fn version_file_query(input: &str) -> Option<Vec<u8>> {
    use serde_json::Value;
    let canonical = |v: &Value| serde_json::to_string(v).ok().and_then(|s| crate::version::object(&s));
    let mut f = input.split('\0');
    let path = Path::new(f.next()?);
    let skip = f.next()? == "1";
    let custom: Value = serde_json::from_slice(&fs::read(path).ok()?).ok()?;
    if skip {
        return canonical(&custom);
    }
    let inherits = custom.get("inheritsFrom").and_then(Value::as_str);
    let own_id = custom.get("id").and_then(Value::as_str).unwrap_or("");
    let Some(inherits) = inherits else { return canonical(&custom) };
    if inherits == own_id {
        return canonical(&custom);
    }
    let parent_path = path.parent()?.join(inherits).join(format!("{inherits}.json"));
    let mut parent: Value = serde_json::from_slice(&fs::read(parent_path).ok()?).ok()?;

    for key in [
        "assetIndex", "assets", "id", "mainClass", "minecraftArguments",
        "releaseTime", "time", "type", "environment", "disableRendererChecks",
    ] {
        if let Some(value) = custom.get(key) {
            parent.as_object_mut()?.insert(key.to_string(), value.clone());
        }
    }

    if let (Some(parent_args), Some(custom_game)) = (
        parent.get_mut("arguments").and_then(Value::as_object_mut),
        custom.get("arguments").and_then(|a| a.get("game")).and_then(Value::as_array),
    ) {
        if let Some(game) = parent_args.get_mut("game").and_then(Value::as_array_mut) {
            let mut i = 0;
            while i < custom_game.len() {
                let arg = &custom_game[i];
                if let Some(text) = arg.as_str() {
                    if text.starts_with("--") && game.iter().any(|p| p.as_str() == Some(text)) {
                        // Flag duplikat beserta nilai berikutnya dilewati, sama seperti Tools.java.
                        let skip_value = custom_game
                            .get(i + 1)
                            .and_then(Value::as_str)
                            .is_some_and(|next| !next.starts_with("--"));
                        i += if skip_value { 2 } else { 1 };
                        continue;
                    }
                    game.push(arg.clone());
                } else if !game.contains(arg) {
                    game.push(arg.clone());
                }
                i += 1;
            }
        }
    }

    if let Some(java) = parent.get_mut("javaVersion").and_then(Value::as_object_mut) {
        let major = java.get("majorVersion").and_then(Value::as_i64).unwrap_or(0);
        if major == 0 {
            let version = java.get("version").and_then(Value::as_i64).unwrap_or(0);
            java.insert("majorVersion".into(), Value::from(version));
        }
    }
    canonical(&parent)
}

fn push_fields(fields: &[&str]) -> Vec<u8> {
    let mut out = Vec::new();
    for field in fields {
        out.extend_from_slice(field.as_bytes());
        out.push(0);
    }
    out
}

/// op 4: validasi batch aset sebelum `assets()`. Status: 0 = ok, 1 = error sintaks,
/// 2 = gagal internal (pemanggil boleh memakai jalur lama).
fn assets_checked(input: &str) -> Vec<u8> {
    let mut fields = input.split_terminator('\0');
    let (Some(_base), Some(_hashed), Some(_mode)) = (fields.next(), fields.next(), fields.next()) else {
        return vec![b'2'];
    };
    while let (Some(hash), Some(size), Some(name)) = (fields.next(), fields.next(), fields.next()) {
        let label = if name.is_empty() { hash } else { name };
        let valid = hash.len() == 40
            && hash.bytes().all(|b| b.is_ascii_hexdigit())
            && size.parse::<u64>().is_ok()
            && !name.starts_with('/')
            && Path::new(name)
                .components()
                .all(|c| matches!(c, Component::Normal(_)));
        if !valid {
            let mut out = vec![b'1'];
            out.extend_from_slice(format!("Invalid asset: {label}").as_bytes());
            return out;
        }
    }
    match assets(input) {
        Some(mut data) => {
            let mut out = vec![b'0'];
            out.append(&mut data);
            out
        }
        None => vec![b'2'],
    }
}

/// op 5: nama Maven. Mode `p` terima `name\0suffix\0ext`, mode `f` terima
/// `provider\0module\0version\0extra\0suffix\0ext`.
fn maven_query(input: &str) -> Option<Vec<u8>> {
    let mut f = input.split('\0');
    let mode = f.next()?;
    let (name, suffix, ext) = if mode == "p" {
        let name = maven::parse(f.next()?)?;
        (name, f.next().unwrap_or("").to_string(), f.next().unwrap_or(".jar").to_string())
    } else if mode == "f" {
        let provider = f.next()?;
        let module = f.next()?;
        let version = f.next()?;
        let extra = f.next()?;
        (
            maven::MavenName {
                provider: provider.to_string(),
                module: module.to_string(),
                version: (!version.is_empty()).then(|| version.to_string()),
                extra: (!extra.is_empty()).then(|| extra.to_string()),
            },
            f.next().unwrap_or("").to_string(),
            f.next().unwrap_or(".jar").to_string(),
        )
    } else {
        return None;
    };
    let suffix = (!suffix.is_empty()).then_some(suffix.as_str());
    let path = maven::to_path(&name, suffix, &ext).unwrap_or_default();
    let version = name.version.unwrap_or_default();
    let extra = name.extra.unwrap_or_default();
    Some(push_fields(&[name.provider.as_str(), name.module.as_str(), version.as_str(), extra.as_str(), path.as_str()]))
}

/// op 6: metadata mod/pack. `kind\0path\0name\0` → `title\0description\0icon\0`.
fn content_query(input: &str) -> Option<Vec<u8>> {
    let mut f = input.split('\0');
    let kind = f.next()?.parse::<i32>().ok()?;
    let path = Path::new(f.next()?);
    let name = f.next()?;
    let meta = contentmeta::read(kind, path, name).ok()?;
    Some(push_fields(&[meta.title.as_str(), meta.description.as_str(), meta.icon_path.as_str()]))
}

/// op 7: parse indeks aset dengan serde_json, hitung base path, lalu jalankan pemeriksaan.
/// `path\0index\0assetsPath\0obsoletePath\0mode\0` → `base\0rel\0remote\0size\0...`
fn asset_index_query(input: &str) -> Option<Vec<u8>> {
    let mut f = input.split('\0');
    let (Some(path), Some(index), Some(assets_path), Some(obsolete), Some(mode)) =
        (f.next(), f.next(), f.next(), f.next(), f.next())
    else {
        return None;
    };
    let data = fs::read(path).ok()?;
    if data.len() > 16 * 1024 * 1024 {
        return None;
    }
    let json: serde_json::Value = serde_json::from_slice(&data).ok()?;
    let mapped = json.get("map_to_resources").and_then(serde_json::Value::as_bool).unwrap_or(false);
    let virtual_ = json.get("virtual").and_then(serde_json::Value::as_bool).unwrap_or(false);
    let base = if mapped {
        obsolete.to_string()
    } else if virtual_ {
        assets_path.to_string()
    } else {
        format!("{assets_path}/objects")
    };
    let hashed = !virtual_ && !mapped;
    let objects = json.get("objects")?.as_object()?;
    let mut batch = String::new();
    for field in [base.as_str(), if hashed { "1" } else { "0" }, mode] {
        batch.push_str(field);
        batch.push('\0');
    }
    for (name, value) in objects {
        let hash = value.get("hash")?.as_str()?;
        let size = value.get("size")?;
        let size = match size {
            serde_json::Value::String(s) => s.clone(),
            _ => size.to_string(),
        };
        if hash.len() != 40
            || !hash.bytes().all(|b| b.is_ascii_hexdigit())
            || name.starts_with('/')
            || !Path::new(name).components().all(|c| matches!(c, Component::Normal(_)))
        {
            return None;
        }
        for field in [hash, size.as_str(), name.as_str()] {
            batch.push_str(field);
            batch.push('\0');
        }
    }
    let mut out = base.into_bytes();
    out.push(0);
    out.extend_from_slice(&assets(&batch)?);
    Some(out)
}

#[no_mangle]
pub unsafe extern "C" fn mojo_catalog(
    op: i32,
    data: *const u8,
    len: usize,
    out_len: *mut usize,
) -> *mut u8 {
    let input = std::str::from_utf8(std::slice::from_raw_parts(data, len)).ok();
    let result = input.and_then(|s| match op {
        0 => mods(Path::new(s)),
        1 => Some(vec![match toggle(Path::new(s)) {
            Ok(()) => 0,
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => 1,
            Err(_) => 2,
        }]),
        2 => assets(s),
        3 => {
            let (dir, base) = s.split_once('\0')?;
            installed(Path::new(dir), base).map(|found| vec![u8::from(found)])
        }
        4 => Some(assets_checked(s)),
        5 => maven_query(s),
        6 => content_query(s),
        7 => asset_index_query(s),
        8 => version_list_query(s),
        9 => version_file_query(s),
        10 => crate::version::object(s),
        11 => crate::version::file_properties(s),
        12 => date_parts(s),
        13 => insert_json_variables(s),
        14 => {
            let (arch, rules) = crate::rules::from_input(s)?;
            Some(crate::rules::rule_set_check(&rules, arch).into_bytes())
        }
        15..=19 => crate::mathutils::op((op - 15) as u8, s),
        20..=21 => crate::gameversions::op((op - 20) as u8, s),
        22..=23 => crate::datetime::op((op - 22) as u8, s),
        24..=26 => crate::keycodes::op((op - 24) as u8, s),
        27..=28 => crate::signature::op((op - 27) as u8, s),
        29..=30 => crate::matrix::op((op - 29) as u8, s),
        31..=33 => crate::cropper::op((op - 31) as u8, s),
        34..=36 => crate::content::op((op - 34) as u8, s),
        37..=40 => crate::cache::op((op - 37) as u8, s),
        41..=44 => crate::lyrics::op((op - 41) as u8, s),
        _ => None,
    });
    let Some(bytes) = result else {
        return std::ptr::null_mut();
    };
    *out_len = bytes.len();
    Box::into_raw(bytes.into_boxed_slice()) as *mut u8
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn installed_versions() {
        assert_eq!(base_name("fabric-api-0.119.jar"), "fabric-api");
        assert_eq!(base_name("β_mod+v2.jar"), "β_mod");
        assert_eq!(base_name("test-vx.jar"), "test-vx");
    }

    #[test]
    fn mod_lifecycle() {
        let dir = std::env::temp_dir().join(format!("mods-{}", std::process::id()));
        fs::create_dir(&dir).unwrap();
        for name in [".hidden.jar", "β.jar", "A.JAR.DISABLED", "other.zip"] {
            fs::write(dir.join(name), b"jar").unwrap();
        }
        assert_eq!(mods(&dir).unwrap(), "0A.JAR.DISABLED\01β.jar\0".as_bytes());
        assert_eq!(installed(&dir, "β"), Some(true));
        assert_eq!(installed(&dir, "a"), Some(false));
        toggle(&dir.join("A.JAR.DISABLED")).unwrap();
        assert!(dir.join("A.JAR").exists());
        fs::write(dir.join("A.JAR.disabled"), b"other").unwrap();
        assert_eq!(
            toggle(&dir.join("A.JAR")).unwrap_err().kind(),
            io::ErrorKind::AlreadyExists
        );
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn index_modes_and_aliases() {
        let dir = std::env::temp_dir().join(format!("index-{}", std::process::id()));
        let hash = "a9993e364706816aba3e25717850c26c9cd0d89d";
        let remote = format!("a9/{hash}");
        let input = |hashed, mode| {
            format!(
                "{}\0{hashed}\0{mode}\0{hash}\x003\0one\0{hash}\x003\0two\0",
                dir.display()
            )
        };
        let pending = format!("{remote}\0{remote}\x003\0");
        assert_eq!(assets(&input(1, "sha1")).unwrap(), pending.as_bytes());
        fs::write(dir.join(&remote), b"bad").unwrap();
        assert!(assets(&input(1, "size")).unwrap().is_empty());
        assert_eq!(assets(&input(1, "sha1")).unwrap(), pending.as_bytes());
        fs::write(dir.join(&remote), b"abc").unwrap();
        assert!(assets(&input(1, "sha1")).unwrap().is_empty());
        assert_eq!(
            assets(&input(0, "sha1")).unwrap(),
            format!("one\0{remote}\x003\0two\0{remote}\x003\0").as_bytes()
        );
        assert!(assets(&input(0, "sha1").replace("one", "../one")).is_none());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn version_list_fields() {
        let json = r#"{"latest":{"release":"1.21","snapshot":"25w01a"},"versions":[
            {"id":"1.21","type":"release","time":"2024-06-13","releaseTime":"2024-06-13","sha1":"abc","url":"https://x/1.21.json","size":123}
        ]}"#;
        let out = version_list_query(json).unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&out).unwrap().split('\0').collect();
        assert_eq!(fields[0], "1.21");
        assert_eq!(fields[1], "25w01a");
        assert_eq!(fields[2], "1.21");
        assert_eq!(fields[8], "123");
        assert_eq!(fields[9], "END");
    }

    #[test]
    fn version_file_merges_inheritance() {
        let dir = std::env::temp_dir().join(format!("version-{}", std::process::id()));
        let base = dir.join("base");
        fs::create_dir_all(&base).unwrap();
        fs::write(
            base.join("base.json"),
            r#"{"id":"base","mainClass":"Base","javaVersion":{"version":17,"majorVersion":0},"arguments":{"game":["--a","1"]}}"#,
        ).unwrap();
        let custom = dir.join("custom.json");
        fs::write(
            &custom,
            r#"{"id":"custom","inheritsFrom":"base","mainClass":"Custom","arguments":{"game":["--a","2","--b"]}}"#,
        ).unwrap();
        let out = version_file_query(&format!("{}\0{}", custom.display(), 0)).unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&out).unwrap().split('\0').collect();
        assert_eq!(fields[0], "custom");       // id
        assert_eq!(fields[9], "Custom");       // mainClass
        assert_eq!(fields[14], "17");          // javaVersion.majorVersion
        // arguments.game: count=3, lalu pasangan tag S + nilai
        assert_eq!(fields[28], "3");
        assert_eq!(fields[30], "--a");
        assert_eq!(fields[32], "1");
        assert_eq!(fields[34], "--b");
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn release_date_parts() {
        let out = date_parts("2024-06-13T12:00:00Z").unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&out).unwrap().split('\0').collect();
        assert_eq!(fields[0], "2024");
        assert_eq!(fields[1], "06");
        assert_eq!(fields[2], "13");
        assert_eq!(fields[3], "END");
        assert!(date_parts("13/06/2024").is_none());
    }

    #[test]
    fn json_variable_substitution() {
        let out = insert_json_variables("--x ${a} --y ${b}\0a\0A\0b\0B\0END\0").unwrap();
        assert_eq!(std::str::from_utf8(&out).unwrap(), "--x A --y B");
    }
}
