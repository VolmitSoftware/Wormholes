"""Pack-view plan: the tour with the driver's pack-view toggle on, pairing each view with direct sight of the same place."""
import json
import time

from playtest import Client
from playtest_session import Session, frame_obsidian, light_portal, select_item, setup_scene, PLAYER

NETHER: str = "execute in minecraft:the_nether run "
TIMES: tuple[tuple[str, list[str]], ...] = (("day", ["weather clear", "time set 6000"]), ("sunset", ["time set 12500"]),
                                            ("night", ["time set 18000"]), ("rain", ["time set 6000", "weather rain"]))


def pack_views(session: Session, on: bool | None) -> None:
    result: dict = session.client.command("pack-views", **({} if on is None else {"on": on}))
    session.note("pack-views " + str(on) + " -> " + str(result.get("packViews") if result.get("ok") else result.get("error")))


def capture(session: Session, name: str, action) -> None:
    client: Client = session.client
    client.command("capture", action="start", path=str(client.output / (name + ".mp4")), ffmpeg="/opt/homebrew/bin/ffmpeg",
                   width=2560, height=1352, fps=60)
    session.note("capture " + name)
    action()
    client.command("capture", action="stop")
    session.wait(2)


def cross(session: Session, name: str, dimension: str) -> dict:
    client: Client = session.client
    session.note("crossing " + name)
    client.command("keys", forward=True, leaseTicks=30)
    session.burst(name, 32)
    session.wait(2)
    client.command("release")
    state: dict = session.state()
    if state.get("dimension") != dimension:
        session.note("walk did not reach " + dimension + "; sprint")
        client.command("keys", forward=True, sprint=True, leaseTicks=30)
        session.wait(2)
        client.command("release")
        state = session.state()
    session.note("after " + name + " dimension=" + str(state.get("dimension")) + " position=" + json.dumps(state.get("position"))
                 + " yaw=" + str(state.get("yaw")))
    return state


