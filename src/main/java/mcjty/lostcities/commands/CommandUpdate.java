package mcjty.lostcities.commands;

import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.editor.ChunkPartData;
import mcjty.lostcities.editor.EditModeData;
import mcjty.lostcities.editor.PartPreview;
import mcjty.lostcities.editor.PartUpdater;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.ComponentFactory;
import mcjty.lostcities.worldgen.IDimensionInfo;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;

public final class CommandUpdate {

    record EditChunk(IDimensionInfo dimension, LevelChunk chunk, ChunkPartData data) {
    }

    private CommandUpdate() {
    }

    public static ArgumentBuilder<CommandSourceStack, ?> register() {
        return Commands.literal("update").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_MODERATORS)).executes(CommandUpdate::run);
    }

    public static ArgumentBuilder<CommandSourceStack, ?> registerRefresh() {
        return Commands.literal("refreshworld").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_MODERATORS)).executes(CommandUpdate::refresh);
    }

    public static ArgumentBuilder<CommandSourceStack, ?> registerRevert() {
        return Commands.literal("revert").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_MODERATORS)).executes(CommandUpdate::revert);
    }

    private static int run(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EditChunk edit = getEditChunk(source);
        if (edit == null) {
            return 0;
        }
        try {
            PartUpdater.Result result = PartUpdater.export(source.getLevel(), edit.dimension(), edit.chunk(), edit.data());
            for (String part : result.conflicts()) {
                source.sendSuccess(() -> ComponentFactory.literal("Conflicting edits to " + part + ". Copy a chosen alternative into data/ to preview it."), false);
            }
            for (String error : result.errors()) {
                source.sendFailure(ComponentFactory.literal("Could not export " + error));
            }
            if (result.exported() > 0) {
                source.sendSuccess(() -> ComponentFactory.literal("Exported " + result.exported() + " part file(s) to " + result.directory()), false);
            } else if (result.errors().isEmpty()) {
                source.sendSuccess(() -> ComponentFactory.literal("No new edits to export from the recorded parts."), false);
            }
            return result.exported();
        } catch (IOException e) {
            return fileError(source, e);
        }
    }

    private static int refresh(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            PartPreview.RefreshResult result = PartPreview.refresh(source.getServer());
            if (!result.editMode()) {
                source.sendFailure(ComponentFactory.literal("This command requires a world created in Lost Cities edit mode."));
                return 0;
            }
            for (String error : result.errors()) {
                source.sendFailure(ComponentFactory.literal("Could not refresh " + error));
            }
            source.sendSuccess(() -> ComponentFactory.literal("Refreshed " + result.blocks() + " block(s) in " + result.chunks() + " loaded chunk(s)."), false);
            return result.chunks();
        } catch (IOException e) {
            return fileError(source, e);
        }
    }

    private static int revert(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EditChunk edit = getEditChunk(source);
        if (edit == null) {
            return 0;
        }
        try {
            PartPreview.RevertResult result = PartPreview.revert(edit.chunk(), edit.data(), edit.dimension());
            source.sendSuccess(() -> ComponentFactory.literal("Restored " + result.blocks() + " block(s) in this chunk."), false);
            if (result.files() > 0) {
                source.sendSuccess(() -> ComponentFactory.literal("Archived " + result.files() + " part file(s) in " + result.archive()
                        + ". Run /lostcities refreshworld to restore the other loaded copies."), false);
            }
            return Math.max(result.blocks(), result.files());
        } catch (IOException | IllegalArgumentException e) {
            return fileError(source, e);
        }
    }

    private static int fileError(CommandSourceStack source, Exception error) {
        LostCities.LOGGER.warn("Could not access Lost Cities part updates", error);
        source.sendFailure(ComponentFactory.literal("Could not access lostcities-updates (" + error.getMessage() + ")"));
        return 0;
    }

    private static EditChunk getEditChunk(CommandSourceStack source) {
        return getEditChunk(source, BlockPos.containing(source.getPosition()));
    }

    static EditChunk getEditChunk(CommandSourceStack source, BlockPos target) {
        ServerLevel level = source.getLevel();
        IDimensionInfo dimension = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
        if (dimension == null) {
            source.sendFailure(ComponentFactory.literal("This dimension doesn't support Lost Cities!"));
            return null;
        }
        if (!dimension.getProfile().EDITMODE) {
            source.sendFailure(ComponentFactory.literal("This command requires a world created in Lost Cities edit mode."));
            return null;
        }

        ChunkPos pos = ChunkPos.containing(target);
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
        if (chunk == null) {
            source.sendFailure(ComponentFactory.literal("The target chunk must be loaded."));
            return null;
        }
        ChunkCoord coord = new ChunkCoord(level.dimension(), pos.x(), pos.z());
        ChunkPartData data = ChunkPartData.get(chunk);
        if (data == null) {
            String message = EditModeData.getData(level).getPartData(coord).isEmpty() ? "No recorded parts in this chunk."
                    : "This chunk was generated before update tracking was available. Use a newly generated edit-mode chunk.";
            source.sendFailure(ComponentFactory.literal(message));
            return null;
        }
        if (!data.hasBaseline()) {
            source.sendFailure(ComponentFactory.literal("The target chunk's edit data is still being prepared. Try again after it loads."));
            return null;
        }

        return new EditChunk(dimension, chunk, data);
    }
}
