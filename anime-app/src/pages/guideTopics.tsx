import type { ReactNode } from 'react'
import { AudioLines, Bookmark, Captions, Clapperboard, Download, Gamepad2, HardDrive, Home, Keyboard, LifeBuoy, Library, Magnet, Menu, Mic, MonitorPlay, Palette, PictureInPicture2, PlayCircle, Puzzle, RefreshCw, Search, ShieldCheck, Tv, Users, Zap } from 'lucide-react'
import { Pill } from '../components/ui'
import { isAndroid, isDesktop } from '../lib/native'
import type { Spot } from '../lib/onboarding'
import { ACCENTS } from '../lib/theme'

/** Textos da página Guia: o app Animes e, nas outras abas, o resto do projeto. {@code show}: o ponto do app que "Mostrar no app" ilumina. */
export type Topic = { id: string; icon: typeof Home; title: string; summary: string; body: ReactNode; show?: Spot }

const MORE = isDesktop ? 'Ajustes' : 'Mais'
const DEVICE = isDesktop ? 'computador' : 'celular'
const COLORS = ACCENTS.map((a) => a.name.toLowerCase()).join(', ').replace(/, ([^,]*)$/, ' ou $1')

const P = ({ children }: { children: ReactNode }) => <p className="mt-2 text-sm leading-relaxed text-fg/85">{children}</p>
const Li = ({ children }: { children: ReactNode }) => <li className="ml-4 list-disc text-sm leading-relaxed text-fg/85 marker:text-accent-400">{children}</li>
const B = ({ children }: { children: ReactNode }) => <b className="font-semibold text-fg">{children}</b>

