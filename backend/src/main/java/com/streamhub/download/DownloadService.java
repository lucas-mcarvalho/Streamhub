package com.streamhub.download;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.streamhub.config.ApiException;
import com.streamhub.config.J;
import com.streamhub.integrations.ArrClient;
import com.streamhub.integrations.IntegrationService;
import com.streamhub.integrations.JellyfinClient;
import com.streamhub.integrations.ProwlarrClient;
import com.streamhub.integrations.QbitClient;
import com.streamhub.integrations.Svc;
import com.streamhub.library.LibraryService;
import com.streamhub.storage.StorageLocation;
import com.streamhub.storage.StorageService;

@Service
public class DownloadService {
    private static final Logger log = LoggerFactory.getLogger(DownloadService.class);
    private static final Set<String> ACTIVE = Set.of("QUEUED", "DOWNLOADING", "PAUSED", "SELECTING");

    public record StartRequest(String title, String kind, String catalogRef, String indexer, String magnetUrl,
                               String downloadUrl, long sizeBytes, Long locationId, String relativePath,
                               Boolean chooseFiles, Boolean watchOnly) {}

    public record FileEntry(int index, String name, long size, double progress, boolean selected) {}

    /** Vídeo dentro do torrent, com temporada e episódio deduzidos do nome. */
    public record WatchFile(int index, String name, long size, Integer season, Integer episode, double progress) {}

    /**
     * Andamento de "assistir enquanto baixa". {@code phase}: METADATA (esperando o torrent informar os arquivos),
     * CHOOSE (o torrent tem vários episódios: escolha um), BUFFERING (baixando o começo do vídeo), READY (já dá para
     * tocar; {@code fileId} abre o player) ou ERROR.
     */
    public record WatchStatus(String phase, String message, List<WatchFile> files, Integer fileIndex, String fileId,
                              String fileName, long fileSize, long buffered, long needed, double fileProgress,
                              long dlSpeed, Integer seeds, Integer peers) {
        static WatchStatus simple(String phase, String message, long speed, Integer seeds, Integer peers) {
            return new WatchStatus(phase, message, List.of(), null, null, null, 0, 0, 0, 0, speed, seeds, peers);
        }
    }

    private static final java.util.regex.Pattern VIDEO_FILE = java.util.regex.Pattern.compile("(?i).+\\.(mkv|mp4|m4v|avi|mov|webm|ts|wmv)$");
    /** Um por cento, entre 4 e 16 MiB. A leitura continua protegida por peça. */
    static long bufferNeeded(long size) {
        return Math.min(size, Math.max(4L << 20, Math.min(16L << 20, size / 100)));
    }

    private final DownloadRepository repo;
    private final StorageService storage;
    private final QbitClient qbit;
    private final ProwlarrClient prowlarr;
    private final ArrClient arr;
    private final JellyfinClient jellyfin;
    private final IntegrationService integrations;
    private final LibraryService library;
    private final TorrentPieces pieces;
    private final String pathMap;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private String lastSnapshot = "";

    public DownloadService(DownloadRepository repo, StorageService storage, QbitClient qbit, ProwlarrClient prowlarr,
                           ArrClient arr, JellyfinClient jellyfin, IntegrationService integrations,
                           LibraryService library, TorrentPieces pieces,
                           @Value("${streamhub.storage.qbit-path-map}") String pathMap) {
        this.repo = repo;
        this.storage = storage;
        this.qbit = qbit;
        this.prowlarr = prowlarr;
        this.arr = arr;
        this.jellyfin = jellyfin;
        this.integrations = integrations;
        this.library = library;
        this.pieces = pieces;
        this.pathMap = pathMap;
    }

    /** Converte o caminho do backend para o caminho visto pelo qBittorrent (formato "prefixoBackend=prefixoQbit"). */
    String toQbitPath(Path p) {
        String s = p.toString();
        if (pathMap != null && pathMap.contains("=")) {
            String[] kv = pathMap.split("=", 2);
            if (s.startsWith(kv[0])) return kv[1] + s.substring(kv[0].length()).replace('\\', '/');
        }
        return s;
    }

