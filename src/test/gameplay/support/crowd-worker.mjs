import { parentPort, workerData } from 'node:worker_threads'
import { ClientViewPeer, loadHarnessModule } from './clientview-client.mjs'
import { BRICK_CELLS, CHANNEL, brickCellId, brickPaletteIds, capabilitySet, decodeS2C } from './clientview-codec.mjs'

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
  // One sample per protocol distinguishes plugin work from ordinary entity
  // traffic without a counter update for every packet across the entire crowd.
  if (index < 2) {
    viewer.traffic = Object.create(null)
    const lastWaypoint = new Map()
    client.on('packet', (packet, meta, buffer) => {
      if (viewer.startBytes == null) return
      const metric = viewer.traffic[meta.name] ??= { packets: 0, bytes: 0 }
      metric.packets++
      metric.bytes += buffer.length
      if (meta.name === 'tracked_waypoint') {
        const { operation, waypoint } = packet
        const { uuid, data } = waypoint
        metric[operation] = (metric[operation] ?? 0) + 1
        if (waypoint.type === 'vec3i') {
          const last = lastWaypoint.get(uuid)
          if (last && last.x === data.x && last.y === data.y && last.z === data.z) {
            metric.repeated = (metric.repeated ?? 0) + 1
          } else if (last && (metric.changes?.length ?? 0) < 6) {
            metric.changes ??= []
            metric.changes.push([last, data])
          }
          lastWaypoint.set(uuid, data)
        }
      }
    })
  }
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
    // Paper can send terrain immediately after the position, before confirmation.
    viewer.staged = y >= 124 && pitch === 90
    viewer.away = false
    clearTimeout(confirm)
    confirm = setTimeout(() => {
      if (client.ended) return
      client.write('teleport_confirm', { teleportId, x, y, z, yRot: yaw, xRot: pitch })
      if (!viewer.ready) client.write('player_loaded', {})
      viewer.ready = true
      viewer.away = y === -60 && pitch === 90
    }, 50)
  })
  client.on('packet', (packet, meta, buffer) => {
    try {
      if (!viewer.staged) return
      if (mesh || !['block_change', 'multi_block_change'].includes(meta.name)) return
      viewer.firstUpdate ??= performance.now()
      viewer.packets++
      viewer.bytes += buffer.length
      const blocks = packet.records ?? [packet.type << 12]
      viewer.updates += blocks.length
      for (const block of blocks) {
        const state = data.blocksByStateId[block >>> 12]?.name
        record(state)
        if (state !== 'emerald_block' && state !== 'lapis_block' && !viewer.emerald && !viewer.lapis) continue
        const section = packet.chunkCoordinates
        const x = section ? (section.x << 4) + (block >> 8 & 15) : packet.location.x
        const z = section ? (section.z << 4) + (block >> 4 & 15) : packet.location.z
        const y = section ? (section.y << 4) + (block & 15) : packet.location.y
        if (state === 'emerald_block') viewer.emerald ??= { x, y, z }
        if (state === 'lapis_block') viewer.lapis ??= { x, y, z }
        const cell = viewer.lapis ?? viewer.emerald
        if (cell.x === x && cell.y === y && cell.z === z && ['air', 'barrier'].includes(state)) {
          record(viewer.lapis ? 'removedAgain' : 'removed')
        }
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
      viewer.firstUpdate ??= performance.now()
      viewer.packets++
      viewer.bytes += packet.data.length
      viewer.updates++
      const ids = brickPaletteIds(message.brick)
      const section = [portalKey, generation, sectionX, sectionY, sectionZ].join(',')
      if (viewer.emerald?.section === section && brickCellId(message.brick, viewer.emerald.index) === 0) record('removed')
      if (viewer.lapis?.section === section && brickCellId(message.brick, viewer.lapis.index) === 0) record('removedAgain')
      if (ids.length === 1) record(peer.palette.get(ids[0])?.replace(/^minecraft:/, ''))
      if (ids.length > 1 || ['minecraft:emerald_block', 'minecraft:lapis_block'].includes(peer.palette.get(ids[0]))) {
        for (let index = 0; index < BRICK_CELLS; index++) {
          const state = peer.palette.get(brickCellId(message.brick, index))
          if (state === 'minecraft:lapis_block') viewer.lapis ??= { section, index }
          if (state === 'minecraft:emerald_block') viewer.emerald ??= { section, index }
          if (state) record(state.replace(/^minecraft:/, ''))
        }
      }
    } catch (error) { onError(error) }
  })
  return viewer
}

// Decode ordinary player traffic off the reporter's event loop. Monotonic
// timestamps are recorded on receipt and shared by all workers in this process.
const clients = []
const fail = error => parentPort.postMessage({ error: String(error) })
parentPort.on('message', ({ request, index, mesh }) => {
  switch (request) {
    case 'connect':
      clients.push(connect(workerData, index, mesh, fail))
      return
    case 'start':
      for (const v of clients) v.startBytes = v.client.socket.bytesRead
      break
    case 'close':
      for (const v of clients) {
        if (v.peer) v.peer.close()
        v.client.end()
      }
      parentPort.close()
      return
  }
  parentPort.postMessage({ viewers: clients.map(({ client, peer, ...v }) => ({
    ...v,
    wireBytes: v.startBytes == null ? 0 : client.socket.bytesRead - v.startBytes,
    peer: peer && {
      state: peer.state, violationCount: peer.violationCount, portals: peer.portals.size,
      received: peer.s2c.byType.MESH_SECTION?.frames, types: Object.keys(peer.s2c.byType)
    }
  })) })
})
