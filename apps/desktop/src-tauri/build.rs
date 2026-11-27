fn main() {
    // Compile SAG2's static SQLite FTS5 BM25 ranking extension (sag_stats / sag_bm25)
    // adapted from Zleap-AI/SAG-Wiki (MIT License).
    cc::Build::new()
        .file("native/sag_rank.c")
        .include("native")
        .define("SQLITE_CORE", None)
        .define("SAG_STATIC", None)
        .opt_level(3)
        .compile("sag_rank");
    println!("cargo:rerun-if-changed=native/sag_rank.c");
    println!("cargo:rerun-if-changed=native/sqlite3.h");
    println!("cargo:rerun-if-changed=native/sqlite3ext.h");

    let windows = tauri_build::WindowsAttributes::new()
        .app_manifest(include_str!("windows-app-manifest.xml"));
    let attrs = tauri_build::Attributes::new().windows_attributes(windows);
    tauri_build::try_build(attrs).expect("failed to run tauri build script");
}
