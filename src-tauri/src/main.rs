#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::io::Write;
use tauri::{AppHandle, Emitter};

fn plain(v: &str) -> String { v.trim_start_matches('v').to_string() }

async fn get(url: &str) -> Result<reqwest::Response, String> {
    reqwest::Client::new().get(url).header("User-Agent", "motion-hub")
        .send().await.and_then(|r| r.error_for_status()).map_err(|e| e.to_string())
}

async fn release(repo: &str, path: &str) -> Result<Value, String> {
    let ok = |c: char| c.is_ascii_alphanumeric() || "-_./".contains(c);
    if repo.split('/').count() != 2 || !repo.chars().all(ok) || repo.contains("..") {
        return Err("Enter the repository as owner/name".into());
    }
    get(&format!("https://api.github.com/repos/{repo}/releases/{path}")).await?
        .json().await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn catalog() -> Result<Value, String> {
    let own = option_env!("GITHUB_REPOSITORY").ok_or("Build this app with GitHub Actions")?;
    let mut list: Value = get(&format!("https://raw.githubusercontent.com/{own}/main/catalog.json")).await?
        .json().await.map_err(|e| e.to_string())?;
    for item in list.as_array_mut().ok_or("catalog.json must be a list")? {
        if item["repo"] == "self" { item["repo"] = json!(own); }
    }
    Ok(list)
}

#[tauri::command]
async fn latest_version(repo: String) -> Result<String, String> {
    let r = release(&repo, "latest").await?;
    r["tag_name"].as_str().map(plain).ok_or("Release has no tag".into())
}

#[tauri::command]
fn installed_version(app: String) -> Option<String> {
    #[cfg(windows)]
    {
        use winreg::{enums::*, RegKey};
        const U: &str = r"Software\Microsoft\Windows\CurrentVersion\Uninstall";
        const W: &str = r"Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall";
        for (hive, path) in [(HKEY_CURRENT_USER, U), (HKEY_LOCAL_MACHINE, U), (HKEY_LOCAL_MACHINE, W)] {
            let Ok(root) = RegKey::predef(hive).open_subkey(path) else { continue };
            for name in root.enum_keys().flatten() {
                let Ok(key) = root.open_subkey(name) else { continue };
                if key.get_value::<String, _>("DisplayName").map_or(false, |n| n == app) {
                    return key.get_value::<String, _>("DisplayVersion").ok().map(|v| plain(&v));
                }
            }
        }
    }
    let _ = app;
    None
}

#[tauri::command]
async fn update(handle: AppHandle, product_id: String, repo: String, suffix: String,
                app: String, version: String) -> Result<(), String> {
    let send = |mut e: Value| { e["productId"] = json!(product_id); let _ = handle.emit("update-event", e); };
    let mut rel = release(&repo, &format!("tags/v{version}")).await;
    if rel.is_err() { rel = release(&repo, &format!("tags/{version}")).await; }
    let rel = rel?;
    let suffix = suffix.to_lowercase();
    if suffix.is_empty() { return Err("Enter the installer file ending".into()); }
    let asset = rel["assets"].as_array().and_then(|a| a.iter().find(|x| {
        let n = x["name"].as_str().unwrap_or("").to_lowercase();
        n.ends_with(&suffix) && (n.ends_with(".exe") || n.ends_with(".msi"))
    })).ok_or("Invalid package: no matching .exe or .msi")?;
    let want = asset["digest"].as_str().and_then(|d| d.strip_prefix("sha256:"))
        .ok_or("Verification failed: GitHub lists no SHA-256 for this file")?;
    let url = asset["browser_download_url"].as_str().ok_or("No download link")?;

    let ext = if asset["name"].as_str().unwrap_or("").to_lowercase().ends_with(".msi") { "msi" } else { "exe" };
    let file = std::env::temp_dir().join(format!("motion-hub-{}.{ext}", &want[..16.min(want.len())]));
    let mut res = get(url).await?;
    let total = res.content_length().or(asset["size"].as_u64()).unwrap_or(0).max(1);
    let mut out = std::fs::File::create(&file).map_err(|e| e.to_string())?;
    let (mut hash, mut done, mut last) = (Sha256::new(), 0u64, u64::MAX);
    while let Some(chunk) = res.chunk().await.map_err(|e| e.to_string())? {
        out.write_all(&chunk).map_err(|e| e.to_string())?;
        hash.update(&chunk);
        done += chunk.len() as u64;
        let pct = done * 100 / total;
        if pct != last { last = pct; send(json!({"type": "progress", "percent": pct})); }
    }
    drop(out);
    send(json!({"type": "downloaded"}));
    if !format!("{:x}", hash.finalize()).eq_ignore_ascii_case(want) {
        let _ = std::fs::remove_file(&file);
        return Err("Checksum does not match; file was not installed".into());
    }
    send(json!({"type": "verified"}));
    send(json!({"type": "installStarted"}));
    let status = tauri::async_runtime::spawn_blocking(move || {
        std::process::Command::new("powershell")
            .args(["-NoProfile", "-Command",
                "$ErrorActionPreference='Stop'; $p = Start-Process -FilePath $env:MH_FILE -Wait -PassThru; exit $p.ExitCode"])
            .env("MH_FILE", file).status()
    }).await.map_err(|e| e.to_string())?.map_err(|e| e.to_string())?;
    if !status.success() { return Err(format!("Installer failed or was cancelled ({status})")); }
    send(json!({"type": "installerExited"}));
    let found = installed_version(app).ok_or("Cannot confirm: app not found in Windows installed apps")?;
    send(json!({"type": "versionRead", "version": found}));
    Ok(())
}

fn main() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![catalog, latest_version, installed_version, update])
        .run(tauri::generate_context!())
        .expect("failed to start MOTION HUB");
}
