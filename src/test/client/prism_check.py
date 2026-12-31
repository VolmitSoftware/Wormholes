"""Run hidden portal walks and frame timing checks in disposable Prism profiles."""
import argparse
import fcntl
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import socket
import statistics
import subprocess
import tempfile
import time
import uuid
import zipfile

import gametest
import owner_instance
import prism_runtime

ROOT = gametest.ROOT
MUX = ROOT.parent / "ServerMultiplexor/multiplexor"
PRISM = owner_instance.PRISM
SOURCE = owner_instance.OWNER_INSTANCE
BUILD: Path
MC: str
PACK = "photon-macos-release.zip"
EDIT_SCENES = ("linked", "nearby", "shore")


def wait_for(condition, description, timeout=180):
    deadline = time.monotonic() + timeout
    while not condition():
        if time.monotonic() > deadline:
            raise TimeoutError(description)
        time.sleep(0.5)


def log(game):
    path = game / "logs/latest.log"
    return path.read_text(errors="replace") if path.exists() else ""


def fixture(game, side, name, benchmark, metal=False, door=False, native=False, walk=None):
    metadata = {"schemaVersion": 1, "version": "1.0.0", "id": "prismcheck" + side, "environment": side,
                "entrypoints": {"main" if side == "server" else "client": ["prism." + name]}}
    entry = f"prism/{name}.class"
    with zipfile.ZipFile(game / "mods/PrismCheck.jar", "w") as jar:
        if side == "client":
            metadata["entrypoints"]["preLaunch"] = ["art.arcane.automator.HiddenRenderer"]
            for helper in ("prism/ProbePlatform.class", "art/arcane/automator/ClientGui.class",
                           "art/arcane/automator/HiddenRenderer.class"):
                jar.write(BUILD / "prism-check" / helper, helper)
            def mixins(file, package, names):
                metadata.setdefault("mixins", []).append(file)
                jar.writestr(file, json.dumps({"required": True, "package": package,
                                              "client": names, "injectors": {"defaultRequire": 1}}))
                for mixin in names:
                    path = f"{package.replace('.', '/')}/{mixin}.class"
                    jar.write(BUILD / "prism-check" / path, path)

            if MC in ("26.1.2", "26.2"):
                mixins("window.mixins.json", "art.arcane.automator.mixin", ["WindowMixin"])
                if benchmark:
                    mixins("probe.mixins.json", "prism.probes", ["FrameProbe", "StreamOnly", "TerrainProbe"])
            elif benchmark:
                probes = ["FrameProbe"] + (["StreamProbe"] if metal else ["NativeProbe", "ReuseProbe"] if native else ["CompositeProbe"])
                if benchmark == "paired" and not metal:
                    probes.append("StencilBaseline")
                mixins("probe.mixins.json", "prism.probes", probes)
            elif walk in EDIT_SCENES:
                mixins("probe.mixins.json", "prism.probes", ["FogProbe"])
            elif MC == "26.4.1" and walk in ("frame", "local-frame", "snap", "stress"):
                mixins("probe.mixins.json", "prism.probes", ["BodyProbe", "FrameProbe"])
            elif MC == "26.4.1" and not door:
                effects = ["SoundProbe", "ChestProbe", "DebrisProbe"]
                mixins("probe.mixins.json", "prism.probes", effects + (["ColdArrivalProbe"] if metal else []))
            elif metal and not door:
                mixins("probe.mixins.json", "prism.probes", ["ColdArrivalProbe"])
        if walk:
            jar.writestr(f"prism/{walk}", "")
            if walk == "stress":
                jar.writestr("prism/frame", "")
        elif MC == "26.4.1" and not door and not benchmark:
            jar.writestr("prism/interaction", "")
        if door:
            jar.writestr("prism/door", "")
        if benchmark:
            jar.writestr("prism/benchmark", "")
            if benchmark == "paired":
                jar.writestr("prism/paired", "")
            if benchmark in ("recursive", "mirrors"):
                jar.writestr(f"prism/{benchmark}", "")
            if benchmark == "sky":
                jar.writestr("prism/open-sky", "")
        jar.writestr("fabric.mod.json", json.dumps(metadata))
        jar.write(BUILD / "prism-check" / entry, entry)


def mux(*args):
    subprocess.run([MUX, "--consumer", "fabric", *args], check=True)


def stop_server(name, server):
    session = "mc-fabric-" + name

    def running():
        return subprocess.run(["tmux", "has-session", "-t", session], stderr=subprocess.DEVNULL).returncode == 0

    def empty():
        if not running():
            return True
        offset = len(log(server))
        subprocess.run(["tmux", "send-keys", "-t", session, "list", "Enter"], check=True)
        time.sleep(0.6)
        return "There are 0 of" in log(server)[offset:]

    wait_for(empty, "Server occupied, leaving instance " + name)
    if running():
        subprocess.run(["tmux", "send-keys", "-t", session, "stop", "Enter"], check=True)
        wait_for(lambda: not running(), "Waiting for server saves")
    mux("instance", "delete", name)


