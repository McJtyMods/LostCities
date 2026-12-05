package mcjty.lostcities.editor;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.Tools;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.LostCityTerrainFeature;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.BuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.regassets.BuildingPartRE;
import mcjty.lostcities.worldgen.lost.regassets.PaletteRE;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import mcjty.lostcities.worldgen.lost.regassets.data.PaletteEntry;
import net.minecraft.core.Registry;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class PartUpdater {

    public record Result(Path directory, int exported, List<String> conflicts, List<String> errors) {
    }

    private record Occurrence(ChunkPartData.Placement placement, int bottom) {
    }

    private PartUpdater() {
    }

    public static Result export(ServerLevel level, IDimensionInfo dimension, LevelChunk chunk, ChunkPartData data) throws IOException {
        Map<ResourceLocation, List<ChunkPartData.Cell>> changes = new LinkedHashMap<>();
        for (ChunkPartData.Cell cell : data.findChanges(chunk, level.holderLookup(Registries.BLOCK))) {
            ResourceLocation id = DataTools.fromName(cell.placement().partName());
            changes.computeIfAbsent(id, key -> new ArrayList<>()).add(cell);
        }

        Registry<BuildingPartRE> parts = level.registryAccess().registryOrThrow(CustomRegistries.PART_REGISTRY_KEY);
        PartUpdates workspace = PartUpdates.open();
        EditPalettes editPalettes = new EditPalettes(workspace);
        int exported = 0;
        List<String> conflicts = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Map.Entry<ResourceLocation, List<ChunkPartData.Cell>> entry : changes.entrySet()) {
            ResourceLocation id = entry.getKey();
            try {
                BuildingPartRE original = parts.get(id);
                if (original == null) {
                    throw new IllegalArgumentException("part is missing from the active datapacks");
                }
                BuildingPartRE edited = workspace.read(id);
                List<BuildingPartRE> replacements = updatePart(level, dimension, data, editPalettes, edited == null ? original : edited,
                        id, entry.getValue());
                if (replacements.size() > 1) {
                    Path directory = workspace.writeAlternatives(id, replacements);
                    conflicts.add(id + " in " + workspace.root().relativize(directory));
                    exported += replacements.size();
                } else if (!replacements.isEmpty()) {
                    workspace.write(id, replacements.get(0));
                    exported++;
                }
            } catch (RuntimeException | IOException e) {
                LostCities.LOGGER.warn("Could not export Lost Cities part {}", id, e);
                errors.add(id + " (" + e.getMessage() + ")");
            }
        }
        return new Result(workspace.root(), exported, conflicts, errors);
    }

    private static List<BuildingPartRE> updatePart(ServerLevel level, IDimensionInfo dimension, ChunkPartData data,
                                                   EditPalettes editPalettes, BuildingPartRE original, ResourceLocation id,
                                                   List<ChunkPartData.Cell> changes) {
        BuildingPart part = new BuildingPart(original.setRegistryName(id));
        LostCityTerrainFeature feature = dimension.getFeature();
        PaletteRE local = editPalettes.localAsset(level, original);
        Set<Character> used = usedSymbols(original, local);
        Map<ChunkCoord, CompiledPalette> palettes = new HashMap<>();
        for (ChunkPartData.Placement placement : data.placements()) {
            if (id.equals(DataTools.fromName(placement.partName()))) {
                ChunkCoord coord = paletteCoord(level, placement);
                CompiledPalette palette = palettes.computeIfAbsent(coord,
                        key -> editPalettes.compile(level, BuildingInfo.getBuildingInfo(key, dimension), part));
                used.addAll(palette.getCharacters());
            }
        }

        Map<ChunkPartData.Material, Character> additions = new LinkedHashMap<>();
        Map<ChunkPartData.Placement, Map<ChunkPartData.Material, List<Character>>> symbols = new HashMap<>();
        Map<Occurrence, Map<Integer, Character>> occurrences = new LinkedHashMap<>();
        for (ChunkPartData.Cell cell : changes) {
            ChunkPartData.Placement placement = cell.placement();
            if (part.getXSize() != placement.xSize() || part.getZSize() != placement.zSize()
                    || part.getSliceCount() != placement.slices()) {
                throw new IllegalArgumentException("part dimensions changed since the chunk was generated");
            }
            int sliceSize = part.getXSize() * part.getZSize();
            int y = cell.sourceIndex() / sliceSize;
            char initial = sourceSymbol(original, cell.sourceIndex());
            CompiledPalette palette = palettes.get(paletteCoord(level, placement));
            if (cell.compareTemplateData()) {
                var info = palette.getInfo(initial);
                if (BlockEntityTemplate.hasGenerationHook(info) || Objects.equals(cell.blockEntity(),
                        BlockEntityTemplate.expected(level.registryAccess(), cell.current(), BlockEntityTemplate.payload(info)))) {
                    continue;
                }
            }
            Map<ChunkPartData.Material, List<Character>> reversePalette = symbols.computeIfAbsent(placement,
                    key -> reversePalette(level.registryAccess(), palette, feature, key));
            BlockState desired = cell.current();
            if (desired.isAir()) {
                desired = switch (placement.mode()) {
                    case HARD_AIR_PART -> Blocks.STRUCTURE_VOID.defaultBlockState();
                    case PART, WATER_LEVEL_PART -> Blocks.CAVE_AIR.defaultBlockState();
                    case BRIDGE, SUPPORT, SCATTERED_SUPPORT -> Blocks.AIR.defaultBlockState();
                };
            }
            Character symbol = findSymbol(reversePalette, new ChunkPartData.Material(desired, cell.blockEntity()), initial);
            if (symbol == null) {
                BlockState state = untransform(feature, placement, desired);
                symbol = additions.computeIfAbsent(new ChunkPartData.Material(state, cell.blockEntity()), s -> allocateSymbol(used));
            }

            Occurrence occurrence = new Occurrence(placement, cell.worldY() - y);
            occurrences.computeIfAbsent(occurrence, key -> new LinkedHashMap<>()).put(cell.sourceIndex(), symbol);
        }
        List<BuildingPartRE> result = new ArrayList<>();
        Set<Map<Integer, Character>> variants = mergeOccurrences(occurrences);
        for (Map<Integer, Character> edits : variants) {
            if (variants.size() > 1 || edits.entrySet().stream().anyMatch(e -> e.getValue() != sourceSymbol(original, e.getKey()))) {
                result.add(replace(original, local, edits, additions));
            }
        }
        return result;
    }

    static ChunkCoord paletteCoord(ServerLevel level, ChunkPartData.Placement placement) {
        return new ChunkCoord(level.dimension(), placement.paletteX(), placement.paletteZ());
    }

    static Set<Character> usedSymbols(BuildingPartRE part, PaletteRE local) {
        Set<Character> used = new HashSet<>();
        used.add(' ');
        for (String slice : part.getSlices()) {
            for (int i = 0; i < slice.length(); i++) {
                used.add(slice.charAt(i));
            }
        }
        if (local != null) {
            for (PaletteEntry entry : local.getPaletteEntries()) {
                used.add(entry.getChr().charAt(0));
                String alias = entry.getFrompalette();
                if (alias != null && !alias.isEmpty()) {
                    used.add(alias.charAt(0));
                }
            }
        }
        return used;
    }

    private static Map<ChunkPartData.Material, List<Character>> reversePalette(HolderLookup.Provider registries, CompiledPalette palette,
                                                                 LostCityTerrainFeature feature, ChunkPartData.Placement placement) {
        Map<ChunkPartData.Material, List<Character>> symbols = new HashMap<>();
        List<Character> characters = palette.getCharacters().stream().sorted(Comparator.reverseOrder()).toList();
        for (char symbol : characters) {
            Set<BlockState> states = palette.getAll(symbol);
            if (states.size() == 1) {
                BlockState state = transform(feature, placement, states.iterator().next());
                if (symbol != ' ' || state.isAir()) {
                    var info = palette.getInfo(symbol);
                    if (state.hasBlockEntity() && BlockEntityTemplate.hasGenerationHook(info)) {
                        continue;
                    }
                    CompoundTag tag = BlockEntityTemplate.expected(registries, state, BlockEntityTemplate.payload(info));
                    List<Character> candidates = symbols.computeIfAbsent(new ChunkPartData.Material(state, tag), s -> new ArrayList<>());
                    // Special entries may run generation hooks, so prefer a plain mapping.
                    if (info == null) {
                        candidates.add(0, symbol);
                    } else {
                        candidates.add(symbol);
                    }
                }
            }
        }
        return symbols;
    }

    private static Character findSymbol(Map<ChunkPartData.Material, List<Character>> palette, ChunkPartData.Material desired, char initial) {
        List<Character> candidates = palette.getOrDefault(desired, List.of());
        if (candidates.contains(initial)) {
            return initial;
        }
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    static BlockState transform(LostCityTerrainFeature feature, ChunkPartData.Placement placement, BlockState state) {
        return placement.rotatesBlocks() ? feature.transformBlockState(placement.transform(), state) : state;
    }

    private static BlockState untransform(LostCityTerrainFeature feature, ChunkPartData.Placement placement, BlockState state) {
        if (transform(feature, placement, state) == state) {
            return state;
        }
        for (BlockState candidate : state.getBlock().getStateDefinition().getPossibleStates()) {
            if (transform(feature, placement, candidate) == state) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("block state cannot be represented in this orientation: " + Tools.stateToString(state));
    }

    static char allocateSymbol(Set<Character> used) {
        // Reserve new symbols in the BMP private-use range to avoid conventional palette characters.
        for (char c = '\uE000'; c <= '\uF8FF'; c++) {
            if (used.add(c)) {
                return c;
            }
        }
        throw new IllegalArgumentException("no free local palette characters");
    }

    private static Set<Map<Integer, Character>> mergeOccurrences(Map<Occurrence, Map<Integer, Character>> occurrences) {
        Map<Integer, Character> common = new LinkedHashMap<>();
        Set<Integer> conflicts = new HashSet<>();
        for (Map<Integer, Character> edits : occurrences.values()) {
            edits.forEach((cell, symbol) -> {
                Character previous = common.putIfAbsent(cell, symbol);
                if (previous != null && !previous.equals(symbol)) {
                    conflicts.add(cell);
                }
            });
        }
        if (conflicts.isEmpty()) {
            return Set.of(common);
        }
        common.keySet().removeAll(conflicts);
        Set<Map<Integer, Character>> alternatives = new LinkedHashSet<>();
        for (Map<Integer, Character> edits : occurrences.values()) {
            if (edits.keySet().stream().anyMatch(conflicts::contains)) {
                Map<Integer, Character> alternative = new LinkedHashMap<>(common);
                alternative.putAll(edits);
                alternatives.add(alternative);
            }
        }
        return alternatives;
    }

    private static BuildingPartRE replace(BuildingPartRE original, PaletteRE local, Map<Integer, Character> edits,
                                          Map<ChunkPartData.Material, Character> additions) {
        Set<Character> chosen = new HashSet<>(edits.values());
        List<PaletteEntry> newEntries = new ArrayList<>();
        additions.forEach((material, symbol) -> {
            if (chosen.contains(symbol)) {
                newEntries.add(new PaletteEntry(symbol.toString(), Optional.of(Tools.stateToString(material.state())), Optional.empty(),
                        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.ofNullable(material.blockEntity())));
            }
        });
        if (newEntries.isEmpty()) {
            return replace(original, edits, null);
        }
        if (local != null) {
            newEntries.addAll(0, local.getPaletteEntries());
        }
        return replace(original, edits, new PaletteRE(newEntries));
    }

    static BuildingPartRE replace(BuildingPartRE original, Map<Integer, Character> edits, PaletteRE inline) {
        List<List<String>> slices = new ArrayList<>();
        int cell = 0;
        for (String slice : original.getSlices()) {
            List<String> rows = new ArrayList<>();
            for (int z = 0; z < original.getzSize(); z++) {
                StringBuilder row = new StringBuilder(original.getxSize());
                for (int x = 0; x < original.getxSize(); x++) {
                    row.append(edits.getOrDefault(cell++, slice.charAt(z * original.getxSize() + x)).charValue());
                }
                rows.add(row.toString());
            }
            slices.add(rows);
        }
        // The loader accepts an inline palette or a reference. An edited palette includes the referenced entries.
        Optional<String> reference = inline == null ? Optional.ofNullable(original.getRefPaletteName()) : Optional.empty();
        PaletteRE local = inline == null ? original.getLocalPalette() : inline;
        return new BuildingPartRE(original.getxSize(), original.getzSize(), slices, reference,
                Optional.ofNullable(local), Optional.ofNullable(original.getMetadata()));
    }

    static char sourceSymbol(BuildingPartRE part, int index) {
        int sliceSize = part.getxSize() * part.getzSize();
        return part.getSlices()[index / sliceSize].charAt(index % sliceSize);
    }

    static void checkDimensions(ChunkPartData.Placement placement, BuildingPartRE part) {
        if (part.getxSize() != placement.xSize() || part.getzSize() != placement.zSize() || part.getSlices().length != placement.slices()) {
            throw new IllegalArgumentException("part dimensions differ from the recorded placement");
        }
        for (String slice : part.getSlices()) {
            if (slice.length() != placement.xSize() * placement.zSize()) {
                throw new IllegalArgumentException("part has a malformed slice");
            }
        }
    }
}
