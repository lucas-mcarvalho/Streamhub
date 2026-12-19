import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { checkName, episodeOf, ident, marksFor, releaseName, setMark, verdictOf } from '../src/lib/sourceMatch'

const corra = { titles: ['Corra!', 'Get Out'], year: 2017, movie: true }
const file = (filename: string) => ({ filename, torrent: false })

test('confere o filme pelo nome do arquivo e pelo ano', () => {
  assert.equal(checkName(file('Corra.2017.1080p.BluRay.6CH.x264.DUBLADO-WWW.BLUDV.COM.mp4'), corra).verdict, 'ok')
  assert.equal(checkName(file('Get.Out.2017.2160p.4K.BluRay.x265.10bit.AAC5.1-[YTS.MX].mkv'), corra).verdict, 'ok')
  assert.equal(checkName(file('Scappa - Get Out (2017)  [BluRay Rip 2160p HDR10 ITA-ENG AC3-SUBS] [M@HD].mkv'), corra).verdict, 'ok')
})

test('outro filme com nome parecido: o ano denuncia', () => {
  const r = checkName(file('Corra.Querida.Corra.2022.1080p.AMZN.WEB-DL.DUAL.mkv'), corra)
  assert.equal(r.verdict, 'bad')
  assert.match(r.reason!, /2022/)
})

test('títulos em outra língua com o ano certo ficam sem veredito (nem certo nem errado)', () => {
  assert.equal(checkName(file('Прочь.2017.UHD.Blu-Ray.Remux.2160p.mkv'), corra).verdict, 'unknown')
  assert.equal(checkName(file('Dejame Salir [BluRay Rip][AC3 5.1 Castellano][2016].avi'), corra).verdict, 'unknown')
  // "2020" dentro do nome do site não é ano
  assert.equal(checkName(file('Dejame Salir 4Krip2160.www.descargas2020.com.mkv'), corra).verdict, 'unknown')
})

test('sem nome de arquivo (só a qualidade), não dá para conferir pelo nome', () => {
  const fenix = { filename: '2160p', description: '🐦‍🔥 Corra!\n🇧🇷 Dublado\n⚡ Zeus', torrent: false }
  assert.equal(releaseName(fenix), undefined)
  assert.equal(checkName(fenix, corra).verdict, 'unknown')
})

test('torrent: vale a primeira linha da descrição', () => {
  const t = { description: 'Corra! 2017 [BluRay] (1080p) FULL\n👤 1 💾 7.98 GB', torrent: true }
  assert.equal(checkName(t, corra).verdict, 'ok')
})

test('ano que faz parte do título não conta como ano do lançamento', () => {
  const br = { titles: ['Blade Runner 2049'], year: 2017, movie: true }
  assert.equal(checkName(file('Blade.Runner.2049.2017.1080p.BluRay.mkv'), br).verdict, 'ok')
  const w = { titles: ['1917'], year: 2019, movie: true }
  assert.equal(checkName(file('1917.2019.2160p.UHD.mkv'), w).verdict, 'ok')
})

test('série: outro episódio é errado; o certo (ou um arquivo com dois episódios) confere', () => {
  const gf = { titles: ['Gravity Falls'], year: 2012, season: 1, episode: 6, movie: false }
  const bad = checkName(file('Gravity.Falls.S01E05.1080p.WEB-DL.mkv'), gf)
  assert.equal(bad.verdict, 'bad')
  assert.equal(bad.reason, 'É o episódio T1 E5')
  assert.equal(checkName(file('Gravity.Falls.S01E06.1080p.WEB-DL.mkv'), gf).verdict, 'ok')
  assert.equal(checkName(file('Gravity Falls - S01E05-E06 - Double.mkv'), gf).verdict, 'ok')
  assert.equal(checkName(file('Gravity Falls 1x06 Dipper vs Manliness.mkv'), gf).verdict, 'ok')
  assert.equal(checkName(file('Gravity.Falls.S02E06.mkv'), gf).verdict, 'bad')
  assert.deepEqual(episodeOf('Show.S03E10E11.mkv'), { season: 3, from: 10, to: 11 })
})

test('marcas de fonte errada ficam guardadas por vídeo e passam na frente do nome', () => {
  const s = { addon: 'FenixFlix', name: 'FenixFlix 4K', description: 'Corra!\nDublado\nZeus', filename: '2160p' }
  const id = ident(s)
  assert.equal(id, ident({ ...s }))
  setMark('tt5052448', id, 'bad')
  assert.equal(marksFor('tt5052448')[id], 'bad')
  assert.equal(verdictOf({ verdict: 'unknown' }, marksFor('tt5052448')[id]).verdict, 'bad')
  setMark('tt5052448', id, null)
  assert.equal(marksFor('tt5052448')[id], undefined)
  assert.equal(ident({ addon: 'T', infoHash: 'ABC', fileIdx: 2 }), 'T|abc|2')
})

test('pacote da temporada que inclui o episódio não é acusado', () => {
  const gf = { titles: ['Gravity Falls'], year: 2012, season: 1, episode: 6, movie: false }
  assert.equal(checkName(file('Gravity Falls S01E01-E12 1080p WEB-DL AAC2 0 H 264-iT00NZ'), gf).verdict, 'unknown')
  assert.equal(checkName(file('Gravity.Falls.S01E1-E06.WEB-DL.480p.H264'), gf).verdict, 'unknown')
  assert.equal(checkName(file('Gravity Falls S01E07-E12 1080p'), gf).verdict, 'bad')
})