const ANIMES: Topic[] = [
  {
    show: { to: '/', target: 'carrossel', title: 'Em alta', text: 'O que está em alta agora, um de cada vez.' },
    id: 'inicio', icon: Home, title: 'Início', summary: 'A vitrine: o que está em alta e de onde você parou',
    body: <>
      <P>A primeira aba mostra os animes do momento, com dados do <B>AniList</B> (um catálogo grande e atualizado de anime).</P>
      <ul className="mt-2 space-y-1">
        {isDesktop
          ? <Li><B>Destaque do topo</B>: os animes em alta, trocando sozinhos. Passe com as setas, pelas barras ou arrastando. “Assistir Agora” abre as fontes do episódio, e o marcador guarda na sua lista.</Li>
          : <Li><B>Destaque do topo</B>: os animes em alta, trocando sozinhos. Arraste para os lados para passar e toque na imagem para abrir o anime. “Assistir Agora” abre as fontes do episódio, e o marcador guarda na sua lista.</Li>}
        <Li><B>Continuar assistindo</B>: cada anime que você começou, com a barra de progresso. Tocar continua do ponto exato; se o episódio acabou, já abre o próximo. O “×” tira o anime da fileira.</Li>
        <Li><B>Recomendados</B>: sugestões a partir do que você assistiu e guardou na Minha lista.</Li>
        <Li><B>Explorar por categoria</B>: toque num gênero para ver os animes dele, com opções de ordem.</Li>
        <Li><B>Temporada, Populares e Mais bem avaliados</B>: “Ver tudo” abre a lista completa, que carrega mais ao rolar.</Li>
        <Li>As últimas fileiras vêm dos <B>catálogos dos addons</B> (como os lançamentos do AnimesFHD).</Li>
      </ul>
    </>,
  },
  {
    show: { to: '/', target: 'buscar', title: 'Buscar', text: isDesktop ? 'Digite o nome aqui. Ctrl+K traz você para cá de qualquer tela.' : 'Toque aqui e digite o nome, ou escolha um gênero.' },
    id: 'buscar', icon: Search, title: 'Buscar', summary: 'Ache qualquer anime pelo nome ou por gênero',
    body: <>
      <P>Digite o nome em português, inglês ou japonês (romaji): <i>Kimetsu no Yaiba</i> e <i>Demon Slayer</i> dão no mesmo. Sem digitar nada, os botões de gênero mostram os mais populares de cada um.</P>
      <P>Embaixo dos resultados do catálogo aparecem também os títulos encontrados nos <B>catálogos dos addons</B> que aceitam busca.</P>
    </>,
  },
  {
    id: 'anime', icon: Tv, title: 'Página do anime', summary: 'Sinopse, episódios, temporadas e o botão de assistir',
    body: <>
      <ul className="mt-2 space-y-1">
        <Li><B>Assistir / Continuar</B>: abre as fontes do próximo episódio que você ainda não viu.</Li>
        <Li><B>“+”</B>: guarda o anime na Minha lista.</Li>
        <Li><B>Sinopse</B>: traduzida para o português na hora (dá para ver o original em “Ver original”).</Li>
        <Li><B>Episódios</B>: com imagem, título e data. O ✓ verde marca os que você viu até o fim; a barrinha mostra onde parou. Séries longas são divididas em blocos de 50.</Li>
        <Li><B>Temporadas e relacionados</B>: a temporada seguinte, a anterior, filmes e especiais. No AniList cada temporada é uma página própria.</Li>
        <Li><B>Animes parecidos</B>: no fim da página, sugestões do mesmo tema.</Li>
        <Li>Em animes em exibição aparece o dia e a hora do próximo episódio (já no seu fuso horário).</Li>
      </ul>
    </>,
  },
  {
    id: 'fontes', icon: PlayCircle, title: 'Fontes e player', summary: 'Como escolher a fonte do episódio e usar o player',
    body: <>
      <P>Ao tocar num episódio, sobe o painel de <B>fontes</B>: cada addon instalado é consultado ao mesmo tempo, e as respostas aparecem conforme chegam (“Consultando…” mostra quem falta).</P>
      <ul className="mt-2 space-y-1">
        <Li>A ordem já é a <B>recomendada</B>: maior qualidade primeiro, PT-BR na frente, fontes reprovadas no teste no fim.</Li>
        <Li>Filtros: <Pill tone="good">PT-BR</Pill> (legendado ou dublado em português), <Pill>1080p ou mais</Pill> e um por addon.</Li>
        <Li>Cada fonte mostra a resolução anunciada, o addon, tamanho, codec (HEVC economiza dados com a mesma imagem) e o resultado do teste, se já foi feito.</Li>
      </ul>
      {isDesktop ? <P>Os atalhos do player estão na aba <B>Windows</B>.</P> : <P><B>No player</B>: toque duplo nas laterais volta ou avança 10 s; o botão de legenda escolhe a faixa (a PT-BR vem ligada quando existe); “Pular abertura” aparece na hora da abertura; “Próximo episódio” aparece no fim. O selo no canto de cima mostra a resolução real do vídeo (em âmbar quando é menor que a anunciada). Ao sair, o app guarda o ponto exato.</P>}
    </>,
  },
  {
    id: 'torrents', icon: Magnet, title: 'Torrents', summary: `Assistir os torrents do Nyaa direto no ${DEVICE}`,
    body: <>
      <P>Fontes marcadas como <Pill><Magnet size={10} />Torrent</Pill> tocam pelo próprio app: ele baixa <B>só o episódio escolhido</B>, na ordem do vídeo, e o player começa quando o início (e o fim, onde fica o índice do vídeo) chegam. Ao avançar o vídeo, o app passa a baixar a partir dali.</P>
      <P>Antes de abrir o player aparecem as <B>conexões</B> e a <B>velocidade</B>. Quanto mais gente compartilhando, mais rápido começa: prefira fontes com números altos em “Compartilhando”.</P>
      <P>Ao fechar o player, o torrent para e <B>o arquivo é apagado</B>. Não fica nada guardado.</P>
      {!isDesktop && <P><B>Dados móveis</B>: no 4G, o episódio inteiro sai do seu plano (o tamanho aparece na fonte), mais um pouco de envio para os outros participantes.</P>}
    </>,
  },
  {
    show: { to: '/mais', target: 'torbox', title: 'TorBox', text: 'Cole aqui a chave da sua assinatura.' },
    id: 'torbox', icon: Zap, title: 'TorBox', summary: `Torrents que tocam na hora, sem baixar pelo ${DEVICE}`,
    body: <>
      <P>O TorBox é um serviço pago que baixa torrents nos servidores dele. Muitos já estão prontos lá, porque outra pessoa pediu antes. Com a sua chave em <B>{MORE} → TorBox</B>, o app pergunta ao TorBox quais torrents de cada episódio estão prontos.</P>
      <P>Esses aparecem com <Pill tone="good"><Zap size={10} className="fill-current" />TorBox</Pill>, primeiro na lista, e tocam <B>na hora, por link direto</B>: começa em segundos, dá para avançar à vontade, o {DEVICE} não baixa pelo torrent e funciona mesmo com poucas pessoas compartilhando. O filtro <B>⚡ TorBox</B> mostra só eles.</P>
      <P>Os torrents que não estão prontos no TorBox continuam tocando pelo {DEVICE}, como antes. Se o TorBox falhar numa fonte, o botão <B>Tocar pelo celular</B> usa o torrent normal.</P>
      <P>A chave fica <B>só neste aparelho</B>. Para trocar ou tirar, use {MORE} → TorBox.</P>
    </>,
  },
  {
    id: 'legendas', icon: Captions, title: 'Legendas', summary: 'Como o app acha a legenda em português',
    body: <>
      <P>Toda vez que você toca um episódio, o app procura legendas nos addons de legenda (como o OpenSubtitles) pelo episódio <B>e pelo arquivo</B>: o nome e, nos torrents, a “impressão digital” do vídeo. Com isso aparecem primeiro as legendas feitas para aquela versão, que já vêm no tempo certo.</P>
      <P>O player escolhe sozinho a de <B>português do Brasil</B>; depois, português e inglês. As legendas são convertidas no próprio aparelho: acentos quebrados (como “nÃ£o”) são corrigidos e formatos como ASS viram texto simples.</P>
      <P>Se o vídeo não tem legenda em português e os addons não acharam nenhuma, o player avisa. As outras ficam no botão de legendas.</P>
    </>,
  },
  {
    show: { to: '/mais', target: 'atualizacao', title: 'Atualização do app', text: 'Mostra a versão instalada e procura a mais nova.' },
    id: 'atualizacao', icon: Download, title: 'Atualização', summary: 'Instalar a versão nova sem perder nada',
    body: <>
      <P>O app procura uma versão nova nas releases do projeto no GitHub ao abrir (no máximo a cada 12 horas) e em <B>{MORE} → Atualização do app → Procurar</B>.</P>
      {isDesktop ? <P>Quando há uma, aparece um aviso no topo. <B>Baixar e atualizar</B> baixa o programa novo e confere se ele é o mesmo da release; <B>Instalar e reabrir</B> troca o antigo pelo novo.</P> : <P>Quando há uma, aparece um aviso no Início. <B>Baixar e instalar</B> baixa o APK, confere se ele é o mesmo da release e abre o instalador do Android. Na primeira vez, o Android pede para permitir “instalar apps desconhecidos” para o app Animes: permita, volte e toque em <B>Instalar</B>.</P>}
      <P>A atualização instala por cima: a Minha lista, o progresso e os addons continuam.</P>
    </>,
  },
  {
    id: 'verificacao', icon: ShieldCheck, title: 'Verificação da fonte', summary: 'O teste que confere se a fonte é boa e a qualidade é real',
    body: <>
      <P>Quando você escolhe uma fonte, o app baixa alguns segundos dela e lê o próprio vídeo, antes de tocar. Dá para assistir sem esperar o teste terminar.</P>
      <ul className="mt-2 space-y-1">
        <Li><Pill tone="good">Estável</Pill> conexão rápida e constante: deve tocar sem parar.</Li>
        <Li><Pill tone="warn">Com ressalvas</Pill> funciona, mas algo merece atenção: velocidade no limite, demora para responder, não permite pular trechos ou qualidade menor que a anunciada.</Li>
        <Li><Pill tone="bad">Instável</Pill> a fonte entrega menos dados por segundo do que o vídeo precisa: vai parar para carregar.</Li>
        <Li><Pill tone="bad">Fora do ar</Pill> a fonte não respondeu.</Li>
      </ul>
      <P><B>Qualidade real</B>: o app compara a resolução que o addon <i>anuncia</i> com a do vídeo de verdade (largura × altura). Também calcula a taxa de bits: um “1080p” com taxa muito baixa foi comprimido demais ou ampliado de um vídeo menor, e o app avisa.</P>
      <P><B>Barra de velocidade</B>: a marca do meio é o que o vídeo precisa; quanto mais a barra passa dela, mais folga.</P>
    </>,
  },
  {
    show: { to: '/', target: 'lista', title: 'Minha lista', text: 'O que você guardou com o + fica aqui.' },
    id: 'lista', icon: Bookmark, title: 'Minha lista', summary: 'Os animes que você guardou para ver',
    body: <P>Tudo que você marcou com “+”, do mais recente ao mais antigo, com o episódio em que parou. A lista e o histórico ficam <B>só neste aparelho</B>: não há conta nem login.</P>,
  },
  {
    show: { to: '/', target: 'addons', title: 'Addons', text: 'Aqui você instala, liga, desliga e ordena os addons.' },
    id: 'addons', icon: Puzzle, title: 'Addons', summary: 'De onde vêm os episódios: instalar, ligar e ordenar',
    body: <>
      <P>O app não hospeda vídeos: ele pergunta aos <B>addons</B>, serviços no padrão do Stremio que dizem onde cada episódio está. Na primeira abertura, o app instala os indicados para anime em português.</P>
      <ul className="mt-2 space-y-1">
        <Li><Pill tone="good">fontes</Pill> trazem os episódios por link direto (AnimesFHD, Nika, Animes BR).</Li>
        <Li><Pill tone="warn">torrent</Pill> trazem os torrents do Nyaa (Nyaa Anime BR, AniScraper, Torrentio): tocam baixando no próprio {DEVICE}. Veja “Torrents”.</Li>
        <Li><Pill>catálogo</Pill> trazem listas e os ids que os outros addons entendem (Anime Kitsu).</Li>
        <Li><Pill tone="accent">legendas</Pill> trazem legendas em português para o player (OpenSubtitles).</Li>
      </ul>
      <P>Addons novos que o app passa a indicar numa atualização são instalados sozinhos uma vez; se você remover, não voltam. O Nyaa Anime BR pede um token, que o app gera para este aparelho.</P>
      <P>Para instalar outro, cole o link do manifest em “Adicionar pelo link”. O botão liga/desliga sem remover; as setas mudam a ordem; a lixeira remove.</P>
    </>,
  },
  {
    show: { to: '/mais', target: 'tema', title: 'Tema', text: 'Escolha o tema. A cor do aplicativo fica logo abaixo.' },
    id: 'aparencia', icon: Palette, title: 'Tema e cores', summary: 'Claro, escuro, preto e a cor do app',
    body: <>
      <P>Em <B>{MORE} → Tema</B>: <B>Escuro</B>, <B>Preto (AMOLED)</B>, que poupa bateria em telas OLED, <B>Claro</B> e <B>Automático</B>, que segue o {DEVICE}.</P>
      <P>Em <B>Cor do aplicativo</B>: {COLORS}. A cor muda botões, abas, destaques e o player na hora.</P>
    </>,
  },
  {
    show: { to: '/mais', target: 'reproducao', title: 'Reprodução', text: 'Próximo episódio, abertura, legenda e torrents.' },
    id: 'mais', icon: Menu, title: isDesktop ? 'Ajustes' : 'Mais (ajustes)', summary: 'Reprodução, legendas, tradução e dados',
    body: <ul className="mt-2 space-y-1">
      <Li><B>Próximo episódio automático</B>: ao terminar, abre o próximo com o mesmo addon e a melhor fonte dele.</Li>
      <Li><B>Pular abertura sozinho</B>: usa os tempos do AniSkip, que conhece a abertura de muitos animes. Desligado, aparece um botão para pular.</Li>
      <Li><B>Tamanho da legenda</B>: pequena, média ou grande.</Li>
      <Li><B>Fontes de torrent</B>: mostra ou esconde os torrents nas fontes (os que estão prontos no TorBox aparecem sempre).</Li>
      <Li><B>TorBox</B>: a chave da sua assinatura, para os torrents prontos lá tocarem na hora.</Li>
      <Li><B>Atualização do app</B>: mostra a versão instalada e procura a mais nova (o app também procura sozinho, no máximo a cada 12 horas).</Li>
      {isAndroid && <Li><B>Pasta Documentos/StreamHub</B>: o app guarda nela, sozinho, a lista, o histórico, o progresso e os ajustes. Ela continua no celular se você apagar o app: ao instalar de novo, toque em Recuperar na primeira tela. Por segurança, a chave do TorBox e os addons com link pessoal ficam de fora.</Li>}
      {isAndroid && <Li><B>Apagar todos os dados</B>: deixa o app como recém-instalado e apaga também a cópia dessa pasta.</Li>}
      <Li><B>Apagar histórico / Esvaziar lista</B>: limpa o que está salvo no aparelho.</Li>
    </ul>,
  },
  {
    id: 'problemas', icon: LifeBuoy, title: 'Problemas comuns', summary: 'Sem fontes, travando, sem legenda…',
    body: <ul className="mt-2 space-y-1.5">
      <Li><B>Nenhuma fonte</B>: lançamentos novos podem levar algumas horas para chegar aos addons. Tente “Consultar de novo”, outro episódio ou instale mais addons. Para temporadas novas, abra a página daquela temporada (em “Temporadas e relacionados”).</Li>
      <Li><B>Addon “fora do ar”</B>: são serviços gratuitos de terceiros e às vezes caem; os outros continuam. Tente mais tarde.</Li>
      <Li><B>Vídeo travando</B>: escolha uma fonte <Pill tone="good">Estável</Pill> ou de resolução menor; no 4G, 720p gasta bem menos dados.</Li>
      <Li><B>Sem legenda</B>: no player, toque no botão de legendas; se a fonte já é legendada, a legenda vem embutida na imagem. O player avisa quando não achou nenhuma em português; deixe o OpenSubtitles ligado em Addons.</Li>
      <Li><B>Torrent não começa</B>: com poucas pessoas compartilhando, achar o arquivo demora ou não acontece. Escolha uma fonte com mais “Compartilhando”. Em algumas redes (Wi-Fi de empresa ou escola) os torrents são bloqueados. Com o TorBox, prefira as fontes ⚡.</Li>
      <Li><B>Áudio sem imagem ou tela preta</B>: alguns vídeos HEVC/10-bit não rodam em celulares antigos: prefira fontes H.264.</Li>
    </ul>,
  },
]

