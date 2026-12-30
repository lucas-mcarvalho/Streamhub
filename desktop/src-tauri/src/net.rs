//! Requisições (sem as travas de CORS do navegador) e o teste da fonte.
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};

use serde_json::{json, Map, Value};

use crate::{media, tools};

pub const USER_AGENT: &str = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";

/// Testes de fonte em andamento: quanto cada um já baixou e em quantos ms (a barra da fonte anda com isso).
static RUNNING: LazyLock<Mutex<HashMap<String, (u64, u64)>>> = LazyLock::new(Default::default);

pub fn speed_progress(args: &Value) -> Value {
    match RUNNING.lock().unwrap().get(args["id"].as_str().unwrap_or("")) {
        Some((bytes, ms)) => json!({ "bytes": bytes, "ms": ms }),
        None => json!({}),
    }
}

pub static CLIENT: LazyLock<reqwest::Client> = LazyLock::new(|| {
    reqwest::Client::builder()
        .user_agent(USER_AGENT)
        .connect_timeout(Duration::from_secs(10))
        .build()
        .expect("cliente HTTP")
});

pub fn headers(v: &Value) -> HashMap<String, String> {
    v.as_object()
        .map(|o| o.iter().filter_map(|(k, v)| Some((k.clone(), v.as_str()?.to_string()))).collect())
        .unwrap_or_default()
}

fn friendly(e: reqwest::Error) -> String {
    if e.is_timeout() {
        "Tempo esgotado".into()
    } else if e.is_connect() {
        "Sem conexão com o servidor".into()
    } else {
        e.without_url().to_string()
    }
}

fn get(url: &str, h: &HashMap<String, String>) -> reqwest::RequestBuilder {
    h.iter().fold(CLIENT.get(url), |r, (k, v)| r.header(k, v))
}

/** Devolve {status, body}. */
pub async fn http(args: &Value) -> Result<Value, String> {
    let url = args["url"].as_str().ok_or("URL ausente")?;
    let method = reqwest::Method::from_bytes(args["method"].as_str().unwrap_or("GET").as_bytes()).map_err(|e| e.to_string())?;
    let h = headers(&args["headers"]);
    let mut req = h.iter().fold(CLIENT.request(method.clone(), url), |r, (k, v)| r.header(k, v));
    if method != reqwest::Method::GET {
        if !h.keys().any(|k| k.eq_ignore_ascii_case("content-type")) {
            req = req.header("Content-Type", "application/json");
        }
        req = req.body(args["body"].as_str().unwrap_or("").to_string());
    }
    let r = req.timeout(Duration::from_millis(args["timeout"].as_u64().unwrap_or(15000))).send().await.map_err(friendly)?;
    let status = r.status().as_u16();
    let body = r.text().await.map_err(friendly)?;
    Ok(json!({ "status": status, "body": body }))
}

/** Uma imagem inteira em base64, para o app web ler os pontos dela sem as travas de CORS. */
pub async fn image(args: &Value) -> Result<Value, String> {
    use base64::Engine;
    let url = args["url"].as_str().ok_or("URL ausente")?;
    let r = CLIENT.get(url).timeout(Duration::from_secs(20)).send().await.map_err(friendly)?;
    if !r.status().is_success() {
        return Err(format!("Imagem: {}", r.status().as_u16()));
    }
    if r.content_length().unwrap_or(0) > 8 << 20 {
        return Err("Imagem grande demais".into());
    }
    let data = r.bytes().await.map_err(friendly)?;
    Ok(json!({ "data": base64::engine::general_purpose::STANDARD.encode(data) }))
}

/**
 * Teste da fonte: baixa o começo do vídeo (velocidade e tempo de resposta), tenta ler um trecho do meio (dá para
 * pular?) e lê o próprio vídeo com o ffprobe (largura, altura, taxa de bits, duração).
 */
