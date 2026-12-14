import { ClientViewPeer, loadHarnessModule } from './support/clientview-client.mjs'
import { BRICK_CELLS, CHANNEL, brickCellId, brickPaletteIds, capabilitySet, decodeS2C } from './support/clientview-codec.mjs'

// Run only on an isolated Paper 26.4 instance with the horizontal fixture installed.
// These protocol peers acknowledge terrain but never create game windows or audio devices.
function connect(server, index, mesh, onError) {
  const protocol = loadHarnessModule('minecraft-protocol')
  const data = loadHarnessModule('minecraft-data')('26.4')
  const username = 'WhCrowd' + (Number(process.env.WORMHOLES_VIEWER_OFFSET ?? 0) + index)
  const client = protocol.createClient({ host: server.host, port: server.port, username, auth: 'offline', version: '26.4' })
  const viewer = { client, username, ready: false, staged: false, bytes: 0, packets: 0, updates: 0, markers: new Map() }
  const peer = mesh && new ClientViewPeer({
    caps: capabilitySet('PLATES', 'MESH_RENDER', 'DEST_LIGHT', 'CONFIG_PHASE'),
    frameLogLimit: 0, send: payload => client.write('custom_payload', { channel: CHANNEL, data: payload })
  })
  viewer.peer = peer
  // Remember one actual projected emerald per viewer. A subsequent air packet
  // somewhere else cannot satisfy the removal assertion.
  const record = state => {
    if (state && !viewer.markers.has(state)) viewer.markers.set(state, performance.now())
  }
  client.on('error', onError)
  client.on('end', reason => onError(new Error(username + ' disconnected ' + reason)))
  client.on('kick_disconnect', reason => onError(new Error(username + ' kicked ' + JSON.stringify(reason))))
  client.on('state', state => {
    if (peer && state === 'configuration') client.writeChannel('minecraft:register', [CHANNEL])
  })
  client.on('login', () => {
    if (peer) client.writeChannel('minecraft:register', [CHANNEL])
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
      viewer.staged = y === 124 && pitch === 90
    }, 50)
  })
  client.on('packet', (packet, meta, buffer) => {
    try {
      if (!viewer.staged) return
      if (mesh || !['block_change', 'multi_block_change'].includes(meta.name)) return
      viewer.packets++
      viewer.bytes += buffer.length
      const blocks = packet.records ?? [packet.type << 12]
      viewer.updates += blocks.length
      for (const block of blocks) {
        const state = data.blocksByStateId[block >>> 12]?.name
        record(state)
        if (state !== 'emerald_block' && !viewer.emerald) continue
        const section = packet.chunkCoordinates
        const x = section ? (section.x << 4) + (block >> 8 & 15) : packet.location.x
        const z = section ? (section.z << 4) + (block >> 4 & 15) : packet.location.z
        const y = section ? (section.y << 4) + (block & 15) : packet.location.y
        if (state === 'emerald_block') viewer.emerald ??= { x, y, z }
        const cell = viewer.emerald
        if (cell.x === x && cell.y === y && cell.z === z && ['air', 'barrier'].includes(state)) record('removed')
      }
    } catch (error) { onError(error) }
  })
  if (peer) client.on('packet', (packet, meta) => {
    if (meta.name !== 'custom_payload' || packet.channel !== CHANNEL) return
    try {
      peer.handle(packet.data, meta.state)
      const message = decodeS2C(packet.data, peer.caps).message
      if (message.type !== 'MESH_SECTION') return
      const { portalKey, generation, sectionX, sectionY, sectionZ, revision } = message
      peer.send({ type: 'MESH_ACK', portalKey, generation, sectionX, sectionY, sectionZ, revision })
      if (!viewer.staged) return
      viewer.packets++
      viewer.bytes += packet.data.length
      viewer.updates++
      const ids = brickPaletteIds(message.brick)
      const section = [portalKey, generation, sectionX, sectionY, sectionZ].join(',')
      if (viewer.emerald?.section === section && brickCellId(message.brick, viewer.emerald.index) === 0) record('removed')
      if (ids.length === 1) record(peer.palette.get(ids[0])?.replace(/^minecraft:/, ''))
      if (ids.length > 1 || peer.palette.get(ids[0]) === 'minecraft:emerald_block') {
        for (let index = 0; index < BRICK_CELLS; index++) {
          const state = peer.palette.get(brickCellId(message.brick, index))
          if (state === 'minecraft:emerald_block') viewer.emerald ??= { section, index }
          if (state) record(state.replace(/^minecraft:/, ''))
        }
      }
    } catch (error) { onError(error) }
  })
  return viewer
}

