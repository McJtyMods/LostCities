package mcjty.lostcities.editor;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.api.ILostCities;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.LostCityTerrainFeature;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.BuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import mcjty.lostcities.worldgen.lost.regassets.BuildingPartRE;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

public final class PartPreview {

    public record RefreshResult(boolean editMode, int chunks, long blocks, Set<String> errors) {
    }

    public record RevertResult(int blocks, int files, Path archive) {
    }

    private record Override(BuildingPartRE original, BuildingPartRE updated, boolean invalid) {
    }

    private record AuthoredPart(BuildingPartRE part, CompiledPalette palette) {
    }

    private record Rendering(HolderLookup.Provider registries, ChunkPartData.Placement placement, BuildingInfo info, LostCityTerrainFeature feature,
                             BuildingPartRE original, BuildingPartRE updated, BuildingPart updatedPart,
                             CompiledPalette originalPalette, CompiledPalette updatedPalette,
                             Map<ChunkPartData.Material, ChunkPartData.Material> entityMaterials) {

        private ChunkPartData.Material material(int index, BlockPos pos, ChunkPartData.Material baseline, Random random) {
            char before = PartUpdater.sourceSymbol(original, index);
            char after = PartUpdater.sourceSymbol(updated, index);
            CompoundTag payload = BlockEntityTemplate.payload(updatedPalette.getInfo(after));
            if (originalPalette.hasSameBlocks(before, updatedPalette, after) && torch(originalPalette, before) == torch(updatedPalette, after)) {
                return Objects.equals(BlockEntityTemplate.payload(originalPalette.getInfo(before)), payload)
                        ? baseline : materialWithData(baseline.state(), payload);
            }
            random.setSeed(info.provider.getSeed() ^ Mth.getSeed(pos));
            BlockState state = updatedPalette.get(after, random);
            if (state == null && after == ' ') {
                return materialWithData(Blocks.AIR.defaultBlockState(), null);
            }
            if (state == null) {
                throw new IllegalArgumentException("undefined palette symbol '" + after + "' in " + updated.getRegistryName());
            }
            state = PartUpdater.transform(feature, placement, state);
            if (state.is(Blocks.STRUCTURE_VOID)) {
                if (placement.mode() != ChunkPartData.Mode.HARD_AIR_PART && placement.mode() != ChunkPartData.Mode.WATER_LEVEL_PART
                        && originalPalette.isFixedState(before, state)) {
                    return baseline;
                }
                if (placement.mode() == ChunkPartData.Mode.WATER_LEVEL_PART && !info.profile.AVOID_FOLIAGE
                        && !updatedPart.getMetaBoolean(ILostCities.META_NOWATER)
                        && !updatedPart.getMetaBoolean(ILostCities.META_FORCEDAIR) && pos.getY() < info.waterLevel) {
                    return materialWithData(feature.liquid, null);
                }
                return materialWithData(Blocks.AIR.defaultBlockState(), null);
            }
            if (state == Blocks.AIR.defaultBlockState() && placement.mode() != ChunkPartData.Mode.BRIDGE
                    && placement.mode() != ChunkPartData.Mode.SCATTERED_SUPPORT && originalPalette.isFixedState(before, state)) {
                return baseline;
            }
            if (placement.mode() != ChunkPartData.Mode.BRIDGE && placement.mode() != ChunkPartData.Mode.SUPPORT
                    && placement.mode() != ChunkPartData.Mode.SCATTERED_SUPPORT && state == feature.liquid && info.profile.AVOID_WATER) {
                return materialWithData(Blocks.AIR.defaultBlockState(), null);
            }
            if (torch(updatedPalette, after) && !info.profile.GENERATE_LIGHTING
                    && placement.mode() != ChunkPartData.Mode.SUPPORT && placement.mode() != ChunkPartData.Mode.SCATTERED_SUPPORT) {
                return materialWithData(Blocks.AIR.defaultBlockState(), null);
            }
            return materialWithData(state, payload);
        }

        private ChunkPartData.Material materialWithData(BlockState state, CompoundTag payload) {
            if (!state.hasBlockEntity()) {
                return new ChunkPartData.Material(state, null);
            }
            return entityMaterials.computeIfAbsent(new ChunkPartData.Material(state, payload),
                    key -> new ChunkPartData.Material(state, BlockEntityTemplate.expected(registries, state, payload)));
        }

        private static boolean torch(CompiledPalette palette, char symbol) {
            Palette.Info info = palette.getInfo(symbol);
            return info != null && info.isTorch();
        }
    }

