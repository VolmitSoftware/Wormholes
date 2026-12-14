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
3. Start the instance through Multiplexor. Require `MOTION_RESULT PASS live`.
   Check the log for both players seeing the same edited pose, exclusive
   ownership, cancellation, release, reacquisition and loss of the wand.
4. Check that no players remain, send `stop` to the console and wait for
   shutdown. Keep the same instance, including `motion-probe.saved`, and
   start it again. Require `MOTION_RESULT PASS restart`. This checks the
   persisted pose, wrong-target rejection, placement, mining without moving
   the camera, chest inventory transfers and crossing.
5. Treat any `MOTION_RESULT FAIL` or missing result as a failure. After
   shutdown, remove the disposable instance and its world.

The simulated players acknowledge teleports and request actions through the
server's packet handlers. The probe verifies server state and outbound messages.
It cannot measure client frame timing, draw shader output or emulate network latency.
