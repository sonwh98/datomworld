fn main() {
    println!("cargo:rerun-if-changed=exports.darwin");
    let exports = "exports.darwin";
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("macos")
        && std::env::var_os("CARGO_FEATURE_TEST_READBACK").is_none()
    {
        let manifest = std::env::var("CARGO_MANIFEST_DIR").unwrap();
        println!("cargo:rustc-link-arg-cdylib=-Wl,-exported_symbols_list,{manifest}/{exports}");
    }
}
