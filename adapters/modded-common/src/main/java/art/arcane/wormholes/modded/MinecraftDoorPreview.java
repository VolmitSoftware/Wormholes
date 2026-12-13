package art.arcane.wormholes.modded;

import art.arcane.wormholes.door.DoorOpenState;
import art.arcane.wormholes.door.PlacedDoorEndpoint;
import art.arcane.wormholes.door.PocketShell;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** Only a door opened for a preview belongs to that preview. A real arrival takes over its close timer. */
final class MinecraftDoorPreview {
    private record Opening(PlacedDoorEndpoint source, PlacedDoorEndpoint exit, long token) {}

    private final Map<UUID, Opening> openings = new HashMap<>();

    void opened(PlacedDoorEndpoint source, PlacedDoorEndpoint exit, long token) {
        openings.put(exit.identity().itemId(), new Opening(source, exit, token));
    }

    void releaseClosed(Predicate<PlacedDoorEndpoint> active, BiConsumer<PlacedDoorEndpoint, Long> close) {
        openings.values().removeIf(opening -> {
            if (!active.test(opening.exit())) {
                return true;
            }
            if (active.test(opening.source())) {
                return false;
            }
            close.accept(opening.exit(), opening.token());
            return true;
        });
    }

    void releaseAll(BiConsumer<PlacedDoorEndpoint, Long> close) {
        openings.values().forEach(opening -> close.accept(opening.exit(), opening.token()));
        openings.clear();
    }

    static boolean follows(PlacedDoorEndpoint source, PlacedDoorEndpoint target) {
        return source.openState() == DoorOpenState.OPEN && target.openState() == DoorOpenState.OPEN
            && !source.identity().itemId().equals(target.identity().itemId());
    }

    /** The default exit follows the entrance. Personal pockets can be entered through different doors.
     * DoorPlanePairing reverses the lateral axis, so the opposite hinge lines up with the near leaf. */
    static void matchDefaultExit(ServerLevel level, BlockPos lower, BlockState entrance, PocketShell shell) {
        if (!(entrance.getBlock() instanceof DoorBlock door)
            || !shell.returnDoorMaterial().equals(PocketShell.DEFAULT_RETURN_DOOR_MATERIAL)) {
            return;
        }
        DoorHingeSide hinge = entrance.getValue(DoorBlock.HINGE) == DoorHingeSide.LEFT ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT;
        for (int y = 0; y < 2; y++) {
            BlockPos pos = lower.above(y);
            BlockState current = level.getBlockState(pos);
            BlockState matched = door.withPropertiesOf(current).setValue(DoorBlock.HINGE, hinge);
            if (current != matched) {
                level.setBlock(pos, matched, Block.UPDATE_CLIENTS);
            }
        }
    }
}
