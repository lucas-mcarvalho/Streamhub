import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { baseTitle, episodeIn, normalize, parseStream, pick, resourceUrl, resolutionOf, score, type Addon } from '../src/lib/addons'
import { hardsub } from '../src/lib/player'
import { videoIds, type Anime, type Mapping } from '../src/lib/anilist'

const addon = (over: Partial<Addon['manifest']> = {}): Addon => ({
  url: 'https://x.test/manifest.json', enabled: true,
  manifest: { id: 'x', name: 'X', types: ['series', 'movie'], resources: ['stream'], idPrefixes: ['kitsu:', 'tt'], ...over },
})

test('normaliza links de addon', () => {
  assert.equal(normalize('stremio://a.test/abc/manifest.json'), 'https://a.test/abc/manifest.json')
  assert.equal(normalize('https://a.test/abc/'), 'https://a.test/abc/manifest.json')
  assert.throws(() => normalize('a.test'))
})

test('escolhe o primeiro id que o addon aceita e monta a URL sem codificar os dois-pontos', () => {
  const a = addon()
  const p = pick(a, 'stream', ['series', 'anime'], ['anilist:1:2', 'kitsu:7:2', 'tt1:1:2'])
  assert.deepEqual(p, { type: 'series', id: 'kitsu:7:2' })
  assert.equal(resourceUrl(a, 'stream', 'series', 'kitsu:7:2'), 'https://x.test/stream/series/kitsu:7:2.json')
  assert.equal(pick(addon({ idPrefixes: ['afhd:'] }), 'stream', ['series'], ['kitsu:7:2']), null)
})

test('lê resolução, tamanho, PT-BR e tipo da fonte', () => {
  const s = parseStream({ url: 'https://cdn.test/v.mp4', name: 'Nika\n1080p', title: 'Ep 5 Legendado 💾 1.2 GB x265' }, addon())!
  assert.equal(s.kind, 'HTTP')
  assert.equal(s.resolution, 1080)
  assert.equal(s.ptbr, true)
  assert.equal(s.codec, 'HEVC')
  assert.equal(Math.round(s.sizeBytes! / 1024 ** 2), 1229)
  const t = parseStream({ infoHash: 'abc', title: '[Sub] Show - 05 (720p)\n👤 42 💾 300 MB' }, addon())!
  assert.equal(t.kind, 'TORRENT')
  assert.equal(t.seeders, 42)
  assert.ok(score(s) > score(t), 'link direto vem antes de torrent')
  assert.equal(resolutionOf('4K HDR'), 2160)
})

test('ids do episódio: Kitsu e AniList contam da entrada; IMDb usa temporada da série', () => {
  const a = { id: 101, format: 'TV', genres: [] } as unknown as Anime
  const m: Mapping = { kitsu: 50, imdb: 'tt99', mal: 5, episodes: { 3: { number: 3, season: 2, episode: 3 } } }
  assert.deepEqual(videoIds(a, m, 3), ['kitsu:50:3', 'tt99:2:3', 'anilist:101:3', 'mal:5:3'])
  assert.deepEqual(videoIds({ ...a, format: 'MOVIE' }, m), ['kitsu:50', 'tt99', 'anilist:101', 'mal:5'])
})

test('ponte: nome-base e episódio pela temporada da série', () => {
  assert.equal(baseTitle('Black Clover 2nd Season'), 'black clover')
  assert.equal(baseTitle('Black Clover Season 2'), 'black clover')
  assert.equal(baseTitle('Shingeki no Kyojin Part 2'), 'shingeki no kyojin')
  const vids = [
    { id: 'a1', season: 1, episode: 1 }, { id: 'a170', season: 1, episode: 170 },
    { id: 'b1', season: 2, episode: 1 }, { id: 'b2', season: 2, episode: 2 },
  ]
  assert.equal(episodeIn(vids, { types: [], ids: [], episode: 1, season: 2, seasonEpisode: 1, absolute: 171 }, false)?.id, 'b1')
  assert.equal(episodeIn(vids, { types: [], ids: [], episode: 1 }, false), undefined, 'sem temporada: não chuta')
  const flat = [{ id: 'x170', episode: 170 }, { id: 'x171', episode: 171 }]
  assert.equal(episodeIn(flat, { types: [], ids: [], episode: 1, absolute: 171 }, false)?.id, 'x171')
  assert.equal(episodeIn(flat, { types: [], ids: [], episode: 170 }, true)?.id, 'x170')
})

