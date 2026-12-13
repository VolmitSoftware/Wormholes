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

    def test_a_missing_guard_stops_launch(self):
        with patch.object(prism_check.subprocess, "run") as run:
            for launch in [(["java"], {"ALSOFT_DRIVERS": "null"}), (["java", "-Dautomator.hidden=true"], {})]:
                with self.assertRaisesRegex(RuntimeError, "Refusing to launch"):
                    prism_check.run_client(Path("."), launch, "metal", Path("."), False, None, False)
            run.assert_not_called()