const FILMES: Topic[] = [
  {
    id: 'app', icon: Clapperboard, title: 'O app Filmes e Séries', summary: 'O irmão deste app, para filmes e séries',
    body: <>
      <P>É um app separado para <B>Android</B> e <B>Windows</B>; os dois ficam instalados lado a lado, cada um com a sua lista e os seus ajustes. Também funciona sozinho, sem servidor.</P>
      <P>O catálogo vem do <B>The Movie Database</B>, em português: em alta, lançamentos, populares, gêneros, temporadas e episódios. Quem recebe você lá é o <B>Breu</B>, uma coruja de mantinha.</P>
    </>,
  },
  {
    id: 'audio', icon: Mic, title: 'Dublado ou legendado', summary: 'O áudio que vem primeiro nas fontes e no player',
    body: <P>Em <B>Mais → Reprodução → Áudio</B>. Em <B>Dublado</B>, as fontes com áudio em português vêm na frente e o player já escolhe esse áudio, sem ligar a legenda (só as forçadas). Em <B>Legendado</B>, áudio original com legenda em português.</P>,
  },
  {
    id: 'fontes', icon: PlayCircle, title: 'Fontes', summary: 'Torrentio, OpenSubtitles e os addons que você colar',
    body: <>
      <P>Já vêm instalados o catálogo, o <B>Torrentio</B> (com sites internacionais e brasileiros) e o <B>OpenSubtitles</B>. Addons com conta própria entram colando o link em <B>Addons</B>.</P>
      <P>O teste da fonte, os torrents, o TorBox e as legendas funcionam como neste app. Os filtros separam o que é <Pill tone="good">Dublado</Pill>, o que tem <Pill tone="good">Legenda PT</Pill> e a resolução.</P>
    </>,
  },
  {
    id: 'series', icon: Tv, title: 'Séries', summary: 'Temporadas, episódios e onde você parou',
    body: <P>Os episódios vêm por temporada, com imagem, data e resumo; os especiais ficam por último. <B>Continuar</B> abre o episódio em que você parou ou o próximo que ainda não viu.</P>,
  },
]

