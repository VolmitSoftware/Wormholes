package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.state.BlockState;

final class PortalBlockEffects {
    private PortalBlockEffects() {}

    static void chip(ClientLevel world, BlockPos pos, Direction face) {
        world.addBreakingBlockEffects(pos, face, false);
    }

    static void sound(ClientLevel home, ClientLevel destination, Vec3d at, BlockState state, boolean broken) {
        var sounds = state.getSoundType();
        home.playLocalSound(at.x(), at.y(), at.z(), broken ? sounds.getBreakSound() : sounds.getHitSound(), SoundSource.BLOCKS,
            (sounds.getVolume() + 1) / (broken ? 2 : 8), sounds.getPitch() * (broken ? 0.8F : 0.5F), false);
    }
}
