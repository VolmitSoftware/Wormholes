# Wormholes

Portal projection, traversal, dimensional doors, and cross-server gateways for Bukkit, Fabric, Forge, and NeoForge.

The central [Wormholes manual](https://github.com/VolmitSoftware/docs/blob/master/wormholes/00-overview.md) covers [installation and builds](https://github.com/VolmitSoftware/docs/blob/master/wormholes/01-installation-configuration.md), [commands](https://github.com/VolmitSoftware/docs/blob/master/wormholes/09-commands-permissions.md), and [integration APIs](https://github.com/VolmitSoftware/docs/blob/master/wormholes/20-api-getting-started.md).

The projection library lives in the [Optics](https://github.com/VolmitSoftware/Optics) submodule at `optics/`; clone with `git clone --recurse-submodules` or run `git submodule update --init` in an existing checkout. A `VolmLib` checkout beside this folder is used when its `volmLibVersion` is the same as in `gradle.properties` here; another version stops the build. `-PuseLocalVolmLib=false` takes the published VolmLib.

Build the Bukkit distribution (which also runs on Velocity and BungeeCord), API and every declared Fabric, Forge and NeoForge target with Java 25 and `./gradlew buildAll`. Artifacts stay in the producing module's `build/` directory. Use `./gradlew buildModdedVersions` for the mod matrix or `./gradlew checkAll` for every Bukkit, core, Optics, proxy and mod check. `buildFabric`, `buildForge` and `buildNeoforge` select the `minecraftVersion` Gradle property. Multiplexor reads `gradle/multiplexor.gradle` to build targets in separate source sandboxes and deliver selected artifacts to configured destinations.

## Portal skins

Look at a nearby portal with a block in your **offhand** and run `/wh skin`.
This copies the block type without consuming it. The main hand is ignored.
Run `/wh skin clear` to restore the projection. Both commands require
`wormholes.admin` and permission to manage the portal.

Right-clicking with a block no longer changes the skin. Sneak and right-click
the frame with an empty main hand to open the portal menu.

## Moving a portal

Use a matching modded client and server with ClientView mesh rendering enabled.
Hold the wand from `/wh wand`, aim at the opening of a player-built linked
portal or mirror within 16 blocks, then sneak and right-click. You need
permission to manage the portal and place it at the destination. Only one
player can hold a given portal at a time.

| While holding | Action |
| --- | --- |
| Look around or walk | Move the grabbed point with your crosshair while the opening faces you |
| Scroll | Change distance by half a block per step |
| Alt + scroll | Turn left or right |
| Shift + scroll | Roll clockwise or counterclockwise |
| Alt + Shift + scroll | Tilt up or down |
| Ctrl + scroll | Resize proportionally |
| Tap Shift | Snap the current rotation to the nearest wall, floor or ceiling and align to the grid once |
| Double-tap Shift | Lock or unlock snapping while moving |
| Right-click | Release and save |
| Left-click | Cancel and restore the previous placement |

The outline marks the top edge with a small notch. Cyan means free movement
and gold means snap lock. Rotations use 5° steps when free and 90° steps
when locked. A Shift scroll does not count as a tap. Right-click saves the
preview regardless of whether you are sneaking.

Odd block spans centre on a block and even spans centre on a seam. Depth
and fractional spans snap to the nearest half block. Snapping preserves size.

On servers with the older controls, hold sneak to snap, use Shift + scroll
to resize, and Alt + Ctrl + scroll to roll. Keep sneak held when saving a
snapped placement.

Switching away from the wand,
disconnecting or losing placement permission cancels the move. The original
blocks stay in place. Configured Nexus redstone controls keep their block
offset from the portal centre and move when you release it.

In `config/wormholes-client.toml`, set `portal-open-animation` to `tear`
(the default), `singularity`, `iris`, `rotate`, `particles` or `off`.
Set `portal-dissolve-on-close = false` to disable the closing particles.
These effects follow the start and end of the client's view stream, so
walking out of range and back can replay them.

## Through-portal interactions

With matching Fabric 26.4.1 builds on the client and server, aim through one
open, linked portal within reach. Try mining, placing a block, using a bucket,
opening a chest or using Pick Block. See the [Optics interaction guide](optics/INTERACTIONS.md)
for supported views, validation and tests.

## Voxy

On Fabric 26.1.2, 26.2 and 26.3, use a [Voxy](https://modrinth.com/mod/voxy)
release and Sodium version that match each other and your Minecraft version.
Voxy draws distant terrain in the main view. Inside portals and mirrors,
Wormholes uses destination terrain and fog at the normal view distance.
Voxy 0.2.21-beta for 26.3 conflicts with Iris 1.12 and later.

## Known issues

These apply to players with the client mod. [ClientView](https://github.com/VolmitSoftware/docs/blob/master/wormholes/05-projection-modes-settings.md#clientview) describes world views and streamed views.

- Moved portals use streamed rendering and server-side crossing. Their travel can show network latency. Client prediction and partial-body collision across the plane apply to stationary grid portals only.
- Streamed views, which Paper, Purpur, and Folia servers use for every linked portal and other servers use for random teleport portals and cross-server gateways, are shaded with the Iris shader programs of the dimension you are in instead of the destination's, and get no shadow pass of their own.
- With an Iris shader pack, a streamed view shares temporal history with your own view, so TAA or motion blur can smear inside it. World views, including same-dimension portals and mirrors, keep separate histories.
- Remote mining shows hit particles and break debris. Other particles from another dimension may be missing.
- `portal-edge-feather` draws its edge band only in streamed views.

See [LICENSE.md](LICENSE.md).