def run_pack(session: Session, seed: int) -> None:
    client: Client = session.client
    pack_views(session, True)

    def first_appearance() -> None:
        session.burst("P01-first-appearance", 32)
        session.clip("P01-first-appearance-clip", 6)

    scene: dict = setup_scene(session, seed, on_lit=first_appearance)
    bx: int = scene["bx"]
    by: int = scene["by"]
    bz: int = scene["bz"]
    ax: int = scene["ax"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]
    pack_views(session, None)
    # Shadow casters: a roof wholly behind the exit plane of portal A and a pillar beside the region seen through it.
    session.cmd(f"fill {ax - 2} {by + 4} {az - 6} {ax + 3} {by + 4} {az - 1} stone")
    session.cmd(f"fill {bx + 6} {by} {bz - 1} {bx + 6} {by + 11} {bz - 1} stone")

    def view_from(name: str, x: float, z: float, burst: int = 0) -> None:
        session.tp(x, by, z, 180.0, 0.0)
        session.wait(0.5)
        session.look_at(*centre)
        session.wait(3)
        session.shot(name)
        if burst:
            session.burst(name + "-burst", burst)

    view_from("P02-nether-view-5m", centre[0], az + 5.5, burst=12)
    view_from("P03-nether-view-2m", centre[0], az + 2.5)
    view_from("P04-nether-view-10m", centre[0], az + 10.5)
    view_from("P05-nether-view-smoke-line", centre[0] - 1.6, az + 8.5, burst=12)
    view_from("P06-nether-view-left45", centre[0] - 4.0, az + 4.5)
    session.tp(centre[0], by, az + 4.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(*centre)
    session.wait(2)

    def turn() -> None:
        session.look_at(centre[0] - 3.0, centre[1], centre[2], ticks=40)
        session.wait(2.2)
        session.look_at(centre[0] + 3.0, centre[1], centre[2], ticks=80)
        session.wait(4.2)
        session.look_at(*centre, ticks=40)
        session.wait(2.2)

    capture(session, "P07-turn-clip", turn)
    view_from("P08-pack-views-off-5m", centre[0], az + 5.5)
    pack_views(session, False)
    session.wait(3)
    session.shot("P08-pack-views-off-5m-plain")
    pack_views(session, True)
    session.burst("P09-plain-to-shaded", 32)
    session.wait(3)
    session.shot("P10-pack-views-on-again")

    # Three more portals in the same plane, lit the way a player does.
    for x0 in (ax - 6, ax + 6, ax + 12):
        frame_obsidian(session, x0, by - 1, az, 2, 3)
        light_portal(session, x0, by - 1, az, az + 3)
        session.wait(4)
    pack_views(session, None)
    session.tp(bx + 3.5, by, az + 14.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(bx + 3.5, by + 1.5, az + 0.5)
    session.wait(5)
    session.shot("P11-four-portals-14m")
    session.burst("P11-four-portals-14m-burst", 12)
    session.tp(bx - 9.5, by, az + 6.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(bx + 3.5, by + 1.5, az + 0.5)
    session.wait(4)
    session.shot("P12-four-portals-oblique")

    # End portal: eleven filled frames placed, the last eye inserted by the player.
    ex: int = bx + 8
    ez: int = bz - 14
    session.cmd(f"fill {ex - 2} {by - 1} {ez - 2} {ex + 4} {by - 1} {ez + 4} stone_bricks")
    for dx in range(3):
        session.cmd(f"setblock {ex + dx} {by} {ez - 1} end_portal_frame[facing=south,eye=true]")
        session.cmd(f"setblock {ex - 1} {by} {ez + dx} end_portal_frame[facing=east,eye=true]")
        session.cmd(f"setblock {ex + 3} {by} {ez + dx} end_portal_frame[facing=west,eye=true]")
        eye: str = "false" if dx == 1 else "true"
        session.cmd(f"setblock {ex + dx} {by} {ez + 3} end_portal_frame[facing=north,eye={eye}]")
    session.cmd(f"give {PLAYER} ender_eye 4")
    session.tp(ex + 1.5, by, ez + 5.5, 180.0, 30.0)
    session.wait(1)
    session.look_at(ex + 1.5, by + 0.8, ez + 3.5)
    session.wait(0.5)
    select_item(session, "minecraft:ender_eye")
    client.command("click", key="use")
    session.burst("P13-end-first-appearance", 32)
    session.wait(10)
    pack_views(session, None)
    session.tp(ex + 1.5, by, ez + 6.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(ex + 1.5, by, ez + 1.5)
    session.wait(4)
    session.shot("P14-end-view-5m")
    session.burst("P14-end-view-5m-burst", 12)
    session.tp(ex + 1.5, by + 1, ez + 4.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(ex + 1.5, by, ez + 1.5)
    session.wait(4)
    session.shot("P15-end-view-edge-steep")

    # Into the Nether, then direct sight of what the view showed.
    session.tp(centre[0], by, az + 2.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(centre[0], by + 1.6, az - 4.0)
    session.wait(2)
    state: dict = cross(session, "P16-cross-forward", "minecraft:the_nether")
    if state.get("dimension") != "minecraft:the_nether":
        client.command("trace", action="stop")
        return
    nether: dict = state["position"]
    fx: int = int(nether["x"] // 1)
    fy: int = int(nether["y"] // 1)
    fz: int = int(nether["z"] // 1)
    yaw: float = state.get("yaw", 180.0)
    session.wait(4)
    session.shot("P17-nether-direct-forward-before-props")
    session.cmd(NETHER + f"fill {fx - 6} {fy} {fz - 12} {fx + 6} {fy + 5} {fz + 1} air replace #minecraft:base_stone_nether")
    session.cmd(NETHER + f"fill {fx - 6} {fy} {fz - 12} {fx + 6} {fy + 5} {fz + 1} air replace minecraft:netherrack")
    session.cmd(NETHER + f"fill {fx - 6} {fy - 1} {fz - 12} {fx + 6} {fy - 1} {fz + 1} netherrack replace air")
    session.cmd(NETHER + f"fill {fx - 6} {fy - 1} {fz - 12} {fx + 6} {fy - 1} {fz + 1} netherrack replace lava")
    for dx, dz, block in ((1, -3, "campfire"), (-2, -3, "chest"), (2, -4, "torch"), (-3, -5, "lava"), (0, -6, "glowstone"),
                          (3, -7, "glass"), (3, -6, "glass"), (-1, -4, "soul_campfire")):
        session.cmd(NETHER + f"setblock {fx + dx} {fy} {fz + dz} {block}")
    session.cmd(NETHER + f"setblock {fx - 4} {fy - 1} {fz - 7} water")
    session.cmd(NETHER + f"summon pig {fx - 2} {fy} {fz - 5}")
    # Second Nether portal ahead of the arrival: seen from the Overworld it is a portal inside portal A's view.
    session.cmd(NETHER + f"fill {fx - 2} {fy - 1} {fz - 10} {fx + 1} {fy + 3} {fz - 10} obsidian")
    session.cmd(NETHER + f"fill {fx - 1} {fy} {fz - 10} {fx} {fy + 2} {fz - 10} air")
    session.cmd(f"give {PLAYER} fire_charge 4")
    session.tp(fx - 0.0, fy, fz - 7.5, 180.0, 30.0)
    session.wait(1)
    session.look_at(fx - 0.5, fy, fz - 9.5)
    session.wait(0.5)
    select_item(session, "minecraft:fire_charge")
    client.command("click", key="use")
    session.wait(8)
    session.tp(nether["x"], fy, nether["z"], yaw, 0.0)
    session.wait(4)
    session.shot("P18-nether-direct-forward")
    session.burst("P18-nether-direct-forward-burst", 12)
    client.command("look", yaw=(yaw + 180.0) % 360.0, pitch=0.0)
    for label, commands in TIMES:
        for command in commands:
            session.cmd(command)
        session.wait(6)
        session.shot("P19-overworld-view-from-nether-" + label)
    session.cmd("weather clear")
    session.cmd("time set 6000")
    session.wait(4)
    session.burst("P19-overworld-view-from-nether-day-burst", 12)
    state = cross(session, "P20-cross-back", "minecraft:overworld")
    if state.get("dimension") != "minecraft:overworld":
        client.command("trace", action="stop")
        return
    session.wait(4)

    # Direct sight of the Overworld scene from in front of portal A, facing away from it, per time of day.
    for label, commands in TIMES:
        for command in commands:
            session.cmd(command)
        session.tp(centre[0], by, az + 1.5, 0.0, 0.0)
        session.wait(6)
        session.shot("P21-overworld-direct-" + label)
        view_from("P22-nether-view-5m-" + label, centre[0], az + 5.5)
    session.cmd("weather clear")
    session.cmd("time set 6000")
    view_from("P23-portal-in-portal-10m", centre[0], az + 10.5, burst=12)
    view_from("P24-portal-in-portal-4m", centre[0], az + 4.5)
    for distance in (8, 19):
        client.command("option", renderDistance=distance)
        session.note("renderDistance " + str(distance))
        session.burst("P25-rd" + str(distance), 12)
        session.wait(8)
        session.shot("P25-rd" + str(distance) + "-settled")
    client.command("shader", enabled=False)
    session.note("shaders off")
    session.burst("P26-shaders-off", 12)
    session.wait(8)
    session.shot("P26-shaders-off-settled")
    client.command("shader", enabled=True)
    session.note("shaders on")
    session.burst("P27-shaders-on", 16)
    session.wait(30)
    pack_views(session, None)
    session.shot("P27-shaders-on-settled")
    client.command("trace", action="stop")


def find_exit_portal(session: Session, x: float, y: float, z: float) -> tuple[float, float, float, float] | None:
    """Finds the Nether portal frame next to an arrival point from its obsidian pillars; returns centre x, z and the normal toward the arrival."""
    ax: int = int(x // 1)
    ay: int = int(y // 1)
    az: int = int(z // 1)
    stamp: str = str(int(time.monotonic() * 1000))
    for dx in range(-4, 5):
        for dz in range(-4, 5):
            token: str = "OBS_" + stamp + "_" + str(dx) + "_" + str(dz)
            session.client.command("server-command", command=NETHER + "execute if block " + str(ax + dx) + " " + str(ay + 1) + " "
                                   + str(az + dz) + " minecraft:obsidian run say " + token)
    session.wait(3)
    found: list[tuple[int, int]] = []
    for line in session.chat_lines():
        if "OBS_" + stamp + "_" in line:
            parts: list[str] = line.split("OBS_" + stamp + "_")[1].split()[0].split("_")
            found.append((ax + int(parts[0]), az + int(parts[1])))
    session.note("obsidian at y+1 near arrival: " + json.dumps(found))
    if len(found) < 2:
        return None
    xs: list[int] = [cell[0] for cell in found]
    zs: list[int] = [cell[1] for cell in found]
    if max(xs) - min(xs) >= max(zs) - min(zs):
        cx: float = (min(xs) + max(xs) + 1) / 2.0
        cz: float = sum(zs) / len(zs) + 0.5
        normal: tuple[float, float] = (0.0, 1.0 if z >= cz else -1.0)
    else:
        cx = sum(xs) / len(xs) + 0.5
        cz = (min(zs) + max(zs) + 1) / 2.0
        normal = (1.0 if x >= cx else -1.0, 0.0)
    return cx, cz, normal[0], normal[1]


def run_pack_tail(session: Session, seed: int) -> None:
    """Second half of the pack tour: time of day both ways, shadows, portal in portal, crossing both ways, RD and pack toggles."""
    client: Client = session.client
    pack_views(session, True)
    scene: dict = setup_scene(session, seed)
    bx: int = scene["bx"]
    by: int = scene["by"]
    bz: int = scene["bz"]
    ax: int = scene["ax"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]
    pack_views(session, None)
    session.cmd(f"fill {ax - 2} {by + 4} {az - 6} {ax + 3} {by + 4} {az - 1} stone")
    session.cmd(f"fill {bx + 6} {by} {bz - 1} {bx + 6} {by + 11} {bz - 1} stone")
    # Portal E faces portal A across the scene, so from the Nether it is a portal inside A's view.
    ex: int = ax + 4
    ez: int = az + 9
    frame_obsidian(session, ex, by - 1, ez, 2, 3)
    session.cmd(f"give {PLAYER} fire_charge 4")
    session.tp(ex + 0.5, by, ez - 2.5, 0.0, 30.0)
    session.wait(1)
    session.look_at(ex + 0.5, by, ez + 0.5)
    session.wait(0.5)
    select_item(session, "minecraft:fire_charge")
    client.command("click", key="use")
    session.wait(10)

    def view_from(name: str, x: float, z: float, burst: int = 0) -> None:
        session.tp(x, by, z, 180.0, 0.0)
        session.wait(0.5)
        session.look_at(*centre)
        session.wait(4)
        session.shot(name)
        if burst:
            session.burst(name + "-burst", burst)

    for label, commands in TIMES + (("morning", ["weather clear", "time set 1000"]),):
        for command in commands:
            session.cmd(command)
        session.tp(centre[0], by, az + 1.5, 0.0, 0.0)
        session.wait(6)
        session.shot("P21-overworld-direct-" + label)
        view_from("P22-nether-view-5m-" + label, centre[0], az + 5.5)
    session.cmd("weather clear")
    session.cmd("time set 6000")
    session.tp(ex + 1.0, by, ez - 6.5, 0.0, 0.0)
    session.wait(0.5)
    session.look_at(ex + 1.0, by + 1.5, ez + 0.5)
    session.wait(4)
    session.shot("P23-portal-e-direct-6m")

    # Into the Nether with a short walk so the arrival sits just past the exit portal.
    session.tp(centre[0], by, az + 1.8, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(centre[0], by + 1.6, az - 4.0)
    session.wait(3)
    state: dict = cross(session, "P24-cross-forward", "minecraft:the_nether")
    if state.get("dimension") != "minecraft:the_nether":
        client.command("trace", action="stop")
        return
    arrival: dict = state["position"]
    fy: int = int(arrival["y"] // 1)
    yaw: float = state.get("yaw", 180.0)
    session.wait(3)
    session.shot("P25-nether-direct-forward")
    portal: tuple[float, float, float, float] | None = find_exit_portal(session, arrival["x"], arrival["y"], arrival["z"])
    if portal is None:
        session.note("exit portal not found near arrival")
        client.command("trace", action="stop")
        return
    cx, cz, nx, nz = portal
    session.note(f"exit portal centre {cx} {cz} normal {nx} {nz}")
    session.cmd(NETHER + f"fill {int(cx) - 6} {fy} {int(cz) - 6} {int(cx) + 6} {fy + 6} {int(cz) + 6} air replace lava")
    session.cmd(NETHER + f"fill {int(cx) - 6} {fy - 1} {int(cz) - 6} {int(cx) + 6} {fy - 1} {int(cz) + 6} netherrack replace lava")
    session.cmd(NETHER + f"fill {int(cx) - 6} {fy - 1} {int(cz) - 6} {int(cx) + 6} {fy - 1} {int(cz) + 6} netherrack replace air")
    look_yaw: float = {(0.0, 1.0): 180.0, (0.0, -1.0): 0.0, (1.0, 0.0): 90.0, (-1.0, 0.0): 270.0}[(nx, nz)]

    def face_exit(name: str, distance: float, burst: int = 0) -> None:
        session.tp(cx + nx * distance, fy, cz + nz * distance, look_yaw, 0.0)
        session.wait(0.5)
        session.look_at(cx, fy + 1.5, cz)
        session.wait(4)
        session.shot(name)
        if burst:
            session.burst(name + "-burst", burst)

    for label, commands in TIMES + (("morning", ["weather clear", "time set 1000"]),):
        for command in commands:
            session.cmd(command)
        session.wait(3)
        face_exit("P26-overworld-view-from-nether-2m-" + label, 2.0)
    session.cmd("time set 6000")
    face_exit("P27-overworld-view-from-nether-6m", 6.0, burst=12)
    face_exit("P28-overworld-view-from-nether-1m", 1.0)

    def turn() -> None:
        session.look_at(cx + nz * 3.0, fy + 1.5, cz + nx * 3.0, ticks=40)
        session.wait(2.2)
        session.look_at(cx - nz * 3.0, fy + 1.5, cz - nx * 3.0, ticks=80)
        session.wait(4.2)
        session.look_at(cx, fy + 1.5, cz, ticks=40)
        session.wait(2.2)

    face_exit("P29-turn-start", 4.0)
    capture(session, "P29-turn-from-nether-clip", turn)
    face_exit("P30-before-cross-back", 2.0)
    state = cross(session, "P30-cross-back", "minecraft:overworld")
    if state.get("dimension") != "minecraft:overworld":
        client.command("trace", action="stop")
        return
    session.wait(4)
    session.shot("P31-overworld-after-return")
    view_from("P32-nether-view-5m-after-return", centre[0], az + 5.5, burst=12)
    for distance in (8, 19):
        client.command("option", renderDistance=distance)
        session.note("renderDistance " + str(distance))
        session.burst("P33-rd" + str(distance), 12)
        session.wait(8)
        session.shot("P33-rd" + str(distance) + "-settled")
    client.command("shader", enabled=False)
    session.note("shaders off")
    session.burst("P34-shaders-off", 12)
    session.wait(8)
    session.shot("P34-shaders-off-settled")
    client.command("shader", enabled=True)
    session.note("shaders on")
    session.burst("P35-shaders-on", 16)
    session.wait(30)
    pack_views(session, None)
    session.shot("P35-shaders-on-settled")
    client.command("trace", action="stop")


def run_pack_repro(session: Session, seed: int) -> None:
    """Short reproduction of the see-through pack view at 5 m: settle, teleport, turn, toggle, RD change, all with bursts."""
    client: Client = session.client
    pack_views(session, True)
    scene: dict = setup_scene(session, seed)
    by: int = scene["by"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]
    pack_views(session, None)

    def pose(name: str, z: float, settle: float, burst: int) -> None:
        session.tp(centre[0], by, z, 180.0, 0.0)
        session.wait(0.5)
        session.look_at(*centre)
        session.wait(settle)
        session.shot(name)
        session.burst(name + "-burst", burst)

    pose("R01-settled-3m", az + 3.0, 10.0, 32)
    pose("R02-tp-to-5m", az + 5.5, 0.5, 64)
    session.shot("R03-5m-after-burst")
    session.burst("R03-5m-still", 64)
    session.clip("R04-5m-still-clip", 10)

    def turn() -> None:
        session.look_at(centre[0] - 3.0, centre[1], centre[2], ticks=40)
        session.wait(2.2)
        session.look_at(centre[0] + 3.0, centre[1], centre[2], ticks=80)
        session.wait(4.2)
        session.look_at(*centre, ticks=40)
        session.wait(2.2)

    session.burst("R05-turn", 64)
    capture(session, "R05-turn-clip", turn)
    pack_views(session, False)
    session.wait(3)
    session.shot("R06-pack-off")
    pack_views(session, True)
    session.burst("R07-pack-on", 64)
    session.wait(5)
    session.shot("R08-pack-on-5s")
    client.command("option", renderDistance=8)
    session.burst("R09-rd8", 64)
    session.wait(8)
    client.command("option", renderDistance=19)
    session.burst("R10-rd19", 64)
    session.wait(8)
    session.shot("R11-rd19-settled")
    pack_views(session, None)
    client.command("trace", action="stop")


def run_pack_clean(session: Session, seed: int) -> None:
    """R03 and R07 of pack-repro with no particle source in front of the frame: campfire out, torches and the lava pool gone."""
    pack_views(session, True)
    scene: dict = setup_scene(session, seed)
    bx: int = scene["bx"]
    by: int = scene["by"]
    bz: int = scene["bz"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]
    session.cmd(f"setblock {bx - 1} {by} {bz - 3} campfire[lit=false]")
    session.cmd(f"setblock {bx - 3} {by} {bz - 5} air")
    session.cmd(f"setblock {bx + 2} {by} {bz - 5} air")
    session.cmd(f"fill {bx + 5} {by - 1} {bz - 5} {bx + 6} {by - 1} {bz - 4} grass_block")
    session.cmd("kill @e[type=item]")
    session.note("particle sources removed: campfire unlit, both torches and the lava pool gone")
    pack_views(session, None)
    session.tp(centre[0], by, az + 5.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(*centre)
    session.wait(10)
    session.shot("C03-5m-settled")
    session.burst("C03-5m-still", 64)
    pack_views(session, False)
    session.wait(3)
    session.shot("C06-pack-off")
    pack_views(session, True)
    session.burst("C07-pack-on", 64)
    session.wait(5)
    session.shot("C08-pack-on-5s")
    session.burst("C08-pack-on-5s", 64)
    pack_views(session, None)
    session.client.command("trace", action="stop")


def run_inscene(session: Session, seed: int) -> None:
    """Views inside the pack scene: plain view against the shaded scene, translucent things in front of the frame, sideways walk past it."""
    client: Client = session.client
    scene: dict = setup_scene(session, seed)
    by: int = scene["by"]
    ax: int = scene["ax"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]

    def pose(name: str, x: float, z: float, burst: int = 16) -> None:
        session.tp(x, by, z, 180.0, 0.0)
        session.wait(0.5)
        session.look_at(*centre)
        session.wait(5)
        session.shot(name)
        if burst:
            session.burst(name + "-burst", burst)

    for label, commands in TIMES:
        for command in commands:
            session.cmd(command)
        pose("I01-front-5m-" + label, centre[0], az + 5.5)
        pose("I02-front-2m-" + label, centre[0], az + 2.5, burst=0)
    session.cmd("weather clear")
    session.cmd("time set 6000")
    # Translucent and particle sources between the player and the frame.
    session.cmd(f"setblock {ax} {by} {az + 2} glass")
    session.cmd(f"setblock {ax + 1} {by + 1} {az + 2} light_blue_stained_glass")
    session.cmd(f"setblock {ax + 1} {by} {az + 3} campfire")
    session.cmd(f"fill {ax - 1} {by - 1} {az + 4} {ax + 2} {by - 1} {az + 4} water")
    pose("I03-translucents-5m", centre[0], az + 6.5, burst=32)
    pose("I04-translucents-3m-left", centre[0] - 1.2, az + 5.0, burst=16)
    session.clip("I05-translucents-clip", 6)
    session.cmd(f"fill {ax - 1} {by} {az + 2} {ax + 2} {by + 2} {az + 3} air")
    session.cmd(f"fill {ax - 1} {by - 1} {az + 4} {ax + 2} {by - 1} {az + 4} grass_block")
    # Sideways walk past the frame with the destination's distant terrain behind the exit.
    session.tp(centre[0] + 4.0, by, az + 4.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(centre[0], centre[1], centre[2] - 8.0)
    session.wait(4)

    def strafe() -> None:
        client.command("keys", left=True, leaseTicks=110)
        session.wait(5.5)
        client.command("release")

    capture(session, "I06-strafe-past-clip", strafe)
    session.burst("I07-after-strafe", 16)
    client.command("trace", action="stop")
