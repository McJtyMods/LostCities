package mcjty.lostcities.setup;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.api.LostChunkCharacteristics;
import mcjty.lostcities.commands.ModCommands;
import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.editor.ChunkPartData;
import mcjty.lostcities.playerdata.PlayerProperties;
import mcjty.lostcities.playerdata.PropertiesDispatcher;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.ComponentFactory;
import mcjty.lostcities.varia.CustomTeleporter;
import mcjty.lostcities.varia.WorldTools;
import mcjty.lostcities.worldgen.GlobalTodo;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.LostCityFeature;
import mcjty.lostcities.worldgen.LostCityWorldGenData;
import mcjty.lostcities.worldgen.gen.Scattered;
import mcjty.lostcities.worldgen.lost.*;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.BuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.PredefinedCity;
import mcjty.lostcities.worldgen.lost.cityassets.PredefinedSphere;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerSleepInBedEvent;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static mcjty.lostcities.setup.Registration.LOSTCITY;

public class ForgeEventHandlers {
    private final Map<ResourceKey<Level>, BlockPos> spawnPositions = new HashMap<>();

    @SubscribeEvent
    public void commandRegister(RegisterCommandsEvent event) {
        ModCommands.register(event.getDispatcher(), event.getBuildContext());
    }

    @SubscribeEvent
    public void onEntityConstructing(AttachCapabilitiesEvent<Entity> event){
        if (event.getObject() instanceof Player) {
            if (!event.getObject().getCapability(PlayerProperties.PLAYER_SPAWN_SET).isPresent()) {
                event.addCapability(new ResourceLocation(LostCities.MODID, "spawnset"), new PropertiesDispatcher());
            }
        }
    }

