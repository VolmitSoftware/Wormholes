import argparse
from collections.abc import Iterator
import contextlib
import fcntl
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
import zipfile

import owner_instance


ROOT = Path(__file__).resolve().parents[3]
FABRIC = ROOT / "adapters/fabric"
VANILLA_PREPARATION_MIXINS = "wormholes_vanilla_preparation_clientgametest.mixins.json"
QA_WORKSPACE: Path = next(parent for parent in ROOT.parents if (parent / "ServerMultiplexor").is_dir()) / "ServerMultiplexor/.multiplexor/qa"
SOUND_CATEGORIES: tuple[str, ...] = ("master", "music", "record", "weather", "block", "hostile", "neutral", "player", "ambient", "voice", "ui")
HIDDEN_BRIDGE_MIXINS: frozenset[str] = frozenset({"WindowMixin", "MouseHandlerMixin", "InputConstantsMixin", "RenderSystemMixin"})
VERSION_BRIDGE_MIXINS: dict[str, frozenset[str]] = {"26.4.1": frozenset({"WindowShowMixin", "MouseInputTypeMixin"})}
# Tests that read OpenGL objects directly; Vulkan draws streamed views and has neither.
OPENGL_ONLY_TESTS: dict[str, frozenset[str]] = {
    # PortalStencilResize asserts the main target's stencil attachment, which only the OpenGL stencil views use.
    "edge": frozenset({"art.arcane.wormholes.clientgametest.PortalStencilResizeClientGameTest"}),
    # CardinalLighting reads the lighting uniform buffers back through their OpenGL handles.
    "compatibility": frozenset({"art.arcane.wormholes.clientgametest.CardinalLightingClientGameTest"}),
}


def groovy(value: str) -> str:
    return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"


def version_manifest(version: str) -> dict:
    path = ROOT / "gradle/minecraft-versions" / (version + ".json")
    if not path.is_file():
        raise ValueError("Unsupported Minecraft version " + version)
    return json.loads(path.read_text())


def supported_versions() -> list[str]:
    return sorted(path.stem for path in (ROOT / "gradle/minecraft-versions").glob("*.json"))


def version_overlays(version: str) -> list[str]:
    return version_manifest(version).get("overlays", [version])


def cached_mod(name: str, version: str) -> Path:
    key = "distantHorizons" if name == "distanthorizons" else name
    coordinate = version_manifest(version)["renderDependencies"]["fabric"][key]
    group, artifact, mod_version = coordinate.split(":")
    cache = Path.home() / ".gradle/caches/modules-2/files-2.1" / group / artifact / mod_version
    candidates = list(cache.glob("*/*.jar"))
    if len(candidates) != 1:
        raise FileNotFoundError("Run the Fabric build to resolve its pinned " + name + " dependency first")
    return candidates[0]


def option_overrides() -> dict[str, str]:
    return {"soundCategory_" + category: "0.0" for category in SOUND_CATEGORIES} | {"enableVsync": "false"}


def client_options() -> str:
    return "".join(key + ":" + value + "\n" for key, value in option_overrides().items())


def owner_option_overrides() -> dict[str, str]:
    # The owner's window is focused; the harness window never is, and must not pause the game for it.
    return option_overrides() | {"pauseOnLostFocus": "false"}


def owner_shader_pack(path: Path) -> Path:
    # A bare pack name means the pack of that name in the owner's instance.
    if path.exists() or len(path.parts) != 1:
        return path.resolve()
    return owner_instance.game_directory(owner_instance.OWNER_INSTANCE) / "shaderpacks" / path.name


def mod_set_label(owner_list: bool, mods: list[Path]) -> str:
    if owner_list:
        return owner_instance.LABEL + (" + " + str(len(mods)) + " --mod jar(s)" if mods else "")
    return str(len(mods)) + " --mod jar(s)" if mods else "no added mods"


def quiet_agent(root: Path = ROOT) -> Path:
    agent: Path = root / "build/client-automator/quiet-agent.jar"
    if not agent.is_file():
        raise FileNotFoundError("Missing " + str(agent) + "; build it with bash src/test/client/build.sh before starting a hidden client")
    return agent


def client_jvm_args(agent: Path, jvm_args: list[str]) -> list[str]:
    return ["-javaagent:" + str(agent)] + jvm_args


def target_build_directory(adapter: Path, version: str) -> Path:
    defaults: str = (ROOT / "gradle.properties").read_text()
    default_version: str = re.search(r"^minecraftVersion=(\S+)$", defaults, re.MULTILINE).group(1)
    return adapter / "build" if version == default_version else adapter / "build" / version


def gradle_command(script: Path, version: str) -> list[str]:
    # Loom keeps launch.cfg in the project cache dir; the per-version dir is the one the modded artifact builds use.
    return [str(ROOT / "gradlew"), "--init-script", str(script), "runClientGameTest", "-PminecraftVersion=" + version, "--no-daemon",
            "--console=plain", "--project-cache-dir", str(FABRIC / ".gradle/targets" / version)]


@contextlib.contextmanager
def build_lock(adapter: Path, version: str) -> Iterator[None]:
    # Same lock as /tmp/wormholes-sup/gw: one build of a target at a time; other targets and running clients never wait.
    path: Path = ROOT / ".qa" / ("gradle-" + adapter.name + "-" + version + ".lock")
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        yield


def bridge_mixin_problems(jar: Path, version: str) -> list[str]:
    with zipfile.ZipFile(jar) as archive:
        entries: set[str] = set(archive.namelist())
        config: dict = json.loads(archive.read("instance-automator.mixins.json"))
    problems: list[str] = []
    if config.get("required") is not True:
        problems.append("the mixin config is not required")
    package: str = str(config.get("package", "")).replace(".", "/")
    listed: set[str] = set(config.get("client", []))
    for name in sorted(HIDDEN_BRIDGE_MIXINS | VERSION_BRIDGE_MIXINS.get(version, frozenset())):
        if name not in listed:
            problems.append(name + " is not listed")
        elif package + "/" + name + ".class" not in entries:
            problems.append(name + " is missing")
    return problems


