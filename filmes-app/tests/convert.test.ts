import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { bestSub, firstAudio, mergeCues, mimeOf, needsConversion, type Track } from '../src/lib/convert'

const t = (codec: string, lang = '', title = '', main = false, forced = false): Track => ({ codec, lang, title, main, forced })

test('escolhe a legenda completa do Brasil dentro do arquivo', () => {
  assert.equal(bestSub([t('ass', 'eng'), t('ass', 'por', 'Portuguese (Portugal)'), t('ass', 'por', 'Signs (Brazil)', false, true), t('ass', 'por', 'Portuguese (Brazil)')]), 3)
  assert.equal(bestSub([t('ass', 'eng', 'English', true), t('ass', 'spa')]), -1)
  // legenda de imagem não dá para converter; "pol" (polonês) não é português
  assert.equal(bestSub([t('hdmv_pgs_subtitle', 'por'), t('subrip', 'pol')]), -1)
  assert.equal(bestSub([t('subrip', 'pt-BR')]), 0)
})

test('áudio principal, ou o português quando se quer dublado', () => {
  const a = [t('eac3', 'por', 'Dublado'), t('aac', 'jpn', '', true)]
  assert.equal(firstAudio(a, false), 1)
  assert.equal(firstAudio(a, true), 0)
  assert.equal(firstAudio([], false), 0)
})

test('converte só quando o navegador não dá conta', () => {
  const v = { codec: 'hevc', profile: 'Main 10', level: 150, pixFmt: 'yuv420p10le' }
  assert.equal(needsConversion({ duration: 1, video: v, audio: [t('aac')], subs: [] }), false)
  assert.equal(needsConversion({ duration: 1, video: v, audio: [t('eac3')], subs: [] }), true)
  assert.equal(needsConversion({ duration: 1, video: v, audio: [t('aac')], subs: [t('ass')] }), true)
  assert.equal(mimeOf(v, true), 'video/mp4; codecs="hvc1.2.4.L150.B0, mp4a.40.2"')
  assert.equal(mimeOf({ codec: 'h264', profile: 'High', level: 41 }, false), 'video/mp4; codecs="avc1.640029"')
  assert.equal(mimeOf({ codec: 'mpeg2video' }, true), null)
})

test('junta a legenda lida depois de pular, sem repetir nem mostrar desenhos', () => {
  const first = mergeCues([], 'WEBVTT\n\n00:05.000 --> 00:07.000\nOlá\n\n00:08.000 --> 00:09.000\nm 0 0 l 100 0 100 50 0 50\n')
  assert.deepEqual(first.map((c) => c.text), ['Olá'])
  const both = mergeCues(first, 'WEBVTT\n\n00:01.000 --> 00:02.000\nAntes\n\n00:05.000 --> 00:07.000\nOlá\n')
  assert.deepEqual(both.map((c) => [c.start, c.text]), [[1, 'Antes'], [5, 'Olá']])
})
