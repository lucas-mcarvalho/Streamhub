import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rankSubtitles, releaseGroup, similarity, subtitleExtra } from '../src/lib/addons'

test('grupo do release e semelhança com o vídeo', () => {
  assert.equal(releaseGroup('[SubsPlease] Show - 01 (1080p) [ABCD].mkv'), 'subsplease')
  assert.equal(releaseGroup('Show.S01E01.1080p.WEB-DL.x264-GROUP.mkv'), 'group')
  assert.equal(similarity('Show.S01E01.1080p.WEB-DL.x264-GROUP.mkv', 'Show.S01E01.1080p.WEB-DL.x264-GROUP.pt-br.srt'), 3 + 3)
  assert.equal(similarity('[SubsPlease] Show - 01 (1080p).mkv', undefined), 0)
})

test('pedido de legenda com hash, tamanho e nome do arquivo', () => {
  assert.equal(subtitleExtra({ filename: 'a b.mkv', videoHash: '0123456789abcdef', videoSize: 42 }), 'videoHash=0123456789abcdef&videoSize=42&filename=a%20b.mkv')
  assert.equal(subtitleExtra({}), undefined)
})

test('PT-BR primeiro; dentro dele, a da mesma versão do vídeo; repetidas e outras línguas saem', () => {
  const r = rankSubtitles([
    { url: 'e', lang: 'eng', from: 'OS', order: 0 },
    { url: 'a', lang: 'pob', from: 'OS', order: 1, release: 'Outro.Release.720p-XYZ' },
    { url: 'b', lang: 'pob', from: 'OS', order: 2, release: '[SubsPlease] Show - 01 (1080p)' },
    { url: 'a', lang: 'pob', from: 'OS', order: 3 },
    { url: 'p', lang: 'por', from: 'OS', order: 4 },
    { url: 'f', lang: 'fre', from: 'OS', order: 5 },
  ], '[SubsPlease] Show - 01 (1080p) [ABCD].mkv')
  assert.deepEqual(r.map((x) => x.url), ['b', 'a', 'p', 'e'])
  assert.equal(r[0].lang, 'pt-BR')
  assert.equal(r[0].sameRelease, true)
  assert.match(r[0].label, /mesma versão/)
  assert.equal(r[2].lang, 'pt')
})
