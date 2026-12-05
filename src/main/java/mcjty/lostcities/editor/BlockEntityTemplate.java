package mcjty.lostcities.editor;

import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.TagValueInput;

import javax.annotation.Nullable;

final class BlockEntityTemplate {

    private BlockEntityTemplate() {
    }

    @Nullable
    static CompoundTag capture(LevelChunk chunk, BlockPos pos, BlockState state) {
        if (!state.hasBlockEntity()) {
            return null;
        }
        HolderLookup.Provider registries = chunk.getLevel().registryAccess();
        BlockEntity entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        return entity == null ? null : nonEmpty(entity.saveWithoutMetadata(registries));
    }

    static boolean hasGenerationHook(@Nullable Palette.Info info) {
        return info != null && info.hasPlacementHook();
    }

    @Nullable
    static CompoundTag payload(@Nullable Palette.Info info) {
        return info == null ? null : info.blockEntityTag();
    }

    @Nullable
    static CompoundTag expected(HolderLookup.Provider registries, BlockState state, @Nullable CompoundTag payload) {
        BlockEntity entity = create(registries, BlockPos.ZERO, state, payload);
        return entity == null ? null : nonEmpty(entity.saveWithoutMetadata(registries));
    }

    static boolean restore(ServerLevel level, BlockPos pos, BlockState state, @Nullable CompoundTag payload) {
        BlockEntity entity = create(level.registryAccess(), pos, state, payload);
        if (entity != null) {
            level.setBlockEntity(entity);
            entity.setChanged();
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
            return true;
        }
        return false;
    }

    @Nullable
    private static BlockEntity create(HolderLookup.Provider registries, BlockPos pos, BlockState state,
                                      @Nullable CompoundTag payload) {
        if (!state.hasBlockEntity() || !(state.getBlock() instanceof EntityBlock block)) {
            return null;
        }
        BlockEntity entity = block.newBlockEntity(pos.immutable(), state);
        if (entity != null && payload != null) {
            entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, payload.copy()));
        }
        return entity;
    }

    @Nullable
    private static CompoundTag nonEmpty(CompoundTag payload) {
        return payload.isEmpty() ? null : payload;
    }
}
