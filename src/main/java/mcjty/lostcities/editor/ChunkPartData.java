package mcjty.lostcities.editor;

import com.google.common.collect.MapMaker;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** Placement and original block data used by the chunk editor. */
public final class ChunkPartData {

    private static final String TAG = "lostcities:part_updates";
    // The full chunk takes ownership of the same ChunkPos instance as its proto chunk.
    // Weak identity keys keep dimensions and distinct instances separate and release unloaded data.
    private static final Map<ChunkPos, ChunkPartData> CHUNKS = new MapMaker().weakKeys().makeMap();
    private static final Map<LevelChunk, ChunkPartData> PREVIEWABLE_CHUNKS = new MapMaker().weakKeys().makeMap();

    public enum Mode {
        PART, HARD_AIR_PART, BRIDGE, SUPPORT, SCATTERED_SUPPORT, WATER_LEVEL_PART
    }

    public record Placement(String partName, int y, int paletteX, int paletteZ, Transform transform, Mode mode,
                            int xSize, int zSize, int slices) {

        public boolean rotatesBlocks() {
            return transform != Transform.ROTATE_NONE && mode != Mode.BRIDGE && mode != Mode.SCATTERED_SUPPORT;
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putString("part", partName);
            tag.putInt("y", y);
            tag.putInt("paletteX", paletteX);
            tag.putInt("paletteZ", paletteZ);
            tag.putString("transform", transform.name());
            tag.putString("mode", mode.name());
            tag.putInt("width", xSize);
            tag.putInt("depth", zSize);
            tag.putInt("height", slices);
            return tag;
        }

        private static Placement load(CompoundTag tag) {
            return new Placement(tag.getString("part"), tag.getInt("y"), tag.getInt("paletteX"), tag.getInt("paletteZ"),
                    Transform.valueOf(tag.getString("transform")), Mode.valueOf(tag.getString("mode")),
                    tag.getInt("width"), tag.getInt("depth"), tag.getInt("height"));
        }
    }

    record Material(BlockState state, @Nullable CompoundTag blockEntity) {
    }

    record Cell(Placement placement, int sourceIndex, int worldY, BlockState current, @Nullable CompoundTag blockEntity,
                boolean compareTemplateData) {
    }

    @FunctionalInterface
    interface Preview {

        Material material(Placement placement, int sourceIndex, BlockPos pos, Material original, Material previous);
    }

    @FunctionalInterface
    interface OriginalBlockEntity {

        @Nullable CompoundTag data(Placement placement, int sourceIndex, BlockState state);
    }

    private record Baseline(ListTag palette, int[] states, @Nullable Int2ObjectMap<CompoundTag> blockEntities) {

        @Nullable
        private CompoundTag blockEntity(int index) {
            return blockEntities == null ? null : blockEntities.get(index);
        }
    }

    private final List<Placement> placements;
    // Triples of packed chunk position, placement index and index in the source part.
    private final int[] cells;
    private volatile Baseline baseline;
    // Pairs of tracked cell index and palette index for cells differing from the original generation.
    private volatile Baseline preview;

    private ChunkPartData(List<Placement> placements, int[] cells) {
        this.placements = List.copyOf(placements);
        this.cells = cells;
    }

    private ChunkPartData(CompoundTag tag) {
        List<Placement> parts = new ArrayList<>();
        for (Tag placement : tag.getList("parts", Tag.TAG_COMPOUND)) {
            parts.add(Placement.load((CompoundTag) placement));
        }
        placements = List.copyOf(parts);
        cells = tag.getIntArray("cells");
        if (tag.contains("baseline", Tag.TAG_INT_ARRAY)) {
            baseline = new Baseline(tag.getList("states", Tag.TAG_COMPOUND), tag.getIntArray("baseline"), loadBlockEntities(tag, "blockEntities"));
        }
        if (tag.contains("preview", Tag.TAG_INT_ARRAY)) {
            preview = new Baseline(tag.getList("previewStates", Tag.TAG_COMPOUND), tag.getIntArray("preview"),
                    loadBlockEntities(tag, "previewBlockEntities"));
        }
    }

