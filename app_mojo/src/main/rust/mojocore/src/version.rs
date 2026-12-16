//! Wire format NUL untuk JVersionList.Version. Semua angka dikirim sebagai desimal,
//! bool sebagai "0"/"1", string kosong berarti null/default. Diakhiri "END".
use serde_json::Value;

fn put(out: &mut Vec<u8>, value: &str) {
    out.extend_from_slice(value.as_bytes());
    out.push(0);
}

fn text(value: Option<&Value>) -> &str {
    value.and_then(Value::as_str).unwrap_or("")
}

fn number(value: Option<&Value>) -> String {
    match value {
        Some(Value::String(s)) => s.clone(),
        Some(Value::Number(n)) => n.to_string(),
        _ => String::new(),
    }
}

fn boolean(value: Option<&Value>) -> &'static str {
    if value.and_then(Value::as_bool).unwrap_or(false) { "1" } else { "0" }
}

fn put_rules(out: &mut Vec<u8>, rules: Option<&Vec<Value>>) {
    let empty = Vec::new();
    let rules = rules.unwrap_or(&empty);
    put(out, &rules.len().to_string());
    for rule in rules {
        put(out, text(rule.get("action")));
        let os = rule.get("os");
        put(out, text(os.and_then(|o| o.get("name"))));
        put(out, text(os.and_then(|o| o.get("version"))));
        put(out, text(os.and_then(|o| o.get("arch"))));
    }
}

fn put_strings(out: &mut Vec<u8>, values: Option<&Vec<Value>>) {
    let empty = Vec::new();
    let values = values.unwrap_or(&empty);
    put(out, &values.len().to_string());
    for value in values {
        put(out, text(Some(value)));
    }
}

fn put_args(out: &mut Vec<u8>, args: Option<&Vec<Value>>) {
    let empty = Vec::new();
    let args = args.unwrap_or(&empty);
    put(out, &args.len().to_string());
    for arg in args {
        if let Some(s) = arg.as_str() {
            put(out, "S");
            put(out, s);
        } else {
            put(out, "O");
            put_rules(out, arg.get("rules").and_then(Value::as_array));
            put(out, text(arg.get("value")));
            put_strings(out, arg.get("values").and_then(Value::as_array));
        }
    }
}

fn put_artifact(out: &mut Vec<u8>, artifact: Option<&Value>) {
    put(out, text(artifact.and_then(|a| a.get("sha1"))));
    put(out, &number(artifact.and_then(|a| a.get("size"))));
    put(out, text(artifact.and_then(|a| a.get("url"))));
    put(out, text(artifact.and_then(|a| a.get("path"))));
}

fn put_downloads(out: &mut Vec<u8>, map: Option<&serde_json::Map<String, Value>>) {
    let empty = serde_json::Map::new();
    let map = map.unwrap_or(&empty);
    put(out, &map.len().to_string());
    for (key, info) in map {
        put(out, key);
        put(out, text(info.get("sha1")));
        put(out, &number(info.get("size")));
        put(out, text(info.get("url")));
    }
}

