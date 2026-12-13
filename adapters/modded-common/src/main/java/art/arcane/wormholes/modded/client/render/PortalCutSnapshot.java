package art.arcane.wormholes.modded.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/**
 * A copy of the blocks, light and biomes of a box of a client level, taken on the render thread so the cut caps of a
 * stencil view can be built on a worker. Tint blends biomes over the client's blend radius the way the level does.
 * Cells outside the box read as dark air.
 */
final class PortalCutSnapshot implements BlockAndTintGetter {
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final BlockState[] states;
    private final byte[] blockLight;
    private final byte[] skyLight;
    private final int blendRadius;
    private final Biome[] biomes;
    private final int levelMinY;
    private final int levelHeight;
    private final CardinalLighting lighting;

    private PortalCutSnapshot(ClientLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int blendRadius) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        sizeX = maxX - minX + 1;
        sizeY = maxY - minY + 1;
        sizeZ = maxZ - minZ + 1;
        this.blendRadius = blendRadius;
        states = new BlockState[sizeX * sizeY * sizeZ];
        blockLight = new byte[states.length];
        skyLight = new byte[states.length];
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    int index = index(x, y, z);
                    cursor.set(minX + x, minY + y, minZ + z);
                    states[index] = level.getBlockState(cursor);
                    blockLight[index] = (byte) level.getBrightness(LightLayer.BLOCK, cursor);
                    skyLight[index] = (byte) level.getBrightness(LightLayer.SKY, cursor);
                }
            }
        }
        int biomeX = sizeX + 2 * blendRadius;
        int biomeZ = sizeZ + 2 * blendRadius;
        biomes = new Biome[biomeX * sizeY * biomeZ];
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < biomeZ; z++) {
                for (int x = 0; x < biomeX; x++) {
                    cursor.set(minX - blendRadius + x, minY + y, minZ - blendRadius + z);
                    biomes[(y * biomeZ + z) * biomeX + x] = level.getBiome(cursor).value();
                }
            }
        }
        levelMinY = level.getMinY();
        levelHeight = level.getHeight();
        lighting = level.cardinalLighting();
    }

    /** Copies the cells from {@code (minX, minY, minZ)} to {@code (maxX, maxY, maxZ)} inclusive. Render thread only. */
    static PortalCutSnapshot capture(ClientLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return new PortalCutSnapshot(level, minX, minY, minZ, maxX, maxY, maxZ, Minecraft.getInstance().options.biomeBlendRadius().get());
    }

    private int index(int x, int y, int z) {
        return (y * sizeZ + z) * sizeX + x;
    }

    private int cell(BlockPos position) {
        int x = position.getX() - minX;
        int y = position.getY() - minY;
        int z = position.getZ() - minZ;
        return x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ ? -1 : index(x, y, z);
    }

    @Override
    public BlockState getBlockState(BlockPos position) {
        int cell = cell(position);
        return cell < 0 ? Blocks.AIR.defaultBlockState() : states[cell];
    }

    @Override
    public FluidState getFluidState(BlockPos position) {
        return getBlockState(position).getFluidState();
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos position) {
        return null;
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos position) {
        int cell = cell(position);
        return cell < 0 ? 0 : layer == LightLayer.SKY ? skyLight[cell] : blockLight[cell];
    }

    @Override
    public int getRawBrightness(BlockPos position, int skyDarken) {
        return Math.max(getBrightness(LightLayer.BLOCK, position), getBrightness(LightLayer.SKY, position) - skyDarken);
    }

    @Override
    public CardinalLighting cardinalLighting() {
        return lighting;
    }

    @Override
    public int getBlockTint(BlockPos position, ColorResolver resolver) {
        int y = Math.clamp(position.getY() - minY, 0, sizeY - 1);
        int biomeX = sizeX + 2 * blendRadius;
        int biomeZ = sizeZ + 2 * blendRadius;
        int red = 0;
        int green = 0;
        int blue = 0;
        for (int dz = -blendRadius; dz <= blendRadius; dz++) {
            for (int dx = -blendRadius; dx <= blendRadius; dx++) {
                int x = Math.clamp(position.getX() + dx - minX + blendRadius, 0, biomeX - 1);
                int z = Math.clamp(position.getZ() + dz - minZ + blendRadius, 0, biomeZ - 1);
                int color = resolver.getColor(biomes[(y * biomeZ + z) * biomeX + x], position.getX() + dx, position.getZ() + dz);
                red += ARGB.red(color);
                green += ARGB.green(color);
                blue += ARGB.blue(color);
            }
        }
        int count = (blendRadius * 2 + 1) * (blendRadius * 2 + 1);
        return ARGB.color(red / count, green / count, blue / count);
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return LevelLightEngine.EMPTY;
    }

    @Override
    public int getHeight() {
        return levelHeight;
    }

    @Override
    public int getMinY() {
        return levelMinY;
    }
}
