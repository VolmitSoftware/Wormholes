import { parentPort, workerData } from 'node:worker_threads'
import { ClientViewPeer, loadHarnessModule } from './clientview-client.mjs'
import { observeMarker } from './crowd-marker.mjs'
import { CHANNEL, brickCellId, brickCellIndex, capabilitySet, decodeS2C } from './clientview-codec.mjs'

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
  // Both protocols use the aperture's local block space for this fixture.
  const radius = process.env.WORMHOLES_COMMAND_EDITS === 'setblock' ? 0 : 1
  const observe = observeMarker(viewer, radius === 0)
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
      const section = packet.chunkCoordinates
      viewer.updates += packet.records?.length ?? 1
      if (section && (section.x !== 0 || section.y !== 7 || section.z !== 0)) return
      for (const block of packet.records ?? [packet.type << 12]) {
        const y = section ? (section.y << 4) + (block & 15) : packet.location.y
        if (y !== 115) continue
        const x = section ? block >> 8 & 15 : packet.location.x
        const z = section ? block >> 4 & 15 : packet.location.z
        if (Math.abs(x - 6) <= radius && Math.abs(z - 8) <= radius) {
          observe(x - 6 + radius, z - 8 + radius, data.blocksByStateId[block >>> 12]?.name)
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
      if (sectionX !== 0 || sectionY !== 7 || sectionZ !== 0) return
      const stream = [portalKey, generation].join(',')
      for (let x = -radius; x <= radius; x++) {
        for (let z = -radius; z <= radius; z++) {
          const id = brickCellId(message.brick, brickCellIndex(6 + x, 115, 8 + z))
          observe(x + radius, z + radius, id === 0 ? 'air' : peer.palette.get(id)?.replace(/^minecraft:/, ''), stream)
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