def configure_server(server, mod, benchmark, door, walk=None):
    with (server / "server.properties").open("a") as properties:
        properties.write("\nserver-ip=127.0.0.1\nonline-mode=false\nenforce-secure-profile=false\nwhite-list=true\n"
                         "spawn-protection=0\ngamemode=survival\ndifficulty=peaceful\nlevel-type=minecraft:flat\nlevel-seed=264\ngenerate-structures=false\n")
    player = uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:PrismProbe").digest(), version=3)
    (server / "whitelist.json").write_text(json.dumps([{"name": "PrismProbe", "uuid": str(player)}]))
    shutil.copy2(mod, server / "mods/Wormholes.jar")
    if door or MC == "26.4.1" and not benchmark:
        (server / "ops.json").write_text(json.dumps([{"name": "PrismProbe", "uuid": str(player), "level": 4, "bypassesPlayerLimit": False}]))
    fixture(server, "server", "PortalRoom", benchmark, door=door, walk=walk)


def prepare_client(profile, port, backend, mod, benchmark, source, pack, door, metal_jar, walk=None):
    game = profile / "minecraft"
    components = owner_instance.instance_versions(source)
    if MC != "26.4.1":
        components.update({"net.minecraft": MC, "net.fabricmc.intermediary": MC,
                           "org.lwjgl3": "3.4.3" if MC == "26.3" else "3.4.1"})
    entries, metadata = prism_runtime.classpath(components)
    options = gametest.owner_option_overrides() | {
        "fullscreen": "false", "preferredGraphicsBackend": json.dumps("opengl" if backend in ("native", "opengl", "sodium") else "default"),
        "key_key.use": "key.mouse.right", "key_key.forward": "key.keyboard.w",
    }
    if backend == "opengl":
        options.update({"key_iris.keybind.toggleShaders": "key.keyboard.k", "key_iris.keybind.reload": "key.keyboard.r"})
    if benchmark:
        # Minecraft's unlimited setting keeps its 120 FPS default from masking frame-time differences.
        options["maxFps"] = "260"
        if benchmark == "mirrors":
            options.update(renderClouds=json.dumps("fast"), fov="0.5")
        if benchmark == "paired":
            options.update(renderDistance="19", simulationDistance="9", guiScale="3", fov="0.5")
    exclusions = {"controlify": "physical controller prompts block unattended launch"}
    if MC == "26.4.1" and backend != "native":
        _, manifest = owner_instance.prepare(game, game / "mods", options, pack, exclusions, source)
        environment = manifest["environment"]
        if pack:
            # An OpenGL debug context can trigger a blocking SDL dialog on macOS.
            iris = game / "config/iris.properties"
            iris.write_text(owner_instance.set_property(iris.read_text(), "enableDebugOptions", "false"))
    else:
        # Plain native checks and older versions use only matching dependencies.
        (game / "mods").mkdir(parents=True)
        if metal_jar:
            shutil.copy2(metal_jar, game / "mods" / metal_jar.name)
            settings = source / "minecraft/config/mcopt.properties"
            if settings.exists():
                (game / "config").mkdir()
                shutil.copy2(settings, game / "config" / settings.name)
        with zipfile.ZipFile(entries[-1]) as client:
            version = json.loads(client.read("version.json"))["world_version"]
        options = {"version": version} | options
        options.update({"onboardAccessibility": "false", "skipMultiplayerWarning": "true", "renderDistance": "19" if benchmark == "paired" else "12",
                        "tutorialStep": "none", "guiScale": "3", "fov": "0.5"})
        if metal_jar and not benchmark:
            options["renderDistance"] = "19"
        (game / "options.txt").write_text("".join(f"{k}:{v}\n" for k, v in options.items()))
        environment = {}
    if backend == "plain-metal":
        settings = game / "config/mcopt.properties"
        settings.write_text(owner_instance.set_property(settings.read_text(), "mcopt.shade", "false"))
    if pack and pack.parent != (source / "minecraft/shaderpacks").resolve():
        settings = pack.with_name(pack.name + ".txt")
        if settings.is_file():
            shutil.copy2(settings, game / "shaderpacks" / settings.name)
    shutil.copy2(mod, game / "mods/Wormholes.jar")
    fixture(game, "client", "PortalWalk", benchmark, backend in ("metal", "plain-metal"), door, backend in ("native", "sodium"), walk)
    # Prism's running GUI does not inherit the launcher's environment. Invoke its installed
    # runtime directly so the audio driver is disabled before any game or mod code runs.
    environment.update({"ALSOFT_DRIVERS": "null", "SDL_AUDIO_DRIVER": "dummy", "SDL_MAC_BACKGROUND_APP": "1"})
    args = gametest.client_jvm_args(gametest.quiet_agent(), [
        "-Dautomator.hidden=true", "-Dautomator.muted=true", "-Djava.awt.headless=true", "-Dapple.awt.UIElement=true",
        f"-Dwormholes.prism.port={port}", f"-Dwormholes.prism.native={str(backend in ('native', 'sodium')).lower()}", f"-Dwormholes.prism.streamed={str(backend == 'streamed').lower()}",
        f"-Dwormholes.prism.reload={str(backend == 'opengl').lower()}",
        f"-Dwormholes.prism.plainMetal={str(backend == 'plain-metal').lower()}",
        f"-Dwormholes.prism.metal={str(backend in ('metal', 'plain-metal')).lower()}", "--enable-native-access=ALL-UNNAMED"])
    player = uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:PrismProbe").digest(), version=3)
    command = [PRISM / "java/java-runtime-epsilon/bin/java", "-XstartOnFirstThread", *metadata["+jvmArgs"], *args,
               "-cp", os.pathsep.join(map(str, entries)), "net.fabricmc.loader.impl.launch.knot.KnotClient",
               "--username", "PrismProbe", "--version", MC, "--gameDir", game, "--assetsDir", PRISM / "assets",
               "--assetIndex", metadata["assetIndex"]["id"], "--uuid", player.hex, "--accessToken", "0",
               "--versionType", "release", "--width", "1920", "--height", "1080"]
    return command, environment