def native_frame(state: dict) -> bool:
    frame: tuple = (state.get("frameWidth"), state.get("frameHeight"))
    if frame == (1920, 1080):
        return True
    declared: list[str] = str(state.get("declaredFrameSize") or "").split("x")
    return len(declared) == 2 and all(value.isdigit() for value in declared) and frame == (int(declared[0]), int(declared[1]))


def client_mixins(mixins: list[str], metal: bool, graphics_backend: str) -> list[str]:
    # The fixed vanilla bank probe reads OpenGL programs. A default launch keeps it because the device picks
    # its backend at startup; the probe then skips itself when that backend is not OpenGL.
    if metal or graphics_backend not in ("", "opengl"):
        return [mixin for mixin in mixins if mixin != VANILLA_PREPARATION_MIXINS]
    return list(mixins)


def selected_tests(suite: str, names: list[str], graphics_backend: str = "") -> list[str]:
    metadata = json.loads((FABRIC / "src/clientGameTest/resources/fabric.mod.json").read_text())
    if not names:
        key = {"edge": "fabric-client-gametest", "compatibility": "wormholes-compatibility-gametest", "shader": "wormholes-shader-gametest", "dh": "wormholes-dh-gametest", "menus": "wormholes-native-menu-gametest"}[suite]
        # The other shader tests assert the stencil path's shaded views or read OpenGL objects; Vulkan draws streamed views.
        if suite == "shader" and graphics_backend == "vulkan":
            key = "wormholes-shader-vulkan-gametest"
        tests: list[str] = metadata["entrypoints"][key]
        if graphics_backend == "vulkan":
            return [test for test in tests if test not in OPENGL_ONLY_TESTS.get(suite, frozenset())]
        return tests
    selected: list[str] = []
    for name in names:
        class_name = name if name.endswith("ClientGameTest") else name + "ClientGameTest"
        source = FABRIC / "src/clientGameTest/java/art/arcane/wormholes/clientgametest" / (class_name + ".java")
        if not source.is_file():
            raise ValueError("Unknown client test: " + name)
        selected.append("art.arcane.wormholes.clientgametest." + class_name)
    return selected


def init_script(run: Path, resources: Path, bridge: Path, sodium: Path | None, token: str, iris: Path | None,
                distant_horizons: Path | None, shader: bool, jvm_args: list[str], baseline: Path | None,
                baseline_resources: Path | None, replaced: list[Path], mods: list[Path], server: str | None, username: str | None,
                graphics_backend: str = "") -> str:
    dependencies = "fabric.dependencies.add('clientGameTestRuntimeOnly', fabric.files(" + groovy(str(bridge)) + "))"
    if sodium is not None:
        dependencies += "\n    fabric.dependencies.add('clientGameTestRuntimeOnly', fabric.files(" + groovy(str(sodium)) + "))"
    if iris is not None:
        dependencies += "\n    fabric.dependencies.add('clientGameTestRuntimeOnly', fabric.files(" + groovy(str(iris)) + "))"
    if distant_horizons is not None:
        dependencies += "\n    fabric.dependencies.add('clientGameTestRuntimeOnly', fabric.files(" + groovy(str(distant_horizons)) + "))"
    for mod in mods:
        dependencies += "\n    fabric.dependencies.add('clientGameTestRuntimeOnly', fabric.files(" + groovy(str(mod)) + "))"
    overlay = ""
    if baseline is not None:
        originals = ", ".join(groovy(str(path.resolve())) for path in replaced)
        overlay = """Set replacedSources = [ORIGINALS] as Set
    fabric.sourceSets.main.java.exclude { entry -> replacedSources.contains(entry.file.canonicalPath) || entry.file.name == 'IrisPortalPreparationMixin.java' }
    fabric.sourceSets.main.java.srcDir(OVERLAY)
    fabric.sourceSets.main.resources.exclude { entry -> entry.file.canonicalPath == ORIGINAL_MIXINS }
    fabric.sourceSets.main.resources.srcDir(OVERLAY_RESOURCES)
    fabric.sourceSets.clientGameTest.java.exclude { entry -> entry.file.name == 'ShaderHistoryClientGameTest.java' }
""".replace("ORIGINALS", originals).replace("OVERLAY_RESOURCES", groovy(str(baseline_resources))).replace("OVERLAY", groovy(str(baseline))).replace("ORIGINAL_MIXINS", groovy(str((ROOT / "adapters/modded-common/src/main/resources/wormholes.mixins.json").resolve())))
    arguments = "\n".join("        vmArg(" + groovy(argument) + ")" for argument in jvm_args)
    connection: list[str] = []
    if server is not None:
        connection.append("systemProperties.put('wormholes.clientgametest.server', " + groovy(server) + ")")
        connection.append("systemProperties.put('fabric.client.gametest.disableNetworkSynchronizer', 'true')")
    if username is not None:
        connection.append("programArgs('--username', " + groovy(username) + ")")
        connection.append("systemProperties.put('wormholes.clientgametest.username', " + groovy(username) + ")")
    if graphics_backend:
        connection.append("programArgs('--graphicsBackend', " + groovy(graphics_backend) + ")")
    return """gradle.projectsEvaluated {
    Project fabric = gradle.rootProject
    if (fabric.name != 'wormholes-fabric') {
        return
    }
    File runRoot = new File(RUN_ROOT)
    File resources = new File(TEST_RESOURCES)
    DEPENDENCIES
    OVERLAY_CONFIGURATION
    fabric.sourceSets.clientGameTest.resources.setSrcDirs([resources])
    fabric.tasks.named('processResources').configure {
        outputs.upToDateWhen { false }
    }
    fabric.extensions.getByName('loom').runs.named('clientGameTest').configure {
        runDirectory.set(runRoot)
        startFirstThread()
        programArgs('--width', '1920', '--height', '1080')
        systemProperties.put('fabric.client.gametest.testModResourcesPath', resources.absolutePath)
        systemProperties.put('automator.hidden', 'true')
        systemProperties.put('fabric.noGui', 'true')
        systemProperties.put('automator.muted', 'true')
        systemProperties.put('automator.frameWidth', '1920')
        systemProperties.put('automator.frameHeight', '1080')
        systemProperties.put('automator.port', '0')
        systemProperties.put('automator.token', TOKEN)
        systemProperties.put('automator.output', new File(runRoot, 'automator').absolutePath)
        systemProperties.put('wormholes.test.dhShaders', SHADER_PACK)
        systemProperties.put('wormholes.test.shaderPackRequested', SHADER_PACK)
        systemProperties.put('wormholes.test.fabricPhasedShutdown', 'true')
        systemProperties.put('wormholes.clientgametest.baseline', BASELINE)
        EXTERNAL_CONNECTION
        JVM_ARGUMENTS
    }
    fabric.tasks.matching { it.name == 'deleteGameTestRunDir' }.configureEach {
        enabled = false
    }
    fabric.tasks.matching { it.name == 'acceptGameTestEula' }.configureEach {
        eulaFile.set(new File(runRoot, 'eula.txt'))
    }
}
""".replace("RUN_ROOT", groovy(str(run))).replace("TEST_RESOURCES", groovy(str(resources))).replace("DEPENDENCIES", dependencies).replace("TOKEN", groovy(token)).replace("SHADER_PACK", groovy(str(shader).lower())).replace("OVERLAY_CONFIGURATION", overlay).replace("JVM_ARGUMENTS", arguments).replace("BASELINE", groovy(str(baseline is not None).lower())).replace("EXTERNAL_CONNECTION", "\n        ".join(connection))


