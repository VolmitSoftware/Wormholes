package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.AmbientSparkCadence;
import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.portal.effects.PortalAnimation;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.render.client.session.ClientViewEmitters;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;
import art.arcane.wormholes.network.client.FxMessage;

public final class ClientFxRunner {
    public static final int MAX_ANIMATIONS = 64;

    private final IntFunction<ViewStreamMessage.PortalAffine> placement;
    private final ClientSceneWorld world;
    private final Int2ObjectOpenHashMap<PortalFx> portals;
    private final List<Animation> animations;
    private final AnimationHost host;
    private int clientTick;
    private long fired;
    private boolean particlesActive = true;

    public ClientFxRunner(ClientSceneWorld world) {
        this(world, key -> null);
    }

    ClientFxRunner(ClientSceneWorld world, IntFunction<ViewStreamMessage.PortalAffine> placement) {
        this.placement = placement;
        this.world = Objects.requireNonNull(world, "world");
        this.portals = new Int2ObjectOpenHashMap<>(8);
        this.animations = new ArrayList<>(4);
        this.host = new AnimationHost(world);
    }

    public void apply(FxMessage.Fx fx, IntFunction<ClientPortal> lookup, boolean oneShots) {
        Objects.requireNonNull(fx, "fx");
        List<FxMessage.FxEmitter> emitters = fx.emitters();
        List<FxMessage.FxEmitter> continuous = new ArrayList<>(emitters.size());
        ClientPortal portal = null;
        boolean resolved = false;
        for (int index = 0; index < emitters.size(); index++) {
            FxMessage.FxEmitter emitter = emitters.get(index);
            if (!ClientViewEmitters.oneShot(emitter)) {
                continuous.add(emitter);
                continue;
            }
            if (!oneShots && emitter.kind() != FxMessage.FxKind.SOUND) {
                continue;
            }
            if (!resolved) {
                portal = lookup.apply(fx.portalKey());
                resolved = true;
            }
            if (fx.portalKey() == FxMessage.WORLD_FX_KEY || portal != null) {
                fire(new Active(emitter), portal, fx.portalKey());
            }
        }
        if (fx.portalKey() == FxMessage.WORLD_FX_KEY && continuous.isEmpty()) {
            return;
        }
        replace(fx.portalKey(), continuous);
    }

    public void tick(IntFunction<ClientPortal> lookup) {
        clientTick++;
        for (int index = animations.size() - 1; index >= 0; index--) {
            Animation animation = animations.get(index);
            if (animation.portalKey() != FxMessage.WORLD_FX_KEY && lookup.apply(animation.portalKey()) == null) {
                continue;
            }
            if (!animation.running().tick()) {
                animations.remove(index);
            }
        }
        ObjectIterator<Int2ObjectMap.Entry<PortalFx>> iterator = portals.int2ObjectEntrySet().fastIterator();
        while (iterator.hasNext()) {
            Int2ObjectMap.Entry<PortalFx> entry = iterator.next();
            ClientPortal portal = lookup.apply(entry.getIntKey());
            if (portal == null && entry.getIntKey() != FxMessage.WORLD_FX_KEY) {
                continue;
            }
            List<Active> active = entry.getValue().active;
            for (int index = 0; index < active.size(); index++) {
                Active emitter = active.get(index);
                int ticks = emitter.emitter.ticks();
                if (ticks <= 0 || Math.floorMod(clientTick + index, ticks) != 0) {
                    continue;
                }
                fire(emitter, portal, entry.getIntKey());
            }
        }
    }

