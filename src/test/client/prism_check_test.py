import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import prism_check


class PrismCheckTest(unittest.TestCase):
    def test_old_client_gets_versioned_options_and_no_audio_device(self):
        with tempfile.TemporaryDirectory() as temp:
            profile = Path(temp)
            jar = profile / "minecraft.jar"
            with zipfile.ZipFile(jar, "w") as client:
                client.writestr("version.json", '{"world_version":4790}')
            metadata = {"+jvmArgs": [], "assetIndex": {"id": "30"}}
            with (patch.object(prism_check, "MC", "26.1.2", create=True),
                  patch.object(prism_check.owner_instance, "instance_versions", return_value={}),
                  patch.object(prism_check.prism_runtime, "classpath", return_value=([jar], metadata)),
                  patch.object(prism_check.gametest, "quiet_agent", return_value=profile / "quiet-agent.jar"),
                  patch.object(prism_check, "fixture")):
                command, environment = prism_check.prepare_client(
                    profile, 0, "streamed", jar, True, profile, None, False, None)
            options = (profile / "minecraft/options.txt").read_text().splitlines()
            self.assertIn("version:4790", options)
            self.assertIn("soundCategory_master:0.0", options)
            self.assertIn("-Dautomator.hidden=true", command)
            self.assertIn("-javaagent:" + str(profile / "quiet-agent.jar"), command)
            self.assertEqual(environment["ALSOFT_DRIVERS"], "null")

    def test_reload_requires_an_actual_pack_reload_and_a_visible_portal(self):
        pack = Path("example.zip")
        stages = []
        for key, tick in zip("kkrkk", (45, 80, 110, 140, 178)):
            disabled = tick in (45, 140)
            action = "Shaders are disabled" if disabled else "Using shaderpack: example.zip"
            mode = "on" if disabled else "deferred"
            stages.append(f"PRISMCHECK shader key {key}\n{action}\nPRISMCHECK shader{tick} stencil={mode} views=1 skipped=0")
        prism_check.check_shader_reload("\n".join(stages), pack)
        for missing in ("Using shaderpack: example.zip", "views=1"):
            changed = stages.copy()
            changed[2] = changed[2].replace(missing, "")
            with self.assertRaisesRegex(RuntimeError, "tick 110"):
                prism_check.check_shader_reload("\n".join(changed), pack)

    def test_paired_samples_require_matching_positions_and_draw_counts(self):
        rows = []
        for scene, views in (("one", 1), ("three", 3), ("pan", 3)):
            for mode, count in (("off", 0), ("on", views)):
                rows.append(f"PRISMCHECK paired={scene}-{mode} views={count} frames=480")
                rows.append(f"PRISMCHECK {scene}-{mode} ResourceKey[world] (101.5, 80.0, 95.3)")
        log = "\n".join(rows)
        stages = prism_check.paired_stages(log)
        self.assertEqual(len(stages), 6)
        history = log + "\n" + "\n".join(f"PRISMCHECK history={s} draws={views * 420}" for s, views in stages.items())
        self.assertEqual(prism_check.paired_stages(history), stages)
        for bad in (history.replace("draws=0", "draws=1"), history.replace("draws=1260", "draws=1440"),
                    history.replace("history=pan-on", "history=three-on")):
            with self.assertRaises(RuntimeError):
                prism_check.paired_stages(bad)
        gpu = log + "\n" + "\n".join(f"PRISMCHECK gpu={s} frames=471 gpu_ms=1.2 passes=10" for s in stages)
        prism_check.check_gpu_samples(gpu)
        for invalid in (log, gpu.replace("471", "0"), gpu.replace("1.2", "NaN")):
            with self.assertRaises(RuntimeError):
                prism_check.check_gpu_samples(invalid)
        for changed in (log.replace("views=3", "views=1"), log.replace("480", "47"),
                        log.replace("95.3", "95.4", 1), log.replace("pan-on", "pan-off")):
            with self.assertRaises(RuntimeError):
                prism_check.paired_stages(changed)

    def test_turn_windows_balance_order_and_keep_the_same_position(self):
        rows = [f"PRISMCHECK turn={i} views={v} frames=480 mean_ms=1.5 p95_ms=3.0 reused={v*440} pos=(1, 2, 3)"
                for i, v in enumerate([0, 3, 3, 0] * 4)]
        log = "\n".join(rows)
        prism_check.check_turn_windows(log)
        for changed in (log.replace("views=0", "views=3", 1), log.replace("pos=(1", "pos=(2", 1),
                        log.replace("reused=1320", "reused=1440"), "\n".join(rows[:-1])):
            with self.assertRaises(RuntimeError):
                prism_check.check_turn_windows(changed)

    def test_a_missing_guard_stops_launch(self):
        with patch.object(prism_check.subprocess, "run") as run:
            for launch in [(["java"], {"ALSOFT_DRIVERS": "null"}), (["java", "-Dautomator.hidden=true"], {})]:
                with self.assertRaisesRegex(RuntimeError, "Refusing to launch"):
                    prism_check.run_client(Path("."), launch, "metal", Path("."), False, None, False)
            run.assert_not_called()
