package mcjty.lostcities.setup;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.gui.GuiLCConfig;
import mcjty.lostcities.gui.LostCitySetup;
import mcjty.lostcities.varia.ComponentFactory;
import mcjty.lostcities.worldgen.LostCityFeature;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.resources.Identifier;

public final class ClientEventHandlers {
    private static final Identifier CONFIG_ICON = Identifier.fromNamespaceAndPath(LostCities.MODID, "textures/gui/configicon.png");

    private ClientEventHandlers() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof CreateWorldScreen createWorldScreen) {
                Button lostCitiesButton = Button.builder(ComponentFactory.literal("Cities"), button ->
                        Minecraft.getInstance().gui.setScreen(new GuiLCConfig(createWorldScreen))
                ).bounds(screen.width - 100, 40, 70, 20).build();
                lostCitiesButton.setVisible(false);
                Screens.getWidgets(screen).add(lostCitiesButton);
                ScreenEvents.afterBackground(screen).register((ignored, graphics) -> {
                    lostCitiesButton.setVisible(createWorldScreen.tabManager.getCurrentTab() instanceof CreateWorldScreen.MoreTab);
                    if (lostCitiesButton.isVisible()) {
                        graphics.blit(GuiPipeline.TEXTURED, CONFIG_ICON, lostCitiesButton.getX(), lostCitiesButton.getBottom(),
                                0, 0, 70, 70, 256, 256, 256, 256);
                    }
                });
            }
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            LostCitySetup.CLIENT_SETUP.reset();
            Config.reset();
            LostCityFeature.globalDimensionInfoDirtyCounter++;
        });
    }
}
