"""Crossing plan: flicker clips at fixed poses, a player-like walk through the portal both ways and far-side props seen through it."""
import json
from pathlib import Path
import shutil

from playtest import Client
from playtest_session import PortalFrame, Session, nearest_portal, setup_scene

NETHER: str = "execute in minecraft:the_nether run "


def walk(session: Session, name: str, seconds: float, jump: bool = False) -> dict:
    client: Client = session.client
    client.command("capture", action="start", path=str(client.output / (name + ".mp4")), ffmpeg="/opt/homebrew/bin/ffmpeg",
                   width=2560, height=1352, fps=60)
    session.note("walk " + name)
    client.command("keys", forward=True, jump=jump, leaseTicks=int(seconds * 20) + 10)
    session.wait(seconds)
    client.command("release")
    client.command("capture", action="stop")
    state: dict = session.state()
    session.note("after " + name + " dimension=" + str(state.get("dimension")) + " position=" + json.dumps(state.get("position")))
    return state


def run_crossing(session: Session, seed: int) -> None:
    client: Client = session.client
    scene: dict = setup_scene(session, seed)
    by: int = scene["by"]
    ax: int = scene["ax"]
    az: int = scene["az"]
    centre: tuple[float, float, float] = scene["centre"]
    for dx in (0, 1):
        for dy in (0, 1, 2):
            cell: str = f"{ax + dx} {by + dy} {az}"
            session.probe(f"cell_{dx}_{dy}_air", "if block " + cell + " minecraft:air")
            session.probe(f"cell_{dx}_{dy}_nether_portal", "if block " + cell + " minecraft:nether_portal")

    def pose(name: str, x: float, z: float, seconds: float = 8.0) -> None:
        session.tp(x, by, z, 180.0, 0.0)
        session.wait(0.5)
        session.look_at(*centre)
        session.wait(2)
        session.shot(name)
        session.clip(name + "-clip", seconds)

    pose("B01-still-5m", centre[0], az + 5.5)
    pose("B02-still-smoke-line", centre[0] - 1.6, az + 8.5)
    pose("B03-still-2m", centre[0], az + 2.5)
    session.tp(centre[0], by, az + 6.5, 180.0, 0.0)
    session.wait(1)
    session.look_at(centre[0], by + 1.6, az - 4.0)
    session.wait(1)
    state: dict = walk(session, "B04-walk-in", 5)
    if state.get("dimension") != "minecraft:the_nether":
        session.note("walk did not cross; trying sprint and jump")
        client.command("keys", forward=True, sprint=True, jump=True, leaseTicks=60)
        session.wait(3)
        client.command("release")
        state = session.state()
        session.note("after sprint-jump dimension=" + str(state.get("dimension")) + " position=" + json.dumps(state.get("position")))
    session.shot("B05-after-walk")
    if state.get("dimension") != "minecraft:the_nether":
        session.note("still not crossed; teleporting into the aperture plane")
        session.tp(centre[0], by, az + 0.5, 180.0, 0.0)
        session.wait(4)
        state = session.state()
        session.note("after tp into plane dimension=" + str(state.get("dimension")) + " position=" + json.dumps(state.get("position")))
        session.shot("B06-after-tp-into-plane")
    if state.get("dimension") != "minecraft:the_nether":
        return
    nether: dict = state["position"]
    yaw: float = state.get("yaw", 0.0)
    session.wait(4)
    session.shot("B07-nether-arrival")
    client.command("look", yaw=(yaw + 180.0) % 360.0, pitch=0.0)
    session.wait(4)
    session.shot("B08-nether-look-back")
    session.clip("B08-nether-look-back-clip", 8)
    portals: list[dict] = session.server_portals()
    exit_portal: dict | None = nearest_portal(portals, "nether", nether["x"], nether["z"])
    if exit_portal is None or len(portals) < 2:
        session.void.append("server holds " + str(len(portals)) + " portals after crossing")
        session.note("SESSION VOID: " + session.void[-1])
        return
    # Every scripted block sits at least 2 blocks off the exit portal plane and outside its frame.
    frame: PortalFrame = PortalFrame(exit_portal["cells"], nether["x"], nether["z"])
    fy: int = frame.y
    session.note(f"nether exit portal {exit_portal['id']} plane {frame.plane} x_plane {frame.x_plane} base y {fy} arrival sign {frame.sign}")
    near_x, near_z = frame.cell(2, -5)
    far_x, far_z = frame.cell(7, 5)
    box: str = f"{min(near_x, far_x)} {{y0}} {min(near_z, far_z)} {max(near_x, far_x)} {{y1}} {max(near_z, far_z)}"
    session.cmd(NETHER + "fill " + box.format(y0=fy, y1=fy + 4) + " air replace #minecraft:base_stone_nether")
    session.cmd(NETHER + "fill " + box.format(y0=fy, y1=fy + 4) + " air replace minecraft:netherrack")
    session.cmd(NETHER + "fill " + box.format(y0=fy - 1, y1=fy - 1) + " netherrack replace air")
    session.cmd(NETHER + "fill " + box.format(y0=fy - 1, y1=fy - 1) + " netherrack replace lava")
    session.wait(2)
    if not session.check_portals(2, "nether clearing fills"):
        return
    # Props stand on the arrival side so the Overworld side sees them through the view.
    for out, side, block in ((3, 1, "campfire"), (3, -2, "chest"), (4, 2, "bell[attachment=floor]"), (5, -3, "lava"), (6, 0, "glowstone")):
        prop_x, prop_z = frame.cell(out, side)
        session.cmd(NETHER + f"setblock {prop_x} {fy} {prop_z} {block}")
    for side, mob in ((2, "cow"), (-2, "pig")):
        mob_x, mob_z = frame.at(5, side)
        session.cmd(NETHER + f"summon {mob} {mob_x} {fy} {mob_z}")
    session.wait(3)
    if not session.check_portals(2, "nether props"):
        return
    session.shot("B09-nether-props-direct")
    pose_x, pose_z = frame.at(2.5, 0)
    session.tp(pose_x, fy, pose_z, frame.facing_yaw(), 0.0)
    session.wait(2)
    session.shot("B10-nether-facing-portal")
    session.clip("B10-nether-facing-portal-clip", 6)
    state = walk(session, "B11-walk-back", 5)
    if state.get("dimension") != "minecraft:overworld":
        return
    pose("B12-far-props-through-view-5m", centre[0], az + 5.5, seconds=10.0)
    pose("B13-far-props-through-view-2m", centre[0], az + 2.0, seconds=6.0)
    session.tp(centre[0], by, az + 4.5, 180.0, 0.0)
    session.wait(0.5)
    session.look_at(*centre)
    session.wait(2)
    client.command("capture", action="start", path=str(client.output / "B14-farside-place-break.mp4"), ffmpeg="/opt/homebrew/bin/ffmpeg",
                   width=2560, height=1352, fps=60)
    session.wait(1)
    walls: list[str] = []
    for out in (3, -3):
        left_x, left_z = frame.cell(out, -1)
        right_x, right_z = frame.cell(out, 1)
        walls.append(f"{left_x} {fy} {left_z} {right_x} {fy + 2} {right_z}")
    session.note("far side gold walls placed")
    for wall in walls:
        session.cmd(NETHER + "fill " + wall + " gold_block")
    session.wait(3)
    session.check_portals(2, "far side gold walls placed")
    session.note("far side gold walls removed")
    for wall in walls:
        session.cmd(NETHER + "fill " + wall + " air")
    session.check_portals(2, "far side gold walls removed")
    session.wait(3)
    client.command("capture", action="stop")
    session.wait(2)
    pose("B15-still-smoke-line-late", centre[0] - 1.6, az + 8.5)
    pose("B16-still-5m-late", centre[0], az + 5.5, seconds=10.0)
    for name in ("B04-walk-in.mp4", "B11-walk-back.mp4", "B14-farside-place-break.mp4"):
        source: Path = client.output / name
        if source.is_file():
            shutil.copy2(source, session.out / name)