def volmlib_script(volmlib: Path) -> str:
    # Each target builds the included VolmLib into its own directory, as /tmp/wormholes-sup/gw does.
    return """gradle.rootProject { Project root ->
    if (root.name == 'VolmLib') {
        root.allprojects { Project candidate ->
            String relativePath = candidate.path == ':' ? 'root' : candidate.path.substring(1).replace(':', '/')
            candidate.layout.buildDirectory.set(new File(VOLMLIB, relativePath))
        }
    }
}
""".replace("VOLMLIB", groovy(str(volmlib)))


def snapshot_script(run: Path, launch: Path, volmlib: Path) -> str:
    # The client must not load classes from build outputs that later compiles rewrite. The build stops before Loom's
    # exec, copies every classpath entry outside the Gradle user home into the run directory, points launch.cfg at
    # the copies and leaves the launch for the harness.
    return volmlib_script(volmlib) + """gradle.projectsEvaluated {
    Project fabric = gradle.rootProject
    if (fabric.name != 'wormholes-fabric') {
        return
    }
    File runRoot = new File(RUN_ROOT)
    File launchFile = new File(LAUNCH)
    fabric.tasks.named('runClientGameTest').configure { Task task ->
        task.useArgFile.set(false)
        task.doFirst {
            java.nio.file.Path userHome = fabric.gradle.gradleUserHomeDir.canonicalFile.toPath()
            java.nio.file.Path snapshot = new File(runRoot, 'classpath').toPath()
            java.nio.file.Files.createDirectories(snapshot)
            Map<String, String> copies = [:]
            List<String> classpath = []
            int index = 0
            for (File entry : task.internalClasspath.files) {
                if (!entry.exists()) {
                    continue
                }
                java.nio.file.Path source = entry.canonicalFile.toPath()
                if (source.startsWith(userHome)) {
                    classpath.add(source.toString())
                    continue
                }
                java.nio.file.Path copy = snapshot.resolve((index++) + '-' + source.fileName.toString())
                java.nio.file.Files.walk(source).withCloseable { stream ->
                    stream.forEach { java.nio.file.Path path ->
                        java.nio.file.Path target = copy.resolve(source.relativize(path).toString())
                        if (java.nio.file.Files.isDirectory(path)) {
                            java.nio.file.Files.createDirectories(target)
                        } else {
                            java.nio.file.Files.copy(path, target)
                        }
                    }
                }
                copies[entry.absolutePath] = copy.toString()
                copies[source.toString()] = copy.toString()
                classpath.add(copy.toString())
            }
            String configArgument = '-Dfabric.dli.config='
            List<String> jvmArgs = []
            for (String argument : task.allJvmArgs) {
                if (!argument.startsWith(configArgument)) {
                    jvmArgs.add(argument)
                    continue
                }
                String groupsKey = 'fabric.classPathGroups='
                List<String> lines = new File(argument.substring(configArgument.length())).readLines('UTF-8').collect { String line ->
                    String value = line.trim()
                    if (!value.startsWith(groupsKey)) {
                        return line
                    }
                    String groups = value.substring(groupsKey.length()).split(';', -1).collect { String group ->
                        group.split(File.pathSeparator, -1).collect { String path -> copies.getOrDefault(path, path) }.join(File.pathSeparator)
                    }.join(';')
                    return line.substring(0, line.indexOf(groupsKey)) + groupsKey + groups
                }
                File config = new File(runRoot, 'launch.cfg')
                config.write(lines.join('\\n') + '\\n', 'UTF-8')
                jvmArgs.add(configArgument + config.absolutePath)
            }
            File classpathArguments = new File(runRoot, 'classpath.args')
            classpathArguments.write('-cp\\n"' + classpath.join(File.pathSeparator).replace('\\\\', '\\\\\\\\').replace('"', '\\\\"') + '"\\n', 'UTF-8')
            List<String> programArgs = new ArrayList<>(task.args)
            for (CommandLineArgumentProvider provider : task.argumentProviders) {
                programArgs.addAll(provider.asArguments())
            }
            launchFile.write(groovy.json.JsonOutput.toJson([
                commandLine: [task.javaLauncher.get().executablePath.asFile.absolutePath] + jvmArgs + ['@' + classpathArguments.absolutePath, task.mainClass.get()] + programArgs,
                workingDir: task.internalRunDir.get().asFile.absolutePath,
                environment: task.internalEnvironmentVars.get().collectEntries { String key, Object value -> [key, String.valueOf(value)] }
            ]), 'UTF-8')
            throw new org.gradle.api.tasks.StopExecutionException()
        }
    }
}
""".replace("RUN_ROOT", groovy(str(run))).replace("LAUNCH", groovy(str(launch)))