const TV: Topic[] = [
  {
    id: 'app', icon: Tv, title: 'O StreamHub TV', summary: 'Filmes, séries e animes num app só, para o controle remoto',
    body: <>
      <P>É o app para <B>Android TV</B>, independente do servidor e do PC. Tem Buscar, Início, Filmes e Séries, Animes, Minha lista, Histórico e Ajustes.</P>
      <P>Em <B>Ajustes → Aparência → Interface da tela inicial</B>, escolha o menu lateral, as abas no topo, a Nebulosa ou o Cinema.</P>
    </>,
  },
  {
    id: 'perfis', icon: Users, title: 'Perfis', summary: '“Quem está assistindo?”',
    body: <P>Cada perfil tem avatar, lista, histórico, progresso e preferências próprios. Os addons e o TorBox valem para todos. Em <B>Gerenciar perfis</B> dá para usar uma imagem sua.</P>,
  },
  {
    id: 'controle', icon: Gamepad2, title: 'Controle remoto no player', summary: 'O que cada tecla faz durante o vídeo',
    body: <ul className="mt-2 space-y-1">
      <Li>Com os controles escondidos, <B>← →</B> voltam e avançam 10 s (segurar acelera), mostrando a imagem do ponto. O vídeo pula ao soltar ou no OK.</Li>
      <Li><B>OK</B> pausa, ou aciona “Pular abertura” e “Próximo episódio” quando aparecem. <B>↑</B> mostra os controles e <B>↓</B> abre os episódios.</Li>
      <Li><B>Trocar fonte</B> abre a lista ao lado do vídeo, e a fonte nova começa no mesmo ponto.</Li>
    </ul>,
  },
  {
    id: 'janela', icon: PictureInPicture2, title: 'Vídeo numa janela', summary: 'Ler a sinopse sem parar de assistir',
    body: <P><B>Voltar</B> no player leva à página do título com o vídeo tocando no canto. OK na janela volta à tela cheia; Voltar de novo fecha o vídeo e guarda onde parou.</P>,
  },
  {
    id: 'dublagem', icon: AudioLines, title: 'Dublagem sincronizada', summary: 'A imagem de uma fonte com o áudio em português de outra',
    body: <P>A TV acha o ponto certo da dublagem, abre o player já dublado e confere o resto enquanto você assiste. Onde uma versão tem cenas a mais ou a menos, o áudio se ajusta sozinho.</P>,
  },
  {
    id: 'importar', icon: RefreshCw, title: 'Addons do PC', summary: 'Copiar os addons do site pela rede de casa',
    body: <P><B>Ajustes → Importar do StreamHub do PC</B> copia os addons do site, com o login dele. Os que a TV já tinha não duplicam.</P>,
  },
]

