//! Player: o mpv, controlado pelo socket JSON dele. Ao fechar, avisa o app web (posição, fim do episódio, "próximo").
use std::io::Read;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::Duration;

use serde_json::{json, Value};
use tauri::{Manager, WebviewWindow};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::net::unix::OwnedWriteHalf;
use tokio::net::UnixStream;

use crate::net;

static PID: AtomicU32 = AtomicU32::new(0);

pub fn kill() {
    let pid = PID.swap(0, Ordering::SeqCst);
    if pid != 0 {
        // só o mpv que este app abriu
        let _ = std::process::Command::new("kill").arg(pid.to_string()).status();
    }
}

fn is_pt(lang: &str) -> bool {
    let l = lang.to_lowercase();
    l.starts_with("pt") || l == "por" || l == "pob" || l.contains("portug")
}

pub async fn play(window: WebviewWindow, p: Value) -> Result<(), String> {
    kill();
    let url = p["url"].as_str().filter(|u| u.starts_with("http")).ok_or("Fonte sem endereço de vídeo")?.to_string();
    let dir = window.app_handle().path().app_cache_dir().map_err(|e| e.to_string())?.join("player");
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let socket = dir.join("mpv.sock");
    let keys = dir.join("input.conf");
    let has_next = p["hasNext"].as_bool().unwrap_or(false);
    std::fs::write(&keys, format!("ESC quit\n{}", if has_next { "n script-message filmes-next\nN script-message filmes-next\n" } else { "" }))
        .map_err(|e| e.to_string())?;

    let title = [p["title"].as_str(), p["subtitle"].as_str()].into_iter().flatten().filter(|s| !s.is_empty()).collect::<Vec<_>>().join(" · ");
    let dub = p["dubFirst"].as_bool().unwrap_or(false);
    let scale = match p["subtitleSize"].as_str() {
        Some("p") => "0.8",
        Some("g") => "1.3",
        _ => "1.0",
    };
    let mut cmd = tokio::process::Command::new("mpv");
    cmd.arg(format!("--input-ipc-server={}", socket.display()))
        .arg(format!("--input-conf={}", keys.display()))
        .arg(format!("--force-media-title={title}"))
        .arg(format!("--user-agent={}", net::USER_AGENT))
        .arg(format!("--sub-scale={scale}"))
        .args(["--force-window=immediate", "--fs", "--no-resume-playback", "--keep-open=no", "--slang=pt-BR,pt,por,pob"]);
    if dub {
        cmd.arg("--alang=pt-BR,pt,por,pob");
    }
    let start = p["startMs"].as_u64().unwrap_or(0);
    if start > 0 {
        cmd.arg(format!("--start={}", start as f64 / 1000.0));
    }
    for (k, v) in net::headers(&p["headers"]) {
        cmd.arg(format!("--http-header-fields-append={k}: {v}"));
    }
    cmd.arg("--").arg(&url);
    let mut child = cmd.spawn().map_err(|e| if e.kind() == std::io::ErrorKind::NotFound { "Instale o mpv para assistir".to_string() } else { e.to_string() })?;
    let pid = child.id().unwrap_or(0);
    PID.store(pid, Ordering::SeqCst);

    tokio::spawn(async move {
        let mut result = Closed::default();
        tokio::select! {
            _ = control(socket, dir, p, &mut result) => {}
            _ = child.wait() => {}
        }
        // o mpv pode fechar antes de o socket entregar o fim: espera o processo terminar
        let _ = child.wait().await;
        // trocado por outro vídeo: este não avisa nada
        if PID.compare_exchange(pid, 0, Ordering::SeqCst, Ordering::SeqCst).is_err() {
            return;
        }
        let closed = json!({
            "position": result.position, "duration": result.duration, "ended": result.ended, "next": result.next,
            "width": result.width, "height": result.height,
        });
        let _ = window.eval(&format!("window.__playerClosed && window.__playerClosed({})", Value::from(closed.to_string())));
        let _ = window.set_focus();
    });
    Ok(())
}

#[derive(Default)]
struct Closed {
    position: f64,
    duration: f64,
    ended: bool,
    next: bool,
    width: u64,
    height: u64,
}

async fn send(w: &mut OwnedWriteHalf, command: Value, id: u64) {
    let _ = w.write_all(format!("{}\n", json!({ "command": command, "request_id": id })).as_bytes()).await;
}

