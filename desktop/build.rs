//! Embeds the Windows version resource into the desktop executable: the publisher
//! (Mecheri Abdellatif), the product name and the copyright shown in the exe's
//! Properties dialog. No extra crate is added - `rc.exe` ships with the Windows SDK
//! on the MSVC toolchain, and the resource only exists on a Windows target.
use std::path::PathBuf;
use std::process::Command;

fn main() {
    println!("cargo:rerun-if-changed=windows/version.rc.in");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
        return;
    }
    let out = PathBuf::from(std::env::var("OUT_DIR").expect("OUT_DIR"));
    let template = std::fs::read_to_string("windows/version.rc.in").expect("windows/version.rc.in");
    let version = std::env::var("CARGO_PKG_VERSION").unwrap_or_else(|_| "0.0.0".into());
    let parts: Vec<u32> = version.split('.').map(|p| p.parse().unwrap_or(0)).collect();
    let major = parts.first().copied().unwrap_or(0);
    let minor = parts.get(1).copied().unwrap_or(0);
    let patch = parts.get(2).copied().unwrap_or(0);
    let rc_text = template
        .replace("@VERSION@", &version)
        .replace("@MAJOR@", &major.to_string())
        .replace("@MINOR@", &minor.to_string())
        .replace("@PATCH@", &patch.to_string());
    let rc = out.join("version.rc");
    std::fs::write(&rc, rc_text).expect("write version.rc");
    let res = out.join("version.res");
    // The MSVC resource compiler is on PATH on a Windows developer/CI shell.
    match Command::new("rc")
        .arg("/nologo")
        .arg("/fo")
        .arg(&res)
        .arg(&rc)
        .status()
    {
        Ok(status) if status.success() => println!("cargo:rustc-link-arg-bins={}", res.display()),
        Ok(status) => {
            println!("cargo:warning=rc.exe failed ({status}); the exe keeps no version resource")
        }
        Err(e) => {
            println!("cargo:warning=could not run rc.exe ({e}); the exe keeps no version resource")
        }
    }
}
