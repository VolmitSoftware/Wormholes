package prism;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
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
    private static final boolean NATIVE = Boolean.getBoolean("wormholes.prism.native");
    private static final boolean STREAMED = METAL || Boolean.getBoolean("wormholes.prism.streamed");
    private static final boolean BENCHMARK = PortalWalk.class.getResource("benchmark") != null;
    private static final boolean PAIRED = PortalWalk.class.getResource("paired") != null;
    private static final double PORTAL_SCALE = Double.parseDouble(System.getProperty("wormholes.prism.portalScale", "1.0"));
    private static final boolean PLAIN_METAL = Boolean.getBoolean("wormholes.prism.plainMetal");
    private static long[] intervals = new long[PAIRED ? 480 : 180];
    public static boolean suppressViews;
    public static int reprojected;
    private static int reused;
    private static int freshTrees;
    public static final boolean MIRRORS = PortalWalk.class.getResource("mirrors") != null;
    private static final boolean RECURSIVE = PortalWalk.class.getResource("recursive") != null;
    private static final boolean REPEAT_TURNS = Boolean.getBoolean("wormholes.prism.repeatTurns");
    private int turnWindow;
    private int phase;
    private static final long[] frameEnds = Boolean.getBoolean("mcopt.metal.gpuTimes") && PAIRED ? new long[intervals.length] : null;
    private static boolean panning;
    private static int expected;
    private static int rendered;
    private static int peakReflections;
    private static boolean sampling;
    private static int samples;
    private static long last;
    public static int draws;
    public static int width;
    public static boolean stoneBroken;
    public static String exitFog;
    private String dryFog;
    private int edits;
    private int received;

    private static final boolean RELOAD = Boolean.getBoolean("wormholes.prism.reload");
    private static final boolean SHORE = PortalWalk.class.getResource("shore") != null;
    private static final boolean NEARBY = PortalWalk.class.getResource("nearby") != null;
    private static final boolean LINKED = PortalWalk.class.getResource("linked") != null;
    private static final boolean LOCAL_FRAME = PortalWalk.class.getResource("local-frame") != null;
    private static final boolean FRAME = LOCAL_FRAME || PortalWalk.class.getResource("frame") != null;
    private static final boolean STRESS = PortalWalk.class.getResource("stress") != null;
    private static final boolean SNAP = PortalWalk.class.getResource("snap") != null;
    private static final boolean INTERACTION = PortalWalk.class.getResource("interaction") != null;
    private boolean scaled;
    private volatile boolean saved;
    private boolean finishing;
    private int ticks;
    private int ready;
    private int interactionTicks;
    private int menuTicks;
    private int shaderTicks;
    private boolean inNether;
    private int lastSwitch;
    private int walking;
    private int landed;
    private int leg;
    private boolean joining;
    private boolean changed;
    private boolean finished;

    public static int bodies, closeBodies, shadowBodies, frameCount;

    public static void frame() {
        frameCount++;
        long now = System.nanoTime();
        if (sampling && samples < intervals.length) {
            // A reprojected recursive tree has one actual draw. Require fresh three-layer
            // renders during the sample too, so a missing child cannot pass as a hit.
            boolean replay = RECURSIVE && expected == 3 && draws == 1 && reprojected == 1;
            if (draws != expected && !replay) {
                samples = 0;
                freshTrees = reused = 0;
            } else {
                if (!replay && RECURSIVE && draws == 3) freshTrees++;
                reused += reprojected;
                if (frameEnds != null) frameEnds[samples] = now;
                intervals[samples++] = now - last;
                if (panning) {
                    // Two repeatable sweeps. Both side openings must remain in frame throughout.
                    Minecraft.getInstance().player.setYRot((float) (7 * Math.sin(samples * 4 * Math.PI / intervals.length)));
                }
            }
        }
        last = now;
        reprojected = 0;
        if (MIRRORS) peakReflections = Math.max(peakReflections, draws);
        rendered = draws;
        draws = 0;
    }

    private void linked(Minecraft game, WormholesClient client) {
        var travel = client.seamlessTravel();
        if (travel.arms().isEmpty() || exitFog == null) return;
        var arm = travel.arms().iterator().next();
        var world = arm.resident() ? travel.residents().level(arm.levelHandle()) : game.level;
        if (world == null) return;
        if (SHORE) {
            BlockPos cane = new BlockPos(101, 63, -425);
            if (!world.getBlockState(cane.below()).is(Blocks.SAND)) return;
            if (++ready == 180) capture(game, "shore");
            if (ready >= 190) editBlock(game, world.getBlockState(cane).is(Blocks.SUGAR_CANE));
            return;
        }
        int center = NEARBY ? 111 : 165;
        if (!world.getBlockState(new BlockPos(center, 81, 102)).is(Blocks.STONE)) return;
        if (++ready == 80) {
            dryFog = exitFog;
            System.out.println("PRISMCHECK linked dry=" + dryFog + " resident=" + arm.resident() + " wetEye="
                + world.getBlockState(new BlockPos(center, 81, 98)) + " " + PortalStencilRenderer.instance().debugLine());
            capture(game, "dry");
        }
        if (ready < 90) return;
        int offset = edits < 8 || edits == 16 ? 0 : edits % 4 < 2 ? 1 : -1;
        if (edits == 16) {
            game.player.setYRot(0);
            if (++interactionTicks == 15) capture(game, "wet");
            if (interactionTicks == 25) {
                stop(game, ("NONE".equals(dryFog) && "WATER".equals(exitFog) ? "PASS" : "FAIL")
                    + " linked edits=" + edits + " dry=" + dryFog + " wet=" + exitFog);
            }
            return;
        }
        // Turn and click in the same tick after the stationary cycles. The server must see the new aim.
        if (interactionTicks == 0 && edits >= 8) game.player.setYRot(-18 * offset);
        editBlock(game, world.getBlockState(new BlockPos(center + offset, 81, 101)).is(Blocks.EMERALD_BLOCK));
    }

    private void editBlock(Minecraft game, boolean placed) {
        if (interactionTicks == 0) {
            var key = placed ? game.options.keyAttack : game.options.keyUse;
            KeyMapping.click(key.getDefaultKey());
            key.setDown(true);
        }
        if (++interactionTicks == 2) {
            game.options.keyAttack.setDown(false);
            game.options.keyUse.setDown(false);
        }
        if (placed == (edits % 2 == 0)) {
            if (received == 0) received = interactionTicks;
            // Let debris clear before measuring the image, without changing the camera.
            if (edits < 8 && interactionTicks - received == 18) capture(game, "still" + edits);
            if (edits >= 8 || interactionTicks - received >= 20) {
                System.out.println("PRISMCHECK linked edit=" + ++edits + " ticks=" + received);
                received = interactionTicks = 0;
                if (SHORE && edits == 8) stop(game, "PASS shore");
            }
        } else if (interactionTicks > 25) {
            stop(game, "FAIL linked edit " + edits + " placed=" + placed);
        }
    }

    private void benchmark(Minecraft game) {
        if (game.player == null || Math.abs(game.player.getX() - (MIRRORS ? 100.7 : 101.5)) > 0.1) {
            return;
        }
        if (finishing) {
            if (saved) {
                stop(game, "PASS benchmark");
            }
            return;
        }
        if (MIRRORS) {
            ready++;
            if (ready == 120 || ready == 180 || ready == 260) {
                System.out.println("PRISMCHECK mirrors=" + peakReflections + " tick=" + ready + " " + PortalStencilRenderer.instance().debugLine());
                peakReflections = 0;
                capture(game, ready == 120 ? "mirror" : ready == 180 ? "mirror-pan" : "mirror-reverse");
            }
            if (ready > 130 && ready < 200) game.player.setYRot((ready - 130) * 0.18f);
            if (ready == 200) game.player.setYRot(180);
            if (ready == 260) finishing = true;
            return;
        }
        boolean repeat = REPEAT_TURNS && phase == 4 && turnWindow < 16;
        if (PAIRED && ready == 0) {
            if (phase == 0) game.player.setYRot(0);
            panning = phase >= 4;
            // Alternate which member of a pair goes first to reduce launch and clock drift.
            suppressViews = repeat ? turnWindow % 4 == 0 || turnWindow % 4 == 3 : phase % 2 == 0;
            expected = suppressViews ? 0 : phase < 2 ? 1 : 3;
        }
        if ((expected == 3 || PAIRED && phase >= 2) && game.player.getZ() <= 95.7) {
            game.options.keyDown.setDown(false);
        }
        // Large openings remain full resolution. Only the three-portal scene uses the requested scale.
        double scale = scaled ? 0.75 : PAIRED && phase >= 2 ? PORTAL_SCALE : 1.0;
        WormholesClient.instance().config().shadedViewScale = scale;
        if (!NATIVE && !STREAMED && ready == 130 && !PortalStencilRenderer.instance().deferredActive()) {
            stop(game, "FAIL Iris did not activate a deferred shader pipeline");
            return;
        }
        int warmup = repeat ? 8 : PAIRED ? (phase == 0 ? 180 : 90) : 130;
        if (++ready == warmup) {
            samples = 0;
            freshTrees = reused = 0;
            sampling = true;
        }
        if (ready == 400 && PortalWalk.class.getResource("recursive") != null && samples == 0) {
            stop(game, "FAIL expected " + expected + " recursive views, saw " + rendered
                + " " + PortalStencilRenderer.instance().debugLine()
                + " resident=" + WormholesClient.instance().seamlessTravel().arms().stream().anyMatch(a -> a.resident()));
            return;
        }
        if (ready % 400 == 0) {
            System.out.println("PRISMCHECK expecting " + expected + " rendered=" + rendered + " samples=" + samples + " " + game.player.position()
                + " " + PortalStencilRenderer.instance().debugLine());
        }
        if (ready < warmup || samples < intervals.length) {
            return;
        }
        sampling = false;
        if (METAL && expected > 0 && ProbePlatform.shaded() == PLAIN_METAL) {
            stop(game, "FAIL unexpected Metal shading state");
            return;
        }
        if (!NATIVE && !STREAMED && expected > 0 && width != Math.round(1920 * scale)) {
            stop(game, "FAIL portal width " + width);
            return;
        }
        Arrays.sort(intervals);
        if (repeat) {
            System.out.println("PRISMCHECK turn=" + turnWindow + " views=" + expected + " frames=" + samples
                + " mean_ms=" + Arrays.stream(intervals).average().orElseThrow() / 1e6
                + " p95_ms=" + intervals[samples * 95 / 100] / 1e6 + " reused=" + reused + " pos=" + game.player.position());
            turnWindow++;
            samples = ready = 0;
            return;
        }
        if (PAIRED) {
            String stage = (phase < 2 ? "one" : panning ? "pan" : "three") + (suppressViews ? "-off" : "-on");
            System.out.println("PRISMCHECK history=" + stage + " draws=" + reused);
            System.out.println("PRISMCHECK paired=" + stage + " views=" + expected + " frames=" + samples
                + " mean_ms=" + Arrays.stream(intervals).average().orElseThrow() / 1e6
                + " median_ms=" + intervals[samples / 2] / 1e6 + " p95_ms=" + intervals[samples * 95 / 100] / 1e6
                + " p99_ms=" + intervals[samples * 99 / 100] / 1e6
                + " slow60=" + Arrays.stream(intervals).filter(time -> time > 1_000_000_000L / 60).count());
            if (expected > 0 && !STREAMED && !NATIVE) System.out.println("PRISMCHECK portal width=" + width);
            if (frameEnds != null) metalTimes(stage);
            capture(game, stage);
            if (++phase == 2) game.options.keyDown.setDown(true);
            if (phase == 6) finishing = true;
            samples = ready = 0;
            return;
        }
        if (RECURSIVE && expected == 3) {
            if (freshTrees == 0) {
                stop(game, "FAIL recursive tree never rendered");
                return;
            }
            System.out.println("PRISMCHECK recursive full=" + freshTrees + " reprojected=" + reused);
        }
        System.out.println("PRISMCHECK views=" + expected + (panning ? " pan" : STREAMED || NATIVE ? "" : " width=" + width) + " frames=" + samples
            + " median_ms=" + intervals[samples / 2] / 1e6 + " p95_ms=" + intervals[samples * 95 / 100] / 1e6);
        capture(game, "views" + expected + (panning ? "pan" : scaled ? "scaled" : ""));
        samples = 0;
        ready = 0;
        if (expected == 0) {
            game.player.setYRot(0);
            expected = PortalWalk.class.getResource("recursive") != null ? 3 : 1;
        } else if (expected == 1) {
            game.options.keyDown.setDown(true);
            expected = 3;
        } else if ((STREAMED || NATIVE) && !panning) {
            panning = true;
            intervals = new long[720];
        } else if (!STREAMED && !NATIVE && !scaled) {
            scaled = true;
        } else {
            finishing = true;
        }
    }

    // Read completed command buffers after sampling. A frame can submit several buffers.
    private static void metalTimes(String stage) {
        try {
            var snapshot = Class.forName("mcopt.metal.GpuTimes").getMethod("snapshot", java.util.Map.class);
            var values = (java.util.Map<?, ?>) snapshot.invoke(null, java.util.Map.of());
            long[] submitted = (long[]) values.get("submitNs");
            long[] starts = (long[]) values.get("gpuStartNs");
            long[] ends = (long[]) values.get("gpuEndNs");
            int[] passes = (int[]) values.get("renderPasses");
            boolean[] presented = (boolean[]) values.get("presenting");
            long total = 0;
            long commands = 0;
            int frames = 0;
            int cursor = 0;
            // Exclude the boundary intervals and allow for queued work at the end.
            while (cursor < submitted.length && submitted[cursor] <= frameEnds[0]) cursor++;
            for (int i = 1; i < frameEnds.length - 8; i++) {
                int first = cursor;
                int presentations = 0;
                long duration = 0;
                int count = 0;
                while (cursor < submitted.length && submitted[cursor] <= frameEnds[i]) {
                    if (starts[cursor] > 0 && ends[cursor] > starts[cursor]) duration += ends[cursor] - starts[cursor];
                    if (presented[cursor]) presentations++;
                    count += passes[cursor++];
                }
                if (duration > 0 && cursor > first && presentations == 1) {
                    frames++;
                    total += duration;
                    commands += count;
                }
            }
            System.out.println("PRISMCHECK gpu=" + stage + " frames=" + frames + " gpu_ms=" + total / 1e6 / frames
                + " passes=" + (double) commands / frames);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("mcopt GPU timing is unavailable", failure);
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
        if (++ticks > (PAIRED ? 4000 : 2400) || screen instanceof DisconnectedScreen) {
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
        if (INTERACTION && game.player != null && game.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu) {
            var input = net.minecraft.world.inventory.ContainerInput.QUICK_MOVE;
            if (++menuTicks == 8) {
                game.gameMode.handleContainerInput(menu.containerId, 0, 0, input, game.player);
            } else if (menuTicks == 18) {
                for (int i = 27; i < menu.slots.size(); i++) {
                    if (menu.getSlot(i).getItem().is(net.minecraft.world.item.Items.EMERALD)) {
                        game.gameMode.handleContainerInput(menu.containerId, i, 0, input, game.player);
                        break;
                    }
                }
            } else if (menuTicks == 25 || menuTicks == 29) {
                game.gameMode.handleContainerInput(menu.containerId, 0, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, game.player);
            } else if (menuTicks == 36) {
                capture(game, "chest");
            }
            return;
        }
        if (game.player == null || game.level == null || screen != null || client == null || !client.session().active()) {
            return;
        }
        if (SHORE || NEARBY || LINKED) {
            linked(game, client);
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
        if (FRAME || SNAP) {
            if (ready == 88) System.out.println("PRISMCHECK mirrors loaded=" + client.reflections().hasMeshEntities());

            if (ready == 0 && (!travel.armed() || Math.abs(game.player.getX() - 101.5) > 0.1)) return;
            if (++ready == 75) {
                game.player.setYRot(14);
                game.player.setXRot(-21);
            }
            if (ready == 85) game.options.keyUp.setDown(true);
            if (ready == 119 && !STRESS) game.player.setXRot(18);
            var camera = ClientRenderAccess.mainCamera(game);
            if (FRAME && ready >= 84 && (STRESS || ready < 119 || ready >= 128)) {
                float pitch = STRESS || ready < 119 ? -21 : 18;
                if (Math.abs(camera.yRot() - 14) > 0.01 || Math.abs(camera.xRot() - pitch) > 0.01
                    || Math.abs(game.player.getYRot() - 14) > 0.01 || Math.abs(game.player.getXRot() - pitch) > 0.01) {
                    stop(game, "FAIL view changed at tick " + ready + " camera=" + camera.yRot() + "," + camera.xRot()
                        + " player=" + game.player.getYRot() + "," + game.player.getXRot());
                    return;
                }
            }
            boolean nether = LOCAL_FRAME ? game.player.getX() > 110 : game.level.dimension() == Level.NETHER;
            if (inNether != nether) {
                inNether = nether;
                System.out.println("PRISMCHECK switch " + ++leg + " " + game.level.dimension()
                    + " at " + game.player.position() + " yaw=" + game.player.getYRot() + " pitch=" + game.player.getXRot()
                    + " camera=" + camera.yRot() + "," + camera.xRot() + " tick=" + ready);
                if (STRESS) {
                    if (leg > 12 || ready - lastSwitch < 2) {
                        stop(game, "FAIL unexpected bounce at " + ready);
                        return;
                    }
                    lastSwitch = ready;
                    game.options.keyUp.setDown(!nether && leg < 12);
                    game.options.keyDown.setDown(nether);
                    game.options.fov().set(switch (leg % 3) { case 0 -> 70; case 1 -> 40; default -> 105; });
                } else if (leg == 1) {
                    game.options.keyUp.setDown(false);
                    game.options.keyDown.setDown(true);
                }
            }
            if (STRESS) {
                if (ready == 83) capture(game, "approach");
                if (leg == 12 && ready == lastSwitch + 25) {
                    stop(game, inNether || travel.pending() || game.player.level() != game.level
                        ? "FAIL unsettled return" : "PASS 12 crossings");
                } else if (ready > Math.max(85, lastSwitch) + 48) {
                    stop(game, "FAIL stuck on crossing " + (leg + 1) + " at " + game.player.position());
                }
                return;
            }
            if (ready == 116) {
                game.options.keyDown.setDown(false);
                if (inNether || leg != 2 || travel.pending() || game.player.getZ() > 99.5) {
                    stop(game, "FAIL backing out");
                    return;
                }
                capture(game, "reverse");
            }
            if (ready == 121) game.options.keyUp.setDown(true);
            if (leg == 3) game.options.keyUp.setDown(false);
            if (ready == 165) stop(game, inNether && leg == 3 && !travel.pending() ? "PASS reverse walk" : "FAIL reentry");
            return;
        }
        if (INTERACTION && RELOAD && ready == 94 && shaderTicks < 180) {
            switch (++shaderTicks) {
                case 20, 60, 120, 150 -> shaderKey("k");
                case 90 -> {
                    // Iris gates R behind its debug flag. Enable it in memory only after startup.
                    net.irisshaders.iris.Iris.getIrisConfig().setDebugEnabled(true);
                    shaderKey("r");
                }
                case 45, 80, 110, 140, 178 -> capture(game, "shader" + shaderTicks);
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
        if (INTERACTION && ready == 110 && interactionTicks < 288) {
            // Under load multiple client ticks can share one server tick. Wait for authoritative
            // progress before sampling the last crack stage and for the break before releasing.
            if (interactionTicks == 103 && !stoneBroken) {
                var highlight = travel.interaction().highlight(arm.sourceGeometry());
                if (highlight != null && highlight.stage() < 7) return;
            }
            if (interactionTicks == 111 && !stoneBroken) return;
            switch (++interactionTicks) {
                case 15, 41, 86 -> {
                    KeyMapping.click(game.options.keyAttack.getDefaultKey());
                    game.options.keyAttack.setDown(true);
                }
                case 22, 69, 114 -> game.options.keyAttack.setDown(false);
                case 35, 79 -> {
                    if (!block.is(Blocks.STONE) || game.player.getMainHandItem().getDamageValue() != 0) {
                        stop(game, "FAIL cancelled or denied break at " + interactionTicks + " " + block);
                    }
                }
                case 94, 99, 104 -> {
                    var highlight = travel.interaction().highlight(arm.sourceGeometry());
                    System.out.println("PRISMCHECK mining tick=" + interactionTicks
                        + " stage=" + (highlight == null ? "missing" : highlight.stage()));
                    capture(game, interactionTicks == 99 ? "cracks" : "cracks" + interactionTicks);
                }
                case 112 -> capture(game, "debris");
                case 120 -> {
                    if (!block.is(Blocks.CHEST)) {
                        stop(game, "FAIL remote chest after break " + block);
                    }
                    KeyMapping.click(game.options.keyUse.getDefaultKey());
                }
                case 200 -> KeyMapping.click(game.options.keyPickItem.getDefaultKey());
                case 178, 220, 241, 264 -> KeyMapping.click(game.options.keyUse.getDefaultKey());
                case 134 -> capture(game, "closed");
                case 150 -> {
                    if (menuTicks < 40 || !block.is(Blocks.STONE) || game.player.getOffhandItem().isEmpty()) {
                        stop(game, "FAIL menu did not survive and close " + block + " ticks=" + menuTicks);
                    }
                    KeyMapping.click(game.options.keyUse.getDefaultKey());
                }
            }
            return;
        }
        changed |= ready >= 110 && block.isAir();
        switch (++ready) {
            case 95 -> capture(game, "before");
            case 110 -> KeyMapping.click(game.options.keyUse.getDefaultKey());
            case 140 -> capture(game, "after");
            case 160 -> {
                if (INTERACTION && game.player.getMainHandItem().getDamageValue() != 1) {
                    stop(game, "FAIL remote survival mining " + block + " damage=" + game.player.getMainHandItem().getDamageValue());
                    return;
                }
                if (!changed) {
                    stop(game, "FAIL remote use");
                    return;
                }
                walking = 1;
                game.options.keyUp.setDown(true);
            }
        }
    }

    private void shaderKey(String key) {
        System.out.println("PRISMCHECK shader key " + key);
        KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey("key.keyboard." + key));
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
        if (FRAME || SNAP) {
            System.out.println("PRISMCHECK frames=" + frameCount + " bodies=" + bodies
                + " close=" + closeBodies + " shadows=" + shadowBodies);
        }
        System.out.println("PRISMCHECK " + result);
        game.options.keyUp.setDown(false);
        game.options.keyDown.setDown(false);
        game.stop();
    }
}
