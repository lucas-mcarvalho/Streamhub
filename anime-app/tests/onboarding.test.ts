import './setup'
import { test, beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { decide, guideSeen, LAST_SEEN, planFor, SEEN, STEP, WELCOMED } from '../src/lib/onboarding'
import { collect, merge } from '../src/lib/backup'
import { HISTORY_KEY, LIST_KEY, load, save } from '../src/lib/store'
import { ADDONS_KEY } from '../src/lib/addons'

const V = '0.17.0'
const clear = () => { while (localStorage.length) localStorage.removeItem(localStorage.key(0)!) }
beforeEach(clear)

test('instalação nova: boas-vindas, sem novidades, e a versão fica gravada', () => {
  assert.deepEqual(decide(V), { welcome: true, news: false, invite: false })
  assert.equal(load(LAST_SEEN, ''), V)
})

test('primeira abertura interrompida: as boas-vindas voltam, mesmo com os addons já instalados', () => {
  decide(V)
  save(ADDONS_KEY, [])
  assert.equal(decide(V).welcome, true)
  assert.equal(decide(V).news, false)
})

test('usuário antigo que nunca viu o guia: novidades primeiro, convite depois', () => {
  localStorage.setItem(WELCOMED, '1'); save(LIST_KEY, [{ ref: 'a', title: 'A', added: 1 }])
  assert.deepEqual(decide(V), { welcome: false, news: true, invite: true, tour: undefined })
  save(LAST_SEEN, V)
  assert.deepEqual(decide(V), { welcome: false, news: false, invite: true, tour: undefined })
})

test('usuário antigo do computador (sem boas-vindas gravadas) não é tratado como novo, nem na abertura seguinte', () => {
  save(ADDONS_KEY, [])
  assert.deepEqual(decide(V), { welcome: false, news: true, invite: true, tour: undefined })
  save(LAST_SEEN, V)
  assert.equal(decide(V).welcome, false)
})

test('quem terminou, pulou ou recusou o guia não o recebe de novo', () => {
  localStorage.setItem(WELCOMED, '1'); save(LAST_SEEN, V); save(STEP, 3)
  guideSeen()
  assert.equal(localStorage.getItem(STEP), null)
  assert.deepEqual(decide(V), { welcome: false, news: false, invite: false, tour: undefined })
  assert.equal(decide('0.18.0').invite, false)
  assert.equal(decide('0.18.0').news, true)
})

test('app fechado no meio do guia: continua do passo, sem convite', () => {
  const p = planFor({ welcomed: true, hasData: true, lastSeen: V, seen: false, step: 3 }, V)
  assert.deepEqual(p, { welcome: false, news: false, invite: false, tour: 3 })
})

test('backup em outro aparelho: o guia visto vai junto; o passo e a versão, não', () => {
  save(LIST_KEY, [{ ref: 'a', title: 'A', added: 1 }]); save(HISTORY_KEY, {}); localStorage.setItem(WELCOMED, '1'); save(SEEN, 1); save(STEP, 2); save(LAST_SEEN, '0.16.0')
  const data = JSON.parse(JSON.stringify(collect()))
  assert.ok(SEEN in data.prefs && !(STEP in data.prefs) && !(LAST_SEEN in data.prefs))
  clear()
  decide(V)            // o aparelho novo abre, e a pessoa recupera nas boas-vindas
  merge(data)
  assert.deepEqual(decide(V), { welcome: false, news: false, invite: false, tour: undefined })
})

test('backup de quem nunca viu o guia: só o convite', () => {
  save(LIST_KEY, [{ ref: 'a', title: 'A', added: 1 }]); localStorage.setItem(WELCOMED, '1')
  const data = JSON.parse(JSON.stringify(collect()))
  clear(); decide(V); merge(data)
  assert.deepEqual(decide(V), { welcome: false, news: false, invite: true, tour: undefined })
})