    @SubscribeEvent
    public void onPlayerFirstJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer serverPlayer)) return;

        ServerLevel level = serverPlayer.serverLevel();
        ResourceKey<Level> dimKey = level.dimension();

        BlockPos correctPos = spawnPositions.remove(dimKey);
        if (correctPos != null && !level.getSharedSpawnPos().equals(correctPos)) {
            level.setDefaultSpawnPos(correctPos, 0.0f);

            if (level.getLevelData() instanceof ServerLevelData data) {
                data.setSpawn(correctPos, 0.0f);
            }
            serverPlayer.teleportTo(level, correctPos.getX() + 0.5, correctPos.getY(), correctPos.getZ() + 0.5, serverPlayer.getYRot(), serverPlayer.getXRot());
        }
    }

    @SubscribeEvent
    public void onPlayerLoad(PlayerEvent.LoadFromFile event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        // The integrated server can store its owner's player data in level.dat.
        if (level.getServer().isSingleplayerOwner(player.getGameProfile())
                && level.getServer().getWorldData().getLoadedPlayerTag() != null) {
            return;
        }
        if (new File(event.getPlayerDirectory(), event.getPlayerUUID() + ".dat").isFile()) {
            return;
        }
        BlockPos spawn = getExactWorldSpawn(level);
        if (spawn != null) {
            // Vanilla has already picked a surface position. Use the exact
            // world spawn before the login packets are sent.
            player.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, player.getYRot(), player.getXRot());
        }
    }

    @SubscribeEvent
    public void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getRespawnPosition() == null) {
            ServerLevel level = player.serverLevel();
            BlockPos spawn = getExactWorldSpawn(level);
            if (spawn != null) {
                player.teleportTo(level, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, player.getYRot(), player.getXRot());
            }
        }
    }

    @Nullable
    private BlockPos getExactWorldSpawn(ServerLevel level) {
        if (!level.dimension().equals(Level.OVERWORLD)) {
            return null;
        }
        IDimensionInfo info = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
        if (info == null) {
            return null;
        }
        BlockPos spawn = level.getSharedSpawnPos();
        LostCityProfile profile = info.getProfile();
        if (SphereSpawn.usesInterior(profile)) {
            return getSphereWorldSpawn(level, info, spawn);
        }
        if (!profile.isCavern()) {
            return null;
        }
        if (!CavernSpawn.isSafe(level, spawn)) {
            spawn = CavernSpawn.findAlternative(level, profile, spawn);
            level.setDefaultSpawnPos(spawn, level.getSharedSpawnAngle());
        }
        return spawn;
    }

    @Nullable
    private BlockPos getSphereWorldSpawn(ServerLevel level, IDimensionInfo info, BlockPos spawn) {
        ChunkCoord coord = new ChunkCoord(info.getType(), spawn.getX() >> 4, spawn.getZ() >> 4);
        CitySphere sphere = CitySphere.getCitySphere(coord, info);
        if (!CitySphere.isInSphere(coord, spawn, info)) {
            return null;
        }
        if (SphereSpawn.containsPlayer(sphere, spawn) && isValidSphereSpawnFloor(level, spawn.below())) {
            return spawn;
        }
        for (BlockPos column : BlockPos.withinManhattan(spawn, 16, 0, 16)) {
            if (!level.getWorldBorder().isWithinBounds(column)) {
                continue;
            }
            BlockPos alternative = SphereSpawn.findInColumn(level, sphere, column.getX(), column.getZ(),
                    info.getProfile().GROUNDLEVEL - 5, floor -> isValidSphereSpawnFloor(level, floor));
            if (alternative != null) {
                level.setDefaultSpawnPos(alternative, level.getSharedSpawnAngle());
                return alternative;
            }
        }
        return null;
    }

    @SubscribeEvent
    public void onWorldTick(TickEvent.LevelTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.level instanceof ServerLevel serverLevel) {
            AssetRegistries.load(serverLevel);
            GlobalTodo.get(event.level).executeAndClearTodo(serverLevel);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel && event.getChunk() instanceof LevelChunk chunk) {
            ChunkPartData.onChunkLoad(chunk);
        }
    }

    @SubscribeEvent
    public void onChunkDataLoad(ChunkDataEvent.Load event) {
        ChunkPartData.read(event.getChunk(), event.getData());
    }

    @SubscribeEvent
    public void onChunkDataSave(ChunkDataEvent.Save event) {
        ChunkPartData.write(event.getChunk(), event.getData());
    }

    @SubscribeEvent
    public void onServerStarting(ServerAboutToStartEvent event) {
        spawnPositions.clear();
        cleanUp();
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        cleanUp();
        Config.reset();
    }

    public static void cleanUp() {
        Config.resetProfileCache();
        BuildingInfo.cleanCache();
        MultiChunk.cleanCache();
        Highway.cleanCache();
        Railway.cleanCache();
        BiomeInfo.cleanCache();
        City.cleanCache();
        CitySphere.cleanCache();
        Scattered.cleanCache();
    }

    @SubscribeEvent
    public void onCreateSpawnPoint(LevelEvent.CreateSpawnPosition event) {
        LevelAccessor world = event.getLevel();
        if (world instanceof ServerLevel serverLevel) {
            // This event is the explicit new-world signal. Existing worlds that
            // have no LostCityWorldGenData never pass through this initialization
            // and consequently remain on LEGACY street and highway generation.
            LostCityWorldGenData.initializeNewWorld(serverLevel);
            // If any dimension info was requested unusually early, rebuild it now
            // so it observes the persisted new-world marker instead of LEGACY.
            LostCityFeature.globalDimensionInfoDirtyCounter++;
            IDimensionInfo dimensionInfo = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(serverLevel);
            if (dimensionInfo == null) {
                return;
            }
            LostCityProfile profile = dimensionInfo.getProfile();

            Predicate<BlockPos> isSuitable = pos -> true;
            Predicate<ChunkCoord> isSuitableChunk = coord -> true;
            boolean needsCheck = false;

            if (!profile.SPAWN_BIOME.isEmpty()) {
                final Biome spawnBiome = ForgeRegistries.BIOMES.getValue(new ResourceLocation(profile.SPAWN_BIOME));
                if (spawnBiome == null) {
                    ModSetup.getLogger().error("Cannot find biome '{}' for the player to spawn in !", profile.SPAWN_BIOME);
                } else {
                    isSuitable = blockPos -> world.getBiome(blockPos).value() == spawnBiome;
                    needsCheck = true;
                }
            } else if (!profile.SPAWN_CITY.isEmpty()) {
                final PredefinedCity city = AssetRegistries.PREDEFINED_CITIES.get(world, profile.SPAWN_CITY);
                if (city == null) {
                    ModSetup.getLogger().error("Cannot find city '{}' for the player to spawn in !", profile.SPAWN_CITY);
                } else {
                    float sqradius = getSqRadius(city.getRadius(), 0.8f);
                    isSuitable = blockPos -> city.getDimension() == serverLevel.dimension() &&
                            CitySphere.squaredDistance(city.getChunkX()*16+8, city.getChunkZ()*16+8, blockPos.getX(), blockPos.getZ()) < sqradius;
                    needsCheck = true;
                }
            } else if (!profile.SPAWN_SPHERE.isEmpty()) {
                if ("<in>".equals(profile.SPAWN_SPHERE)) {
                    isSuitable = blockPos -> {
                        ChunkCoord coord = new ChunkCoord(dimensionInfo.getType(), blockPos.getX() >> 4, blockPos.getZ() >> 4);
                        CitySphere sphere = CitySphere.getCitySphere(coord, dimensionInfo);
                        if (!sphere.isEnabled()) {
                            return false;
                        }
                        float sqradius = getSqRadius((int) sphere.getRadius(), 0.8f);
                        return sphere.getCenterPos().distSqr(blockPos.atY(sphere.getCenterPos().getY())) < sqradius;
                    };
                    needsCheck = true;
                } else if ("<out>".equals(profile.SPAWN_SPHERE)) {
                    isSuitable = blockPos -> {
                        ChunkCoord coord = new ChunkCoord(dimensionInfo.getType(), blockPos.getX() >> 4, blockPos.getZ() >> 4);
                        CitySphere sphere = CitySphere.getCitySphere(coord, dimensionInfo);
                        if (!sphere.isEnabled()) {
                            return true;
                        }
                        float sqradius = sphere.getRadius() * sphere.getRadius();
                        return sphere.getCenterPos().distSqr(blockPos.atY(sphere.getCenterPos().getY())) > sqradius;
                    };
                    needsCheck = true;
                } else {
                    final PredefinedSphere sphere = AssetRegistries.PREDEFINED_SPHERES.get(world, profile.SPAWN_SPHERE);
                    if (sphere == null) {
                        LostCities.setup.getLogger().error("Cannot find sphere '" + profile.SPAWN_SPHERE + "' for the player to spawn in !");
                    } else {
                        float sqradius = getSqRadius(sphere.getRadius(), 0.8f);
                        isSuitable = blockPos -> sphere.getDimension() == serverLevel.dimension() &&
                                CitySphere.squaredDistance((sphere.getChunkX() << 4) + 8, (sphere.getChunkZ() << 4) + 8, blockPos.getX(), blockPos.getZ()) < sqradius;
                        needsCheck = true;
                    }
                }
            }

            if (profile.SPAWN_NOT_IN_BUILDING) {
                isSuitableChunk = isSuitableChunk.and(coord -> isOutsideBuilding(dimensionInfo, coord));
                needsCheck = true;
            } else if (profile.FORCE_SPAWN_BUILDINGS.length > 0 || profile.FORCE_SPAWN_PARTS.length > 0) {
                Set<String> buildings = Set.of(profile.FORCE_SPAWN_BUILDINGS);
                Set<String> parts = Set.of(profile.FORCE_SPAWN_PARTS);
                SpawnBuildingPrefilter prefilter = SpawnBuildingPrefilter.create(dimensionInfo, profile, buildings);
                isSuitableChunk = isSuitableChunk.and(coord -> isForcedBuildingSpawnChunk(dimensionInfo, profile, buildings, parts, prefilter, coord));
                needsCheck = true;
            } else if (profile.FORCE_SPAWN_IN_BUILDING) {
                Set<String> empty = Set.of();
                SpawnBuildingPrefilter prefilter = SpawnBuildingPrefilter.create(dimensionInfo, profile, empty);
                isSuitableChunk = isSuitableChunk.and(coord -> isForcedBuildingSpawnChunk(dimensionInfo, profile, empty, empty, prefilter, coord));
                needsCheck = true;
            }

            // Potentially set the spawn point
            // In single player, this is potentially being ignored due to the case that level.dat does not exists yet
            // thus the world spawn is not set
            // then we'll store into the spawnPositions first and prepare to set it up again.
            switch (profile.LANDSCAPE_TYPE) {
                case DEFAULT, SPHERES -> {
                    if (needsCheck) {
                        setSpawnPoint(event, serverLevel, dimensionInfo, isSuitable, isSuitableChunk);
                    }
                }
                case FLOATING, SPACE, CAVERN, CAVERNSPHERES -> setSpawnPoint(event, serverLevel, dimensionInfo, isSuitable, isSuitableChunk);
            }
        }
    }

    private void setSpawnPoint(
            LevelEvent.CreateSpawnPosition event,
            ServerLevel serverLevel,
            IDimensionInfo dimensionInfo,
            Predicate<BlockPos> isSuitable,
            Predicate<ChunkCoord> isSuitableChunk
    ) {
        BlockPos pos = findSafeSpawnPoint(serverLevel, dimensionInfo, isSuitable, isSuitableChunk);
        boolean cavern = dimensionInfo.getProfile().isCavern();
        if (pos == null) {
            if (!cavern) {
                throw new IllegalStateException("Can't find a valid spawn position!");
            }
            pos = CavernSpawn.findAlternative(serverLevel, dimensionInfo.getProfile(), BlockPos.ZERO);
        }
        event.getSettings().setSpawn(pos, 0.0f);
        serverLevel.setDefaultSpawnPos(pos, 0.0f);
        if (!cavern) {
            spawnPositions.put(serverLevel.dimension(), pos);
        }
        event.setCanceled(true);
    }

    private boolean isOutsideBuilding(IDimensionInfo provider, ChunkCoord coord) {
        BuildingInfo info = BuildingInfo.getBuildingInfo(coord, provider);
        return !(info.isCity() && info.hasBuilding);
    }

    private boolean isForcedBuildingSpawnChunk(IDimensionInfo dimensionInfo, LostCityProfile profile, Set<String> buildings,
                                               Set<String> parts, SpawnBuildingPrefilter prefilter, ChunkCoord coord) {
        SpawnBuildingPrefilter.Result preliminary = prefilter.test(coord);
        if (preliminary == SpawnBuildingPrefilter.Result.NOT_CITY) {
            return false;
        }
        if (preliminary == SpawnBuildingPrefilter.Result.STYLE_MISMATCH) {
            return false;
        }

        LostChunkCharacteristics characteristics = BuildingInfo.getChunkCharacteristics(coord, dimensionInfo);
        if (!buildings.isEmpty() && (characteristics.buildingType == null
                || !buildings.contains(characteristics.buildingType.getId().toString()))) {
            return false;
        }

        // Sphere-center settings can turn a non-building characteristic into a building.
        boolean sphereCenter = (profile.isSpace() || profile.isSpheres())
                && CitySphere.isCitySphereCenter(coord, dimensionInfo);
        if (!characteristics.couldHaveBuilding && !sphereCenter) {
            return false;
        }

        BuildingInfo info = BuildingInfo.getBuildingInfo(coord, dimensionInfo);
        if (!info.isCity() || !info.hasBuilding) {
            return false;
        }
        if (!parts.isEmpty()) {
            int lowestLevel = info.getBuildingBottomHeight();
            if (lowestLevel != Integer.MIN_VALUE) {
                BuildingPart part = info.getFloorAtY(lowestLevel, 128);
                if (part == null || !parts.contains(part.getId().toString())) {
                    return false;
                }
            }
        }
        return true;
    }

    private int getSqRadius(int radius, float pct) {
        return (int) ((radius * pct) * (radius * pct));
    }

    @Nullable
    private BlockPos findSafeSpawnPoint(Level world, IDimensionInfo provider, @Nonnull Predicate<BlockPos> isSuitable,
                                    @Nonnull Predicate<ChunkCoord> isSuitableChunk) {
        LostCityProfile profile = provider.getProfile();
        int radius = profile.SPAWN_CHECK_RADIUS;
        int checkedChunks = 0;
        int currentChunkRadius = 0;
//        int bottom = world.getWorldType().getMinimumSpawnHeight(world);
        while (true) {
            int targetChunkRadius = Math.max(0, (radius + 15) >> 4);
            while (currentChunkRadius <= targetChunkRadius) {
                if (currentChunkRadius == 0) {
                    checkedChunks++;
                    BlockPos pos = findSafeSpawnPointInChunk(world, provider, isSuitable, isSuitableChunk, 0, 0);
                    if (pos != null) {
                        return pos;
                    }
                    if (checkedChunks >= profile.SPAWN_CHECK_ATTEMPTS) {
                        return null;
                    }
                } else {
                    for (int x = -currentChunkRadius ; x <= currentChunkRadius ; x++) {
                        checkedChunks++;
                        BlockPos pos = findSafeSpawnPointInChunk(world, provider, isSuitable, isSuitableChunk, x, -currentChunkRadius);
                        if (pos != null) {
                            return pos;
                        }
                        if (checkedChunks >= profile.SPAWN_CHECK_ATTEMPTS) {
                            return null;
                        }
                    }
                    for (int z = -currentChunkRadius + 1 ; z <= currentChunkRadius ; z++) {
                        checkedChunks++;
                        BlockPos pos = findSafeSpawnPointInChunk(world, provider, isSuitable, isSuitableChunk, currentChunkRadius, z);
                        if (pos != null) {
                            return pos;
                        }
                        if (checkedChunks >= profile.SPAWN_CHECK_ATTEMPTS) {
                            return null;
                        }
                    }
                    for (int x = currentChunkRadius - 1 ; x >= -currentChunkRadius ; x--) {
                        checkedChunks++;
                        BlockPos pos = findSafeSpawnPointInChunk(world, provider, isSuitable, isSuitableChunk, x, currentChunkRadius);
                        if (pos != null) {
                            return pos;
                        }
                        if (checkedChunks >= profile.SPAWN_CHECK_ATTEMPTS) {
                            return null;
                        }
                    }
                    for (int z = currentChunkRadius - 1 ; z > -currentChunkRadius ; z--) {
                        checkedChunks++;
                        BlockPos pos = findSafeSpawnPointInChunk(world, provider, isSuitable, isSuitableChunk, -currentChunkRadius, z);
                        if (pos != null) {
                            return pos;
                        }
                        if (checkedChunks >= profile.SPAWN_CHECK_ATTEMPTS) {
                            return null;
                        }
                    }
                }
                currentChunkRadius++;
            }
            radius += profile.SPAWN_RADIUS_INCREASE;
        }
    }

    private BlockPos findSafeSpawnPointInChunk(Level world, IDimensionInfo provider, @Nonnull Predicate<BlockPos> isSuitable,
                                               @Nonnull Predicate<ChunkCoord> isSuitableChunk, int chunkX, int chunkZ) {

        ChunkCoord coord = new ChunkCoord(provider.getType(), chunkX, chunkZ);
        if (!isSuitableChunk.test(coord)) {
            return null;
        }

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        BlockPos pos = findSafeSpawnPointAtColumn(world, provider, isSuitable, baseX + 8, baseZ + 8);
        if (pos != null) {
            return pos;
        }

        for (int x = 0 ; x < 16 ; x++) {
            for (int z = 0 ; z < 16 ; z++) {
                if (x == 8 && z == 8) {
                    continue;
                }
                pos = findSafeSpawnPointAtColumn(world, provider, isSuitable, baseX + x, baseZ + z);
                if (pos != null) {
                    return pos;
                }
            }
        }
        return null;
    }

    private BlockPos findSafeSpawnPointAtColumn(Level world, IDimensionInfo provider, @Nonnull Predicate<BlockPos> isSuitable, int x, int z) {
        if (!isSuitable.test(new BlockPos(x, 128, z))) {
            return null;
        }

        ChunkCoord coord = new ChunkCoord(provider.getType(), x >> 4, z >> 4);
        LostCityProfile profile = BuildingInfo.getProfile(coord, provider);
        if (provider.getProfile().isCavern()) {
            return CavernSpawn.findInColumn(world, x, z, profile.GROUNDLEVEL - 5, false);
        }
        if (SphereSpawn.usesInterior(provider.getProfile())) {
            CitySphere sphere = CitySphere.getCitySphere(coord, provider);
            return SphereSpawn.findInColumn(world, sphere, x, z, profile.GROUNDLEVEL - 5,
                    floor -> isValidSphereSpawnFloor(world, floor));
        }
        for (int y = profile.GROUNDLEVEL-5 ; y < 125 ; y++) {
            BlockPos pos = new BlockPos(x, y, z);
            if (isValidStandingPosition(world, pos)) {
                return pos.above();
            }
        }
        return null;
    }

    private boolean isValidSphereSpawnFloor(Level level, BlockPos floor) {
        return isValidStandingPosition(level, floor) && level.getFluidState(floor).isEmpty()
                && !level.getBlockState(floor).is(Blocks.MAGMA_BLOCK);
    }

    private boolean isValidStandingPosition(Level world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (!state.isFaceSturdy(world, pos, Direction.UP)) {
            return false;
        }
        if (state.is(Blocks.BEDROCK)) {
            return false;
        }
        if (!world.getBlockState(pos.above()).isAir() || !world.getBlockState(pos.above(2)).isAir()) {
            return false;
        }
        return true;
//        return state.getBlock().isTopSolid(state) && state.getBlock().isFullCube(state) && state.getBlock().isOpaqueCube(state) && world.isAirBlock(pos.up()) && world.isAirBlock(pos.up(2));
//        return state.canOcclude();
    }

    private boolean isValidSpawnBed(Level world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BedBlock)) {
            return false;
        }
        Direction direction = Blocks.BLACK_BED.getBedDirection(state, world, pos);
        Block b1 = world.getBlockState(pos.below()).getBlock();
        Block b2 = world.getBlockState(pos.relative(direction.getOpposite()).below()).getBlock();
        Block b = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(Config.SPECIAL_BED_BLOCK.get()));
        if (b1 != b || b2 != b) {
            return false;
        }
        // Check if the bed is surrounded by 6 skulls
        if (!(world.getBlockState(pos.relative(direction)).getBlock() instanceof AbstractSkullBlock)) {   // @todo 1.14 other skulls!
            return false;
        }
        if (!(world.getBlockState(pos.relative(direction.getClockWise())).getBlock() instanceof AbstractSkullBlock)) {
            return false;
        }
        if (!(world.getBlockState(pos.relative(direction.getCounterClockWise())).getBlock() instanceof AbstractSkullBlock)) {
            return false;
        }
        if (!(world.getBlockState(pos.relative(direction.getOpposite(), 2)).getBlock() instanceof AbstractSkullBlock)) {
            return false;
        }
        if (!(world.getBlockState(pos.relative(direction.getOpposite()).relative(direction.getOpposite().getClockWise())).getBlock() instanceof AbstractSkullBlock)) {
            return false;
        }
        if (!(world.getBlockState(pos.relative(direction.getOpposite()).relative(direction.getOpposite().getCounterClockWise())).getBlock() instanceof AbstractSkullBlock)) {
            return false;
        }
        return true;
    }

    private BlockPos findValidTeleportLocation(Level world, BlockPos start) {
        int chunkX = start.getX()>>4;
        int chunkZ = start.getZ()>>4;
        int y = start.getY();
        BlockPos pos = findValidTeleportLocation(world, chunkX, chunkZ, y);
        if (pos != null) {
            return pos;
        }
        for (int r = 1 ; r < 50 ; r++) {
            for (int i = -r ; i < r ; i++) {
                pos = findValidTeleportLocation(world, chunkX + i, chunkZ - r, y);
                if (pos != null) {
                    return pos;
                }
                pos = findValidTeleportLocation(world, chunkX + r, chunkZ + i, y);
                if (pos != null) {
                    return pos;
                }
                pos = findValidTeleportLocation(world, chunkX + r - i, chunkZ + r, y);
                if (pos != null) {
                    return pos;
                }
                pos = findValidTeleportLocation(world, chunkX - r, chunkZ + r - i, y);
                if (pos != null) {
                    return pos;
                }
            }
        }
        return null;
    }

    private BlockPos findValidTeleportLocation(Level world, int chunkX, int chunkZ, int y) {
        BlockPos bestSpot = null;
        for (int dy = 0 ; dy < 255 ; dy++) {
            for (int x = 0 ; x < 16 ; x++) {
                for (int z = 0 ; z < 16 ; z++) {
                    if ((y + dy) < 250) {
                        BlockPos p = new BlockPos((chunkX << 4) + x, y + dy, (chunkZ << 4) + z);
                        if (isValidSpawnBed(world, p)) {
                            return p.above();
                        }
                        if (bestSpot == null && isValidStandingPosition(world, p)) {
                            bestSpot = p.above();
                        }
                    }
                    if ((y - dy) > 1) {
                        BlockPos p = new BlockPos((chunkX << 4) + x, y - dy, (chunkZ << 4) + z);
                        if (isValidSpawnBed(world, p)) {
                            return p.above();
                        }
                        if (bestSpot == null && isValidStandingPosition(world, p)) {
                            bestSpot = p.above();
                        }
                    }
                }
            }
        }
        return bestSpot;
    }

    @SubscribeEvent
    public void onPlayerSleepInBedEvent(PlayerSleepInBedEvent event) {
//        if (LostCityConfiguration.DIMENSION_ID == null) {
//            return;
//        }

        Level world = event.getEntity().getCommandSenderWorld();
        if (world.isClientSide) {
            return;
        }
        BlockPos bedLocation = event.getPos();
        if (bedLocation == null || !isValidSpawnBed(world, bedLocation)) {
            return;
        }

        if (world.dimension() == Registration.DIMENSION) {
            event.setResult(Player.BedSleepingProblem.OTHER_PROBLEM);
            ServerLevel destWorld = WorldTools.getOverworld(world);
            BlockPos location = findLocation(bedLocation, destWorld);
            CustomTeleporter.teleportToDimension(event.getEntity(), destWorld, location);
        } else {
            event.setResult(Player.BedSleepingProblem.OTHER_PROBLEM);
            ServerLevel destWorld = event.getEntity().getCommandSenderWorld().getServer().getLevel(Registration.DIMENSION);
            if (destWorld == null) {
                event.getEntity().sendSystemMessage(ComponentFactory.literal("Error finding Lost City dimension: " + LOSTCITY + "!").withStyle(ChatFormatting.RED));
            } else {
                BlockPos location = findLocation(bedLocation, destWorld);
                CustomTeleporter.teleportToDimension(event.getEntity(), destWorld, location);
            }
        }
    }

    private BlockPos findLocation(BlockPos bedLocation, ServerLevel destWorld) {
        BlockPos top = bedLocation.above(5);//destWorld.getHeight(Heightmap.Type.MOTION_BLOCKING, bedLocation).up(10);
        BlockPos location = top;
        while (top.getY() > 1 && destWorld.getBlockState(location).isAir()) {
            location = location.below();
        }
//        BlockPos location = findValidTeleportLocation(destWorld, top);
        if (destWorld.isEmptyBlock(location.below())) {
            // No place to teleport
            destWorld.setBlockAndUpdate(bedLocation, Blocks.COBBLESTONE.defaultBlockState());
        }
        return location.above(1);
    }
}
