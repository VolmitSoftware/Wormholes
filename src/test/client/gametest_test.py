import argparse
import fcntl
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock
import uuid
import zipfile

import gametest
import owner_instance
import platformtest


class ClientMixinsTest(unittest.TestCase):
    MIXINS: list[str] = ["wormholes_clientgametest.mixins.json", gametest.VANILLA_PREPARATION_MIXINS]

    def test_vulkan_launch_drops_the_vanilla_preparation_probe(self) -> None:
        self.assertEqual(["wormholes_clientgametest.mixins.json"], gametest.client_mixins(self.MIXINS, False, "vulkan"))

    def test_metal_launch_drops_the_vanilla_preparation_probe(self) -> None:
        self.assertEqual(["wormholes_clientgametest.mixins.json"], gametest.client_mixins(self.MIXINS, True, ""))

    def test_opengl_and_default_launches_keep_the_vanilla_preparation_probe(self) -> None:
        self.assertEqual(self.MIXINS, gametest.client_mixins(self.MIXINS, False, "opengl"))
        self.assertEqual(self.MIXINS, gametest.client_mixins(self.MIXINS, False, ""))


class NativeFrameTest(unittest.TestCase):
    def test_native_frame_accepts_only_native_size_without_a_declared_resize(self) -> None:
        self.assertTrue(gametest.native_frame({"frameWidth": 1920, "frameHeight": 1080}))
        self.assertTrue(gametest.native_frame({"frameWidth": 1920, "frameHeight": 1080, "declaredFrameSize": None}))
        self.assertFalse(gametest.native_frame({"frameWidth": 1440, "frameHeight": 810}))
        self.assertFalse(gametest.native_frame({"frameWidth": None, "frameHeight": None}))

    def test_native_frame_accepts_the_declared_test_size_and_native_size_during_a_resize(self) -> None:
        self.assertTrue(gametest.native_frame({"frameWidth": 1440, "frameHeight": 810, "declaredFrameSize": "1440x810"}))
        self.assertTrue(gametest.native_frame({"frameWidth": 1920, "frameHeight": 1080, "declaredFrameSize": "1440x810"}))
        self.assertFalse(gametest.native_frame({"frameWidth": 1280, "frameHeight": 720, "declaredFrameSize": "1440x810"}))
        self.assertFalse(gametest.native_frame({"frameWidth": 1440, "frameHeight": 810, "declaredFrameSize": "1440"}))


class ClientOptionsTest(unittest.TestCase):
    def test_client_options_mute_every_sound_category_and_disable_vsync(self) -> None:
        lines: list[str] = gametest.client_options().splitlines()
        for category in ["master", "music", "record", "weather", "block", "hostile", "neutral", "player", "ambient", "voice", "ui"]:
            self.assertIn("soundCategory_" + category + ":0.0", lines)
        self.assertIn("enableVsync:false", lines)
        self.assertEqual(len(lines), len(set(lines)))