    private CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        ListTag parts = new ListTag();
        placements.forEach(p -> parts.add(p.save()));
        tag.put("parts", parts);
        tag.putIntArray("cells", cells);
        Baseline snapshot = baseline;
        if (snapshot != null) {
            tag.put("states", snapshot.palette());
            tag.putIntArray("baseline", snapshot.states());
            saveBlockEntities(tag, "blockEntities", snapshot.blockEntities());
        }
        Baseline applied = preview;
        if (applied != null) {
            tag.put("previewStates", applied.palette());
            tag.putIntArray("preview", applied.states());
            saveBlockEntities(tag, "previewBlockEntities", applied.blockEntities());
        }
        return tag;
    }

    List<Placement> placements() {
        return placements;
    }

    public static ChunkPartData get(ChunkAccess chunk) {
        return CHUNKS.get(chunk.getPos());
    }

    public static void read(ChunkAccess chunk, CompoundTag nbt) {
        if (nbt.contains(TAG, Tag.TAG_COMPOUND)) {
            CHUNKS.put(chunk.getPos(), new ChunkPartData(nbt.getCompound(TAG)));
        }
    }

    public static void write(ChunkAccess chunk, CompoundTag nbt) {
        ChunkPartData data = get(chunk);
        if (data != null) {
            nbt.put(TAG, data.save());
        }
    }

    public static void onChunkLoad(LevelChunk chunk) {
        ChunkPartData data = get(chunk);
        if (data != null) {
            if (!data.hasBaseline()) {
                data.captureBaseline(chunk);
                chunk.setUnsaved(true);
            }
            PREVIEWABLE_CHUNKS.put(chunk, data);
        }
    }

    static Stream<LevelChunk> loadedChunks(MinecraftServer server) {
        return PREVIEWABLE_CHUNKS.keySet().stream().filter(chunk -> chunk.getLevel() instanceof ServerLevel level
                && level.getServer() == server && level.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) == chunk);
    }

    public boolean hasBaseline() {
        return baseline != null;
    }

    private void captureBaseline(LevelChunk chunk) {
        ListTag palette = new ListTag();
        Map<BlockState, Integer> indices = new IdentityHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] states = new int[cells.length / 3];
        Int2ObjectMap<CompoundTag> blockEntities = new Int2ObjectOpenHashMap<>();
        for (int i = 0; i < states.length; i++) {
            setPosition(chunk, pos, cells[i * 3]);
            BlockState state = chunk.getBlockState(pos);
            states[i] = indexState(palette, indices, state);
            CompoundTag entity = BlockEntityTemplate.capture(chunk, pos, state);
            if (entity != null) {
                blockEntities.put(i, entity);
            }
        }
        baseline = new Baseline(palette, states, blockEntities);
    }

    List<Cell> findChanges(LevelChunk chunk, HolderGetter<Block> blocks) {
        List<BlockState> palette = decodePalette(baseline, blocks);
        Int2ObjectMap<Material> applied = appliedPreview(blocks);
        List<Cell> changes = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < baseline.states().length; i++) {
            int offset = i * 3;
            setPosition(chunk, pos, cells[offset]);
            BlockState current = chunk.getBlockState(pos);
            Material previewed = applied.get(i);
            Baseline snapshot = previewed == null ? baseline : preview;
            BlockState expected = previewed == null ? palette.get(baseline.states()[i]) : previewed.state();
            CompoundTag entity = BlockEntityTemplate.capture(chunk, pos, current);
            boolean stateChanged = !sameState(current, expected);
            // Older edit worlds have block states only. Compare their existing entities with the authored entry on export.
            boolean compareTemplateData = !stateChanged && current.hasBlockEntity() && snapshot.blockEntities() == null;
            if (stateChanged || compareTemplateData || !Objects.equals(entity, snapshot.blockEntity(i))) {
                changes.add(new Cell(placements.get(cells[offset + 1]), cells[offset + 2], pos.getY(), current, entity, compareTemplateData));
            }
        }
        return changes;
    }

    Cell cellAt(LevelChunk chunk, BlockPos pos) {
        if (chunk.isOutsideBuildHeight(pos)) {
            return null;
        }
        int packed = (pos.getY() << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
        int low = 0;
        int high = cells.length / 3 - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int offset = middle * 3;
            if (cells[offset] == packed) {
                return new Cell(placements.get(cells[offset + 1]), cells[offset + 2], pos.getY(), chunk.getBlockState(pos), null, false);
            }
            if (cells[offset] < packed) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return null;
    }

    boolean hasPreview() {
        return preview != null;
    }

    int repaint(LevelChunk chunk, OriginalBlockEntity legacyOriginal, @Nullable Preview renderer) {
        boolean revert = renderer == null;
        ServerLevel level = (ServerLevel) chunk.getLevel();
        HolderGetter<Block> blocks = level.holderLookup(Registries.BLOCK);
        List<BlockState> palette = decodePalette(baseline, blocks);
        Int2ObjectMap<Material> applied = appliedPreview(blocks);
        Int2ObjectMap<Material> next = new Int2ObjectOpenHashMap<>();
        Int2ObjectMap<Material> writes = new Int2ObjectOpenHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < baseline.states().length; i++) {
            int offset = i * 3;
            setPosition(chunk, pos, cells[offset]);
            BlockState originalState = palette.get(baseline.states()[i]);
            Placement placement = placements.get(cells[offset + 1]);
            int source = cells[offset + 2];
            boolean legacyEntity = baseline.blockEntities() == null && originalState.hasBlockEntity();
            CompoundTag originalData = legacyEntity ? legacyOriginal.data(placement, source, originalState) : baseline.blockEntity(i);
            Material original = new Material(originalState, originalData);
            Material previous = applied.getOrDefault(i, original);
            Material desired = revert ? original : renderer.material(placement, source, pos, original, previous);
            if (!sameMaterial(original, desired)) {
                next.put(i, desired);
            }
            if (revert || !sameMaterial(previous, desired)) {
                BlockState current = chunk.getBlockState(pos);
                boolean compareData = !legacyEntity || originalData != null || desired.blockEntity() != null;
                if (!sameState(current, desired.state()) || compareData
                        && !Objects.equals(BlockEntityTemplate.capture(chunk, pos, current), desired.blockEntity())) {
                    writes.put(i, desired);
                }
            }
        }

        int changed = 0;
        int[] pending = writes.keySet().toIntArray();
        Arrays.sort(pending);
        for (int index : pending) {
            setPosition(chunk, pos, cells[index * 3]);
            Material desired = writes.get(index);
            boolean wrote = !sameState(chunk.getBlockState(pos), desired.state())
                    && level.setBlock(pos, desired.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
            BlockState placed = chunk.getBlockState(pos);
            boolean success = sameState(placed, desired.state());
            if (success && !Objects.equals(BlockEntityTemplate.capture(chunk, pos, placed), desired.blockEntity())) {
                success = BlockEntityTemplate.restore(level, pos, placed, desired.blockEntity());
                wrote |= success;
            }
            if (wrote) {
                changed++;
            }
            if (!success) {
                if (applied.containsKey(index)) {
                    next.put(index, applied.get(index));
                } else {
                    next.remove(index);
                }
            }
        }
        if (!next.equals(applied)) {
            savePreview(next);
            chunk.setUnsaved(true);
        }
        return changed;
    }

    private void savePreview(Int2ObjectMap<Material> applied) {
        if (applied.isEmpty()) {
            preview = null;
            return;
        }
        ListTag palette = new ListTag();
        Map<BlockState, Integer> indices = new IdentityHashMap<>();
        Int2ObjectMap<CompoundTag> blockEntities = new Int2ObjectOpenHashMap<>();
        int[] states = new int[applied.size() * 2];
        int i = 0;
        int[] cells = applied.keySet().toIntArray();
        Arrays.sort(cells);
        for (int cell : cells) {
            states[i++] = cell;
            Material material = applied.get(cell);
            states[i++] = indexState(palette, indices, material.state());
            if (material.blockEntity() != null) {
                blockEntities.put(cell, material.blockEntity());
            }
        }
        preview = new Baseline(palette, states, blockEntities);
    }

    private Int2ObjectMap<Material> appliedPreview(HolderGetter<Block> blocks) {
        Int2ObjectMap<Material> applied = new Int2ObjectOpenHashMap<>();
        Baseline saved = preview;
        if (saved != null) {
            List<BlockState> palette = decodePalette(saved, blocks);
            for (int i = 0; i < saved.states().length; i += 2) {
                int cell = saved.states()[i];
                applied.put(cell, new Material(palette.get(saved.states()[i + 1]), saved.blockEntity(cell)));
            }
        }
        return applied;
    }

    @Nullable
    private static Int2ObjectMap<CompoundTag> loadBlockEntities(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_LIST)) {
            return null;
        }
        Int2ObjectMap<CompoundTag> entities = new Int2ObjectOpenHashMap<>();
        for (Tag entry : tag.getList(key, Tag.TAG_COMPOUND)) {
            CompoundTag indexed = (CompoundTag) entry;
            entities.put(indexed.getInt("cell"), indexed.getCompound("data"));
        }
        return entities;
    }

    private static void saveBlockEntities(CompoundTag tag, String key, @Nullable Int2ObjectMap<CompoundTag> entities) {
        if (entities != null) {
            ListTag list = new ListTag();
            for (var entry : entities.int2ObjectEntrySet()) {
                CompoundTag indexed = new CompoundTag();
                indexed.putInt("cell", entry.getIntKey());
                indexed.put("data", entry.getValue());
                list.add(indexed);
            }
            tag.put(key, list);
        }
    }

    private static List<BlockState> decodePalette(Baseline snapshot, HolderGetter<Block> blocks) {
        List<BlockState> palette = new ArrayList<>();
        for (Tag tag : snapshot.palette()) {
            palette.add(NbtUtils.readBlockState(blocks, (CompoundTag) tag));
        }
        return palette;
    }

    private static int indexState(ListTag palette, Map<BlockState, Integer> indices, BlockState state) {
        return indices.computeIfAbsent(state, s -> {
            int index = palette.size();
            palette.add(NbtUtils.writeBlockState(s));
            return index;
        });
    }

    private static boolean sameState(BlockState first, BlockState second) {
        return first == second || first.isAir() && second.isAir();
    }

    private static boolean sameMaterial(Material first, Material second) {
        return sameState(first.state(), second.state()) && Objects.equals(first.blockEntity(), second.blockEntity());
    }

    private static void setPosition(LevelChunk chunk, BlockPos.MutableBlockPos pos, int packed) {
        pos.set(chunk.getPos().getMinBlockX() + (packed & 15), packed >> 8,
                chunk.getPos().getMinBlockZ() + ((packed >> 4) & 15));
    }

    public static final class Tracker {

        private record Owner(int placement, int source) {
        }

        private final int minY;
        private final int maxY;
        private final List<Placement> placements = new ArrayList<>();
        private final Int2ObjectOpenHashMap<Owner> cells = new Int2ObjectOpenHashMap<>();
        private int activePart = -1;
        private int offsetX;
        private int offsetZ;
        private boolean recording = true;

        public Tracker(int minY, int maxY) {
            this.minY = minY;
            this.maxY = maxY;
        }

        public void startPart(BuildingInfo paletteInfo, IBuildingPart part, int x, int y, int z, Transform transform, Mode mode) {
            activePart = placements.size();
            offsetX = x;
            offsetZ = z;
            placements.add(new Placement(part.getName(), y, paletteInfo.coord.chunkX(), paletteInfo.coord.chunkZ(),
                    transform, mode, part.getXSize(), part.getZSize(), part.getSliceCount()));
            if (mode != Mode.SUPPORT && mode != Mode.SCATTERED_SUPPORT) {
                for (int sx = 0; sx < part.getXSize(); sx++) {
                    for (int sz = 0; sz < part.getZSize(); sz++) {
                        int wx = x + transform.rotateX(sx, sz);
                        int wz = z + transform.rotateZ(sx, sz);
                        for (int sy = 0; sy < part.getSliceCount(); sy++) {
                            addCell(wx, y + sy, wz, sx, sy, sz, false);
                        }
                    }
                }
            }
        }

        public void endPart() {
            activePart = -1;
        }

        public void finishConstruction() {
            recording = false;
        }

        public void recordWrite(int x, int y, int z) {
            if (!recording) {
                return;
            }
            if (activePart < 0) {
                cells.remove((y << 8) | (z << 4) | x);
                return;
            }
            Placement part = placements.get(activePart);
            recordPartCell(part, x, y, z, true);
        }

        public void recordSupportCell(int x, int y, int z) {
            if (recording && activePart >= 0) {
                Placement part = placements.get(activePart);
                if (part.mode() == Mode.SUPPORT || part.mode() == Mode.SCATTERED_SUPPORT) {
                    recordPartCell(part, x, y, z, false);
                }
            }
        }

        private void recordPartCell(Placement part, int x, int y, int z, boolean writes) {
            Transform inverse = part.transform().getOpposite();
            int sx = inverse.rotateX(x - offsetX, z - offsetZ);
            int sz = inverse.rotateZ(x - offsetX, z - offsetZ);
            int sy = switch (part.mode()) {
                case SUPPORT -> Math.floorMod(y - part.y(), part.slices());
                case SCATTERED_SUPPORT -> 0;
                default -> y - part.y();
            };
            addCell(x, y, z, sx, sy, sz, writes);
        }

        private void addCell(int x, int y, int z, int sourceX, int sourceY, int sourceZ, boolean writes) {
            if (x < 0 || x >= 16 || z < 0 || z >= 16 || y < minY || y >= maxY) {
                return;
            }
            int packed = (y << 8) | (z << 4) | x;
            // A transparent cell can receive additions if no other part wrote here.
            // A later actual write takes ownership from any previous placement.
            if (writes || !cells.containsKey(packed)) {
                Placement part = placements.get(activePart);
                int source = (sourceY * part.zSize() + sourceZ) * part.xSize() + sourceX;
                cells.put(packed, new Owner(activePart, source));
            }
        }

        public List<EditModeData.PartData> finish(ChunkAccess chunk) {
            if (placements.isEmpty()) {
                CHUNKS.remove(chunk.getPos());
                return List.of();
            }
            int[] packed = new int[cells.size() * 3];
            int[] positions = cells.keySet().toIntArray();
            Arrays.sort(positions);
            int i = 0;
            for (int pos : positions) {
                Owner owner = cells.get(pos);
                packed[i++] = pos;
                packed[i++] = owner.placement();
                packed[i++] = owner.source();
            }
            CHUNKS.put(chunk.getPos(), new ChunkPartData(placements, packed));
            chunk.setUnsaved(true);
            return placements.stream().map(p -> new EditModeData.PartData(p.partName(), p.y())).toList();
        }
    }
}
