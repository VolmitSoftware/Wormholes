import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { ClientViewPeer, loadHarnessModule } from './support/clientview-client.mjs'
import { CHANNEL, capabilitySet, decodeS2C, hasCapability, peekType } from './support/clientview-codec.mjs'

// Only packet peers are created. A simulated RENDER reply checks the server's claim path.
function connect(server, version, index, fail) {
  const username = 'WhLand' + index
  const client = loadHarnessModule('minecraft-protocol').createClient({
    host: server.host, port: server.port, username, auth: 'offline', version
  })
  const peer = new ClientViewPeer({
    caps: capabilitySet('PLATES', 'MESH_RENDER', 'DEST_LIGHT', 'CONFIG_PHASE', 'ARRIVAL_PREPARATION'),
    frameLogLimit: 0, send: payload => client.write('custom_payload', { channel: CHANNEL, data: payload })
  })
  const viewer = { client, peer, username, ready: false }
  client.on('error', fail)
  client.on('end', reason => fail(new Error(username + ' disconnected ' + reason)))
  client.on('kick_disconnect', reason => fail(new Error(username + ' kicked ' + JSON.stringify(reason))))
  client.on('state', state => {
    if (state === 'configuration') client.writeChannel('minecraft:register', [CHANNEL])
  })
  client.on('login', () => {
    client.writeChannel('minecraft:register', [CHANNEL])
    client.write('settings', { locale: 'en_US', viewDistance: 3, chatFlags: 0, chatColors: true, skinParts: 0,
      mainHand: 1, enableTextFiltering: false, enableServerListing: false, particleStatus: 'all' })
  })
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', { chunksPerTick: 8 }))
  let confirm
  client.on('position', ({ teleportId, x, y, z, yaw, pitch }) => {
    clearTimeout(confirm)
    confirm = setTimeout(() => {
      if (client.ended) return
      client.write('teleport_confirm', { teleportId, x, y, z, yRot: yaw, xRot: pitch })
      if (!viewer.ready) client.write('player_loaded', {})
      viewer.ready = true
    }, 50)
  })
  client.on('packet', (packet, meta) => {
    if (meta.name !== 'custom_payload' || packet.channel !== CHANNEL) return
    try {
      // Avoid re-compressing the crowd's chunk data for the generic diagnostic counter.
      if (!peekType(packet.data)?.startsWith('ARRIVAL_')) {
        peer.handle(packet.data, meta.state)
        if (peer.violationCount) fail(new Error(username + ' ' + JSON.stringify(peer.violations)))
        if (peer.settled()) assert.ok(hasCapability(peer.caps, 'ARRIVAL_PREPARATION'), username + ' missing arrival capability')
        return
      }
      const packetData = decodeS2C(packet.data, peer.caps).message
      const { type, token, revision } = packetData
      assert.equal(revision, 1n)
      if (type === 'ARRIVAL_PREPARE') {
        assert.ok(!viewer.stage || viewer.stage.cancelled)
        assert.equal(packetData.radius, 2)
        assert.equal(packetData.world.dimension, 'minecraft:overworld')
        assert.equal(packetData.arrival.x, 520.5 + index % 7)
        assert.equal(packetData.arrival.z, 8.5 + Math.floor(index / 7) % 7)
        assert.equal(packetData.arrival.yaw, index % 360)
        assert.match(packetData.registryFingerprint, /^[0-9a-f]{64}$/)
        viewer.stage = { token, seen: new Map(), bytes: 0, fragments: 0, digest: createHash('sha256') }
        return
      }
      const stage = viewer.stage
      assert.equal(token, stage?.token, username + ' unknown arrival token')
      if (type === 'ARRIVAL_CANCEL') {
        assert.ok(!stage.cancelled)
        stage.cancelled = true
        return
      }
      assert.equal(type, 'ARRIVAL_CHUNK')
      assert.ok(!stage.cancelled && !stage.complete)
      const { x, z, fragmentIndex, totalBytes, payload } = packetData
      assert.ok(Math.abs(x - 32) <= 2 && Math.abs(z) <= 2)
      const key = x + ',' + z
      const column = stage.seen.get(key) ?? { next: 0, bytes: 0, totalBytes }
      assert.equal(column.totalBytes, totalBytes)
      assert.equal(column.next++, fragmentIndex)
      column.bytes += payload.length
      assert.ok(column.bytes <= totalBytes)
      stage.seen.set(key, column)
      stage.digest.update(payload)
      stage.fragments++
      stage.bytes += payload.length
      if (stage.seen.size === 25 && [...stage.seen.values()].every(c => c.bytes === c.totalBytes)) {
        stage.complete = performance.now()
        stage.hash = stage.digest.digest('hex')
        peer.send({ type: 'ARRIVAL_READY', token, revision, readiness: 'RENDER' })
      }
    } catch (error) { fail(error) }
  })
  return viewer
}

