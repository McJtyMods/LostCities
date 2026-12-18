package mcjty.lostcities.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;

public class CommandMap implements Command<CommandSourceStack> {

    private static final CommandMap CMD = new CommandMap();

    public static ArgumentBuilder<CommandSourceStack, ?> register(CommandDispatcher<CommandSourceStack> dispatcher) {
        return Commands.literal("map")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ALL))
                .executes(CMD);
    }


    @Override
    public int run(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        BlockPos position = player.blockPosition();
        IDimensionInfo dimInfo = Registration.LOSTCITY_FEATURE.get().getDimensionInfo((WorldGenLevel) player.level());
        if (dimInfo != null) {
            ChunkPos pos = ChunkPos.containing(position);
            for (int z = pos.z() - 20 ; z <= pos.z() + 20 ; z++) {
                StringBuilder buf = new StringBuilder();
                for (int x = pos.x() - 20 ; x <= pos.x() + 20 ; x++) {
                    ChunkCoord coord = new ChunkCoord(dimInfo.getType(), x, z);
                    BuildingInfo info = BuildingInfo.getBuildingInfo(coord, dimInfo);
                    if (info.isCity && info.hasBuilding) {
                        buf.append("B");
                    } else if (info.isCity) {
                        buf.append("+");
                    } else if (info.highwayXLevel >= 0 || info.highwayZLevel >= 0) {
                        buf.append(".");
                    } else {
                        buf.append(" ");
                    }
                }
                //noinspection UseOfSystemOutOrSystemErr
                System.out.println(buf);
            }
        }
        return 0;
    }
}
