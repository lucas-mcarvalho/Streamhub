import { useEffect, useState, type ReactNode } from 'react'
import { useLocation } from 'react-router-dom'
import { Bookmark, ChevronDown, Gauge, Home, LifeBuoy, Menu, Palette, PlayCircle, Puzzle, Search, ShieldCheck, Tv } from 'lucide-react'
import { PageHeader } from '../components/cards'
import { card, Pill } from '../components/ui'

type Topic = { id: string; icon: typeof Home; title: string; summary: string; body: ReactNode }

const P = ({ children }: { children: ReactNode }) => <p className="mt-2 text-sm leading-relaxed text-fg/85">{children}</p>
const Li = ({ children }: { children: ReactNode }) => <li className="ml-4 list-disc text-sm leading-relaxed text-fg/85 marker:text-accent-400">{children}</li>
const B = ({ children }: { children: ReactNode }) => <b className="font-semibold text-fg">{children}</b>

const TOPICS: Topic[] = [
  {
    id: 'inicio', icon: Home, title: 'Início', summary: 'A vitrine: o que está em alta e de onde você parou',
    body: <>
      <P>A primeira aba mostra os animes do momento, com dados do <B>AniList</B> (um catálogo grande e atualizado de anime).</P>
      <ul className="mt-2 space-y-1">
        <Li><B>Destaque do topo</B>: os mais comentados da semana, trocando sozinhos. “Assistir” abre a página do anime.</Li>
        <Li><B>Continuar assistindo</B>: cada anime que você começou, com a barra de progresso. Tocar continua do ponto exato; se o episódio acabou, já abre o próximo. O “×” tira o anime da fileira.</Li>
        <Li><B>Em alta, Temporada, Populares e Mais bem avaliados</B>: “Ver tudo” abre a lista completa, que carrega mais ao rolar.</Li>
        <Li>As últimas fileiras vêm dos <B>catálogos dos addons</B> (como os lançamentos do AnimesFHD).</Li>
      </ul>
    </>,
  },
  {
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
      <P><B>No player</B>: toque duplo nas laterais volta ou avança 10 s; o botão de legenda escolhe a faixa (a PT-BR vem ligada quando existe); “Pular abertura” aparece na hora da abertura; “Próximo episódio” aparece no fim. O selo no canto de cima mostra a resolução real do vídeo (em âmbar quando é menor que a anunciada). Ao sair, o app guarda o ponto exato.</P>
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
    id: 'lista', icon: Bookmark, title: 'Minha lista', summary: 'Os animes que você guardou para ver',
    body: <P>Tudo que você marcou com “+”, do mais recente ao mais antigo, com o episódio em que parou. A lista e o histórico ficam <B>só neste aparelho</B>: não há conta nem login.</P>,
  },
  {
    id: 'addons', icon: Puzzle, title: 'Addons', summary: 'De onde vêm os episódios: instalar, ligar e ordenar',
    body: <>
      <P>O app não hospeda vídeos: ele pergunta aos <B>addons</B>, serviços no padrão do Stremio que dizem onde cada episódio está. Na primeira abertura, o app instala os indicados para anime em português.</P>
      <ul className="mt-2 space-y-1">
        <Li><Pill tone="good">fontes</Pill> trazem os episódios (AnimesFHD, Nika, Animes BR).</Li>
        <Li><Pill>catálogo</Pill> trazem listas e os ids que os outros addons entendem (Anime Kitsu).</Li>
        <Li><Pill tone="accent">legendas</Pill> trazem legendas em português para o player (OpenSubtitles).</Li>
        <Li><Pill tone="warn">debrid</Pill> como o Torrentio: vêm de torrents e só tocam no celular com um serviço debrid pago (Real-Debrid, TorBox…) configurado no site do addon. Depois de configurar, cole o link novo aqui.</Li>
      </ul>
      <P>Para instalar outro, cole o link do manifest em “Adicionar pelo link”. O botão liga/desliga sem remover; as setas mudam a ordem; a lixeira remove.</P>
    </>,
  },
  {
    id: 'aparencia', icon: Palette, title: 'Tema e cores', summary: 'Claro, escuro, preto e a cor do app',
    body: <>
      <P>Em <B>Mais → Tema</B>: <B>Escuro</B>, <B>Preto (AMOLED)</B>, que poupa bateria em telas OLED, <B>Claro</B> e <B>Automático</B>, que segue o celular.</P>
      <P>Em <B>Cor do aplicativo</B>: vermelho, laranja, amarelo, verde, ciano, azul, roxo ou rosa. A cor muda botões, abas, destaques e o player na hora.</P>
    </>,
  },
  {
    id: 'mais', icon: Menu, title: 'Mais (ajustes)', summary: 'Reprodução, legendas, tradução e dados',
    body: <ul className="mt-2 space-y-1">
      <Li><B>Próximo episódio automático</B>: ao terminar, abre o próximo com o mesmo addon e a melhor fonte dele.</Li>
      <Li><B>Pular abertura sozinho</B>: usa os tempos do AniSkip, que conhece a abertura de muitos animes. Desligado, aparece um botão para pular.</Li>
      <Li><B>Tamanho da legenda</B>: pequena, média ou grande.</Li>
      <Li><B>Mostrar fontes de torrent</B>: só se você configurou um debrid nos addons.</Li>
      <Li><B>Apagar histórico / Esvaziar lista</B>: limpa o que está salvo no aparelho.</Li>
    </ul>,
  },
  {
    id: 'problemas', icon: LifeBuoy, title: 'Problemas comuns', summary: 'Sem fontes, travando, sem legenda…',
    body: <ul className="mt-2 space-y-1.5">
      <Li><B>Nenhuma fonte</B>: lançamentos novos podem levar algumas horas para chegar aos addons. Tente “Consultar de novo”, outro episódio ou instale mais addons. Para temporadas novas, abra a página daquela temporada (em “Temporadas e relacionados”).</Li>
      <Li><B>Addon “fora do ar”</B>: são serviços gratuitos de terceiros e às vezes caem; os outros continuam. Tente mais tarde.</Li>
      <Li><B>Vídeo travando</B>: escolha uma fonte <Pill tone="good">Estável</Pill> ou de resolução menor; no 4G, 720p gasta bem menos dados.</Li>
      <Li><B>Sem legenda</B>: no player, toque no botão de legendas; se a fonte já é legendada, a legenda vem embutida na imagem. Instale o OpenSubtitles em Addons para ter mais opções.</Li>
      <Li><B>Áudio sem imagem ou tela preta</B>: alguns vídeos HEVC/10-bit não rodam em celulares antigos: prefira fontes H.264.</Li>
    </ul>,
  },
]

