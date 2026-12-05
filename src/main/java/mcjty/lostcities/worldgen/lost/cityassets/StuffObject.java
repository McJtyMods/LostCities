package mcjty.lostcities.worldgen.lost.cityassets;

import mcjty.lostcities.api.ILostCityAsset;
import mcjty.lostcities.worldgen.lost.regassets.StuffSettingsRE;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import net.minecraft.resources.ResourceLocation;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class StuffObject implements ILostCityAsset {

    private final ResourceLocation name;
    private final StuffSettingsRE settings;
    private final Set<MissingPaletteSymbol> reportedMissingSymbols = ConcurrentHashMap.newKeySet();

    public StuffObject(StuffSettingsRE settings) {
        this.settings = settings;
        this.name = settings.getRegistryName();
    }

    @Override
    public String getName() {
        return DataTools.toName(name);
    }

    @Override
    public ResourceLocation getId() {
        return name;
    }

    public StuffSettingsRE getSettings() {
        return settings;
    }

    public boolean markMissingPaletteSymbol(ResourceLocation cityStyle, char symbol) {
        return reportedMissingSymbols.add(new MissingPaletteSymbol(cityStyle, symbol));
    }

    private record MissingPaletteSymbol(ResourceLocation cityStyle, char symbol) {
    }
}
