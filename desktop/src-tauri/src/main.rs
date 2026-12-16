// Filmes e Séries para Linux: a mesma interface (React) do app de celular numa janela nativa. O que no Android é feito
// por window.Native (requisições, teste da fonte, torrent e player) é feito aqui: reqwest, ffprobe, librqbit e mpv.
mod net;
mod player;
mod torrent;

use serde_json::{json, Value};
use tauri::{Manager, RunEvent, WebviewUrl, WebviewWindow, WebviewWindowBuilder};

/** Roda antes da página: cria o window.Native que o app web espera e os atalhos de "voltar". */
const BRIDGE: &str = r#"
(() => {
  const call = (cmd, args) => window.__TAURI_INTERNALS__.invoke(cmd, args)
  const toast = (message) => {
    const el = document.createElement('div')
    el.textContent = message
    el.style.cssText = 'position:fixed;left:50%;bottom:90px;transform:translateX(-50%);z-index:99999;background:#222;color:#fff;padding:10px 16px;border-radius:999px;font-size:14px'
    document.body.appendChild(el)
    setTimeout(() => el.remove(), 2600)
  }
  window.Native = {
    platform: 'linux',
    request: (id, json) => call('native_request', { id, payload: json }),
    play: (json) => call('play', { payload: json }).catch((e) => toast(String(e))),
    setTheme: () => {},
    toast,
    openUrl: (url) => call('open_url', { url }),
    version: () => '__VERSION__',
  }
  const back = (e) => { if (window.__nativeBack) window.__nativeBack(); e.preventDefault() }
  window.addEventListener('keydown', (e) => {
    const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName ?? '')
    if ((e.altKey && e.key === 'ArrowLeft') || (e.key === 'Escape' && !typing)) back(e)
  })
  window.addEventListener('mouseup', (e) => { if (e.button === 3) back(e) })
})()
"#;

#[tauri::command]
async fn native_request(window: WebviewWindow, id: String, payload: String) {
    let result: Result<Value, String> = async {
        let args: Value = serde_json::from_str(&payload).map_err(|e| e.to_string())?;
        match args["op"].as_str().unwrap_or("") {
            "http" => net::http(&args).await,
            "speed" => Ok(net::speed(&args).await),
            "torrent.start" => torrent::start(&args).await,
            "torrent.status" => Ok(torrent::status().await),
            "torrent.stop" => {
                torrent::stop(args["hash"].as_str()).await;
                Ok(json!({}))
            }
            _ => Err("Operação desconhecida".into()),
        }
    }
    .await;
    let (ok, data) = match result {
        Ok(v) => (true, v.to_string()),
        Err(e) => (false, e),
    };
    // Value::to_string gera um literal de texto válido em JavaScript
    let _ = window.eval(&format!(
        "window.__nativeDone && window.__nativeDone({}, {ok}, {})",
        Value::from(id),
        Value::from(data)
    ));
}

#[tauri::command]
async fn play(window: WebviewWindow, payload: String) -> Result<(), String> {
    let args: Value = serde_json::from_str(&payload).map_err(|e| e.to_string())?;
    player::play(window, args).await
}

#[tauri::command]
fn open_url(url: String) {
    if url.starts_with("http://") || url.starts_with("https://") {
        let _ = std::process::Command::new("xdg-open").arg(url).spawn();
    }
}

fn main() {
    // alguns drivers de vídeo deixam a janela do WebKitGTK em branco com o renderizador DMA-BUF
    if std::env::var_os("WEBKIT_DISABLE_DMABUF_RENDERER").is_none() {
        std::env::set_var("WEBKIT_DISABLE_DMABUF_RENDERER", "1");
    }
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![native_request, play, open_url])
        .setup(|app| {
            torrent::init(app.path().app_cache_dir()?.join("torrents"));
            WebviewWindowBuilder::new(app, "main", WebviewUrl::App("index.html".into()))
                .title("Filmes e Séries")
                .inner_size(1100.0, 780.0)
                .min_inner_size(400.0, 560.0)
                .initialization_script(BRIDGE.replace("__VERSION__", env!("CARGO_PKG_VERSION")))
                // a janela só mostra o app; links de fora abrem no navegador (openUrl)
                .on_navigation(|url| url.scheme() == "tauri" || url.host_str() == Some("tauri.localhost"))
                .build()?;
            Ok(())
        })
        .build(tauri::generate_context!())
        .expect("erro ao abrir o app")
        .run(|_, event| {
            // fechar a janela fecha o player e apaga o que o torrent baixou
            if let RunEvent::Exit = event {
                player::kill();
                torrent::cleanup();
            }
        });
}