def pixels(path, area):
    rgb = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-vf", f"scale=480:270,crop={area}",
                                   "-pix_fmt", "rgb24", "-f", "rawvideo", "-"])
    return zip(rgb[::3], rgb[1::3], rgb[2::3])


def check_linked_images(report, backend, walk, evidence):
    # Verify terrain independently of the received block and selection outline.
    def crop(name, area):
        return pixels(report / f"{backend}-{name}.png", area)

    if walk == "shore":
        counts = [sum(g > r + 10 and g > b + 25 for r, g, b in crop(f"still{i}", "64:64:208:80"))
                  for i in range(8)]
        threshold = 350
    else:
        route = "resident=false" if walk == "nearby" else "resident=true"
        if ("PASS linked edits=16 dry=NONE wet=WATER" not in evidence
                or f"{route} wetEye=Block{{minecraft:water}}" not in evidence):
            raise RuntimeError("Missing linked edits, wrong route or incorrect camera medium")

        def wall(name):
            return statistics.median(r for r, _, _ in crop(name, "40:40:157:68"))

        # Use the last dry frame before flooding. The initial frame can still have the arrival mask.
        if wall("still7") <= wall("wet") * 1.25:
            raise RuntimeError("Water behind the opening still darkens the dry exit")
        counts = [sum(g > 1.5 * max(r, b) and g > 70 for r, g, b in crop(f"still{i}", "52:52:214:108"))
                  for i in range(8)]
        threshold = 500
    print("Stationary green pixels", counts)
    if any((count >= threshold) != (i % 2 == 0) for i, count in enumerate(counts)):
        raise RuntimeError(f"Stale terrain after stationary edit: {counts}")


def paired_stages(evidence):
    stages = {"one-off": 0, "one-on": 1, "three-off": 0, "three-on": 3, "pan-off": 0, "pan-on": 3}
    draws = re.findall(r"PRISMCHECK paired=(\S+) views=(\d+) frames=(\d+)", evidence)
    if draws != [(name, str(count), "480") for name, count in stages.items()]:
        raise RuntimeError("Incomplete benchmark or incorrect number of portal draws")
    history = re.findall(r"PRISMCHECK history=(\S+) draws=(\d+)", evidence)
    if history:
        if [name for name, _ in history] != list(stages):
            raise RuntimeError("Incomplete portal history measurements")
        for stage, count in history:
            total = stages[stage] * 480
            if int(count) > total or total and int(count) == total:
                raise RuntimeError(f"Invalid portal history count for {stage} or no fresh render")
    positions = dict(re.findall(r"PRISMCHECK (\S+) ResourceKey\[.*?] (\([^)]+\))", evidence))
    for scene in ("one", "three", "pan"):
        if scene + "-on" not in positions or positions[scene + "-on"] != positions.get(scene + "-off"):
            raise RuntimeError(f"Unmatched camera positions for {scene}")
    return stages


def check_turn_windows(evidence):
    windows = re.findall(r"PRISMCHECK turn=(\d+) views=(\d+) frames=(\d+) mean_ms=([.\d]+) p95_ms=([.\d]+) reused=(\d+) pos=(\([^)]+\))", evidence)
    if len(windows) != 16 or len({w[-1] for w in windows}) != 1:
        raise RuntimeError("Incomplete or unmatched turning windows")
    for index, (window, views, frames, mean, p95, reused, _) in enumerate(windows):
        count = (0, 3, 3, 0)[index % 4]
        if (int(window), int(views), int(frames)) != (index, count, 480) or min(float(mean), float(p95)) <= 0:
            raise RuntimeError(f"Invalid turning window {index}")
        if int(reused) > count * 480 or count and int(reused) == count * 480:
            raise RuntimeError(f"Invalid history count in turning window {index}")


def check_gpu_samples(evidence):
    readings = re.findall(r"PRISMCHECK gpu=(\S+) frames=(\d+) gpu_ms=([.\d]+) passes=([.\d]+)", evidence)
    if [stage for stage, *_ in readings] != list(paired_stages(evidence)):
        raise RuntimeError("Missing Metal GPU readings")
    # The first and last eight frame boundaries are outside the query window.
    for stage, frames, duration, passes in readings:
        if not 400 <= int(frames) <= 471 or float(duration) <= 0 or float(passes) <= 0:
            raise RuntimeError(f"Invalid Metal GPU readings for {stage}")


def check_gallery(path):
    # Each destination has a different pillar. Draw counts alone miss three copies of the same view.
    for name, channel, left in [("lapis", 2, 50), ("redstone", 0, 200), ("emerald", 1, 350)]:
        # Photon can shade the emerald face down to RGB (12, 26, 19).
        # Require strong relative saturation and a noise floor in that case.
        count = sum(color[channel] > max(color[:channel] + color[channel+1:]) + 20
                    or (name == "emerald" and color[1] >= 20 and color[1] > 1.3 * max(color[0], color[2]))
                    for color in pixels(path, f"80:50:{left}:111"))
        if count < 120:
            raise RuntimeError(f"{path.name} missing {name} pillar ({count} pixels)")


