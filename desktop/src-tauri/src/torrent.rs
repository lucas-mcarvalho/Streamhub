//! Torrent com streaming: baixa só o arquivo do filme ou episódio e o entrega ao player por um endereço local, enquanto
//! baixa. Ao fechar o player, o torrent sai e os arquivos são apagados.
use std::collections::HashSet;
use std::io::SeekFrom;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, LazyLock, OnceLock};
use std::time::Duration;

use axum::body::Body;
use axum::extract::{Path, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use librqbit::{AddTorrent, AddTorrentOptions, AddTorrentResponse, ManagedTorrent, Session};
use regex::Regex;
use serde_json::{json, Value};
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio::sync::Mutex;

const HEAD: u64 = 4 << 20;
const TAIL: u64 = 1 << 20;
const TRACKERS: [&str; 5] = [
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
    "http://nyaa.tracker.wf:7777/announce",
];

struct Active {
    hash: String,
    handle: Arc<ManagedTorrent>,
    file: usize,
    name: String,
    size: u64,
    /** bytes do começo e do fim já lidos (o player só abre depois deles) */
    have: AtomicU64,
    video_hash: OnceLock<String>,
}

#[derive(Default)]
struct StateInner {
    active: Option<Arc<Active>>,
    pending: Option<String>,
    error: Option<String>,
}

static DIR: OnceLock<PathBuf> = OnceLock::new();
static SESSION: tokio::sync::OnceCell<(Arc<Session>, u16)> = tokio::sync::OnceCell::const_new();
static STATE: LazyLock<Mutex<StateInner>> = LazyLock::new(Default::default);
/** muda a cada início ou cancelamento: um início antigo percebe e desiste */
static GENERATION: AtomicU64 = AtomicU64::new(0);

pub fn init(dir: PathBuf) {
    let _ = std::fs::remove_dir_all(&dir); // sobra de uma sessão que fechou à força
    let _ = DIR.set(dir);
}

pub fn cleanup() {
    if let Some(d) = DIR.get() {
        let _ = std::fs::remove_dir_all(d);
    }
}

async fn session() -> Result<&'static (Arc<Session>, u16), String> {
    SESSION
        .get_or_try_init(|| async {
            let dir = DIR.get().ok_or("pasta de torrents não definida")?.clone();
            std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
            let session = Session::new(dir).await.map_err(|e| format!("Não deu para iniciar o torrent: {e:#}"))?;
            let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.map_err(|e| e.to_string())?;
            let port = listener.local_addr().map_err(|e| e.to_string())?.port();
            let app = axum::Router::new().route("/t/{hash}/{name}", axum::routing::get(serve)).with_state(());
            tokio::spawn(async move {
                let _ = axum::serve(listener, app).await;
            });
            Ok((session, port))
        })
        .await
}

fn url_of(port: u16, a: &Active) -> String {
    let ext = a.name.rsplit('.').next().filter(|e| e.len() <= 4 && e.chars().all(|c| c.is_ascii_alphanumeric())).unwrap_or("mkv");
    format!("http://127.0.0.1:{port}/t/{}/video.{ext}", a.hash)
}

/** O nome do arquivo é deste episódio? "S01E05", "E05", "Episódio 5", " - 05 ", "[05]" (5 não vira 15 nem 1080p). */
pub fn is_episode(name: &str, n: u64, season: u64) -> bool {
    let re = |p: String| Regex::new(&p).expect("regex").is_match(name);
    if season > 0 && re(r"(?i)\bS\d{1,2}[ ._-]?E\d{1,3}|\b\d{1,2}x\d{1,3}\b".into()) {
        return re(format!(r"(?i)(?:S0*{season}[ ._-]?E0*{n}(?:\D|$)|\b0*{season}x0*{n}(?:\D|$))"));
    }
    let e = format!(r"0*{n}(?:v\d)?");
    re(format!(r"(?i)(?:\bS\d{{1,2}}[ ._-]?E{e}(?:\D|$)|\bE(?:p(?:is[oó]dio|isode)?)?[ ._-]*{e}(?:\D|$)|(?:^|[ ._])-[ ._]*{e}(?:\D|$)|\[{e}\]|#{e}(?:\D|$))"))
}

fn is_video(name: &str) -> bool {
    let n = name.to_lowercase();
    [".mkv", ".mp4", ".avi", ".m4v", ".ts", ".webm", ".mov", ".wmv"].iter().any(|e| n.ends_with(e))
}

