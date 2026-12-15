//! Nama library Maven: parsing dan path relatif. Dipanggil dari catalog op 5.

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct MavenName {
    pub provider: String,
    pub module: String,
    pub version: Option<String>,
    pub extra: Option<String>,
}

pub fn parse(name: &str) -> Option<MavenName> {
    let mut parts: Vec<&str> = name.split(':').collect();
    if parts.len() < 3 || parts.len() > 4 || parts.iter().any(|p| p.is_empty()) {
        return None;
    }
    let version = parts[2];
    let version = if version == "*" { None } else { Some(version.to_string()) };
    Some(MavenName {
        provider: parts[0].to_string(),
        module: parts[1].to_string(),
        version,
        extra: parts.get(3).map(|s| (*s).to_string()),
    })
}

pub fn to_path(name: &MavenName, suffix: Option<&str>, extension: &str) -> Option<String> {
    let version = name.version.as_deref()?;
    let mut out = String::new();
    out.push_str(&name.provider.replace('.', "/"));
    out.push('/');
    out.push_str(&name.module);
    out.push('/');
    out.push_str(version);
    out.push('/');
    out.push_str(&name.module);
    out.push('-');
    out.push_str(version);
    if let Some(extra) = &name.extra {
        out.push('-');
        out.push_str(&extra.replace(':', "-"));
    }
    if let Some(suffix) = suffix {
        out.push('-');
        out.push_str(suffix);
    }
    out.push_str(extension);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_and_path() {
        let m = parse("org.lwjgl:lwjgl:3.3.1").unwrap();
        assert_eq!(m.provider, "org.lwjgl");
        assert_eq!(to_path(&m, None, ".jar").unwrap(), "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar");
        let n = parse("org.lwjgl:lwjgl:*:natives-linux").unwrap();
        assert_eq!(n.version, None);
        assert_eq!(n.extra.as_deref(), Some("natives-linux"));
    }

    #[test]
    fn rejects_short_names() {
        assert!(parse("a:b").is_none());
        assert!(parse("a:b:c:d:e").is_none());
    }
}
