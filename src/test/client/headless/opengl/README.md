# Windowless OpenGL portal checks

Use macOS, JDK 25 and a populated Fabric 26.4.1 Gradle cache. Supply the Minecraft version, matching client jar and built mod jar. Repeat those three arguments to check several packages in one run.

```sh
src/test/client/headless/opengl/run.sh 26.4.1 ~/.gradle/caches/fabric-loom/26.4.1/minecraft-client.jar /path/to/Wormholes.jar
```

The probe creates a CGL core context and draws into an offscreen framebuffer. It runs offline without a game window, audio or server. The jars provide shader resources. For 1.20.1 through 26.2 it expands Minecraft imports and compiles GLSL directly. For 26.3 and 26.4.1 it uses Shaderc and the 26.4.1 RenderPearl OpenGL translator with consistent synthetic resource slots across stages.

The test links selected portal shader variants and checks screen texels, clipping and depth on four tilted quads at odd resolution. On 26.4.1 it also checks stationary direct and stencil replay. It does not run a loader, initialize Iris or Oculus, validate in-game bindings or exercise shader pack reloads. Use the sibling Metal probe for moving capture masks and cloud comparisons.
