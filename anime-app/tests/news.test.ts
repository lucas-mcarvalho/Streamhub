import './setup'
import { test, beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { itemsOf, keepNotes, NOTES, notesFor, tagOf } from '../src/lib/news'
import { decide, LAST_SEEN, WELCOMED } from '../src/lib/onboarding'
import { load, save } from '../src/lib/store'
import { columns } from '../src/components/News'

const asked: string[] = []
const online = (body?: string) => { globalThis.fetch = (async (u: string) => { asked.push(u); return body == null ? { ok: false, status: 404, text: async () => '' } : { ok: true, status: 200, text: async () => JSON.stringify({ body }) } }) as never }
const offline = () => { globalThis.fetch = (async (u: string) => { asked.push(u); throw new TypeError('sem rede') }) as never }
beforeEach(() => { while (localStorage.length) localStorage.removeItem(localStorage.key(0)!); asked.length = 0 })

test('atualizou sem internet: usa as notas guardadas antes de instalar', async () => {
  localStorage.setItem(WELCOMED, '1'); save(LAST_SEEN, '0.16.0')
  keepNotes('0.17.0', '- **Guia:** novo')
  offline()
  assert.equal(decide('0.17.0').news, true)
  assert.equal(await notesFor('0.17.0'), '- **Guia:** novo')
  assert.equal(asked.length, 0)
})

test('atualizou com internet: busca a release da versão instalada e guarda', async () => {
  online('- a\n- b')
  assert.equal(await notesFor('0.17.0'), '- a\n- b')
  assert.match(asked[0], /\/releases\/tags\/v0\.17\.0$/)
  assert.equal(tagOf('0.3.0', true), 'desktop-v0.3.0')
  offline()
  assert.equal(await notesFor('0.17.0'), '- a\n- b')
})

test('sem internet e sem notas guardadas: nada abre, e a versão não é dada como vista', async () => {
  localStorage.setItem(WELCOMED, '1'); save(LAST_SEEN, '0.16.0')
  offline()
  assert.equal(await notesFor('0.17.0'), null)
  assert.equal(load(LAST_SEEN, ''), '0.16.0')
  assert.equal(decide('0.17.0').news, true)     // tenta de novo na próxima abertura
  online()                                       // versão sem release
  assert.equal(await notesFor('0.17.0'), null)
})

test('as notas de uma versão mais nova não tomam o lugar das da instalada, e só ficam as três últimas', async () => {
  for (const v of ['0.15.0', '0.16.0', '0.17.0', '0.18.0', '0.18.0']) keepNotes(v, 'notas ' + v)
  assert.deepEqual(Object.keys(load(NOTES, {})), ['0.16.0', '0.17.0', '0.18.0'])
  offline()
  assert.equal(await notesFor('0.17.0'), 'notas 0.17.0')
})

test('itens: só as linhas com "-", com ou sem título em negrito', () => {
  assert.deepEqual(itemsOf('## Animes\n- **Som nas fontes 4K:** áudio *Dolby*\ntexto solto\n- O decodificador é o `media3` ([site](https://x.y))\r\n  - **Guia** — novo\n-- não'), [
    { title: 'Som nas fontes 4K', text: 'áudio *Dolby*' }, { text: 'O decodificador é o media3 (site)' }, { title: 'Guia', text: 'novo' },
  ])
  assert.deepEqual(itemsOf('Sem itens nesta versão.'), [])
})

test('o número da versão vira coluna por coluna', () => {
  assert.deepEqual(columns('0.9.0', '0.10.0').map((c) => c.old + '>' + c.now), ['0>0', '.>.', '>1', '9>0', '.>.', '0>0'])
  assert.equal(columns('', '0.2.1').map((c) => c.now).join(''), '0.2.1')
})
