# Movable portal server regression

This test runs against the packaged Fabric 26.4.1 mod on a dedicated server. Two
embedded players use the server's ClientView negotiation and packet codecs.
No game client, window, sound device or external player account is needed.

From the Wormholes checkout, build the production mod and test mod together.

```sh
./gradlew -p adapters/fabric -PminecraftVersion=26.4.1 \
  -I "$PWD/src/test/client/headless/server/compile.gradle" \
  :verifyModdedArtifact :motionProbeJar
```

1. Create an isolated, disposable Fabric 26.4.1 server through ServerMultiplexor.
   Use a fresh flat world, a free loopback port and zero spawn protection.
   The probe changes blocks, creates portals and grants the simulated players
   test permissions. Keep it out of regular worlds and distribution jars.
2. From `adapters/fabric/build/26.4.1`, copy the Wormholes jar in `libs/` and
   `motionProbe/motion-probe.jar` to the instance's `mods/` directory.
   Create an empty `motion-probe.enabled` file in the instance root.
   Run this procedure twice with separate fresh worlds. Leave the exit in
   the Overworld for the first run. For the second, create an empty
   `motion-probe.nether` file alongside the marker before starting the
   server and keep it through restart. This clears a small area around
   the exit in the disposable Nether.
3. Start the instance through Multiplexor. Require `MOTION_RESULT PASS live`.
   Check the log for both players seeing the same edited pose, exclusive
   ownership, cancellation, release, reacquisition and loss of the wand.
   Check both the legacy sneak gesture and the newer tap, lock, roll, tilt and
   unlock sequence. Only the editor should receive the outline, and stationary
   poses should generate no duplicate outline packets.
   A redstone block at the old position must have no effect. Two pulses
   at the new position must close and reopen the portal.
4. Check that no players remain, send `stop` to the console and wait for
   shutdown. Keep the same instance, including `motion-probe.saved`, and
   start it again. Require `MOTION_RESULT PASS restart`. This checks the
   persisted pose, 60 stationary placement and mining cycles, wrong-target
   rejection and chest inventory transfers. Both routes must accept 12
   consecutive crossings one tick apart, with the matching world and affine
   transform at each acceptance. Require zero view resets and zero corrective
   teleports. The Nether run also replays a delayed chunk readiness callback.
   The delivered column must stay out of the pending queue. Allow at least
   568 server ticks after startup.
5. Treat any `MOTION_RESULT FAIL` or missing result as a failure. After
   shutdown, remove the disposable instance and its world.

Each generation exercises duplicate cached mesh claims and revocations. Same-world
views also claim and release local sections at both extremes of the section grid.
Check `MOTION_MESH` for accepted acknowledgements on restart and zero stale
acknowledgements on both runs.

The simulated players acknowledge teleports and request actions through the
server's packet handlers. The probe verifies server state and outbound messages.
It cannot measure client frame timing, draw shader output or emulate network latency.

## Crossing other portal types

On the disposable server, leave `motion-probe.enabled` in place and add
`crossing-probe.enabled` before startup. Its first word selects one route.

| Value | Route |
| --- | --- |
| `LOCAL` | Link eight blocks apart within the same chunk, without a remote level |
| `NEAR` | Link 32 blocks apart, with overlapping views |
| `LINKED` | Distant link 400 blocks apart |
| `NETHER` | Vanilla obsidian frame converted to a managed Nether portal |
| `PERSONAL` | Personal pocket door on a chunk boundary |
| `PUBLIC` | Public pocket door and its dedicated return ticket |

After the route name you can set the delay between crossings in ticks, the
requested view distance and the ticks to wait after the first route is armed.
The defaults are zero, two and zero. The probe checks that the server view
distance is at least the requested distance and records both in `CROSS_SETUP`.
Try `PERSONAL` for immediate
reversals, `PERSONAL 23` for slower crossings, `NETHER 0 19` for a cold start
and `NETHER 0 19 40` to allow two seconds of preparation at 20 TPS.

The probe opens closed doors and submits twelve crossings through the packet
handlers. It keeps a separate record of full chunk and forget packets for each
level, swaps caches at each acceptance and checks every column the route
claims to have delivered. Each `CROSS_SUBMIT` reports how many of the nine
columns around the landing have arrived, how many the server has loaded or
can send, and the offset from the route centre. `returnAllowed` records whether
the route permits a return. `reverseReady` checks for a usable inverse route
at submission time, before the server replies. The landing must already be
present. For a remote destination, `CROSS_ACCEPT` measures the same nine
columns at the exact point the client receives permission to switch levels.
After the final crossing, the player stays still. The entire tracking view
must arrive within 400 ticks of the final delay. Require `CROSS_TERRAIN` with
`missing=0` and `MOTION_RESULT PASS restart`. A stream reset, respawn, position
correction, incorrectly predicted arrival or wrong return location also fails
the run. Remove the extra marker after shutdown to use the original
moving-portal scenario again.
