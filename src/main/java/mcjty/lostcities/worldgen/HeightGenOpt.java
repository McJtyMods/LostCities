package mcjty.lostcities.worldgen;

import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;

public class HeightGenOpt {

    public static int getBaseHeight(NoiseBasedChunkGenerator generator, int x, int z, WorldGenLevel level, RandomState rnd) {
        NoiseGeneratorSettings noise = generator.generatorSettings().value();
        NoiseSettings settings = noise.noiseSettings().clampToHeightAccessor(level);
        if (settings.height() <= 0) {
            return level.getMinY();
        }

        DensityVolume volume = new DensityVolume(1, settings.height(), 1, x, settings.minY(), z);
        Aquifer.FluidStatus fluid = new Aquifer.FluidStatus(noise.seaLevel(), noise.defaultFluid());
        try (NoiseChunk chunk = new NoiseChunk(rnd, volume, ContextMap.EMPTY, noise.noiseRouter().finalDensity(),
                noise.aquifers().orElse(null), (bx, by, bz) -> fluid)) {
            DensitySampler.Bound density = chunk.cachingSamplers().get(noise.noiseRouter().finalDensity());
            // NoiseChunk already found the highest non-air block. Skip the air above it and scan through fluids.
            for (int y = chunk.volumeWithBlocks().maxBlockY(); y >= settings.minY(); y--) {
                BlockState state = chunk.aquifer().computeSubstance(x, y, z, density.sampleValue(x, y, z));
                if (state == NoiseColumn.SOLID) {
                    return y + 1;
                }
            }
        }
        return level.getMinY();
    }
}