pub async fn start(args: &Value) -> Result<Value, String> {
    let gen = GENERATION.fetch_add(1, Ordering::SeqCst) + 1;
    remove_active().await;
    let magnet_in = args["magnet"].as_str().filter(|m| m.starts_with("magnet:"));
    let hash = args["infoHash"]
        .as_str()
        .filter(|h| h.len() == 40 && h.chars().all(|c| c.is_ascii_hexdigit()))
        .map(str::to_string)
        .or_else(|| {
            let re = Regex::new(r"(?i)btih:([0-9a-f]{40})").expect("regex");
            magnet_in.and_then(|m| re.captures(m)).map(|c| c[1].to_string())
        })
        .ok_or("Fonte de torrent sem identificação")?
        .to_lowercase();
    {
        let mut s = STATE.lock().await;
        s.pending = Some(hash.clone());
        s.error = None;
    }
    let result = tokio::select! {
        r = open(args, &hash, magnet_in, gen) => r,
        _ = cancelled(gen) => Err("Cancelado".to_string()),
    };
    let mut s = STATE.lock().await;
    if GENERATION.load(Ordering::SeqCst) == gen {
        s.pending = None;
        s.error = result.as_ref().err().cloned();
    }
    result
}

async fn cancelled(gen: u64) {
    while GENERATION.load(Ordering::SeqCst) == gen {
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
}

async fn open(args: &Value, hash: &str, magnet_in: Option<&str>, gen: u64) -> Result<Value, String> {
    let (session, port) = session().await?;
    let mut trackers: Vec<String> = args["trackers"].as_array().map(|a| a.iter().filter_map(|t| t.as_str().map(str::to_string)).collect()).unwrap_or_default();
    trackers.extend(TRACKERS.iter().map(|t| t.to_string()));
    let magnet = magnet_in.map(str::to_string).unwrap_or_else(|| format!("magnet:?xt=urn:btih:{hash}"));
    let timeout = Duration::from_millis(args["timeoutMs"].as_u64().unwrap_or(90_000));
    let silent = format!("Ninguém está compartilhando este torrent agora (sem resposta em {} s). Escolha outra fonte.", timeout.as_secs());

    // 1) só a lista de arquivos (vem dos outros participantes)
    let list = tokio::time::timeout(
        timeout,
        session.add_torrent(AddTorrent::from_url(magnet), Some(AddTorrentOptions { list_only: true, trackers: Some(trackers.clone()), ..Default::default() })),
    )
    .await
    .map_err(|_| silent)?
    .map_err(|e| format!("Torrent: {e:#}"))?;
    let AddTorrentResponse::ListOnly(list) = list else { return Err("Este torrent já está aberto".into()) };

    let files: Vec<(String, u64)> = list.info.iter_file_details().map(|f| (f.filename.to_pathbuf().to_string_lossy().into_owned(), f.len)).collect();
    let file = pick(&files, args).ok_or("O torrent não tem vídeo")?;
    let name = files[file].0.rsplit('/').next().unwrap_or("video").to_string();
    let size = files[file].1;

    // 2) baixa só o arquivo escolhido
    let added = session
        .add_torrent(
            AddTorrent::TorrentFileBytes(list.torrent_bytes),
            Some(AddTorrentOptions { only_files: Some(vec![file]), overwrite: true, trackers: Some(trackers), initial_peers: Some(list.seen_peers), ..Default::default() }),
        )
        .await
        .map_err(|e| format!("Torrent: {e:#}"))?;
    let handle = added.into_handle().ok_or("Torrent não foi aceito")?;
    handle.wait_until_initialized().await.map_err(|e| format!("Torrent: {e:#}"))?;
    session.update_only_files(&handle, &HashSet::from([file])).await.map_err(|e| format!("Torrent: {e:#}"))?;

    let active = Arc::new(Active { hash: hash.to_string(), handle, file, name: name.clone(), size, have: AtomicU64::new(0), video_hash: OnceLock::new() });
    if GENERATION.load(Ordering::SeqCst) != gen {
        let _ = session.delete(active.handle.info_hash().into(), true).await;
        return Err("Cancelado".into());
    }
    STATE.lock().await.active = Some(active.clone());
    let url = url_of(*port, &active);
    tokio::spawn(buffer(active, gen));
    Ok(json!({ "hash": hash, "name": name, "size": size, "url": url, "files": files.len() }))
}

/** O arquivo que o addon indicou; senão, o do episódio pelo nome, ou o maior vídeo. */
fn pick(files: &[(String, u64)], args: &Value) -> Option<usize> {
    let base = |i: usize| files[i].0.rsplit('/').next().unwrap_or("").to_string();
    let videos: Vec<usize> = (0..files.len()).filter(|&i| is_video(&files[i].0)).collect();
    let want_idx = args["fileIdx"].as_i64().filter(|i| *i >= 0).map(|i| i as usize);
    let want_name = args["filename"].as_str().unwrap_or("").to_lowercase();
    let episodes: Vec<u64> = args["episodes"].as_array().map(|a| a.iter().filter_map(Value::as_u64).filter(|n| *n > 0).collect()).unwrap_or_default();
    let season = args["season"].as_u64().unwrap_or(0);
    let is_ep = |i: usize| episodes.iter().any(|&n| is_episode(&base(i), n, season));
    let check = !episodes.is_empty() && videos.len() > 1;
    let largest = |it: &mut dyn Iterator<Item = usize>| it.max_by_key(|&i| files[i].1);

    videos
        .iter()
        .copied()
        .find(|&i| !want_name.is_empty() && base(i).to_lowercase() == want_name)
        .or_else(|| want_idx.filter(|i| check && videos.contains(i) && is_ep(*i)))
        .or_else(|| if check { largest(&mut videos.iter().copied().filter(|&i| is_ep(i))) } else { None })
        .or_else(|| want_idx.filter(|i| *i < files.len()))
        .or_else(|| largest(&mut videos.iter().copied()))
        .or_else(|| largest(&mut (0..files.len())))
}

/** Lê o começo e o fim do arquivo (o player precisa dos dois) e calcula a "impressão digital" do OpenSubtitles. */
async fn buffer(a: Arc<Active>, gen: u64) {
    let work = async {
        let mut stream = a.handle.clone().stream(a.file).await?;
        let head_len = HEAD.min(a.size);
        let tail_at = a.size.saturating_sub(TAIL);
        let mut sums = 0u64;
        let mut chunk = vec![0u8; 64 * 1024];
        for (from, to) in [(0u64, head_len), (tail_at.max(head_len), a.size)] {
            stream.seek(SeekFrom::Start(from)).await?;
            let mut at = from;
            while at < to {
                let n = stream.read(&mut chunk).await?;
                if n == 0 {
                    break;
                }
                at += n as u64;
                a.have.fetch_add(n as u64, Ordering::SeqCst);
            }
        }
        if a.size >= 131072 {
            let mut block = vec![0u8; 65536];
            for from in [0, a.size - 65536] {
                stream.seek(SeekFrom::Start(from)).await?;
                stream.read_exact(&mut block).await?;
                for w in block.chunks_exact(8) {
                    sums = sums.wrapping_add(u64::from_le_bytes(w.try_into()?));
                }
            }
            let _ = a.video_hash.set(format!("{:016x}", sums.wrapping_add(a.size)));
        }
        a.have.store(u64::MAX, Ordering::SeqCst);
        anyhow_ok()
    };
    tokio::select! {
        r = work => if let Err(e) = r { STATE.lock().await.error = Some(format!("Torrent: {e}")); },
        _ = cancelled(gen) => {}
    }
}

fn anyhow_ok() -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    Ok(())
}

