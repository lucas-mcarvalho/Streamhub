//! Onde estão o ffmpeg e o ffprobe. No Linux são os do sistema; no Windows vêm dentro do próprio programa (uma versão
//! mínima, feita por desktop/Dockerfile.ffmpeg) e são extraídos na primeira vez para a pasta de cache do app.
use std::path::PathBuf;
use std::sync::OnceLock;

static DIR: OnceLock<PathBuf> = OnceLock::new();

pub fn init(dir: PathBuf) {
    let _ = DIR.set(dir);
}

/** Comando pronto para receber os argumentos ({@code name}: "ffmpeg" ou "ffprobe"). */
pub async fn command(name: &'static str) -> Result<tokio::process::Command, String> {
    let mut cmd = tokio::process::Command::new(path(name).await?);
    #[cfg(windows)]
    cmd.creation_flags(0x0800_0000); // sem janela de terminal piscando
    cmd.kill_on_drop(true).stdin(std::process::Stdio::null());
    Ok(cmd)
}

#[cfg(not(windows))]
async fn path(name: &'static str) -> Result<PathBuf, String> {
    Ok(PathBuf::from(name))
}

#[cfg(windows)]
async fn path(name: &'static str) -> Result<PathBuf, String> {
    static READY: tokio::sync::OnceCell<()> = tokio::sync::OnceCell::const_new();
    const FILES: [(&str, &[u8]); 2] =
        [("ffmpeg", include_bytes!("../ffmpeg/ffmpeg.exe.gz")), ("ffprobe", include_bytes!("../ffmpeg/ffprobe.exe.gz"))];
    let dir = DIR.get().ok_or("Pasta de cache indisponível")?;
    READY
        .get_or_try_init(|| async {
            tokio::task::spawn_blocking(move || FILES.iter().try_for_each(|(name, gz)| extract(&dir.join(format!("{name}.exe")), gz)))
                .await
                .map_err(|e| e.to_string())?
                .map_err(|e| format!("Não deu para preparar o conversor de vídeo: {e}"))
        })
        .await?;
    Ok(dir.join(format!("{name}.exe")))
}

/** Grava o arquivo se o que está na pasta for diferente (outra versão, ou uma gravação interrompida). */
#[cfg(any(windows, test))]
fn extract(target: &std::path::Path, gz: &[u8]) -> std::io::Result<()> {
    use std::io::Read;
    let mut data = Vec::new();
    flate2::read::GzDecoder::new(gz).read_to_end(&mut data)?;
    if std::fs::read(target).is_ok_and(|now| now == data) {
        return Ok(());
    }
    if let Some(dir) = target.parent() {
        std::fs::create_dir_all(dir)?;
    }
    let part = target.with_extension("part");
    std::fs::write(&part, &data)?;
    std::fs::rename(&part, target)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn extrai_e_conserta_arquivo_incompleto() {
        let dir = std::env::temp_dir().join(format!("tools-{}", std::process::id()));
        let mut gz = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::fast());
        gz.write_all(b"programa").unwrap();
        let gz = gz.finish().unwrap();
        let file = dir.join("x.exe");
        extract(&file, &gz).unwrap();
        std::fs::write(&file, b"prog").unwrap();
        extract(&file, &gz).unwrap();
        assert_eq!(std::fs::read(&file).unwrap(), b"programa");
        let _ = std::fs::remove_dir_all(dir);
    }
}
