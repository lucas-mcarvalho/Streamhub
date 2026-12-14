import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chooseFile, isEpisode } from '../src/lib/torbox'
import { score, type Source } from '../src/lib/addons'

// arquivos como o TorBox lista (o número do arquivo nem sempre é o mesmo do addon)
const dune = [
  { id: 0, name: 'Duna - Parte Dois/BAIXAR OUTROS FILMES.url', short_name: 'BAIXAR OUTROS FILMES.url', size: 210 },
  { id: 3, name: 'Duna - Parte Dois/Comando.LA - Duna - Parte Dois 2024 1080p FULL HD WEB-DL DUAL 5.1.mkv', short_name: 'Comando.LA - Duna - Parte Dois 2024 1080p FULL HD WEB-DL DUAL 5.1.mkv', size: 9205534065 },
  { id: 1, name: 'Duna - Parte Dois/Comando.LA.url', size: 45 },
]
const season = [
  { id: 19, name: 'GF/Gravity.Falls.S01E01.Tourist.Trapped.mkv', size: 900 },
  { id: 0, name: 'GF/Gravity.Falls.S01E02.The.Legend.mkv', size: 1000 },
  { id: 2, name: 'GF/Gravity.Falls.S01E03.Headhunters.mkv', size: 950 },
]

test('TorBox: arquivo pelo nome que o addon informou, mesmo com outro número', () => {
  assert.equal(chooseFile(dune, { filename: 'Comando.LA - Duna - Parte Dois 2024 1080p FULL HD WEB-DL DUAL 5.1.mkv', fileIdx: 0 })?.id, 3)
  assert.equal(chooseFile(season, { filename: 'Gravity.Falls.S01E03.Headhunters.mkv', fileIdx: 7 })?.id, 2)
})

test('TorBox: sem nome, o número só vale se for um vídeo; senão o maior vídeo', () => {
  assert.equal(chooseFile(season, { fileIdx: 19 })?.id, 19)
  assert.equal(chooseFile(dune, { fileIdx: 0 })?.id, 3, 'o arquivo 0 é um .url: fica o vídeo')
  assert.equal(chooseFile(season, {})?.id, 0)
  assert.equal(chooseFile([{ id: 0, name: 'leia.txt', size: 5 }], {}), undefined)
})

const torrent = (over: Partial<Source> = {}): Source => ({
  key: 'k', addon: 'Torrentio', addonUrl: 'u', kind: 'TORRENT', name: '', description: '', headers: {}, subtitles: [],
  resolution: 1080, ptbr: false, dub: false, seeders: 1, infoHash: 'a'.repeat(40), ...over,
})

test('TorBox: torrent pronto lá vai à frente, mesmo com 1 seeder', () => {
  const http720 = torrent({ kind: 'HTTP', resolution: 720, infoHash: undefined, url: 'https://x' })
  assert.ok(score(torrent(), undefined, true) > score(http720))
  assert.ok(score(torrent(), undefined, true) > score(torrent({ seeders: 200 })))
  assert.ok(score(torrent(), undefined, false) < score(torrent({ seeders: 200 })))
})

test('número do episódio no nome do arquivo', () => {
  assert.ok(isEpisode('[Erai-raws] Sousou no Frieren - 07 [1080p][HEVC][F6FB39ED].mkv', 7))
  assert.ok(isEpisode('Gravity.Falls.S01E03.Headhunters.mkv', 3))
  assert.ok(isEpisode('Show Episódio 5.mp4', 5))
  assert.ok(isEpisode('[Grupo] Show [05v2].mkv', 5))
  assert.ok(isEpisode('One Piece - 1100 (1080p).mkv', 1100))
  assert.ok(!isEpisode('[Erai-raws] Sousou no Frieren - 07 [1080p][HEVC][F6FB39ED].mkv', 1))
  assert.ok(!isEpisode('[Erai-raws] Sousou no Frieren - 15 [1080p].mkv', 5))
  assert.ok(!isEpisode('[Erai-raws] Sousou no Frieren - 28 [1080p].mkv', 8))
  assert.ok(!isEpisode('Show.S01E10.1080p.WEB-DL.DDP5.1.H.264.mkv', 1))
  assert.ok(!isEpisode('Movie.2024.1080p.WEB-DL.E-AC-3.mkv', 3))
})

test('pacote de temporada: o "arquivo 0" do addon não é o do TorBox, vale o número do episódio', () => {
  // como o TorBox lista o pacote do Nyaa Anime BR: o arquivo 0 é o episódio 07
  const batch = [7, 28, 26, 23, 22, 1, 2, 10].map((ep, id) => ({ id, name: `[Erai-raws] Sousou no Frieren - ${String(ep).padStart(2, '0')} [1080p][HEVC][X].mkv`, size: 700 + ep }))
  assert.equal(chooseFile(batch, { fileIdx: 0, episodes: [1, 1, 1] })?.id, 5)
  assert.equal(chooseFile(batch, { fileIdx: 0, episodes: [7] })?.id, 0, 'o arquivo 0 é mesmo o episódio 7')
  assert.equal(chooseFile(batch, { fileIdx: 0, episodes: [] })?.id, 0, 'sem saber o episódio, fica o que o addon disse')
  // o nome informado pelo addon continua valendo antes de tudo
  assert.equal(chooseFile(batch, { filename: '[Erai-raws] Sousou no Frieren - 10 [1080p][HEVC][X].mkv', episodes: [1] })?.id, 7)
})

test('pacote com várias temporadas: o episódio da temporada certa', () => {
  const pack = [[1, 5], [2, 5], [3, 5], [3, 4]].map(([se, ep], id) => ({ id, name: `Breaking Bad/Season ${se}/Breaking.Bad.S0${se}E0${ep}.1080p.BluRay.x264.mkv`, size: 2000 + id }))
  assert.equal(chooseFile(pack, { episodes: [5], season: 2 })?.id, 1)
  assert.equal(chooseFile(pack, { episodes: [5], season: 3 })?.id, 2)
  assert.ok(isEpisode('Show.3x05.HDTV.mkv', 5, 3))
  assert.ok(!isEpisode('Show.2x05.HDTV.mkv', 5, 3))
  assert.ok(!isEpisode('Movie.2020.DDP5.1x264.mkv', 5, 1), 'som 5.1 não é temporada e episódio')
  // sem temporada no nome, vale só o número
  assert.ok(isEpisode('Show - 05.mkv', 5, 3))
})
