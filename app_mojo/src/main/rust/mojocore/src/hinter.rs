//! Port elf_hinter.c: memuat dulu dependensi (DT_NEEDED) sebuah library supaya linker Android menemukannya.
use crate::sys;
use std::ffi::{CStr, CString};
use std::os::raw::c_void;

pub struct Hinter {
    popstack: Vec<*mut c_void>,
}

fn rd16(b: &[u8], o: usize) -> Option<u64> {
    Some(u16::from_le_bytes(b.get(o..o + 2)?.try_into().ok()?) as u64)
}
fn rd32(b: &[u8], o: usize) -> Option<u64> {
    Some(u32::from_le_bytes(b.get(o..o + 4)?.try_into().ok()?) as u64)
}
fn rd64(b: &[u8], o: usize) -> Option<u64> {
    Some(u64::from_le_bytes(b.get(o..o + 8)?.try_into().ok()?))
}

/// Daftar nama DT_NEEDED dari file ELF (32/64-bit little-endian). None kalau file bukan ELF dinamis valid.
fn needed_libs(data: &[u8]) -> Option<Vec<String>> {
    if data.get(..4)? != b"\x7fELF" {
        return None;
    }
    let is64 = *data.get(4)? == 2;
    let (shoff, shentsize, shnum) = if is64 {
        (rd64(data, 0x28)? as usize, rd16(data, 0x3A)? as usize, rd16(data, 0x3C)? as usize)
    } else {
        (rd32(data, 0x20)? as usize, rd16(data, 0x2E)? as usize, rd16(data, 0x30)? as usize)
    };
    // sh_type@4, offset/size/link/entsize bergantung kelas
    let sh = |i: usize| -> Option<(u64, usize, usize, usize, usize)> {
        let b = shoff.checked_add(i.checked_mul(shentsize)?)?;
        let ty = rd32(data, b + 4)?;
        if is64 {
            Some((ty, rd64(data, b + 24)? as usize, rd64(data, b + 32)? as usize, rd32(data, b + 40)? as usize, rd64(data, b + 56)? as usize))
        } else {
            Some((ty, rd32(data, b + 16)? as usize, rd32(data, b + 20)? as usize, rd32(data, b + 24)? as usize, rd32(data, b + 36)? as usize))
        }
    };
    let mut found = false;
    let mut out = Vec::new();
    for i in 0..shnum {
        let (ty, off, size, link, entsize) = sh(i)?;
        if ty != 6 {
            continue; // SHT_DYNAMIC
        }
        found = true;
        let (_, stroff, _, _, _) = sh(link)?;
        if entsize == 0 {
            return None;
        }
        for k in 0..size / entsize {
            let e = off + k * entsize;
            let (tag, val) = if is64 { (rd64(data, e)?, rd64(data, e + 8)?) } else { (rd32(data, e)?, rd32(data, e + 4)?) };
            if tag != 1 {
                continue; // DT_NEEDED
            }
            let start = stroff.checked_add(val as usize)?;
            let end = start + data.get(start..)?.iter().position(|&c| c == 0)?;
            out.push(String::from_utf8_lossy(&data[start..end]).into_owned());
        }
    }
    if found { Some(out) } else { None }
}

fn lookup_lib(lib_name: &str) -> Option<String> {
    if lib_name.starts_with('/') {
        return Some(lib_name.to_string());
    }
    let ld = unsafe {
        let p = sys::getenv(cs!("LD_LIBRARY_PATH"));
        if p.is_null() {
            return None;
        }
        CStr::from_ptr(p).to_string_lossy().into_owned()
    };
    for dir in ld.split(':') {
        if dir.is_empty() {
            continue;
        }
        let full = format!("{}/{}", dir, lib_name);
        if std::path::Path::new(&full).exists() {
            return Some(full);
        }
    }
    None
}

impl Hinter {
    pub fn new() -> Hinter {
        Hinter { popstack: Vec::new() }
    }

    pub fn process(&mut self, lib: &str) {
        self.popstack.clear();
        self.inner(lib);
    }

    fn inner(&mut self, lib_name: &str) -> bool {
        let Ok(cname) = CString::new(lib_name) else { return false };
        unsafe {
            let noload = sys::dlopen(cname.as_ptr(), sys::mojo_rtld_noload());
            if !noload.is_null() {
                sys::dlclose(noload);
                return true;
            }
        }
        let Some(path) = lookup_lib(lib_name) else {
            crate::log::w("elf_hinter", &format!("Hinter lookup failed: {}", lib_name));
            return false;
        };
        let deps = std::fs::read(&path).ok().and_then(|d| needed_libs(&d));
        let Some(deps) = deps else {
            crate::log::w("elf_hinter", &format!("Hinter dep scan failed: {}", path));
            return false;
        };
        for d in deps {
            if !self.inner(&d) {
                crate::log::w("elf_hinter", &format!("Hinter dep scan failed: {}", path));
                return false;
            }
        }
        let Ok(cpath) = CString::new(path) else { return false };
        let h = unsafe { sys::dlopen(cpath.as_ptr(), sys::mojo_rtld_global()) };
        if h.is_null() {
            crate::log::w("elf_hinter", &format!("Hinter load failed: {}", sys::dl_error_string()));
            return false;
        }
        self.popstack.push(h);
        true
    }

    pub fn free(&mut self) {
        for h in self.popstack.drain(..) {
            unsafe {
                sys::dlclose(h);
            }
        }
    }
}