pub async fn status() -> Value {
    let s = STATE.lock().await;
    let mut o = serde_json::Map::new();
    if let Some(e) = &s.error {
        o.insert("error".into(), e.clone().into());
    }
    let Some(a) = s.active.clone() else {
        o.insert("state".into(), if s.pending.is_some() { "metadata" } else { "idle" }.into());
        o.extend([("peers".into(), 0.into()), ("rate".into(), 0.into())]);
        return Value::Object(o);
    };
    let stats = a.handle.stats();
    let (peers, rate) = stats.live.as_ref().map(|l| (l.snapshot.peer_stats.live as u64, (l.download_speed.mbps * 1048576.0) as u64)).unwrap_or((0, 0));
    let need = HEAD.min(a.size) + TAIL.min(a.size.saturating_sub(HEAD.min(a.size)));
    let have = a.have.load(Ordering::SeqCst);
    let ready = have == u64::MAX;
    let port = SESSION.get().map(|s| s.1).unwrap_or(0);
    if let Value::Object(m) = json!({
        "state": if ready { "ready" } else { "buffering" }, "peers": peers, "seeds": peers, "rate": rate,
        "buffer": if ready { 1.0 } else { have as f64 / need.max(1) as f64 },
        "done": stats.progress_bytes, "size": a.size, "name": a.name, "url": url_of(port, &a),
    }) {
        o.extend(m);
    }
    if let Some(h) = a.video_hash.get() {
        o.insert("videoHash".into(), h.clone().into());
        o.insert("videoSize".into(), a.size.into());
    }
    Value::Object(o)
}

