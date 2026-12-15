//! Metadata mod/pack dibaca di Rust. Java tetap mendekode Bitmap, tapi tidak perlu
//! membuka zip dan menjalankan regex/JSON parser untuk setiap entri.
use crate::zip;
use serde_json::Value;
use std::fs;
use std::path::Path;

const MAX_BYTES: usize = 4 * 1024 * 1024;

pub struct Meta {
    pub title: String,
    pub description: String,
    /// Path entri zip (atau nama file di folder pack). Kosong berarti tidak ada ikon.
    pub icon_path: String,
}

fn clean(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut chars = s.chars();
    let mut space = false;
    while let Some(c) = chars.next() {
        if c == '§' {
            let _ = chars.next();
            continue;
        }
        if c.is_whitespace() {
            if !space {
                out.push(' ');
                space = true;
            }
        } else {
            out.push(c);
            space = false;
        }
    }
    out.trim().to_string()
}

fn base_name(name: &str) -> String {
    for ext in [".jar", ".zip"] {
        if name.len() >= ext.len() && name[name.len() - ext.len()..].eq_ignore_ascii_case(ext) {
            return name[..name.len() - ext.len()].to_string();
        }
    }
    name.to_string()
}

fn text(v: &Value, key: &str) -> Option<String> {
    v.get(key).and_then(Value::as_str).map(str::to_string)
}

fn first_string(v: &Value) -> Option<String> {
    match v {
        Value::String(s) => Some(s.clone()),
        Value::Object(m) => m.values().find_map(first_string),
        Value::Array(a) => a.iter().find_map(first_string),
        _ => None,
    }
}

fn icon_of(v: &Value) -> Option<String> {
    let icon = v.get("icon")?;
    match icon {
        Value::String(s) => Some(s.clone()),
        _ => first_string(icon),
    }
}

fn toml_value(toml: &str, key: &str) -> Option<String> {
    for line in toml.lines() {
        let line = line.trim_start();
        let Some(rest) = line.strip_prefix(key) else { continue };
        if !rest.starts_with(char::is_whitespace) && !rest.starts_with('=') {
            continue;
        }
        let Some(value) = rest.trim_start().strip_prefix('=') else { continue };
        let value = value.trim_start();
        for quote in ["\"\"\"", "'''", "\"", "'"] {
            if let Some(body) = value.strip_prefix(quote) {
                if let Some(end) = body.find(quote) {
                    return Some(body[..end].to_string());
                }
            }
        }
    }
    None
}

fn safe_icon(raw: Option<String>) -> String {
    let Some(raw) = raw else { return String::new() };
    let path = raw.trim_start_matches('/').replace('\\', "/");
    if Path::new(&path)
        .components()
        .all(|c| matches!(c, std::path::Component::Normal(_)))
    {
        path
    } else {
        String::new()
    }
}

fn json_bytes(data: &[u8]) -> Option<Value> {
    serde_json::from_slice::<Value>(data).ok()
}

fn folder_meta(path: &Path) -> Result<Meta, ()> {
    let mut desc = String::new();
    let mcmeta = path.join("pack.mcmeta");
    if let Ok(data) = fs::read(&mcmeta) {
        if data.len() <= MAX_BYTES {
            if let Some(json) = json_bytes(&data) {
                if let Some(pack) = json.get("pack") {
                    desc = text(pack, "description").unwrap_or_default();
                }
            }
        }
    }
    let icon = if path.join("pack.png").is_file() {
        "pack.png".to_string()
    } else {
        String::new()
    };
    Ok(Meta { title: String::new(), description: clean(&desc), icon_path: icon })
}

fn zip_text(zip: &Path, name: &str) -> Option<String> {
    let bytes = zip::read_entry(zip, name).ok().flatten()?;
    String::from_utf8(bytes).ok()
}

fn mod_meta(zip: &Path) -> Result<Meta, ()> {
    if let Some(raw) = zip_text(zip, "fabric.mod.json") {
        if let Some(json) = json_bytes(raw.as_bytes()) {
            let title = text(&json, "name").unwrap_or_default();
            let desc = text(&json, "description").unwrap_or_default();
            return Ok(Meta { title, description: clean(&desc), icon_path: safe_icon(icon_of(&json)) });
        }
    }
    if let Some(raw) = zip_text(zip, "quilt.mod.json") {
        if let Some(json) = json_bytes(raw.as_bytes()) {
            if let Some(meta) = json.get("quilt_loader").and_then(|q| q.get("metadata")) {
                let title = text(meta, "name").unwrap_or_default();
                let desc = text(meta, "description").unwrap_or_default();
                return Ok(Meta { title, description: clean(&desc), icon_path: safe_icon(text(meta, "icon")) });
            }
        }
    }
    let mut toml = zip_text(zip, "META-INF/neoforge.mods.toml");
    if toml.is_none() {
        toml = zip_text(zip, "META-INF/mods.toml");
    }
    if let Some(toml) = toml {
        let title = toml_value(&toml, "displayName").unwrap_or_default();
        let desc = toml_value(&toml, "description").unwrap_or_default();
        let logo = toml_value(&toml, "logoFile").unwrap_or_default();
        return Ok(Meta { title, description: clean(&desc), icon_path: safe_icon(Some(logo)) });
    }
    if let Some(raw) = zip_text(zip, "mcmod.info") {
        if let Some(json) = json_bytes(raw.as_bytes()) {
            let first = json.as_array().and_then(|a| a.first()).or_else(|| {
                json.get("modList").and_then(Value::as_array).and_then(|a| a.first())
            });
            if let Some(first) = first {
                let title = text(first, "name").unwrap_or_default();
                let desc = text(first, "description").unwrap_or_default();
                let logo = text(first, "logoFile").unwrap_or_default();
                return Ok(Meta { title, description: clean(&desc), icon_path: safe_icon(Some(logo)) });
            }
        }
    }
    Err(())
}

pub fn read(kind: i32, path: &Path, name: &str) -> Result<Meta, ()> {
    // World: level.dat adalah GZIP/NBT. Biarkan implementasi Java yang menangani.
    if kind == 2 {
        return Err(());
    }
    let mut meta = if path.is_dir() {
        folder_meta(path)?
    } else if kind == 0 {
        mod_meta(path)?
    } else {
        let icon = zip_text(path, "pack.mcmeta").and_then(|raw| json_bytes(raw.as_bytes()));
        let desc = icon
            .as_ref()
            .and_then(|j| j.get("pack"))
            .and_then(|p| text(p, "description"))
            .unwrap_or_default();
        Meta { title: String::new(), description: clean(&desc), icon_path: "pack.png".to_string() }
    };
    if meta.title.is_empty() {
        meta.title = base_name(name);
    }
    if meta.description.is_empty() {
        meta.description = name.to_string();
    }
    Ok(meta)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cleans_legacy_codes_and_spaces() {
        assert_eq!(clean("§aHello   §1world\n"), "Hello world");
    }

    #[test]
    fn toml_multiline_and_plain() {
        assert_eq!(toml_value("displayName = \"Foo\"\ndescription = '''Bar'''", "displayName").as_deref(), Some("Foo"));
        assert_eq!(toml_value("displayName = \"Foo\"\ndescription = '''Bar'''", "description").as_deref(), Some("Bar"));
    }

    #[test]
    fn fabric_icon_object() {
        let v: Value = serde_json::from_str(r#"{"name":"A","description":"B","icon":{"128":"icon.png"}}"#).unwrap();
        assert_eq!(icon_of(&v).as_deref(), Some("icon.png"));
    }
}
