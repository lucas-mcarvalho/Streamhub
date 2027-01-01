# StreamHub

Aplicação web para **pesquisar, baixar, organizar e assistir filmes, séries e animes** em um só lugar, numa única tela no estilo dos serviços de streaming, com as abas **Filmes e Séries** e **Animes**.

> O player de listas IPTV virou um projeto separado: **Streamhub-IPTV**.


> Use o StreamHub somente com conteúdo que você tem autorização para obter e reproduzir. O projeto é uma ferramenta de gerenciamento; a responsabilidade pelo conteúdo é de quem a utiliza.

## Sumário

- [Recursos](#recursos)
- [Capturas de tela](#capturas-de-tela)
- [Arquitetura](#arquitetura)
- [Início rápido](#início-rápido)
- [App de anime para celular](#app-de-anime-para-celular)
- [App de filmes e séries para celular](#app-de-filmes-e-séries-para-celular)
- [StreamHub TV (filmes, séries e animes na TV)](#streamhub-tv-filmes-séries-e-animes-na-tv)
- [Dados dos apps Android](#dados-dos-apps-android)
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
- Busca de anime também nas **fontes de filmes e séries** (The Pirate Bay, YTS, 1337x…), que costumam pôr animes em Filmes ou TV; dá para desligar na própria busca e procurar só nos sites de anime. Em **Configurações > Indexadores** há uma lista dessas fontes para adicionar com um clique.
- Sites protegidos pelo Cloudflare entram pelo **FlareSolverr**: ao adicionar ou testar um indexador bloqueado, o StreamHub cadastra o FlareSolverr no Prowlarr e liga o indexador a ele.
- Resultados com resolução, tamanho, seeders, indexador, fonte, codec e idioma inferido do nome.
- Filtros de resolução, áudio, legenda **PT-BR** e **temporada/episódio** (reconhece `S01`, `Season 1`, `Temporada 1`, pacotes `S01-S04`).
- Releases **multi-legendas** de anime são reconhecidos pelo nome ("Multi-Subs" do ToonsHub, "[Multiple Subtitle]"/"[MultiSub]" do Erai-raws, "MSubs" do VARYG). Quando o nome lista `POR-BR`, o resultado já aparece como **Legenda PT-BR**. Esses releases costumam trazer as legendas oficiais da Crunchyroll, quase sempre com português do Brasil (o SubsPlease só traz inglês).
- Seeders coloridos (verde, amarelo, vermelho) para escolher releases mais rápidos.

**Downloads** (via **qBittorrent**)
- Escolha do disco e da pasta de destino **a cada download**, com espaço livre e bloqueio por falta de espaço.
- **Seletor de episódios**: em pacotes de temporada, o download pausa assim que a lista de arquivos chega e você marca só o que quer baixar (também disponível depois, pelo botão **Episódios**).
- Progresso em tempo real (SSE), velocidade, tempo estimado, pausar, retomar, cancelar e apagar arquivos.
- **Assistir sem guardar**: o botão **Assistir** de cada resultado da busca toca o vídeo direto do torrent. O qBittorrent baixa o vídeo em ordem (download sequencial, primeira e última peças antes, sem fila), o player abre quando o começo chega (1% do arquivo, entre 4 e 16 MiB) e cada trecho espera as peças dele. Em pacotes, você escolhe o episódio e só ele é baixado. Nada fica salvo: o vídeo não aparece na biblioteca nem em Downloads e é apagado (torrent e arquivos) 10 minutos depois que o player fecha; **Cancelar** na tela de preparação apaga na hora. Clicar em **Baixar** no mesmo torrent o transforma num download normal.

**Addons (como no Stremio e no Nuvio)**
- Tela **Addons** com três abas: **Explorar** (fileiras e busca nos catálogos dos addons), **Meus addons** (instalar pelo endereço do manifest, `https://…/manifest.json` ou `stremio://…`, ativar/desativar, mudar a ordem, atualizar, abrir a configuração e remover) e **Descobrir** (a lista oficial e da comunidade publicada pelo Stremio, com instalação em um clique).
- O endereço de cada addon fica **cifrado** no banco, porque addons configurados costumam trazer chaves (debrid) no endereço. As URLs das fontes também não chegam ao navegador.
- Na página de qualquer filme, série ou anime há a seção **Assistir pelos addons**. O servidor converte o id do TMDB/AniList para o que cada addon aceita (IMDb `tt…:T:E`, `tmdb:`, Kitsu `kitsu:ID:EP` com numeração contínua em animes, `anilist:`). Títulos abertos pelos catálogos dos addons usam os metadados do próprio addon (Cinemeta etc.).
- **Filmes e séries em PT-BR e Full HD:** um Torrentio configurado com os sites brasileiros (Comando, BluDV, Mico-Leão: lançamentos dual áudio) e os gerais, com português primeiro e sem CAM/SCR, 480p ou qualidade desconhecida. Ele serve também para anime, porque inclui os sites de anime:
  `https://torrentio.strem.fun/providers=yts,eztv,1337x,thepiratebay,torrentgalaxy,comando,bludv,micoleaodublado,nyaasi,animetosho,tokyotosho,anidex%7Clanguage=portuguese%7Csort=qualitysize%7Cqualityfilter=480p,other,scr,cam,unknown/manifest.json`.
  Para links diretos dublados, addons brasileiros que geram um endereço pessoal (como o FrostStream) são instalados colando esse endereço em **Meus addons**. Na ordem **Recomendadas**, o 1080p vem antes do 4K, que pesa 15–60 GB por filme e nem todo aparelho toca.
- Fontes **diretas (HTTP)** tocam no player do StreamHub passando pelo servidor: proxy com Range ou conversão pelo ffmpeg/GPU quando o navegador não toca o formato. Valem os cabeçalhos exigidos pela fonte. Legendas dos addons de legenda (OpenSubtitles etc.) entram na lista do player, com PT-BR primeiro. Fontes de **torrent** seguem o fluxo de *Assistir sem guardar* pelo qBittorrent, já no arquivo do episódio indicado pelo addon.
- **Baixar dublado**: gera um MKV pronto para a TV, com o áudio em português já sincronizado como faixa principal, o original como segunda faixa e as legendas do vídeo.
  - Nas fontes diretas, o botão **Baixar dublado** baixa a imagem da fonte escolhida e usa a dublagem de outra. Se o episódio já está na biblioteca, **Adicionar dublagem** faz o mesmo com o arquivo que você tem, sem alterar o original (o novo leva `[Dublado]` no nome). Para um torrent, baixe o episódio normalmente e depois adicione a dublagem.
  - A imagem e o áudio original são copiados sem perda; a dublagem vira AAC 192 kb/s. O alinhamento é o mesmo do **Dublado sync** do player, inclusive com trechos a mais ou a menos no meio, e o StreamHub se recusa a gravar quando não tem certeza da sincronia.
  - O andamento fica em **Downloads**. Um episódio é preparado por vez; se o servidor reiniciar, é preciso pedir de novo.
- **Verificação antes de tocar**: ao clicar em Assistir, o StreamHub testa a fonte e mostra:
  - **Estabilidade**: *estável*, *com ressalvas*, *instável* ou *fora do ar*. Compara a velocidade medida com a taxa de bits do vídeo e conta as paradas durante o teste; também mede o tempo de resposta e se dá para pular trechos.
  - **Qualidade real do vídeo**, analisada pelo ffprobe: resolução, codec, HDR/Dolby Vision, fps, taxa de bits, áudio e legendas embutidas. A nota de qualidade (*alta*, *boa*, *média* ou *baixa*) considera a compressão, e o StreamHub avisa quando o addon anuncia uma resolução diferente da real.
  - Em torrents, a avaliação usa os seeders informados. Durante o carregamento, a tela compara a velocidade do torrent com a que o vídeo precisa.

**Armazenamento**
- Raízes autorizadas, pastas registradas por tipo (filme, série, anime, geral) e pasta padrão por tipo.
- Teste de gravação, aviso de pouco espaço e proteção contra *path traversal* e symlinks.

**Biblioteca e player próprio**
- Grade de pôsteres com nota, gêneros e progresso por episódio; painel de detalhes por título; "Continuar assistindo".
- Tela **Ver episódios** por título: grade com capa, número e nome de cada episódio, selo de **Assistido**, progresso, seletor de temporada, busca e ordem; dá para marcar/desmarcar como assistido.
- O player mostra o **número e o título do episódio** em reprodução.
- Player com **troca de faixa de áudio**, **legendas** (PT-BR escolhida automaticamente quando existe), velocidade, tela cheia, atalhos de teclado e **próximo episódio**.
- **Legendas em português pelos addons de legenda**: quando o vídeo não tem legenda em português (caso comum nos animes do Nyaa, que vêm só com inglês), o player avisa e oferece **Usar a melhor** ou **Ver opções**. A busca também fica em **Configurações do player > Legenda > Buscar legendas em português**.
  - O StreamHub identifica o título e o episódio pela pasta e pelo nome do arquivo, incluindo a numeração contínua de anime ("Show - 64.mkv"), e consulta os addons de legenda instalados. Eles recebem os ids do IMDb, Kitsu e AniList, além do hash do arquivo (OpenSubtitles). As legendas feitas para o mesmo release do vídeo aparecem primeiro.
  - A legenda baixada é convertida para WebVTT, com a codificação corrigida (Windows-1252 e texto convertido duas vezes, como "tambÃ©m"), e **sincronizada automaticamente**: o StreamHub compara os tempos das falas com a legenda embutida no vídeo (a faixa em inglês) e corrige o atraso e a diferença de velocidade entre 23,976, 24 e 25 fps. Se as falas não coincidirem o bastante, a legenda fica como veio e o player avisa.
  - As legendas baixadas ficam guardadas no banco, ligadas ao arquivo, e aparecem na lista de legendas como "Baixada · {addon}". **Remover legendas baixadas** apaga todas as de um vídeo. As de vídeos que não existem mais são apagadas todo dia.
  - Instale pelo menos um addon de legendas em **Addons > Descobrir**. O **OpenSubtitles v3** funciona sem configuração. Para anime, o **SubSource**, o **SubDL** e o **OpenSubtitles PRO** têm mais legendas em PT-BR, mas pedem uma configuração (idioma e, em alguns, uma chave grátis criada no site): abra **Configurar**, gere o endereço e instale-o colando em **Meus addons**.
- Em **Configurações do player > Legenda**, use **Adiantar/Atrasar 0,5 s** para sincronizar a legenda. O ajuste fica salvo por episódio neste navegador; **Restaurar sincronização** volta a zero. Legendas simultâneas são exibidas juntas.
- O ícone de **Downloads** mostra em tempo real quantos downloads estão baixando ou aguardando na fila, nos dois modos da interface. Pausados, concluídos, com erro e aguardando escolha de episódios ficam fora do contador.
- **Conversão no servidor (ffmpeg)** para formatos que o navegador não toca, pela **GPU** (Intel/AMD ou NVIDIA) quando disponível e em ritmo limitado para poupar o processador. Veja [Aceleração de vídeo (GPU)](#aceleração-de-vídeo-gpu).
- Exclusão de arquivos pela biblioteca.

**Integrações opcionais**: Sonarr e Radarr (importação), Jellyfin (atualização da biblioteca e "continuar assistindo").

## Capturas de tela

### Web

| Filmes e Séries | Animes |
|---|---|
| ![Início de Filmes e Séries](docs/screenshots/cinema.jpg) | ![Início de Animes](docs/screenshots/anime.jpg) |
| ![Página de um filme](docs/screenshots/title-movie.jpg) | ![Página de um anime](docs/screenshots/title-anime.jpg) |
| | ![Explorar animes](docs/screenshots/explore-anime.jpg) |

### Celular

| Animes | Página do anime | Filmes e Séries | Página do filme |
|---|---|---|---|
| ![Início do app Animes](docs/screenshots/celular-animes.jpg) | ![Página de um anime no app](docs/screenshots/celular-animes-titulo.jpg) | ![Início do app Filmes e Séries](docs/screenshots/celular-filmes.jpg) | ![Página de um filme no app](docs/screenshots/celular-filmes-titulo.jpg) |

### TV

| Início | Página do título |
|---|---|
| ![Início do StreamHub TV](docs/screenshots/tv-inicio.jpg) | ![Página de um título no StreamHub TV](docs/screenshots/tv-titulo.jpg) |

## Arquitetura

```
 Navegador ── React + Vite ──► Spring Boot (API REST + SSE) ──► PostgreSQL
                                   │
        ┌───────────┬──────────────┼───────────────┬──────────────┐
      TMDB      AniList        Prowlarr       qBittorrent     Jellyfin
                              (indexadores)   (downloads)   Sonarr / Radarr
```

Monólito modular em Java 21, dividido em módulos Maven (`backend/`):

| Módulo | Pacotes | Responsabilidade |
|---|---|---|
| `core` | `config`, `storage`, `release`, `integrations` (ajustes) | segurança, erros, criptografia, locais de armazenamento, interpretação de nomes de release e as interfaces `PartialFiles`, `DownloadedRefs` e `ServiceCheck` que ligam os módulos |
| `streaming` | `addon`, `catalog`, `subtitle`, `library` | addons Stremio, catálogo (TMDB/AniList), legendas, biblioteca e streaming com `Range` (Jellyfin e TMDB também ficam aqui) |
| `downloads` | `download`, `indexer`, `search` | indexadores (Prowlarr), busca de torrents, qBittorrent, Sonarr/Radarr e assistir enquanto baixa |
| `app` | `StreamhubApplication` | junta tudo: aplicação, `application.yml` e migrações do banco |

Dependências: `core` ← `streaming` ← `downloads` ← `app`. O `streaming` não conhece o `downloads`; ele usa as interfaces do `core`, então funciona (como catálogo de addons) mesmo sem o módulo de downloads.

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

## App de anime para celular

`anime-app/` (React) + `android-anime/` (Kotlin) geram o **StreamHub Anime**, um APK **independente**: não precisa do servidor, nem do PC ligado. Só anime: links diretos dos addons e torrents tocados no próprio celular, sem guardar nada.

- **Gerar o APK:** `./scripts/build-anime-apk.sh` (só precisa de Docker). Sai em `android-anime/dist/StreamHub-Anime.apk`. Copie para o celular e instale, permitindo "fontes desconhecidas".
- **Chave de assinatura:** a primeira compilação cria `android-anime/keystore/` e `android-anime/keystore.properties`. Os dois ficam fora do git. **Guarde uma cópia**: sem essa chave, o Android não aceita instalar uma versão nova por cima da antiga.
- **Como funciona:**
  - O catálogo, os episódios e as temporadas vêm do AniList e do ani.zip. Ao tocar num episódio, o app consulta os addons instalados em paralelo, direto do celular.
  - Os addons de ids próprios, como o AnimesFHD, são achados pelo nome e pelo ano.
  - Addons que vêm instalados: AnimesFHD, Nika, Animes BR, **Nyaa Anime BR** (o app gera o token dele em cada aparelho), **AniScraper** (Nyaa na hora), **Torrentio** filtrado para anime, Anime Kitsu e OpenSubtitles. Os que uma versão nova passa a indicar entram sozinhos uma vez; os que a pessoa remove não voltam.
  - A fonte escolhida passa por um teste: velocidade, tempo de resposta e salto no vídeo, além da resolução e da taxa de bits reais comparadas com o anúncio.
  - O vídeo toca no player nativo (ExoPlayer), que tem:
    - legendas sempre procuradas, como na web: pelos ids do episódio e pelo arquivo (nome e, no torrent, o hash do OpenSubtitles), com as feitas para a mesma versão do vídeo primeiro. O servidor local do app converte para WebVTT, corrige a codificação (Windows-1252 e "tambÃ©m") e tira as marcações do ASS/SRT. Sem nenhuma em português, o player avisa;
    - pular abertura pelo AniSkip e próximo episódio;
    - toque duplo para ±10 s, gestos de brilho e volume;
    - imagem em imagem (picture-in-picture).
- **Capa e fundo em tela cheia:** na página do título, tocar na capa ou na imagem de fundo abre a imagem inteira. Pinça ou dois toques ampliam; arrastar para baixo, tocar fora, o X ou o voltar fecham. Só no celular (`ImageViewer.tsx`, igual nos dois apps).
- **Personalização:** tema escuro, preto (AMOLED), claro ou automático, e 8 cores de destaque. O **Guia** dentro do app explica cada parte.
- **Torrents no celular** (libtorrent4j): o app baixa só o arquivo do episódio, em ordem, priorizando o trecho que o player está lendo (e o fim do arquivo, onde fica o índice do MKV/MP4). O player lê por um servidor HTTP local (`127.0.0.1`) com suporte a Range, então avançar o vídeo funciona. Antes de abrir, a tela mostra conexões e velocidade; ao fechar o player, o torrent sai e o arquivo é apagado. Um torrent por vez, em `cache/torrents`. Dá para desligar em **Mais → Reprodução → Fontes de torrent**.
- **TorBox (opcional):** com a chave da API em **Mais → TorBox** (fica só no aparelho, nunca no APK nem nos addons), o app pergunta ao TorBox quais torrents de cada episódio já estão no cache dele (`checkcached`). Esses aparecem com **⚡ TorBox**, vão para o topo e tocam por link direto (`createtorrent` + `requestdl`), sem libtorrent: começam em segundos, avançam na hora e funcionam com poucos seeders. Os outros continuam pelo torrent no celular, e se o TorBox falhar há o botão **Tocar pelo celular**. Nos pacotes de temporada o arquivo é escolhido pelo nome que o addon informou e, sem ele, pelo número do episódio no nome do arquivo (o `fileIdx` do addon nem sempre é o do torrent).
- **Atualização:** o app procura a release mais nova deste repositório no GitHub (ao abrir, no máximo a cada 12 h, e em **Mais → Atualização do app**). Baixa o APK `StreamHub-Anime-*.apk` da release, confere o SHA-256 que o GitHub informa e abre o instalador do Android. Por isso toda release do app precisa trazer o APK com esse nome e a tag com a versão (`v0.7.0`), igual ao `versionName` em `android-anime/app/build.gradle.kts` (suba também o `versionCode`).
- **Áudio AC3/EAC3/DTS/TrueHD:** o app inclui o mesmo decodificador de áudio do FFmpeg do app de filmes (`org.jellyfin.media3:media3-ffmpeg-decoder`, **GPL-3.0**), usado quando o aparelho não tem o próprio.
- **Sinopse em português:** traduzida pelo Google, com o MyMemory e a sinopse do TMDB de reserva.
- **Desenvolvimento:**
  - Para rodar no navegador: `cd anime-app && npm install && npm run dev`. No navegador, a CORS de alguns addons bloqueia as consultas; no APK elas saem pelo Android.
  - Testes: `npm test`.
  - Teste ao vivo contra os addons: `npx tsx tests/live.ts <id AniList> <episódio>`.
  - Versão de teste inspecionável pelo Chrome (`chrome://inspect`): `./gradlew assembleDebug`, ou a release com `-PdebuggableRelease=true`. `-PappVersionName=0.5.0` simula uma versão antiga para testar a atualização.

## App de filmes e séries para celular

`filmes-app/` (React) + `android-filmes/` geram o **StreamHub Filmes**, o irmão do app de anime para filmes e séries. Também é **independente** do servidor, e os dois ficam instalados lado a lado (id `com.streamhub.filmes`).

- **Gerar o APK:** `./scripts/build-filmes-apk.sh`. Sai em `android-filmes/dist/StreamHub-Filmes.apk`. Usa a chave de assinatura do app de anime (`android-anime/keystore/`), então rode o script do anime uma vez antes, se ela ainda não existir.
- **Código nativo compartilhado:** `android-filmes/app/build.gradle.kts` usa o Kotlin e os recursos de `android-anime/` (player, torrent, TorBox, atualização). Só o nome, o ícone, o id e o app web são próprios. Uma correção no player vale para os dois apps.
- **Catálogo:** addon The Movie Database em português (`tmdb.elfhosted.com`, config `{"language":"pt-BR"}`): em alta, lançamentos, populares, gêneros, temporadas e episódios. Os episódios vêm com ids do IMDb (`tt…:temporada:episódio`), que o Torrentio entende.
- **Fontes:** Torrentio com os sites internacionais e os brasileiros (Comando, BluDV, Mico-Leão), sem cópias de cinema, e OpenSubtitles. Addons de link direto com conta própria (como o FrostStream) entram colando o link em **Addons**.
- **Dublado ou legendado** (**Mais → Reprodução → Áudio**): em "Dublado", as fontes com áudio em português vêm primeiro (mesma detecção do `ReleaseParser` do servidor: "dublado", "nacional", o "DUAL" dos sites brasileiros) e o player escolhe o áudio em português sem ligar legenda (só as forçadas). Em "Legendado", áudio original e legenda PT-BR.
- **Áudio AC3/EAC3/DTS/TrueHD:** os lançamentos dublados costumam vir em "DUAL 5.1" (EAC3), que muitos celulares não decodificam. O app inclui o decodificador de áudio do FFmpeg (`org.jellyfin.media3:media3-ffmpeg-decoder`, **GPL-3.0**), usado só quando o aparelho não tem o próprio.
- **Capa e fundo em tela cheia:** como no app de anime, na resolução original do TMDB.
- **Pacotes de temporada:** o arquivo do episódio é escolhido pelo nome informado pelo addon e, sem ele, por "S02E05"/"2x05" com a temporada certa (TorBox e torrent no celular).
- **Atualização:** releases com a tag `filmes-vX.Y.Z` e o APK `StreamHub-Filmes-*.apk`. O app de anime ignora essas releases (procura só o APK dele), e vice-versa.
- **Desenvolvimento:** `cd filmes-app && npm install && npm run dev`; testes com `npm test`.

## StreamHub TV (filmes, séries e animes na TV)

`tv-hub/` gera o **StreamHub TV**: filmes, séries e animes num app só, feito para Android TV e controle remoto. Como os apps de celular, é **independente**: não precisa do servidor nem do PC ligado.

- **Gerar o APK:** `./scripts/build-tv-apk.sh`. Sai em `tv-hub/dist/StreamHub-TV.apk`. Usa a chave de assinatura do app de anime (`android-anime/keystore/`). Instale na TV por um pendrive e um gerenciador de arquivos (permita "fontes desconhecidas").
- **Interface nativa:** Compose for TV (`com.streamhub.hub`), sem página web dentro do app. Para ficar fluida mesmo em TV box simples:
  - imagens no tamanho exato do cartaz (o TMDB serve cada imagem em vários tamanhos), com cache em memória e em disco;
  - fileiras carregadas sob demanda e guardadas enquanto o app está aberto;
  - o foco numa posição fixa da tela;
  - os perfis de compilação do Compose instalados mesmo fora da Play Store (`profileinstaller`).
- **Código nativo compartilhado:** o player, o torrent e a atualização são os de `android-anime/`. O player aceita o controle remoto: com os controles escondidos, ←/→ = ±10 s (segurar soma), OK = pausar (ou "Pular abertura"/"Próximo episódio" quando aparecem), ↑ = mostrar os controles. Na TV, ↓ abre a lista de episódios.
- **Controles do player na TV** (`TvControls.kt`; o celular usa os do ExoPlayer): título e qualidade no topo, linha do tempo com o que falta e, embaixo, pausar, ±10 s, ajustar à tela, **Próximo episódio**, **Episódios**, **Áudio e legendas** e **Trocar fonte**.
  - ←/→ andam nos botões. ↑ vai à linha do tempo, onde ←/→ escolhem o ponto; ↑ de novo chega a "Pular abertura", quando aparece. As teclas de mídia do controle funcionam sempre.
  - **Miniaturas ao avançar** (`SeekFrames.kt`): ←/→, também com os controles escondidos, andam 10 s (segurar acelera) mostrando a imagem do ponto. O vídeo pula ao soltar ou no OK; Voltar desiste. As imagens saem do próprio vídeo, por um segundo leitor que só pega quadros-chave e decodifica em software. O HEVC, inclusive 10 bits, usa um FFmpeg mínimo (**LGPL-2.1**) compilado por `./scripts/build-hevc-tv.sh`. Em HLS e torrent no aparelho aparece só o tempo.
  - **Formato da imagem:** vídeo quase no formato da tela (até 7% de diferença, como 1,85:1) preenche a TV; os de cinema (2,39:1) ficam inteiros, com as faixas do filme.
  - Somem depois de 7 s sem tecla; com o vídeo pausado, ficam na tela.
  - **Áudio e legendas** abre uma lista ao lado do vídeo com as faixas, o tamanho da legenda (vale até fechar o player) e a velocidade. Com a dublagem sincronizada, escolher outro áudio para a dublagem; para voltar a ela, abra a fonte de novo.
- **Voltar sem parar o vídeo:** Voltar no player leva à tela do título com o vídeo ainda tocando numa janela no canto, para ler a sinopse, ver o elenco ou os episódios. OK na janela volta à tela cheia; Voltar de novo sai do título, fecha o vídeo e guarda onde parou. Ao abrir outra página (as fontes, um ator), o vídeo pausa até você voltar.
- **Trocar fonte no player:** mostre os controles (↑) e escolha **Trocar fonte**. A lista abre ao lado do vídeo, que continua tocando, e a fonte escolhida começa no mesmo ponto.
- **Elenco:** OK em um ator ou atriz mostra os filmes e as séries da pessoa, pelo catálogo do TMDB.
- **Perfis:** a TV abre em "Quem está assistindo?". Cada perfil tem avatar pronto (desenhado pelo app), lista, histórico, progresso e preferências próprios; addons e TorBox valem para todos. O primeiro perfil fica com os dados de antes.
- **Sinopses dos animes em português:** traduzidas pelo Google (sem cota diária), com o MyMemory de reserva e, se os dois falharem, a sinopse do TMDB em português. Ficam guardadas na TV.
- Em **Ajustes → Aparência → Interface da tela inicial**, escolha o menu lateral, as abas no topo, a Nebulosa ou **E — Cinema**. O Cinema tem busca central, miniaturas de destaque e Top 10. Ao descer, o catálogo se expande. Instalações novas começam nesse visual.
- Na **Busca**, use as setas e OK para digitar no teclado do app. Os resultados aparecem ao lado. **ÁÇ** abre os acentos, **Aa** muda a caixa e **#+=** mostra símbolos. Em perfis e ajustes, selecione o campo para abrir o mesmo teclado.
- Em **Ajustes → Aparência → Tema de fundo**, escolha Branco, Escuro, Preto, Preto (AMOLED) ou Automático. O automático acompanha o modo claro ou escuro do Android TV. A escolha vale para o perfil atual em todas as interfaces.
- **Imagem própria no perfil:** em **Gerenciar perfis**, escolha um perfil e **+ Imagem**. Cole o link de uma imagem ou, para usar arquivos do PC, rode `./scripts/avatares-da-tv.sh foto1.jpg foto2.png` e digite na TV o endereço mostrado. As imagens ficam só no aparelho.
- **APK pessoal com as suas imagens:** coloque-as em `tv-hub/pessoal/avatars/` (fora do git) e rode `./scripts/build-tv-pessoal.sh`. Sai em `tv-hub/dist/pessoal/StreamHub-TV-pessoal.apk`; é só para uso próprio, não para a release.
- A **tela de fontes** tem dois visuais em **Ajustes → Aparência → Tela de fontes**: **Painel** (padrão), com o título sobre a arte à esquerda e um painel com os addons em abas à direita, e **Clássica**, com os filtros à esquerda. No Painel, ←/→ trocam de addon sem sair da lista.
- **Retomar na mesma fonte** fica em **Ajustes → Reprodução**. Depois de assistir a um filme ou episódio com a opção ligada, o app procura a mesma fonte ao voltar, inclusive a faixa de outra fonte usada na sincronização. Se a opção não estiver disponível, a lista abre para escolha manual. Antes de abrir, um aviso espera 6 segundos com **Escolher outra fonte** já em foco; mexer nas setas para a contagem, e **Continuar agora** abre na hora.
- Para testar no computador, execute `./tv-hub/testar-tv.sh` com o SDK Android e a imagem Android TV 34 x86 instalados. Ele executa os testes, gera o APK sem os addons pessoais e tenta abrir o app no emulador `StreamHubTV`. Para instalar o APK pronto em `tv-hub/dist` sem recompilar, use `./tv-hub/testar-tv.sh --instalar`.
- **Recomendações no Início:** "Recomendados para você" e "Porque você assistiu …", a partir do histórico. Animes usam as recomendações da AniList; filmes e séries, os gêneros do título no catálogo do TMDB (mais gêneros em comum primeiro). O que já foi visto ou está na lista não volta.
- **Nota do Rotten Tomatoes** ao lado da do IMDb em filmes e séries, pelo OMDb: chave grátis em omdbapi.com/apikey.aspx, colada em **Ajustes → Rotten Tomatoes**. Fica só na TV.
- **Abas do menu:**
  - **Buscar.**
  - **Início:** Continuar assistindo e Minha lista.
  - **Filmes e Séries:** catálogo do TMDB em português.
  - **Animes:** AniList, com os episódios e ids do ani.zip, o AniSkip e a sinopse traduzida.
  - **Minha lista.**
  - **Histórico:** um cartaz por título, com o progresso e até onde assistiu ("Assistido até EP 12"); filtros por tipo, Editar (marcar e apagar) e Limpar tudo.
  - **Ajustes.**
- **Episódio certo nos animes longos (One Piece):**
  - Nos addons que acham o anime pelo nome, o episódio é pela posição na lista do site, porque cada site divide as temporadas do seu jeito.
  - Fontes cujo arquivo é claramente de outro episódio (ou um especial "1100.5") saem da lista.
- **Fontes mais rápidas:** as do próximo episódio (e do episódio em foco) são buscadas de antemão; cada addon tem até 15 s para responder.
- **Addons:**
  - Vêm instalados os dos dois apps de celular. Cada um é consultado só na sua seção: os de anime nos animes; TMDB e Torrentio nos filmes e séries; OpenSubtitles em tudo.
  - **Ajustes → Importar do StreamHub do PC** copia os addons do site pela rede de casa, com o login do site (`GET /api/addons/export`), inclusive os de link pessoal (FrostStream, Torrentio com TorBox…).
  - **APK com os links pessoais embutidos:** `./scripts/export-personal-addons.sh` copia os addons do site (com as chaves) para `tv-hub/app/src/main/assets/personal-addons.json`, que fica fora do git e entra só no APK de `./scripts/build-tv-pessoal.sh`; na primeira abertura eles são instalados (os que a pessoa remove não voltam). **Não publique esse APK: os links e chaves vão dentro dele.** O de `./scripts/build-tv-apk.sh`, que vai para a release, sai sem eles (o script recusa o APK se achar algum) e a importação continua em Ajustes.
  - Os que a TV já tinha não duplicam.
  - **Brasil RD:** o script de exportação o inclui no APK pessoal de TV quando existe `~/.config/streamhub/torbox.key` (a chave vai no link do addon). Com o TorBox ligado na TV, o app usa o magnet que vem no link em vez do servidor do addon: assim toca o episódio certo dos pacotes e só aparece ⚡ o que está pronto.
- **Áudio:** filmes e séries dublados por padrão; animes legendados (japonês). Cada um se troca em Ajustes.
- **Dublagem sincronizada** combina a imagem de uma fonte com o áudio em português de outra. A TV procura o ponto da dublagem em 24 s do vídeo a partir da posição escolhida e já abre o player dublado. O resto do episódio é conferido enquanto você assiste, em trechos curtos e começando pelo que vem logo à frente. Onde uma versão tem cenas a mais ou a menos, o ponto exato da mudança é achado e a dublagem se ajusta sem pausar. Se o ponto inicial não bater, a TV usa o método completo (lê a dublagem inteira) antes de abrir. A TV reaproveita o resultado por até 15 minutos para o mesmo episódio e os mesmos links e cabeçalhos.
- **Ordem das fontes:** usa o que a TV reproduz bem: 4K na frente só se a tela e o decodificador forem 4K; HEVC, AV1 e Dolby Vision para trás quando o aparelho não decodifica. O áudio AC3/EAC3/DTS dos dublados toca pelo FFmpeg (GPL-3.0).
- **TorBox:** chave em **Ajustes → TorBox** (fica só na TV). As fontes ⚡ tocam na hora; se o TorBox falhar, **Tocar pela TV** usa o torrent.
- **Atualização:** releases com a tag `tv-vX.Y.Z` e o APK `StreamHub-TV-*.apk`. A TV procura ao abrir (no máximo a cada 12 h) e em **Ajustes → Atualização do app**, confere o SHA-256 e abre o instalador.

## Dados dos apps Android

Os três APKs (Animes, Filmes e Séries e StreamHub TV) guardam uma cópia dos dados em `Documentos/StreamHub`, pasta que o Android não apaga ao desinstalar. O código do arquivo é o mesmo (`android-anime/.../Backup.kt`), e não há nada para exportar nem configurar; cada app reúne e junta os próprios dados (`src/lib/backup.ts` nos de celular, `HubBackup.kt` na TV).

- **O que entra:** listas, histórico, progresso, episódios vistos, ajustes, fontes marcadas e addons; na TV, também os perfis e as imagens deles. O arquivo é um JSON compactado (gzip), como `Filmes-e-Series-backup-2026-12-26.shbak`.
- **O que não entra:** as chaves do TorBox e do OMDb e os addons cujo link leva chave, porque outros apps podem ler essa pasta. Os addons pessoais que vêm no APK são instalados de novo por ele; os outros são listados depois da recuperação, para adicionar à mão.
- **Quando:** ao sair do app, se algo mudou. App vazio não grava nada, e cada instalação tem o seu arquivo. No Android 10 e anteriores, o app pede a permissão de armazenamento uma vez.
- **Recuperar no celular:** na primeira abertura (**Já usava o app?**), escolha o arquivo mais recente. Ele passa a ser o da instalação nova.
- **Recuperar na TV:** na primeira abertura. A TV não tem seletor de arquivos: o app pede o acesso aos arquivos (Android 11+) só nessa hora e acha as cópias sozinho, em Documentos/StreamHub e em Download.
- Recuperar **junta** os dados com os do app: nada é apagado, e no mesmo título vale o mais recente.
- **Apagar todos os dados** (celular: **Mais → Conteúdo**; TV: **Ajustes → Sobre**): deixa o app como recém-instalado e apaga a cópia da pasta. No Android 11 e posteriores, cópias de instalações anteriores que o app não consegue ver ficam lá, e só o gerenciador de arquivos as apaga.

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
| `GET /api/search/releases` | busca nos indexadores (`general=false` em anime busca só a categoria Anime) |
| `GET/POST /api/indexers` | gerenciamento de indexadores |
| `GET /api/indexers/suggestions` | fontes de filmes e séries sugeridas para animes |
| `GET/POST /api/storage/...` | raízes, pastas registradas, teste e padrão |
| `POST /api/downloads` · `GET /api/downloads/stream` | iniciar download · progresso (SSE) |
| `GET/POST /api/downloads/{id}/files` | listar arquivos do torrent e escolher quais baixar |
| `GET /api/library` · `POST /api/library/delete` | arquivos e exclusão |
| `GET /api/library/stream/{id}[/transcode\|/subtitle/{n}]` | reprodução com token assinado |
| `GET/POST/PATCH/DELETE /api/addons[/{id}]` · `GET /api/addons/store` | addons instalados · loja (addon_catalog) |
| `GET /api/addons/catalogs` · `/catalog` · `/search` · `/meta` | catálogos e metadados dos addons |
| `GET /api/addons/streams/for?source=&type=&id=&season=&episode=` | fontes dos addons para um título do TMDB/AniList |
| `GET /api/library/{id}/subtitles/search` · `POST /api/library/{id}/subtitles` · `DELETE /api/library/{id}/subtitles` | legendas em português pelos addons: buscar · baixar e sincronizar · remover as baixadas |
| `POST /api/addons/play` · `POST /api/addons/play/{id}/check` | sessão de reprodução · verificação de estabilidade e qualidade |
| `GET/POST /api/addons/dubbed` · `DELETE /api/addons/dubbed/{id}` | episódios em MKV com a dublagem sincronizada: andamento · preparar · cancelar |
| `GET /api/addons/stream/{id}[/transcode\|/subtitle/{n}]` | reprodução da fonte do addon (proxy/conversão, token assinado) |

## Apps de computador (Linux e Windows)

**Filmes e Séries** e **Animes** em janela nativa (Tauri), sem precisar do servidor. O programa é o mesmo (`desktop/`); a interface de computador de cada um está em `filmes-app/src/desktop/` e `anime-app/src/desktop/`. O player é do próprio app (vídeo na janela, com áudio e legendas), e os torrents tocam enquanto baixam (`librqbit`) e são apagados ao fechar.

```bash
./scripts/build-filmes-linux.sh     # compila com Docker → desktop/dist/filmes-e-series
./scripts/build-animes-linux.sh     # → desktop/dist/animes
./scripts/install-filmes-linux.sh   # põe no menu de aplicativos do seu usuário
./scripts/install-animes-linux.sh
./scripts/build-windows.sh          # os dois .exe → desktop/dist/
```

- **Linux:** precisa de `webkit2gtk-4.1`, `ffmpeg` e dos plugins do GStreamer (`gst-libav`, `gst-plugins-good` e `gst-plugins-bad`).
- **Windows:** precisa do WebView2 (já vem no Windows 10/11 atualizado). O áudio AC3/EAC3/DTS/TrueHD, a troca de faixa e as legendas de texto dentro do vídeo passam por um FFmpeg mínimo que vai dentro do `.exe` (**LGPL-2.1+**, compilado por `desktop/Dockerfile.ffmpeg`); a imagem não é reconvertida. As legendas ASS são desenhadas pelo mesmo renderizador da web (libass/JASSUB), com os estilos, as posições e as fontes do arquivo. Legendas em imagem (PGS/VobSub) não aparecem, e HEVC/4K depende da placa de vídeo.
- **Qualidade real:** o player mostra no canto superior direito a resolução do vídeo (`4K ✓`) e avisa quando a fonte anunciou mais do que entrega (`1080p · anunciado 4K`).

Os apps de computador também se atualizam: procuram a release `desktop-vX.Y.Z` mais nova ao abrir (no máximo a cada 12 h) e em **Ajustes → Atualização do app**, e trocam o programa pelo novo. Os addons pessoais não entram neles.

## Desenvolvimento

```bash
# backend (Java 21)
cd backend && ./mvnw test
./mvnw -pl app -am spring-boot:run   # precisa do PostgreSQL (suba só o `postgres` do compose)

# frontend (Node 22)
cd frontend && npm install && npm run dev
```

O frontend em desenvolvimento encaminha `/api` para `http://localhost:8080` (variável `API_URL`). As migrações do banco ficam em `backend/app/src/main/resources/db/migration`.

## Solução de problemas

| Sintoma | Causa provável |
|---|---|
| Home sem filmes e séries | chave do TMDB ausente ou inválida |
| "Nenhum indexador ativo" | adicione um indexador em Configurações |
| `429 Too Many Requests` do AniList | limite de requisições; o servidor mantém cache de 10 min, aguarde um instante |
| Erro 400 ao adicionar indexador | o site do indexador pode estar fora do ar ou exigir login; a mensagem do Prowlarr é exibida |
| "precisa do FlareSolverr, que não respondeu" | o site é protegido pelo Cloudflare: suba o serviço com `docker compose up -d flaresolverr` e tente de novo |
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
