//! O que o WebView2 não faz sozinho: tocar áudio AC3/EAC3/DTS/TrueHD e mostrar as legendas de dentro do arquivo. O ffmpeg
//! copia a imagem sem mexer, converte só o áudio em AAC e tira a legenda escolhida, tudo numa leitura só da fonte. A
//! página recebe o vídeo em MP4 fragmentado (MediaSource) com os tempos originais do arquivo.
use std::collections::HashMap;
use std::process::Stdio;
use std::sync::{Arc, LazyLock, Mutex};
use std::time::Duration;

use axum::body::Body;
use axum::extract::{Path, Query};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use serde_json::{json, Value};
use tokio::io::AsyncReadExt;

use crate::{media, net, tools};

struct Session {
    input: String,
    audio: Option<u64>,
    sub: Option<u64>,
    /** legenda ASS: sai como está no arquivo, com estilos e posições */
    ass: bool,
    /** legenda lida até agora (ASS ou WebVTT) e a conversão em andamento */
    cues: Arc<Mutex<String>>,
    running: Option<tokio::task::AbortHandle>,
}

/** Um vídeo por vez: abrir outro encerra a conversão do anterior. */
static CURRENT: LazyLock<Mutex<Option<(String, Session)>>> = LazyLock::new(Default::default);
/** Fontes do arquivo aberto, com o número que vai no endereço de cada leitura. */
static FONTS: LazyLock<Mutex<(String, Vec<Vec<u8>>)>> = LazyLock::new(Default::default);

fn target(args: &Value) -> Result<(String, HashMap<String, String>), String> {
    let url = args["url"].as_str().filter(|u| u.starts_with("http")).ok_or("Fonte sem endereço de vídeo")?;
    Ok((url.to_string(), net::headers(&args["headers"])))
}

/** Faixas do arquivo: {duration, video, audio: [...], subs: [...]}; a posição na lista é o número da faixa no ffmpeg. */
pub async fn probe(args: &Value) -> Result<Value, String> {
    let (url, headers) = target(args)?;
    let input = media::local(url, headers).await?;
    let mut cmd = tools::command("ffprobe").await?;
    cmd.args(["-v", "error", "-show_entries", "stream=index,codec_type,codec_name,profile,level,pix_fmt,width,height,channels:stream_tags=language,title,filename,mimetype:stream_disposition=default,forced,attached_pic:format=duration", "-of", "json", &input]);
    let out = tokio::time::timeout(Duration::from_secs(20), cmd.output())
        .await
        .map_err(|_| "A fonte demorou para responder")?
        .map_err(|e| e.to_string())?;
    Ok(tracks(&serde_json::from_slice(&out.stdout).map_err(|_| "Não deu para ler o arquivo")?))
}

fn tracks(v: &Value) -> Value {
    let streams = v["streams"].as_array().cloned().unwrap_or_default();
    let of = |kind: &str| -> Vec<Value> {
        streams
            .iter()
            .filter(|s| s["codec_type"] == kind && s["disposition"]["attached_pic"] != 1)
            .map(|s| {
                json!({
                    "codec": s["codec_name"], "profile": s["profile"], "level": s["level"], "pixFmt": s["pix_fmt"], "width": s["width"], "height": s["height"],
                    "channels": s["channels"], "lang": s["tags"]["language"].as_str().unwrap_or(""), "title": s["tags"]["title"].as_str().unwrap_or(""),
                    "main": s["disposition"]["default"] == 1, "forced": s["disposition"]["forced"] == 1,
                })
            })
            .collect()
    };
    let duration = v["format"]["duration"].as_str().and_then(|d| d.parse::<f64>().ok()).unwrap_or(0.0);
    let fonts: Vec<&Value> = streams.iter().filter(|s| s["codec_type"] == "attachment" && is_font(&s["tags"])).map(|s| &s["index"]).collect();
    json!({ "duration": duration, "video": of("video").into_iter().next(), "audio": of("audio"), "subs": of("subtitle"), "fonts": fonts })
}

fn is_font(tags: &Value) -> bool {
    let tag = |k: &str| tags[k].as_str().unwrap_or("").to_lowercase();
    let (kind, name) = (tag("mimetype"), tag("filename"));
    kind.contains("font") || [".ttf", ".otf", ".ttc"].iter().any(|e| name.ends_with(e))
}

