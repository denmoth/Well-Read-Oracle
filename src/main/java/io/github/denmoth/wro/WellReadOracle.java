package io.github.denmoth.wro;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.BuiltInPackSource;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.client.event.RecipesUpdatedEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

@Mod(value = WellReadOracle.ID, dist = Dist.CLIENT)
public final class WellReadOracle {
    public static final String ID = "well_read_oracle";
    static final Logger LOGGER = LoggerFactory.getLogger("Well-Read Oracle");

    public WellReadOracle(IEventBus bus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, Settings.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        bus.addListener((ModConfigEvent.Reloading event) -> {
            if (event.getConfig().getSpec() == Settings.SPEC) {
                Engine.rebuild();
            }
        });
        bus.addListener(WellReadOracle::addPack);
        // another language or resource pack, the recipes are the same
        bus.addListener((RegisterClientReloadListenersEvent event) ->
                event.registerReloadListener((ResourceManagerReloadListener) manager -> Engine.rebuild()));
        NeoForge.EVENT_BUS.addListener((RecipesUpdatedEvent event) -> {
            var level = Minecraft.getInstance().level;
            if (level != null) {
                Engine.rebuild(List.copyOf(event.getRecipeManager().getRecipes()), level.registryAccess());
            }
        });
    }

    private static void addPack(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) {
            return;
        }
        PackLocationInfo info = new PackLocationInfo(ID, Component.literal("Well-Read Oracle"), PackSource.BUILT_IN, Optional.empty());
        Pack pack = Pack.readMetaAndCreate(info, BuiltInPackSource.fromName(PagePack::new), PackType.CLIENT_RESOURCES,
                new PackSelectionConfig(true, Pack.Position.TOP, false));
        if (pack != null) {
            event.addRepositorySource(packs -> packs.accept(pack));
        }
    }
}