async fn control(socket: PathBuf, dir: PathBuf, p: Value, out: &mut Closed) {
    let mut tries = 0;
    let stream = loop {
        match UnixStream::connect(&socket).await {
            Ok(s) => break s,
            Err(_) if tries < 100 => {
                tries += 1;
                tokio::time::sleep(Duration::from_millis(100)).await;
            }
            Err(_) => return,
        }
    };
    let (read, mut write) = stream.into_split();
    for (i, prop) in ["time-pos", "duration", "width", "height"].iter().enumerate() {
        send(&mut write, json!(["observe_property", i + 1, prop]), 0).await;
    }
    let dub = p["dubFirst"].as_bool().unwrap_or(false);
    let hardsub = p["ptbr"].as_bool().unwrap_or(false);
    let has_next = p["hasNext"].as_bool().unwrap_or(false);
    let subs = p["subtitles"].as_array().cloned().unwrap_or_default();
    // as legendas são baixadas enquanto o vídeo carrega
    let mut downloading = Some(tokio::spawn(download_subs(dir, subs)));
    let mut lines = BufReader::new(read).lines();
    while let Ok(Some(line)) = lines.next_line().await {
        let Ok(v) = serde_json::from_str::<Value>(&line) else { continue };
        match v["event"].as_str() {
            Some("property-change") => match v["name"].as_str() {
                Some("time-pos") => out.position = v["data"].as_f64().unwrap_or(out.position),
                Some("duration") => out.duration = v["data"].as_f64().unwrap_or(out.duration),
                Some("width") => out.width = v["data"].as_u64().unwrap_or(out.width),
                Some("height") => out.height = v["data"].as_u64().unwrap_or(out.height),
                _ => {}
            },
            Some("file-loaded") => {
                if let Some(task) = downloading.take() {
                    for (path, lang, label) in task.await.unwrap_or_default() {
                        send(&mut write, json!(["sub-add", path, "auto", label, lang]), 0).await;
                    }
                    send(&mut write, json!(["get_property", "track-list"]), 7).await;
                }
                if has_next {
                    send(&mut write, json!(["show-text", "N: próximo episódio", 5000]), 0).await;
                }
            }
            Some("client-message") if v["args"][0] == "filmes-next" => {
                out.next = true;
                send(&mut write, json!(["quit"]), 0).await;
            }
            Some("end-file") if v["reason"] == "eof" => {
                out.ended = true;
                out.position = out.duration;
            }
            _ => {}
        }
        if v["request_id"] == 7 && v["data"].is_array() {
            if let Some(sid) = choose_sub(v["data"].as_array().expect("lista"), dub, hardsub) {
                send(&mut write, json!(["set_property", "sid", sid]), 0).await;
            }
        }
    }
}

/**
 * Qual legenda ligar. Fonte com legenda já na imagem: nenhuma. Dublado com áudio em português: só a forçada (placas).
 * Senão, a primeira em português (as do arquivo vêm antes das baixadas).
 */
fn choose_sub(tracks: &[Value], dub: bool, hardsub: bool) -> Option<Value> {
    let lang = |t: &Value| t["lang"].as_str().unwrap_or("").to_string();
    let subs = || tracks.iter().filter(|t| t["type"] == "sub");
    if hardsub {
        return Some("no".into());
    }
    if dub && tracks.iter().any(|t| t["type"] == "audio" && is_pt(&lang(t))) {
        return Some(subs().find(|t| is_pt(&lang(t)) && t["forced"] == true).map(|t| t["id"].clone()).unwrap_or("no".into()));
    }
    subs().find(|t| is_pt(&lang(t)) && t["forced"] != true).map(|t| t["id"].clone())
}

/** Baixa as legendas (português primeiro), descompacta e converte para UTF-8. */
async fn download_subs(dir: PathBuf, subs: Vec<Value>) -> Vec<(String, String, String)> {
    let mut list: Vec<(String, String, String)> = subs
        .iter()
        .filter_map(|s| Some((s["url"].as_str()?.to_string(), s["lang"].as_str().unwrap_or("").to_string(), s["label"].as_str().unwrap_or("Legenda").to_string())))
        .collect();
    list.sort_by_key(|s| !is_pt(&s.1));
    list.truncate(8);
    let tasks: Vec<_> = list
        .into_iter()
        .enumerate()
        .map(|(i, (url, lang, label))| {
            let dir = dir.clone();
            tokio::spawn(async move {
                let r = net::CLIENT.get(&url).timeout(Duration::from_secs(8)).send().await.ok()?.error_for_status().ok()?;
                let text = decode(&unpack(&r.bytes().await.ok()?)?);
                let ext = if text.trim_start().starts_with("[Script Info]") { "ass" } else if text.trim_start().starts_with("WEBVTT") { "vtt" } else { "srt" };
                let path = dir.join(format!("legenda{i}.{ext}"));
                std::fs::write(&path, text).ok()?;
                Some((path.to_string_lossy().into_owned(), lang, label))
            })
        })
        .collect();
    let mut done = Vec::new();
    for t in tasks {
        if let Ok(Some(s)) = t.await {
            done.push(s);
        }
    }
    done
}

fn unpack(raw: &[u8]) -> Option<Vec<u8>> {
    if raw.len() > 4 << 20 {
        return None;
    }
    if raw.starts_with(&[0x1f, 0x8b]) {
        let mut out = Vec::new();
        flate2::read::GzDecoder::new(raw).take(4 << 20).read_to_end(&mut out).ok()?;
        return Some(out);
    }
    Some(raw.to_vec())
}

/** UTF-8 quando é; senão, Windows-1252 (o comum em legendas em português). */
fn decode(b: &[u8]) -> String {
    let b = b.strip_prefix(&[0xef, 0xbb, 0xbf]).unwrap_or(b);
    match std::str::from_utf8(b) {
        Ok(s) => s.to_string(),
        Err(_) => encoding_rs::WINDOWS_1252.decode(b).0.into_owned(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn legenda_em_portugues() {
        let t = vec![json!({"type":"audio","lang":"eng","id":1}), json!({"type":"sub","lang":"eng","id":1}), json!({"type":"sub","lang":"por","id":2})];
        assert_eq!(choose_sub(&t, false, false), Some(json!(2)));
        assert_eq!(choose_sub(&t, false, true), Some(json!("no")));
        let dub = vec![json!({"type":"audio","lang":"por","id":1}), json!({"type":"sub","lang":"por","id":1})];
        assert_eq!(choose_sub(&dub, true, false), Some(json!("no")));
    }

    #[test]
    fn acentos_de_legenda_antiga() {
        assert_eq!(decode(&[b'n', 0xe3, b'o']), "não");
    }
}