pub async fn speed(args: &Value) -> Value {
    let id = args["id"].as_str().unwrap_or("").to_string();
    let url = args["url"].as_str().unwrap_or("").to_string();
    let h = headers(&args["headers"]);
    let max_bytes = args["maxBytes"].as_u64().unwrap_or(16 << 20);
    let max_ms = args["maxMs"].as_u64().unwrap_or(4000);
    let probing = args["probe"].as_bool().unwrap_or(true).then(|| tokio::spawn(probe(url.clone(), h.clone())));
    let t0 = Instant::now();
    let fail = |e: String, t0: Instant| json!({ "ok": false, "status": 0, "error": e, "ttfbMs": t0.elapsed().as_millis() as u64, "bytes": 0, "ms": 0, "ranged": false });

    let mut r = match get(&url, &h).header("Range", "bytes=0-").timeout(Duration::from_millis(max_ms + 15000)).send().await {
        Ok(r) => r,
        Err(e) => return fail(friendly(e), t0),
    };
    let mut out = Map::new();
    let status = r.status();
    out.insert("status".into(), status.as_u16().into());
    out.insert("ttfbMs".into(), (t0.elapsed().as_millis() as u64).into());
    out.insert("ok".into(), status.is_success().into());
    if !status.is_success() {
        out.extend([("bytes".into(), 0.into()), ("ms".into(), 0.into()), ("ranged".into(), false.into())]);
        return Value::Object(out);
    }
    let header = |k: &str| r.headers().get(k).and_then(|v| v.to_str().ok()).map(str::to_string);
    let total = header("content-range")
        .and_then(|v| v.rsplit('/').next()?.parse::<u64>().ok())
        .or_else(|| r.content_length().filter(|n| *n > 0 && status.as_u16() == 200));
    let ranged = status.as_u16() == 206 || header("accept-ranges").as_deref() == Some("bytes");
    if let Some(t) = total {
        out.insert("total".into(), t.into());
    }
    out.insert("ranged".into(), ranged.into());
    if let Some(m) = header("content-type") {
        out.insert("mime".into(), m.into());
    }
    let start = Instant::now();
    let deadline = Duration::from_millis(max_ms);
    let mut bytes = 0u64;
    while bytes < max_bytes && start.elapsed() < deadline {
        match tokio::time::timeout(deadline.saturating_sub(start.elapsed()), r.chunk()).await {
            Ok(Ok(Some(c))) => {
                bytes += c.len() as u64;
                if !id.is_empty() {
                    RUNNING.lock().unwrap().insert(id.clone(), (bytes, start.elapsed().as_millis() as u64));
                }
            }
            _ => break,
        }
    }
    out.insert("bytes".into(), bytes.into());
    out.insert("ms".into(), (start.elapsed().as_millis() as u64).into());
    drop(r);
    RUNNING.lock().unwrap().remove(&id);
    if let Some(t) = total {
        if t > 8 << 20 && ranged {
            let at = t / 2;
            let seek = get(&url, &h).header("Range", format!("bytes={at}-{}", at + 65535)).timeout(Duration::from_secs(10)).send().await;
            let ok = match seek {
                Ok(s) if s.status().as_u16() == 206 => s.bytes().await.map(|b| !b.is_empty()).unwrap_or(false),
                _ => false,
            };
            out.insert("seekOk".into(), ok.into());
        }
    }
    if let Some(p) = probing {
        if let Ok(Ok(Some(found))) = tokio::time::timeout(Duration::from_secs(8), p).await {
            out.extend(found);
        }
    }
    Value::Object(out)
}

async fn probe(url: String, h: HashMap<String, String>) -> Option<Map<String, Value>> {
    if !url.starts_with("http") {
        return None;
    }
    // o ffprobe que vai no app do Windows não fala HTTPS: lê pelo repasse local
    let (url, h) = if cfg!(windows) { (media::local(url, h).await.ok()?, HashMap::new()) } else { (url, h) };
    let mut cmd = tools::command("ffprobe").await.ok()?;
    cmd.args(["-v", "error", "-user_agent", USER_AGENT]);
    if !h.is_empty() {
        cmd.arg("-headers").arg(h.iter().map(|(k, v)| format!("{k}: {v}\r\n")).collect::<String>());
    }
    cmd.args(["-select_streams", "v:0", "-show_entries", "stream=width,height:format=duration,bit_rate", "-of", "json", &url]);
    let out = tokio::time::timeout(Duration::from_secs(8), cmd.output()).await.ok()?.ok()?;
    let v: Value = serde_json::from_slice(&out.stdout).ok()?;
    let mut m = Map::new();
    let s = &v["streams"][0];
    if let (Some(w), Some(height)) = (s["width"].as_u64(), s["height"].as_u64()) {
        m.insert("width".into(), w.into());
        m.insert("height".into(), height.into());
    }
    let num = |x: &Value| x.as_str().and_then(|s| s.parse::<f64>().ok()).filter(|n| *n > 0.0);
    if let Some(b) = num(&v["format"]["bit_rate"]) {
        m.insert("bitrate".into(), (b as u64).into());
    }
    if let Some(d) = num(&v["format"]["duration"]) {
        m.insert("durationMs".into(), ((d * 1000.0) as u64).into());
    }
    Some(m)
}
