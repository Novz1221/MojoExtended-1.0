//! Evaluasi aturan `rules` pada version JSON (MoJsonRule di Java).
//! Logika murni, tanpa Android, supaya bisa di-unit-test.

#[derive(Clone, Debug)]
pub struct Os {
    pub name: Option<String>,
    pub version: Option<String>,
    pub arch: Option<String>,
}

#[derive(Clone, Debug)]
pub struct Rule {
    pub action: Option<String>,
    pub os: Option<Os>,
}

impl Os {
    /// name=1, version=2, arch=3 (sama dengan OSDescriptor Java).
    pub fn precedence(&self) -> u8 {
        let mut p = 0;
        if self.name.is_some() { p += 1; }
        if self.version.is_some() { p += 2; }
        if self.arch.is_some() { p += 3; }
        p
    }

    /// Version matching memang tidak diimplementasikan di Java; field version
    /// yang terisi membuat rule tidak pernah cocok. Pertahankan perilaku itu.
    pub fn matches(&self, device_arch: &str) -> bool {
        let name_ok = self.name.as_deref().map_or(true, |v| v == "linux");
        let arch_ok = self.arch.as_deref().map_or(true, |v| v == device_arch);
        name_ok && arch_ok && self.version.is_none()
    }
}

impl Rule {
    pub fn precedence(&self) -> u8 {
        match &self.os {
            None => 1,
            Some(os) => 1 + os.precedence(),
        }
    }

    pub fn matches(&self, device_arch: &str) -> bool {
        match &self.os {
            None => true,
            Some(os) => os.matches(device_arch),
        }
    }
}

/// Kembalikan "allow" / "disallow". Array kosong = allow (perbaikan bug lama
/// yang menganggap array kosong sebagai "disallow" dan menghilangkan library).
pub fn rule_set_check(rules: &[Rule], device_arch: &str) -> String {
    if rules.is_empty() { return "allow".to_string(); }
    let mut precedence = 0;
    let mut action = "disallow".to_string();
    for rule in rules {
        let level = rule.precedence();
        if level <= precedence { continue; }
        if rule.matches(device_arch) {
            action = rule.action.as_deref().unwrap_or("disallow").to_string();
        }
        precedence = level;
    }
    action
}

/// Input op 14: `arch\0count\0` lalu 4 field per rule: action, name, version, arch.
/// String kosong = null.
pub fn from_input(input: &str) -> Option<(&str, Vec<Rule>)> {
    let mut fields = input.split('\0');
    let device_arch = fields.next()?;
    let count: usize = fields.next()?.parse().ok()?;
    let mut rules = Vec::with_capacity(count);
    for _ in 0..count {
        let action = fields.next()?;
        let name = fields.next()?;
        let version = fields.next()?;
        let arch = fields.next()?;
        let os = if name.is_empty() && version.is_empty() && arch.is_empty() {
            None
        } else {
            Some(Os {
                name: if name.is_empty() { None } else { Some(name.to_string()) },
                version: if version.is_empty() { None } else { Some(version.to_string()) },
                arch: if arch.is_empty() { None } else { Some(arch.to_string()) },
            })
        };
        rules.push(Rule {
            action: if action.is_empty() { None } else { Some(action.to_string()) },
            os,
        });
    }
    Some((device_arch, rules))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rule(action: &str, name: &str, version: &str, arch: &str) -> Rule {
        let os = if name.is_empty() && version.is_empty() && arch.is_empty() {
            None
        } else {
            Some(Os {
                name: if name.is_empty() { None } else { Some(name.into()) },
                version: if version.is_empty() { None } else { Some(version.into()) },
                arch: if arch.is_empty() { None } else { Some(arch.into()) },
            })
        };
        Rule { action: Some(action.into()), os }
    }

    #[test]
    fn empty_rules_allow() {
        assert_eq!(rule_set_check(&[], "arm64"), "allow");
    }

    #[test]
    fn plain_allow_rule() {
        let rules = vec![rule("allow", "", "", "")];
        assert_eq!(rule_set_check(&rules, "arm64"), "allow");
    }

    #[test]
    fn linux_arm64_only_matches_arm64() {
        let rules = vec![rule("allow", "linux", "", "arm64")];
        assert_eq!(rule_set_check(&rules, "arm64"), "allow");
        assert_eq!(rule_set_check(&rules, "x86_64"), "disallow");
    }

    #[test]
    fn os_version_never_matches() {
        let rules = vec![rule("allow", "linux", "1", "")];
        assert_eq!(rule_set_check(&rules, "arm64"), "disallow");
    }

    #[test]
    fn higher_precedence_wins_lower_is_skipped() {
        let rules = vec![
            rule("allow", "linux", "", ""),         // level 2
            rule("disallow", "linux", "", "arm64"),  // level 5
            rule("allow", "", "", ""),              // level 1 -> dilewati
        ];
        assert_eq!(rule_set_check(&rules, "arm64"), "disallow");
    }

    #[test]
    fn parse_roundtrip() {
        let input = "arm64\02\0allow\0linux\0\0\0disallow\0\0\0arm64\0";
        let (arch, rules) = from_input(input).unwrap();
        assert_eq!(arch, "arm64");
        assert_eq!(rules.len(), 2);
        assert_eq!(rule_set_check(&rules, arch), "disallow");
    }
}
