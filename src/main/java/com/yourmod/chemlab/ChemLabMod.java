package com.yourmod.chemlab;

import com.mojang.logging.LogUtils;
import com.yourmod.chemlab.command.ChemLabCommands;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.LiveChemistryEngine;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModBlocks;
import com.yourmod.chemlab.registry.ModCreativeTabs;
import com.yourmod.chemlab.registry.ModItems;
import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

@Mod(ChemLabMod.MOD_ID)
public class ChemLabMod {
    public static final String MOD_ID = "chemlab";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ChemLabMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();

        ModBlocks.BLOCKS.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModBlockEntities.BLOCK_ENTITIES.register(modBus);
        ModMenus.MENUS.register(modBus);
        ModCreativeTabs.CREATIVE_TABS.register(modBus);

        modBus.addListener(this::onCommonSetup);

        MinecraftForge.EVENT_BUS.register(this);
        LOGGER.info("[ChemLab] Initialized Forge 1.20.1 organic chemistry module.");
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(ModNetwork::register);
    }

    @SubscribeEvent
    public void onServerAboutToStart(ServerAboutToStartEvent event) {
        ChemDatabase.getInstance().open();
        LiveChemistryEngine.onServerStarted();
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        LiveChemistryEngine.onServerStopped();
        ChemDatabase.getInstance().close();
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            LiveChemistryEngine.syncLiveCompoundsToPlayer(player);
            RealisticSynthesisManager.syncToPlayer(player);
        }
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        ChemLabCommands.register(event.getDispatcher());
    }
}
