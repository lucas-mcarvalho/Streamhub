// no Windows, não abre um terminal junto com a janela
#![cfg_attr(windows, windows_subsystem = "windows")]
// Filmes e Séries e Animes para Linux (o nome, o ícone e a interface vêm de TAURI_CONFIG): a mesma interface (React) do app de celular numa janela nativa. O que no Android é feito
// por window.Native (requisições, teste da fonte e torrent) é feito aqui: reqwest, ffprobe e librqbit. O player é da própria janela.
mod convert;
mod media;
mod net;
mod tools;
mod torrent;
mod update;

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
    platform: '__PLATFORM__',
    request: (id, json) => call('native_request', { id, payload: json }),
    play: () => {},
    setTheme: () => {},
    toast,
    openUrl: (url) => call('open_url', { url }),
    version: () => '__VERSION__',
  }
  const back = (e) => { if (!window.__playerOpen && window.__nativeBack) window.__nativeBack(); e.preventDefault() }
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
            "image" => net::image(&args).await,
            "speed" => Ok(net::speed(&args).await),
            "speed.progress" => Ok(net::speed_progress(&args)),
            "torrent.start" => torrent::start(&args).await,
            "torrent.status" => Ok(torrent::status().await),
            "torrent.stop" => {
                torrent::stop(args["hash"].as_str()).await;
                Ok(json!({}))
            }
            "update.download" => update::download(&args).await,
            "update.status" => Ok(update::status()),
            "update.install" => update::install(window.app_handle()),
            "media.url" => media::url(&args).await,
            "media.probe" => convert::probe(&args).await,
            "media.convert" => convert::open(&args).await,
            "media.cues" => Ok(convert::cues(&args)),
            "media.fonts" => convert::fonts(&args).await,
            "media.close" => {
                convert::close();
                Ok(json!({}))
            }
            "subtitle" => media::subtitle(&args).await,
            "fullscreen" => {
                window.set_fullscreen(args["on"].as_bool().unwrap_or(false)).map_err(|e| e.to_string())?;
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
fn open_url(url: String) {
    if url.starts_with("http://") || url.starts_with("https://") {
        #[cfg(not(windows))]
        let _ = std::process::Command::new("xdg-open").arg(url).spawn();
        #[cfg(windows)]
        let _ = std::process::Command::new("rundll32").args(["url.dll,FileProtocolHandler", &url]).spawn();
    }
}

/// A abertura já está desenhada (ou o tempo acabou): a janela aparece.
#[tauri::command]
fn show_window(window: WebviewWindow) {
    if !window.is_visible().unwrap_or(true) {
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn main() {
    // o WebKitGTK vem com o leitor de HLS desligado; sem isso as fontes .m3u8 não tocam no player
    std::env::set_var("WEBKIT_GST_ENABLE_HLS_SUPPORT", "1");
    // alguns drivers de vídeo deixam a janela do WebKitGTK em branco com o renderizador DMA-BUF
    if std::env::var_os("WEBKIT_DISABLE_DMABUF_RENDERER").is_none() {
        std::env::set_var("WEBKIT_DISABLE_DMABUF_RENDERER", "1");
    }
    update::cleanup();
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![native_request, open_url, show_window])
        .setup(|app| {
            tools::init(app.path().app_cache_dir()?.join("ffmpeg"));
            torrent::init(app.path().app_cache_dir()?.join("torrents"));
            let window = WebviewWindowBuilder::new(app, "main", WebviewUrl::App("index.html".into()))
                .title(app.package_info().name.clone())
                .inner_size(1100.0, 780.0)
                .min_inner_size(400.0, 560.0)
                .initialization_script(BRIDGE.replace("__VERSION__", env!("CARGO_PKG_VERSION")).replace("__PLATFORM__", std::env::consts::OS))
                // a janela só mostra o app; links de fora abrem no navegador (openUrl)
                .on_navigation(|url| url.scheme() == "tauri" || url.host_str() == Some("tauri.localhost"));
            // o WebView2 esconde a troca de áudio de um vídeo sem esta opção
            #[cfg(windows)]
            let window = window.additional_browser_args(
                "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection --enable-blink-features=AudioVideoTracks --autoplay-policy=no-user-gesture-required",
            );
            // a janela nasce escondida e na cor da abertura (shared/opening-page.ts), sem o clarão branco do começo
            #[cfg(windows)]
            let window = {
                let (r, g, b) = if app.package_info().name.contains("Animes") { (0x0f, 0x2a, 0x33) } else { (0x1e, 0x1b, 0x4b) };
                window.visible(false).background_color(tauri::window::Color(r, g, b, 255))
            };
            let window = window.build()?;
            // se a página falhar, a janela aparece mesmo assim
            std::thread::spawn(move || {
                std::thread::sleep(std::time::Duration::from_millis(2500));
                show_window(window);
            });
            Ok(())
        })
        .build(tauri::generate_context!())
        .expect("erro ao abrir o app")
        .run(|_, event| {
            // fechar a janela apaga o que o torrent baixou
            if let RunEvent::Exit = event {
                convert::close();
                torrent::cleanup();
            }
        });
}
