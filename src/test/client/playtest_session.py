"""Scripted play session on the production playtest client: a survival-like scene around Wormholes portals that a player builds."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import sys
import time
from typing import Callable

sys.path.insert(0, str(Path(__file__).resolve().parent))
from playtest import Client  # noqa: E402

PLAYER: str = "Magic_Psycho"


class Session:
    def __init__(self, client: Client, out: Path) -> None:
        self.client: Client = client
        self.out: Path = out
        self.frames: Path = out / "frames"
        self.frames.mkdir(parents=True, exist_ok=True)
        self.log: list[str] = []
        self.base: tuple[int, int, int] = (0, 0, 0)
        self.watch: list[str] = []
        self.void: list[str] = []

    def note(self, text: str) -> None:
        line: str = time.strftime("%H:%M:%S") + " " + text
        self.log.append(line)
        print(line, flush=True)
        self.client.command("mark", label=text)

    def cmd(self, command: str) -> None:
        result: dict = self.client.command("server-command", command=command)
        if not result.get("ok"):
            self.note("server-command failed: " + command + " -> " + str(result.get("error")))

    def wait(self, seconds: float) -> None:
        deadline: float = time.monotonic() + seconds
        while time.monotonic() < deadline:
            self.client.check_hidden()
            time.sleep(min(1.0, max(0.0, deadline - time.monotonic())))

    def shot(self, name: str) -> None:
        self.note("shot " + name)
        self.client.command("screenshot", name=name)
        source: Path = self.client.output / "screenshots" / (name + ".png")
        deadline: float = time.monotonic() + 20
        while time.monotonic() < deadline and not source.is_file():
            time.sleep(0.2)
        size: int = -1
        while time.monotonic() < deadline and source.is_file() and (source.stat().st_size == 0 or source.stat().st_size != size):
            size = source.stat().st_size
            time.sleep(0.5)
        if source.is_file():
            shutil.copy2(source, self.frames / source.name)
        else:
            self.note("screenshot missing " + name)

    def burst(self, name: str, count: int = 12) -> None:
        self.note("burst " + name + " x" + str(count))
        self.client.command("burst", name=name, count=count)
        deadline: float = time.monotonic() + 30
        last: Path = self.client.output / "screenshots" / (name + "-" + str(count - 1).zfill(2) + ".png")
        while time.monotonic() < deadline and not last.is_file():
            time.sleep(0.2)
        time.sleep(1.0)
        for index in range(count):
            frame: Path = self.client.output / "screenshots" / (name + "-" + str(index).zfill(2) + ".png")
            if frame.is_file():
                shutil.copy2(frame, self.frames / frame.name)

    def clip(self, name: str, seconds: float, fps: int = 60) -> None:
        """Continuous capture of the presented frame, downscaled, for flicker and animation checks."""
        self.note("clip start " + name)
        path: Path = self.client.output / (name + ".mp4")
        result: dict = self.client.command("capture", action="start", path=str(path), ffmpeg="/opt/homebrew/bin/ffmpeg",
                                           width=2560, height=1352, fps=fps)
        if not result.get("ok"):
            self.note("clip failed " + name + ": " + str(result.get("error")))
            return
        self.wait(seconds)
        self.client.command("capture", action="stop")
        self.note("clip stop " + name)
        deadline: float = time.monotonic() + 30
        while time.monotonic() < deadline and not path.is_file():
            time.sleep(0.2)
        time.sleep(1.0)
        if path.is_file():
            shutil.copy2(path, self.out / path.name)

    def chat_lines(self) -> list[str]:
        return [line for line in self.client.log.read_text(errors="replace").splitlines() if "[CHAT]" in line]

    def probe(self, label: str, condition: str) -> bool:
        """Runs an execute-if condition on the server and reads the answer back from the client chat log."""
        token: str = "PROBE_" + label + "_" + str(int(time.monotonic() * 1000))
        self.cmd("execute " + condition + " run say " + token)
        deadline: float = time.monotonic() + 5
        while time.monotonic() < deadline:
            if any(token in line for line in self.chat_lines()):
                self.note("probe " + label + " true")
                return True
            time.sleep(0.25)
        self.note("probe " + label + " false")
        return False

    def server_portals(self) -> list[dict]:
        """Every portal the integrated server holds: world key, id and aperture cells."""
        result: dict = self.client.command("server-portals")
        if not result.get("ok"):
            raise RuntimeError("server-portals failed: " + str(result.get("error")))
        return result["serverPortals"]

    def check_portals(self, expected: int, after: str) -> bool:
        """Records the session as void when a scripted block change removed a portal."""
        count: int = len(self.server_portals())
        if count >= expected:
            return True
        self.void.append(after + ": server portals " + str(count) + " of " + str(expected))
        self.note("SESSION VOID: " + self.void[-1])
        return False

    def tp(self, x: float, y: float, z: float, yaw: float = 0.0, pitch: float = 0.0) -> None:
        """Teleports within the player's current dimension; a bare console tp would move the player to the Overworld."""
        self.cmd("execute as " + PLAYER + " at @s run tp @s " + str(x) + " " + str(y) + " " + str(z) + " " + str(yaw) + " " + str(pitch))

    def look_at(self, x: float, y: float, z: float, ticks: int = 0) -> None:
        self.client.command("look-at", x=x, y=y, z=z, ticks=ticks)

    def state(self) -> dict:
        return self.client.state()


