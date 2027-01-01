import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { isAss, mergeAss, parseSubtitles, subtitleAt } from '../src/lib/subtitles'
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

test('frases de agora: simultâneas ficam, repetidas saem, e o atraso vale', () => {
  const cues = [{ start: 1, end: 5, text: 'Placa' }, { start: 2, end: 4, text: 'Oi' }, { start: 2.01, end: 4, text: 'Oi' }, { start: 4, end: 6, text: 'Tchau' }]
  assert.equal(subtitleAt(cues, 3), 'Placa\nOi')
  assert.equal(subtitleAt(cues, 4), 'Placa\nTchau')
  assert.equal(subtitleAt(cues, 4, 1), 'Placa\nOi')
  assert.equal(subtitleAt(cues, 7), '')
})

test('ASS lido em pedaços: um cabeçalho, cada frase uma vez, estilos e posição intactos', () => {
  const head = '[Script Info]\r\nPlayResY: 1080\r\n\r\n[V4+ Styles]\r\nStyle: Placa,Arial,60\r\n\r\n[Events]\r\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\r\n'
  const a = 'Dialogue: 0,0:00:01.00,0:00:03.00,Placa,,0,0,0,,{\\an8\\pos(960,80)}Escola\r\n', b = 'Dialogue: 0,0:00:02.00,0:00:04.00,Default,,0,0,0,,Bom dia\r\n'
  const once = mergeAss('', head + a)
  const both = mergeAss(once, head + a + b)
  assert.ok(isAss(both) && !isAss('WEBVTT\n\n'))
  assert.equal(both.match(/\[Events\]/g)?.length, 1)
  assert.equal(both.match(/Escola/g)?.length, 1)
  assert.ok(both.includes('{\\an8\\pos(960,80)}Escola'))
  assert.deepEqual(parseSubtitles(both).map((c) => c.text), ['Escola', 'Bom dia'])
})
