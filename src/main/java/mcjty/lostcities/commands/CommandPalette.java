package mcjty.lostcities.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.editor.PaletteEditor;
import mcjty.lostcities.varia.Tools;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.blocks.BlockStateArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
import java.util.Map;

public final class CommandPalette {

    private enum Edit {
        SET, ADD, WEIGHT, REMOVE, SPLIT
    }

    private CommandPalette() {
    }

    public static LiteralCommandNode<CommandSourceStack> register(CommandBuildContext buildContext) {
        LiteralCommandNode<CommandSourceStack> palette = Commands.literal("palette")
                .requires(source -> source.hasPermission(1))
                .then(inspectCommand(false))
                .then(editCommand("set", Edit.SET, buildContext, false))
                .then(editCommand("add", Edit.ADD, buildContext, false))
                .then(editCommand("weight", Edit.WEIGHT, buildContext, false))
                .then(editCommand("remove", Edit.REMOVE, buildContext, false))
                .then(editCommand("split", Edit.SPLIT, buildContext, false))
                .then(Commands.literal("shared")
                        .then(inspectCommand(true))
                        .then(editCommand("set", Edit.SET, buildContext, true))
                        .then(editCommand("add", Edit.ADD, buildContext, true))
                        .then(editCommand("weight", Edit.WEIGHT, buildContext, true))
                        .then(editCommand("remove", Edit.REMOVE, buildContext, true))).build();
        palette.addChild(Commands.literal("in")
                .then(Commands.argument("dimension", DimensionArgument.dimension()).redirect(palette,
                        context -> context.getSource().withLevel(DimensionArgument.getDimension(context, "dimension")))).build());
        return palette;
    }

    private static ArgumentBuilder<CommandSourceStack, ?> inspectCommand(boolean shared) {
        return Commands.literal("inspect")
                .executes(context -> inspectLook(context, shared))
                .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(context ->
                        inspect(context.getSource(), BlockPosArgument.getBlockPos(context, "pos"), shared)));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> editCommand(String name, Edit edit, CommandBuildContext buildContext, boolean shared) {
        var state = Commands.argument("block", BlockStateArgument.block(buildContext));
        if (edit == Edit.ADD || edit == Edit.WEIGHT) {
            state.then(Commands.argument("weight", IntegerArgumentType.integer(1, PaletteEditor.TOTAL_WEIGHT - 1))
                    .executes(context -> edit(context, edit, IntegerArgumentType.getInteger(context, "weight"), shared)));
        } else {
            state.executes(context -> edit(context, edit, 0, shared));
        }
        var target = Commands.argument("pos", BlockPosArgument.blockPos());
        if (shared) {
            target.then(Commands.argument("palette", ResourceLocationArgument.id())
                    .then(Commands.argument("symbol", IntegerArgumentType.integer(0, Character.MAX_VALUE)).then(state)));
        } else {
            target.then(state);
        }
        return Commands.literal(name).then(target);
    }

