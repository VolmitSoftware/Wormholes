"""Production Fabric client for playtesting a built Wormholes jar next to the owner's mod list.

The client is the released Minecraft jar on Fabric Loader (Knot), not the Loom dev classpath. Its mods directory is a copy
of the owner's instance mods with the jar under test in place of the installed Wormholes jar, plus the Instance Automator
bridge as the only added mod. It runs hidden, unfocused and muted through the quiet agent, like gametest.py.
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

from gametest import owner_option_overrides
import owner_instance
import prism_runtime


ROOT: Path = Path(__file__).resolve().parents[3]
PRISM: Path = owner_instance.PRISM
JAVA: Path = PRISM / "java/java-runtime-epsilon/bin/java"
PLAYTEST: Path = Path("/tmp/wormholes-playtest")
# The owner's Prism components (Minecraft, LWJGL, Fabric Loader, intermediary) at the versions his instance pins.
COMPONENTS: dict[str, str] = owner_instance.instance_versions(owner_instance.OWNER_INSTANCE)
MINECRAFT: str = COMPONENTS["net.minecraft"]


def prepare(run: Path, jar: Path | None, bridge: Path, shaders: bool, extra_mods: list[Path], removed_ids: frozenset[str]) -> tuple[list[str], dict]:
    """Copy the owner's instance into run; return the deviations from it and the owner list manifest."""
    pack: Path | None = owner_instance.game_directory(owner_instance.OWNER_INSTANCE) / "shaderpacks/photon-macos-release.zip" if shaders else None
    jars, manifest = owner_instance.prepare(run, run / "mods", owner_option_overrides(), pack,
                                          {identifier: "removed for this playtest" for identifier in removed_ids})
    deviations: list[str] = manifest["deviations"]
    if jar is not None:
        shutil.copy2(jar, run / "mods" / jar.name)
    else:
        deviations.append("control run: no Wormholes jar")
    shutil.copy2(bridge, run / "mods/instance-automator-playtest-driver.jar")
    for mod in extra_mods:
        shutil.copy2(mod, run / "mods" / mod.name)
        deviations.append("extra mod " + mod.name)
    return deviations, manifest


class Client:
    def __init__(self, name: str, jar: Path | None, width: int, height: int, shaders: bool, extra_mods: list[Path], jvm_args: list[str],
                 removed_ids: frozenset[str] = frozenset()) -> None:
        self.name: str = name
        self.root: Path = PLAYTEST / "runs" / name
        if self.root.exists():
            raise FileExistsError(str(self.root))
        self.run: Path = self.root / "game"
        self.output: Path = self.root / "automator"
        bridge: Path = ROOT / "build/client-automator" / MINECRAFT / "InstanceAutomator.jar"
        agent: Path = ROOT / "build/client-automator/quiet-agent.jar"
        self.jar_sha256: str = owner_instance.sha256(jar) if jar is not None else "none (control)"
        self.bridge_sha256: str = owner_instance.sha256(bridge)
        self.deviations, manifest = prepare(self.run, jar, bridge, shaders, extra_mods, removed_ids)
        self.root.mkdir(parents=True, exist_ok=True)
        (self.root / "owner-list.json").write_text(json.dumps(manifest, indent=2) + "\n")
        self.deviations.append("hidden, unfocused window through the quiet agent; mouse never grabbed")
        self.deviations.append("offline account (no tokens), username Magic_Psycho")
        entries, game = prism_runtime.classpath(COMPONENTS)
        self.token: str = uuid.uuid4().hex
        command: list[str] = [str(JAVA), "-Xmx4096m", "-Xms512m", "-XstartOnFirstThread", *game["+jvmArgs"],
                              "-javaagent:" + str(agent),
                              "-Dautomator.hidden=true", "-Dautomator.muted=true", "-Dautomator.port=0",
                              "-Dautomator.token=" + self.token, "-Dautomator.output=" + str(self.output),
                              "-Dautomator.frameWidth=" + str(width), "-Dautomator.frameHeight=" + str(height),
                              *jvm_args,
                              "-cp", os.pathsep.join(str(entry) for entry in entries),
                              "net.fabricmc.loader.impl.launch.knot.KnotClient",
                              "--username", "Magic_Psycho", "--version", MINECRAFT, "--gameDir", str(self.run),
                              "--assetsDir", str(PRISM / "assets"), "--assetIndex", game["assetIndex"]["id"],
                              "--uuid", str(uuid.uuid3(uuid.NAMESPACE_OID, "OfflinePlayer:Magic_Psycho")).replace("-", ""),
                              "--accessToken", "0", "--versionType", "release", "--width", str(width), "--height", str(height)]
        self.log: Path = self.root / "client.log"
        self.output.mkdir(parents=True)
        self.stream = self.log.open("w")
        self.process: subprocess.Popen = subprocess.Popen(command, cwd=self.run, env=os.environ | manifest["environment"], stdout=self.stream,
                                                          stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, start_new_session=True)
        (self.root / "pid").write_text(str(self.process.pid))
        self.port: int | None = None

    def wait_bridge(self, timeout: float = 600.0) -> None:
        started: float = time.monotonic()
        while self.port is None:
            if self.process.poll() is not None:
                raise RuntimeError("Client exited with " + str(self.process.returncode) + "; see " + str(self.log))
            if time.monotonic() - started > timeout:
                raise TimeoutError("Bridge did not come up")
            for line in self.log.read_text(errors="replace").splitlines():
                if "Instance Automator listening on 127.0.0.1:" in line:
                    self.port = int(line.split("127.0.0.1:")[1].split()[0])
            time.sleep(1)

    def command(self, op: str, **values: object) -> dict:
        body: bytes = json.dumps({"op": op, **values}).encode()
        request = urllib.request.Request("http://127.0.0.1:" + str(self.port) + "/command", data=body, method="POST",
                                         headers={"X-Automator-Token": self.token, "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return json.load(response)
        except urllib.error.HTTPError as failure:
            return json.load(failure)

    def state(self) -> dict:
        return self.command("state")

    def check_hidden(self) -> dict:
        state: dict = self.state()
        if state.get("ok") is not True:
            # A busy client (world creation, shader compile) can miss the fifteen second bridge deadline.
            return state
        if any(state.get(key) is not False for key in ["windowVisible", "windowFocused", "windowMouseGrabbed", "relativeMouseMode", "mouseGrabbed"]):
            self.stop()
            raise AssertionError("Hidden client invariant failed: " + json.dumps({key: state.get(key) for key in
                ["windowVisible", "windowFocused", "windowMouseGrabbed", "relativeMouseMode", "mouseGrabbed"]}))
        if state.get("masterVolume") != 0.0:
            self.stop()
            raise AssertionError("Client is not muted")
        return state

    def stop(self) -> None:
        for kind in (signal.SIGTERM, signal.SIGKILL):
            if self.process.poll() is not None:
                break
            try:
                os.killpg(self.process.pid, kind)
            except ProcessLookupError:
                break
            deadline: float = time.monotonic() + 15
            while time.monotonic() < deadline and self.process.poll() is None:
                time.sleep(0.2)
        self.stream.close()

    def discard_game_copy(self) -> None:
        shutil.rmtree(self.run, ignore_errors=True)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--name", required=True)
    args = parser.parse_args()
    client = Client(args.name, args.jar.resolve(), 2560, 1352, True, [], [])
    try:
        client.wait_bridge()
        print(json.dumps(client.check_hidden(), indent=1)[:2000])
    finally:
        client.stop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
