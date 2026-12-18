package mcjty.lostcities.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.ChunkHeightmap;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.highway.*;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.CitySphere;
import mcjty.lostcities.worldgen.lost.Highway;
import mcjty.lostcities.worldgen.lost.Railway;
import mcjty.lostcities.worldgen.lost.Orientation;
import mcjty.lostcities.worldgen.street.HierarchicalBridgePlanner;
import mcjty.lostcities.worldgen.street.PlannedBridgeInfo;
import mcjty.lostcities.worldgen.street.PlannedStreetInfo;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.world.level.WorldGenLevel;

public class CommandDebug implements Command<CommandSourceStack> {

    private static final CommandDebug CMD = new CommandDebug();

    public static ArgumentBuilder<CommandSourceStack, ?> register(CommandDispatcher<CommandSourceStack> dispatcher) {
        return Commands.literal("debug")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ALL))
                .executes(CMD);
    }


    @SuppressWarnings("UseOfSystemOutOrSystemErr")
    @Override
    public int run(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        BlockPos position = player.blockPosition();
        IDimensionInfo dimInfo = Registration.LOSTCITY_FEATURE.get().getDimensionInfo((WorldGenLevel) player.level());
        if (dimInfo != null) {
            ChunkCoord coord = new ChunkCoord(dimInfo.getType(), position.getX() >> 4, position.getZ() >> 4);
            BuildingInfo info = BuildingInfo.getBuildingInfo(coord, dimInfo);
            System.out.println("profile = " + info.profile.getName());
//            System.out.println("provider.hasMansion = " + info.provider.hasMansion(info.chunkX, info.chunkZ));
            System.out.println("buildingType = " + info.buildingType.getName());
            System.out.println("multiBuilding = " + (info.multiBuilding == null ? null : info.multiBuilding.getName()));
            System.out.println("floors = " + info.getNumFloors());
            System.out.println("floorsBelowGround = " + info.cellars);
            System.out.println("cityLevel = " + info.cityLevel);
            System.out.println("cityGroundLevel = " + info.getCityGroundLevel());
            System.out.println("isCity = " + info.isCity);
            System.out.println("chunkX = " + info.coord.chunkX());
            System.out.println("chunkZ = " + info.coord.chunkZ());
            System.out.println("getCityStyle() = " + BuildingInfo.getChunkCharacteristics(info.coord, info.provider).cityStyle.getName());
            System.out.println("streetType = " + info.streetType);
            PlannedStreetInfo planned = dimInfo.getStreetPlanner().getStreetInfo(info.coord.chunkX(), info.coord.chunkZ());
            System.out.println("streetGenerationMode = " + dimInfo.getStreetGenerationMode());
            System.out.println("rawPlannedRoadType = " + planned.roadType());
            System.out.println("effectivePlannedRoadType = " + info.plannedRoadType);
            System.out.println("plannedRoadConnections = N:" + planned.north() + " S:" + planned.south()
                    + " W:" + planned.west() + " E:" + planned.east());
            System.out.println("primaryBlock = " + planned.primaryBlockX() + "," + planned.primaryBlockZ());
            System.out.println("primaryBlockBounds = " + planned.primaryWestX() + "," + planned.primaryNorthZ()
                    + " -> " + planned.primaryEastX() + "," + planned.primarySouthZ());
            System.out.println("secondaryRoadsX = " + planned.secondaryRoadsX());
            System.out.println("secondaryRoadsZ = " + planned.secondaryRoadsZ());
            System.out.println("streetDensity = " + planned.density());
            System.out.println("tertiarySegment = " + planned.tertiarySegment());
            System.out.println("multiBuildingStreetConflict = " + info.profile.MULTI_BUILDING_STREET_CONFLICT);
            System.out.println("multiBuildingSuppressedRoad = " + (info.rawPlannedRoadType != info.plannedRoadType
                    && info.multiBuildingPos.isMulti()));
            PlannedBridgeInfo plannedBridgeX = HierarchicalBridgePlanner.getBridgeInfo(info, Orientation.X);
            PlannedBridgeInfo plannedBridgeZ = HierarchicalBridgePlanner.getBridgeInfo(info, Orientation.Z);
            System.out.println("plannedPrimaryBridgeX = " + plannedBridgeX);
            System.out.println("plannedPrimaryBridgeZ = " + plannedBridgeZ);
            String finalContent = !info.isCity ? "NORMAL_TERRAIN"
                    : info.hasBuilding ? (info.multiBuildingPos.isMulti() ? "MULTI_BUILDING" : "BUILDING")
                    : info.isPlannedRoad() ? "PLANNED_ROAD"
                    : info.isPredefinedStreet() ? "PREDEFINED_STREET"
                    : info.isHierarchicalOpen() ? (info.parkType == null ? "OPEN_LOT" : "PARK")
                    : "LEGACY_STREET_OR_PARK";
            System.out.println("finalCityContent = " + finalContent);
            System.out.println("ruinHeight = " + info.ruinHeight);
            System.out.println("tunnel0 = " + info.isTunnel(0));
            System.out.println("tunnel1 = " + info.isTunnel(1));
            System.out.println("getHighwayXLevel() = " + info.getHighwayXLevel());
            System.out.println("getHighwayZLevel() = " + info.getHighwayZLevel());
            System.out.println("highwayGenerationMode = " + dimInfo.getHighwayGenerationMode());
            HighwayInfo highwayInfo = Highway.getHighwayInfo(info.coord, dimInfo, info.profile);
            System.out.println("highwayClassification = " + highwayInfo.classification());
            System.out.println("highwayRouteHits = " + highwayInfo.routeHits());
            switch (dimInfo.getHighwayGenerationMode()) {
                case LEGACY -> System.out.println("legacyHighwayResult = X:" + highwayInfo.xLevel() + " Z:" + highwayInfo.zLevel());
                case INTERCITY_NETWORK_V1 -> dumpHighwayNetworkDebug(dimInfo, info, highwayInfo);
            }

            float reldist = CitySphere.getRelativeDistanceToCityCenter(info.coord, dimInfo);
            System.out.println("reldist = " + reldist);

            Railway.RailChunkInfo railInfo = Railway.getRailChunkType(info.coord, info.provider, info.profile);
            System.out.println("railInfo.getType() = " + railInfo.getType());
            System.out.println("railInfo.getLevel() = " + railInfo.getLevel());
            System.out.println("railInfo.getDirection() = " + railInfo.getDirection());
            System.out.println("railInfo.getRails() = " + railInfo.getRails());

            CitySphere sphere = CitySphere.getCitySphere(info.coord, dimInfo);
            System.out.println("sphere.cityCenter = " + sphere.getCenter());
            System.out.println("sphere.isEnabled() = " + sphere.isEnabled());
            System.out.println("sphere.radius = " + sphere.getRadius());

            int explosions = info.getExplosions().size();
            System.out.println("explosions = " + explosions);

            ChunkHeightmap heightmap = dimInfo.getFeature().getHeightmap(info.coord, (WorldGenLevel) player.level());
            System.out.println("Chunk height (heightmap): " + heightmap.getHeight());

            System.out.println("dimInfo.getProfile().BUILDING_MINFLOORS = " + dimInfo.getProfile().BUILDING_MINFLOORS);
            System.out.println("dimInfo.getProfile().BUILDING_MAXFLOORS = " + dimInfo.getProfile().BUILDING_MAXFLOORS);
            System.out.println("dimInfo.getProfile().CITY_CHANCE = " + dimInfo.getProfile().CITY_CHANCE);
            System.out.println("info.isOcean() = " + info.isOcean());
        }
        return 0;
    }

    @SuppressWarnings("UseOfSystemOutOrSystemErr")
    private static void dumpHighwayNetworkDebug(IDimensionInfo dimInfo, BuildingInfo info, HighwayInfo highwayInfo) {
        IntercityHighwayPlanner planner = dimInfo.getHighwayPlanner();
        HubKey cell = planner.getPlanningCell(info.coord.chunkX(), info.coord.chunkZ());
        System.out.println("highwayPlanningCell = " + cell);
        System.out.println("highwayPlannerSettings = " + planner.settings());
        System.out.println("highwayCurrentCellHub = " + planner.getHub(cell).orElse(null));
        System.out.println("highwayNearbyHubs = " + planner.getNearbyHubs(info.coord.chunkX(), info.coord.chunkZ()));
        if (planner.getHub(cell).isPresent()) {
            System.out.println("highwayCandidateConnections = " + planner.getConnectionCandidates(cell));
            System.out.println("highwaySelectedNeighbours = " + planner.getSelectedNeighbours(cell));
            System.out.println("highwayAcceptedConnections = " + planner.getAcceptedConnections(cell));
            System.out.println("highwayMaximumDegree = " + planner.settings().maximumConnectionsPerHub());
            for (var connection : planner.getAcceptedConnections(cell)) {
                HighwayRoute route = planner.getRoute(connection).orElseThrow();
                System.out.println("highwayAcceptedRoute = owner:" + route.key().owner()
                        + " shape:" + route.shape() + " length:" + route.routeLength()
                        + " level:" + route.highwayLevel() + " penalty:" + route.cityPenalty()
                        + " segments:" + route.segments());
            }
        }
        System.out.println("highwayCurrentChunkOnRoute = " + highwayInfo.hasHighway());
        System.out.println("highwayPlannerCacheStats = " + planner.getCacheStats());

        HighwayPlanningService service = dimInfo.getHighwayPlanningService();
        System.out.println("highwayPlannerService = " + service.getParallelismStats());
    }
}
