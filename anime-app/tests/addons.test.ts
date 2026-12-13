import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { baseTitle, episodeIn, normalize, parseStream, pick, resourceUrl, resolutionOf, score, type Addon } from '../src/lib/addons'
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