def check_aperture_edges(path):
    # At the matched pose only gray stone spans these four vertical edges. Downsampling
    # hides the single-pixel blue lines produced by filtering outside the captured quads.
    rgb = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-vf", "crop=920:32:500:665",
                                   "-pix_fmt", "rgb24", "-f", "rawvideo", "-"])
    blue = sum(b > r + 20 for r, b in zip(rgb[::3], rgb[2::3]))
    if blue >= 16:
        raise RuntimeError(f"{path.name} has {blue} blue fringe pixels on the gray portal floor")


def check_mirrors(report, evidence):
    # Only one opening faces the camera. Count completed draws on fresh frames,
    # since a reprojected root can show the entire chain in one draw.
    samples = re.findall(r"PRISMCHECK mirrors=(\d+) tick=(\d+)", evidence)
    if samples != [("6", "120"), ("6", "180"), ("6", "260")]:
        raise RuntimeError(f"Expected six facing reflections in both directions, got {samples}")
    for name in ("mirror", "mirror-pan", "mirror-reverse"):
        # Keep full resolution. The sky beyond the last opening is a depth marker.
        # At 90 degrees FOV a 3-block mirror at 3 + 6 * 6 blocks is 41.5 pixels tall.
        data = subprocess.check_output(["ffmpeg", "-v", "error", "-i", report / f"{name}.png",
                                        "-vf", "crop=960:700:384:190", "-pix_fmt", "rgb24", "-f", "rawvideo", "-"])
        sky = set()
        fringe = 0
        for i, (r, g, b) in enumerate(zip(data[::3], data[1::3], data[2::3])):
            if g < 118 or b < 120:
                continue
            x, y = i % 960 + 384, i // 960 + 190
            if abs(x - 960) > 14 and 696 <= x < 1136 and abs(y - 540) < 66 and b >= 150 and g > 135 and b > r - 18:
                sky.add(y)
            # Only dark obsidian should surround the opening. Exclude the player and warm lamps.
            if b >= r and (abs(y - 540) > 220 or x < 724 or x > 1164):
                fringe += 1
        print(f"{name} sky rows={len(sky)} fringe pixels={fringe}")
        if not 30 <= len(sky) <= 46 or fringe > 3:
            raise RuntimeError(f"{name} has incorrect mirror depth or bright edges")