const WINDOWS: Topic[] = [
  {
    id: 'app', icon: MonitorPlay, title: 'Os programas de computador', summary: 'Animes e Filmes e Séries em janela própria',
    body: <P>São os mesmos apps do celular com uma interface de computador, para <B>Windows</B> e Linux, sem precisar do servidor. No Windows, o WebView2 já vem com o sistema atualizado (10 ou 11).</P>,
  },
  {
    id: 'teclado', icon: Keyboard, title: 'Teclado', summary: 'Atalhos do player e do app',
    body: <ul className="mt-2 space-y-1">
      <Li><B>Espaço</B> pausa, <B>← →</B> voltam e avançam 10 s, <B>↑ ↓</B> mudam o volume e <B>M</B> tira o som.</Li>
      <Li><B>F</B> ou clique duplo põe em tela cheia; <B>N</B> vai para o próximo episódio; <B>Esc</B> sai da tela cheia e, depois, fecha o player.</Li>
      <Li>No app, <B>Ctrl+K</B> abre a busca; <B>Esc</B>, <B>Alt+←</B> ou o botão lateral do mouse voltam uma tela.</Li>
    </ul>,
    show: isDesktop ? { to: '/', target: 'buscar', title: 'Buscar', text: 'Ctrl+K traz você para cá de qualquer tela.' } : undefined,
  },
  {
    id: 'player', icon: AudioLines, title: 'Player', summary: 'Áudio, legenda e a resolução de verdade',
    body: <>
      <P>O vídeo abre na própria janela. Os botões de baixo trocam o <B>áudio</B> e a <B>legenda</B>, e “Pular abertura” aparece quando os tempos são conhecidos. No canto fica a resolução real do vídeo, com um aviso quando a fonte anunciou mais do que entrega.</P>
      <P>Legendas em imagem (PGS e VobSub) não aparecem, e HEVC ou 4K dependem da placa de vídeo.</P>
    </>,
  },
  {
    id: 'atualizacao', icon: Download, title: 'Atualização', summary: 'O programa troca a si mesmo pela versão nova',
    body: <P>Ele procura uma versão nova ao abrir (no máximo a cada 12 horas) e em <B>Ajustes → Atualização do app</B>. Baixa, confere se o arquivo é o da release e, em <B>Instalar e reabrir</B>, troca o antigo pelo novo.</P>,
  },
]

