# Windowless Sodium terrain relocation check

Use JDK 25 and a populated Fabric Gradle cache. Run from the repository root with the packaged mod and a matching Sodium jar.

```sh
src/test/client/headless/sodium/run.sh 26.4.1 /path/to/Wormholes.jar /path/to/sodium-fabric-0.9.4-mc26.4.jar
```

The probe applies the packaged mixin to Sodium's real shared buffer arena using Fabric's Mixin service. It fragments a buffer, requests incremental compaction, counts copy commands, and frees and reallocates the entire buffer. It repeats this with an independent shader renderer, after returning to the main layer, after switching shader state, on other backends and after disconnect.

Minecraft, Iris, the graphics device and the server are never started. The test uses a simulated shader backend and command encoder. It checks whether a risky copy would reach the driver. It cannot reproduce a native driver fault. Use the OpenGL and Metal probes for offscreen GPU checks.
