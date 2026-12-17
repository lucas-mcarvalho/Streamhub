//! Atualização do próprio programa pelas releases do GitHub: baixa o arquivo novo ao lado do atual, confere o SHA-256
//! e, ao instalar, troca um pelo outro e abre o programa de novo.
use std::path::PathBuf;
use std::sync::{LazyLock, Mutex};
use std::time::Duration;

use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use tokio::io::AsyncWriteExt;

use crate::net;

#[derive(Default, Clone)]
struct State {
    state: &'static str,
    done: u64,
    total: u64,
    error: String,
}

static STATE: LazyLock<Mutex<State>> = LazyLock::new(|| Mutex::new(State { state: "idle", ..Default::default() }));

fn set(f: impl FnOnce(&mut State)) {
    f(&mut STATE.lock().expect("estado"));
}

fn exe() -> Result<PathBuf, String> {
    std::env::current_exe().map_err(|e| e.to_string())
}

fn new_path() -> Result<PathBuf, String> {
    let mut p = exe()?.into_os_string();
    p.push(".new");
    Ok(PathBuf::from(p))
}

fn old_path() -> Result<PathBuf, String> {
    let mut p = exe()?.into_os_string();
    p.push(".old");
    Ok(PathBuf::from(p))
}

/// Na abertura: apaga o programa antigo que ficou da última atualização (no Windows ele não some sozinho).
pub fn cleanup() {
    if let Ok(p) = old_path() {
        let _ = std::fs::remove_file(p);
    }
}

pub async fn download(args: &Value) -> Result<Value, String> {
    if STATE.lock().expect("estado").state == "downloading" {
        return Ok(json!({}));
    }
    let url = args["url"].as_str().filter(|u| u.starts_with("https://")).ok_or("Endereço da atualização inválido")?.to_string();
    let sha = args["sha256"].as_str().unwrap_or("").to_lowercase();
    let size = args["size"].as_u64().unwrap_or(0);
    let target = new_path()?;
    set(|s| *s = State { state: "downloading", total: size, ..Default::default() });
    tokio::spawn(async move {
        let result: Result<(), String> = async {
            let mut r = net::CLIENT.get(&url).timeout(Duration::from_secs(1800)).send().await.and_then(|r| r.error_for_status()).map_err(|_| "Não deu para baixar a atualização")?;
            let total = r.content_length().unwrap_or(size);
            set(|s| s.total = total);
            let mut file = tokio::fs::File::create(&target).await.map_err(|_| "Sem permissão para gravar ao lado do programa (pasta protegida)".to_string())?;
            let mut hash = Sha256::new();
            let mut done = 0u64;
            while let Some(chunk) = r.chunk().await.map_err(|_| "A conexão caiu durante o download")? {
                hash.update(&chunk);
                file.write_all(&chunk).await.map_err(|e| e.to_string())?;
                done += chunk.len() as u64;
                set(|s| s.done = done);
            }
            file.flush().await.map_err(|e| e.to_string())?;
            drop(file);
            if !sha.is_empty() && format!("{:x}", hash.finalize()) != sha {
                return Err("O arquivo baixado não confere com o da release (SHA-256)".into());
            }
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = std::fs::set_permissions(&target, std::fs::Permissions::from_mode(0o755));
            }
            Ok(())
        }
        .await;
        match result {
            Ok(()) => set(|s| s.state = "ready"),
            Err(e) => {
                let _ = std::fs::remove_file(&target);
                set(|s| {
                    s.state = "error";
                    s.error = e
                });
            }
        }
    });
    Ok(json!({}))
}

pub fn status() -> Value {
    let s = STATE.lock().expect("estado").clone();
    json!({ "state": s.state, "done": s.done, "total": s.total, "error": s.error })
}

/// Troca o programa pelo baixado e abre o novo. (Linux troca o arquivo por cima; Windows põe o em uso de lado primeiro.)
pub fn install(app: &tauri::AppHandle) -> Result<Value, String> {
    let (cur, new, old) = (exe()?, new_path()?, old_path()?);
    if !new.exists() {
        return Err("A atualização ainda não foi baixada".into());
    }
    let _ = std::fs::remove_file(&old);
    std::fs::rename(&cur, &old).map_err(|e| format!("Não deu para trocar o programa: {e}"))?;
    if let Err(e) = std::fs::rename(&new, &cur) {
        let _ = std::fs::rename(&old, &cur); // desfaz: o programa antigo volta ao lugar
        return Err(format!("Não deu para instalar a atualização: {e}"));
    }
    std::process::Command::new(&cur).spawn().map_err(|e| format!("Atualizado, mas não abriu de novo: {e}"))?;
    app.exit(0);
    Ok(json!({ "ok": true }))
}
