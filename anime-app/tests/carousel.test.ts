import './setup'
import test from 'node:test'
import assert from 'node:assert/strict'
import { landing, offsetOf } from '../../shared/reel'
import { SPRING, springAt, springLinear, springTime } from '../../shared/motion'

test('os destaques dão a volta: o último fica à esquerda do primeiro', () => {
  assert.equal(offsetOf(0, 0, 7), 0)
  assert.equal(offsetOf(1, 0, 7), 1)
  assert.equal(offsetOf(6, 0, 7), -1)
  assert.equal(offsetOf(0, 7, 7), 0)
  assert.equal(offsetOf(0, 6, 7), 1)
  assert.equal(offsetOf(6, -1, 7), 0)
})

test('soltar o dedo: devagar vai ao mais perto; rápido pula até três capas', () => {
  assert.equal(landing(0, 0.2, 0), 0)
  assert.equal(landing(0, 0.45, 0), 1)
  assert.equal(landing(0, -0.45, 0), -1)
  assert.equal(landing(0, 0.1, 3), 1)      // gesto curto, mas rápido: anda pelo menos uma
  assert.equal(landing(0, 0.6, 8), 2)
  assert.equal(landing(0, 1, 40), 3)       // nunca mais que três
  assert.equal(landing(5, 4, -40), 2)
})

test('as molas saem de 1, chegam a 0 e viram linear()', () => {
  for (const s of Object.values(SPRING)) {
    assert.equal(springAt(s, 0), 1)
    assert.ok(Math.abs(springAt(s, springTime(s) / 1000)) <= 0.002)
  }
  assert.ok(springTime(SPRING.drag) > 250 && springTime(SPRING.drag) < 700)
  assert.match(springLinear(SPRING.check), /^linear\(0,.*,1\)$/)
  // a mola do check passa do destino antes de parar
  assert.ok(Math.min(...Array.from({ length: 60 }, (_, i) => springAt(SPRING.check, i / 100))) < -0.1)
})