    private String validateSource(StartRequest r) {
        // 1) magnet de verdade
        for (String u : new String[] {r.magnetUrl(), r.downloadUrl()}) {
            if (u != null && u.startsWith("magnet:?")) return u;
        }
        // 2) link servido pelo próprio Prowlarr. Alguns indexadores (ex.: Nyaa.si) devolvem esse link no campo "magnet".
        // Só endereços do Prowlarr configurado são aceitos, para o qBittorrent não virar um proxy (SSRF).
        String base = prowlarr.baseUrl().replaceAll("/+$", "") + "/";
        boolean sawHttp = false;
        for (String u : new String[] {r.downloadUrl(), r.magnetUrl()}) {
            if (u == null || !(u.startsWith("http://") || u.startsWith("https://"))) continue;
            sawHttp = true;
            if (u.startsWith(base)) return u;
        }
        if (sawHttp) throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_SOURCE", "URL de download não pertence ao Prowlarr configurado");
        throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_SOURCE", "Este resultado não tem magnet nem link de download");
    }

    public DownloadView start(StartRequest r) {
        if (r.title() == null || r.title().isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Título obrigatório");
        String kind = r.kind() == null ? "MOVIE" : r.kind().toUpperCase();
        String source = validateSource(r);
        StorageLocation loc = storage.pick(r.locationId(), kind);
        storage.requireOnline(loc);
        Path dest = storage.resolveDestination(loc, r.relativePath());
        try {
            Files.createDirectories(dest);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NO_PERMISSION", "Não foi possível criar a pasta de destino: " + e.getMessage());
        }
        if (!Files.isWritable(dest)) throw new ApiException(HttpStatus.FORBIDDEN, "NO_PERMISSION", "Sem permissão de gravação no destino");
        storage.requireSpace(dest, r.sizeBytes());

        // o qBittorrent ignora em silêncio um torrent que já existe; nesse caso reaproveita o que já está lá
        String infoHash = TorrentHash.of(source);
        if (infoHash != null) {
            Map<String, Object> existing = qbit.info().stream()
                .filter(t -> infoHash.equalsIgnoreCase(J.str(t.get("hash")))).findFirst().orElse(null);
            if (existing != null) return reuse(r, kind, source, loc, dest, infoHash);
        }

        Download d = new Download();
        d.setTitle(r.title());
        d.setKind(kind);
        d.setCatalogRef(r.catalogRef());
        d.setIndexer(r.indexer());
        d.setSourceUrl(source);
        d.setLocationId(loc.getId());
        d.setRelativePath(r.relativePath() == null ? "" : r.relativePath());
        d.setSavePath(dest.toString());
        d.setSizeBytes(r.sizeBytes());
        d.setTag("pending");
        d.setWatchOnly(Boolean.TRUE.equals(r.watchOnly()));
        // só para assistir: espera a escolha do vídeo, que então baixa em ordem
        d.setAwaitingSelection(Boolean.TRUE.equals(r.chooseFiles()) || d.isWatchOnly());
        d = repo.save(d);
        d.setTag("sh-" + d.getId());
        try {
            qbit.add(source, toQbitPath(dest), d.getTag(), "streamhub-" + kind.toLowerCase());
        } catch (RuntimeException e) {
            repo.delete(d);
            throw e;
        }
        d = repo.save(d);
        publish();
        return DownloadView.of(d);
    }

    /** O torrent já está no qBittorrent: reabre o download existente (ou adota o torrent órfão) em vez de duplicar. */
    private DownloadView reuse(StartRequest r, String kind, String source, StorageLocation loc, Path dest, String hash) {
        Download d = repo.findAll().stream().filter(x -> hash.equalsIgnoreCase(x.getHash())).findFirst().orElse(null);
        if (d == null) {
            d = new Download();
            d.setTitle(r.title());
            d.setKind(kind);
            d.setCatalogRef(r.catalogRef());
            d.setIndexer(r.indexer());
            d.setSourceUrl(source);
            d.setLocationId(loc.getId());
            d.setRelativePath(r.relativePath() == null ? "" : r.relativePath());
            d.setSavePath(dest.toString());
            d.setSizeBytes(r.sizeBytes());
            d.setTag("pending");
            d = repo.save(d);
            d.setTag("sh-" + d.getId());
            d.setHash(hash);
            qbit.addTags(hash, d.getTag());
        }
        // "Baixar" um torrent que estava só para assistir: passa a ser um download de verdade (não é mais apagado).
        // O contrário não vale: assistir um download existente nunca o apaga.
        if (!Boolean.TRUE.equals(r.watchOnly())) d.setWatchOnly(false);
        boolean choose = Boolean.TRUE.equals(r.chooseFiles()) || Boolean.TRUE.equals(r.watchOnly());
        d.setErrorMessage(null);
        d.setCompletedAt(null);
        currentDestination(d);
        if (choose) {
            qbit.pause(hash);
            d.setStatus("SELECTING");
            d.setAwaitingSelection(false);
        } else {
            List<Integer> all = new java.util.ArrayList<>();
            for (int i = 0; i < qbit.files(hash).size(); i++) all.add(i);
            qbit.setFilePriority(hash, all, 1);
            qbit.resume(hash);
            d.setStatus("DOWNLOADING");
        }
        d.setDlSpeed(0);
        d.setEtaSeconds(null);
        d = repo.save(d);
        publish();
        return DownloadView.of(d);
    }

    /**
     * Destino atual do download. Se o disco foi remontado com outro nome, o caminho guardado ficou velho:
     * recalcula pelo local registrado e avisa o qBittorrent, para o espaço e os arquivos serem os do disco certo.
     */
    private Path currentDestination(Download d) {
        if (d.getLocationId() == null) return Path.of(d.getSavePath());
        StorageLocation loc = storage.get(d.getLocationId());
        storage.requireOnline(loc);
        Path dest = storage.resolveDestination(loc, d.getRelativePath());
        if (!dest.toString().equals(d.getSavePath())) {
            if (d.getHash() != null) {
                qbit.setLocation(d.getHash(), toQbitPath(dest));   // ao retomar, o qBittorrent confere os arquivos no lugar novo
            }
            d.setSavePath(dest.toString());
            repo.save(d);
        }
        return dest;
    }

    /** Downloads de verdade; os que são só para assistir ficam de fora. */
    public List<DownloadView> list() {
        return repo.findAllByOrderByCreatedAtDesc().stream().filter(d -> !d.isWatchOnly()).map(DownloadView::of).toList();
    }

    private Download get(long id) {
        return repo.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_DOWNLOAD", "Download não encontrado"));
    }

    private String hashOf(Download d) {
        if (d.getHash() != null) return d.getHash();
        throw new ApiException(HttpStatus.CONFLICT, "NOT_READY", "O qBittorrent ainda não registrou este download");
    }

    public List<FileEntry> files(long id) {
        Download d = get(id);
        String hash = hashOf(d);
        List<Map<String, Object>> raw = qbit.files(hash);
        if (raw == null || raw.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "NO_METADATA", "Os metadados do torrent ainda não chegaram. Tente em instantes.");
        }
        List<FileEntry> out = new java.util.ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Map<String, Object> f = raw.get(i);
            Integer idx = J.integer(f.get("index"));
            Long prio = J.lng(f.get("priority"));
            out.add(new FileEntry(idx == null ? i : idx, J.str(f.get("name")), J.lng(f.get("size")) == null ? 0 : J.lng(f.get("size")),
                J.dbl(f.get("progress")) == null ? 0 : J.dbl(f.get("progress")), prio == null || prio > 0));
        }
        return out;
    }

    /** Baixa só os arquivos escolhidos; os demais ficam com prioridade 0. */
    public void selectFiles(long id, List<Integer> selected) {
        Download d = get(id);
        String hash = hashOf(d);
        if (selected == null || selected.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NOTHING_SELECTED", "Selecione ao menos um arquivo");
        }
        List<FileEntry> all = files(id);
        long need = all.stream().filter(f -> selected.contains(f.index())).mapToLong(f -> (long) (f.size() * (1 - f.progress()))).sum();
        storage.requireSpace(currentDestination(d), need);
        List<Integer> skip = all.stream().map(FileEntry::index).filter(i -> !selected.contains(i)).toList();
        qbit.setFilePriority(hash, selected, 1);
        qbit.setFilePriority(hash, skip, 0);
        // inclui COMPLETED: marcar mais episódios de um download já concluído volta a baixar
        if (Set.of("SELECTING", "PAUSED", "COMPLETED").contains(d.getStatus()) && !selected.isEmpty()) {
            qbit.resume(hash);
            d.setStatus("DOWNLOADING");
            d.setCompletedAt(null);
            repo.save(d);
        }
        publish();
    }

    // ---------- assistir enquanto baixa ----------

    /**
     * Assistir um vídeo do torrent enquanto ele baixa. Sem {@code file}, escolhe sozinho quando dá (um só vídeo, ou o
     * episódio pedido); senão devolve a lista para escolher. O vídeo escolhido passa a baixar em ordem, do começo.
     */
    // Encontra o magnet assim que o qBittorrent devolver a tag, sem esperar o ciclo de dois segundos.
    private synchronized Download refreshWatch(long id) {
        Download d = get(id);
        if (d.getHash() == null && d.isWatchOnly() && !"ERROR".equals(d.getStatus())) {
            applyTorrent(d, qbit.info());
        }
        return d;
    }

    public WatchStatus watch(long id, Integer file, Integer season, Integer episode) {
        Download d = get(id);
        if (d.getHash() == null) d = refreshWatch(id);
        if (d.getSavePath() != null) pieces.touch(Path.of(d.getSavePath()));   // a tela de preparação está aberta
        if ("ERROR".equals(d.getStatus())) {
            return WatchStatus.simple("ERROR", d.getErrorMessage() == null ? "O download falhou" : d.getErrorMessage(), 0, null, null);
        }
        if (d.getHash() == null) return WatchStatus.simple("METADATA", "Conectando ao torrent…", 0, null, null);
        Map<String, Object> t = qbit.info(d.getHash());
        if (t == null) return WatchStatus.simple("ERROR", "O torrent não está mais no qBittorrent", 0, null, null);
        long speed = J.lng(t.get("dlspeed")) == null ? 0 : J.lng(t.get("dlspeed"));
        Integer seeds = J.integer(t.get("num_seeds")), peers = J.integer(t.get("num_leechs"));
        List<Map<String, Object>> raw = qbit.files(d.getHash());
        if (raw == null || raw.isEmpty()) {
            return WatchStatus.simple("METADATA", "Buscando as informações do torrent…", speed, seeds, peers);
        }
        List<WatchFile> videos = videoFiles(raw);
        if (videos.isEmpty()) return WatchStatus.simple("ERROR", "Este torrent não tem nenhum arquivo de vídeo", speed, seeds, peers);
        Integer chosen = file != null ? file : autoPick(videos, season, episode);
        if (chosen == null) {
            return new WatchStatus("CHOOSE", "Escolha o episódio", videos, null, null, null, 0, 0, 0, 0, speed, seeds, peers);
        }
        int idx = chosen;
        WatchFile wf = videos.stream().filter(v -> v.index() == idx).findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "BAD_FILE", "Esse vídeo não existe no torrent"));
        Integer prio = raw.stream().filter(f -> Integer.valueOf(idx).equals(J.integer(f.get("index"))))
            .map(f -> J.integer(f.get("priority"))).findFirst().orElse(null);
        boolean stopped = d.isAwaitingSelection() || Set.of("SELECTING", "PAUSED").contains(d.getStatus());
        List<Integer> demote = otherFiles(raw, idx, d.isWatchOnly());
        if (stopped || !demote.isEmpty() || (wf.progress() < 1.0 && (prio == null || prio != STREAM_PRIORITY))) {
            prepareStream(id, idx, demote);
        }

        Path abs = Path.of(d.getSavePath()).resolve(wf.name()).normalize();
        String fileId = null;
        if (Files.isRegularFile(abs) && d.getLocationId() != null) {
            try {
                fileId = library.idFor(d.getLocationId(), abs);
            } catch (ApiException ignored) {
                // o local de download foi removido da lista: não dá para abrir no player
            }
        }
        long needed = bufferNeeded(wf.size());
        long buffered = wf.size();
        boolean tail = true;
        if (wf.progress() < 1.0) {
            var span = pieces.spanOf(d.getHash(), wf.name());
            if (span.isPresent()) {
                buffered = pieces.contiguous(span.get(), 0);
                tail = TorrentPieces.canStartSequentially(abs) || pieces.tailReady(span.get());
            } else {
                buffered = 0;
                tail = false;
            }
        }
        boolean ready = fileId != null && (wf.progress() >= 1.0 || (buffered >= needed && tail));
        String msg = ready ? "Pronto para assistir" : fileId == null && wf.progress() >= 1.0 ? "O arquivo não foi encontrado no disco"
            : buffered >= needed && !tail ? "Aguardando o índice no fim do vídeo…" : "Baixando o começo do vídeo…";
        return new WatchStatus(ready ? "READY" : "BUFFERING", msg, videos, idx, ready ? fileId : null, wf.name(), wf.size(),
            buffered, needed, wf.progress(), speed, seeds, peers);
    }

    // Em pacotes temporários até arquivos com prioridade normal competem com o episódio escolhido.
    // Em downloads permanentes mantemos a seleção original do usuário.
    static List<Integer> otherFiles(List<Map<String, Object>> raw, int chosen, boolean temporary) {
        return raw.stream().filter(f -> {
            Integer p = J.integer(f.get("priority"));
            return p != null && (temporary ? p > 0 : p == STREAM_PRIORITY);
        }).filter(f -> temporary || J.dbl(f.get("progress")) == null || J.dbl(f.get("progress")) < 1.0)
          .map(f -> J.integer(f.get("index"))).filter(i -> i != null && i != chosen).toList();
    }

    static List<WatchFile> videoFiles(List<Map<String, Object>> raw) {
        List<WatchFile> out = new java.util.ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Map<String, Object> f = raw.get(i);
            String name = J.str(f.get("name"));
            if (name == null || !VIDEO_FILE.matcher(name).matches()) continue;
            Integer idx = J.integer(f.get("index"));
            LibraryService.EpisodeRef ref = LibraryService.episodeRef(name.replace('\\', '/'));
            out.add(new WatchFile(idx == null ? i : idx, name, J.lng(f.get("size")) == null ? 0 : J.lng(f.get("size")),
                ref.season(), ref.episode(), J.dbl(f.get("progress")) == null ? 0 : J.dbl(f.get("progress"))));
        }
        out.sort(java.util.Comparator.<WatchFile>comparingInt(w -> w.season() == null ? 0 : w.season())
            .thenComparingInt(w -> w.episode() == null ? Integer.MAX_VALUE : w.episode())
            .thenComparing(WatchFile::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** Um só vídeo (ou um muito maior que os outros, como episódio + amostra), ou o único com o episódio pedido. */
    static Integer autoPick(List<WatchFile> videos, Integer season, Integer episode) {
        if (videos.size() == 1) return videos.get(0).index();
        if (episode != null) {
            List<WatchFile> m = videos.stream().filter(v -> episode.equals(v.episode())
                && (season == null || v.season() == null || season.equals(v.season()))).toList();
            if (m.size() == 1) return m.get(0).index();
        }
        List<WatchFile> bySize = videos.stream().sorted(java.util.Comparator.comparingLong(WatchFile::size).reversed()).toList();
        if (bySize.get(0).size() > 5 * bySize.get(1).size()) return bySize.get(0).index();
        return null;
    }

    /**
     * Prioridade do vídeo assistido. Não é a 7: no modo sequencial o libtorrent baixa as peças de prioridade 7 antes de
     * todas e fora de ordem (é o que a opção "primeira e última peça" usa para o cabeçalho e o índice do vídeo).
     */
    static final int STREAM_PRIORITY = 6;

    /** O vídeo escolhido passa a baixar em ordem e sem esperar na fila; o torrent volta a baixar. */
    private synchronized void prepareStream(long id, int index, List<Integer> demote) {
        Download d = get(id);
        d.setAwaitingSelection(false);   // sem isso a sincronização zeraria as prioridades e pausaria o torrent
        qbit.setFilePriority(d.getHash(), demote, 0);
        qbit.setFilePriority(d.getHash(), List.of(index), STREAM_PRIORITY);
        qbit.resume(d.getHash());
        qbit.enableStreaming(d.getHash());   // depois do resume, que desligaria o "forçar início"
        d.setStatus("DOWNLOADING");
        d.setCompletedAt(null);
        d.setErrorMessage(null);
        repo.save(d);
        publish();
    }

    // ---------- limpeza do que era só para assistir ----------

    /** Quanto tempo depois de o player fechar o vídeo "só para assistir" é apagado (pausar ou recarregar não perde). */
    static final long WATCH_GRACE_MS = 10 * 60_000L;
    private final List<Path> emptyDirs = new CopyOnWriteArrayList<>();

    /** Cancelar na tela de preparação: apaga na hora, mas só se o download era só para assistir. */
    public void cancelWatch(long id) {
        Download d = get(id);
        if (!d.isWatchOnly()) return;
        discard(d);
    }

    @Scheduled(fixedDelay = 60_000)
    void cleanupWatchOnly() {
        for (Path dir : emptyDirs) {
            removeIfEmpty(dir);
            emptyDirs.remove(dir);
        }
        long now = System.currentTimeMillis();
        for (Download d : repo.findByWatchOnlyTrue()) {
            long created = d.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            long last = Math.max(created, d.getSavePath() == null ? 0 : pieces.lastAccess(Path.of(d.getSavePath())));
            if (now - last < WATCH_GRACE_MS) continue;
            try {
                discard(d);
            } catch (RuntimeException e) {
                log.warn("Não foi possível apagar o vídeo assistido {}: {}", d.getTitle(), e.getMessage());
            }
        }
    }

    /** Remove o torrent e os arquivos dele; a pasta criada para ele sai depois, se ficar vazia. */
    private void discard(Download d) {
        log.info("Apagando o vídeo que era só para assistir: {}", d.getTitle());
        remove(d.getId(), true);
        if (d.getSavePath() != null) {
            Path save = Path.of(d.getSavePath());
            pieces.forget(save);
            emptyDirs.add(save);   // o qBittorrent apaga os arquivos em segundo plano: confere na próxima volta
        }
    }

    /** Apaga a pasta e as subpastas vazias, sem nunca apagar a raiz de um local registrado. */
    private void removeIfEmpty(Path dir) {
        try {
            if (!Files.isDirectory(dir)) return;
            boolean isRoot = storage.all().stream().anyMatch(l -> Path.of(l.getPath()).toAbsolutePath().normalize()
                .equals(dir.toAbsolutePath().normalize()));
            if (isRoot) return;
            try (var walk = Files.walk(dir)) {
                List<Path> all = walk.sorted(java.util.Comparator.reverseOrder()).toList();
                if (all.stream().anyMatch(Files::isRegularFile)) return;
                for (Path p : all) Files.deleteIfExists(p);
            }
        } catch (Exception e) {
            log.debug("Pasta {} não removida: {}", dir, e.getMessage());
        }
    }

    public void pause(long id) {
        Download d = get(id);
        qbit.pause(hashOf(d));
        d.setStatus("PAUSED");
        repo.save(d);
        publish();
    }

    public void resume(long id) {
        Download d = get(id);
        currentDestination(d);
        qbit.resume(hashOf(d));
        d.setStatus("DOWNLOADING");
        repo.save(d);
        publish();
    }

    public void remove(long id, boolean deleteFiles) {
        Download d = get(id);
        String hash = d.getHash();
        if (hash == null) hash = qbit.info().stream().filter(t -> hasTag(t, d.getTag())).map(t -> J.str(t.get("hash"))).findFirst().orElse(null);
        if (hash != null) {
            try {
                qbit.delete(hash, deleteFiles);
            } catch (RuntimeException e) {
                log.warn("Falha ao remover torrent {} no qBittorrent: {}", hash, e.getMessage());
                throw e;
            }
        }
        repo.delete(d);
        publish();
    }

    private static boolean hasTag(Map<String, Object> t, String tag) {
        String tags = J.str(t.get("tags"));
        if (tags == null) return false;
        for (String s : tags.split(",")) if (s.trim().equals(tag)) return true;
        return false;
    }

    private static String mapState(String s, double progress) {
        return switch (s == null ? "" : s) {
            case "error", "missingFiles" -> "ERROR";
            case "pausedDL", "stoppedDL" -> "PAUSED";
            case "queuedDL", "checkingUP", "checkingDL", "checkingResumeData" -> "QUEUED";   // verificando arquivos
            case "pausedUP", "stoppedUP", "uploading", "stalledUP", "queuedUP", "forcedUP" ->
                progress >= 1.0 ? "COMPLETED" : "PAUSED";
            default -> "DOWNLOADING";
        };
    }

    @Scheduled(fixedDelay = 2000)
    public synchronized void sync() {
        List<Download> active = repo.findByStatusIn(ACTIVE);
        List<Download> done = repo.findByStatusIn(List.of("COMPLETED")).stream().filter(x -> x.getHash() != null).toList();
        if ((!active.isEmpty() || !done.isEmpty()) && integrations.isConfigured(Svc.QBITTORRENT)) {
            try {
                List<Map<String, Object>> torrents = qbit.info();
                for (Download d : active) applyTorrent(d, torrents);
                for (Download d : done) reactivateIfDownloading(d, torrents);
            } catch (Exception e) {
                log.debug("Sincronização com qBittorrent falhou: {}", e.getMessage());
            }
        }
        publish();
    }

    /** Um download concluído cujo torrent voltou a baixar (episódios adicionados depois) volta a ser acompanhado. */
    private void reactivateIfDownloading(Download d, List<Map<String, Object>> torrents) {
        Map<String, Object> t = torrents.stream().filter(x -> hasTag(x, d.getTag())).findFirst().orElse(null);
        if (t == null) return;
        String state = J.str(t.get("state"));
        double progress = J.dbl(t.get("progress")) == null ? 0 : J.dbl(t.get("progress"));
        boolean downloading = Set.of("downloading", "stalledDL", "forcedDL", "metaDL", "forcedMetaDL", "queuedDL", "allocating").contains(state);
        if (downloading && progress < 1.0) {
            d.setStatus("DOWNLOADING");
            d.setCompletedAt(null);
            repo.save(d);
            applyTorrent(d, torrents);
        }
    }

    private void applyTorrent(Download d, List<Map<String, Object>> torrents) {
        Map<String, Object> t = torrents.stream().filter(x -> hasTag(x, d.getTag())).findFirst().orElse(null);
        if (t == null) {
            if (d.getHash() != null || d.getCreatedAt().isBefore(LocalDateTime.now().minusSeconds(90))) {
                d.setStatus("ERROR");
                d.setErrorMessage("Torrent não encontrado no qBittorrent (removido, rejeitado ou já existente com outro nome)");
                repo.save(d);
            }
            return;
        }
        double progress = J.dbl(t.get("progress")) == null ? 0 : J.dbl(t.get("progress"));
        String prev = d.getStatus();
        d.setHash(J.str(t.get("hash")));
        d.setProgress(progress);
        d.setDownloadedBytes(J.lng(t.get("downloaded")) == null ? 0 : J.lng(t.get("downloaded")));
        long total = J.lng(t.get("size")) == null ? 0 : J.lng(t.get("size"));
        if (total > 0) d.setSizeBytes(total);
        d.setDlSpeed(J.lng(t.get("dlspeed")) == null ? 0 : J.lng(t.get("dlspeed")));
        d.setUpSpeed(J.lng(t.get("upspeed")) == null ? 0 : J.lng(t.get("upspeed")));
        Long eta = J.lng(t.get("eta"));
        d.setEtaSeconds(eta == null || eta >= 8640000 ? null : eta);
        d.setContentPath(J.str(t.get("content_path")));
        String state = J.str(t.get("state"));
        if (d.isAwaitingSelection() && total > 0 && !"metaDL".equals(state) && !"forcedMetaDL".equals(state)) {
            // metadados prontos: zera as prioridades e pausa, para o usuário escolher os arquivos
            try {
                List<Integer> all = new java.util.ArrayList<>();
                List<Map<String, Object>> fs = qbit.files(d.getHash());
                for (int i = 0; i < fs.size(); i++) all.add(i);
                qbit.setFilePriority(d.getHash(), all, 0);
                qbit.pause(d.getHash());
                d.setAwaitingSelection(false);
                d.setStatus("SELECTING");
                d.setDlSpeed(0);
                d.setEtaSeconds(null);
                repo.save(d);
            } catch (RuntimeException e) {
                log.warn("Falha ao preparar a seleção de arquivos do download {}: {}", d.getId(), e.getMessage());
            }
            return;
        }
        if ("SELECTING".equals(prev)) {
            repo.save(d);
            return;
        }
        String status = mapState(state, progress);
        d.setStatus(status);
        if (status.equals("ERROR")) d.setErrorMessage("Erro reportado pelo qBittorrent (" + t.get("state") + ")");
        if (status.equals("COMPLETED") && !prev.equals("COMPLETED")) {
            d.setCompletedAt(LocalDateTime.now());
            d.setDlSpeed(0);
            d.setEtaSeconds(0L);
            repo.save(d);
            onCompleted(d);
            return;
        }
        repo.save(d);
    }

    /** Pós-processamento opcional; falhas são registradas, sem afetar o download. */
    private void onCompleted(Download d) {
        log.info("Download {} concluído: {}", d.getId(), d.getTitle());
        if (d.isWatchOnly()) return;   // só para assistir: nada de importar nem avisar o Jellyfin
        if (integrations.arrImportOnComplete() && d.getContentPath() != null && !d.getKind().equals("ANIME")) {
            Svc svc = d.getKind().equals("MOVIE") ? Svc.RADARR : Svc.SONARR;
            runQuietly(() -> arr.scanImport(svc, d.getContentPath()), svc.label());
        } else if (integrations.arrImportOnComplete() && d.getContentPath() != null) {
            runQuietly(() -> arr.scanImport(Svc.SONARR, d.getContentPath()), "Sonarr");
        }
        if (integrations.isConfigured(Svc.JELLYFIN)) runQuietly(jellyfin::refreshLibrary, "Jellyfin");
    }

    private void runQuietly(Runnable r, String name) {
        try {
            r.run();
        } catch (Exception e) {
            log.warn("Pós-processamento em {} falhou: {}", name, e.getMessage());
        }
    }

    // ---------- tempo real (SSE) ----------

    public SseEmitter subscribe() {
        SseEmitter em = new SseEmitter(0L);
        emitters.add(em);
        em.onCompletion(() -> emitters.remove(em));
        em.onTimeout(() -> emitters.remove(em));
        em.onError(e -> emitters.remove(em));
        try {
            em.send(SseEmitter.event().name("downloads").data(list()));
        } catch (Exception e) {
            emitters.remove(em);
        }
        return em;
    }

    private void publish() {
        if (emitters.isEmpty()) return;
        List<DownloadView> views = list();
        String snapshot = views.toString();
        if (snapshot.equals(lastSnapshot)) return;
        lastSnapshot = snapshot;
        for (SseEmitter em : emitters) {
            try {
                em.send(SseEmitter.event().name("downloads").data(views));
            } catch (Exception e) {
                emitters.remove(em);
            }
        }
    }

    @Scheduled(fixedDelay = 15000)
    void heartbeat() {
        for (SseEmitter em : emitters) {
            try {
                em.send(SseEmitter.event().comment("ping"));
            } catch (Exception e) {
                emitters.remove(em);
            }
        }
    }
}
