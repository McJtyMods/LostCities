package mcjty.lostcities.editor;

import mcjty.lostcities.api.ILostCityBuilding;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.Building;
import mcjty.lostcities.worldgen.lost.cityassets.BuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import mcjty.lostcities.worldgen.lost.regassets.BuildingPartRE;
import mcjty.lostcities.worldgen.lost.regassets.PaletteRE;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Resolves palette replacements for a single editor command, without updating generation caches. */
final class EditPalettes {

    private record Layer(ResourceLocation id, Palette palette) {
    }

    private record Replacement(PaletteRE asset, Palette palette, Exception error) {
    }

    private record Base(List<Layer> styleLayers, CompiledPalette style, Layer buildingLayer, CompiledPalette compiled) {
    }

    record Selection(CompiledPalette palette, ResourceLocation sharedSource) {
    }

    private final PartUpdates workspace;
    private final boolean hasOverrides;
    private final Map<ResourceLocation, Replacement> replacements = new HashMap<>();
    private final Map<ChunkCoord, Base> basePalettes = new HashMap<>();

    EditPalettes(PartUpdates workspace) throws IOException {
        this.workspace = workspace;
        hasOverrides = workspace.hasPalettes();
    }

    boolean hasOverrides() {
        return hasOverrides;
    }

    PaletteRE localAsset(ServerLevel level, BuildingPartRE part) {
        if (part.getLocalPalette() != null || part.getRefPaletteName() == null) {
            return part.getLocalPalette();
        }
        return asset(level, DataTools.fromName(part.getRefPaletteName()));
    }

    PaletteRE asset(ServerLevel level, ResourceLocation id) {
        Replacement override = replacement(id);
        if (override.asset() != null) {
            return override.asset();
        }
        PaletteRE original = level.registryAccess().registryOrThrow(CustomRegistries.PALETTE_REGISTRY_KEY).get(id);
        if (original == null) {
            throw new IllegalArgumentException("Palette " + id + " is missing from the active datapacks.");
        }
        return original;
    }

    CompiledPalette compile(ServerLevel level, BuildingInfo info, BuildingPart part) {
        if (!hasOverrides) {
            return info.provider.getFeature().computePalette(info, part);
        }
        Base base = basePalettes.computeIfAbsent(info.coord, key -> base(level, info));
        return append(base.compiled(), layer(part.getRefPaletteName(), part.getLocalPalette(level)));
    }

    Selection select(ServerLevel level, BuildingInfo info, BuildingPart part, char symbol) {
        Base base = basePalettes.computeIfAbsent(info.coord, key -> base(level, info));
        Layer local = layer(part.getRefPaletteName(), part.getLocalPalette(level));
        CompiledPalette compiled = append(base.compiled(), local);
        if (supplies(local, symbol, base.compiled(), compiled)) {
            return new Selection(compiled, local.id());
        }
        if (supplies(base.buildingLayer(), symbol, base.style(), base.compiled())) {
            return new Selection(compiled, base.buildingLayer().id());
        }
        if (base.style().isDefined(symbol)) {
            for (int i = base.styleLayers().size() - 1; i >= 0; i--) {
                Layer candidate = base.styleLayers().get(i);
                if (candidate.palette().getPalette().containsKey(symbol)) {
                    return new Selection(compiled, candidate.id());
                }
            }
        }
        return new Selection(compiled, null);
    }

    private Base base(ServerLevel level, BuildingInfo info) {
        List<Palette> selected = info.getSelectedStylePalettes();
        List<Layer> styleLayers = new ArrayList<>(selected.size());
        Palette merged = new Palette("__preview__");
        for (Palette original : selected) {
            Layer layer = layer(original.getId(), original);
            styleLayers.add(layer);
            merged.merge(layer.palette());
        }
        CompiledPalette style = new CompiledPalette(merged);
        ILostCityBuilding building = info.getPaletteBuilding();
        String reference = building instanceof Building asset ? asset.getRefPaletteName() : null;
        Layer buildingLayer = building == null ? null : layer(reference, building.getLocalPalette(level));
        return new Base(styleLayers, style, buildingLayer, append(style, buildingLayer));
    }

    private Replacement replacement(ResourceLocation id) {
        Replacement result = replacements.computeIfAbsent(id, key -> {
            try {
                PaletteRE asset = hasOverrides ? workspace.readPalette(key) : null;
                return new Replacement(asset, asset == null ? null : new Palette(asset), null);
            } catch (IOException | RuntimeException e) {
                return new Replacement(null, null, e);
            }
        });
        if (result.error() != null) {
            throw new IllegalArgumentException("Could not load palette " + id + " (" + result.error().getMessage() + ")", result.error());
        }
        return result;
    }

    private Layer layer(String reference, Palette original) {
        return layer(reference == null ? null : DataTools.fromName(reference), original);
    }

    private Layer layer(ResourceLocation id, Palette original) {
        if (id == null) {
            return original == null ? null : new Layer(null, original);
        }
        Palette override = replacement(id).palette();
        return new Layer(id, override == null ? original : override);
    }

    private static CompiledPalette append(CompiledPalette base, Layer layer) {
        return layer == null ? base : new CompiledPalette(base, layer.palette());
    }

    private static boolean supplies(Layer layer, char symbol, CompiledPalette before, CompiledPalette after) {
        if (layer == null) {
            return false;
        }
        Palette.PE entry = layer.palette().getPalette().get(symbol);
        // A palette alias only fills a symbol that has not already been defined by a lower layer.
        return entry != null && (!(entry.blocks() instanceof String) || !before.isDefined(symbol) && after.isDefined(symbol));
    }
}
