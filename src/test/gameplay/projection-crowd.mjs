import { availableParallelism } from 'node:os'
import { dirname } from 'node:path'
import { Worker } from 'node:worker_threads'

function driver(server, version, fail) {
  const worker = new Worker(new URL('./support/crowd-worker.mjs', import.meta.url), {
    workerData: { host: server.host, port: server.port, version },
    env: { ...process.env, WORMHOLES_MINEFLAYER_HARNESS: process.env.WORMHOLES_MINEFLAYER_HARNESS ?? dirname(process.argv[1]) }
  })
  let pending
  function failed(error) {
    fail(error)
    pending?.reject(error)
  }
  worker.on('message', ({ error, viewers }) => {
    if (error) failed(new Error(error))
    else pending.resolve(viewers)
  })
  worker.on('error', failed)
  worker.on('exit', code => failed(new Error('Crowd driver exited with code ' + code)))
  return {
    connect: (index, mesh) => worker.postMessage({ request: 'connect', index, mesh }),
    sample: request => new Promise((resolve, reject) => {
      pending = { resolve, reject }
      worker.postMessage({ request })
    }),
    close: () => worker.postMessage({ request: 'close' })
  }
}

export default {
  name: 'projection-crowd',
  description: 'Check delivery to a stationary crowd on both plugin projection paths.',
  async run(context) {
    const count = Number(process.env.WORMHOLES_VIEWERS ?? 128)
    const mode = process.env.WORMHOLES_CROWD_MODE ?? 'vanilla'
    context.expect(Number.isInteger(count) && count > 0 && ['mesh', 'vanilla', 'mixed'].includes(mode), 'Valid viewer count and mode')
    context.expect(context.server.host === '127.0.0.1' && ['26.4', '26.4.1'].includes(context.bot.version), 'Local Paper 26.4 or 26.4.1 fixture')
    const commands = process.env.WORMHOLES_COMMAND_EDITS === 'true'
    const single = process.env.WORMHOLES_COMMAND_EDITS === 'setblock'
    const settleMs = Number(process.env.WORMHOLES_SETTLE_MS ?? 3000)
    context.expect(Number.isFinite(settleMs) && settleMs >= 0, 'Valid settle interval')
    let viewers = []
    const drivers = []
    const spread = process.env.WORMHOLES_SPREAD === 'true'
    const layout = process.env.WORMHOLES_GRID === 'true' ? 'grid' : spread ? 'spread' : 'center'
    const reentry = process.env.WORMHOLES_REENTRY === 'true'
    const control = process.env.WORMHOLES_CONTROL === 'true'
    const flying = layout === 'grid' && process.env.WORMHOLES_FLYING === 'true'
    const locatorBar = process.env.WORMHOLES_LOCATOR_BAR !== 'false'
    const report = context.report.crowd = { count, mode, layout, flying, control, reentry, locatorBar, markerCells: single ? 1 : 9, commands: single ? 'setblock' : commands, settleMs, phases: [] }
    let failure
    let closing = false
    const fail = error => { if (!closing) failure ??= error }
    async function snapshot(request = 'sample') {
      if (failure) throw failure
      viewers = (await Promise.all(drivers.map(d => d.sample(request)))).flat()
      if (failure) throw failure
    }
    async function wait(predicate, label, expected = count) {
      const until = performance.now() + 60000
      do {
        await snapshot()
        if (viewers.length === expected && viewers.every(predicate)) return
        await context.sleep(40)
      } while (performance.now() < until)
      throw new Error('Timed out waiting for ' + label)
    }
    async function stage(position) {
      await context.command('/whtest horizontal crowd ' + position + (flying ? ' flying' : ''),
        new RegExp('HORIZONTAL crowd=' + count + '$'), 20000)
      if (position === 'away') await wait(v => v.away, 'viewers beyond the portal and its visible chunks')
      else await wait(v => v.staged, 'viewers facing aperture')
    }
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
          phase[path] = { count: group.length, median: values[Math.floor(group.length / 2)],
            p95: values[Math.ceil(0.95 * group.length) - 1], max: values.at(-1),
            bytes: group.reduce((n, v) => n + v.wireBytes, 0) }
        }
      }
      console.error('delivery ms', phase.median, phase.max)
    }
    async function sampleProjectors(target) {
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
        target.projectors = diagnostics.length
        target.patches = diagnostics.reduce((n, line) => n + Number(/(?:opaque|visible)Patches=(\d+)/.exec(line)?.[1] ?? 0), 0)
        target.example = diagnostics[0]
        console.error('projectors', target.projectors, 'incremental edits', target.patches)
      }
    }
    function sample(name) {
      const total = field => viewers.reduce((sum, v) => sum + v[field], 0)
      const phase = { name, ready: viewers.filter(v => v.ready).length, staged: viewers.filter(v => v.staged).length,
        viewers: viewers.filter(v => v.updates > 0).length, packets: total('packets'), bytes: total('bytes'),
        // TCP payload received since staging includes normal gameplay and compression.
        wireBytes: viewers.reduce((sum, v) => sum + v.wireBytes, 0),
        states: [...(viewers[0]?.markers.keys() ?? [])].slice(0, 20), session: viewers[0]?.peer?.state,
        violations: viewers.filter(v => v.peer?.violationCount).length,
        missing: viewers.filter(v => !v.updates).slice(0, 5).map(v => ({
          name: v.username, state: v.peer?.state, received: v.peer?.received,
          portals: v.peer?.portals, receivedTypes: v.peer?.types
        })) }
      report.phases.push(phase)
      console.error(JSON.stringify(phase))
      return phase
    }
    try {
      await context.command('/whtest horizontal setup' + (control ? ' control' : ''),
        control ? /HORIZONTAL ready projection=OFF/ : /HORIZONTAL ready/, 60000)
      // Large crowds can saturate a single protocol driver with player locator updates.
      // The optional isolation run suppresses only that vanilla traffic on the disposable fixture.
      await context.command('/gamerule minecraft:locator_bar ' + locatorBar, /locator_bar/i)
      await context.command('/setworldspawn -112 -60 0', /spawn point|spawn location/i)
      await context.command('/tp @s 0 124 0 0 -90', /Teleported/i)
      // Each peer decodes every nearby player's traffic. Scale the number of
      // event loops with the crowd, leaving CPU available to the test server.
      report.drivers = Math.min(availableParallelism(), Math.ceil(count / 32))
      for (let i = 0; i < report.drivers; i++) drivers.push(driver(context.server, context.bot.version, fail))
      for (let i = 0; i < count; i++) {
        if (failure) throw failure
        drivers[(i + Math.floor(i / drivers.length)) % drivers.length].connect(i, mode === 'mesh' || (mode === 'mixed' && i % 2 === 1))
        await context.sleep(110)
        // Let each driver finish configuration before it starts another
        // round of logins. All peers still enter the aperture together.
        if ((i + 1) % drivers.length === 0 && i + 1 < count) {
          await wait(v => v.ready, 'player configuration', i + 1)
        }
      }
      await wait(v => v.ready, 'connection')
      await context.sleep(1200)
      await context.command('/whtest horizontal ticks reset', /ticksReset/)
      await snapshot('start')
      const stagedAt = performance.now()
      await stage(layout)
      if (control) {
        await context.sleep(settleMs)
        await snapshot()
        report.ticks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
        context.expect(viewers.every(v => !v.peer || v.updates === 0), 'No mesh sections with projection disabled')
        return
      }
      await wait(v => v.updates > 0, 'initial projection')
      report.firstUpdateAllMs = performance.now() - stagedAt
      for (const path of ['vanilla', 'mesh']) {
        const group = viewers.filter(v => !!v.peer === (path === 'mesh'))
        if (group.length) report[path] = { count: group.length,
          firstUpdateAllMs: Math.max(...group.map(v => v.firstUpdate - stagedAt)) }
      }
      console.error('initial all ms', report.firstUpdateAllMs)
      await context.sleep(settleMs)
      await snapshot()
      for (const path of ['vanilla', 'mesh']) {
        const group = viewers.filter(v => !!v.peer === (path === 'mesh'))
        if (!group.length) continue
        const clear = group.filter(v => v.firstClearAt != null)
        report[path].clearCount = clear.length
        if (clear.length === group.length) {
          report[path].clearAllMs = Math.max(...clear.map(v => v.firstClearAt - stagedAt))
        }
      }
      sample('initial').ticks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
      await context.command('/whtest horizontal ticks reset', /ticksReset/)
      for (const block of ['gold_block', 'diamond_block', 'emerald_block']) {
        await snapshot()
        context.expect(viewers.every(v => !v.markers.has(block)), 'Marker absent before ' + block)
        const start = performance.now()
        await edit(block)
        await wait(v => v.markers.has(block), 'all viewers see ' + block)
        latency(sample(block), start)
        await context.sleep(1000)
        await snapshot()
        context.expect(viewers.every(v => v.patch === block), 'Every cell still shows ' + block + ' after settling')
      }
      context.expect(viewers.every(v => v.markers.has('emerald_block') && !v.markers.has('removed')), 'Each viewer has a live emerald cell')
      const removeAt = performance.now()
      await edit('air')
      await wait(v => v.markers.has('removed'), 'clearing the same projected cells')
      latency(sample('removed'), removeAt)
      report.ticks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
      if (reentry) {
        // Projectors are recreated on return. Save the initial counters
        // before leaving so the two lifetimes do not get conflated.
        report.beforeLeaving = {}
        await sampleProjectors(report.beforeLeaving)
        await context.command('/whtest horizontal ticks reset', /ticksReset/)
        await stage('away')
        await context.sleep(settleMs)
        report.departureTicks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
        await edit('lapis_block')
        await context.sleep(1000)
        await snapshot()
        context.expect(viewers.every(v => !v.markers.has('lapis_block')), 'Fresh marker has not already been counted')
        await context.command('/whtest horizontal ticks reset', /ticksReset/)
        const returnedAt = performance.now()
        await stage(layout)
        await wait(v => v.markers.has('lapis_block'), 'each returning viewer sees the edit made in their absence')
        latency(sample('lapis_block'), returnedAt)
        context.expect(viewers.every(v => !v.markers.has('removedAgain')), 'Fresh projection remains visible')
        const clearAt = performance.now()
        await edit('air')
        await wait(v => v.markers.has('removedAgain'), 'the same lapis cells clear after re-entry')
        latency(sample('removedAgain'), clearAt)
        report.returnTicks = await context.command('/whtest horizontal ticks', /HORIZONTAL ticks count=/)
      }
      await sampleProjectors(report)
      if (reentry) await context.sleep(1000)
      await snapshot()
      context.expect(viewers.every(v => v.patch === 'air'), 'Every marker remains cleared')
      context.expect(!viewers.some(v => v.peer?.violationCount), 'No ClientView protocol violations')
      context.expect(viewers.every(v => !v.peer || v.peer.state === 'CLIENT_VIEW'), 'All modded peers stayed in ClientView mode')
      if (failure) throw failure
    } finally {
      closing = true
      report.traffic = viewers.filter(v => v.traffic).map(v => ({
        path: v.peer ? 'mesh' : 'vanilla', username: v.username, types: v.traffic
      }))
      sample('final')
      for (const d of drivers) d.close()
    }
  }
}
