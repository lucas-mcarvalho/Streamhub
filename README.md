# StreamHub

Aplicação web para **pesquisar, baixar, organizar e assistir filmes, séries e animes** em um só lugar, numa única tela no estilo dos serviços de streaming, com as abas **Filmes e Séries** e **Animes**.

> O player de listas IPTV virou um projeto separado: **Streamhub-IPTV**.


> Use o StreamHub somente com conteúdo que você tem autorização para obter e reproduzir. O projeto é uma ferramenta de gerenciamento; a responsabilidade pelo conteúdo é de quem a utiliza.

## Sumário

- [Recursos](#recursos)
- [Capturas de tela](#capturas-de-tela)
- [Arquitetura](#arquitetura)
- [Início rápido](#início-rápido)
- [Configuração](#configuração)
- [Armazenamento e Docker](#armazenamento-e-docker)
- [Aceleração de vídeo (GPU)](#aceleração-de-vídeo-gpu)
- [Fluxo de uso](#fluxo-de-uso)
- [API](#api)
- [Desenvolvimento](#desenvolvimento)
- [Solução de problemas](#solução-de-problemas)
- [Limitações conhecidas](#limitações-conhecidas)

## Recursos

**Catálogo**
- Uma única tela no estilo Netflix: destaque em tela cheia, fileiras horizontais e Top 10 numerado, com as abas **Filmes e Séries** e **Animes** no cabeçalho. A biblioteca também separa por aba.
- Filmes e séries pelo **TMDB**; animes pelo **AniList**.
- Capas, sinopse, **nota**, **gêneros**, ano, formato, estúdio, temporadas e episódios.
- Filmes e séries mostram **diretores (ou criadores) e elenco principal** com foto.
- Busca global, filtro por gênero e ordenação (populares, melhor nota, lançamentos, em exibição).

**Indexadores e busca de downloads** (via **Prowlarr**)
- Adicionar, ativar/desativar, testar e remover indexadores pela interface.
- Resultados com resolução, tamanho, seeders, indexador, fonte, codec e idioma inferido do nome.
- Filtros de resolução, áudio, legenda **PT-BR** e **temporada/episódio** (reconhece `S01`, `Season 1`, `Temporada 1`, pacotes `S01-S04`).
- Seeders coloridos (verde, amarelo, vermelho) para escolher releases mais rápidos.

**Downloads** (via **qBittorrent**)
- Escolha do disco e da pasta de destino **a cada download**, com espaço livre e bloqueio por falta de espaço.
- **Seletor de episódios**: em pacotes de temporada, o download pausa assim que a lista de arquivos chega e você marca só o que quer baixar (também disponível depois, pelo botão **Episódios**).
- Progresso em tempo real (SSE), velocidade, tempo estimado, pausar, retomar, cancelar e apagar arquivos.
- **Assistir sem guardar**: o botão **Assistir** de cada resultado da busca toca o vídeo direto do torrent. O qBittorrent baixa o vídeo em ordem (download sequencial, primeira e última peças antes, sem fila), o player abre quando o começo chega (1% do arquivo, entre 4 e 16 MiB) e cada trecho espera as peças dele. Em pacotes, você escolhe o episódio e só ele é baixado. Nada fica salvo: o vídeo não aparece na biblioteca nem em Downloads e é apagado (torrent e arquivos) 10 minutos depois que o player fecha; **Cancelar** na tela de preparação apaga na hora. Clicar em **Baixar** no mesmo torrent o transforma num download normal.

**Armazenamento**
- Raízes autorizadas, pastas registradas por tipo (filme, série, anime, geral) e pasta padrão por tipo.
- Teste de gravação, aviso de pouco espaço e proteção contra *path traversal* e symlinks.

**Biblioteca e player próprio**
- Grade de pôsteres com nota, gêneros e progresso por episódio; painel de detalhes por título; "Continuar assistindo".
- Tela **Ver episódios** por título: grade com capa, número e nome de cada episódio, selo de **Assistido**, progresso, seletor de temporada, busca e ordem; dá para marcar/desmarcar como assistido.
- O player mostra o **número e o título do episódio** em reprodução.
- Player com **troca de faixa de áudio**, **legendas** (PT-BR escolhida automaticamente quando existe), velocidade, tela cheia, atalhos de teclado e **próximo episódio**.
- Em **Configurações do player > Legenda**, use **Adiantar/Atrasar 0,5 s** para sincronizar a legenda. O ajuste fica salvo por episódio neste navegador; **Restaurar sincronização** volta a zero. Legendas simultâneas são exibidas juntas.
- O ícone de **Downloads** mostra em tempo real quantos downloads estão baixando ou aguardando na fila, nos dois modos da interface. Pausados, concluídos, com erro e aguardando escolha de episódios ficam fora do contador.
- **Conversão no servidor (ffmpeg)** para formatos que o navegador não toca, pela **GPU** (Intel/AMD ou NVIDIA) quando disponível e em ritmo limitado para poupar o processador. Veja [Aceleração de vídeo (GPU)](#aceleração-de-vídeo-gpu).
- Exclusão de arquivos pela biblioteca.

**Integrações opcionais**: Sonarr e Radarr (importação), Jellyfin (atualização da biblioteca e "continuar assistindo").

## Capturas de tela

| Filmes & Séries | Animes |
|---|---|
| ![Cinema](docs/screenshots/cinema.jpg) | ![Anime](docs/screenshots/anime.jpg) |
| ![Explorar animes](docs/screenshots/explore-anime.jpg) | ![Página de um anime](docs/screenshots/title-anime.jpg) |
| ![Página de um filme](docs/screenshots/title-movie.jpg) | |

## Arquitetura

```
 Navegador ── React + Vite ──► Spring Boot (API REST + SSE) ──► PostgreSQL
                                   │
        ┌───────────┬──────────────┼───────────────┬──────────────┐
      TMDB      AniList        Prowlarr       qBittorrent     Jellyfin
                              (indexadores)   (downloads)   Sonarr / Radarr
```

Monólito modular em Java 21 (`backend/src/main/java/com/streamhub`):

| Módulo | Responsabilidade |
|---|---|
| `config` | segurança, tratamento de erros, criptografia de credenciais, utilitários |
| `integrations` | clientes de Prowlarr, qBittorrent, Sonarr/Radarr e Jellyfin; resolução das conexões |
| `catalog` | TMDB e AniList, gêneros, elenco, correspondência de pastas com o catálogo |
| `indexer` / `search` | gerenciamento de indexadores e busca de releases |
| `storage` | raízes, locais registrados, validação de caminhos e espaço em disco |
| `download` | envio ao qBittorrent, sincronização e fluxo em tempo real |
| `library` | varredura de arquivos, streaming com `Range`, conversão, legendas e exclusão |

Frontend em `frontend/` (React, TypeScript, Vite, Tailwind, Framer Motion, Lucide).

## Início rápido

**Requisitos:** Docker com Compose. (Para desenvolver sem Docker: Java 21 e Node 22.)

```bash
git clone https://github.com/lucas-mcarvalho/Streamhub.git
cd Streamhub
./scripts/setup.sh            # Linux/WSL: prepara tudo e sobe os contêineres
```

O `setup.sh` pode ser executado de novo a qualquer momento. Ele:
- cria o `.env` a partir do `.env.example` (com `APP_SECRET` aleatório) e ajusta `PUID`/`PGID` ao seu usuário;
- encontra o HD externo com pastas `Animes`/`Series`/`Filmes` (em `/mnt/X` no WSL, `/run/media/$USER` ou `/media/$USER`) e o define em `EXTRA_STORAGE`; para escolher outro, rode `./scripts/setup.sh /caminho/do/hd`;
- cria `data/`, `media/` e `disks/` com o dono certo (se o Docker criá-las, ficam como root e o Jellyfin não grava);
- deixa a montagem `/` compartilhada, exigida pelo volume `/disks` (no WSL, também em `/etc/wsl.conf` para os próximos boots);
- grava o login do qBittorrent com `QBIT_USER`/`QBIT_PASSWORD` e libera o acesso pela porta 8081;
- sobe os contêineres e mostra o endereço para abrir no celular.

Edite `TMDB_API_KEY` e as senhas no `.env` antes de usar de verdade. Sem o script: `cp .env.example .env`, `mkdir -p media data disks` e `docker compose up -d --build`.

Acesse **http://localhost:5173** e entre com `APP_ADMIN_USER` / `APP_ADMIN_PASSWORD` (padrão `admin` / `admin`; **troque em produção**).

| Serviço | URL | Observação |
|---|---|---|
| StreamHub | http://localhost:5173 | interface |
| API | http://localhost:8080 | REST + SSE |
| Prowlarr | http://localhost:9696 | crie o usuário na primeira vez |
| Sonarr | http://localhost:8989 | opcional |
| Radarr | http://localhost:7878 | opcional |
| qBittorrent | http://localhost:8081 | `QBIT_USER` / `QBIT_PASSWORD` (gravados pelo `setup.sh`) |
| Jellyfin | http://localhost:8096 | opcional; exige o assistente inicial |

**Primeiros passos dentro do app**
1. Em **Configurações**, informe a chave do TMDB (grátis em [themoviedb.org/settings/api](https://www.themoviedb.org/settings/api)). Animes funcionam sem chave.
2. Em **Configurações > Indexadores**, adicione ao menos um indexador.
3. Em **Armazenamento**, confira as pastas de destino. Na primeira execução, o backend registra sozinho as pastas `Animes`, `Series`/`Séries` e `Filmes`/`Movies` encontradas até dois níveis abaixo de `/media`, `/hd1` e `/disks`.
4. Abra um título, use **Buscar downloads** e clique em **Baixar**.

## App para Android TV

O app em `android-tv/` mostra a mesma interface na TV, adaptada ao controle remoto. O servidor continua sendo o PC: o app só encontra o StreamHub na rede e o abre.

- **Instalar:** compile com `cd android-tv && ./gradlew assembleRelease` (gera `app/build/outputs/apk/release/app-release.apk`), copie para um pendrive e instale na TV por um gerenciador de arquivos (permita "fontes desconhecidas").
- **Conexão:** na primeira vez, o app varre a rede da TV procurando a porta 5173 e confirma em `/api/system/status`. O endereço fica salvo; se o IP do PC mudar, ele procura de novo sozinho. Também dá para digitar o IP. Para trocar de servidor, use o botão **Menu** do controle ou **Configurações > Trocar servidor**.
- **Controle remoto:** as setas andam entre os itens, **OK** abre e **Voltar** volta uma tela. No player, com os controles escondidos: ←/→ = ±10 s, OK = pausar, ↑/↓ = mostrar os controles; as teclas de mídia do controle também funcionam.
- O login fica salvo na TV. Para testar o modo TV no navegador do PC, abra `http://localhost:5173/?tv=1` (e `?tv=0` para desligar).

## Configuração

Todas as variáveis ficam no arquivo `.env` (modelo em `.env.example`).

| Variável | Padrão | Descrição |
|---|---|---|
| `APP_ADMIN_USER` / `APP_ADMIN_PASSWORD` | `admin` / `admin` | login da interface |
| `APP_SECRET` | `troque-este-segredo` | cifra as credenciais salvas e assina os tokens de reprodução |
| `DB_NAME` / `DB_USER` / `DB_PASSWORD` | `streamhub` | banco PostgreSQL |
| `MEDIA_ROOT` | `./media` | pasta do host montada em `/media` em todos os serviços |
| `DATA_ROOT` | `./data` | configuração persistente dos serviços |
| `EXTRA_STORAGE` | `./media` | disco extra (ex.: HD externo) montado em `/hd1` em todos os serviços |
| `PUID` / `PGID` | `1000` | usuário que executa os contêineres (`id -u` / `id -g`) |
| `TMDB_API_KEY` | vazio | chave v3 ou token v4 do TMDB |
| `QBIT_USER` / `QBIT_PASSWORD` | `admin` / `adminadmin` | acesso ao qBittorrent |
| `JELLYFIN_API_KEY` | vazio | chave criada no painel do Jellyfin |
| `JELLYFIN_PUBLIC_URL` | `http://localhost:8096` | endereço do Jellyfin visto pelo navegador |
| `ARR_IMPORT_ON_COMPLETE` | `false` | se `true`, Sonarr/Radarr importam (copiando) ao concluir |

Variáveis avançadas do backend: `STORAGE_ALLOWED_ROOTS` (padrão `/media`), `STORAGE_MIN_FREE_GB` (aviso de pouco espaço) e `QBIT_PATH_MAP` (`/prefixo_backend=/prefixo_qbit`).

As credenciais das integrações também podem ser editadas em **Configurações**; ficam **cifradas** (AES-GCM) no banco. As chaves de API de Prowlarr, Sonarr e Radarr são lidas automaticamente do `config.xml` (volume `DATA_ROOT` montado em `/integrations`).

## Armazenamento e Docker

- Todos os contêineres montam `MEDIA_ROOT` em **`/media`**, então o caminho enviado ao qBittorrent é o mesmo visto pelo backend, Sonarr, Radarr e Jellyfin.
- O backend só aceita pastas dentro de `STORAGE_ALLOWED_ROOTS`. Os destinos são guardados como **local registrado + caminho relativo validado**, nunca como caminho bruto enviado pelo navegador.
- Os discos exibidos são os do **servidor** que roda o backend, não os do dispositivo que abre o site.
- **HD externo:** monte o disco no computador, defina `EXTRA_STORAGE` no `.env` (ex.: `EXTRA_STORAGE=/run/media/usuario/MEUHD`) e rode `docker compose up -d`. Ele aparece como `/hd1` (já autorizado em `STORAGE_ALLOWED_ROOTS`); registre as pastas em **Armazenamento**. Monte o HD **antes** de iniciar o Docker e evite mover pastas com download ativo.
- **Biblioteca por fora:** vídeos copiados manualmente para uma pasta registrada (`Nome do Título (Ano)/Titulo.S01E01.mkv`) aparecem sozinhos na biblioteca.
- **Windows:** aponte `MEDIA_ROOT` para algo como `D:/Midia`; discos extras entram como volumes adicionais.

## Aceleração de vídeo (GPU)

Vídeos que o navegador não reproduz direto (por exemplo, HEVC/x265 10 bits, comum em animes) são convertidos para H.264 pelo servidor enquanto você assiste. O StreamHub testa o que existe no computador ao iniciar e escolhe sozinho, nesta ordem:

| Computador | Conversão | Uso do processador |
|---|---|---|
| GPU integrada Intel (7ª geração ou mais nova) ou AMD Ryzen | VAAPI | muito baixo |
| GPU NVIDIA | NVENC | baixo |
| Sem GPU disponível para o Docker | processador (libx264) | médio |

Em todos os casos, a conversão entrega os primeiros 30 segundos o mais rápido possível e depois segue só 1,5× à frente da reprodução, sem ocupar o processador inteiro. Se a GPU não decodificar o formato de um arquivo, o processador decodifica e a GPU só codifica.

Sem configuração extra, o Docker não dá acesso à GPU, e a conversão usa o processador. Para ativar, acrescente ao `.env`:

**GPU integrada Intel ou AMD** (Linux):

```bash
COMPOSE_FILE=docker-compose.yml:docker-compose.gpu.yml
RENDER_GID=987   # o número do seu sistema: getent group render | cut -d: -f3
```

**GPU NVIDIA** (requer o [NVIDIA Container Toolkit](https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/install-guide.html)):

```bash
COMPOSE_FILE=docker-compose.yml:docker-compose.nvidia.yml
```

Depois rode `docker compose up -d --build`. Em **Configurações > Reprodução** aparece a opção em uso, com o botão **Detectar GPU novamente** e a opção de desligar a aceleração. Em notebooks com as duas GPUs, prefira a integrada: ela costuma ser mais rápida para isso e gasta menos energia.

No Windows e no macOS (Docker Desktop), a GPU integrada não fica acessível ao Docker. No Windows, a NVIDIA funciona via WSL2 com o arquivo `docker-compose.nvidia.yml`; nos demais casos, a conversão usa o processador.

## Velocidade dos downloads

A velocidade depende principalmente dos **seeders** do release. Para baixar mais rápido:

1. Escolha releases com mais seeders (a coluna fica verde a partir de 20).
2. **Abra a porta `6881` (TCP e UDP) no roteador** apontando para o computador que roda o Docker; o compose já a expõe e o qBittorrent escuta nela.
3. Indexadores privados costumam ter swarms bem maiores que os públicos.

## Acesso pelo celular

Na mesma rede Wi-Fi, abra `http://IP-DO-COMPUTADOR:5173` no navegador do celular (o `setup.sh` mostra o endereço). Se não abrir, libere a porta (`sudo ufw allow 5173/tcp`) e confira se o roteador/repetidor não isola os aparelhos.

**Windows com WSL:** por padrão o WSL só expõe as portas para o próprio PC. Rode uma vez, no PowerShell **como administrador**:

```powershell
powershell -ExecutionPolicy Bypass -File \\wsl.localhost\<distro>\<caminho>\Streamhub\scripts\setup-windows.ps1
```

O script ativa a rede espelhada do WSL (`networkingMode=mirrored` no `%USERPROFILE%\.wslconfig`), libera as portas 5173, 8096 e 6881 no firewall do Windows e do Hyper-V **apenas em redes privadas** e reinicia o WSL. A rede do Windows precisa estar marcada como **Privada**. Troque a senha padrão (`APP_ADMIN_PASSWORD`) e ajuste `JELLYFIN_PUBLIC_URL` para o IP do computador.

O qBittorrent do compose vem sem limite de velocidade, com DHT/PEX/LSD ativos e conexões ampliadas (`2000` no total, `300` por torrent).

## Fluxo de uso

1. **Catálogo** (TMDB/AniList) → página do título, com nota, gêneros, elenco e temporadas.
2. **Buscar downloads** consulta o Prowlarr; filtre por resolução, áudio, legenda PT-BR e temporada.
3. **Baixar** → escolha o local e a subpasta; o backend valida o espaço e envia ao qBittorrent com o `savepath`. Em pacotes, deixe marcada a opção **Escolher quais episódios baixar** e selecione os arquivos na página **Downloads**.
4. **Downloads** acompanha o progresso em tempo real. Ao concluir, o Jellyfin é atualizado e, se habilitado, o Sonarr/Radarr importam copiando o arquivo (o original no destino escolhido é preservado).
5. **Minha biblioteca** lista os arquivos; clique em um episódio para assistir no player próprio.

## API

Autenticação HTTP Basic. Principais grupos de rotas:

| Rota | Descrição |
|---|---|
| `GET /api/catalog/home?mode=anime\|cinema` | seções da tela inicial |
| `GET /api/catalog/discover` | exploração com gênero, ordenação e paginação |
| `GET /api/catalog/title/{fonte}/{tipo}/{id}` | detalhes, temporadas, diretores e elenco |
| `GET /api/search/releases` | busca nos indexadores |
| `GET/POST /api/indexers` | gerenciamento de indexadores |
| `GET/POST /api/storage/...` | raízes, pastas registradas, teste e padrão |
| `POST /api/downloads` · `GET /api/downloads/stream` | iniciar download · progresso (SSE) |
| `GET/POST /api/downloads/{id}/files` | listar arquivos do torrent e escolher quais baixar |
| `GET /api/library` · `POST /api/library/delete` | arquivos e exclusão |
| `GET /api/library/stream/{id}[/transcode\|/subtitle/{n}]` | reprodução com token assinado |

## Desenvolvimento

```bash
# backend (Java 21)
cd backend && ./mvnw test
./mvnw spring-boot:run            # precisa do PostgreSQL (suba só o `postgres` do compose)

# frontend (Node 22)
cd frontend && npm install && npm run dev
```

O frontend em desenvolvimento encaminha `/api` para `http://localhost:8080` (variável `API_URL`). As migrações do banco ficam em `backend/src/main/resources/db/migration`.

## Solução de problemas

| Sintoma | Causa provável |
|---|---|
| Home sem filmes e séries | chave do TMDB ausente ou inválida |
| "Nenhum indexador ativo" | adicione um indexador em Configurações |
| `429 Too Many Requests` do AniList | limite de requisições; o servidor mantém cache de 10 min, aguarde um instante |
| Erro 400 ao adicionar indexador | o site do indexador pode estar fora do ar ou exigir login; a mensagem do Prowlarr é exibida |
| qBittorrent "usuário ou senha inválidos" | rode `./scripts/setup.sh` (grava a senha do `.env`) ou ajuste `QBIT_USER`/`QBIT_PASSWORD` em Configurações |
| Contêiner com "not a shared or slave mount" | rode `./scripts/setup.sh` (deixa a montagem `/` compartilhada) |
| Biblioteca vazia com o HD conectado | `EXTRA_STORAGE` aponta para outro lugar ou o HD não tem pasta registrada em Armazenamento |
| Sem permissão de gravação | confira `PUID`/`PGID` e o dono das pastas `media/` e `data/` |
| Download lento | poucos seeders no release; veja [Velocidade dos downloads](#velocidade-dos-downloads) |
| Vídeo sem som ou não toca | áudio/vídeo incompatível: o player converte no servidor; se persistir, use o Jellyfin |

## Limitações conhecidas

- **Assistir** depende do torrent: com poucos seeders demora a começar. O qBittorrent não deixa escolher a ordem das peças pela API, então pular para um trecho que ainda não baixou espera o download chegar lá, e com muitos peers lentos o começo do vídeo pode demorar a ficar contínuo. A prévia da barra de tempo só aparece depois que o vídeo terminou de baixar; legendas embutidas são recarregadas conforme o vídeo baixa.
- O idioma exibido nos resultados é **inferido do nome** do release e não é garantido; as faixas reais aparecem no player.
- Legendas em formato de imagem não são suportadas no player.
- Pacotes que vêm como **um único arquivo** (temporada inteira em um MKV) não podem ser divididos pelo seletor de episódios.
- Autenticação com um único administrador.
- O progresso de reprodução fica salvo no navegador.
- Elenco e diretores vêm do TMDB; animes não exibem elenco.
- Não testado no Windows.

### Addons de anime no navegado

Em **Configurações → Addons de anime**, cole o link HTTPS ou stremio:// que termina em /manifest.json. O teste consulta o manifesto e verifica o recurso stream, os tipos e os identificadores. Não garante disponibilidade de um episódio. Só use serviços confiáveis e conteúdo autorizado. Links configurados podem conter tokens e são armazenados no localStorage deste navegador. Não compartilhe o perfil com outras pessoas.

Em um título do AniList, escolha **Assistir online**. Informe o episódio e use **Buscar** ou os botões de avanço. Os filtros usam o texto das fontes. A resolução indicada na lista vem do anúncio. Durante a reprodução, as dimensões vêm do vídeo decodificado e podem mudar com a qualidade adaptativa. Isso não detecta upscale.

- As consultas saem do navegador em paralelo, sem as credenciais da API do StreamHub. O servidor do addon precisa aceitar CORS. Para Kitsu e IMDb, o navegador consulta o ani.zip com o ID do AniList. Mapeamentos ficam em memória por uma hora e fontes por 90 segundos. O limite por requisição é 6,5 segundos.
- Links HTTPS diretos usam os controles do navegador. Playlists .m3u8 usam HLS nativo ou hls.js. Não há proxy de cabeçalhos, transcodificação ou histórico para links diretos.
- Torrents com infoHash v1 usam o fluxo temporário do qBittorrent, com fileIdx quando disponível. A descoberta usa DHT e rastreadores públicos reconhecidos quando fornecidos pelo addon. O tamanho pode ser desconhecido antes de receber os metadados.


Em **Assistir online**, o player procura legendas por IMDb, temporada e episódio via OpenSubtitles v3. Uma faixa identificada como brasileira pode ser ativada automaticamente na ausência de uma faixa interna identificada como PT-BR. Português genérico fica disponível para escolha. Em **Legenda**, também é possível importar SRT e VTT em UTF-8 e ajustar o tempo. A busca não bloqueia o vídeo. Os horários da legenda podem divergir entre versões.

A reprodução temporária de pacotes prioriza somente o arquivo escolhido. Para MKV, o player pode começar sem esperar pela última peça. Os demais formatos continuam aguardando o índice final. A medição de preparação começa após o cadastro do torrent e termina no primeiro evento de reprodução.