/** Tira do arquivo as fontes que a legenda usa; devolve o endereço local de cada uma. */
pub async fn fonts(args: &Value) -> Result<Value, String> {
    let (url, headers) = target(args)?;
    let wanted: Vec<u64> = args["fonts"].as_array().map(|a| a.iter().filter_map(Value::as_u64).take(80).collect()).unwrap_or_default();
    let input = media::local(url, headers).await?;
    let id = media::next_id();
    // os nomes são nossos: o que vem escrito no arquivo não escolhe onde gravar
    let dir = std::env::temp_dir().join(format!("streamhub-fontes-{}-{id}", std::process::id()));
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let run = async {
        let mut cmd = tools::command("ffmpeg").await?;
        cmd.args(["-v", "quiet", "-nostdin", "-y"]);
        for n in &wanted {
            cmd.arg(format!("-dump_attachment:{n}")).arg(dir.join(n.to_string()));
        }
        // sem saída, o ffmpeg termina com erro depois de gravar; é o esperado
        let _ = tokio::time::timeout(Duration::from_secs(40), cmd.args(["-i", &input]).output()).await;
        Ok::<_, String>(wanted.iter().filter_map(|n| std::fs::read(dir.join(n.to_string())).ok()).filter(|f| !f.is_empty()).collect::<Vec<_>>())
    }
    .await;
    let _ = std::fs::remove_dir_all(&dir);
    let found = run?;
    let port = media::port().await?;
    let urls: Vec<String> = (0..found.len()).map(|n| format!("http://127.0.0.1:{port}/f/{id}/{n}")).collect();
    *FONTS.lock().expect("fontes") = (id, found);
    Ok(json!({ "urls": urls }))
}

pub async fn font(Path((id, n)): Path<(String, usize)>, incoming: HeaderMap) -> Response {
    let origin = incoming.get(header::ORIGIN).and_then(|v| v.to_str().ok()).unwrap_or("").to_string();
    if !allowed(&origin) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let fonts = FONTS.lock().expect("fontes");
    let Some(data) = fonts.1.get(n).filter(|_| fonts.0 == id) else { return StatusCode::NOT_FOUND.into_response() };
    ([(header::CONTENT_TYPE, "font/ttf".to_string()), (header::ACCESS_CONTROL_ALLOW_ORIGIN, origin)], data.clone()).into_response()
}

/** Prepara a conversão; o vídeo sai do endereço devolvido, com ?t=segundos para começar de outro ponto. */
pub async fn open(args: &Value) -> Result<Value, String> {
    let (url, headers) = target(args)?;
    let input = media::local(url, headers).await?;
    let id = media::next_id();
    let session = Session { input, audio: args["audio"].as_u64(), sub: args["sub"].as_u64(), ass: args["ass"] == true, cues: Default::default(), running: None };
    replace(Some((id.clone(), session)));
    Ok(json!({ "id": id, "url": format!("http://127.0.0.1:{}/s/{id}", media::port().await?) }))
}

pub fn close() {
    replace(None);
    *FONTS.lock().expect("fontes") = Default::default();
}

fn replace(next: Option<(String, Session)>) {
    let old = std::mem::replace(&mut *CURRENT.lock().expect("conversão"), next);
    if let Some(task) = old.and_then(|(_, s)| s.running) {
        task.abort();
    }
}

/** Legenda lida até agora; {@code from}: o tamanho que a página já tem (sem novidade, volta vazio). */
pub fn cues(args: &Value) -> Value {
    let current = CURRENT.lock().expect("conversão");
    let Some((_, s)) = current.as_ref().filter(|(id, _)| Some(id.as_str()) == args["id"].as_str()) else { return json!({ "size": 0 }) };
    let text = s.cues.lock().expect("legenda");
    if text.len() as u64 == args["from"].as_u64().unwrap_or(0) {
        return json!({ "size": text.len() });
    }
    json!({ "size": text.len(), "text": *text })
}

fn arguments(input: &str, start: f64, audio: Option<u64>, sub: Option<u64>, ass: bool) -> Vec<String> {
    let mut a: Vec<String> = ["-v", "quiet", "-nostdin", "-nostats", "-copyts", "-start_at_zero"].map(String::from).to_vec();
    let mut add = |items: &[&str]| a.extend(items.iter().map(|s| s.to_string()));
    if start > 0.0 {
        // começa na imagem-chave anterior ao ponto, com o áudio e a legenda desde ela
        add(&["-noaccurate_seek", "-ss", &format!("{start:.3}")]);
    }
    add(&["-reconnect", "1", "-reconnect_on_network_error", "1", "-reconnect_delay_max", "10", "-i", input, "-map", "0:v:0"]);
    if let Some(n) = audio {
        add(&["-map", &format!("0:a:{n}"), "-c:a", "aac", "-b:a", "256k", "-ac", "2", "-ar", "48000"]);
    }
    // os tempos do arquivo ficam como são (sem isto cada pulo recomeçaria do zero); só os negativos do começo são ajeitados
    add(&["-avoid_negative_ts", "make_non_negative"]);
    add(&["-c:v", "copy", "-sn", "-dn", "-map_chapters", "-1", "-movflags", "frag_keyframe+empty_moov+default_base_moof+frag_discont", "-use_editlist", "0"]);
    add(&["-frag_duration", "500000", "-f", "mp4", "pipe:1"]);
    if let Some(n) = sub {
        add(&["-map", &format!("0:s:{n}"), "-flush_packets", "1"]);
        // ignore_readorder: depois de um pulo, as frases de antes não chegam, e ele ficaria esperando por elas
        add(if ass { &["-c:s", "copy", "-ignore_readorder", "1", "-f", "ass", "pipe:2"] } else { &["-c:s", "webvtt", "-f", "webvtt", "pipe:2"] });
    }
    a
}

