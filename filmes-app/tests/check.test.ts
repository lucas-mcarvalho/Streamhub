import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { judge, parseM3u8, resolutionClass, tier } from '../src/lib/check'

const src = { resolution: 1080, codec: undefined, sizeBytes: undefined }
const fast = { ok: true, status: 206, ttfbMs: 300, bytes: 10e6, ms: 2000, ranged: true, seekOk: true }

test('fonte rápida, 1080p real e boa taxa: estável', () => {
  const c = judge({ ...fast, width: 1920, height: 1080, bitrate: 5e6, durationMs: 1440e3, total: 900e6 }, src)
  assert.equal(c.verdict, 'ESTAVEL')
  assert.equal(c.real, 1080)
  assert.equal(c.issues.length, 0)
})

test('anuncia 1080p mas o vídeo é 720p: ressalva com as duas resoluções', () => {
  const c = judge({ ...fast, width: 1280, height: 720, bitrate: 2e6 }, src)
  assert.equal(c.verdict, 'ATENCAO')
  assert.match(c.issues.join(' '), /anuncia 1080p, mas o vídeo é 720p/)
})

test('fonte mais lenta que o vídeo: instável', () => {
  const c = judge({ ...fast, bytes: 1e6, ms: 4000, width: 1920, height: 1080, bitrate: 6e6 }, src)
  assert.equal(c.verdict, 'INSTAVEL')
})

test('1080p com taxa baixíssima: avisa que parece ampliado', () => {
  const c = judge({ ...fast, width: 1920, height: 1080, bitrate: 0.8e6 }, src)
  assert.equal(c.tier, 'BAIXA')
  assert.equal(c.verdict, 'ATENCAO')
})

test('taxa estimada pelo tamanho e duração quando o vídeo não informa', () => {
  const c = judge({ ...fast, total: 360e6, width: 1920, height: 1080 }, src, 24)
  assert.equal(Math.round(c.bitrateMbps! * 10) / 10, 2)
})

test('sem resposta: fora do ar', () => {
  assert.equal(judge({ ok: false, status: 404, ttfbMs: 0, bytes: 0, ms: 0, ranged: false }, src).verdict, 'OFFLINE')
})

test('classe da resolução aceita imagem larga e HEVC rende mais', () => {
  assert.equal(resolutionClass(1920, 800), 1080)
  assert.equal(resolutionClass(3840, 1600), 2160)
  // imagem real pede mais bits que anime: 1080p H.264 a 2,5 Mb/s é pouco; um WEB-DL de 6 Mb/s é bom
  assert.equal(tier(1080, 2.5)[0], 'BAIXA')
  assert.equal(tier(1080, 4)[0], 'MEDIA')
  assert.equal(tier(1080, 4, 'HEVC')[0], 'BOA')
  assert.equal(tier(1080, 6)[0], 'BOA')
  assert.equal(tier(1080, 12)[0], 'ALTA')
})

test('playlist HLS: escolhe a melhor qualidade e lê os trechos', () => {
  const master = '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nhi/index.m3u8\n'
  const m = parseM3u8(master, 'https://cdn.test/v/master.m3u8')
  assert.equal(m.variants[0].url, 'https://cdn.test/v/hi/index.m3u8')
  assert.equal(m.variants[0].height, 1080)
  const media = '#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:10.000,\n/seg?a=1\n#EXTINF:4.5,\nseg2.ts\n#EXT-X-ENDLIST\n'
  const p = parseM3u8(media, 'https://x.test/api/v/s6?playlist=.m3u8')
  assert.deepEqual(p.segments.map((x) => x.url), ['https://x.test/seg?a=1', 'https://x.test/api/v/seg2.ts'])
  assert.equal(p.duration, 14.5)
  assert.equal(p.vod, true)
})
