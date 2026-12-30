package com.yourmod.chemlab.client;

import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.client.renderer.GasCylinderRenderer;
import com.yourmod.chemlab.client.renderer.GloveboxRenderer;
import com.yourmod.chemlab.client.renderer.LabApparatusRenderer;
import com.yourmod.chemlab.client.renderer.LabExhaustFanRenderer;
import com.yourmod.chemlab.client.renderer.LabHazardSignRenderer;
import com.yourmod.chemlab.client.renderer.LabInfoBoardRenderer;
import com.yourmod.chemlab.client.renderer.LabSlidingDoorRenderer;
import com.yourmod.chemlab.client.renderer.LargeFumeHoodRenderer;
import com.yourmod.chemlab.client.renderer.NmrSpectrometerRenderer;
import com.yourmod.chemlab.client.renderer.PigReceiverRenderer;
import com.yourmod.chemlab.client.renderer.ReactionFlaskRenderer;
import com.yourmod.chemlab.client.renderer.ReceivingFlaskRenderer;
import com.yourmod.chemlab.client.renderer.RotaryEvaporatorRenderer;
import com.yourmod.chemlab.client.renderer.SeparatoryFunnelRenderer;
import com.yourmod.chemlab.client.renderer.ThreeNeckFlaskRenderer;
import com.yourmod.chemlab.client.renderer.VacuumFiltrationRenderer;
import com.yourmod.chemlab.client.renderer.VacuumTrapRenderer;
import com.yourmod.chemlab.client.screen.GasCylinderScreen;
import com.yourmod.chemlab.client.screen.GloveboxScreen;
import com.yourmod.chemlab.client.screen.HeatingMantleScreen;
import com.yourmod.chemlab.client.screen.LabInstrumentScreen;
import com.yourmod.chemlab.client.screen.LabStorageScreen;
import com.yourmod.chemlab.client.screen.PigReceiverScreen;
import com.yourmod.chemlab.client.screen.ReactionFlaskScreen;
import com.yourmod.chemlab.client.screen.RotaryEvaporatorScreen;
import com.yourmod.chemlab.client.screen.SeparatoryFunnelScreen;
import com.yourmod.chemlab.client.screen.ThreeNeckFlaskScreen;
import com.yourmod.chemlab.client.screen.VacuumFiltrationScreen;
import com.yourmod.chemlab.client.screen.VacuumPumpScreen;
import com.yourmod.chemlab.client.tooltip.ClientMoleculeTooltip;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModItems;
import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.minecraftforge.client.event.RegisterColorHandlersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = ChemLabMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {}

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(ModMenus.HEATING_MANTLE.get(), HeatingMantleScreen::new);
            MenuScreens.register(ModMenus.REACTION_FLASK.get(), ReactionFlaskScreen::new);
            MenuScreens.register(ModMenus.THREE_NECK_FLASK.get(), ThreeNeckFlaskScreen::new);
            MenuScreens.register(ModMenus.SEPARATORY_FUNNEL.get(), SeparatoryFunnelScreen::new);
            MenuScreens.register(ModMenus.VACUUM_PUMP.get(), VacuumPumpScreen::new);
            MenuScreens.register(ModMenus.VACUUM_FILTRATION.get(), VacuumFiltrationScreen::new);
            MenuScreens.register(ModMenus.ROTARY_EVAPORATOR.get(), RotaryEvaporatorScreen::new);
            MenuScreens.register(ModMenus.PIG_RECEIVER.get(), PigReceiverScreen::new);
            MenuScreens.register(ModMenus.GAS_CYLINDER.get(), GasCylinderScreen::new);
            MenuScreens.register(ModMenus.GLOVEBOX.get(), GloveboxScreen::new);
            MenuScreens.register(ModMenus.LAB_STORAGE.get(), LabStorageScreen::new);
            MenuScreens.register(ModMenus.LAB_INSTRUMENT.get(), LabInstrumentScreen::new);
            // 确保在联机客户端上也能读取化合物中文名、沸点与颜色
            ChemDatabase.getInstance().open();
        });
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.REACTION_FLASK.get(), ReactionFlaskRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.THREE_NECK_FLASK.get(), ThreeNeckFlaskRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.RECEIVING_FLASK.get(), ReceivingFlaskRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.PIG_RECEIVER.get(), PigReceiverRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.VACUUM_TRAP.get(), VacuumTrapRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.SEPARATORY_FUNNEL.get(), SeparatoryFunnelRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.VACUUM_FILTRATION.get(), VacuumFiltrationRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.ROTARY_EVAPORATOR.get(), RotaryEvaporatorRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LAB_SLIDING_DOOR.get(), LabSlidingDoorRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LAB_HAZARD_SIGN.get(), LabHazardSignRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LAB_INFO_BOARD.get(), LabInfoBoardRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LARGE_FUME_HOOD.get(), LargeFumeHoodRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.NMR_SPECTROMETER.get(), NmrSpectrometerRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LAB_EXHAUST_FAN.get(), LabExhaustFanRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.GAS_CYLINDER.get(), GasCylinderRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.GLOVEBOX.get(), GloveboxRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LAB_VESSEL.get(), LabApparatusRenderer.LabVesselRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.TEST_TUBE_RACK.get(), LabApparatusRenderer.TestTubeRackRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.MORTAR_PESTLE.get(), LabApparatusRenderer.MortarPestleRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.CRUCIBLE.get(), LabApparatusRenderer.CrucibleRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.LAB_HEATER.get(), LabApparatusRenderer.LabHeaterRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.ALCOHOL_LAMP.get(), LabApparatusRenderer.AlcoholLampRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.MUFFLE_FURNACE.get(), LabApparatusRenderer.MuffleFurnaceRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.CHROMATOGRAPHY_COLUMN.get(), LabApparatusRenderer.ChromatographyColumnRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.SOXHLET_EXTRACTOR.get(), LabApparatusRenderer.SoxhletExtractorRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.SUBLIMATION_APPARATUS.get(), LabApparatusRenderer.SublimationApparatusRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.DESICCATOR.get(), LabApparatusRenderer.DesiccatorRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.VACUUM_OVEN.get(), LabApparatusRenderer.VacuumOvenRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.OIL_VACUUM_PUMP.get(), LabApparatusRenderer.OilVacuumPumpRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.SCHLENK_LINE.get(), LabApparatusRenderer.SchlenkLineRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.ICE_BATH.get(), LabApparatusRenderer.IceBathRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.DRY_ICE_ACETONE_BATH.get(), LabApparatusRenderer.DryIceAcetoneBathRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.AUTOCLAVE.get(), LabApparatusRenderer.AutoclaveRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.PHOTOCHEM_LAMP.get(), LabApparatusRenderer.PhotochemLampRenderer::new);
    }

    @SubscribeEvent
    public static void onRegisterItemColors(RegisterColorHandlersEvent.Item event) {
        event.register((stack, tintIndex) -> {
            String smi = GasCylinderBlockItem.getGasSmiles(stack);
            if (tintIndex == 1) {
                return GasChemistryHelper.getCylinderBodyColor(smi);
            }
            if (tintIndex == 2) {
                return GasChemistryHelper.getCylinderBandColor(smi);
            }
            return 0xFFFFFF;
        }, ModItems.GAS_CYLINDER.get());
    }

    @SubscribeEvent
    public static void onRegisterTooltipComponents(RegisterClientTooltipComponentFactoriesEvent event) {
        event.register(MoleculeTooltipComponent.class, ClientMoleculeTooltip::new);
    }

    @Mod.EventBusSubscriber(modid = ChemLabMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class ForgeEvents {
        private ForgeEvents() {}

        @SubscribeEvent
        public static void onClientLoggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
            RealisticSynthesisManager.resetClientState();
        }
    }
}