/** Só a página do próprio app pode ler o vídeo convertido. */
fn allowed(origin: &str) -> bool {
    matches!(origin, "http://tauri.localhost" | "https://tauri.localhost" | "tauri://localhost")
}

pub async fn serve(Path(id): Path<String>, Query(q): Query<HashMap<String, String>>, incoming: HeaderMap) -> Response {
    let origin = incoming.get(header::ORIGIN).and_then(|v| v.to_str().ok()).unwrap_or("").to_string();
    if !allowed(&origin) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let start = q.get("t").and_then(|t| t.parse::<f64>().ok()).filter(|t| t.is_finite()).unwrap_or(0.0).max(0.0);
    let Ok(mut cmd) = tools::command("ffmpeg").await else { return StatusCode::INTERNAL_SERVER_ERROR.into_response() };
    let mut current = CURRENT.lock().expect("conversão");
    let Some((_, s)) = current.as_mut().filter(|(now, _)| *now == id) else { return StatusCode::NOT_FOUND.into_response() };
    if let Some(task) = s.running.take() {
        task.abort();
    }
    let spawned = cmd.args(arguments(&s.input, start, s.audio, s.sub, s.ass)).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn();
    let Ok(mut child) = spawned else { return StatusCode::INTERNAL_SERVER_ERROR.into_response() };
    let (mut out, mut err) = (child.stdout.take().expect("saída"), child.stderr.take().expect("legenda"));
    // uma legenda nova a cada começo: a página junta com o que já tinha
    s.cues = Default::default();
    let cues = s.cues.clone();
    let (mut to, from) = tokio::io::duplex(1 << 20);
    let task = tokio::spawn(async move {
        let _child = child; // encerrar esta tarefa encerra o ffmpeg
        let video = async {
            let _ = tokio::io::copy(&mut out, &mut to).await;
            drop(to);
        };
        let text = async {
            let (mut buf, mut rest) = (vec![0u8; 16 * 1024], Vec::new());
            while let Ok(n) = err.read(&mut buf).await {
                if n == 0 {
                    break;
                }
                rest.extend_from_slice(&buf[..n]);
                // só linhas inteiras (uma letra acentuada pode chegar cortada)
                if let Some(end) = rest.iter().rposition(|b| *b == b'\n') {
                    let lines: Vec<u8> = rest.drain(..=end).collect();
                    cues.lock().expect("legenda").push_str(&String::from_utf8_lossy(&lines));
                }
            }
        };
        tokio::join!(video, text);
    });
    s.running = Some(task.abort_handle());
    drop(current);
    (
        [(header::CONTENT_TYPE, "video/mp4".to_string()), (header::ACCESS_CONTROL_ALLOW_ORIGIN, origin), (header::CACHE_CONTROL, "no-store".to_string())],
        Body::from_stream(tokio_util::io::ReaderStream::with_capacity(from, 64 * 1024)),
    )
        .into_response()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn separa_as_faixas_e_ignora_a_capa() {
        let v = json!({ "format": { "duration": "1440.5" }, "streams": [
            { "codec_type": "video", "codec_name": "mjpeg", "disposition": { "attached_pic": 1 } },
            { "codec_type": "video", "codec_name": "hevc", "profile": "Main 10", "level": 150, "disposition": { "default": 1 } },
            { "codec_type": "audio", "codec_name": "eac3", "tags": { "language": "jpn" }, "disposition": { "default": 1 } },
            { "codec_type": "subtitle", "codec_name": "ass", "tags": { "language": "por", "title": "Brazilian" } },
            { "index": 4, "codec_type": "attachment", "tags": { "filename": "Trebuc.TTF", "mimetype": "application/octet-stream" } },
            { "index": 5, "codec_type": "attachment", "tags": { "filename": "capa.jpg", "mimetype": "image/jpeg" } },
        ] });
        let t = tracks(&v);
        assert_eq!(t["duration"], 1440.5);
        assert_eq!(t["video"]["codec"], "hevc");
        assert_eq!(t["audio"][0]["main"], true);
        assert_eq!(t["subs"][0]["title"], "Brazilian");
        assert_eq!(t["fonts"], json!([4]));
    }

    #[test]
    fn so_a_pagina_do_app_le_o_video() {
        assert!(allowed("http://tauri.localhost"));
        assert!(!allowed("https://exemplo.com") && !allowed(""));
    }

    #[test]
    fn legenda_e_audio_so_quando_existem() {
        let a = arguments("http://x", 0.0, None, None, false).join(" ");
        assert!(!a.contains("-ss") && !a.contains("0:a") && !a.contains("pipe:2"));
        let b = arguments("http://x", 62.5, Some(1), Some(2), false).join(" ");
        assert!(b.contains("-ss 62.500") && b.contains("-map 0:a:1") && b.contains("-map 0:s:2") && b.contains("-f webvtt"));
        let c = arguments("http://x", 62.5, Some(1), Some(2), true).join(" ");
        assert!(c.contains("-c:s copy -ignore_readorder 1 -f ass pipe:2") && !c.contains("webvtt"));
    }
}
