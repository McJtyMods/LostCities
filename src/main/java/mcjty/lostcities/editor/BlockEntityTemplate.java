package mcjty.lostcities.editor;

import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import javax.annotation.Nullable;

final class BlockEntityTemplate {

    private BlockEntityTemplate() {
    }

    @Nullable
    static CompoundTag capture(LevelChunk chunk, BlockPos pos, BlockState state) {
        if (!state.hasBlockEntity()) {
            return null;
        }
        BlockEntity entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        return entity == null ? null : nonEmpty(entity.saveWithoutMetadata());
    }

    static boolean hasGenerationHook(@Nullable Palette.Info info) {
        return info != null && info.hasPlacementHook();
    }

    @Nullable
    static CompoundTag payload(@Nullable Palette.Info info) {
        return info == null ? null : info.blockEntityTag();
    }

    @Nullable
    static CompoundTag expected(BlockState state, @Nullable CompoundTag payload) {
        BlockEntity entity = create(BlockPos.ZERO, state, payload);
        return entity == null ? null : nonEmpty(entity.saveWithoutMetadata());
    }

    static boolean restore(ServerLevel level, BlockPos pos, BlockState state, @Nullable CompoundTag payload) {
        BlockEntity entity = create(pos, state, payload);
        if (entity != null) {
            level.setBlockEntity(entity);
            entity.setChanged();
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
            return true;
        }
        return false;
    }

    @Nullable
    private static BlockEntity create(BlockPos pos, BlockState state, @Nullable CompoundTag payload) {
        if (!state.hasBlockEntity() || !(state.getBlock() instanceof EntityBlock block)) {
            return null;
        }
        BlockEntity entity = block.newBlockEntity(pos.immutable(), state);
        if (entity != null && payload != null) {
            entity.load(payload.copy());
        }
        return entity;
    }

    @Nullable
    private static CompoundTag nonEmpty(CompoundTag payload) {
        return payload.isEmpty() ? null : payload;
    }
}