test('POR-BR dos releases multi-legendas conta como PT-BR', () => {
  assert.equal(parseStream({ infoHash: 'a'.repeat(40), title: '[Erai-raws] Show - 01 [1080p][Multiple Subtitle] [ENG][POR-BR][SPA-LA]' }, addon())!.ptbr, true)
})

test('fonte de torrent: hash, arquivo, trackers e o nome do arquivo para a legenda', async () => {
  const { parseStream } = await import('../src/lib/addons')
  const t = parseStream({
    name: '[p2p] Aniscraper 1080P', description: '🎬 [SubsPlease] Sousou no Frieren - 01 (1080p) [F02B9CEE].mkv\n📏 1.5 GiB | 🌱 116',
    infoHash: 'ABCDEF0123456789ABCDEF0123456789ABCDEF01', fileIdx: 2, sources: ['tracker:udp://t.test:1337/announce', 'dht:abc'],
  }, addon())!
  assert.equal(t.kind, 'TORRENT')
  assert.equal(t.infoHash, 'abcdef0123456789abcdef0123456789abcdef01')
  assert.equal(t.fileIdx, 2)
  assert.deepEqual(t.trackers, ['udp://t.test:1337/announce'])
  assert.equal(t.filename, '[SubsPlease] Sousou no Frieren - 01 (1080p) [F02B9CEE].mkv')
  assert.equal(t.seeders, 116)
})

test('torrent com muita gente compartilhando fica logo atrás do link direto; com pouca, bem atrás', () => {
  const base = { key: 'k', addon: 'A', addonUrl: 'u', name: '', description: '', headers: {}, resolution: 1080, ptbr: false, dub: false, subtitles: [] }
  const http = score({ ...base, kind: 'HTTP' })
  const many = score({ ...base, kind: 'TORRENT', seeders: 120 })
  const few = score({ ...base, kind: 'TORRENT', seeders: 1 })
  assert.ok(http > many && many > few)
  // 4K em torrent conta como 1080p; PT-BR pesa mais que a resolução entre os torrents
  assert.equal(score({ ...base, kind: 'TORRENT', seeders: 120, resolution: 2160 }), many)
  assert.ok(score({ ...base, kind: 'TORRENT', seeders: 20, ptbr: true }) > score({ ...base, kind: 'TORRENT', seeders: 120, resolution: 2160 }))
})

test('bandeiras do Torrentio: 🇵🇹 conta como PT-BR; idiomas listados sem português marcam "sem PT-BR"', () => {
  const cr = parseStream({ infoHash: 'a'.repeat(40), name: 'Torrentio\n1080p', title: '[Erai-raws] Black Clover 2nd Season - 10 [1080p CR WEBRip HEVC AAC][MultiSub]\n👤 227 💾 730.97 MB ⚙️ NyaaSi\nMulti Subs / 🇬🇧 / 🇷🇺 / 🇮🇹 / 🇵🇹 / 🇪🇸' }, addon())!
  assert.equal(cr.ptbr, true)
  assert.equal(cr.noPtbr, false)
  const iq = parseStream({ infoHash: 'b'.repeat(40), name: 'Torrentio\n4k', title: '[Doomdos] - Black Clover - S02E10 [2160p IQ WEB-DL]\n👤 49 💾 704.54 MB ⚙️ NyaaSi\n🇬🇧 / 🇨🇳 / 🇻🇳 / 🇮🇩 / 🇲🇾 / 🇹🇭' }, addon())!
  assert.equal(iq.ptbr, false)
  assert.equal(iq.noPtbr, true)
  assert.ok(score(cr) > score(iq), 'a versão com legenda PT-BR vai à frente do 4K sem')
  // sem bandeiras não dá para saber: não marca
  assert.equal(parseStream({ infoHash: 'c'.repeat(40), title: '[SubsPlease] Black Clover - 180 (1080p).mkv' }, addon())!.noPtbr, false)
})

test('PT-BR em torrent é faixa de legenda (o player liga); em link "Legendado" já vem na imagem', () => {
  const t = parseStream({ infoHash: 'a'.repeat(40), title: '[Erai-raws] Show - 10 [1080p][MultiSub]\n🇬🇧 / 🇵🇹' }, addon())!
  assert.equal(hardsub(t), false)
  assert.equal(hardsub({ ...t, kind: 'HTTP', url: 'https://cdn/x.mkv' }), false, 'pelo TorBox continua sendo faixa')
  const link = parseStream({ url: 'https://x/ep10.mp4', title: 'Black Clover T02 EP10 Legendado' }, addon())!
  assert.equal(hardsub(link), true)
})
