package mcjty.lostcities.setup;

import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.CitySphere;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelData;

import javax.annotation.Nullable;

public final class SphereSpawn {

    private static final int ALTERNATIVE_RADIUS = 16;

    private SphereSpawn() {
    }

    static boolean usesInterior(LostCityProfile profile) {
        return (profile.isVoidSpheres() || profile.isSpace()) && profile.SPAWN_BIOME.isEmpty()
                && profile.SPAWN_CITY.isEmpty() && !profile.SPAWN_SPHERE.isEmpty() && !"<out>".equals(profile.SPAWN_SPHERE);
    }

    static boolean containsPlayer(CitySphere sphere, BlockPos feet) {
        int radius = interiorRadius(sphere);
        BlockPos center = sphere.getCenterPos();
        return sphere.isEnabled() && radius > 0 && center.distSqr(feet.below()) <= radius * radius
                && center.distSqr(feet.above()) <= radius * radius;
    }

    @Nullable
    static BlockPos findInColumn(Level level, CitySphere sphere, int x, int z, int preferredFloorY) {
        if (!level.getWorldBorder().isWithinBounds(new BlockPos(x, 0, z))) {
            return null;
        }
        int radius = interiorRadius(sphere);
        BlockPos center = sphere.getCenterPos();
        double heightSquared = radius * radius - CitySphere.squaredDistance(center.getX(), center.getZ(), x, z);
        if (!sphere.isEnabled() || radius <= 0 || heightSquared < 0) {
            return null;
        }
        int reach = (int) Math.sqrt(heightSquared);
        int minY = Math.max(level.getMinY(), center.getY() - reach);
        int maxY = Math.min(level.getMaxY() - 2, center.getY() + reach - 2);
        if (minY > maxY) {
            return null;
        }
        int startY = Mth.clamp(preferredFloorY, minY, maxY);
        BlockPos.MutableBlockPos floor = new BlockPos.MutableBlockPos();
        for (int y = startY; y <= maxY; y++) {
            if (isValidFloor(level, floor.set(x, y, z))) {
                return floor.above();
            }
        }
        for (int y = startY - 1; y >= minY; y--) {
            if (isValidFloor(level, floor.set(x, y, z))) {
                return floor.above();
            }
        }
        return null;
    }

    @Nullable
    public static BlockPos resolveWorldSpawn(ServerLevel level) {
        if (!level.dimension().equals(Level.OVERWORLD)) {
            return null;
        }
        IDimensionInfo info = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
        if (info == null || !usesInterior(info.getProfile())) {
            return null;
        }
        LevelData.RespawnData respawn = level.getRespawnData();
        BlockPos spawn = respawn.pos();
        ChunkCoord coord = new ChunkCoord(info.getType(), spawn.getX() >> 4, spawn.getZ() >> 4);
        CitySphere sphere = CitySphere.getCitySphere(coord, info);
        if (!CitySphere.isInSphere(coord, spawn, info)) {
            return null;
        }
        if (level.getWorldBorder().isWithinBounds(spawn) && containsPlayer(sphere, spawn) && isValidFloor(level, spawn.below())) {
            return spawn;
        }
        for (BlockPos column : BlockPos.spiralAround(spawn, ALTERNATIVE_RADIUS, Direction.EAST, Direction.SOUTH)) {
            BlockPos alternative = findInColumn(level, sphere, column.getX(), column.getZ(), info.getProfile().GROUNDLEVEL - 5);
            if (alternative != null) {
                level.setRespawnData(LevelData.RespawnData.of(level.dimension(), alternative, respawn.yaw(), respawn.pitch()));
                return alternative;
            }
        }
        return null;
    }

    private static boolean isValidFloor(Level level, BlockPos floor) {
        BlockState state = level.getBlockState(floor);
        return state.isFaceSturdy(level, floor, Direction.UP)
                && !state.is(Blocks.BEDROCK) && !state.is(Blocks.MAGMA_BLOCK) && state.getFluidState().isEmpty()
                && level.getBlockState(floor.above()).isAir() && level.getBlockState(floor.above(2)).isAir();
    }

    private static int interiorRadius(CitySphere sphere) {
        // The generated shell starts two blocks inside the rounded sphere radius.
        return (int) sphere.getRadius() - 3;
    }
}