const SITE: Topic[] = [
  {
    id: 'app', icon: Library, title: 'O site', summary: 'Pesquisar, baixar, organizar e assistir no navegador',
    body: <P>É a parte do StreamHub que roda num computador da casa, com Docker, e abre no navegador. Tem as abas <B>Filmes e Séries</B> e <B>Animes</B>, a biblioteca com os seus arquivos e os downloads. Os apps não dependem dele.</P>,
  },
  {
    id: 'baixar', icon: Download, title: 'Buscar e baixar', summary: 'Indexadores, filtros e o disco de destino',
    body: <>
      <P><B>Buscar downloads</B>, na página do título, procura nos indexadores do Prowlarr e mostra resolução, tamanho, idioma e quantas pessoas compartilham. Você escolhe o disco e a pasta, e em pacotes de temporada marca só os episódios que quer.</P>
      <P><B>Assistir</B> toca o torrent sem guardar: o arquivo é apagado 10 minutos depois que o player fecha.</P>
    </>,
  },
  {
    id: 'biblioteca', icon: Bookmark, title: 'Biblioteca e player', summary: 'Seus vídeos, com progresso por episódio',
    body: <P>Os vídeos das pastas registradas aparecem sozinhos, com nota, gêneros e “Continuar assistindo”. O player troca áudio e legenda, tem próximo episódio e, sem legenda em português no arquivo, procura uma nos addons e a sincroniza com as falas.</P>,
  },
  {
    id: 'addons', icon: Puzzle, title: 'Addons e dublagem', summary: 'As mesmas fontes dos apps, e um MKV dublado para a TV',
    body: <>
      <P>Em <B>Addons</B> você explora catálogos, instala pelo link e descobre novos. Os endereços ficam cifrados no banco.</P>
      <P><B>Baixar dublado</B> gera um arquivo com a dublagem já sincronizada como faixa principal e o áudio original como segunda.</P>
    </>,
  },
  {
    id: 'discos', icon: HardDrive, title: 'Armazenamento', summary: 'Discos, pastas e espaço livre',
    body: <P>Registre as pastas por tipo (filme, série, anime ou geral) e escolha a padrão de cada um. O site testa a gravação e avisa quando o espaço está acabando. Os discos são os do computador onde ele roda.</P>,
  },
]

export const TABS: { id: string; name: string; topics: Topic[] }[] = [
  { id: 'animes', name: 'Animes', topics: ANIMES },
  { id: 'filmes', name: 'Filmes', topics: FILMES },
  { id: 'tv', name: 'TV', topics: TV },
  { id: 'windows', name: 'Windows', topics: WINDOWS },
  { id: 'site', name: 'Site', topics: SITE },
]