def dh_jar(path: Path, game_version: str) -> dict:
    with zipfile.ZipFile(path) as archive:
        metadata = json.loads(archive.read("fabric.mod.json"))
    if metadata.get("id") != "distanthorizons":
        raise ValueError("--distant-horizons requires an official Distant Horizons jar")
    if game_version not in str(metadata.get("depends", {}).get("minecraft", "")):
        raise ValueError("The DH jar does not declare Minecraft " + game_version + " support")
    return metadata


def fabric_mod(path: Path) -> dict:
    if not path.is_file():
        raise ValueError("--mod requires an existing jar: " + str(path))
    with zipfile.ZipFile(path) as archive:
        if "fabric.mod.json" not in archive.namelist():
            raise ValueError("--mod requires a Fabric mod jar: " + str(path))
        return json.loads(archive.read("fabric.mod.json"), strict=False)


def supported_dh_pack(path: Path) -> None:
    if path.is_dir():
        names = [entry.relative_to(path).as_posix() for entry in path.rglob("*") if entry.is_file()]
    else:
        with zipfile.ZipFile(path) as archive:
            names = archive.namelist()
    for dimension in ["world0", "world-1", "world1"]:
        for program in ["dh_terrain", "dh_water"]:
            for stage in ["vsh", "fsh"]:
                if "shaders/" + dimension + "/" + program + "." + stage not in names:
                    raise ValueError("DH acceptance requires terrain/water shader stages for " + dimension)


def baseline_overlay(source: Path, evidence: Path) -> tuple[Path, Path, list[Path]]:
    replacements: list[Path] = []
    overlay = evidence / "baseline-java"
    resources = evidence / "baseline-resources"
    resources.mkdir()
    prefix = Path("adapters/modded-common/src/main/java")
    for path in source.rglob("*.java"):
        relative = path.relative_to(source)
        if not relative.is_relative_to(prefix):
            raise ValueError("Baseline Java source is outside the modded-common main source root: " + str(relative))
        destination = overlay / relative.relative_to(prefix)
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, destination)
        replacements.append(ROOT / relative)
    required = {"IrisViewPipelines.java", "IrisPipelines.java", "IrisViewPipelineCache.java", "IrisPipelineSchedule.java",
                "PipelineBackend.java", "IrisPipelineBackend.java", "PortalStencilRenderer.java", "PortalViews.java"}
    if not required.issubset({path.name for path in replacements}):
        raise ValueError("Iris baseline is incomplete; missing " + ", ".join(sorted(required - {path.name for path in replacements})))
    renderer_mixin = prefix / "art/arcane/wormholes/modded/mixin/client/PortalLevelRendererMixin.java"
    mixin_source = (ROOT / renderer_mixin).read_text()
    preparation = "        PortalStencilRenderer.instance().prepareFrame((LevelRenderer) (Object) this, levelRenderState.cameraRenderState);\n"
    drawing = "PortalStencilRenderer.instance().renderPortals(levelRenderState.cameraRenderState);"
    if mixin_source.count(preparation) != 1 or mixin_source.count(drawing) != 1:
        raise ValueError("Iris baseline renderer hook does not match the current render ordering")
    mixin_source = mixin_source.replace(preparation, "").replace(drawing,
        "PortalStencilRenderer.instance().renderPortals((LevelRenderer) (Object) this, levelRenderState.cameraRenderState);")
    mixin_overlay = overlay / renderer_mixin.relative_to(prefix)
    mixin_overlay.parent.mkdir(parents=True, exist_ok=True)
    mixin_overlay.write_text(mixin_source)
    replacements.append(ROOT / renderer_mixin)
    mixins = json.loads((ROOT / "adapters/modded-common/src/main/resources/wormholes.mixins.json").read_text())
    for key in ["client", "mixins"]:
        if key in mixins:
            mixins[key] = [name for name in mixins[key] if name != "client.IrisPortalPreparationMixin"]
    (resources / "wormholes.mixins.json").write_text(json.dumps(mixins, indent=2) + "\n")
    return overlay, resources, replacements


def install_shader_packs(run: Path, primary: Path, switch: Path | None) -> None:
    packs: Path = run / "shaderpacks"
    packs.mkdir()
    for pack in [primary] + ([switch] if switch is not None else []):
        if pack.is_dir():
            shutil.copytree(pack, packs / pack.name)
        else:
            shutil.copy2(pack, packs / pack.name)
    config: Path = run / "config"
    config.mkdir(exist_ok=True)
    (config / "iris.properties").write_text("enableShaders=true\nshaderPack=" + primary.name + "\n")


def shader_switch_args(switch: Path | None) -> list[str]:
    return [] if switch is None else ["-Dwormholes.test.switchShaderPack=" + switch.name]


def install_configs(run: Path, configs: list[Path]) -> None:
    if not configs:
        return
    directory: Path = run / "config"
    directory.mkdir(exist_ok=True)
    for config in configs:
        if not config.is_file():
            raise ValueError("--config requires an existing file: " + str(config))
        shutil.copy2(config, directory / config.name)


