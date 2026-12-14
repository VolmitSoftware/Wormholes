# Voxy compatibility check

Run with JDK 25 and the matching Fabric dependencies already cached by Gradle.

```sh
src/test/client/headless/voxy/run.sh 26.3 Wormholes.jar voxy.jar sodium.jar
```

| Minecraft | Voxy | Sodium releases to check |
|---|---|---|
| 26.1.2 | 0.2.18-beta | 0.9.1 |
| 26.2 | 0.2.19-beta | 0.9.1 and 0.9.2 |
| 26.3 | 0.2.21-beta | 0.9.3 and 0.9.4 |

The probe reads the packaged mixin configuration, applies the Voxy hook through
Fabric's Mixin service and verifies the transformed interface on the JVM. It
calls the merged hook with a stand-in renderer holder through every sequence
of eight portal and mirror layers. Sodium's real terrain tree is traversed
before and after removing a section. The test uses simulated GPU allocations
for both the per-region and shared arena APIs.

This runs without a game, server, window or sound device. It cannot exercise
Voxy's GPU pipeline or validate a shader pack. Distant terrain is limited
to the outer view. A nested draw uses the normal portal terrain and fog.
