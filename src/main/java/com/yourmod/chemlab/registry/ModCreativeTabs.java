package com.yourmod.chemlab.registry;

import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.core.model.CreativeReagentCatalog;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.item.CatalystPacketItem;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/**
 * ChemLab 创造模式物品栏五大分类：
 * 1. 建筑方块（实验室家具、大型防护设备、墙地灯门与安全标牌）
 * 2. 仪器（反应容器、加热控温浴、磨口玻璃配件、分离纯化、真空/Schlenk、分析仪器与手工工具）
 * 3. 气体钢瓶（空钢瓶及全套国标色标高压气体钢瓶）
 * 4. 液体试剂（常温液态有机溶剂、浓酸水溶液、液态酸酐/酰氯/醛酮/烯炔与芳香原料）
 * 5. 固体试剂（固相催化剂、氧化钙等无机金属试剂、干燥剂、强弱碱、氧化还原剂与固体有机砌块）
 */
public final class ModCreativeTabs {
    private ModCreativeTabs() {}

    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ChemLabMod.MOD_ID);

    /** 1. 建筑方块 */
    public static final RegistryObject<CreativeModeTab> CHEMLAB_BUILDING_TAB = CREATIVE_TABS.register(
            "chemlab_building",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.chemlab.building"))
                    .icon(() -> new ItemStack(ModItems.LAB_BENCH.get()))
                    .displayItems((params, output) -> {
                        // 实验室核心家具与大型防护设施
                        output.accept(ModItems.LAB_BENCH.get());
                        output.accept(ModItems.LAB_SINK.get());
                        output.accept(ModItems.REAGENT_CABINET.get());
                        output.accept(ModItems.REAGENT_RACK.get());
                        output.accept(ModItems.FUME_HOOD.get());
                        output.accept(ModItems.LARGE_FUME_HOOD.get());
                        output.accept(ModItems.EXTRA_LARGE_FUME_HOOD.get());
                        output.accept(ModItems.GLOVEBOX.get());
                        output.accept(ModItems.LARGE_GLOVEBOX.get());
                        output.accept(ModItems.EXHAUST_DUCT.get());
                        output.accept(ModItems.LAB_EXHAUST_FAN.get());

                        // 实验室墙地、观察窗、灯具、安全门与标牌
                        output.accept(ModItems.LAB_WALL_PANEL.get());
                        output.accept(ModItems.LAB_WALL_DADO.get());
                        output.accept(ModItems.LAB_WINDOW_GLASS.get());
                        output.accept(ModItems.LAB_FLOOR_TILE.get());
                        output.accept(ModItems.LAB_FLOOR_HAZARD.get());
                        output.accept(ModItems.LAB_CEILING_LIGHT.get());
                        output.accept(ModItems.LAB_TUBE_LIGHT.get());
                        output.accept(ModItems.LAB_SECURITY_DOOR.get());
                        output.accept(ModItems.LAB_SLIDING_DOOR.get());
                        output.accept(ModItems.LAB_SAFETY_SIGN.get());
                        output.accept(ModItems.LAB_HAZARD_SIGN.get());
                        output.accept(ModItems.LAB_INFO_BOARD.get());
                    })
                    .build()
    );

    /** 2. 仪器 */
    public static final RegistryObject<CreativeModeTab> CHEMLAB_APPARATUS_TAB = CREATIVE_TABS.register(
            "chemlab_apparatus",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.chemlab.apparatus"))
                    .icon(() -> new ItemStack(ModItems.REACTION_FLASK.get()))
                    .displayItems((params, output) -> {
                        // 实验室操作手册（置于仪器页首位便于查阅）
                        output.accept(ModItems.LAB_MANUAL.get());

                        // 反应与接收容器
                        output.accept(ModItems.REACTION_FLASK.get());
                        output.accept(ModItems.THREE_NECK_FLASK.get());
                        output.accept(ModItems.AUTOCLAVE.get());
                        output.accept(ModItems.PEAR_SHAPED_FLASK.get());
                        output.accept(ModItems.ERLENMEYER_FLASK.get());
                        output.accept(ModItems.LAB_BEAKER.get());
                        output.accept(ModItems.VOLUMETRIC_FLASK.get());
                        output.accept(ModItems.RECEIVING_FLASK.get());
                        output.accept(ModItems.PIG_RECEIVER.get());
                        output.accept(ModItems.VACUUM_TRAP.get());
                        output.accept(ModItems.TEST_TUBE_RACK.get());
                        output.accept(ModItems.TEST_TUBE.get());
                        output.accept(ModItems.CENTRIFUGE_TUBE.get());
                        output.accept(ModItems.CRUCIBLE.get());
                        output.accept(ModItems.REAGENT_BOTTLE.get()); // 空试剂瓶

                        // 加热、冷却、搅拌与分散设备
                        output.accept(ModItems.HEATING_MANTLE.get());
                        output.accept(ModItems.HOTPLATE_STIRRER.get());
                        output.accept(ModItems.WATER_BATH.get());
                        output.accept(ModItems.CHILLER_BATH.get());
                        output.accept(ModItems.OIL_SAND_BATH.get());
                        output.accept(ModItems.ICE_BATH.get());
                        output.accept(ModItems.DRY_ICE_ACETONE_BATH.get());
                        output.accept(ModItems.ALCOHOL_LAMP.get());
                        output.accept(ModItems.MUFFLE_FURNACE.get());
                        output.accept(ModItems.VORTEX_MIXER.get());
                        output.accept(ModItems.ULTRASONIC_BATH.get());

                        // 分离纯化、干燥与真空系统
                        output.accept(ModItems.SEPARATORY_FUNNEL.get());
                        output.accept(ModItems.VACUUM_FILTRATION.get());
                        output.accept(ModItems.ROTARY_EVAPORATOR.get());
                        output.accept(ModItems.CHROMATOGRAPHY_COLUMN.get());
                        output.accept(ModItems.SOXHLET_EXTRACTOR.get());
                        output.accept(ModItems.SUBLIMATION_APPARATUS.get());
                        output.accept(ModItems.DESICCATOR.get());
                        output.accept(ModItems.VACUUM_OVEN.get());
                        output.accept(ModItems.VACUUM_PUMP.get());
                        output.accept(ModItems.OIL_VACUUM_PUMP.get());
                        output.accept(ModItems.SCHLENK_LINE.get());
                        output.accept(ModItems.RUBBER_TUBING.get());
                        output.accept(ModItems.THICK_RUBBER_TUBING.get());

                        // 磨口玻璃配件（冷凝管 / 蒸馏头 / 分馏柱 / 滴液漏斗 / 干燥管 / 翻口塞 / 顶置搅拌器）
                        output.accept(ModItems.CONDENSER_LIEBIG.get());
                        output.accept(ModItems.CONDENSER_ALLIHN.get());
                        output.accept(ModItems.CONDENSER_GRAHAM.get());
                        output.accept(ModItems.VIGREUX_COLUMN.get());
                        output.accept(ModItems.DISTILLATION_HEAD.get());
                        output.accept(ModItems.CLAISEN_HEAD.get());
                        output.accept(ModItems.DEAN_STARK_TRAP.get());
                        output.accept(ModItems.RECEIVING_ADAPTER.get());
                        output.accept(ModItems.DROPPING_FUNNEL.get());
                        output.accept(ModItems.GLASS_STOPPER.get());
                        output.accept(ModItems.DRYING_TUBE.get());
                        output.accept(ModItems.RUBBER_SEPTUM.get());
                        output.accept(ModItems.OVERHEAD_STIRRER.get());

                        // 分析表征仪器
                        output.accept(ModItems.ANALYTICAL_BALANCE.get());
                        output.accept(ModItems.MELTING_POINT_APPARATUS.get());
                        output.accept(ModItems.TLC_CHAMBER.get());
                        output.accept(ModItems.TLC_PLATE.get());
                        output.accept(ModItems.UV_LAMP.get());
                        output.accept(ModItems.PHOTOCHEM_LAMP.get());
                        output.accept(ModItems.PH_METER.get());
                        output.accept(ModItems.IR_SPECTROMETER.get());
                        output.accept(ModItems.GC_MS_ANALYZER.get());
                        output.accept(ModItems.NMR_SPECTROMETER.get());
                        output.accept(ModItems.RETROSYNTHESIS_WORKSTATION.get());

                        // 铁架台、研钵、手工实验工具与 PTFE 磁力搅拌子
                        output.accept(ModItems.LAB_STAND.get());
                        output.accept(ModItems.MORTAR_PESTLE.get());
                        output.accept(ModItems.MICROPIPETTE.get());
                        output.accept(ModItems.LAB_THERMOMETER.get());
                        output.accept(ModItems.VACUUM_GAUGE.get());
                        output.accept(ModItems.LAB_SYRINGE.get());
                        output.accept(ModItems.CRUCIBLE_TONGS.get());
                        output.accept(ModItems.LAB_SPATULA.get());
                        output.accept(ModItems.LAB_SCRAPER.get());
                        output.accept(ModItems.WASH_BOTTLE.get());
                        output.accept(ModItems.GLASS_ROD.get());
                        output.accept(ModItems.STIR_BAR_OLIVE.get());
                        output.accept(ModItems.STIR_BAR_OCTAGONAL.get());
                        output.accept(ModItems.STIR_BAR_CROSS.get());
                        output.accept(ModItems.STIR_BAR_TRIANGULAR.get());
                        output.accept(ModItems.STIR_BAR_GEAR.get());
                        output.accept(ModItems.STIR_BAR_RETRIEVER.get());
                    })
                    .build()
    );

    /** 3. 气体钢瓶 */
    public static final RegistryObject<CreativeModeTab> CHEMLAB_GASES_TAB = CREATIVE_TABS.register(
            "chemlab_gases",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.chemlab.gases"))
                    .icon(() -> GasCylinderBlockItem.createWithGas("[Ar]", 50.0, "高纯氩气 (Ar)"))
                    .displayItems((params, output) -> {
                        output.accept(ModItems.GAS_CYLINDER.get()); // 空高压气体钢瓶
                        for (GasChemistryHelper.GasPreset preset : GasChemistryHelper.STANDARD_GASES) {
                            output.accept(GasCylinderBlockItem.createWithGas(preset.smiles(), 50.0, preset.fullName()));
                        }
                    })
                    .build()
    );

    /** 4. 液体试剂 */
    public static final RegistryObject<CreativeModeTab> CHEMLAB_LIQUIDS_TAB = CREATIVE_TABS.register(
            "chemlab_liquids",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.chemlab.liquids"))
                    .icon(() -> ReagentBottleItem.createWithSpecies("O=S(=O)(O)O", 1.0, "浓硫酸 (H2SO4)"))
                    .displayItems((params, output) -> {
                        for (CreativeReagentCatalog.ReagentEntry entry : CreativeReagentCatalog.LIQUID_ENTRIES) {
                            acceptEntry(output, entry);
                        }
                    })
                    .build()
    );

    /** 5. 固体试剂 */
    public static final RegistryObject<CreativeModeTab> CHEMLAB_SOLIDS_TAB = CREATIVE_TABS.register(
            "chemlab_solids",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.chemlab.solids"))
                    .icon(() -> ReagentBottleItem.createWithSpecies("[K+].[O]=[Mn](=[O])(=[O])[O-]", 1.0, "高锰酸钾 (KMnO4)"))
                    .displayItems((params, output) -> {
                        // 固相与路易斯酸催化剂包
                        output.accept(CatalystPacketItem.create("Pd/C", "钯碳催化剂 (Pd/C)"));
                        output.accept(CatalystPacketItem.create("Raney Ni", "雷尼镍催化剂 (Raney Ni)"));
                        output.accept(CatalystPacketItem.create("Pd(PPh3)4", "四(三苯基膦)钯 (Pd(PPh3)4)"));
                        output.accept(CatalystPacketItem.create("Grubbs II", "Grubbs 二代复分解催化剂 (Grubbs II)"));
                        output.accept(CatalystPacketItem.create("Lindlar", "林德拉催化剂 (Lindlar)"));
                        output.accept(CatalystPacketItem.create("AlCl3", "无水三氯化铝 (AlCl3)"));
                        output.accept(CatalystPacketItem.create("FeBr3", "三溴化铁 (FeBr3)"));
                        output.accept(CatalystPacketItem.create("FeCl3", "无水三氯化铁 (FeCl3)"));
                        output.accept(CatalystPacketItem.create("CuCl", "氯化亚铜 (CuCl / Sandmeyer)"));
                        output.accept(CatalystPacketItem.create("CuBr", "溴化亚铜 (CuBr / Sandmeyer)"));
                        output.accept(CatalystPacketItem.create("CuCN", "氰化亚铜 (CuCN / Sandmeyer)"));

                        for (CreativeReagentCatalog.ReagentEntry entry : CreativeReagentCatalog.SOLID_ENTRIES) {
                            acceptEntry(output, entry);
                        }
                    })
                    .build()
    );

    private static void acceptEntry(CreativeModeTab.Output output, CreativeReagentCatalog.ReagentEntry entry) {
        if (entry instanceof CreativeReagentCatalog.Single s) {
            output.accept(ReagentBottleItem.createWithSpecies(s.smiles(), s.moles(), s.label()));
        } else if (entry instanceof CreativeReagentCatalog.Solution sol) {
            output.accept(ReagentBottleItem.createSolution(sol.composition(), sol.label()));
        } else if (entry instanceof CreativeReagentCatalog.DryIce) {
            output.accept(ModItems.DRY_ICE.get());
        }
    }
}
