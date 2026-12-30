import './setup'
import assert from 'node:assert/strict'
import test from 'node:test'
import { LIMIT, shows, step, WAIT } from '../../shared/opening-rule'
import { openingHtml } from '../../shared/opening-page'
import { mark } from '../src/desktop/opening'

test('abertura: só no Windows e só com o app fechado', () => {
  assert.equal(shows({ platform: 'windows', seen: false }), true)
  assert.equal(shows({ platform: 'windows', seen: true }), false)
  assert.equal(shows({ platform: 'linux', seen: false }), false)
  assert.equal(shows({ seen: false }), false)
})

test('abertura: pronto antes vai direto para a revelação', () => {
  assert.equal(step(0, true, false), 'reveal')
  assert.equal(step(300, false, false), 'draw')
})

test('abertura: espera longa, erro e limite', () => {
  assert.equal(step(WAIT - 1, false, false), 'draw')
  assert.equal(step(WAIT, false, false), 'wait')
  assert.equal(step(2000, false, true), 'reveal')
  assert.equal(step(WAIT + 100, true, false), 'reveal')
  assert.equal(step(LIMIT, false, false), 'reveal')
})

test('abertura: a página do Windows leva os mesmos tempos e vem antes do app', () => {
  const html = openingHtml('<head></head><body><div id="root"></div><script type="module" src="x"></script></body>', mark)
  assert.ok(html.includes(`},${WAIT})`) && html.includes(`},${LIMIT})`))
  assert.ok(html.indexOf('id="opening"') < html.indexOf('type="module"'))
  // o código embutido precisa ser válido
  const js = html.match(/<script>([\s\S]*?)<\/script>/)![1]
  assert.doesNotThrow(() => new Function(js))
  assert.ok(js.includes('/^[\\d,]+$/'))
})
