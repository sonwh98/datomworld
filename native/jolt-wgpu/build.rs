fn main() {
    println!("cargo:rerun-if-changed=exports.darwin");
    println!("cargo:rerun-if-changed=exports-legacy.darwin");
    let exports = if std::env::var_os("CARGO_FEATURE_LEGACY_ABI").is_some() {
        "exports-legacy.darwin"
    } else {
        "exports.darwin"
    };
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("macos")
        && std::env::var_os("CARGO_FEATURE_TEST_READBACK").is_none()
    {
        let manifest = std::env::var("CARGO_MANIFEST_DIR").unwrap();
        println!(
            "cargo:rustc-link-arg-cdylib=-Wl,-exported_symbols_list,{manifest}/{exports}"
        );
    }
}