    private static int inspectLook(CommandContext<CommandSourceStack> context, boolean shared) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayerOrException();
        if (player.serverLevel() == source.getLevel() && player.pick(6.0, 1.0F, true) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK) {
            return inspect(source, hit.getBlockPos(), shared);
        }
        source.sendFailure(Component.literal("Look at a generated part block or specify coordinates with /lostcities palette inspect <pos>."));
        return 0;
    }

    private static int inspect(CommandSourceStack source, BlockPos pos, boolean shared) {
        CommandUpdate.EditChunk edit = CommandUpdate.getEditChunk(source, pos);
        if (edit == null) {
            return 0;
        }
        try {
            PaletteEditor.Entry entry = PaletteEditor.open(source.getLevel(), edit.dimension(), edit.chunk(), edit.data(), pos, shared).inspect();
            source.sendSuccess(() -> inspection(source, pos, entry, shared), false);
            return 1;
        } catch (IOException | RuntimeException e) {
            return reportError(source, e);
        }
    }

    private static Component inspection(CommandSourceStack source, BlockPos pos, PaletteEditor.Entry entry, boolean shared) {
        String coordinates = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        MutableComponent message = shared
                ? Component.literal("Shared palette " + entry.sharedSource() + " — " + describe(entry.symbol())
                        + "\nEdits affect every part that inherits this entry.")
                : Component.literal(entry.part() + " at " + coordinates + " uses " + describe(entry.symbol())
                        + " in " + entry.uses() + " template cell(s).\nWorld block " + Tools.stateToString(entry.liveState()));
        if (entry.rotated()) {
            message.append("\nBlock states below use the template's orientation.");
        }
        boolean canEditSymbol = entry.symbol() != ' ';
        for (Map.Entry<BlockState, Integer> choice : entry.weights().entrySet()) {
            String state = Tools.stateToString(choice.getKey());
            message.append("\n" + choice.getValue() + "/" + PaletteEditor.TOTAL_WEIGHT + " " + state);
            if (canEditSymbol && entry.weights().size() > 1) {
                message.append(link(" [Weight]", "Enter a weight for this choice", editText(source, "weight", pos, entry, shared) + state + " "));
                message.append(link(" [Remove]", "Remove this choice and redistribute its weight", editText(source, "remove", pos, entry, shared) + state));
            }
        }
        message.append("\n");
        if (canEditSymbol) {
            String scope = shared ? " for this entry in " + entry.sharedSource() : " for every use of this symbol in the part";
            message.append(link("[Set]", "Enter a block state" + scope, editText(source, "set", pos, entry, shared)));
            if (!entry.weights().isEmpty()) {
                message.append(link(" [Add choice]", "Enter a block state and a weight from 1 to 127", editText(source, "add", pos, entry, shared)));
            }
        }
        if (shared) {
            message.append(link(" [Edit this part]", "Open the part-local palette editor", editText(source, "inspect", pos).stripTrailing()));
        } else {
            message.append(link(canEditSymbol ? " [Split cell]" : "[Split cell]",
                    "Enter a block state for a new symbol at this template cell", editText(source, "split", pos)));
            if (canEditSymbol && entry.sharedSource() != null) {
                message.append("\nShared source " + entry.sharedSource())
                        .append(link(" [Edit shared palette]", "Open the editor for " + entry.sharedSource(),
                                editText(source, "shared inspect", pos).stripTrailing()));
            }
        }
        return message;
    }

    private static int edit(CommandContext<CommandSourceStack> context, Edit action, int weight, boolean shared) {
        CommandSourceStack source = context.getSource();
        BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
        CommandUpdate.EditChunk edit = CommandUpdate.getEditChunk(source, pos);
        if (edit == null) {
            return 0;
        }
        try {
            PaletteEditor editor = PaletteEditor.open(source.getLevel(), edit.dimension(), edit.chunk(), edit.data(), pos, shared);
            if (shared) {
                editor.requireSharedTarget(ResourceLocationArgument.getId(context, "palette"), IntegerArgumentType.getInteger(context, "symbol"));
            }
            BlockState block = BlockStateArgument.getBlock(context, "block").getState();
            switch (action) {
                case SET -> editor.set(block);
                case ADD -> editor.add(block, weight);
                case WEIGHT -> editor.weight(block, weight);
                case REMOVE -> editor.remove(block);
                case SPLIT -> editor.split(block);
            }
            String target = shared ? "shared palette " + editor.targetId() : "part " + editor.targetId();
            source.sendSuccess(() -> Component.literal("Saved " + target + " in lostcities-updates/data/.")
                    .append(link(" [Inspect]", "Read the saved palette entry", editText(source, shared ? "shared inspect" : "inspect", pos).stripTrailing()))
                    .append(link(" [Refresh world]", "Preview saved edits in loaded edit-mode chunks", "/lostcities refreshworld")), false);
            return 1;
        } catch (IOException | RuntimeException e) {
            return reportError(source, e);
        }
    }

    private static String describe(char symbol) {
        if (symbol == ' ') {
            return "the space symbol";
        }
        if (Character.isISOControl(symbol) || Character.getType(symbol) == Character.PRIVATE_USE) {
            return "symbol U+%04X".formatted((int) symbol);
        }
        return "symbol '" + symbol + "'";
    }

    private static String editText(CommandSourceStack source, String action, BlockPos pos) {
        return "/lostcities palette in " + source.getLevel().dimension().location() + " " + action + " "
                + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " ";
    }

    private static String editText(CommandSourceStack source, String action, BlockPos pos, PaletteEditor.Entry entry, boolean shared) {
        return shared ? editText(source, "shared " + action, pos) + entry.sharedSource() + " " + (int) entry.symbol() + " "
                : editText(source, action, pos);
    }

    private static Component link(String label, String hint, String command) {
        return Component.literal(label).withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE)
                .withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hint))));
    }

    private static int reportError(CommandSourceStack source, Exception error) {
        if (!(error instanceof IllegalArgumentException)) {
            LostCities.LOGGER.warn("Could not edit Lost Cities palette", error);
        }
        source.sendFailure(Component.literal("Palette command failed. " + error.getMessage()));
        return 0;
    }
}