/** Com hash, só se for o torrent dele (um pedido antigo não derruba o novo). */
pub async fn stop(hash: Option<&str>) {
    {
        let s = STATE.lock().await;
        if let Some(h) = hash.filter(|h| !h.is_empty()) {
            let current = s.active.as_ref().map(|a| a.hash.clone()).or_else(|| s.pending.clone());
            if current.as_deref() != Some(&h.to_lowercase()) {
                return;
            }
        }
    }
    GENERATION.fetch_add(1, Ordering::SeqCst);
    remove_active().await;
}

async fn remove_active() {
    let old = {
        let mut s = STATE.lock().await;
        s.pending = None;
        s.error = None;
        s.active.take()
    };
    if let (Some(a), Some((session, _))) = (old, SESSION.get()) {
        let _ = session.delete(a.handle.info_hash().into(), true).await;
    }
}

/** O arquivo do torrent ativo, com suporte a Range: a leitura espera as peças chegarem. */
async fn serve(State(()): State<()>, Path((hash, _name)): Path<(String, String)>, headers: HeaderMap) -> Response {
    let Some(a) = STATE.lock().await.active.clone().filter(|a| a.hash == hash) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let range = headers.get(header::RANGE).and_then(|v| v.to_str().ok()).and_then(|v| {
        let (from, to) = v.strip_prefix("bytes=")?.split_once('-')?;
        let from: u64 = from.parse().ok()?;
        Some((from, to.parse::<u64>().ok().unwrap_or(a.size.saturating_sub(1)).min(a.size.saturating_sub(1))))
    });
    let (from, to) = range.unwrap_or((0, a.size.saturating_sub(1)));
    if from >= a.size || to < from {
        return StatusCode::RANGE_NOT_SATISFIABLE.into_response();
    }
    let Ok(mut stream) = a.handle.clone().stream(a.file).await else { return StatusCode::INTERNAL_SERVER_ERROR.into_response() };
    if stream.seek(SeekFrom::Start(from)).await.is_err() {
        return StatusCode::INTERNAL_SERVER_ERROR.into_response();
    }
    let len = to - from + 1;
    let body = Body::from_stream(tokio_util::io::ReaderStream::with_capacity(stream.take(len), 64 * 1024));
    let mut r = Response::builder()
        .status(if range.is_some() { StatusCode::PARTIAL_CONTENT } else { StatusCode::OK })
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CONTENT_LENGTH, len)
        .header(header::CONTENT_TYPE, match a.name.rsplit('.').next().unwrap_or("").to_lowercase().as_str() {
            "mp4" | "m4v" | "mov" => "video/mp4",
            "webm" => "video/webm",
            "mkv" => "video/x-matroska",
            _ => "application/octet-stream",
        });
    if range.is_some() {
        r = r.header(header::CONTENT_RANGE, format!("bytes {from}-{to}/{}", a.size));
    }
    r.body(body).unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn episodio_pelo_nome() {
        assert!(is_episode("Show.S01E05.1080p.mkv", 5, 1));
        assert!(!is_episode("Show.S02E05.mkv", 5, 1));
        assert!(!is_episode("Show.S01E15.mkv", 5, 1));
        assert!(is_episode("[Grupo] Anime - 05 [1080p].mkv", 5, 0));
        assert!(!is_episode("Filme.1080p.mkv", 5, 0));
    }

    #[test]
    fn escolhe_o_arquivo_do_episodio() {
        let files = vec![("P/Show.S01E01.mkv".to_string(), 900), ("P/Show.S01E02.mkv".to_string(), 800), ("P/info.nfo".to_string(), 1)];
        assert_eq!(pick(&files, &json!({ "fileIdx": 0, "episodes": [2], "season": 1 })), Some(1));
        assert_eq!(pick(&files, &json!({})), Some(0));
    }
}