# Runs in its own session and holds the read end of a pipe the harness keeps open. If the harness dies without
# releasing it (SIGKILL included), the read returns early and the guard stops the child's process group.
GUARD: str = """import os, signal, sys, time
group = int(sys.argv[1])
if sys.stdin.buffer.read() == b"released":
    raise SystemExit
for kind in (signal.SIGTERM, signal.SIGKILL):
    deadline = time.monotonic() + 10
    try:
        os.killpg(group, kind)
        while time.monotonic() < deadline:
            os.killpg(group, 0)
            time.sleep(0.2)
    except (ProcessLookupError, PermissionError):
        raise SystemExit
"""


class ChildGroup:
    """A child started in its own process group; stop() ends that group and nothing else."""

    def __init__(self, command: list[str], cwd: Path | str, output, env: dict[str, str] | None = None) -> None:
        self.process: subprocess.Popen = subprocess.Popen(command, cwd=cwd, env=env, stdout=output, stderr=subprocess.STDOUT,
                                                          stdin=subprocess.DEVNULL, start_new_session=True)
        self.guard: subprocess.Popen = subprocess.Popen([sys.executable, "-I", "-c", GUARD, str(self.process.pid)], stdin=subprocess.PIPE,
                                                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)

    def poll(self) -> int | None:
        return self.process.poll()

    def alive(self) -> bool:
        self.process.poll()
        try:
            os.killpg(self.process.pid, 0)
        except (ProcessLookupError, PermissionError):
            # EPERM: nothing left in the group may be signalled by this harness, so there is nothing more it can stop.
            return False
        return True

    def stop(self) -> None:
        for kind in (signal.SIGTERM, signal.SIGKILL):
            if not self.alive():
                break
            try:
                os.killpg(self.process.pid, kind)
            except (ProcessLookupError, PermissionError):
                break
            deadline: float = time.monotonic() + 10
            while time.monotonic() < deadline and self.alive():
                time.sleep(0.1)
        self.process.wait()
        if self.guard.returncode is not None:
            return
        try:
            self.guard.communicate(b"released", timeout=10)
        except subprocess.TimeoutExpired:
            self.guard.kill()
            self.guard.wait()


class Interrupted(KeyboardInterrupt):
    pass


@contextlib.contextmanager
def interruptible() -> Iterator[None]:
    # SIGTERM and SIGHUP would end the interpreter without cleanup, and a run started in the background inherits an
    # ignored SIGINT; all three stop the run through the same cleanup path.
    def interrupt(number: int, frame: object) -> None:
        raise Interrupted("Interrupted by " + signal.Signals(number).name)
    previous: dict[int, object] = {number: signal.signal(number, interrupt) for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)}
    try:
        yield
    finally:
        for number, handler in previous.items():
            signal.signal(number, handler)


def dump_owned_threads(group: int, output: Path) -> None:
    processes: str = subprocess.check_output(["ps", "-axo", "pid=,pgid=,command="], text=True)
    dumps: list[str] = []
    for line in processes.splitlines():
        parts: list[str] = line.strip().split(maxsplit=2)
        if len(parts) != 3 or parts[1] != str(group) or "/bin/java" not in parts[2]:
            continue
        dump: subprocess.CompletedProcess = subprocess.run(["jcmd", parts[0], "Thread.print", "-l"], capture_output=True, text=True, timeout=60)
        dumps.append(dump.stdout + dump.stderr)
    output.write_text("\n".join(dumps))


def tail(text: str, count: int) -> list[str]:
    return [line for line in text.splitlines() if line.strip()][-count:]


def client_exit(code: int, bridge_up: bool, log: Path, run: Path, evidence: Path) -> str:
    summary: str = ("Client GameTest failed: client JVM exited with code " + str(code) if bridge_up
                    else "Client JVM exited with code " + str(code) + " before the automator bridge came up")
    lines: list[str] = [summary, "", "runtime.log (last lines):"] + ["  " + line for line in tail(log.read_text(errors="replace"), 25)]
    reports: list[Path] = sorted(list((run / "crash-reports").glob("*.txt")) + list(run.glob("hs_err_pid*.log")), key=lambda path: path.stat().st_mtime)
    if reports:
        # Crash reports put the description and the exception at the top.
        lines += ["", reports[-1].name + " (first lines):"] + ["  " + line for line in tail("\n".join(reports[-1].read_text(errors="replace").splitlines()[:30]), 30)]
    (evidence / "client-exit.txt").write_text("\n".join(lines) + "\n")
    return "\n".join(lines[:1] + lines[2:])


def build_failure(text: str) -> str:
    errors: list[str] = re.findall(r"^(\S+\.(?:java|kt|groovy):\d+: error: .+)$", text, re.MULTILINE)
    if errors:
        return "Client build failed to compile: " + errors[0] + ("" if len(errors) == 1 else " (and " + str(len(errors) - 1) + " more errors)")
    wrong: re.Match | None = re.search(r"^\* What went wrong:\n(.+?)(?:\n\s*\n|\Z)", text, re.MULTILINE | re.DOTALL)
    if wrong is not None:
        return "Client build failed: " + " ".join(line.strip() for line in wrong.group(1).splitlines()[:4])
    return "Client build failed"