class QuietAgentTest(unittest.TestCase):
    def test_quiet_agent_refuses_a_missing_jar(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(FileNotFoundError):
                gametest.quiet_agent(Path(directory))
            agent: Path = Path(directory) / "build/client-automator/quiet-agent.jar"
            agent.parent.mkdir(parents=True)
            agent.write_bytes(b"jar")
            self.assertEqual(gametest.quiet_agent(Path(directory)), agent)

    def test_client_jvm_args_attach_the_agent_without_resource_flags(self) -> None:
        agent: Path = Path("/tmp/quiet-agent.jar")
        self.assertEqual(gametest.client_jvm_args(agent, ["-Dexample=true"]),
                         ["-javaagent:/tmp/quiet-agent.jar", "-Dexample=true"])
        self.assertEqual(gametest.client_jvm_args(agent, ["-Xmx6g"]),
                         ["-javaagent:/tmp/quiet-agent.jar", "-Xmx6g"])

    def test_fabric_init_script_passes_the_agent_to_the_client_jvm(self) -> None:
        script: str = gametest.init_script(Path("/tmp/run"), Path("/tmp/resources"), Path("/tmp/bridge.jar"), None, "token", None, None, False,
                                           gametest.client_jvm_args(Path("/tmp/quiet-agent.jar"), []), None, None, [], [], None, None)
        self.assertIn("vmArg('-javaagent:/tmp/quiet-agent.jar')", script)
        self.assertNotIn("-Xmx", script)
        self.assertNotIn("ActiveProcessorCount", script)

    def test_platform_init_script_passes_the_agent_to_the_client_jvm(self) -> None:
        for platform, method in [("neoforge", "jvmArgument"), ("forge", "jvmArgs")]:
            script: str = platformtest.init_script(platform, Path("/tmp/run"), Path("/tmp/resources"), Path("/tmp/bridge"), Path("/tmp/properties.json"),
                                                   gametest.client_jvm_args(Path("/tmp/quiet-agent.jar"), []))
            self.assertIn("run." + method + "('-javaagent:/tmp/quiet-agent.jar')", script)


class ConfigInstallTest(unittest.TestCase):
    def test_configs_are_copied_into_the_run_config_directory(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            source: Path = Path(directory) / "bettergrass.json"
            source.write_text("{}")
            run: Path = Path(directory) / "run"
            run.mkdir()
            gametest.install_configs(run, [source])
            self.assertEqual((run / "config/bettergrass.json").read_text(), "{}")

    def test_a_missing_config_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                gametest.install_configs(Path(directory), [Path(directory) / "missing.json"])


class ShaderPackInstallTest(unittest.TestCase):
    def test_the_primary_pack_is_enabled_and_the_switch_pack_is_installed_beside_it(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            primary: Path = Path(directory) / "AuramBliss"
            (primary / "shaders").mkdir(parents=True)
            (primary / "shaders/composite.fsh").write_text("void main() {}")
            switch: Path = Path(directory) / "photon.zip"
            switch.write_bytes(b"zip")
            run: Path = Path(directory) / "run"
            run.mkdir()
            gametest.install_shader_packs(run, primary, switch)
            self.assertEqual((run / "shaderpacks/AuramBliss/shaders/composite.fsh").read_text(), "void main() {}")
            self.assertEqual((run / "shaderpacks/photon.zip").read_bytes(), b"zip")
            self.assertEqual((run / "config/iris.properties").read_text(), "enableShaders=true\nshaderPack=AuramBliss\n")

    def test_a_switch_pack_names_the_runtime_switch_target(self) -> None:
        self.assertEqual(gametest.shader_switch_args(Path("/tmp/photon.zip")), ["-Dwormholes.test.switchShaderPack=photon.zip"])
        self.assertEqual(gametest.shader_switch_args(None), [])


def fake_mod(path: Path, mod_id: str, version: str) -> None:
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("fabric.mod.json", json.dumps({"schemaVersion": 1, "id": mod_id, "version": version}))


class OwnerInstanceTest(unittest.TestCase):
    def instance(self, root: Path) -> Path:
        instance: Path = root / "instance"
        game: Path = instance / "minecraft"
        (game / "mods").mkdir(parents=True)
        (instance / "mmc-pack.json").write_text(json.dumps({"components": [{"uid": "net.minecraft", "version": "26.4.1"},
                                                                         {"uid": "net.fabricmc.fabric-loader", "version": "0.20.1"}]}))
        fake_mod(game / "mods/sodium-fabric.jar", "sodium", "0.9.4")
        fake_mod(game / "mods/dynamic-fps.jar", "dynamic_fps", "3.11.11")
        fake_mod(game / "mods/Adapt.jar", "adapt", "3.0.0")
        fake_mod(game / "mods/react.jar", "react", "2.3.0")
        fake_mod(game / "mods/CrashAssistant.jar", "crash_assistant", "1.11.15")
        fake_mod(game / "mods/Wormholes v3.1.5.jar", "wormholes", "3.1.5")
        fake_mod(game / "mods/old.jar.disabled", "old", "1.0")
        (game / "config/adapt").mkdir(parents=True)
        (game / "config/react").mkdir()
        (game / "config/wormholes").mkdir()
        (game / "config/dynamic_fps.json").write_text(json.dumps({"states": {"unfocused": {"frame_rate_target": 30}}}))
        (game / "config/adapt/adapt.toml").write_text("language = \"en_US\"\nmetrics = true\nautoUpdateCheck = true\n[redis]\nmetrics = true\n")
        (game / "config/react/web.toml").write_text("listenerEnabled = true\nport = 9696\n")
        (game / "config/wormholes/wormholes.toml").write_text("metrics = true\n")
        (game / "config/iris.properties").write_text("enableShaders=true\nshaderPack=photon.zip\n")
        (game / "shaderpacks").mkdir()
        (game / "shaderpacks/photon.zip").write_bytes(b"pack")
        (game / "shaderpacks/photon.zip.txt").write_text("SHADOWS=true\n")
        (game / "resourcepacks").mkdir()
        (game / "options.txt").write_text("enableVsync:true\nsoundCategory_master:1.0\npauseOnLostFocus:true\nrenderDistance:19\n")
        return instance

    def prepare(self, root: Path, shader: Path | None = None) -> tuple[Path, list[Path], dict]:
        instance: Path = self.instance(root)
        game: Path = root / "run"
        game.mkdir()
        overrides: dict[str, str] = {"enableVsync": "false", "pauseOnLostFocus": "false", "soundCategory_master": "0.0", "soundCategory_music": "0.0"}
        jars, manifest = owner_instance.prepare(game, game / "owner-mods", overrides, shader, {}, instance)
        return game, jars, manifest

    def test_every_enabled_jar_but_the_installed_wormholes_is_loaded_and_named_in_the_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            game, jars, manifest = self.prepare(Path(directory))
            self.assertEqual(sorted(jar.name for jar in jars), ["Adapt.jar", "CrashAssistant.jar", "dynamic-fps.jar", "react.jar", "sodium-fabric.jar"])
            self.assertEqual(manifest["label"], "full owner list")
            self.assertEqual((manifest["minecraft"], manifest["fabricLoader"]), ("26.4.1", "0.20.1"))
            self.assertEqual({entry["id"]: entry["version"] for entry in manifest["mods"]}["sodium"], "0.9.4")
            self.assertTrue(all(len(entry["sha256"]) == 64 for entry in manifest["mods"]))
            self.assertEqual(manifest["installedWormholes"]["file"], "Wormholes v3.1.5.jar")
            self.assertEqual([entry["id"] for entry in manifest["excluded"]], ["wormholes"])
            self.assertIn("build under test", manifest["excluded"][0]["reason"])
            self.assertEqual(manifest["disabledInInstance"], ["old.jar.disabled"])

    def test_options_keep_the_owners_values_except_the_listed_harness_deviations(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            game, jars, manifest = self.prepare(Path(directory))
            self.assertEqual((game / "options.txt").read_text().splitlines(),
                             ["enableVsync:false", "soundCategory_master:0.0", "pauseOnLostFocus:false", "renderDistance:19", "soundCategory_music:0.0"])
            self.assertIn("options.txt enableVsync: true -> false", manifest["deviations"])
            self.assertIn("options.txt soundCategory_music: absent -> 0.0", manifest["deviations"])

    def test_mods_that_fight_the_harness_or_send_data_are_configured_and_listed(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            game, jars, manifest = self.prepare(Path(directory))
            states: dict = json.loads((game / "config/dynamic_fps.json").read_text())["states"]
            self.assertEqual(states["unfocused"]["frame_rate_target"], -1)
            self.assertEqual(states["invisible"]["frame_rate_target"], -1)
            self.assertEqual((game / "config/adapt/adapt.toml").read_text(),
                             "language = \"en_US\"\nmetrics = false\nautoUpdateCheck = false\n[redis]\nmetrics = true\n")
            self.assertIn("listenerEnabled = false", (game / "config/react/web.toml").read_text())
            self.assertEqual((game / "config/wormholes/wormholes.toml").read_text(), "metrics = false\n")
            self.assertEqual(manifest["environment"], {"DisableEntirelyCrashAssistantModOnSystem": "true"})
            self.assertEqual(len([line for line in manifest["deviations"] if not line.startswith("options.txt")]), 7)

    def test_a_missing_config_for_a_loaded_mod_fails_instead_of_running_with_its_defaults(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            instance: Path = self.instance(Path(directory))
            (instance / "minecraft/config/react/web.toml").unlink()
            game: Path = Path(directory) / "run"
            game.mkdir()
            with self.assertRaises(ValueError):
                owner_instance.prepare(game, game / "owner-mods", {}, None, {}, instance)

    def test_without_a_pack_shaders_are_off_and_with_the_owners_pack_only_the_switch_is_set(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            game, jars, manifest = self.prepare(Path(directory))
            self.assertEqual((game / "config/iris.properties").read_text(), "enableShaders=false\nshaderPack=photon.zip\n")
            self.assertEqual((game / "shaderpacks/photon.zip.txt").read_text(), "SHADOWS=true\n")
        with tempfile.TemporaryDirectory() as directory:
            pack: Path = Path(directory) / "instance/minecraft/shaderpacks/photon.zip"
            game, jars, manifest = self.prepare(Path(directory), pack)
            self.assertEqual((game / "config/iris.properties").read_text(), "enableShaders=true\nshaderPack=photon.zip\n")
            self.assertFalse(any("shader" in line or "iris" in line for line in manifest["deviations"]))

    def test_the_instance_is_left_unchanged(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            instance: Path = self.instance(Path(directory))
            before: dict[str, bytes] = {str(path): path.read_bytes() for path in instance.rglob("*") if path.is_file()}
            game: Path = Path(directory) / "run"
            game.mkdir()
            owner_instance.prepare(game, game / "owner-mods", {"enableVsync": "false"}, None, {"react": "breaks the dev launch"}, instance)
            self.assertEqual(before, {str(path): path.read_bytes() for path in instance.rglob("*") if path.is_file()})

    def test_server_identity_keys_are_never_copied(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            instance: Path = self.instance(Path(directory))
            (instance / "minecraft/config/react/web").mkdir()
            (instance / "minecraft/config/react/web/server.key").write_text("private")
            game: Path = Path(directory) / "run"
            game.mkdir()
            jars, manifest = owner_instance.prepare(game, game / "owner-mods", {}, None, {}, instance)
            self.assertFalse((game / "config/react/web/server.key").exists())
            self.assertTrue((game / "config/react/web").is_dir())
            self.assertIn("config/react/web/server.key not copied (server identity key; the mod creates a fresh one)", manifest["deviations"])

    def test_a_toml_key_is_set_only_inside_its_table(self) -> None:
        text: str = "metrics = true\n[editor]\nlistenerEnabled = true\n[other]\nlistenerEnabled = true\n"
        self.assertEqual(owner_instance.set_toml_key(text, "listenerEnabled", "false", "editor"),
                         "metrics = true\n[editor]\nlistenerEnabled = false\n[other]\nlistenerEnabled = true\n")
        self.assertEqual(owner_instance.set_toml_key(text, "metrics", "false"), text.replace("metrics = true", "metrics = false"))
        with self.assertRaises(ValueError):
            owner_instance.set_toml_key(text, "listenerEnabled", "false")

    def test_an_excluded_mod_is_named_with_its_reason_and_not_loaded(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            instance: Path = self.instance(Path(directory))
            game: Path = Path(directory) / "run"
            game.mkdir()
            jars, manifest = owner_instance.prepare(game, game / "owner-mods", {}, None, {"react": "needs a launcher library"}, instance)
            self.assertNotIn("react.jar", [jar.name for jar in jars])
            self.assertIn({"file": "react.jar", "id": "react", "reason": "needs a launcher library"},
                          [{key: entry[key] for key in ("file", "id", "reason")} for entry in manifest["excluded"]])

    def test_loader_mismatches_name_mods_that_did_not_load_as_listed(self) -> None:
        log: str = ("[main/INFO] (FabricLoader) Loading 3 mods:\n\t- adapt 3.0.0\n\t   \\-- nested 1.0\n\t- sodium 0.9.3\n"
                    "[main/INFO] next\n")
        manifest: dict = {"mods": [{"id": "adapt", "version": "3.0.0", "file": "Adapt.jar"},
                                   {"id": "sodium", "version": "0.9.4", "file": "sodium.jar"},
                                   {"id": "react", "version": "2.3.0", "file": "react.jar"}]}
        self.assertEqual(owner_instance.load_mismatches(manifest, log),
                         ["sodium 0.9.4 from sodium.jar: loaded 0.9.3", "react 2.3.0 from react.jar: loaded not at all"])


class ShaderSuiteBackendTest(unittest.TestCase):
    def test_the_vulkan_shader_suite_runs_only_backend_neutral_tests(self) -> None:
        self.assertEqual(gametest.selected_tests("shader", [], "vulkan"), ["art.arcane.wormholes.clientgametest.ShaderPackBackendClientGameTest",
                                                                       "art.arcane.wormholes.clientgametest.NetherReturnTerrainClientGameTest"])

    def test_the_opengl_shader_suite_keeps_the_deferred_path_tests(self) -> None:
        opengl: list[str] = gametest.selected_tests("shader", [], "opengl")
        self.assertEqual(opengl, gametest.selected_tests("shader", [], ""))
        self.assertIn("art.arcane.wormholes.clientgametest.ShaderPackBackendClientGameTest", opengl)
        self.assertIn("art.arcane.wormholes.clientgametest.ShaderOcclusionClientGameTest", opengl)

    def test_the_stencil_resize_test_runs_only_in_the_opengl_edge_suite(self) -> None:
        stencil: str = "art.arcane.wormholes.clientgametest.PortalStencilResizeClientGameTest"
        self.assertNotIn(stencil, gametest.selected_tests("edge", [], "vulkan"))
        self.assertIn(stencil, gametest.selected_tests("edge", [], "opengl"))
        self.assertIn(stencil, gametest.selected_tests("edge", [], ""))

    def test_the_cardinal_lighting_test_runs_only_in_the_opengl_compatibility_suite(self) -> None:
        lighting: str = "art.arcane.wormholes.clientgametest.CardinalLightingClientGameTest"
        vulkan: list[str] = gametest.selected_tests("compatibility", [], "vulkan")
        self.assertNotIn(lighting, vulkan)
        self.assertEqual(vulkan, [test for test in gametest.selected_tests("compatibility", [], "") if test != lighting])
        self.assertIn(lighting, gametest.selected_tests("compatibility", [], "opengl"))
        self.assertIn(lighting, gametest.selected_tests("compatibility", [], ""))


class GradleCommandTest(unittest.TestCase):
    def test_fabric_gradle_command_leaves_workers_automatic(self) -> None:
        command: list[str] = gametest.gradle_command(Path("/tmp/launch.init.gradle"), "26.4.1")
        self.assertFalse(any(argument.startswith("--max-workers") for argument in command))
        self.assertIn("runClientGameTest", command)
        self.assertIn("-PminecraftVersion=26.4.1", command)

    def test_fabric_gradle_command_uses_the_per_version_project_cache(self) -> None:
        command: list[str] = gametest.gradle_command(Path("/tmp/launch.init.gradle"), "26.4.1")
        self.assertEqual(command[command.index("--project-cache-dir") + 1], str(gametest.FABRIC / ".gradle/targets/26.4.1"))

    def test_target_build_directory_matches_the_modded_artifact_layout(self) -> None:
        self.assertEqual(gametest.target_build_directory(gametest.FABRIC, "26.3"), gametest.FABRIC / "build")
        self.assertEqual(gametest.target_build_directory(gametest.FABRIC, "26.4.1"), gametest.FABRIC / "build/26.4.1")

    def test_platform_gradle_command_leaves_workers_automatic(self) -> None:
        args: argparse.Namespace = argparse.Namespace(platform="neoforge", minecraft_version="26.4.1")
        target = gametest.version_manifest(args.minecraft_version)
        command = platformtest.launch_command(args, Path("/tmp/launch.init.gradle"), target)
        self.assertFalse(any(argument.startswith("--max-workers") for argument in command))
        self.assertIn("-PminecraftVersion=26.4.1", command)
        self.assertIn("-PneoForgeVersion=" + target["loaders"]["neoforge"], command)

    def test_hotfix_uses_the_existing_renderer_overlays(self) -> None:
        self.assertIn("26.4.1", gametest.supported_versions())
        self.assertNotIn("26.4", gametest.supported_versions())
        self.assertEqual(["26.3", "26.4"], gametest.version_overlays("26.4.1"))


class BuildLockTest(unittest.TestCase):
    def locked(self, version: str) -> bool:
        path: Path = gametest.ROOT / ".qa" / ("gradle-fabric-" + version + ".lock")
        with path.open("w") as other:
            try:
                fcntl.flock(other, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                return True
            fcntl.flock(other, fcntl.LOCK_UN)
            return False

    def test_the_build_lock_excludes_only_the_same_version(self) -> None:
        version: str = "test-" + uuid.uuid4().hex
        try:
            with gametest.build_lock(gametest.FABRIC, version):
                self.assertTrue(self.locked(version))
                self.assertFalse(self.locked(version + "-other"))
                with gametest.build_lock(gametest.ROOT / "adapters/neoforge", version):
                    pass
            self.assertFalse(self.locked(version))
        finally:
            for name in [version, version + "-other"]:
                (gametest.ROOT / ".qa" / ("gradle-fabric-" + name + ".lock")).unlink(missing_ok=True)
            (gametest.ROOT / ".qa" / ("gradle-neoforge-" + version + ".lock")).unlink(missing_ok=True)


class ClientLaunchTest(unittest.TestCase):
    def test_snapshot_script_stops_before_loom_launches_the_client(self) -> None:
        script: str = gametest.snapshot_script(Path("/tmp/run"), Path("/tmp/run/launch.json"), Path("/tmp/build/26.4.1/volmlib"))
        self.assertIn("new File('/tmp/run')", script)
        self.assertIn("new File('/tmp/run/launch.json')", script)
        self.assertIn("new File('/tmp/build/26.4.1/volmlib', relativePath)", script)
        self.assertIn("task.useArgFile.set(false)", script)
        self.assertIn("throw new org.gradle.api.tasks.StopExecutionException()", script)
        self.assertIn("for (CommandLineArgumentProvider provider : task.argumentProviders)", script)
        self.assertIn("classpathArguments.write('-cp\\n\"' + classpath.join(File.pathSeparator).replace('\\\\', '\\\\\\\\')", script)
        self.assertNotIn("RUN_ROOT", script)
        self.assertNotIn("VOLMLIB", script)


class BridgeMixinTest(unittest.TestCase):
    def bridge(self, directory: Path, names: list[str], required: bool = True) -> Path:
        jar: Path = directory / "InstanceAutomator.jar"
        with zipfile.ZipFile(jar, "w") as archive:
            archive.writestr("instance-automator.mixins.json", json.dumps({"required": required, "package": "art.arcane.automator.mixin", "client": names}))
            for name in names:
                archive.writestr("art/arcane/automator/mixin/" + name + ".class", b"")
        return jar

    def test_bridge_requires_hidden_window_and_mouse_mixins(self) -> None:
        base: list[str] = ["WindowMixin", "MouseHandlerMixin", "InputConstantsMixin", "RenderSystemMixin"]
        with tempfile.TemporaryDirectory() as directory:
            self.assertEqual(gametest.bridge_mixin_problems(self.bridge(Path(directory), base), "26.3"), [])
            self.assertTrue(gametest.bridge_mixin_problems(self.bridge(Path(directory), base, required=False), "26.3"))
            self.assertTrue(gametest.bridge_mixin_problems(self.bridge(Path(directory), base[1:]), "26.3"))

    def test_bridge_for_26_4_1_requires_show_and_input_type_mixins(self) -> None:
        base: list[str] = ["WindowMixin", "MouseHandlerMixin", "InputConstantsMixin", "RenderSystemMixin"]
        with tempfile.TemporaryDirectory() as directory:
            problems: list[str] = gametest.bridge_mixin_problems(self.bridge(Path(directory), base), "26.4.1")
            self.assertTrue(any("WindowShowMixin" in problem for problem in problems))
            self.assertTrue(any("MouseInputTypeMixin" in problem for problem in problems))
            self.assertEqual(gametest.bridge_mixin_problems(self.bridge(Path(directory), base + ["WindowShowMixin", "MouseInputTypeMixin"]), "26.4.1"), [])


class FakeProcess:
    def __init__(self, pid: int, codes: list[int | None]) -> None:
        self.pid: int = pid
        self.codes: list[int | None] = codes
        self.returncode: int | None = None

    def poll(self) -> int | None:
        if len(self.codes) > 1:
            self.returncode = self.codes.pop(0)
        else:
            self.returncode = self.codes[0]
        return self.returncode

    def wait(self, timeout: float | None = None) -> int | None:
        return self.returncode

    def communicate(self, data: bytes, timeout: float | None = None) -> tuple[None, None]:
        self.released: bytes = data
        self.returncode = 0
        return None, None


class FakeGroups:
    """Process groups by pgid; a group lives until it receives SIGTERM or SIGKILL."""

    def __init__(self, alive: set[int]) -> None:
        self.alive: set[int] = alive
        self.signals: list[tuple[int, int]] = []

    def killpg(self, group: int, number: int) -> None:
        if group not in self.alive:
            raise ProcessLookupError
        if number != 0:
            self.signals.append((group, number))
            self.alive.discard(group)


class ChildGroupTest(unittest.TestCase):
    def group(self, codes: list[int | None], alive: set[int]) -> tuple[gametest.ChildGroup, FakeProcess, FakeProcess, FakeGroups]:
        child: FakeProcess = FakeProcess(4242, codes)
        guard: FakeProcess = FakeProcess(4343, [None])
        groups: FakeGroups = FakeGroups(alive)
        with mock.patch.object(gametest.subprocess, "Popen", side_effect=[child, guard]):
            owned: gametest.ChildGroup = gametest.ChildGroup(["java"], Path("/tmp"), subprocess.DEVNULL)
        return owned, child, guard, groups

    def test_stop_signals_only_the_childs_own_group_and_releases_the_guard(self) -> None:
        owned, child, guard, groups = self.group([None], {4242, 999})
        with mock.patch.object(gametest.os, "killpg", side_effect=groups.killpg):
            owned.stop()
        self.assertEqual(groups.signals, [(4242, signal.SIGTERM)])
        self.assertIn(999, groups.alive)
        self.assertEqual(guard.released, b"released")

    def test_stop_after_the_group_is_gone_sends_no_signal(self) -> None:
        owned, child, guard, groups = self.group([1], set())
        with mock.patch.object(gametest.os, "killpg", side_effect=groups.killpg):
            owned.stop()
            owned.stop()
        self.assertEqual(groups.signals, [])
        self.assertEqual(guard.released, b"released")

    def test_stop_treats_a_group_it_may_no_longer_signal_as_gone(self) -> None:
        owned, child, guard, groups = self.group([None, -15], {4242})

        def refused(group: int, number: int) -> None:
            if number == 0:
                if groups.signals:
                    raise PermissionError
                return
            groups.signals.append((group, number))
        with mock.patch.object(gametest.os, "killpg", side_effect=refused):
            owned.stop()
        self.assertEqual(groups.signals, [(4242, signal.SIGTERM)])
        self.assertEqual(guard.released, b"released")

    def test_stop_ends_members_left_behind_by_an_exited_leader(self) -> None:
        owned, child, guard, groups = self.group([1], {4242})
        with mock.patch.object(gametest.os, "killpg", side_effect=groups.killpg):
            owned.stop()
        self.assertEqual(groups.signals, [(4242, signal.SIGTERM)])


class GuardTest(unittest.TestCase):
    def sleeper(self) -> subprocess.Popen:
        return subprocess.Popen(["sleep", "30"], start_new_session=True)

    def guard(self, process: subprocess.Popen) -> subprocess.Popen:
        return subprocess.Popen([sys.executable, "-I", "-c", gametest.GUARD, str(process.pid)], stdin=subprocess.PIPE, start_new_session=True)

    def test_the_guard_stops_the_group_when_the_harness_vanishes(self) -> None:
        process: subprocess.Popen = self.sleeper()
        guard: subprocess.Popen = self.guard(process)
        try:
            guard.stdin.close()
            self.assertEqual(process.wait(timeout=10), -signal.SIGTERM)
            self.assertEqual(guard.wait(timeout=10), 0)
        finally:
            process.kill()
            process.wait()

    def test_a_released_guard_leaves_the_group_alone(self) -> None:
        process: subprocess.Popen = self.sleeper()
        guard: subprocess.Popen = self.guard(process)
        try:
            guard.communicate(b"released", timeout=10)
            self.assertIsNone(process.poll())
        finally:
            process.kill()
            process.wait()


class WatchClientTest(unittest.TestCase):
    def test_a_client_that_dies_before_the_bridge_fails_at_once_with_its_exit_code_and_log(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root: Path = Path(directory)
            run: Path = root / "run"
            (run / "crash-reports").mkdir(parents=True)
            (run / "crash-reports/crash-client.txt").write_text("---- Minecraft Crash Report ----\nDescription: Initializing game\n")
            evidence: Path = root / "evidence"
            evidence.mkdir()
            log: Path = root / "runtime.log"
            log.write_text("BUILD SUCCESSFUL\nUnrecognized VM option 'NoSuchFlag'\nError: Could not create the Java Virtual Machine.\n")
            process: mock.Mock = mock.Mock()
            process.poll.return_value = 1
            with mock.patch.object(gametest.time, "sleep", side_effect=AssertionError("waited for a dead client")):
                with self.assertRaises(RuntimeError) as raised:
                    gametest.watch_client(process, log, run, evidence, "token", 1200, [], None)
            message: str = str(raised.exception)
            self.assertIn("Client JVM exited with code 1 before the automator bridge came up", message)
            self.assertIn("Could not create the Java Virtual Machine", message)
            report: str = (evidence / "client-exit.txt").read_text()
            self.assertIn("Unrecognized VM option 'NoSuchFlag'", report)
            self.assertIn("Description: Initializing game", report)

    def test_a_client_that_dies_after_the_bridge_reports_a_failed_game_test(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root: Path = Path(directory)
            log: Path = root / "runtime.log"
            log.write_text("Instance Automator listening on 127.0.0.1:1\n")
            process: mock.Mock = mock.Mock()
            process.poll.side_effect = [None, 3]
            with mock.patch.object(gametest.urllib.request, "urlopen", side_effect=ConnectionError), mock.patch.object(gametest.time, "sleep"):
                with self.assertRaises(RuntimeError) as raised:
                    gametest.watch_client(process, log, root, root, "token", 1200, [], None)
            self.assertIn("Client GameTest failed: client JVM exited with code 3", str(raised.exception))

    def test_the_client_timeout_runs_from_the_client_launch(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root: Path = Path(directory)
            log: Path = root / "runtime.log"
            log.write_text("")
            process: mock.Mock = mock.Mock()
            process.poll.side_effect = [None, None, 0]
            # A long build-lock queue before launch (clock at 5000) does not count: 4 s of client time stays inside 5 s.
            with mock.patch.object(gametest.time, "monotonic", side_effect=[5000.0, 5002.0, 5004.0, 5004.0, 5004.0]), mock.patch.object(gametest.time, "sleep"):
                gametest.watch_client(process, log, root, root, "token", 5, [], None)
            process.poll.side_effect = [None, None]
            with mock.patch.object(gametest.time, "monotonic", side_effect=[5000.0, 5006.0]), mock.patch.object(gametest.time, "sleep"), \
                    mock.patch.object(gametest, "dump_owned_threads"):
                with self.assertRaises(TimeoutError):
                    gametest.watch_client(process, log, root, root, "token", 5, [], None)


class InterruptTest(unittest.TestCase):
    def test_sigterm_becomes_an_interrupt_that_runs_cleanup(self) -> None:
        previous: object = signal.getsignal(signal.SIGTERM)
        cleaned: list[bool] = []
        with self.assertRaises(KeyboardInterrupt):
            with gametest.interruptible():
                try:
                    os.kill(os.getpid(), signal.SIGTERM)
                    time.sleep(5)
                finally:
                    cleaned.append(True)
        self.assertEqual(cleaned, [True])
        self.assertIs(signal.getsignal(signal.SIGTERM), previous)

    def test_an_ignored_sigint_still_interrupts_the_run(self) -> None:
        previous: object = signal.signal(signal.SIGINT, signal.SIG_IGN)
        try:
            with self.assertRaises(KeyboardInterrupt):
                with gametest.interruptible():
                    os.kill(os.getpid(), signal.SIGINT)
                    time.sleep(5)
            self.assertIs(signal.getsignal(signal.SIGINT), signal.SIG_IGN)
        finally:
            signal.signal(signal.SIGINT, previous)


class BuildFailureTest(unittest.TestCase):
    def test_a_compile_error_is_named(self) -> None:
        log: str = ("> Task :compileJava FAILED\n/repo/adapters/modded-common/src/main/java/A.java:12: error: cannot find symbol\n"
                    "/repo/B.java:3: error: ';' expected\n2 errors\n\nFAILURE: Build failed with an exception.\n\n"
                    "* What went wrong:\nExecution failed for task ':compileJava'.\n> Compilation failed; see the compiler output below.\n\n")
        self.assertEqual(gametest.build_failure(log), "Client build failed to compile: /repo/adapters/modded-common/src/main/java/A.java:12: error: cannot find symbol (and 1 more errors)")

    def test_another_build_failure_quotes_what_went_wrong(self) -> None:
        log: str = "FAILURE: Build failed with an exception.\n\n* What went wrong:\nCould not resolve all files.\n> Could not find foo.\n\n* Try:\n"
        self.assertEqual(gametest.build_failure(log), "Client build failed: Could not resolve all files. > Could not find foo.")


class PlatformReplayTest(unittest.TestCase):
    def test_build_outputs_are_copied_and_every_reference_is_rewritten(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root: Path = Path(directory)
            build: Path = root / "adapters/neoforge/build"
            (build / "classes/java/main").mkdir(parents=True)
            (build / "classes/java/main/A.class").write_bytes(b"a")
            (build / "moddev").mkdir()
            (build / "moddev/log4j2.xml").write_text("<xml/>")
            (build / "moddev/vm.txt").write_text("# comment\n-Dlog4j2.configurationFile=" + str(build / "moddev/log4j2.xml") + "\n")
            cache: str = str(root / "home/.gradle/caches/lib.jar")
            launch: dict = {"java": "/jdk/bin/java", "mainClass": "net.neoforged.devlaunch.Main",
                            "jvmArgs": ["-Dfml.modFolders=wormholes%%" + str(build / "classes/java/main"), "@" + str(build / "moddev/vm.txt")],
                            "classpath": [str(build / "classes/java/main"), cache], "programArgs": ["--version", "1"]}
            snapshot: Path = root / "run/classpath"
            command: list[str] = platformtest.replay_command(launch, build, snapshot)
            self.assertFalse(any(str(build) in argument for argument in command))
            copied: Path = Path(command[1].split("%%", 1)[1])
            self.assertTrue(copied.is_relative_to(snapshot))
            self.assertEqual((copied / "A.class").read_bytes(), b"a")
            self.assertEqual(command[command.index("-cp") + 1], str(copied) + os.pathsep + cache)
            arguments: str = Path(command[2][1:]).read_text()
            self.assertIn("# comment", arguments)
            self.assertNotIn(str(build), arguments)
            (build / "classes/java/main/A.class").write_bytes(b"rebuilt")
            self.assertEqual((copied / "A.class").read_bytes(), b"a")

    def test_platform_gradle_command_uses_the_per_target_project_cache(self) -> None:
        args: argparse.Namespace = argparse.Namespace(platform="neoforge", minecraft_version="26.2")
        command: list[str] = platformtest.launch_command(args, Path("/tmp/launch.init.gradle"), {"loaders": {"neoforge": "26.2.0.95"}})
        self.assertEqual(command[command.index("--project-cache-dir") + 1], str(gametest.ROOT / "adapters/neoforge/.gradle/targets/26.2"))

    def test_the_neoforge_record_script_stops_before_the_client_starts(self) -> None:
        script: str = platformtest.record_script(Path("/tmp/run/launch.json"))
        self.assertIn("new File('/tmp/run/launch.json')", script)
        self.assertIn("task.classpathProvider.files", script)
        self.assertIn("throw new org.gradle.api.tasks.StopExecutionException()", script)


if __name__ == "__main__":
    unittest.main()
