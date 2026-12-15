# Movable portal server regression

This test runs against the packaged Fabric 26.4 mod on a dedicated server. Two
embedded players use the server's ClientView negotiation and packet codecs.
No game client, window, sound device or external player account is needed.

From the Wormholes checkout, build the production mod and test mod together.

```sh
./gradlew -p adapters/fabric -PminecraftVersion=26.4 \
  -I "$PWD/src/test/client/headless/server/compile.gradle" \
  :verifyModdedArtifact :motionProbeJar
```

1. Create an isolated, disposable Fabric 26.4 server through ServerMultiplexor.
   Use a fresh flat world, a free loopback port and zero spawn protection.
   The probe changes blocks, creates portals and grants the simulated players
   test permissions. Keep it out of regular worlds and distribution jars.
2. From `adapters/fabric/build/26.4`, copy the Wormholes jar in `libs/` and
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
| `NEAR` | Local link 32 blocks apart |
| `LINKED` | Distant link 400 blocks apart |
| `NETHER` | Vanilla obsidian frame converted to a managed Nether portal |
| `PERSONAL` | Personal pocket door on a chunk boundary |
| `PUBLIC` | Public pocket door and its dedicated return ticket |

An optional second word sets the number of ticks to wait after each acceptance.
Run `PERSONAL` for immediate reversals and `PERSONAL 23` for slower crossings.
The probe opens a closed door before attempting the next crossing. It uses the
server's actual travel offers and packet handlers and checks twelve consecutive
acceptances against the projected positions. A reset, respawn, position
correction or return to the wrong location fails the run. Require
`MOTION_RESULT PASS restart` for each route. Remove the extra marker after
shutdown to use the original moving-portal scenario again.