    /** Scatter particles over the actual opening. Nothing from the destination survives a drop. */
    void apertureParticles(ClientPortal portal, ViewStreamMessage.PortalAffine affine, boolean closing) {
        if (!particlesActive || portal.nested()) {
            return;
        }
        ApertureDescriptor geometry = portal.geometry();
        AperturePolygon aperture = affine == null ? AperturePolygon.from(geometry) : null;
        var mask = affine != null && geometry.shape().equals(affine.shape()) ? PortalPose.Mask.of(geometry) : null;
        var shape = affine == null || mask != null ? null : affine.shape().shape();
        var bounds = shape == null ? null : shape.bounds();
        int count = (int) Math.min(128L, 24L * geometry.apertureWidth() * geometry.apertureHeight());
        for (int i = 0; i < count; i++) {
            // A low-discrepancy sequence covers the plane evenly without a visible grid.
            double u = (i + .5) / count;
            double v = ((i + .5) * .6180339887498949) % 1;
            Vec3d point;
            if (affine == null) {
                double column = u * geometry.apertureWidth();
                double row = v * geometry.apertureHeight();
                if (!aperture.contains(column, row)) {
                    continue;
                }
                point = aperture.point(column, row);
            } else if (mask != null) {
                if (!mask.contains(u, v)) {
                    continue;
                }
                point = affine.apertureToSource().point(new Vec3d(2 * u - 1, 2 * v - 1, 0));
            } else {
                double x = bounds.minU() + u * bounds.width();
                double y = bounds.minV() + v * bounds.height();
                if (!shape.contains(x, y)) {
                    continue;
                }
                point = affine.apertureToSource().point(new Vec3d(x, y, 0));
            }
            world.particle(closing ? "minecraft:reverse_portal" : "minecraft:portal",
                point.x(), point.y(), point.z(), 0, closing ? .045 : .32, 1);
        }
    }

    public void drop(int portalKey) {
        portals.remove(portalKey);
        for (int index = animations.size() - 1; index >= 0; index--) {
            if (animations.get(index).portalKey() == portalKey) {
                animations.remove(index).running().close();
            }
        }
    }

    public void clear() {
        portals.clear();
        clearAnimations();
    }

    public void particlesActive(boolean active) {
        particlesActive = active;
        if (!active) {
            clearAnimations();
        }
    }

    public int animations() {
        return animations.size();
    }

    public int emitters() {
        int count = 0;
        for (PortalFx fx : portals.values()) {
            count += fx.active.size();
        }
        return count;
    }

    public int emitters(int portalKey) {
        PortalFx fx = portals.get(portalKey);
        return fx == null ? 0 : fx.active.size();
    }

    public long fired() {
        return fired;
    }

    private void fire(Active active, ClientPortal portal, int portalKey) {
        FxMessage.FxEmitter emitter = active.emitter;
        if (!particlesActive && emitter.kind() != FxMessage.FxKind.SOUND) {
            if (emitter.kind() == FxMessage.FxKind.SURFACE) {
                active.cursor++;
            }
            return;
        }
        switch (emitter.kind()) {
            case RIM_DUST -> {
                Vec3d point = placed(portal, new Vec3d(emitter.x(), emitter.y(), emitter.z()));
                int count = Math.max(1, emitter.flags());
                for (int i = 0; i < count; i++) {
                    world.dust(point.x(), point.y(), point.z(), (int) emitter.paramA() & 0xFFFFFF, emitter.paramB());
                }
            }
            case SURFACE -> surface(active, portal);
            case SOUND -> world.sound(emitter.key(), emitter.x(), emitter.y(), emitter.z(), emitter.paramA(), emitter.paramB(),
                ClientViewEmitters.soundClass(emitter));
            case DOOR_ANIM -> world.particle(emitter.key(), emitter.x(), emitter.y(), emitter.z(), emitter.paramA(), emitter.paramB(),
                Math.max(1, emitter.flags()));
            case ANIMATION -> animate(emitter, portalKey);
            case BURST -> world.burst(emitter.key(), emitter.x(), emitter.y(), emitter.z(), emitter.paramA(), emitter.paramB(),
                ClientViewEmitters.burstSpeed(emitter), Math.max(1, emitter.ticks()));
        }
        fired++;
    }