class PortalFrame:
    """Geometry of one vertical portal from its server aperture cells; offsets are along the normal toward a reference point."""

    def __init__(self, cells: list[list[int]], toward_x: float, toward_z: float) -> None:
        xs: list[int] = [cell[0] for cell in cells]
        zs: list[int] = [cell[2] for cell in cells]
        self.y: int = min(cell[1] for cell in cells)
        self.x_plane: bool = len(set(xs)) == 1
        if self.x_plane:
            self.plane: float = xs[0] + 0.5
            self.mid: float = (min(zs) + max(zs) + 1) / 2.0
            self.sign: float = 1.0 if toward_x >= self.plane else -1.0
        else:
            self.plane = zs[0] + 0.5
            self.mid = (min(xs) + max(xs) + 1) / 2.0
            self.sign = 1.0 if toward_z >= self.plane else -1.0

    def at(self, out: float, side: float) -> tuple[float, float]:
        """World x, z at distance out from the plane (positive toward the reference) and side along the plane from the middle."""
        if self.x_plane:
            return self.plane + self.sign * out, self.mid + side
        return self.mid + side, self.plane + self.sign * out

    def cell(self, out: int, side: int) -> tuple[int, int]:
        x, z = self.at(out, side)
        return int(x // 1), int(z // 1)

    def facing_yaw(self) -> float:
        """Yaw that looks from the reference side at the plane."""
        if self.x_plane:
            return 90.0 if self.sign > 0 else 270.0
        return 180.0 if self.sign > 0 else 0.0


def driver_source_sha256() -> str:
    """One hash over the driver's sources and build script, so a report names the driver code that ran."""
    root: Path = Path(__file__).resolve().parent
    digest = hashlib.sha256()
    for source in sorted([*(root / "java").rglob("*"), root / "build.sh"]):
        if source.is_file():
            digest.update(str(source.relative_to(root)).encode())
            digest.update(source.read_bytes())
    return digest.hexdigest()


def nearest_portal(portals: list[dict], world: str, x: float, z: float) -> dict | None:
    candidates: list[dict] = [portal for portal in portals if world in portal["world"] and portal["cells"]]
    if not candidates:
        return None
    return min(candidates, key=lambda portal: (portal["cells"][0][0] - x) ** 2 + (portal["cells"][0][2] - z) ** 2)


def wait_for(client: Client, predicate, timeout: float, what: str) -> dict:
    deadline: float = time.monotonic() + timeout
    state: dict = {}
    while time.monotonic() < deadline:
        state = client.check_hidden()
        if state.get("ok") is True and predicate(state):
            return state
        if "Disconnected" in str(state.get("screen")):
            raise RuntimeError("Disconnected while waiting for " + what + ": " + json.dumps(state)[:600])
        time.sleep(1)
    raise TimeoutError("Timed out waiting for " + what + "; last screen " + str(state.get("screen")))


def frame_obsidian(session: Session, x0: int, y0: int, z: int, width: int, height: int) -> None:
    """Obsidian frame in the plane z whose bottom row is y0; the interior (width x height) starts at y0 + 1."""
    session.cmd(f"fill {x0 - 1} {y0} {z} {x0 + width} {y0 + height + 1} {z} obsidian")
    session.cmd(f"fill {x0} {y0 + 1} {z} {x0 + width - 1} {y0 + height} {z} air")


def light_portal(session: Session, x0: int, y0: int, z: int, stand_z: int) -> None:
    session.cmd(f"give {PLAYER} fire_charge 16")
    session.tp(x0 + 0.5, y0 + 1, stand_z + 0.5, 180.0, 30.0)
    session.wait(1.0)
    session.look_at(x0 + 0.5, y0 + 1.0, z + 0.5)
    session.wait(0.5)
    select_item(session, "minecraft:fire_charge")
    session.client.command("click", key="use")
    session.wait(2.0)


def select_item(session: Session, item: str) -> None:
    state: dict = session.state()
    for entry in state.get("inventory", []):
        if entry.get("item") == item and entry.get("index", 99) < 9:
            session.client.command("slot", index=entry["index"])
            return
    session.note("item not on hotbar: " + item + " inventory=" + json.dumps(state.get("inventory"))[:300])


def setup_scene(session: Session, seed: int, on_lit: Callable[[], None] | None = None) -> dict:
    """Create the world, build the scene on real terrain and light the Nether portal the way a player does."""
    client: Client = session.client
    wait_for(client, lambda state: str(state.get("screen") or "").endswith("TitleScreen") or state.get("screen") is None, 600, "title screen")
    session.wait(5)
    result: dict = client.command("create-world", name="playtest", seed=seed)
    # World creation runs on the client thread and outlasts the bridge's fifteen second reply deadline.
    if not result.get("ok") and "fifteen seconds" not in str(result.get("error")):
        raise RuntimeError("create-world failed: " + str(result))
    wait_for(client, lambda state: state.get("connected") and state.get("screen") is None, 900, "world join")
    client.command("trace", action="start", name="session")
    for target in session.watch:
        owner, method = target.split("#", 1)
        session.note("probe watch " + str(client.command("probe", action="watch", method=method, **{"class": owner}).get("probe")))
    session.note("joined world; settling chunks")
    session.wait(25)
    state: dict = session.state()
    position: dict = state["position"]
    bx: int = int(position["x"] // 1)
    by: int = int(position["y"] // 1)
    bz: int = int(position["z"] // 1)
    session.base = (bx, by, bz)
    session.note(f"base {bx} {by} {bz}")
    session.cmd("gamerule advance_time false")
    session.cmd("gamerule advance_weather false")
    session.cmd("gamerule doDaylightCycle false")
    session.cmd("gamerule doWeatherCycle false")
    session.cmd("time set 6000")
    session.cmd("weather clear")
    # Flatten a pad on the real terrain and build the scene.
    session.cmd(f"fill {bx - 14} {by} {bz - 16} {bx + 14} {by + 12} {bz + 12} air")
    session.cmd(f"fill {bx - 14} {by - 3} {bz - 16} {bx + 14} {by - 2} {bz + 12} dirt")
    session.cmd(f"fill {bx - 14} {by - 1} {bz - 16} {bx + 14} {by - 1} {bz + 12} grass_block")
    session.cmd(f"fill {bx - 9} {by - 3} {bz - 5} {bx - 6} {by - 1} {bz - 2} water")
    session.cmd(f"fill {bx + 5} {by - 1} {bz - 5} {bx + 6} {by - 1} {bz - 4} lava")
    session.cmd(f"fill {bx - 12} {by} {bz - 12} {bx - 12} {by + 2} {bz - 4} glass")
    session.cmd(f"fill {bx - 13} {by} {bz + 2} {bx + 13} {by} {bz + 2} short_grass")
    session.cmd(f"setblock {bx - 1} {by} {bz - 3} campfire")
    session.cmd(f"setblock {bx - 3} {by} {bz - 5} torch")
    session.cmd(f"setblock {bx + 2} {by} {bz - 5} torch")
    session.cmd(f"setblock {bx + 3} {by} {bz - 1} chest")
    session.cmd(f"setblock {bx + 5} {by} {bz - 1} bell[attachment=floor]")
    session.cmd(f"summon cow {bx + 4} {by} {bz + 4}")
    session.cmd(f"summon pig {bx - 4} {by} {bz + 5}")
    session.cmd(f"summon sheep {bx + 7} {by} {bz + 6}")
    # Nether portal A: 2x3 interior, frame plane z = bz - 7.
    ax: int = bx - 1
    az: int = bz - 7
    frame_obsidian(session, ax, by - 1, az, 2, 3)
    session.cmd(f"summon item_frame {bx + 1} {by + 2} {az + 1} {{Facing:3b,Item:{{id:\"minecraft:diamond_sword\",count:1}}}}")
    session.wait(3)
    session.tp(bx + 0.5, by, bz + 4.5, 180.0, 0.0)
    session.look_at(ax + 1.0, by + 1.5, az + 0.5)
    session.wait(4)
    session.shot("A01-scene-before-portal")
    light_portal(session, ax, by - 1, az, az + 3)
    if on_lit is not None:
        on_lit()
    session.wait(12)
    state = session.state()
    session.note("after lighting: " + str(state.get("wormholes"))[:400])
    session.note("projection: " + json.dumps(state.get("wormholesProjection")))
    return {"bx": bx, "by": by, "bz": bz, "ax": ax, "az": az, "centre": (ax + 1.0, by + 1.5, az + 0.5)}


def run(session: Session, seed: int) -> None:
    client: Client = session.client
    scene: dict = setup_scene(session, seed)
    bx: int = scene["bx"]
    by: int = scene["by"]
    bz: int = scene["bz"]
    ax: int = scene["ax"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]
    state: dict = session.state()

    def view_from(name: str, x: float, z: float, y: float | None = None, burst: int = 0) -> None:
        session.tp(x, by if y is None else y, z, 180.0, 0.0)
        session.wait(0.5)
        session.look_at(*centre)
        session.wait(3)
        session.shot(name)
        if burst:
            session.burst(name + "-burst", burst)

    view_from("A02-front-5m", centre[0], az + 5.5, burst=12)
    view_from("A03-front-2m", centre[0], az + 2.5)
    view_from("A04-front-10m", centre[0], az + 10.5)
    view_from("A05-front-18m", centre[0], az + 18.5)
    view_from("A06-angle-left45-5m", centre[0] - 4.0, az + 4.5)
    view_from("A07-angle-right45-5m", centre[0] + 4.0, az + 4.5)
    view_from("A08-angle-left70-4m", centre[0] - 4.5, az + 2.0)
    view_from("A09-angle-right70-4m", centre[0] + 4.5, az + 2.0)
    view_from("A10-smoke-line", centre[0] - 1.6, az + 8.5, burst=16)
    view_from("A11-torch-close", bx + 2.5, az + 3.5, y=by + 0.0)
    # Cross into the Nether.
    session.tp(centre[0], by, az + 4.5, 180.0, 0.0)
    session.wait(1)
    session.look_at(centre[0], by + 1.6, az - 3.0)
    session.wait(1)
    session.note("crossing forward 1")
    client.command("keys", forward=True, leaseTicks=60)
    session.burst("A12-crossing-forward", 32)
    session.wait(3)
    client.command("release")
    state = session.state()
    session.note("after crossing dimension=" + str(state.get("dimension")) + " position=" + json.dumps(state.get("position")))
    session.wait(5)
    session.shot("A13-nether-arrival")
    nether: dict = state["position"]
    nx: float = nether["x"]
    ny: float = nether["y"]
    nz: float = nether["z"]
    session.client.command("look", yaw=(state.get("yaw", 0.0) + 180.0) % 360.0, pitch=0.0)
    session.wait(4)
    session.shot("A14-nether-look-back")
    session.burst("A14-nether-look-back-burst", 12)
    # Far-side props in the Nether next to the arrival point, then cross back and look at them through the portal.
    session.note("placing nether-side props")
    dim: str = "execute in minecraft:the_nether run "
    fx: int = int(nx // 1)
    fy: int = int(ny // 1)
    fz: int = int(nz // 1)
    session.cmd(dim + f"fill {fx - 4} {fy} {fz - 8} {fx + 4} {fy + 4} {fz + 8} air replace netherrack")
    session.cmd(dim + f"fill {fx - 4} {fy - 1} {fz - 8} {fx + 4} {fy - 1} {fz + 8} netherrack replace air")
    session.state()
    session.wait(2)
    session.note("cross back")
    yaw_back: float = session.state().get("yaw", 0.0)
    client.command("keys", forward=True, leaseTicks=60)
    session.burst("A15-crossing-back", 32)
    session.wait(3)
    client.command("release")
    state = session.state()
    session.note("after crossing back dimension=" + str(state.get("dimension")) + " position=" + json.dumps(state.get("position")))
    session.wait(3)
    session.shot("A16-overworld-after-return")
    view_from("A17-front-5m-again", centre[0], az + 5.5)
    # Place and break blocks on the far side that are visible through the portal.
    session.cmd(dim + f"fill {fx - 1} {fy} {fz - 3} {fx + 1} {fy + 2} {fz - 3} gold_block")
    session.cmd(dim + f"fill {fx - 1} {fy} {fz + 3} {fx + 1} {fy + 2} {fz + 3} gold_block")
    session.cmd(dim + f"setblock {fx} {fy} {fz - 2} campfire")
    session.cmd(dim + f"setblock {fx} {fy} {fz + 2} campfire")
    session.burst("A18-farside-place", 16)
    session.wait(3)
    session.shot("A19-farside-placed")
    session.cmd(dim + f"fill {fx - 1} {fy} {fz - 3} {fx + 1} {fy + 2} {fz - 3} air")
    session.cmd(dim + f"fill {fx - 1} {fy} {fz + 3} {fx + 1} {fy + 2} {fz + 3} air")
    session.burst("A20-farside-break", 16)
    session.wait(3)
    session.shot("A21-farside-broken")
    # Near-side block change in front of the portal.
    session.cmd(f"setblock {ax} {by} {az + 2} stone")
    session.burst("A22-nearside-place", 8)
    session.cmd(f"setblock {ax} {by} {az + 2} air")
    # Render distance.
    for distance in (8, 4, 19, 32, 19):
        client.command("option", renderDistance=distance)
        session.note("renderDistance " + str(distance))
        session.burst("A23-rd" + str(distance), 12)
        session.wait(6)
        session.shot("A24-rd" + str(distance) + "-settled")
    # Shader pack off and on.
    client.command("shader", enabled=False)
    session.note("shaders off")
    session.burst("A25-shaders-off", 12)
    session.wait(8)
    session.shot("A26-shaders-off-settled")
    client.command("shader", enabled=True)
    session.note("shaders on")
    session.burst("A27-shaders-on", 12)
    session.wait(15)
    session.shot("A28-shaders-on-settled")
    # Weather and time.
    for label, commands in (("sunset", ["time set 12500"]), ("night", ["time set 18000"]), ("rain-day", ["time set 6000", "weather rain"]),
                            ("thunder", ["weather thunder"]), ("clear-day", ["weather clear", "time set 6000"])):
        for command in commands:
            session.cmd(command)
        session.wait(6)
        session.shot("A29-" + label)
    # Third person.
    client.command("option", camera="THIRD_PERSON_BACK")
    session.wait(2)
    session.shot("A30-third-person-back")
    client.command("option", camera="THIRD_PERSON_FRONT")
    session.wait(2)
    session.shot("A31-third-person-front")
    client.command("option", camera="FIRST_PERSON")
    # Underwater, looking at the portal from inside the pool.
    session.tp(bx - 7.5, by - 2.6, bz - 3.0, 135.0, 0.0)
    session.wait(1)
    session.look_at(*centre)
    session.wait(4)
    session.shot("A32-underwater")
    # Window resize.
    view_from("A33-before-resize", centre[0], az + 6.5)
    client.command("fit-window", width=1600, height=900)
    session.burst("A34-resize-small", 12)
    session.wait(4)
    session.shot("A35-resized-small")
    client.command("fit-window", width=2560, height=1352)
    session.burst("A36-resize-back", 12)
    session.wait(4)
    session.shot("A37-resized-back")
    # Resource reload.
    client.command("reload")
    session.note("resource reload")
    session.burst("A38-reload", 16)
    session.wait(20)
    session.shot("A39-after-reload")
    client.command("trace", action="stop")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", type=Path)
    parser.add_argument("--name", required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--no-shaders", action="store_true")
    parser.add_argument("--seed", type=int, default=7203511)
    parser.add_argument("--keep", action="store_true")
    parser.add_argument("--metal", type=Path)
    parser.add_argument("--without", action="append", default=[], help="mod id to leave out of the copied mod list")
    parser.add_argument("--watch", action="append", default=[], help="Wormholes class#method written into the trace every frame; repeatable")
    parser.add_argument("--plan", choices=["tour", "crossing", "pack", "pack-tail", "pack-repro", "pack-clean", "inscene"], default="tour")
    args = parser.parse_args()
    if args.metal is not None:
        # Metal Shaders breaks Sodium, so the mods that need Sodium leave with it, as in a Metal instance.
        client = Client(args.name, args.jar.resolve() if args.jar is not None else None, 2560, 1352, False, [args.metal.resolve()], [],
                        frozenset({"sodium", "iris", "sodium-extra", "reeses-sodium-options", "betterblockentities", *args.without}))
    else:
        client = Client(args.name, args.jar.resolve() if args.jar is not None else None, 2560, 1352, not args.no_shaders, [], [],
                        frozenset(args.without))
    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / "setup.json").write_text(json.dumps({"jar": str(args.jar), "jarSha256": client.jar_sha256,
        "driverSha256": client.bridge_sha256, "driverSourceSha256": driver_source_sha256(), "checkout": str(Path(__file__).resolve().parents[3]),
        "deviations": client.deviations, "pid": client.process.pid}, indent=2) + "\n")
    session = Session(client, args.out)
    session.watch = args.watch
    failure: str | None = None
    try:
        client.wait_bridge()
        if args.plan == "crossing":
            from playtest_crossing import run_crossing
            run_crossing(session, args.seed)
        elif args.plan == "pack":
            from playtest_pack import run_pack
            run_pack(session, args.seed)
        elif args.plan == "pack-tail":
            from playtest_pack import run_pack_tail
            run_pack_tail(session, args.seed)
        elif args.plan == "pack-repro":
            from playtest_pack import run_pack_repro
            run_pack_repro(session, args.seed)
        elif args.plan == "pack-clean":
            from playtest_pack import run_pack_clean
            run_pack_clean(session, args.seed)
        elif args.plan == "inscene":
            from playtest_pack import run_inscene
            run_inscene(session, args.seed)
        else:
            run(session, args.seed)
    except (RuntimeError, TimeoutError, AssertionError, KeyError, OSError) as error:
        failure = repr(error)
        print("FAILED: " + failure, flush=True)
    finally:
        try:
            client.command("trace", action="stop")
        except OSError:
            pass
        client.stop()
        screenshots: Path = client.output / "screenshots"
        if screenshots.is_dir():
            shutil.copytree(screenshots, args.out / "frames", dirs_exist_ok=True)
        for clip in client.output.glob("*.mp4"):
            shutil.copy2(clip, args.out / clip.name)
        trace: Path = client.output / "session.trace"
        if trace.is_file():
            shutil.copy2(trace, args.out / "session.trace")
        shutil.copy2(client.log, args.out / "client.log")
        (args.out / "session.log").write_text("\n".join(session.log) + "\n" + ("FAILED " + failure + "\n" if failure else "")
                                              + "".join("SESSION VOID " + reason + "\n" for reason in session.void))
        if not args.keep:
            client.discard_game_copy()
    return 1 if failure else 0


if __name__ == "__main__":
    raise SystemExit(main())
