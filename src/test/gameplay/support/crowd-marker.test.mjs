import assert from 'node:assert/strict'
import test from 'node:test'
import { observeMarker } from './crowd-marker.mjs'

function patch(single = false) {
  const markers = new Map()
  const observe = observeMarker({ markers }, single)
  const write = (state, generation, start = 0, end = single ? 1 : 9) => {
    for (let i = start; i < end; i++) observe(i % 3, Math.floor(i / 3), state, generation)
  }
  return { markers, write }
}

test('a mixed patch stays incomplete even with duplicate packets', () => {
  const { markers, write } = patch()
  write('gold_block', undefined, 0, 8)
  write('gold_block', undefined, 0, 8)
  write('diamond_block', undefined, 8)
  assert.equal(markers.size, 0)
  write('diamond_block', undefined, 0, 8)
  const arrival = markers.get('diamond_block')
  assert.ok(Number.isFinite(arrival))
  write('diamond_block')
  assert.equal(markers.get('diamond_block'), arrival)
})

test('partial updates cannot span mesh generations', () => {
  const { markers, write } = patch()
  write('emerald_block', 'a,1', 0, 8)
  write('emerald_block', 'a,2', 8)
  assert.equal(markers.size, 0)
  write('emerald_block', 'a,2', 0, 8)
  assert.ok(markers.has('emerald_block'))
})

test('air only counts after a complete marker and a complete restoration', () => {
  const { markers, write } = patch()
  write('air')
  write('emerald_block', undefined, 0, 8)
  write('air')
  assert.equal(markers.size, 0)
  write('emerald_block')
  write('barrier', undefined, 1)
  assert.ok(!markers.has('removed'))
  write('air', undefined, 0, 1)
  assert.ok(markers.has('removed'))
  write('air')
  write('lapis_block')
  write('air', undefined, 0, 8)
  assert.ok(!markers.has('removedAgain'))
  write('air', undefined, 8)
  assert.deepEqual([...markers.keys()], ['emerald_block', 'removed', 'lapis_block', 'removedAgain'])
})

test('setblock mode tracks a single cell, ignoring unknown palette entries', () => {
  const { markers, write } = patch(true)
  write(undefined)
  write('emerald_block')
  write(undefined)
  assert.deepEqual([...markers.keys()], ['emerald_block'])
  write('air')
  assert.ok(markers.has('removed'))
})

test('a delayed overwrite cannot masquerade as a still complete patch', () => {
  const viewer = { markers: new Map() }
  const observe = observeMarker(viewer, false)
  for (let i = 0; i < 9; i++) observe(i % 3, Math.floor(i / 3), 'barrier')
  assert.ok(Number.isFinite(viewer.firstClearAt))
  assert.equal(viewer.patch, 'air')
  observe(2, 2, 'stone')
  assert.equal(viewer.patch, undefined)
  observe(2, 2, 'air')
  assert.equal(viewer.patch, 'air')
})