    private void clearAnimations() {
        for (int index = 0; index < animations.size(); index++) {
            animations.get(index).running().close();
        }
        animations.clear();
    }

    private void replace(int portalKey, List<FxMessage.FxEmitter> emitters) {
        if (emitters.isEmpty()) {
            portals.remove(portalKey);
            return;
        }
        PortalFx previous = portals.get(portalKey);
        PortalFx next = new PortalFx(emitters.size());
        for (int index = 0; index < emitters.size(); index++) {
            FxMessage.FxEmitter emitter = emitters.get(index);
            Active active = new Active(emitter);
            if (previous != null && index < previous.active.size() && previous.active.get(index).emitter.equals(emitter)) {
                active.cursor = previous.active.get(index).cursor;
            }
            next.active.add(active);
        }
        portals.put(portalKey, next);
    }

    private void animate(FxMessage.FxEmitter emitter, int portalKey) {
        ClientViewEmitters.Animation animation = ClientViewEmitters.animation(emitter);
        if (animation == null || animations.size() >= MAX_ANIMATIONS) {
            return;
        }
        PortalAnimation<Object> running = new PortalAnimation<>(new PortalAnimation.Options(animation.mode(), animation.center(), animation.size(),
            animation.quality(), true, 0.0D, () -> true, () -> false, List.of()), host);
        if (running.tick()) {
            animations.add(new Animation(portalKey, running));
        }
    }

    private void surface(Active active, ClientPortal portal) {
        FxMessage.FxEmitter emitter = active.emitter;
        boolean open = (emitter.flags() & ClientViewEmitters.SURFACE_OPEN_FLAG) != 0;
        int interval = (emitter.flags() >>> ClientViewEmitters.SURFACE_INTERVAL_SHIFT) & ClientViewEmitters.MAX_SURFACE_INTERVAL;
        int count = AmbientSparkCadence.burst(active.cursor++, interval, open);
        if (count <= 0) {
            return;
        }
        Vec3d cell = portal == null ? null : active.cell(portal.geometry());
        Vec3d point = placed(portal, cell == null ? new Vec3d(emitter.x(), emitter.y(), emitter.z()) : cell);
        world.particle(emitter.key(), point.x(), point.y(), point.z(), emitter.paramA(), emitter.paramB(), count);
    }

    private Vec3d placed(ClientPortal portal, Vec3d point) {
        var sample = portal == null ? null : placement.apply(portal.portalKey());
        return sample == null ? point : portal.templateToSource(sample).point(point);
    }

    private static final class AnimationHost implements PortalAnimation.Host<Object> {
        private final ClientSceneWorld world;

        private AnimationHost(ClientSceneWorld world) {
            this.world = world;
        }

        @Override
        public void particle(PortalAnimation.ParticleEmission emission) {
            world.emission(emission);
        }

        @Override
        public void sound(PortalAnimation.SoundEmission sound) {
        }

        @Override
        public Object spawn(PortalAnimation.DisplaySpec display) {
            return display;
        }

        @Override
        public void transform(Object display, PortalAnimation.DisplaySpec transform) {
        }

        @Override
        public void remove(Object display) {
        }
    }

    private record Animation(int portalKey, PortalAnimation<Object> running) {
    }

    private static final class PortalFx {
        private final List<Active> active;

        private PortalFx(int size) {
            this.active = new ArrayList<>(size);
        }
    }

    private static final class Active {
        private final FxMessage.FxEmitter emitter;
        private long cursor;
        private ApertureDescriptor apertureOf;
        private ApertureCells aperture;

        private Active(FxMessage.FxEmitter emitter) {
            this.emitter = emitter;
        }

        private Vec3d cell(ApertureDescriptor geometry) {
            if (geometry != apertureOf) {
                apertureOf = geometry;
                aperture = geometry.aperture();
            }
            return aperture.randomCellCentre();
        }
    }
}
