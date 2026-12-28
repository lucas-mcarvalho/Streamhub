import './setup'
import test from 'node:test'
import assert from 'node:assert/strict'
import { offsetOf } from '../src/components/Carousel'

test('os destaques dão a volta: o último fica à esquerda do primeiro', () => {
  assert.equal(offsetOf(0, 0, 7), 0)
  assert.equal(offsetOf(1, 0, 7), 1)
  assert.equal(offsetOf(6, 0, 7), -1)
  assert.equal(offsetOf(0, 7, 7), 0)
  assert.equal(offsetOf(0, 6, 7), 1)
  assert.equal(offsetOf(6, -1, 7), 0)
})
