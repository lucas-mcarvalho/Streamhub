import { useEffect, useState, type ReactNode } from 'react'
import { useLocation } from 'react-router-dom'
import { Bookmark, Captions, ChevronDown, Download, Gauge, Home, LifeBuoy, Magnet, Menu, Palette, PlayCircle, Puzzle, Search, ShieldCheck, Tv, Zap } from 'lucide-react'
import { PageHeader } from '../components/cards'
import { isAndroid, isDesktop } from '../lib/native'
import { card, Pill } from '../components/ui'

type Topic = { id: string; icon: typeof Home; title: string; summary: string; body: ReactNode }

const P = ({ children }: { children: ReactNode }) => <p className="mt-2 text-sm leading-relaxed text-fg/85">{children}</p>
const Li = ({ children }: { children: ReactNode }) => <li className="ml-4 list-disc text-sm leading-relaxed text-fg/85 marker:text-accent-400">{children}</li>
const B = ({ children }: { children: ReactNode }) => <b className="font-semibold text-fg">{children}</b>

const TOPICS: Topic[] = [
  ...(isDesktop ? [{
    id: 'computador', icon: Tv, title: 'No computador', summary: 'Player, teclado e o que muda em relação ao celular',
    body: <ul className="mt-2 space-y-1">
      <Li>O vídeo abre no <B>player do próprio app</B>. <B>Espaço</B> pausa, <B>← →</B> voltam e avançam 10 s, <B>↑ ↓</B> mudam o volume, <B>F</B> ou clique duplo põe em tela cheia e <B>M</B> tira o som.</Li>
      <Li>Os botões de baixo trocam o <B>áudio</B> e a <B>legenda</B>; numa legenda baixada dá para ajustar o atraso.</Li>
      <Li>Numa série, <B>N</B> vai para o próximo episódio. <B>Esc</B> sai da tela cheia e, depois, fecha o player.</Li>
      <Li>No app, <B>Esc</B> ou <B>Alt + ←</B> volta para a tela anterior.</Li>
      <Li>Onde o guia fala em celular ou em toque, vale o computador e o clique.</Li>
    </ul>,
  }] : []),
  {
    id: 'inicio', icon: Home, title: 'Início', summary: 'A vitrine: o que está em alta e de onde você parou',
    body: <>
      <P>A primeira aba mostra filmes e séries do momento, com dados do <B>The Movie Database</B> (TMDB), em português: nomes, sinopses e episódios traduzidos.</P>
      <ul className="mt-2 space-y-1">
        <Li><B>Destaque do topo</B>: filmes e séries em alta, trocando sozinhos. “Assistir” abre a página do título.</Li>
        <Li><B>Continuar assistindo</B>: cada filme ou série que você começou, com a barra de progresso. Numa série, tocar já abre as fontes do episódio em que parou (ou do próximo). O “×” tira o título da fileira.</Li>
        <Li><B>Recomendados</B>: sugestões a partir do que você assistiu e guardou na Minha lista.</Li>
        <Li><B>Explorar por categoria</B>: escolha Filmes ou Séries e toque num gênero para ver o catálogo dele, com opções de ordem.</Li>
        <Li><B>Fileiras</B>: em alta, lançamentos, populares, filmes em português e alguns gêneros. “Ver tudo” abre a lista completa, que carrega mais ao rolar.</Li>
      </ul>
    </>,
  },
  {
    id: 'buscar', icon: Search, title: 'Buscar', summary: 'Ache um filme ou série pelo nome ou por gênero',
    body: <>
      <P>Digite o nome em português ou o original: <i>Um Sonho de Liberdade</i> e <i>The Shawshank Redemption</i> dão no mesmo. Os resultados trazem filmes e séries juntos.</P>
      <P>Sem digitar nada, escolha <B>Filmes</B> ou <B>Séries</B> e toque num gênero para ver os mais populares dele.</P>
    </>,
  },
  {
    id: 'titulo', icon: Tv, title: 'Página do filme ou série', summary: 'Sinopse, temporadas, episódios e o botão de assistir',
    body: <>
      <ul className="mt-2 space-y-1">
        <Li><B>Assistir / Continuar</B>: num filme, abre as fontes (e o player continua de onde parou). Numa série, abre o episódio em que você parou ou o próximo que ainda não viu.</Li>
        <Li><B>“+”</B>: guarda o título na Minha lista.</Li>
        <Li><B>Temporadas e episódios</B>: com imagem, título, data e resumo. O ✓ verde marca os que você viu até o fim; a barrinha mostra onde parou. Episódios que ainda não estrearam aparecem apagados, com a data de estreia.</Li>
        <Li><B>Especiais</B> (temporada 0) ficam por último.</Li>
        <Li><B>Parecidos</B>: no fim da página, outros filmes ou séries do mesmo tema.</Li>
      </ul>
    </>,
  },
  {
    id: 'fontes', icon: PlayCircle, title: 'Fontes e player', summary: 'Como escolher a fonte do episódio e usar o player',
    body: <>
      <P>Ao tocar em Assistir ou num episódio, sobe o painel de <B>fontes</B>: cada addon instalado é consultado ao mesmo tempo, e as respostas aparecem conforme chegam (“Consultando…” mostra quem falta).</P>
      <ul className="mt-2 space-y-1">
        <Li>A ordem já é a <B>recomendada</B>: as que tocam na hora (⚡ TorBox) e as mais compartilhadas primeiro, em boa qualidade; com o áudio em <B>Dublado</B> (Mais → Reprodução), as dubladas vêm na frente. Fontes reprovadas no teste vão para o fim.</Li>
        <Li>Selos: <Pill tone="good">Dublado</Pill> tem áudio em português (dos sites brasileiros, “DUAL” é português + inglês); <Pill tone="good">Legenda PT</Pill> tem legenda em português embutida; <Pill tone="warn">Sem PT-BR</Pill> lista os idiomas e nenhum é português.</Li>
        <Li>Filtros: <B>Dublado</B>, <B>Português</B> (dublado ou legendado), <B>1080p ou mais</B>, <B>⚡ TorBox</B> e um por addon.</Li>
        <Li>Cada fonte mostra a resolução anunciada, o addon, tamanho, codec (HEVC economiza dados com a mesma imagem) e o resultado do teste, se já foi feito.</Li>
      </ul>
      <P><B>No player</B>: toque duplo nas laterais volta ou avança 10 s; o botão de legenda escolhe a faixa; a engrenagem troca o áudio (português, inglês…); “Próximo episódio” aparece no fim. O selo no canto de cima mostra a resolução real do vídeo (em âmbar quando é menor que a anunciada). Ao sair, o app guarda o ponto exato.</P>
    </>,
  },
  {
    id: 'torrents', icon: Magnet, title: 'Torrents', summary: 'Assistir os torrents do Torrentio direto no celular',
    body: <>
      <P>Fontes marcadas como <Pill><Magnet size={10} />Torrent</Pill> tocam pelo próprio app: ele baixa <B>só o filme ou episódio escolhido</B>, na ordem do vídeo, e o player começa quando o início (e o fim, onde fica o índice do vídeo) chegam. Ao avançar o vídeo, o app passa a baixar a partir dali.</P>
      <P>Antes de abrir o player aparecem as <B>conexões</B> e a <B>velocidade</B>. Quanto mais gente compartilhando, mais rápido começa: prefira fontes com números altos em “Compartilhando”.</P>
      <P>Ao fechar o player, o torrent para e <B>o arquivo é apagado</B>. Não fica nada guardado.</P>
      <P><B>Dados móveis</B>: no 4G, o vídeo inteiro sai do seu plano (o tamanho aparece na fonte; um filme em 1080p tem de 2 a 15 GB), mais um pouco de envio para os outros participantes.</P>
    </>,
  },
  {
    id: 'torbox', icon: Zap, title: 'TorBox', summary: 'Torrents que tocam na hora, sem baixar pelo celular',
    body: <>
      <P>O TorBox é um serviço pago que baixa torrents nos servidores dele. Muitos já estão prontos lá, porque outra pessoa pediu antes. Com a sua chave em <B>Mais → TorBox</B>, o app pergunta ao TorBox quais torrents de cada filme ou episódio estão prontos.</P>
      <P>Esses aparecem com <Pill tone="good"><Zap size={10} className="fill-current" />TorBox</Pill>, primeiro na lista, e tocam <B>na hora, por link direto</B>: começa em segundos, dá para avançar à vontade, o celular não baixa pelo torrent e funciona mesmo com poucas pessoas compartilhando. O filtro <B>⚡ TorBox</B> mostra só eles.</P>
      <P>Os torrents que não estão prontos no TorBox continuam tocando pelo celular, como antes. Se o TorBox falhar numa fonte, o botão <B>Tocar pelo celular</B> usa o torrent normal.</P>
      <P>A chave fica <B>só neste aparelho</B>. Para trocar ou tirar, use Mais → TorBox.</P>
    </>,
  },
  {
    id: 'legendas', icon: Captions, title: 'Legendas', summary: 'Como o app acha a legenda em português',
    body: <>
      <P>Toda vez que você toca um vídeo, o app procura legendas nos addons de legenda (como o OpenSubtitles) pelo episódio <B>e pelo arquivo</B>: o nome e, nos torrents, a “impressão digital” do vídeo. Com isso aparecem primeiro as legendas feitas para aquela versão, que já vêm no tempo certo.</P>
      <P>Com o áudio em <B>Legendado</B>, o player liga sozinho a de <B>português do Brasil</B> (depois, português e inglês). Em <B>Dublado</B>, quando o vídeo tem áudio em português, nenhuma legenda é ligada sozinha (só as forçadas, de placas e letreiros); quando não tem, liga a legenda em português. As legendas são convertidas no próprio aparelho: acentos quebrados (como “nÃ£o”) são corrigidos e formatos como ASS viram texto simples.</P>
      <P>Se o vídeo não tem legenda em português e os addons não acharam nenhuma, o player avisa. As outras ficam no botão de legendas.</P>
    </>,
  },
  {
    id: 'atualizacao', icon: Download, title: 'Atualização', summary: 'Instalar a versão nova sem perder nada',
    body: <>
      <P>O app procura uma versão nova nas releases do projeto no GitHub ao abrir (no máximo a cada 12 horas) e em <B>Mais → Atualização do app → Procurar</B>.</P>
      <P>Quando há uma, aparece um aviso no Início. <B>Baixar e instalar</B> baixa o APK, confere se ele é o mesmo da release e abre o instalador do Android. Na primeira vez, o Android pede para permitir “instalar apps desconhecidos” para o app Filmes e Séries: permita, volte e toque em <B>Instalar</B>.</P>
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
    id: 'lista', icon: Bookmark, title: 'Minha lista', summary: 'Os filmes e séries que você guardou para ver',
    body: <P>Tudo que você marcou com “+”, do mais recente ao mais antigo, com o ponto em que parou. A lista e o histórico ficam <B>só neste aparelho</B>: não há conta nem login.</P>,
  },
  {
    id: 'addons', icon: Puzzle, title: 'Addons', summary: 'De onde vêm os episódios: instalar, ligar e ordenar',
    body: <>
      <P>O app não hospeda vídeos: ele pergunta aos <B>addons</B>, serviços no padrão do Stremio que dizem onde cada filme ou episódio está. Na primeira abertura, o app instala os indicados:</P>
      <ul className="mt-2 space-y-1">
        <Li><Pill>catálogo</Pill> <B>The Movie Database</B>: o catálogo, os detalhes e os episódios, em português.</Li>
        <Li><Pill tone="warn">torrent</Pill> <B>Torrentio</B>: filmes e séries em até 4K, inclusive os dublados dos sites brasileiros (Comando, BluDV, Mico-Leão). Tocam baixando no celular ou, com o TorBox, na hora.</Li>
        <Li><Pill tone="accent">legendas</Pill> <B>OpenSubtitles</B>: legendas em português para o player.</Li>
      </ul>
      <P>Também já vêm configurados: <B>FrostStream, Torrentio TB, MediaFusion, Meteor, Comet e FenixFlix</B>.</P>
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
    id: 'mais', icon: Menu, title: 'Mais (ajustes)', summary: 'Áudio, legendas, TorBox e dados',
    body: <ul className="mt-2 space-y-1">
      <Li><B>Próximo episódio automático</B>: ao terminar, abre o próximo com o mesmo addon e a melhor fonte dele.</Li>
      <Li><B>Áudio</B>: Dublado (fontes dubladas primeiro e áudio em português no player) ou Legendado (áudio original com legenda em português).</Li>
      <Li><B>Tamanho da legenda</B>: pequena, média ou grande.</Li>
      <Li><B>Fontes de torrent</B>: mostra ou esconde os torrents nas fontes (os que estão prontos no TorBox aparecem sempre).</Li>
      <Li><B>TorBox</B>: a chave da sua assinatura, para os torrents prontos lá tocarem na hora.</Li>
      {!isDesktop && <Li><B>Atualização do app</B>: mostra a versão instalada e procura a mais nova (o app também procura sozinho a cada 12 horas).</Li>}
      {isAndroid && <Li><B>Pasta Documentos/StreamHub</B>: o app guarda nela, sozinho, a lista, o histórico, o progresso e os ajustes. Ela continua no celular se você apagar o app: ao instalar de novo, toque em Recuperar na primeira tela. Por segurança, a chave do TorBox e os addons com link pessoal ficam de fora.</Li>}
      {isAndroid && <Li><B>Apagar todos os dados</B>: deixa o app como recém-instalado e apaga também a cópia dessa pasta.</Li>}
      <Li><B>Apagar histórico / Esvaziar lista</B>: limpa o que está salvo no aparelho.</Li>
    </ul>,
  },
  {
    id: 'problemas', icon: LifeBuoy, title: 'Problemas comuns', summary: 'Sem fontes, travando, sem legenda…',
    body: <ul className="mt-2 space-y-1.5">
      <Li><B>Nenhuma fonte</B>: lançamentos novos podem levar algumas horas ou dias para chegar aos addons, e filmes que ainda estão no cinema quase nunca têm fonte boa. Tente “Consultar de novo” ou instale mais addons.</Li>
      <Li><B>Sem dublado</B>: nem todo filme ou série tem versão dublada nos torrents; as dublagens costumam chegar depois do lançamento. Use o filtro <B>Dublado</B> para ver se há alguma.</Li>
      <Li><B>Addon “fora do ar”</B>: são serviços gratuitos de terceiros e às vezes caem; os outros continuam. Tente mais tarde.</Li>
      <Li><B>Vídeo travando</B>: escolha uma fonte <Pill tone="good">Estável</Pill> ou de resolução menor; no 4G, 720p gasta bem menos dados.</Li>
      <Li><B>Sem legenda</B>: no player, toque no botão de legendas; se a fonte já é legendada, a legenda vem embutida na imagem. O player avisa quando não achou nenhuma em português; deixe o OpenSubtitles ligado em Addons.</Li>
      <Li><B>Torrent não começa</B>: com poucas pessoas compartilhando, achar o arquivo demora ou não acontece. Escolha uma fonte com mais “Compartilhando”. Em algumas redes (Wi-Fi de empresa ou escola) os torrents são bloqueados. Com o TorBox, prefira as fontes ⚡.</Li>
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
        {isAndroid ? (
          <div className="lume-tip">
            <span aria-hidden="true" className="lume lume-point" />
            <div><b>Guia do Lume</b><p>Abra um filme ou escolha o episódio de uma série. Toque em Assistir e compare as fontes disponíveis.</p></div>
          </div>
        ) : (
          <div className={card + ' flex items-start gap-3 p-4'}>
            <Gauge size={22} className="mt-0.5 shrink-0 text-accent-400" />
            <p className="text-sm text-fg/85"><B>Em resumo:</B> o catálogo vem do The Movie Database; ao tocar em Assistir, o app pergunta aos seus addons onde o vídeo está, testa a fonte que você escolher e toca no player do celular, dublado ou com legenda em português.</p>
          </div>
        )}
        <ul className="mt-4 space-y-2 pb-6">
          {TOPICS.filter((t) => !(isDesktop && t.id === 'atualizacao')).map((t) => {
            const isOpen = open === t.id
            return (
              <li key={t.id} id={t.id} className={card + ' scroll-mt-20 overflow-hidden'}>
                <button aria-expanded={isOpen} onClick={() => setOpen(isOpen ? null : t.id)} className="flex w-full items-center gap-3 p-4 text-left">
                  <span className={`grid h-10 w-10 shrink-0 place-items-center rounded-xl ${isOpen ? 'bg-accent-500 text-onaccent' : 'bg-accent-500/15 text-accent-400'}`}><t.icon size={20} /></span>
                  <div className="min-w-0 flex-1"><p className="font-bold">{t.title}</p><p className="text-xs text-muted">{t.summary}</p></div>
                  <ChevronDown size={18} className={`shrink-0 text-muted transition-transform ${isOpen ? 'rotate-180' : ''}`} />
                </button>
                {isOpen && <div className="animate-fade border-t border-line/50 px-4 pb-4 pt-1">
                  {isAndroid && <span aria-hidden="true" className={`lume topic-lume ${t.id === 'inicio' ? 'lume-popcorn' : t.id === 'fontes' ? 'lume-clap' : 'lume-point'}`} />}
                  {t.body}</div>}
              </li>
            )
          })}
        </ul>
      </div>
    </div>
  )
}
