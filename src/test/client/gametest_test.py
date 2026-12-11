import argparse
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

import gametest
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

    def test_client_jvm_args_attach_the_agent_and_bound_the_client(self) -> None:
        agent: Path = Path("/tmp/quiet-agent.jar")
        self.assertEqual(gametest.client_jvm_args(agent, ["-Dexample=true"]),
                         ["-javaagent:/tmp/quiet-agent.jar", "-Xmx2g", "-Xms512m", "-XX:ActiveProcessorCount=2", "-Dexample=true"])

    def test_client_jvm_args_keep_caller_heap_and_processor_flags(self) -> None:
        agent: Path = Path("/tmp/quiet-agent.jar")
        self.assertEqual(gametest.client_jvm_args(agent, ["-Xmx6g"]),
                         ["-javaagent:/tmp/quiet-agent.jar", "-XX:ActiveProcessorCount=2", "-Xmx6g"])
        self.assertEqual(gametest.client_jvm_args(agent, ["-Xms1g", "-XX:ActiveProcessorCount=4"]),
                         ["-javaagent:/tmp/quiet-agent.jar", "-Xms1g", "-XX:ActiveProcessorCount=4"])

    def test_fabric_init_script_passes_the_agent_to_the_client_jvm(self) -> None:
        script: str = gametest.init_script(Path("/tmp/run"), Path("/tmp/resources"), Path("/tmp/bridge.jar"), None, "token", None, None, False,
                                           gametest.client_jvm_args(Path("/tmp/quiet-agent.jar"), []), None, None, [], [], None, None)
        self.assertIn("vmArg('-javaagent:/tmp/quiet-agent.jar')", script)
        self.assertIn("vmArg('-Xmx2g')", script)

    def test_platform_init_script_passes_the_agent_to_the_client_jvm(self) -> None:
        for platform, method in [("neoforge", "jvmArgument"), ("forge", "jvmArgs")]:
            script: str = platformtest.init_script(platform, Path("/tmp/run"), Path("/tmp/resources"), Path("/tmp/bridge"), Path("/tmp/properties.json"),
                                                   gametest.client_jvm_args(Path("/tmp/quiet-agent.jar"), []))
            self.assertIn("run." + method + "('-javaagent:/tmp/quiet-agent.jar')", script)


class GradleCommandTest(unittest.TestCase):
    def test_fabric_gradle_command_limits_workers(self) -> None:
        command: list[str] = gametest.gradle_command(Path("/tmp/launch.init.gradle"), "26.4")
        self.assertIn("--max-workers=2", command)
        self.assertIn("runClientGameTest", command)
        self.assertIn("-PminecraftVersion=26.4", command)

    def test_platform_gradle_command_limits_workers(self) -> None:
        args: argparse.Namespace = argparse.Namespace(platform="neoforge", minecraft_version="26.4")
        command: list[str] = platformtest.launch_command(args, Path("/tmp/launch.init.gradle"), {"loaders": {"neoforge": "26.4.0.4-beta"}})
        self.assertIn("--max-workers=2", command)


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

    def test_bridge_for_26_4_requires_show_and_input_type_mixins(self) -> None:
        base: list[str] = ["WindowMixin", "MouseHandlerMixin", "InputConstantsMixin", "RenderSystemMixin"]
        with tempfile.TemporaryDirectory() as directory:
            problems: list[str] = gametest.bridge_mixin_problems(self.bridge(Path(directory), base), "26.4")
            self.assertTrue(any("WindowShowMixin" in problem for problem in problems))
            self.assertTrue(any("MouseInputTypeMixin" in problem for problem in problems))
            self.assertEqual(gametest.bridge_mixin_problems(self.bridge(Path(directory), base + ["WindowShowMixin", "MouseInputTypeMixin"]), "26.4"), [])


if __name__ == "__main__":
    unittest.main()
