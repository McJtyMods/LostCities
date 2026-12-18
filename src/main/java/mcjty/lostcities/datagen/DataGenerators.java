package mcjty.lostcities.datagen;

import net.neoforged.neoforge.data.event.GatherDataEvent;

public class DataGenerators {

    public static void gatherData(GatherDataEvent.Server event) {
        event.addProvider(LCBlockTags::new);
    }
}
