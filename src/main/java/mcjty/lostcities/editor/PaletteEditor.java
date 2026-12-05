package mcjty.lostcities.editor;

import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.Tools;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.BuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import mcjty.lostcities.worldgen.lost.regassets.BuildingPartRE;
import mcjty.lostcities.worldgen.lost.regassets.PaletteRE;
import mcjty.lostcities.worldgen.lost.regassets.data.BlockEntry;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import mcjty.lostcities.worldgen.lost.regassets.data.PaletteEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class PaletteEditor {

    public static final int TOTAL_WEIGHT = 128;

    public record Entry(ResourceLocation part, char symbol, int uses, BlockState liveState, boolean rotated, ResourceLocation sharedSource,
                        Map<BlockState, Integer> weights) {
    }

    private final ServerLevel level;
    private final IDimensionInfo dimension;
    private final ChunkPartData data;
    private final ChunkPartData.Cell cell;
    private final PartUpdates workspace;
    private final EditPalettes editPalettes;
    private final BuildingPartRE asset;
    private final BuildingPart part;
    private final PaletteRE targetPalette;
    private final ResourceLocation sharedSource;
    private final boolean shared;
    private final CompiledPalette palette;
    private final char symbol;
    private final Map<BlockState, Integer> weights;

    private PaletteEditor(ServerLevel level, IDimensionInfo dimension, ChunkPartData data, ChunkPartData.Cell cell,
                          PartUpdates workspace, BuildingPartRE asset, boolean shared) throws IOException {
        this.level = level;
        this.dimension = dimension;
        this.data = data;
        this.cell = cell;
        this.workspace = workspace;
        this.editPalettes = new EditPalettes(workspace);
        this.asset = asset;
        this.part = new BuildingPart(asset);
        this.symbol = PartUpdater.sourceSymbol(asset, cell.sourceIndex());
        BuildingInfo info = BuildingInfo.getBuildingInfo(PartUpdater.paletteCoord(level, cell.placement()), dimension);
        EditPalettes.Selection selection = editPalettes.select(level, info, part, symbol);
        this.palette = selection.palette();
        this.sharedSource = selection.sharedSource();
        this.shared = shared;
        if (shared && (sharedSource == null || symbol == ' ')) {
            throw new IllegalArgumentException("This cell has no editable shared palette symbol.");
        }
        this.targetPalette = shared ? editPalettes.asset(level, sharedSource) : editPalettes.localAsset(level, asset);
        this.weights = palette.getWeights(symbol);
    }

    public static PaletteEditor open(ServerLevel level, IDimensionInfo dimension, LevelChunk chunk, ChunkPartData data,
                                     BlockPos pos, boolean shared) throws IOException {
        ChunkPartData.Cell cell = data.cellAt(chunk, pos);
        if (cell == null) {
            throw new IllegalArgumentException("This position has no recorded part cell.");
        }
        ResourceLocation id = DataTools.fromName(cell.placement().partName());
        BuildingPartRE original = level.registryAccess().registryOrThrow(CustomRegistries.PART_REGISTRY_KEY).get(id);
        if (original == null) {
            throw new IllegalArgumentException("Part " + id + " is missing from the active datapacks.");
        }
        PartUpdates workspace = PartUpdates.open();
        BuildingPartRE override = workspace.read(id);
        BuildingPartRE source = override == null ? original : override;
        PartUpdater.checkDimensions(cell.placement(), source);
        return new PaletteEditor(level, dimension, data, cell, workspace, source.setRegistryName(id), shared);
    }

    public Entry inspect() {
        int uses = 0;
        for (String slice : asset.getSlices()) {
            for (int i = 0; i < slice.length(); i++) {
                if (slice.charAt(i) == symbol) {
                    uses++;
                }
            }
        }
        return new Entry(part.getId(), symbol, uses, cell.current(), cell.placement().rotatesBlocks(), sharedSource,
                Collections.unmodifiableMap(weights));
    }

    public ResourceLocation targetId() {
        return shared ? sharedSource : part.getId();
    }

    public void requireSharedTarget(ResourceLocation expected, int expectedSymbol) {
        if (!expected.equals(sharedSource) || expectedSymbol != symbol) {
            throw new IllegalArgumentException("The shared palette or symbol at this position changed. Inspect it again.");
        }
    }

    public void set(BlockState state) throws IOException {
        change(Map.of(state, TOTAL_WEIGHT));
    }

    public void add(BlockState state, int weight) throws IOException {
        if (weights.isEmpty()) {
            throw new IllegalArgumentException("Set a block state before adding weighted choices.");
        }
        if (weights.containsKey(state)) {
            throw new IllegalArgumentException("That block state is already a choice. Use weight to adjust it.");
        }
        change(rescale(state, weight));
    }

    public void weight(BlockState state, int weight) throws IOException {
        requireChoice(state);
        if (weights.size() == 1) {
            throw new IllegalArgumentException("Add a second choice before adjusting weights.");
        }
        change(rescale(state, weight));
    }

    public void remove(BlockState state) throws IOException {
        requireChoice(state);
        if (weights.size() == 1) {
            throw new IllegalArgumentException("Use set to replace the last block state.");
        }
        change(rescale(state, 0));
    }

    public void split(BlockState state) throws IOException {
        Set<Character> used = PartUpdater.usedSymbols(asset, targetPalette);
        used.addAll(palette.getCharacters());
        for (ChunkPartData.Placement placement : data.placements()) {
            if (!placement.equals(cell.placement()) && part.getId().equals(DataTools.fromName(placement.partName()))) {
                used.addAll(compilePalette(placement).getCharacters());
            }
        }
        char newSymbol = PartUpdater.allocateSymbol(used);
        save(newSymbol, Map.of(state, TOTAL_WEIGHT), Map.of(cell.sourceIndex(), newSymbol), null, null);
    }

    private CompiledPalette compilePalette(ChunkPartData.Placement placement) {
        BuildingInfo info = BuildingInfo.getBuildingInfo(PartUpdater.paletteCoord(level, placement), dimension);
        return editPalettes.compile(level, info, part);
    }

    private void requireChoice(BlockState state) {
        if (!weights.containsKey(state)) {
            throw new IllegalArgumentException("That block state is missing from this symbol's choices.");
        }
    }

    private Map<BlockState, Integer> rescale(BlockState selected, int weight) {
        int remaining = TOTAL_WEIGHT - weight;
        int count = weights.size() - (weights.containsKey(selected) ? 1 : 0);
        if (remaining < count) {
            throw new IllegalArgumentException("Leave at least one of the 128 slots for each other choice.");
        }

        // Keep one slot per remaining choice and distribute the spare slots proportionally.
        int slots = remaining - count;
        int originalSpare = TOTAL_WEIGHT - weights.getOrDefault(selected, 0) - count;
        int total = originalSpare == 0 ? count : originalSpare;
        int seen = 0;
        int assigned = 0;
        Map<BlockState, Integer> next = new LinkedHashMap<>();
        for (Map.Entry<BlockState, Integer> entry : weights.entrySet()) {
            if (entry.getKey() == selected) {
                if (weight > 0) {
                    next.put(selected, weight);
                }
            } else {
                seen += originalSpare == 0 ? 1 : entry.getValue() - 1;
                int share = slots * seen / total;
                next.put(entry.getKey(), 1 + share - assigned);
                assigned = share;
            }
        }
        if (weight > 0 && !weights.containsKey(selected)) {
            next.put(selected, weight);
        }
        return next;
    }

    private void change(Map<BlockState, Integer> choices) throws IOException {
        if (symbol == ' ') {
            throw new IllegalArgumentException("Space is reserved for empty part cells. Use split to give this cell its own symbol.");
        }
        PaletteEntry existing = null;
        if (targetPalette != null) {
            for (PaletteEntry entry : targetPalette.getPaletteEntries()) {
                if (entry.getChr().charAt(0) == symbol) {
                    existing = entry;
                }
            }
        }
        Palette.Info info = shared && existing != null
                ? new Palette.Info(existing.getMob(), existing.getLoot(), Boolean.TRUE.equals(existing.getTorch()), existing.getTag())
                : palette.getInfo(symbol);
        if (info != null && info.isSpecial() && choices.keySet().stream().anyMatch(state -> weights.keySet().stream().noneMatch(old -> old.getBlock() == state.getBlock()))) {
            throw new IllegalArgumentException("This symbol has generation hooks. Use a state of one of its existing blocks, or split this cell.");
        }
        String damaged = existing == null ? null : existing.getDamaged();
        save(symbol, choices, Map.of(), info, damaged);
    }

    private void save(char symbol, Map<BlockState, Integer> choices, Map<Integer, Character> edits, Palette.Info info,
                      String damaged) throws IOException {
        List<PaletteEntry> entries = targetPalette == null ? new ArrayList<>() : new ArrayList<>(targetPalette.getPaletteEntries());
        entries.removeIf(entry -> entry.getChr().charAt(0) == symbol);
        boolean single = choices.size() == 1;
        Optional<String> block = single ? Optional.of(Tools.stateToString(choices.keySet().iterator().next())) : Optional.empty();
        Optional<List<BlockEntry>> blocks = single ? Optional.empty() : Optional.of(choices.entrySet().stream()
                .map(e -> new BlockEntry(e.getValue(), Tools.stateToString(e.getKey()))).toList());
        entries.add(new PaletteEntry(Character.toString(symbol), block, Optional.empty(), Optional.empty(), blocks,
                Optional.ofNullable(damaged), Optional.ofNullable(info == null ? null : info.mobId()),
                Optional.ofNullable(info == null ? null : info.loot()), info != null && info.isTorch() ? Optional.of(true) : Optional.empty(),
                Optional.ofNullable(info == null ? null : info.tag())));
        PaletteRE replacement = new PaletteRE(entries);
        if (shared) {
            workspace.writePalette(sharedSource, replacement);
        } else {
            workspace.write(part.getId(), PartUpdater.replace(asset, edits, replacement));
        }
    }
}
