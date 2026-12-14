// A block can arrive in multiple packets. Only publish a new timestamp after
// every expected cell has the same state. A different terrain generation
// must earn its own complete observation.
export function observeMarker(viewer, single) {
  const edge = single ? 1 : 3
  const states = Array(edge * edge).fill(undefined)
  let stream
  return (x, z, state, generation) => {
    if (stream !== generation) {
      states.fill(undefined)
      stream = generation
    }
    const next = state === 'barrier' ? 'air' : state
    states[z * edge + x] = next
    viewer.patch = next && states.every(cell => cell === next) ? next : undefined
    if (!viewer.patch) return
    let marker = next
    if (next === 'air') {
      if (viewer.markers.has('lapis_block')) marker = 'removedAgain'
      else if (viewer.markers.has('emerald_block')) marker = 'removed'
      else {
        viewer.firstClearAt ??= performance.now()
        return
      }
    }
    if (!viewer.markers.has(marker)) viewer.markers.set(marker, performance.now())
  }
}
