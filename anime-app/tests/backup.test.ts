import './setup'
import { test, beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { collect, merge, plainUrl } from '../src/lib/backup'
import { ADDONS_KEY, OFFERED, SUGGESTED, installed } from '../src/lib/addons'
import { HISTORY_KEY, LIST_KEY, SETTINGS_KEY, WATCHED_KEY, load, save } from '../src/lib/store'
import { TORBOX_KEY } from '../src/lib/torbox'

const APP = ADDONS_KEY.split('.')[0]
const clear = () => { while (localStorage.length) localStorage.removeItem(localStorage.key(0)!) }
const addon = (url: string, id: string, name = id) => ({ url, enabled: true, manifest: { id, name, types: [], resources: [] } })
const progress = (ref: string, updated: number, position = 60) => ({ ref, title: ref, episode: 3, position, duration: 1400, updated })
const KEYED = 'https://addon.example/usr_abc123XYZ/manifest.json'
beforeEach(clear)

test('lista, histórico, progresso e ajustes voltam numa instalação nova', () => {
  save(LIST_KEY, [{ ref: 'a', title: 'Ação', added: 1 }]); save(HISTORY_KEY, { a: progress('a', 5), b: progress('b', 9) })
  save(WATCHED_KEY, { a: [1, 2] }); save('pos:a:3', 60); save(SETTINGS_KEY, { theme: 'light' }); save(`${APP}.lastAddon:a`, SUGGESTED[0].url)
  localStorage.setItem('cache:x', 'x'); localStorage.setItem(`${APP}.welcomed`, '1')
  const data = JSON.parse(JSON.stringify(collect()))
  assert.ok(!('cache:x' in data.prefs) && !(`${APP}.welcomed` in data.prefs))
  clear()
  assert.deepEqual(merge(data), { titles: 2, addAgain: [] })
  assert.equal(load<unknown[]>(LIST_KEY, []).length, 1)
  assert.equal(load<Record<string, { updated: number }>>(HISTORY_KEY, {}).b.updated, 9)
  assert.deepEqual(load(WATCHED_KEY, {}), { a: [1, 2] })
  assert.equal(load('pos:a:3', 0), 60)
  assert.deepEqual(load(SETTINGS_KEY, {}), { theme: 'light' })
  assert.equal(load(`${APP}.lastAddon:a`, ''), SUGGESTED[0].url)
  assert.equal(localStorage.getItem(`${APP}.welcomed`), '1')
})

test('app vazio não gera backup', () => { save(SETTINGS_KEY, { theme: 'dark' }); assert.equal(collect(), null) })

test('juntar não apaga o que já está no app, e o progresso mais novo vence', () => {
  save(LIST_KEY, [{ ref: 'a', title: 'A', added: 1 }]); save(HISTORY_KEY, { a: progress('a', 5, 50), c: progress('c', 20, 200) }); save(WATCHED_KEY, { a: [1] })
  const data = collect()!
  clear()
  save(LIST_KEY, [{ ref: 'n', title: 'N', added: 7 }]); save(HISTORY_KEY, { a: progress('a', 8, 99), c: progress('c', 1, 1) }); save(WATCHED_KEY, { a: [2] }); save('pos:a:3', 99)
  merge(data)
  assert.deepEqual(load<{ ref: string }[]>(LIST_KEY, []).map((s) => s.ref), ['n', 'a'])
  const h = load<Record<string, { position: number }>>(HISTORY_KEY, {})
  assert.equal(h.a.position, 99); assert.equal(h.c.position, 200)
  assert.deepEqual(load<Record<string, number[]>>(WATCHED_KEY, {}).a.sort(), [1, 2])
  assert.equal(load('pos:a:3', 0), 99)
})

test('nenhuma chave vai para o arquivo', () => {
  save(HISTORY_KEY, { a: { ...progress('a', 5), cover: 'https://img.example/usr_abc123XYZ/capa.jpg' } })
  save(TORBOX_KEY, 'tb-segredo-1'); save(`${APP}.lastAddon:a`, KEYED)
  save(ADDONS_KEY, [addon(SUGGESTED[0].url, SUGGESTED[0].id), addon(KEYED, 'org.pessoal', 'Pessoal'),
    addon('https://torrentio.strem.fun/sort=size%7Ctorbox=tb-segredo-1/manifest.json', 'com.stremio.torrentio.addon', 'Torrentio TB')])
  const data = collect()!
  const text = JSON.stringify(data)
  assert.ok(!text.includes('usr_abc') && !text.includes('tb-segredo'), text)
  assert.deepEqual(data.missing.map((m) => m.name), ['Pessoal', 'Torrentio TB'])
  clear()
  assert.deepEqual(merge(data).addAgain, ['Pessoal', 'Torrentio TB'])
  assert.deepEqual(installed().map((a) => a.url), [SUGGESTED[0].url])
})

test('links com e sem chave', () => {
  for (const s of SUGGESTED) assert.ok(plainUrl(s.url), s.url)
  assert.ok(plainUrl('https://torrentio.strem.fun/providers=yts,eztv%7Csort=seeders/manifest.json'))
  assert.ok(plainUrl('http://192.168.0.10:7000/stremio/v1/manifest.json'))
  for (const u of [KEYED, 'https://comet.example/eyJkZWJyaWQiOiJ4In0/manifest.json', 'https://t.example/realdebrid=ABCDEFGH/manifest.json',
    'https://user:senha@x.example/manifest.json', 'https://x.example/0f8fad5b-d9cb-469f-a165-70867728950e/manifest.json']) assert.ok(!plainUrl(u), u)
})

test('addon removido não volta; o instalado pela versão nova fica', () => {
  const [x, y] = SUGGESTED
  save(LIST_KEY, [{ ref: 'a', title: 'A', added: 1 }]); save(ADDONS_KEY, [{ ...addon(x.url, x.id), enabled: false }]); save(OFFERED, [x.id, y.id])
  const data = collect()!
  clear()
  save(ADDONS_KEY, [addon(x.url, x.id), addon(y.url, y.id), addon('https://novo.example/manifest.json', 'novo')])
  merge(data)
  assert.deepEqual(installed().map((a) => [a.manifest.id, a.enabled]), [[x.id, false], ['novo', true]])
})

test('o addon com token por aparelho volta sozinho', () => {
  const s = SUGGESTED.find((x) => x.token)!
  save(LIST_KEY, [{ ref: 'a', title: 'A', added: 1 }]); save(ADDONS_KEY, [addon(s.url.replace('/manifest.json', '/tokENtoken123/manifest.json'), s.id)]); save(OFFERED, [s.id])
  const data = collect()!
  assert.ok(!JSON.stringify(data).includes('tokENtoken123'))
  clear()
  assert.deepEqual(merge(data).addAgain, [])
  assert.deepEqual(load(OFFERED, ['?']), [])
})