    private PartPreview() {
    }

    public static RefreshResult refresh(MinecraftServer server) throws IOException {
        Map<ResourceKey<Level>, IDimensionInfo> dimensions = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            IDimensionInfo dimension = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
            if (dimension != null && dimension.getProfile().EDITMODE) {
                dimensions.put(level.dimension(), dimension);
            }
        }
        if (dimensions.isEmpty()) {
            return new RefreshResult(false, 0, 0, Set.of());
        }
        PartUpdates workspace = PartUpdates.open();
        EditPalettes palettes = new EditPalettes(workspace);
        Registry<BuildingPartRE> registry = server.registryAccess().registryOrThrow(CustomRegistries.PART_REGISTRY_KEY);
        Map<ResourceLocation, Override> overrides = new HashMap<>();
        Set<String> errors = new LinkedHashSet<>();
        int chunks = 0;
        long blocks = 0;
        for (LevelChunk chunk : ChunkPartData.loadedChunks(server).toList()) {
            ServerLevel level = (ServerLevel) chunk.getLevel();
            IDimensionInfo dimension = dimensions.get(level.dimension());
            ChunkPartData data = ChunkPartData.get(chunk);
            if (dimension == null || data == null || !data.hasBaseline()) {
                continue;
            }
            try {
                int changed = refreshChunk(workspace, palettes, registry, overrides, errors, chunk, level, dimension, data);
                if (changed > 0) {
                    chunks++;
                    blocks += changed;
                }
            } catch (RuntimeException e) {
                String error = level.dimension().location() + " " + chunk.getPos() + " (" + e.getMessage() + ")";
                errors.add(error);
                LostCities.LOGGER.warn("Could not refresh Lost Cities chunk {}", error, e);
            }
        }
        return new RefreshResult(true, chunks, blocks, errors);
    }

    private static int refreshChunk(PartUpdates workspace, EditPalettes palettes, Registry<BuildingPartRE> registry,
                                    Map<ResourceLocation, Override> overrides, Set<String> errors, LevelChunk chunk,
                                    ServerLevel level, IDimensionInfo dimension, ChunkPartData data) {
        Map<ChunkPartData.Placement, Rendering> renderings = new HashMap<>();
        Set<ChunkPartData.Placement> invalid = new LinkedHashSet<>();
        for (ChunkPartData.Placement placement : data.placements()) {
            ResourceLocation id = DataTools.fromName(placement.partName());
            Override override = overrides.computeIfAbsent(id, key -> readOverride(workspace, registry, key, palettes.hasOverrides(), errors));
            if (override.invalid()) {
                invalid.add(placement);
            } else if (override.updated() != null) {
                try {
                    renderings.computeIfAbsent(placement, key -> rendering(level, dimension, key, override, palettes));
                } catch (RuntimeException e) {
                    errors.add(id + " (" + e.getMessage() + ")");
                    invalid.add(placement);
                }
            }
        }
        if (renderings.isEmpty() && !data.hasPreview()) {
            return 0;
        }
        Random random = new Random();
        return data.repaint(chunk, authoredBlockEntities(level, dimension, registry), (placement, source, pos, original, previous) -> {
            if (invalid.contains(placement)) {
                return previous;
            }
            Rendering rendering = renderings.get(placement);
            return rendering == null ? original : rendering.material(source, pos, original, random);
        });
    }

    private static Override readOverride(PartUpdates workspace, Registry<BuildingPartRE> registry, ResourceLocation id,
                                         boolean sharedOverrides, Set<String> errors) {
        try {
            BuildingPartRE updated = workspace.read(id);
            if (updated == null && !sharedOverrides) {
                return new Override(null, null, false);
            }
            BuildingPartRE original = registry.get(id);
            if (original == null) {
                throw new IllegalArgumentException("part is missing from the active datapacks");
            }
            return new Override(original, (updated == null ? original : updated).setRegistryName(id), false);
        } catch (IOException | RuntimeException e) {
            errors.add(id + " (" + e.getMessage() + ")");
            return new Override(null, null, true);
        }
    }

    private static Rendering rendering(ServerLevel level, IDimensionInfo dimension, ChunkPartData.Placement placement, Override override,
                                       EditPalettes palettes) {
        PartUpdater.checkDimensions(placement, override.original());
        PartUpdater.checkDimensions(placement, override.updated());
        BuildingPart original = new BuildingPart(override.original().setRegistryName(override.updated().getRegistryName()));
        BuildingPart updated = override.original() == override.updated() ? original : new BuildingPart(override.updated());
        BuildingInfo info = BuildingInfo.getBuildingInfo(PartUpdater.paletteCoord(level, placement), dimension);
        LostCityTerrainFeature feature = dimension.getFeature();
        CompiledPalette originalPalette = feature.computePalette(info, original);
        CompiledPalette updatedPalette = palettes.compile(level, info, updated);
        for (String slice : override.updated().getSlices()) {
            for (int i = 0; i < slice.length(); i++) {
                char symbol = slice.charAt(i);
                if (symbol != ' ' && !updatedPalette.isDefined(symbol)) {
                    throw new IllegalArgumentException("undefined palette symbol '" + symbol + "'");
                }
            }
        }
        return new Rendering(level.registryAccess(), placement, info, feature, override.original(), override.updated(), updated, originalPalette, updatedPalette, new HashMap<>());
    }

    private static ChunkPartData.OriginalBlockEntity authoredBlockEntities(ServerLevel level, IDimensionInfo dimension,
                                                                         Registry<BuildingPartRE> registry) {
        Map<ChunkPartData.Placement, AuthoredPart> originals = new HashMap<>();
        LostCityTerrainFeature feature = dimension.getFeature();
        return (placement, source, state) -> {
            AuthoredPart authored = originals.computeIfAbsent(placement, key -> {
                ResourceLocation id = DataTools.fromName(key.partName());
                BuildingPartRE part = registry.get(id);
                if (part == null) {
                    return null;
                }
                try {
                    PartUpdater.checkDimensions(key, part);
                } catch (IllegalArgumentException e) {
                    return null;
                }
                BuildingInfo info = BuildingInfo.getBuildingInfo(PartUpdater.paletteCoord(level, key), dimension);
                return new AuthoredPart(part, feature.computePalette(info, new BuildingPart(part.setRegistryName(id))));
            });
            if (authored == null) {
                return null;
            }
            char symbol = PartUpdater.sourceSymbol(authored.part(), source);
            Palette.Info entry = authored.palette().getInfo(symbol);
            if (BlockEntityTemplate.hasGenerationHook(entry) || authored.palette().getAll(symbol).stream()
                    .noneMatch(candidate -> PartUpdater.transform(feature, placement, candidate).getBlock() == state.getBlock())) {
                return null;
            }
            return BlockEntityTemplate.expected(level.registryAccess(), state, BlockEntityTemplate.payload(entry));
        };
    }

    public static RevertResult revert(LevelChunk chunk, ChunkPartData data, IDimensionInfo dimension) throws IOException {
        List<ResourceLocation> parts = new ArrayList<>();
        for (ChunkPartData.Placement placement : data.placements()) {
            parts.add(DataTools.fromName(placement.partName()));
        }
        PartUpdates.Archive archive = PartUpdates.open().archive(parts);
        ServerLevel level = (ServerLevel) chunk.getLevel();
        Registry<BuildingPartRE> registry = level.registryAccess().registryOrThrow(CustomRegistries.PART_REGISTRY_KEY);
        int blocks = data.repaint(chunk, authoredBlockEntities(level, dimension, registry), null);
        return new RevertResult(blocks, archive.files(), archive.directory());
    }
}
