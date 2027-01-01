//! O que o player (um <video> na própria janela) não consegue fazer sozinho: mandar os cabeçalhos que algumas fontes
//! exigem (um repasse local) e baixar legendas sem as travas de CORS, descompactadas e em UTF-8.
use std::collections::HashMap;
use std::io::Read;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{LazyLock, Mutex};
use std::time::Duration;

use axum::body::Body;
use axum::extract::Path;
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use serde_json::{json, Value};

use crate::{convert, net};

type Target = (String, HashMap<String, String>);
static TARGETS: LazyLock<Mutex<HashMap<String, Target>>> = LazyLock::new(Default::default);
static NEXT: AtomicU64 = AtomicU64::new(1);
static PORT: tokio::sync::OnceCell<u16> = tokio::sync::OnceCell::const_new();

pub async fn port() -> Result<u16, String> {
    PORT.get_or_try_init(|| async {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.map_err(|e| e.to_string())?;
        let port = listener.local_addr().map_err(|e| e.to_string())?.port();
        let app = axum::Router::new().route("/p/{id}/{name}", axum::routing::get(proxy)).route("/s/{id}", axum::routing::get(convert::serve)).route("/f/{id}/{n}", axum::routing::get(convert::font));
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        Ok::<_, String>(port)
    })
    .await
    .copied()
}

pub fn next_id() -> String {
    NEXT.fetch_add(1, Ordering::SeqCst).to_string()
}

/** Endereço local da fonte, com os cabeçalhos que ela exige (o ffmpeg do Windows não fala HTTPS). */
pub async fn local(url: String, headers: HashMap<String, String>) -> Result<String, String> {
    if url.starts_with("http://127.0.0.1:") {
        return Ok(url); // torrent: já é local
    }
    Ok(register(port().await?, url, headers))
}

fn register(port: u16, url: String, headers: HashMap<String, String>) -> String {
    let id = next_id();
    let name = if url.split(['?', '#']).next().unwrap_or("").ends_with(".m3u8") { "lista.m3u8" } else { "video" };
    TARGETS.lock().expect("alvos").insert(id.clone(), (url, headers));
    format!("http://127.0.0.1:{port}/p/{id}/{name}")
}

/** Endereço que o <video> deve abrir: o próprio, ou o repasse local quando a fonte exige cabeçalhos. */
pub async fn url(args: &Value) -> Result<Value, String> {
    let url = args["url"].as_str().filter(|u| u.starts_with("http")).ok_or("Fonte sem endereço de vídeo")?.to_string();
    let headers = net::headers(&args["headers"]);
    if headers.is_empty() && !args["proxy"].as_bool().unwrap_or(false) {
        return Ok(json!({ "url": url }));
    }
    Ok(json!({ "url": register(port().await?, url, headers) }))
}

async fn proxy(Path((id, _name)): Path<(String, String)>, incoming: HeaderMap) -> Response {
    let Some((url, headers)) = TARGETS.lock().expect("alvos").get(&id).cloned() else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let mut req = headers.iter().fold(net::CLIENT.get(&url), |r, (k, v)| r.header(k, v));
    if let Some(range) = incoming.get(header::RANGE).and_then(|v| v.to_str().ok()) {
        req = req.header("Range", range);
    }
    let Ok(r) = req.send().await else { return StatusCode::BAD_GATEWAY.into_response() };
    let status = StatusCode::from_u16(r.status().as_u16()).unwrap_or(StatusCode::BAD_GATEWAY);
    let get = |k: &str| r.headers().get(k).and_then(|v| v.to_str().ok()).map(str::to_string);
    let kind = get("content-type").unwrap_or_default();
    // lista HLS: os endereços dentro dela também precisam passar por aqui, com os mesmos cabeçalhos
    if kind.to_lowercase().contains("mpegurl") || r.url().path().ends_with(".m3u8") {
        let base = r.url().clone();
        let Ok(text) = r.text().await else { return StatusCode::BAD_GATEWAY.into_response() };
        let Some(&port) = PORT.get() else { return StatusCode::INTERNAL_SERVER_ERROR.into_response() };
        let body = rewrite(&text, |u| base.join(u).map(|a| register(port, a.to_string(), headers.clone())).unwrap_or_else(|_| u.to_string()));
        return (status, [(header::CONTENT_TYPE, "application/vnd.apple.mpegurl")], body).into_response();
    }
    let mut out = Response::builder().status(status);
    for k in ["content-type", "content-length", "content-range", "accept-ranges"] {
        if let Some(v) = get(k) {
            out = out.header(k, v);
        }
    }
    out.body(Body::from_stream(r.bytes_stream())).unwrap_or_else(|_| StatusCode::BAD_GATEWAY.into_response())
}

/** Troca cada endereço da lista HLS (linhas e atributos URI="…"). */
fn rewrite(list: &str, mut to: impl FnMut(&str) -> String) -> String {
    let mut out = String::new();
    for line in list.lines() {
        if let Some((before, rest)) = line.split_once("URI=\"").filter(|_| line.starts_with('#')) {
            match rest.split_once('"') {
                Some((uri, after)) => out.push_str(&format!("{before}URI=\"{}\"{after}", to(uri))),
                None => out.push_str(line),
            }
        } else if line.is_empty() || line.starts_with('#') {
            out.push_str(line);
        } else {
            out.push_str(&to(line.trim()));
        }
        out.push('\n');
    }
    out
}

/** O texto de uma legenda (.srt, .vtt ou .ass; também compactada com gzip). */
pub async fn subtitle(args: &Value) -> Result<Value, String> {
    let url = args["url"].as_str().filter(|u| u.starts_with("http")).ok_or("Legenda sem endereço")?;
    let r = net::CLIENT.get(url).timeout(Duration::from_secs(12)).send().await.and_then(|r| r.error_for_status()).map_err(|_| "Não deu para baixar a legenda")?;
    let raw = r.bytes().await.map_err(|_| "Não deu para baixar a legenda")?;
    let data = unpack(&raw).ok_or("Legenda em formato desconhecido")?;
    Ok(json!({ "text": decode(&data) }))
}

fn unpack(raw: &[u8]) -> Option<Vec<u8>> {
    const MAX: u64 = 4 << 20;
    if raw.len() as u64 > MAX {
        return None;
    }
    if raw.starts_with(&[0x1f, 0x8b]) {
        let mut out = Vec::new();
        flate2::read::GzDecoder::new(raw).take(MAX).read_to_end(&mut out).ok()?;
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
    fn acentos_de_legenda_antiga() {
        assert_eq!(decode(&[b'n', 0xe3, b'o']), "não");
    }

    #[test]
    fn enderecos_da_lista_hls() {
        let got = rewrite("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\nseg1.ts\n", |u| format!("P/{u}"));
        assert_eq!(got, "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"P/k.key\"\nP/seg1.ts\n");
    }
}
