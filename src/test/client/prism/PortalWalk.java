package prism;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.automator.ClientGui;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;

import java.util.Arrays;

public final class PortalWalk implements ClientModInitializer {
    private static final boolean METAL = Boolean.getBoolean("wormholes.prism.metal");
    private static final boolean STREAMED = METAL || Boolean.getBoolean("wormholes.prism.streamed");
    private static final boolean BENCHMARK = PortalWalk.class.getResource("benchmark") != null;
    private static long[] intervals = new long[180];
    private static boolean panning;
    private static int expected;
    private static boolean sampling;
    private static int samples;
    private static long last;
    public static int draws;
    public static int width;

    private boolean scaled;
    private volatile boolean saved;
    private boolean finishing;
    private int ticks;
    private int ready;
    private int walking;
    private int landed;
    private int leg;
    private boolean joining;
    private boolean changed;
    private boolean finished;

    public static void frame() {
        long now = System.nanoTime();
        if (sampling && samples < intervals.length) {
            if (draws != expected) {
                samples = 0;
            } else {
                intervals[samples++] = now - last;
                if (panning) {
                    // Two repeatable sweeps. Both side openings must remain in frame throughout.
                    Minecraft.getInstance().player.setYRot((float) (7 * Math.sin(samples * 4 * Math.PI / intervals.length)));
                }
            }
        }
        last = now;
        draws = 0;
    }

