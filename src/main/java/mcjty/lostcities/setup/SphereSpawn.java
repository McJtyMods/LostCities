package mcjty.lostcities.setup;

import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.worldgen.lost.CitySphere;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.function.Predicate;

final class SphereSpawn {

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
    static BlockPos findInColumn(Level level, CitySphere sphere, int x, int z, int preferredFloorY,
                                 Predicate<BlockPos> isValidFloor) {
        int radius = interiorRadius(sphere);
        BlockPos center = sphere.getCenterPos();
        double heightSquared = radius * radius - CitySphere.squaredDistance(center.getX(), center.getZ(), x, z);
        if (!sphere.isEnabled() || radius <= 0 || heightSquared < 0) {
            return null;
        }
        int reach = (int) Math.sqrt(heightSquared);
        int minY = Math.max(level.getMinBuildHeight(), center.getY() - reach);
        int maxY = Math.min(level.getMaxBuildHeight() - 3, center.getY() + reach - 2);
        if (minY > maxY) {
            return null;
        }
        int startY = Mth.clamp(preferredFloorY, minY, maxY);
        BlockPos.MutableBlockPos floor = new BlockPos.MutableBlockPos();
        for (int y = startY; y <= maxY; y++) {
            if (isValidFloor.test(floor.set(x, y, z))) {
                return floor.above();
            }
        }
        for (int y = startY - 1; y >= minY; y--) {
            if (isValidFloor.test(floor.set(x, y, z))) {
                return floor.above();
            }
        }
        return null;
    }

    private static int interiorRadius(CitySphere sphere) {
        // The generated shell starts two blocks inside the rounded sphere radius.
        return (int) sphere.getRadius() - 3;
    }
}