export default {
  name: 'projection-crowd',
  description: 'Check delivery to a stationary crowd on both plugin projection paths.',
  async run(context) {
    const count = Number(process.env.WORMHOLES_VIEWERS ?? 128)
    const mode = process.env.WORMHOLES_CROWD_MODE ?? 'vanilla'
    context.expect(Number.isInteger(count) && count > 0 && ['mesh', 'vanilla', 'mixed'].includes(mode), 'Valid viewer count and mode')
    context.expect(context.server.host === '127.0.0.1' && context.bot.version === '26.4', 'Local Paper 26.4 fixture')
    const commands = process.env.WORMHOLES_COMMAND_EDITS === 'true'
    const single = process.env.WORMHOLES_COMMAND_EDITS === 'setblock'
    const settleMs = Number(process.env.WORMHOLES_SETTLE_MS ?? 3000)
    context.expect(Number.isFinite(settleMs) && settleMs >= 0, 'Valid settle interval')
    const viewers = []
    const spread = process.env.WORMHOLES_SPREAD === 'true'
    const locatorBar = process.env.WORMHOLES_LOCATOR_BAR !== 'false'
    const report = context.report.crowd = { count, mode, spread, locatorBar, commands: single ? 'setblock' : commands, settleMs, phases: [] }
    let failure
    let closing = false
    const fail = error => { if (!closing) failure ??= error }
    const wait = (predicate, label) => context.waitUntil(() => {
      if (failure) throw failure
      return viewers.every(predicate)
    }, { label, timeoutMs: 60000 })
    async function edit(block) {
      if (single) {
        await context.command('/minecraft:setblock 134 115 8 ' + block, /changed the block|block changed|set block/i)
      } else if (commands) {
        await context.command('/fill 133 115 7 135 115 9 ' + block, /filled/i)
      } else {
        await context.command('/whtest horizontal marker ' + block, /HORIZONTAL marker=/)
      }
    }
    function latency(phase, start) {
      const times = viewers.map(v => v.markers.get(phase.name) - start).sort((a, b) => a - b)
      phase.median = times[Math.floor(count / 2)]
      phase.p95 = times[Math.ceil(0.95 * count) - 1]
      phase.max = times.at(-1)
      if (mode === 'mixed') {
        for (const path of ['vanilla', 'mesh']) {
          const group = viewers.filter(v => !!v.peer === (path === 'mesh'))
          const values = group.map(v => v.markers.get(phase.name) - start).sort((a, b) => a - b)
          phase[path] = { count: group.length, median: values[Math.floor(group.length / 2)], max: values.at(-1),
            bytes: group.reduce((n, v) => n + v.client.socket.bytesRead - v.startBytes, 0) }
        }
      }
      console.error('delivery ms', phase.median, phase.max)
    }
    function sample(name) {
      const total = field => viewers.reduce((sum, v) => sum + v[field], 0)
      const phase = { name, ready: viewers.filter(v => v.ready).length, staged: viewers.filter(v => v.staged).length,
        viewers: viewers.filter(v => v.updates > 0).length, packets: total('packets'), bytes: total('bytes'),
        // TCP payload received since staging includes normal gameplay and compression.
        wireBytes: viewers.reduce((sum, v) => sum + (v.startBytes == null ? 0 : v.client.socket.bytesRead - v.startBytes), 0),
        states: [...(viewers[0]?.markers.keys() ?? [])].slice(0, 20), session: viewers[0]?.peer?.state,
        violations: viewers.filter(v => v.peer?.violationCount).length,
        missing: viewers.filter(v => !v.updates).slice(0, 5).map(v => ({
          name: v.username, state: v.peer?.state, received: v.peer?.s2c.byType.MESH_SECTION?.frames,
          portals: v.peer?.portals.size, receivedTypes: Object.keys(v.peer?.s2c.byType ?? {})
        })) }
      report.phases.push(phase)
      console.error(JSON.stringify(phase))
      return phase
    }
    try {
      await context.command('/whtest horizontal setup', /HORIZONTAL ready/, 60000)
      // Large crowds can saturate a single protocol driver with player locator updates.
      // The optional isolation run suppresses only that vanilla traffic on the disposable fixture.
      await context.command('/gamerule minecraft:locator_bar ' + locatorBar, /locator_bar/i)
      await context.command('/setworldspawn -112 -60 0', /spawn point|spawn location/i)
      await context.command('/tp @s 0 124 0 0 -90', /Teleported/i)
      for (let i = 0; i < count; i++) {
        if (failure) throw failure
        viewers.push(connect(context.server, i, mode === 'mesh' || (mode === 'mixed' && i % 2 === 1), fail))
        await context.sleep(110)
      }
      await wait(v => v.ready, 'connection')
      await context.sleep(1200)
      await context.command('/whtest horizontal ticks reset', /ticksReset/)
      for (const v of viewers) v.startBytes = v.client.socket.bytesRead
      const stagedAt = performance.now()
      await context.command('/whtest horizontal crowd' + (spread ? ' spread' : ''), new RegExp('HORIZONTAL crowd=' + count + '$'), 20000)
      await wait(v => v.staged, 'viewers facing aperture')
      await wait(v => v.updates > 0, 'initial projection')
      report.firstUpdateAllMs = performance.now() - stagedAt
      console.error('initial all ms', report.firstUpdateAllMs)
      await context.sleep(settleMs)
      sample('initial').ticks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
      await context.command('/whtest horizontal ticks reset', /ticksReset/)
      for (const block of ['gold_block', 'diamond_block', 'emerald_block']) {
        context.expect(viewers.every(v => !v.markers.has(block)), 'Marker absent before ' + block)
        const start = performance.now()
        await edit(block)
        await wait(v => v.markers.has(block), 'all viewers see ' + block)
        latency(sample(block), start)
        await context.sleep(1000)
      }
      context.expect(viewers.every(v => v.emerald && !v.markers.has('removed')), 'Each viewer has a live emerald cell')
      const removeAt = performance.now()
      await edit('air')
      await wait(v => v.markers.has('removed'), 'clearing the same projected cells')
      latency(sample('removed'), removeAt)
      report.ticks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
      if (mode !== 'mesh') {
        const diagnostics = []
        const listener = line => {
          if (line.startsWith('HORIZONTAL projector observer=WhCrowd')) diagnostics.push(line)
        }
        context.bot.on('messagestr', listener)
        try {
          await context.command('/whtest horizontal sample', /HORIZONTAL sampleEnd/, 15000)
        } finally {
          context.bot.off('messagestr', listener)
        }
        report.projectors = diagnostics.length
        report.patches = diagnostics.reduce((n, line) => n + Number(/(?:opaque|visible)Patches=(\d+)/.exec(line)?.[1] ?? 0), 0)
        report.example = diagnostics[0]
        console.error('projectors', report.projectors, 'incremental edits', report.patches)
      }
      context.expect(!viewers.some(v => v.peer?.violationCount), 'No ClientView protocol violations', viewers[0].peer?.violations)
      context.expect(viewers.every(v => !v.peer || v.peer.state === 'CLIENT_VIEW'), 'All modded peers stayed in ClientView mode')
      if (failure) throw failure
    } finally {
      closing = true
      sample('final')
      for (const v of viewers) {
        if (v.peer) v.peer.close()
        v.client.end()
      }
    }
  }
}