export default function Guide() {
  const { hash } = useLocation()
  const [open, setOpen] = useState<string | null>(hash.replace('#', '') || 'inicio')
  useEffect(() => { if (hash) document.getElementById(hash.slice(1))?.scrollIntoView({ block: 'start' }) }, [hash])
  return (
    <div className="animate-fade">
      <PageHeader title="Guia" sub="Como funciona cada parte do app" />
      <div className="px-4 pt-4">
        <div className={card + ' flex items-start gap-3 p-4'}>
          <Gauge size={22} className="mt-0.5 shrink-0 text-accent-400" />
          <p className="text-sm text-fg/85"><B>Em resumo:</B> o catálogo vem do AniList; ao tocar num episódio, o app pergunta aos seus addons onde ele está, testa a fonte que você escolher e toca no player do celular, com legenda em português quando houver.</p>
        </div>
        <ul className="mt-4 space-y-2 pb-6">
          {TOPICS.map((t) => {
            const isOpen = open === t.id
            return (
              <li key={t.id} id={t.id} className={card + ' scroll-mt-20 overflow-hidden'}>
                <button onClick={() => setOpen(isOpen ? null : t.id)} className="flex w-full items-center gap-3 p-4 text-left">
                  <span className={`grid h-10 w-10 shrink-0 place-items-center rounded-xl ${isOpen ? 'bg-accent-500 text-onaccent' : 'bg-accent-500/15 text-accent-400'}`}><t.icon size={20} /></span>
                  <div className="min-w-0 flex-1"><p className="font-bold">{t.title}</p><p className="text-xs text-muted">{t.summary}</p></div>
                  <ChevronDown size={18} className={`shrink-0 text-muted transition-transform ${isOpen ? 'rotate-180' : ''}`} />
                </button>
                {isOpen && <div className="animate-fade border-t border-line/50 px-4 pb-4 pt-1">{t.body}</div>}
              </li>
            )
          })}
        </ul>
      </div>
    </div>
  )
}