export default {
  name: 'arrival-crowd',
  description: 'Check same-destination preparation, independent replies and edit invalidation on an isolated Paper server.',
  async run(context) {
    const count = Number(process.env.WORMHOLES_VIEWERS ?? 128)
    assert.equal(context.server.host, '127.0.0.1')
    assert.ok(['26.4', '26.4.1'].includes(context.bot.version))
    assert.ok(Number.isInteger(count) && count > 0)
    const viewers = []
    const result = context.report.arrivalCrowd = { count, rounds: [] }
    let failure, closing = false
    function fail(error) { if (!closing) failure ??= error }
    async function wait(predicate, description, timeout = 15000) {
      const end = performance.now() + timeout
      while (!failure && !viewers.every(predicate) && performance.now() < end) await context.sleep(20)
      if (failure) throw failure
      const missing = viewers.filter(v => !predicate(v))
      if (missing.length) {
        const v = missing[0]
        throw new Error(description + ': ' + missing.length + ' missing including ' + v.username +
          ' state=' + v.peer.state + ' columns=' + v.stage?.seen.size + ' cancelled=' + v.stage?.cancelled)
      }
    }
    try {
      await context.command('/whnested arrival setup', /ARRIVAL setup=true/, 60000)
      await context.command('/gamerule minecraft:locator_bar false', /locator_bar/i)
      for (let index = 0; index < count; index++) {
        if (failure) throw failure
        viewers.push(connect(context.server, context.bot.version, index, fail))
        await context.sleep(120)
        if (index % 8 === 7) await wait(v => v.ready && v.peer.settled(), 'negotiation')
      }
      await wait(v => v.ready && v.peer.settled(), 'negotiation')
      await context.sleep(600)
      const tokens = new Set()
      for (const action of ['claim', 'edit']) {
        const start = performance.now()
        await context.command('/whnested arrival crowd prepare', new RegExp('ARRIVAL crowd=' + count + ' claimed=0$'))
        await wait(v => v.stage?.complete >= start && !v.stage.cancelled, 'terrain delivery', 6500)
        const stages = viewers.map(v => v.stage)
        for (const stage of stages) {
          assert.ok(!tokens.has(stage.token))
          tokens.add(stage.token)
        }
        assert.equal(new Set(stages.map(s => s.hash)).size, 1, 'all viewers received the same terrain')
        const delays = stages.map(s => s.complete - start).sort((a, b) => a - b)
        const round = { action, bytesPerReader: stages[0].bytes, fragmentsPerReader: stages[0].fragments,
          readers: count, medianMs: delays[Math.floor(count / 2)], maxMs: delays.at(-1) }
        result.rounds.push(round)
        console.error(JSON.stringify(round))
        await context.sleep(200)
        const expected = action === 'claim' ? count : 0
        await context.command('/whnested arrival crowd ' + action, new RegExp('ARRIVAL crowd=' + count + ' claimed=' + expected + '$'))
        await wait(v => v.stage.cancelled, 'release')
        round.claimed = expected
      }
      await context.command('/whnested arrival finish', /ARRIVAL finished=true/)
    } finally {
      closing = true
      for (const { client, peer } of viewers) {
        peer.close()
        client.end('arrival check done')
      }
    }
  }
}
