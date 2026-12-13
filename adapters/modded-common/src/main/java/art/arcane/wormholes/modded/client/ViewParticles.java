package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.mixin.client.ClientLevelParticleAccess;
import art.arcane.wormholes.modded.mixin.client.ParticleResourcesAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * The particles one streamed view shows. The destination blocks around the viewer's eye, mapped through the view, emit
 * them as the level does around the player, so the set is bounded by the content the view streams, and they tick and
 * collide against the view's snapshot. Particles live in destination coordinates.
 */
final class ViewParticles {
    private static final int EMITTERS = 667;
    private static final double REACH = 32.0D;

    private final ClientLevel level;
    private final ParticleEngine engine;
    private final ParticlesRenderState state = new ParticlesRenderState();
    private final RandomSource random = RandomSource.create();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private Vec3 eye = Vec3.ZERO;

    ViewParticles(ClientLevel level) {
        this.level = level;
        this.engine = new ParticleEngine(level, ((ParticleResourcesAccess) Minecraft.getInstance().particleEngine).wormholes$resources());
    }

    /** One client tick; the caller holds the view's destination scope, so block reads come from the snapshot. */
    void tick(Vec3 eye) {
        this.eye = eye;
        int x = Mth.floor(eye.x);
        int y = Mth.floor(eye.y);
        int z = Mth.floor(eye.z);
        for (int emitter = 0; emitter < EMITTERS; emitter++) {
            level.doAnimateTick(x, y, z, 16, random, null, cursor);
            level.doAnimateTick(x, y, z, 32, random, null, cursor);
        }
        engine.tick();
    }

    /** Adds a particle the destination emitted, with the level's own reach and particle-setting rules, measured from the mapped eye. */
    void add(ParticleOptions options, boolean always, boolean decreased, double x, double y, double z, double xa, double ya, double za) {
        ParticleStatus status = ((ClientLevelParticleAccess) level).wormholes$particleLevel(decreased);
        if (!always && (eye.distanceToSqr(x, y, z) > REACH * REACH || status == ParticleStatus.MINIMAL)) {
            return;
        }
        engine.createParticle(options, x, y, z, xa, ya, za);
    }

    ParticlesRenderState extract(Frustum frustum, Camera camera, float partialTick) {
        state.reset();
        engine.extract(state, frustum, camera, partialTick);
        return state;
    }

    ParticleEngine engine() {
        return engine;
    }

    void clear() {
        engine.clearParticles();
        state.reset();
    }
}