    private void benchmark(Minecraft game) {
        if (game.player == null || Math.abs(game.player.getX() - 101.5) > 0.1) {
            return;
        }
        if (finishing) {
            if (saved) {
                stop(game, "PASS benchmark");
            }
            return;
        }
        if (expected == 3 && game.player.getZ() <= 95.7) {
            game.options.keyDown.setDown(false);
        }
        WormholesClient.instance().config().shadedViewScale = scaled ? 0.75 : 1.0;
        if (!STREAMED && ready == 130 && !PortalStencilRenderer.instance().deferredActive()) {
            stop(game, "FAIL Iris did not activate a deferred shader pipeline");
            return;
        }
        if (++ready == 130) {
            samples = 0;
            sampling = true;
        }
        if (ready % 400 == 0) {
            System.out.println("PRISMCHECK expecting " + expected + " samples=" + samples + " " + game.player.position()
                + " " + PortalStencilRenderer.instance().debugLine());
        }
        if (ready < 130 || samples < intervals.length) {
            return;
        }
        sampling = false;
        if (METAL && expected > 0 && !ProbePlatform.shaded()) {
            stop(game, "FAIL inactive Metal shading");
            return;
        }
        if (!STREAMED && expected > 0 && width != (scaled ? 1440 : 1920)) {
            stop(game, "FAIL portal width " + width);
            return;
        }
        Arrays.sort(intervals);
        System.out.println("PRISMCHECK views=" + expected + (panning ? " pan" : STREAMED ? "" : " width=" + width) + " frames=" + samples
            + " median_ms=" + intervals[samples / 2] / 1e6 + " p95_ms=" + intervals[samples * 95 / 100] / 1e6);
        capture(game, "views" + expected + (panning ? "pan" : scaled ? "scaled" : ""));
        samples = 0;
        ready = 0;
        if (expected == 0) {
            game.player.setYRot(0);
            expected = 1;
        } else if (expected == 1) {
            game.options.keyDown.setDown(true);
            expected = 3;
        } else if (STREAMED && !panning) {
            panning = true;
            intervals = new long[720];
        } else if (!STREAMED && !scaled) {
            scaled = true;
        } else {
            finishing = true;
        }
    }

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft game) {
        if (finished) {
            return;
        }
        var screen = ClientGui.screen(game);
        if (!ProbePlatform.hidden(game.getWindow().handle())) {
            stop(game, "FAIL window or mouse captured");
            return;
        }
        if (++ticks > 2400 || screen instanceof DisconnectedScreen) {
            stop(game, "FAIL timeout or disconnect at " + screen);
            return;
        }
        if (!joining && ticks % 100 == 0) System.out.println("PRISMCHECK waiting " + screen);
        if (!joining && ticks > 30 && screen instanceof TitleScreen && game.isGameLoadFinished()) {
            joining = true;
            String address = "127.0.0.1:" + Integer.getInteger("wormholes.prism.port");
            ConnectScreen.startConnecting(screen, game, ServerAddress.parseString(address),
                new ServerData("Portal check", address, ServerData.Type.OTHER), false, null);
        }
        WormholesClient client = WormholesClient.instance();
        if (walking > 0 && (screen != null || game.player == null || game.level == null)) {
            stop(game, "FAIL interrupted walk at " + screen);
            return;
        }
        if (game.player == null || game.level == null || screen != null || client == null || !client.session().active()) {
            return;
        }
        if (BENCHMARK) {
            benchmark(game);
            return;
        }
        var travel = client.seamlessTravel();
        if (PortalWalk.class.getResource("door") != null) {
            var source = game.level.getBlockState(new BlockPos(100, 80, 100));
            if (!source.is(Blocks.BIRCH_DOOR)) {
                if (ticks > 700) stop(game, "FAIL pocket door placement");
                return;
            }
            if (++ready == 50) KeyMapping.click(game.options.keyUse.getDefaultKey());
            var arm = travel.arms().stream().filter(a -> a.doorCollision() != null).findFirst().orElse(null);
            var remote = arm == null ? null : travel.residents().level(arm.levelHandle());
            if (ready > 450) {
                stop(game, "FAIL projected exit " + source + " arm=" + (arm != null) + " remote=" + remote);
            } else if (remote != null && source.getValue(DoorBlock.OPEN)) {
                var exit = arm.doorCollision();
                var lower = new BlockPos(exit.x(), exit.y(), exit.z());
                for (var pos : new BlockPos[] {lower, lower.above()}) {
                    var state = remote.getBlockState(pos);
                    if (!state.is(Blocks.BIRCH_DOOR) || !state.getValue(DoorBlock.OPEN)
                        || state.getValue(DoorBlock.HINGE) == source.getValue(DoorBlock.HINGE)) {
                        if (ready % 60 == 0) System.out.println("PRISMCHECK exit " + state);
                        return;
                    }
                }
                if (++landed == 60) capture(game, "door");
                if (landed > 65 && saved) stop(game, "PASS matched open door");
            }
            return;
        }
        if (walking > 0) {
            boolean outbound = leg % 2 == 0;
            if (game.level.dimension() == (outbound ? Level.NETHER : Level.OVERWORLD)) {
                game.options.keyUp.setDown(false);
                String suffix = leg == 0 ? "" : Integer.toString(leg + 1);
                if (++landed == 1) {
                    capture(game, "arrival" + suffix);
                } else if (landed == 24) {
                    capture(game, "settled" + suffix);
                } else if (landed == 32 && leg < 4) {
                    game.player.setYRot(outbound ? 180 : 0);
                    game.player.setXRot(leg == 2 ? -24 : outbound ? 17 : 0);
                } else if (landed == 48 && (leg == 0 || leg == 2)) {
                    capture(game, leg == 0 ? "water" : "sky");
                } else if (METAL && leg == 2 && landed < 76) {
                    // Move across the opening while looking up. Distant clouds should barely
                    // move as the frame slides past. Return to centre before walking through.
                    game.options.keyLeft.setDown(landed >= 49 && landed < 53);
                    game.options.keyRight.setDown(landed >= 53 && landed < 57);
                    if (landed == 53 || landed == 57) {
                        capture(game, landed == 53 ? "strafe" : "return");
                    }
                } else if (landed >= 55) {
                    if (Math.abs(game.player.getX() - (outbound ? 1125.5 : 101.5)) > 0.3 || travel.pending()) {
                        stop(game, "FAIL arrival " + leg);
                    } else if (++leg == 5) {
                        stop(game, "PASS hidden walk");
                    } else {
                        walking = 1;
                        landed = 0;
                        game.options.keyUp.setDown(true);
                    }
                }
            } else if (++walking > 38 || landed > 0) {
                stop(game, "FAIL crossing " + leg);
            } else if (leg == 0 && walking % 2 == 0) {
                capture(game, "walk" + walking);
            }
            return;
        }
        if (game.level.dimension() != Level.OVERWORLD || Math.abs(game.player.getX() - 101.5) > 0.1) {
            return;
        }
        var arm = travel.arms().stream().filter(a -> a.world().dimension().equals("minecraft:the_nether")).findFirst().orElse(null);
        var remote = arm == null ? null : travel.residents().level(arm.levelHandle());
        if (remote == null) {
            return;
        }
        var block = remote.getBlockState(new BlockPos(1125, 81, 102));
        if (ready < 110 && !block.is(Blocks.NOTE_BLOCK)) {
            return;
        }
        changed |= ready >= 110 && block.isAir();
        switch (++ready) {
            case 95 -> capture(game, "before");
            case 110 -> KeyMapping.click(game.options.keyUse.getDefaultKey());
            case 140 -> capture(game, "after");
            case 160 -> {
                if (!changed) {
                    stop(game, "FAIL remote use");
                    return;
                }
                walking = 1;
                game.options.keyUp.setDown(true);
            }
        }
    }

    private void capture(Minecraft game, String name) {
        System.out.println("PRISMCHECK " + name + " " + game.level.dimension() + " " + game.player.position()
            + " " + PortalStencilRenderer.instance().debugLine()
            + " shaded=" + ProbePlatform.shaded());
        saved = false;
        Screenshot.grab(game.gameDirectory, name + ".png", ClientGui.mainTarget(game), 1, message -> saved = true);
    }

    private void stop(Minecraft game, String result) {
        finished = true;
        System.out.println("PRISMCHECK " + result);
        game.options.keyUp.setDown(false);
        game.options.keyDown.setDown(false);
        game.stop();
    }
}