def watch_client(process: ChildGroup, log: Path, run: Path, evidence: Path, token: str, timeout: int,
                 states: list[dict], recorder: object | None) -> None:
    # The timeout covers the client alone, from its launch; queueing for the build lock and the build are not part of it.
    started: float = time.monotonic()
    last_progress = started
    port: int | None = None
    while (code := process.poll()) is None:
        runtime_output = log.read_text(errors="replace")
        if "WORMHOLES_DH_ACCEPTANCE_FAIL" in runtime_output:
            raise RuntimeError("DH acceptance failed; inspect " + str(log))
        if time.monotonic() - started > timeout:
            dump_owned_threads(process.process.pid, evidence / "threads-at-timeout.txt")
            raise TimeoutError("Client tests exceeded " + str(timeout) + " seconds")
        if port is None:
            match = re.search(r"Instance Automator listening on 127\.0\.0\.1:(\d+)", runtime_output)
            if match:
                port = int(match.group(1))
        if port is not None:
            if recorder is not None:
                recorder.tick(port)
            request = urllib.request.Request("http://127.0.0.1:" + str(port) + "/state", headers={"X-Automator-Token": token})
            try:
                with urllib.request.urlopen(request, timeout=3) as response:
                    state = json.load(response)
            except (urllib.error.URLError, TimeoutError, ConnectionError):
                state = None
            if state is not None:
                states.append({key: state.get(key) for key in ["frames", "ticks", "connected", "screen", "processId", "hiddenRenderer",
                    "frameWidth", "frameHeight", "declaredFrameSize", "masterVolume", "windowVisible", "windowFocused", "windowMouseGrabbed", "relativeMouseMode", "mouseGrabbed"]})
                if state.get("hiddenRenderer") is not True or any(state.get(key) is not False for key in
                    ["windowVisible", "windowFocused", "windowMouseGrabbed", "relativeMouseMode", "mouseGrabbed"]):
                    raise AssertionError("Hidden client visibility/focus/mouse invariant failed: " + json.dumps(states[-1], sort_keys=True))
                if state.get("masterVolume") != 0.0:
                    raise AssertionError("Test client master audio must stay muted")
                if not native_frame(state):
                    raise AssertionError("Client framebuffer must be native 1920x1080 or the size a test declared")
        if time.monotonic() - last_progress >= 20:
            print("Hidden client tests running: " + str(round(time.monotonic() - started)) + "s", flush=True)
            last_progress = time.monotonic()
        time.sleep(1)
    if code != 0:
        raise RuntimeError(client_exit(code, port is not None, log, run, evidence))