def check_walk_images(report, backend):
    def crop(name, area):
        return pixels(report / f"{backend}-{name}.png", area)

    if backend == "sodium":
        # A stale draw can leave entities and particles visible over a missing room.
        for name in ("before", "cracks94", "cracks104", "after"):
            floor = sum(min(g, b) > max(90, r + 25) for r, g, b in crop(name, "50:30:150:172"))
            if floor < 500:
                raise RuntimeError(f"Missing diamond floor in {name} ({floor} pixels)")

    if MC == "26.4.1":
        # Sample only the face of the stone, excluding the outline. Compare two stages
        # relative to the lit stone in each frame to tolerate different shader exposure.
        def cracks(name):
            red = sorted(r for r, _, _ in crop(name, "34:34:223:118"))
            lit = red[len(red) * 9 // 10]
            return sum(value < 0.63 * lit for value in red)

        early, late = cracks("cracks94"), cracks("cracks104")
        if late < early + 45:
            raise RuntimeError(f"Remote cracks did not spread ({early} to {late} dark pixels)")

    # The dust appears left of the note block. Keep the HUD and the reflective floor outside the sample.
    if backend == "opengl":
        # Shader exposure varies. Look for strong red and blue relative to green, excluding warm firelight.
        pink = sum(min(r, b) > g + 55 and min(r, b) > max(r, b) * 0.45
                   for r, g, b in crop("before", "60:80:165:85"))
        if pink < 30:
            raise RuntimeError(f"Missing remote dust in portal ({pink} pink pixels)")
    if backend == "metal":
        # Compare the same dry stone floor either side of the brick pillar's diagonal shadow.
        # The eye moves forwards on crossing, so the reference patches move down and right.
        for name, lit, shadow in [("water", "12:5:246:165", "9:5:288:165"),
                                  ("settled2", "12:5:246:195", "10:5:304:195")]:
            sun = statistics.mean(g for _, g, _ in crop(name, lit))
            shade = statistics.mean(g for _, g, _ in crop(name, shadow))
            print(f"Metal floor {name} sun={sun:.1f} shade={shade:.1f}")
            if sun < 30 or shade > 0.8 * sun:
                raise RuntimeError(f"Missing pillar shadow in {name}")
        # Above the trees and inside the aperture, the same rays should hit the same clouds.
        # Use horizontal variation so a clear gradient cannot pass for a cloud bank.
        def contrast(name):
            red = [r for r, _, _ in crop(name, "300:50:90:20")]
            return sum(max(row) - min(row) for row in (red[i:i+300] for i in range(0, len(red), 300))) / 50

        through, crossed = contrast("sky"), contrast("settled4")
        print(f"Metal sky horizontal contrast through={through:.1f} crossed={crossed:.1f}")
        if crossed > 40 and through < crossed * 0.4:
            raise RuntimeError("Missing Metal clouds in the portal")
        if crossed > 40:
            def cloud_pixels(name):
                return [red for red, _, _ in crop(name, "240:65:120:20")]
            reference = cloud_pixels("settled4")
            for name in ("sky", "strafe", "return"):
                red = cloud_pixels(name)
                similarity = statistics.correlation(reference, red) if max(red) != min(red) else 0
                print(f"Metal cloud correlation {name} vs crossed={similarity:.3f}")
                if similarity < 0.55:
                    raise RuntimeError(f"Metal cloud pattern shifted in {name}")
    terrain = ["settled", "settled3", "settled5"]
    if backend == "metal" and MC == "26.3":
        terrain.extend(["arrival", "arrival3", "arrival5"])
    for name in terrain:
        gold = sum(r > 90 and r > g and g > b + 25 for r, g, b in crop(name, "220:64:130:36"))
        if gold < 2000:
            raise RuntimeError(f"Missing Nether wall in {name} ({gold} gold pixels)")


def check_shader_reload(log, pack):
    stages = log.split("PRISMCHECK shader key ")[1:]
    if [s[:1] for s in stages] != list("kkrkk"):
        raise RuntimeError("Missing shader key sequence")
    for stage, tick in zip(stages, (45, 80, 110, 140, 178)):
        disabled = tick in (45, 140)
        action = "Shaders are disabled" if disabled else f"Using shaderpack: {pack.name}"
        mode = "on" if disabled else "deferred"
        before, marker, after = stage.partition(f"PRISMCHECK shader{tick} ")
        if action not in before or not marker or f"stencil={mode} views=1 " not in after.partition("\n")[0]:
            raise RuntimeError(f"Shader change or portal view failed at tick {tick}")


def check_interaction_effects(evidence, backend):
    # The destination is 1024 blocks east. The listener stays on the source side throughout.
    interaction = evidence.partition("PRISMCHECK before ")[2].partition("PRISMCHECK after ")[0]
    point = " at 101.5 81.5 102.5"
    sounds = re.findall(r"PRISMCHECK sound minecraft:block\.(.+)", interaction)
    if sounds.count("stone.hit" + point) < 2:
        raise RuntimeError("Missing repeated stone hits at the mapped location")
    for event in ("stone.break" + point, "chest.open" + point, "chest.close" + point, "wood.place at 101.5 81.5 101.5"):
        if sounds.count(event) != 1:
            raise RuntimeError(f"Expected one {event}, got {sounds.count(event)}")

    owner = "streamed" if backend == "metal" else "resident"
    mining, _, chest = interaction.partition("minecraft:block.chest.open")
    if f"PRISMCHECK debris {owner} 61" not in mining or "PRISMCHECK debris home " in mining:
        raise RuntimeError(f"Missing break debris in the {owner} particle engine or particles leaked into the source")
    opened, _, closed = chest.partition("minecraft:block.chest.close")
    opening = re.findall(r"PRISMCHECK lid ([0-4])", opened)
    closing = re.findall(r"PRISMCHECK lid ([0-4])", closed)
    if not opening or opening[-1] != "4" or opening != sorted(opening) or not closing or closing[-1] != "0":
        raise RuntimeError(f"Chest lid failed to stay open through item transfers or close cleanly ({opening}, {closing})")


def run_client(profile, launch, backend, report, benchmark, pack, door, walk=None):
    game = profile / "minecraft"
    command, environment = launch
    if environment.get("ALSOFT_DRIVERS") != "null" or "-Dautomator.hidden=true" not in command:
        raise RuntimeError("Refusing to launch without hidden rendering and the silent audio driver")
    output = report / f"{backend}-launch.log"
    with output.open("w") as stream:
        result = subprocess.run(command, cwd=game, stdout=stream, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                env=os.environ | environment, timeout=180, start_new_session=True)
    if result.returncode:
        for crash in game.glob("hs_err_pid*.log"):
            # Keep the failing stack without persisting launch arguments or the process environment.
            frames = crash.read_text(errors="replace").partition("Native frames:")[2].partition("Java frames:")[0]
            (report / f"{backend}-native-stack.txt").write_text(frames[:12000])
    client_log = log(game)
    if result.returncode or "OpenAL initialized on device No Output" not in client_log or "Failed to load options" in client_log:
        raise RuntimeError(f"Hidden client failed or silent audio was unconfirmed. See {output}")
    print("OpenAL initialized on device No Output")
    lines = [line for line in client_log.splitlines() if any(key in line for key in
             ("PRISMCHECK", "is unavailable after", "Metal TAA", "shade: TAA ", "Failed to create shader rendering pipeline", "invalid compute dispatch", "Deferring Sodium portal buffer compaction", "Metal terrain store now draws", "Unable to tick resident", "Unable to apply routed", "Unable to render the", "MSL for wormholes:", "Metal Shaders could not build", "Metal cloud module", "Streamed portal views shade", "Using graphics backend", "Portal views:", "Using shaderpack:"))]
    evidence = "\n".join(lines)
    print(evidence)
    (report / f"{backend}.txt").write_text(evidence + "\n")
    if backend == "sodium":
        renderer = "backends=opengl/sodium/"
        if "Using shaderpack:" in client_log or "stencil=deferred" in evidence:
            raise RuntimeError("Expected Sodium with shaders disabled")
    elif backend == "native" and walk in ("frame", "local-frame", "snap", "stress"):
        renderer = "backends=opengl/vanilla/"
        if not re.search(r"stencil=on views=[1-9]\d*", evidence):
            raise RuntimeError("Expected native portal rendering during the walk")
    elif benchmark == "paired" and backend in ("native", "plain-metal"):
        renderer = "backends=opengl/vanilla/" if backend == "native" else "Using graphics backend Metal"
    elif pack:
        renderer = f"Using shaderpack: {pack.name}"
    else:
        renderer = {"metal": "Using graphics backend Metal", "streamed": "views=3 pan frames=720",
                    "native": "views=3 pan frames=720" if benchmark else "stencil=on views=1"}[backend]
    if not benchmark:
        for shot in (game / "screenshots").glob("*.png"):
            shutil.copy2(shot, report / f"{backend}-{shot.name}")
    if "PRISMCHECK PASS" not in evidence or renderer not in evidence or any(error in evidence for error in (
            "is unavailable after", "Failed to create shader rendering pipeline", "Unable to render the", "Unable to tick resident", "Unable to apply routed")):
        raise RuntimeError("Prism portal check failed")
    if backend == "metal" and ("shaded=true" not in evidence or "MSL for wormholes:" in evidence
                               or "Metal Shaders could not build" in evidence or "Metal cloud module" in evidence):
        raise RuntimeError("Metal portal shader failed")
    if walk in EDIT_SCENES:
        check_linked_images(report, backend, walk, evidence)
        return
    if walk:
        if MC == "26.4.1":
            if not re.search(r"PRISMCHECK frames=[1-9]\d* bodies=\d+ close=0\b", evidence):
                raise RuntimeError("Missing frame evidence or a first-person avatar overlapped the camera")
            if "PRISMCHECK mirrors loaded=true" not in evidence:
                raise RuntimeError("No off-screen reflection before the crossing")
        if walk == "stress":
            if "PASS 12 crossings" not in evidence or evidence.count("PRISMCHECK switch ") != 12:
                raise RuntimeError("Expected six consecutive round trips")
        elif "PASS reverse walk" not in evidence:
            raise RuntimeError("Expected one forward crossing, one reverse and one deliberate re-entry")
        return
    if door:
        if "PASS matched open door" not in evidence or not (report / f"{backend}-door.png").exists():
            raise RuntimeError("Missing open pocket exit")
        return
    if benchmark == "paired":
        if "-Dwormholes.prism.repeatTurns=true" in command:
            check_turn_windows(evidence)
        if "-Dmcopt.metal.gpuTimes=true" in command:
            check_gpu_samples(evidence)
        for stage in paired_stages(evidence):
            shot = report / f"{stage}.png"
            shutil.copy2(game / "screenshots" / shot.name, shot)
            if stage in ("three-on", "pan-on"):
                check_gallery(shot)
                if backend in ("native", "sodium"):
                    check_aperture_edges(shot)
        return
    if benchmark == "mirrors":
        for name in ("mirror", "mirror-pan", "mirror-reverse"):
            shutil.copy2(game / "screenshots" / f"{name}.png", report)
        check_mirrors(report, evidence)
        return
    if benchmark == "recursive":
        for name in ("views0", "views3", "views3pan"):
            shutil.copy2(game / "screenshots" / f"{name}.png", report)
        return
    if benchmark:
        for count in ([0, 1, 3, "3pan"] if backend in ("metal", "streamed", "native", "sodium") else [0, 1, 3, "3scaled"]):
            shot = report / f"views{count}.png"
            shutil.copy2(game / "screenshots" / shot.name, shot)
            if str(count).startswith("3"):
                check_gallery(shot)
        return
    if backend == "opengl" and not any("PRISMCHECK before " in line and "stencil=deferred views=1" in line for line in lines):
        raise RuntimeError("Expected a native shader view on OpenGL")
    if backend == "metal":
        after_reset = evidence.partition("PRISMCHECK forced cold arrival")[2]
        restored = re.search(r"Metal terrain store now draws (\d+) restored sections", after_reset)
        # A reset invalidates the resident cache. 26.3 can rebuild just the eye and floor immediately.
        if not restored or int(restored[1]) > (2 if MC == "26.3" else 0):
            raise RuntimeError("Missed the forced terrain reload")
    for name in ["before", "after", "walk10", "arrival", "settled", "water", "sky", "settled2", "settled3", "settled4", "settled5"]:
        if not (report / f"{backend}-{name}.png").exists():
            raise RuntimeError(f"Missing {name} screenshot")
    if MC == "26.4.1":
        if backend == "opengl":
            check_shader_reload(client_log, pack)
        check_interaction_effects(evidence, backend)
    check_walk_images(report, backend)


def main():
    global MC, BUILD
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--sodium", action="store_true", help="Run the modded OpenGL profile with shaders disabled")
    mode.add_argument("--native", action="store_true", help="Use the native renderer without extra client mods")
    mode.add_argument("--metal", action="store_true", help="Check the mcopt Metal renderer")
    scene = parser.add_mutually_exclusive_group()
    scene.add_argument("--shore", dest="walk", action="store_const", const="shore", help="Check stationary sugar cane through a rotated link")
    scene.add_argument("--nearby", dest="walk", action="store_const", const="nearby", help="Check edits through a link in the same chunk")
    scene.add_argument("--linked", dest="walk", action="store_const", const="linked", help="Check linked block edits and exit fog")
    scene.add_argument("--stress", dest="walk", action="store_const", const="stress", help="Six rapid Nether round trips with changing FOV and off-screen mirrors")
    scene.add_argument("--snap", dest="walk", action="store_const", const="snap", help="Test Snap and backing out")
    scene.add_argument("--local-frame", dest="walk", action="store_const", const="local-frame", help="Check first-person travel through two linked portals in one dimension")
    scene.add_argument("--frame", dest="walk", action="store_const", const="frame", help="Check camera continuity through a Nether portal")
    scene.add_argument("--door", action="store_true", help="Inspect the projected pocket door before travel")
    scene.add_argument("--paired", dest="benchmark", action="store_const", const="paired", help="Measure drawing off and on at matching camera poses")
    parser.add_argument("--gpu-times", action="store_true", help="Sample mcopt command-buffer timings in the paired Metal benchmark")
    parser.add_argument("--portal-scale", type=float, help="Iris resolution multiplier for the three-portal pairs, from 0.5 to 1")
    parser.add_argument("--repeat-turns", action="store_true", help="Add eight counterbalanced pairs of three-portal sweeps")
    parser.add_argument("--plain-metal", action="store_true", help="Disable mcopt shading in the paired Metal benchmark")
    scene.add_argument("--mirrors", dest="benchmark", action="store_const", const="mirrors", help="Look between two facing mirrors with clouds enabled")
    scene.add_argument("--recursive", dest="benchmark", action="store_const", const="recursive", help="Time a link looking back through itself")
    scene.add_argument("--benchmark", action="store_const", const="benchmark", help="Time zero, one and three visible portals")
    scene.add_argument("--benchmark-sky", dest="benchmark", action="store_const", const="sky", help="Time the same gallery with the sky visible behind each pillar")
    parser.add_argument("--minecraft-version", choices=["26.1.2", "26.2", "26.3", "26.4.1"], default="26.4.1")
    parser.add_argument("--prebuilt", type=Path, help="Fabric build directory containing compilePrismCheck and shadowJar outputs")
    parser.add_argument("--metal-jar", type=Path, help="Metal Shaders distribution for 26.3")
    parser.add_argument("--jar", type=Path, help="Check a previously built distribution with the current fixture")
    mode.add_argument("--opengl", action="store_true", help="Only check OpenGL")
    parser.add_argument("--source", type=Path, help="Prism instance folder to copy for this renderer")
    parser.add_argument("--shader-pack", type=Path, help="Iris zip or directory, by path or name in the source profile")
    args = parser.parse_args()
    MC = args.minecraft_version
    BUILD = args.prebuilt or gametest.target_build_directory(ROOT / "adapters/fabric", MC)
    early = MC in ("26.1.2", "26.2")
    if args.repeat_turns and (args.benchmark != "paired" or args.gpu_times):
        parser.error("--repeat-turns requires --paired without --gpu-times")
    if args.benchmark == "paired" and MC != "26.4.1":
        parser.error("--paired requires 26.4.1")
    if args.portal_scale is not None and not (args.opengl and args.benchmark == "paired" and 0.5 <= args.portal_scale <= 1):
        parser.error("--portal-scale requires --opengl --paired and a scale from 0.5 to 1")
    if (args.plain_metal or args.gpu_times) and not (args.metal and args.benchmark == "paired"):
        parser.error("--plain-metal and --gpu-times require --metal --paired")
    if args.benchmark == "mirrors" and (MC != "26.4.1" or not (args.sodium or args.metal)):
        parser.error("--mirrors requires 26.4.1 with --metal or --sodium")
    if args.benchmark == "recursive" and not args.sodium:
        parser.error("--recursive requires --sodium")
    if args.sodium and (MC != "26.4.1" or args.shader_pack):
        parser.error("--sodium requires 26.4.1 without a shader pack")
    if early and (args.metal or args.shader_pack):
        parser.error("26.1.2 and 26.2 use their built-in OpenGL renderer")
    if MC == "26.3" and not (args.metal and args.metal_jar and args.metal_jar.is_file()):
        parser.error("26.3 requires --metal and a matching --metal-jar")
    if args.metal_jar and MC != "26.3":
        parser.error("--metal-jar is only used with 26.3")
    if args.walk in EDIT_SCENES and (MC != "26.4.1" or not (args.sodium or args.native)):
        parser.error("--linked, --nearby and --shore require --sodium or --native on 26.4.1")
    if args.native and (args.shader_pack or args.benchmark and MC != "26.4.1"):
        parser.error("--native requires no shader pack and benchmarks require 26.4.1")
    if args.metal and args.shader_pack:
        parser.error("--shader-pack requires Iris")
    source = args.source or SOURCE
    if not args.source:
        pattern = "metal-*.jar" if args.metal else "iris-fabric-*.jar"
        source = next((p for p in sorted(SOURCE.parent.glob("Fabulously Optimized*"))
                       if any((p / "minecraft/mods").glob(pattern))), SOURCE)
    print("Copying", source)
    pack = None
    if not args.metal and not early and not args.native and not args.sodium:
        pack = args.shader_pack or Path(PACK)
        if len(pack.parts) == 1:
            pack = source / "minecraft/shaderpacks" / pack
        pack = pack.resolve(strict=True)
        if not (pack.is_dir() and (pack / "shaders").is_dir() or pack.is_file() and zipfile.is_zipfile(pack)):
            parser.error(f"Invalid shader pack {pack}")
        print("Iris pack", pack.name)
    door = args.door
    benchmark = args.benchmark
    if owner_instance.instance_versions(source)["net.minecraft"] != "26.4.1":
        raise ValueError("Expected a 26.4.1 Prism profile as the template")
    gametest.quiet_agent()
    if not args.prebuilt:
        with gametest.build_lock(ROOT / "adapters/fabric", MC):
            subprocess.run([ROOT / "gradlew", "-p", "adapters/fabric", "--offline", "-PminecraftVersion=" + MC,
                            "-I", Path(__file__).with_name("prism") / "compile.gradle", ":optics:jar", ":core:jar",
                            "shadowJar", "compilePrismCheck"], cwd=ROOT, check=True)
    version = json.loads((BUILD / "resources/main/fabric.mod.json").read_text())["version"]
    mod = args.jar or BUILD / "libs" / f"Wormholes v{version} [Fabric] {MC}+0.20.1.jar"
    if args.sodium:
        backends = ("sodium",)
    elif args.native:
        backends = ("native",)
    elif early:
        backends = ("streamed" if benchmark else "native",)
    elif args.metal:
        backends = ("plain-metal",) if args.plain_metal else ("metal",)
    else:
        backends = ("opengl",) if door or benchmark or args.opengl else ("default", "opengl")
    renderer = "iris-" + pack.stem if pack else backends[0]
    scenario = args.walk or benchmark or ("door" if door else "walk")
    run_id = uuid.uuid4().hex[:6]
    report = ROOT / "build/reports/prism-check" / (time.strftime("%Y%m%d-%H%M%S") + f"-{MC}-{renderer}-{scenario}-{run_id}")
    report.mkdir(parents=True)
    print("Report", report)
    print("Distribution SHA-256", hashlib.sha256(mod.read_bytes()).hexdigest())
    name = f"wormholes-prism{run_id}-fabric-{MC.replace('.', '-')}"
    server = ROOT.parent / "consumers/fabric-mod-consumers/instances" / name
    with socket.socket() as reserve:
        reserve.bind(("127.0.0.1", 0))
        port = reserve.getsockname()[1]
    print(f"Testing on 127.0.0.1:{port} with {name}")
    # Concurrent installs can prune each other's launcher before Multiplexor has linked it.
    # Lock only the shared installer transaction, leaving the runtimes independent.
    with (ROOT / "build/prism-installer.lock").open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        mux("server", "create", name, "--type", "fabric", "--mc", MC, "--loader", "0.20.1", "--isolated", "--auto-build")
    try:
        mux("instance", "port", name, str(port))
        configure_server(server, mod, benchmark, door, args.walk)
        mux("runtime", "start", name, "--no-console")
        def started():
            output = log(server)
            if "Failed to start the minecraft server" in output:
                raise RuntimeError("Fabric startup failed")
            return "Wormholes runtime started" in output

        wait_for(started, "Fabric server startup")
        for backend in backends:
            start = len(log(server))
            with tempfile.TemporaryDirectory(prefix="WH-Check-") as temp:
                profile = Path(temp)
                launch = prepare_client(profile, port, backend, mod, benchmark, source, pack, door, args.metal_jar, args.walk)
                if args.repeat_turns:
                    launch[0].insert(1, "-Dwormholes.prism.repeatTurns=true")
                if args.gpu_times:
                    # mcopt can skip presentations between refreshes or queue them asynchronously.
                    # Use direct presentation only for the separate GPU timing run.
                    launch[0][1:1] = ["-Dmcopt.metal.gpuTimes=true", "-Dmcopt.metal.pace=false",
                                      "-Dmcopt.metal.presentQueue=false"]
                if args.portal_scale is not None:
                    launch[0].insert(1, f"-Dwormholes.prism.portalScale={args.portal_scale}")
                run_client(profile, launch, backend, report, benchmark, pack, door, args.walk)
            if args.walk in EDIT_SCENES:
                edits = re.findall(r"PRISM_LINKED edit=(\d+) placed=(true|false)", log(server)[start:])
                if edits != [(str(i), "true" if i % 2 else "false") for i in range(1, 9 if args.walk == "shore" else 17)]:
                    raise RuntimeError(f"Unexpected linked edits on the server: {edits}")
            if benchmark or door or args.walk:
                continue
            if MC == "26.4.1":
                markers = ("PRISM_SKIN", "PRISM_CONTEXT", "PRISM_DENIED", "PRISM_REMOTE_MINE", "PRISM_MENU", "PRISM_OFFHAND", "PRISM_ENTITY", "PRISM_PICK",
                           "PRISM_FILL", "PRISM_EMPTY", "PRISM_CRAFTING")
                events = log(server)[start:]
                if any(f"PRISM_OPEN tick={tick} count=1" not in events for tick in range(10, 51, 10)):
                    raise RuntimeError("Remote chest lost its opener during item transfers")
                mining = [line for line in events.splitlines() if any(tag in line for tag in markers)]
                (report / f"{backend}-mining.txt").write_text("\n".join(mining) + "\n")
                if len(mining) != len(markers) or not all(tag in line for tag, line in zip(markers, mining)):
                    raise RuntimeError("Missing survival mining evidence")
            uses = [line for line in log(server)[start:].splitlines() if "PRISM_REMOTE_USE" in line]
            (report / f"{backend}-server.txt").write_text("\n".join(uses) + "\n")
            if len(uses) != 1:
                raise RuntimeError("Server did not observe use from the Overworld")
        print("Prism check passed. See", report)
    finally:
        (report / "server-events.txt").write_text("\n".join(line for line in log(server).splitlines()
            if "PRISM_" in line or "ERROR" in line or "Exception" in line)[-8000:])
        stop_server(name, server)


if __name__ == "__main__":
    main()