/// Versi lengkap. Urutan field harus sama persis dengan RustCore.VersionCursor.
pub fn object(json: &str) -> Option<Vec<u8>> {
    let v: Value = serde_json::from_str(json).ok()?;
    let mut out = Vec::new();

    put(&mut out, text(v.get("id")));
    put(&mut out, text(v.get("type")));
    put(&mut out, text(v.get("time")));
    put(&mut out, text(v.get("releaseTime")));
    put(&mut out, text(v.get("sha1")));
    put(&mut out, text(v.get("url")));
    put(&mut out, &number(v.get("size")));
    put(&mut out, text(v.get("assets")));
    put(&mut out, text(v.get("inheritsFrom")));
    put(&mut out, text(v.get("mainClass")));
    put(&mut out, text(v.get("minecraftArguments")));
    put(&mut out, &number(v.get("minimumLauncherVersion")));
    put(&mut out, boolean(v.get("disableRendererChecks")));

    let java = v.get("javaVersion");
    put(&mut out, text(java.and_then(|j| j.get("component"))));
    put(&mut out, &number(java.and_then(|j| j.get("majorVersion"))));
    put(&mut out, &number(java.and_then(|j| j.get("version"))));

    let asset = v.get("assetIndex");
    put(&mut out, text(asset.and_then(|a| a.get("id"))));
    put(&mut out, text(asset.and_then(|a| a.get("sha1"))));
    put(&mut out, text(asset.and_then(|a| a.get("url"))));
    put(&mut out, &number(asset.and_then(|a| a.get("size"))));
    put(&mut out, &number(asset.and_then(|a| a.get("totalSize"))));

    put_downloads(&mut out, v.get("downloads").and_then(Value::as_object));

    let logging = v.get("logging").and_then(|l| l.get("client"));
    let file = logging.and_then(|c| c.get("file"));
    put(&mut out, text(logging.and_then(|c| c.get("argument"))));
    put(&mut out, text(logging.and_then(|c| c.get("type"))));
    put(&mut out, text(file.and_then(|f| f.get("id"))));
    put(&mut out, text(file.and_then(|f| f.get("sha1"))));
    put(&mut out, text(file.and_then(|f| f.get("url"))));
    put(&mut out, &number(file.and_then(|f| f.get("size"))));

    let args = v.get("arguments");
    put_args(&mut out, args.and_then(|a| a.get("game")).and_then(Value::as_array));
    put_args(&mut out, args.and_then(|a| a.get("jvm")).and_then(Value::as_array));

    let empty_libraries: Vec<Value> = Vec::new();
    let libraries = v.get("libraries").and_then(Value::as_array).unwrap_or(&empty_libraries);
    put(&mut out, &libraries.len().to_string());
    for lib in libraries {
        put(&mut out, text(lib.get("name")));
        // URL repositori library harus ikut di wire format. Library tanpa blok
        // downloads.artifact (mis. net.fabricmc:fabric-loader) diunduh Java dari
        // URL ini; kalau hilang, Java fallback ke libraries.minecraft.net dan
        // jar Fabric tidak pernah terunduh -> KnotClientNotFound.
        put(&mut out, text(lib.get("url")));
        // sha1/size di level library (profil Fabric/Quilt) dipakai Java untuk
        // memverifikasi jar "raw" yang tidak punya downloads.artifact.
        put(&mut out, text(lib.get("sha1")));
        put(&mut out, &number(lib.get("size")));
        let downloads = lib.get("downloads");
        put_artifact(&mut out, downloads.and_then(|d| d.get("artifact")));
        put_rules(&mut out, lib.get("rules").and_then(Value::as_array));

        let natives = lib.get("natives").and_then(Value::as_object);
        put(&mut out, &natives.map(|n| n.len()).unwrap_or(0).to_string());
        if let Some(natives) = natives {
            for (key, value) in natives {
                put(&mut out, key);
                put(&mut out, text(Some(value)));
            }
        }

        let classifiers = downloads.and_then(|d| d.get("classifiers")).and_then(Value::as_object);
        put(&mut out, &classifiers.map(|c| c.len()).unwrap_or(0).to_string());
        if let Some(classifiers) = classifiers {
            for (key, artifact) in classifiers {
                put(&mut out, key);
                put_artifact(&mut out, Some(artifact));
            }
        }

        let exclude = lib.get("extract").and_then(|e| e.get("exclude")).and_then(Value::as_array);
        put_strings(&mut out, exclude);
    }

    let environment = v.get("environment").and_then(Value::as_object);
    put(&mut out, &environment.map(|e| e.len()).unwrap_or(0).to_string());
    if let Some(environment) = environment {
        for (key, value) in environment {
            put(&mut out, key);
            put(&mut out, text(Some(value)));
        }
    }

    put(&mut out, "END");
    Some(out)
}

pub fn file_properties(json: &str) -> Option<Vec<u8>> {
    let v: Value = serde_json::from_str(json).ok()?;
    let mut out = Vec::new();
    put(&mut out, text(v.get("id")));
    put(&mut out, text(v.get("sha1")));
    put(&mut out, text(v.get("url")));
    put(&mut out, &number(v.get("size")));
    put(&mut out, "END");
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn object_layout() {
        let json = r#"{"id":"1.21","size":123,"disableRendererChecks":true,
            "downloads":{"client":{"sha1":"abc","size":9,"url":"u"}},
            "arguments":{"game":["--x",{"rules":[{"action":"allow","os":{"name":"linux"}}],"value":"v","values":["a"]}]},
            "libraries":[{"name":"a:b:c","downloads":{"artifact":{"sha1":"s","size":1,"url":"u"}},"extract":{"exclude":["META-INF/"]}}],
            "environment":{"K":"V"}}"#;
        let out = object(json).unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&out).unwrap().split('\0').collect();
        assert_eq!(fields[0], "1.21");
        assert_eq!(fields[6], "123");
        assert_eq!(fields[12], "1");
        assert_eq!(fields.last().copied(), Some(""));
        assert!(fields.windows(2).any(|w| w[0] == "END"));
    }

    #[test]
    fn library_repository_url_is_preserved() {
        // Library Fabric memiliki "url" di level library (tanpa downloads.artifact).
        // Field ini wajib sampai ke Java agar jar diunduh dari maven.fabricmc.net.
        let json = r#"{"id":"fabric-loader-0.20.1-26.3","libraries":[
            {"name":"net.fabricmc:fabric-loader:0.20.1","url":"https://maven.fabricmc.net/",
             "sha1":"abc123","size":987}]}"#;
        let out = object(json).unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&out).unwrap().split('\0').collect();
        assert!(fields.iter().any(|f| *f == "net.fabricmc:fabric-loader:0.20.1"));
        assert!(fields.iter().any(|f| *f == "https://maven.fabricmc.net/"));
        assert!(fields.iter().any(|f| *f == "abc123"));
        assert!(fields.iter().any(|f| *f == "987"));
    }
}
