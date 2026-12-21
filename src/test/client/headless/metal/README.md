# Offscreen portal checks on Apple Silicon

Use a local Metal Shaders jar for Fabric 26.4.1, JDK 25, Swift with the macOS SDK, and a populated Fabric Gradle cache. Run from the Wormholes root.

```sh
src/test/client/headless/metal/run.sh /path/to/metal-2.0.3-alpha+mc26.4.jar
```

The script runs offline. It creates texture targets directly on the default Metal device. It opens no window, starts no Minecraft instance or server, and uses no audio. The temporary classes, generated shader sources and texture data are removed on exit. Only use jars you trust because the probe calls the mod's own translation and shader assembly code.

* The Java step compiles the current GLSL using Shaderc, calls the installed mod's SPIRV-Cross translation and applies the production Wormholes rewrites. The Swift probes bind Shaderc's automatic slots directly. Changes to the translator or resource declarations can require matching slot changes here.
* The pipeline check links the HDR sky and six terrain variants. It runs the mod's cloud compute kernels and compares their output to the CPU weather map and packed noise atlas. It allows one level of rounding difference on at most 0.1% of channels.
* The raster check compares direct and ordinary compositing for six synthetic apertures. It checks screen texels, motion and direct depth encoding, foreground depth ownership and shifted history. Each aperture is rasterized into a coverage mask for 48 simulated camera shifts, turns and zooms. Direct and stencil replay must sample inside the original opening. The check times repeated draws of a single aperture at 512 × 384.
* The viewport check reads successive extents from the mod's actual `ShadeFrame`. It renders fresh captures, the shared layer and both depth paths at six world scales on one allocation, then at 1920 × 1037 and 2560 × 1382 on a 2560 × 1382 allocation. A surface that moves in front of an opening has to keep its own depth. The colour checks encode source coordinates in the texture so a crop or offset fails even with a correct silhouette.

The timing covers only the composite draw. It excludes game simulation, mesh updates, terrain draws and post-processing. This probe does not exercise game resource binding, shader reloads, or transitions in a running client.