def execute(args: argparse.Namespace) -> int:
    if args.record_demo:
        sys.path.insert(0, str(ROOT / 'src/test/demo'))
        from native_capture import NativeCaptureRecorder
    if args.iris_baseline_source is not None and args.minecraft_version != "26.3":
        raise ValueError("The saved Iris baseline targets Minecraft 26.3")
    tests = selected_tests(args.suite, args.tests, args.graphics_backend)
    if args.iris_baseline_source is not None and tests != ["art.arcane.wormholes.clientgametest.ShaderPipelineReuseClientGameTest"]:
        raise ValueError("The saved Iris baseline supports only ShaderPipelineReuse")
    if args.owner_list:
        owner_versions: dict[str, str] = owner_instance.instance_versions(owner_instance.OWNER_INSTANCE)
        if owner_versions.get("net.minecraft") != args.minecraft_version:
            raise ValueError("--owner-list runs the owner's instance, which is Minecraft " + str(owner_versions.get("net.minecraft")))
        if args.renderer != "sodium" or args.iris or args.metal is not None:
            raise ValueError("--owner-list brings the owner's own Sodium and Iris: use --renderer sodium without --iris or --metal")
        if args.switch_shader_pack is not None or args.distant_horizons is not None or args.iris_baseline_source is not None:
            raise ValueError("--owner-list runs the owner's packs and mods as installed; it does not take --switch-shader-pack, --distant-horizons or --iris-baseline-source")
    shader: Path | None = None
    if args.shader_pack is not None:
        shader = owner_shader_pack(args.shader_pack) if args.owner_list else args.shader_pack.resolve()
    distant_horizons: Path | None = args.distant_horizons.resolve() if args.distant_horizons is not None else None
    dh_metadata: dict | None = dh_jar(distant_horizons, args.minecraft_version) if distant_horizons is not None else None
    if (args.suite == "dh" or any(test.endswith(".DistantHorizonsClientGameTest") for test in tests)) and distant_horizons is None:
        raise ValueError("DH acceptance requires --distant-horizons with a local jar for the selected Minecraft version")
    if args.suite == "shader" and shader is None:
        raise ValueError("The shader suite requires --shader-pack with an actual shader pack")
    if shader is not None and (not shader.exists() or args.renderer != "sodium"):
        raise ValueError("--shader-pack requires an existing pack and --renderer sodium")
    switch_pack: Path | None = args.switch_shader_pack.resolve() if args.switch_shader_pack is not None else None
    if switch_pack is not None and (shader is None or not switch_pack.exists() or switch_pack.name == shader.name):
        raise ValueError("--switch-shader-pack requires --shader-pack and a different existing pack")
    if args.iris and (shader is not None or args.renderer != "sodium"):
        raise ValueError("--iris installs Iris without a shader pack and requires --renderer sodium")
    if distant_horizons is not None and shader is not None:
        supported_dh_pack(shader)
    if args.metal is not None and args.renderer != "vanilla":
        raise ValueError("--metal replaces the renderer and requires --renderer vanilla")
    if args.metal is not None and args.graphics_backend:
        raise ValueError("--metal brings its own graphics backend; drop --graphics-backend")
    mods: list[Path] = [mod.resolve() for mod in args.mod + ([args.metal] if args.metal is not None else [])]
    mod_metadata: list[dict] = [fabric_mod(mod) for mod in mods]
    bridge_root = ROOT / "build/client-automator"
    if args.minecraft_version != "26.3":
        bridge_root /= args.minecraft_version
    bridge = bridge_root / "InstanceAutomator.jar"
    if not bridge.is_file():
        raise FileNotFoundError("Build the hidden client bridge with bash src/test/client/build.sh first")
    bridge_problems: list[str] = bridge_mixin_problems(bridge, args.minecraft_version)
    if bridge_problems:
        raise ValueError("The hidden client bridge is incomplete: " + "; ".join(bridge_problems))
    agent: Path = quiet_agent()
    sodium: Path | None = None
    if args.renderer == "sodium" and not args.owner_list:
        sodium = cached_mod("sodium", args.minecraft_version)
    iris: Path | None = None
    if (shader is not None or args.iris) and not args.owner_list:
        iris = cached_mod("iris", args.minecraft_version)
    owner_manifest: dict | None = None
    run_id = str(uuid.uuid4())
    evidence = ROOT / ".qa/native-client" / run_id
    evidence.mkdir(parents=True)
    run = QA_WORKSPACE / ("wormholes-client-" + run_id)
    run.mkdir(parents=True)
    marker = run / ".wormholes-hidden-qa"
    marker.write_text(run_id)
    script = evidence / "launch.init.gradle"
    states: list[dict] = []
    process: ChildGroup | None = None
    recorder: NativeCaptureRecorder | None = None
    success = False
    failure: str | None = None
    try:
        if args.owner_list:
            owner_jars, owner_manifest = owner_instance.prepare(run, run / "owner-mods", owner_option_overrides(), shader,
                                                                 owner_instance.DEV_RUNTIME_EXCLUSIONS)
            duplicates: set[str] = {entry["id"] for entry in owner_manifest["mods"]} & {metadata.get("id") for metadata in mod_metadata}
            if duplicates:
                raise ValueError("--mod duplicates mods of the owner list: " + ", ".join(sorted(duplicates)))
            owner_manifest["deviations"] += ["extra mod " + mod.name + " (--mod)" for mod in mods] + ["config " + config.name + " replaced (--config)" for config in args.config]
            owner_manifest["deviations"] += ["hidden, unfocused, muted window through the quiet agent and bridge; mouse never grabbed",
                                             "offline dev account of the Loom run (no account tokens)", "1920x1080 framebuffer"]
            if args.graphics_backend:
                owner_manifest["deviations"].append("--graphicsBackend " + args.graphics_backend + " program argument")
            (evidence / "owner-list.json").write_text(json.dumps(owner_manifest, indent=2) + "\n")
            mod_metadata = [owner_instance.fabric_metadata(jar) for jar in owner_jars] + mod_metadata
            mods = owner_jars + mods
            print("Mod set: " + owner_instance.LABEL + ", " + str(len(owner_jars)) + " jars from " + owner_manifest["instance"]
                  + "; excluded: " + "; ".join(entry["file"] + " (" + entry["reason"] + ")" for entry in owner_manifest["excluded"]), flush=True)
        else:
            (run / "options.txt").write_text(client_options())
            if shader is not None:
                install_shader_packs(run, shader, switch_pack)
            elif args.iris:
                config = run / "config"
                config.mkdir()
                (config / "iris.properties").write_text("enableShaders=false\n")
        install_configs(run, args.config)
        resources = evidence / "resources"
        resources.mkdir()
        metadata = json.loads((FABRIC / "src/clientGameTest/resources/fabric.mod.json").read_text())
        metadata["entrypoints"] = {"fabric-client-gametest": tests}
        metadata["mixins"] = client_mixins(metadata["mixins"], args.metal is not None, args.graphics_backend)
        (resources / "fabric.mod.json").write_text(json.dumps(metadata, indent=2) + "\n")
        for path in (ROOT / "adapters/modded-common/src/clientGameTest/resources").iterdir():
            if path.is_file():
                shutil.copy2(path, resources / path.name)
        for path in (FABRIC / "src/clientGameTest/resources").iterdir():
            if path.is_file() and path.name != "fabric.mod.json":
                shutil.copy2(path, resources / path.name)
        for overlay in version_overlays(args.minecraft_version):
            for override_resources in [ROOT / "adapters/modded-common/src" / overlay / "clientGameTest/resources",
                                       FABRIC / "src" / overlay / "clientGameTest/resources"]:
                if override_resources.is_dir():
                    shutil.copytree(override_resources, resources, dirs_exist_ok=True)
        token = uuid.uuid4().hex
        if args.record_demo:
            recorder = NativeCaptureRecorder(run / 'automator', token, args.demo_take or None)
        baseline: Path | None = None
        baseline_resources: Path | None = None
        replaced: list[Path] = []
        if args.iris_baseline_source is not None:
            baseline, baseline_resources, replaced = baseline_overlay(args.iris_baseline_source.resolve(), evidence)
        jvm_args = args.jvm_arg + (["-Dwormholes.test.dhShutdown=true"] if distant_horizons is not None else []) + shader_switch_args(switch_pack)
        if args.metal is not None:
            # Metal Shaders runs its water and sky animation on the wall clock; a fixed time gives every run the same waves.
            jvm_args = ["-Dmcopt.shade=true", "-Dmcopt.shade.waterTime=10"] + jvm_args
        jvm_args = client_jvm_args(agent, jvm_args)
        launch_file: Path = evidence / "launch.json"
        script.write_text(init_script(run, resources, bridge, sodium, token, iris, distant_horizons, shader is not None,
                                     jvm_args, baseline, baseline_resources, replaced, mods, args.server, args.username, args.graphics_backend)
                          + snapshot_script(run, launch_file, target_build_directory(FABRIC, args.minecraft_version) / "volmlib"))
        log = evidence / "runtime.log"
        print("Tests: " + ", ".join(test.rsplit(".", 1)[1] for test in tests), flush=True)
        if args.server is not None:
            print("External server: " + args.server + (" as " + args.username if args.username is not None else ""), flush=True)
        print("Evidence: " + str(evidence), flush=True)
        with log.open("w") as output:
            with build_lock(FABRIC, args.minecraft_version):
                started: float = time.monotonic()
                process = ChildGroup(gradle_command(script, args.minecraft_version), FABRIC, output)
                while process.poll() is None:
                    if time.monotonic() - started > args.timeout:
                        raise TimeoutError("Client build exceeded " + str(args.timeout) + " seconds")
                    time.sleep(1)
                process.stop()
            if process.poll() != 0:
                raise RuntimeError(build_failure(log.read_text(errors="replace")) + "; inspect " + str(log))
            if not launch_file.is_file():
                raise RuntimeError("Client build finished without writing " + str(launch_file) + "; inspect " + str(log))
            launch: dict = json.loads(launch_file.read_text())
            environment: dict[str, str] = os.environ | launch["environment"] | (owner_manifest["environment"] if owner_manifest is not None else {})
            process = ChildGroup(launch["commandLine"], launch["workingDir"], output, environment)
            watch_client(process, log, run, evidence, token, args.timeout, states, recorder)
            runtime_output = log.read_text(errors="replace")
            if any(marker in runtime_output for marker in ["View stream protocol reset",
                "after repeated protocol violations", "is unavailable after FRAME failure", "Could not force-load"]):
                raise RuntimeError("Client rendering or protocol failure; inspect " + str(log))
            if "Exception stopping the server" in runtime_output or "Wormholes shutdown failed" in runtime_output:
                raise RuntimeError("Native server shutdown failed; inspect " + str(log))
            if any(test.endswith(".DistantHorizonsClientGameTest") for test in tests) and "WORMHOLES_DH_ACCEPTANCE_PASS" not in runtime_output:
                raise AssertionError("Missing successful DH acceptance result")
            if len(states) < 2 or states[-1]["frames"] <= states[0]["frames"]:
                raise AssertionError("Missing evidence that hidden GPU frames advanced")
            if recorder is not None:
                recorder.verify_complete()
            success = True
    except (RuntimeError, AssertionError, TimeoutError, OSError, KeyboardInterrupt) as error:
        failure = str(error) or type(error).__name__
        print(failure, flush=True)
    finally:
        if process is not None:
            process.stop()
        try:
            for name in ["screenshots", "crash-reports", "logs", "dh-acceptance.json", "dh-shaders", "crossbench", "streamed-bench"] + [path.name for path in run.glob("hs_err_pid*.log")]:
                source = run / name
                if source.exists():
                    if source.is_dir():
                        shutil.copytree(source, evidence / name, dirs_exist_ok=True)
                    else:
                        shutil.copy2(source, evidence / name)
            recordings = run / 'automator/native-demo'
            if recordings.is_dir():
                shutil.copytree(recordings, evidence / 'native-demo', dirs_exist_ok=True)
            (evidence / "hidden-states.json").write_text(json.dumps(states, indent=2) + "\n")
            load_problems: list[str] | None = None
            if owner_manifest is not None and (evidence / "runtime.log").is_file():
                load_problems = owner_instance.load_mismatches(owner_manifest, (evidence / "runtime.log").read_text(errors="replace"))
            (evidence / "result.json").write_text(json.dumps({"passed": success, "tests": tests, "minecraftVersion": args.minecraft_version, "renderer": args.renderer,
                "shaderPack": shader.name if shader is not None else None, "iris": iris is not None, "graphicsBackend": args.graphics_backend,
                "distantHorizons": {"path": str(distant_horizons), "version": dh_metadata["version"]} if dh_metadata is not None else None,
                "modSet": mod_set_label(args.owner_list, args.mod), "ownerListLoadMismatches": load_problems,
                "mods": [{"path": str(mod), "id": metadata.get("id"), "version": metadata.get("version")} for mod, metadata in zip(mods, mod_metadata)],
                "server": args.server, "username": args.username, "failure": failure}, indent=2) + "\n")
        finally:
            script.unlink(missing_ok=True)
            assert run.parent.resolve() == QA_WORKSPACE.resolve() and marker.read_text() == run_id
            shutil.rmtree(run)
    print("PASS" if success else "FAIL", flush=True)
    return 0 if success else 1


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("tests", nargs="*")
    parser.add_argument("--suite", choices=["edge", "compatibility", "shader", "dh", "menus"], default="edge")
    parser.add_argument("--minecraft-version", choices=supported_versions(), default="26.3")
    parser.add_argument("--renderer", choices=["vanilla", "sodium"], default="sodium")
    parser.add_argument("--shader-pack", type=Path)
    parser.add_argument("--switch-shader-pack", type=Path)
    parser.add_argument("--iris", action="store_true")
    parser.add_argument("--distant-horizons", type=Path)
    parser.add_argument("--mod", type=Path, action="append", default=[])
    parser.add_argument("--config", type=Path, action="append", default=[])
    parser.add_argument("--owner-list", action="store_true")
    parser.add_argument("--metal", type=Path)
    parser.add_argument("--graphics-backend", choices=["opengl", "vulkan"], default="")
    parser.add_argument("--iris-baseline-source", type=Path)
    parser.add_argument("--jvm-arg", action="append", default=[])
    parser.add_argument("--timeout", type=int, default=1200)
    parser.add_argument("--record-demo", action="store_true")
    parser.add_argument("--demo-take", action="append", choices=["gravity-pov", "gravity-third-person", "scale-pov", "scale-third-person"], default=[])
    parser.add_argument("--server")
    parser.add_argument("--username")
    args = parser.parse_args()
    if args.server is not None and not re.fullmatch(r"[A-Za-z0-9.-]+:\d{1,5}", args.server):
        parser.error("--server must be host:port")
    if args.server is not None and not args.tests:
        parser.error("--server requires explicit test names")
    if args.username is not None and not re.fullmatch(r"[A-Za-z0-9_]{3,16}", args.username):
        parser.error("--username must be a 3-16 character Minecraft name")
    if args.demo_take:
        if not args.record_demo:
            parser.error("--demo-take requires --record-demo")
        args.jvm_arg.append("-Dwormholes.demo.takes=" + ",".join(dict.fromkeys(args.demo_take)))
    with interruptible():
        return execute(args)


if __name__ == "__main__":
    raise SystemExit(main())
