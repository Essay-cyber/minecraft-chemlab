package com.yourmod.chemlab.registry;

import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.item.CatalystPacketItem;
import com.yourmod.chemlab.item.ClaisenHeadItem;
import com.yourmod.chemlab.item.CondenserItem;
import com.yourmod.chemlab.item.CrucibleBlockItem;
import com.yourmod.chemlab.item.DistillationHeadItem;
import com.yourmod.chemlab.item.DroppingFunnelItem;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.GlassStopperItem;
import com.yourmod.chemlab.item.GloveboxItem;
import com.yourmod.chemlab.item.LabManualItem;
import com.yourmod.chemlab.item.LabToolItem;
import com.yourmod.chemlab.item.LargeFumeHoodItem;
import com.yourmod.chemlab.item.NmrSpectrometerItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.ReceivingAdapterItem;
import com.yourmod.chemlab.item.RubberTubingItem;
import com.yourmod.chemlab.item.StirBarItem;
import com.yourmod.chemlab.item.StirBarRetrieverItem;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.item.ThickRubberTubingItem;
import com.yourmod.chemlab.item.TlcPlateItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModItems {
    private ModItems() {}

    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, ChemLabMod.MOD_ID);

    public static final RegistryObject<Item> REACTION_FLASK = ITEMS.register(
            "reaction_flask",
            () -> new BlockItem(ModBlocks.REACTION_FLASK.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> HEATING_MANTLE = ITEMS.register(
            "heating_mantle",
            () -> new BlockItem(ModBlocks.HEATING_MANTLE.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> THREE_NECK_FLASK = ITEMS.register(
            "three_neck_flask",
            () -> new BlockItem(ModBlocks.THREE_NECK_FLASK.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> SEPARATORY_FUNNEL = ITEMS.register(
            "separatory_funnel",
            () -> new BlockItem(ModBlocks.SEPARATORY_FUNNEL.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> RECEIVING_FLASK = ITEMS.register(
            "receiving_flask",
            () -> new BlockItem(ModBlocks.RECEIVING_FLASK.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> PIG_RECEIVER = ITEMS.register(
            "pig_receiver",
            () -> new BlockItem(ModBlocks.PIG_RECEIVER.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> VACUUM_TRAP = ITEMS.register(
            "vacuum_trap",
            () -> new BlockItem(ModBlocks.VACUUM_TRAP.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> VACUUM_PUMP = ITEMS.register(
            "vacuum_pump",
            () -> new BlockItem(ModBlocks.VACUUM_PUMP.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> VACUUM_FILTRATION = ITEMS.register(
            "vacuum_filtration",
            () -> new BlockItem(ModBlocks.VACUUM_FILTRATION.get(), new Item.Properties())
    );

    public static final RegistryObject<Item> ROTARY_EVAPORATOR = ITEMS.register(
            "rotary_evaporator",
            () -> new BlockItem(ModBlocks.ROTARY_EVAPORATOR.get(), new Item.Properties())
    );

    /** 实验室家具与设施方块物品 */
    public static final RegistryObject<Item> LAB_BENCH = ITEMS.register(
            "lab_bench",
            () -> new BlockItem(ModBlocks.LAB_BENCH.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> REAGENT_CABINET = ITEMS.register(
            "reagent_cabinet",
            () -> new BlockItem(ModBlocks.REAGENT_CABINET.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> REAGENT_RACK = ITEMS.register(
            "reagent_rack",
            () -> new BlockItem(ModBlocks.REAGENT_RACK.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_SINK = ITEMS.register(
            "lab_sink",
            () -> new BlockItem(ModBlocks.LAB_SINK.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> FUME_HOOD = ITEMS.register(
            "fume_hood",
            () -> new BlockItem(ModBlocks.FUME_HOOD.get(), new Item.Properties())
    );

    /** 实验室墙面、地板与照明灯具方块物品 */
    public static final RegistryObject<Item> LAB_WALL_PANEL = ITEMS.register(
            "lab_wall_panel",
            () -> new BlockItem(ModBlocks.LAB_WALL_PANEL.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_WALL_DADO = ITEMS.register(
            "lab_wall_dado",
            () -> new BlockItem(ModBlocks.LAB_WALL_DADO.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_SAFETY_SIGN = ITEMS.register(
            "lab_safety_sign",
            () -> new BlockItem(ModBlocks.LAB_SAFETY_SIGN.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_WINDOW_GLASS = ITEMS.register(
            "lab_window_glass",
            () -> new BlockItem(ModBlocks.LAB_WINDOW_GLASS.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_FLOOR_TILE = ITEMS.register(
            "lab_floor_tile",
            () -> new BlockItem(ModBlocks.LAB_FLOOR_TILE.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_FLOOR_HAZARD = ITEMS.register(
            "lab_floor_hazard",
            () -> new BlockItem(ModBlocks.LAB_FLOOR_HAZARD.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_CEILING_LIGHT = ITEMS.register(
            "lab_ceiling_light",
            () -> new BlockItem(ModBlocks.LAB_CEILING_LIGHT.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_TUBE_LIGHT = ITEMS.register(
            "lab_tube_light",
            () -> new BlockItem(ModBlocks.LAB_TUBE_LIGHT.get(), new Item.Properties())
    );

    /** 实验室安全门、国标警示标志与可编辑安全信息卡 */
    public static final RegistryObject<Item> LAB_SECURITY_DOOR = ITEMS.register(
            "lab_security_door",
            () -> new DoubleHighBlockItem(ModBlocks.LAB_SECURITY_DOOR.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_SLIDING_DOOR = ITEMS.register(
            "lab_sliding_door",
            () -> new DoubleHighBlockItem(ModBlocks.LAB_SLIDING_DOOR.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_HAZARD_SIGN = ITEMS.register(
            "lab_hazard_sign",
            () -> new BlockItem(ModBlocks.LAB_HAZARD_SIGN.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_INFO_BOARD = ITEMS.register(
            "lab_info_board",
            () -> new BlockItem(ModBlocks.LAB_INFO_BOARD.get(), new Item.Properties())
    );

    /** 2×5×4 / 10×2×4 大型通风橱与实验室排风管路系统 */
    public static final RegistryObject<Item> LARGE_FUME_HOOD = ITEMS.register(
            "large_fume_hood",
            () -> new LargeFumeHoodItem(ModBlocks.LARGE_FUME_HOOD.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> EXTRA_LARGE_FUME_HOOD = ITEMS.register(
            "extra_large_fume_hood",
            () -> new LargeFumeHoodItem(ModBlocks.EXTRA_LARGE_FUME_HOOD.get(), new Item.Properties().stacksTo(4))
    );
    public static final RegistryObject<Item> EXHAUST_DUCT = ITEMS.register(
            "exhaust_duct",
            () -> new BlockItem(ModBlocks.EXHAUST_DUCT.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> LAB_EXHAUST_FAN = ITEMS.register(
            "lab_exhaust_fan",
            () -> new BlockItem(ModBlocks.LAB_EXHAUST_FAN.get(), new Item.Properties())
    );

    /** 通用化学试剂瓶（具体化学成分保存在 NBT Mixture 中） */
    public static final RegistryObject<Item> REAGENT_BOTTLE = ITEMS.register(
            "reagent_bottle",
            () -> new ReagentBottleItem(new Item.Properties().stacksTo(16))
    );

    /** 催化剂包（用于向烧瓶投放不消耗的均相/固相催化剂） */
    public static final RegistryObject<Item> CATALYST_PACKET = ITEMS.register(
            "catalyst_packet",
            () -> new CatalystPacketItem(new Item.Properties().stacksTo(16))
    );

    /** 五种现实实验室构型 PTFE 磁力搅拌子 */
    public static final RegistryObject<Item> STIR_BAR_OLIVE = ITEMS.register(
            "stir_bar_olive",
            () -> new StirBarItem(StirBarShape.OLIVE, new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> STIR_BAR_OCTAGONAL = ITEMS.register(
            "stir_bar_octagonal",
            () -> new StirBarItem(StirBarShape.OCTAGONAL, new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> STIR_BAR_CROSS = ITEMS.register(
            "stir_bar_cross",
            () -> new StirBarItem(StirBarShape.CROSS, new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> STIR_BAR_TRIANGULAR = ITEMS.register(
            "stir_bar_triangular",
            () -> new StirBarItem(StirBarShape.TRIANGULAR, new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> STIR_BAR_GEAR = ITEMS.register(
            "stir_bar_gear",
            () -> new StirBarItem(StirBarShape.GEAR, new Item.Properties().stacksTo(16))
    );

    /** PTFE 磁子回收棒（隔空磁吸取出烧瓶内的搅拌子） */
    public static final RegistryObject<Item> STIR_BAR_RETRIEVER = ITEMS.register(
            "stir_bar_retriever",
            () -> new StirBarRetrieverItem(new Item.Properties().stacksTo(1))
    );

    /** 三种现实实验室磨口玻璃冷凝管 */
    public static final RegistryObject<Item> CONDENSER_LIEBIG = ITEMS.register(
            "condenser_liebig",
            () -> new CondenserItem(CondenserType.LIEBIG, new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> CONDENSER_ALLIHN = ITEMS.register(
            "condenser_allihn",
            () -> new CondenserItem(CondenserType.ALLIHN, new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> CONDENSER_GRAHAM = ITEMS.register(
            "condenser_graham",
            () -> new CondenserItem(CondenserType.GRAHAM, new Item.Properties().stacksTo(16))
    );

    /** 磨口玻璃塞、75° 蒸馏头、恒压滴液漏斗 */
    public static final RegistryObject<Item> GLASS_STOPPER = ITEMS.register(
            "glass_stopper",
            () -> new GlassStopperItem(new Item.Properties().stacksTo(32))
    );
    public static final RegistryObject<Item> DISTILLATION_HEAD = ITEMS.register(
            "distillation_head",
            () -> new DistillationHeadItem(new Item.Properties().stacksTo(16))
    );
    /** 双颈克莱森减压蒸馏头（带防暴沸毛细管） */
    public static final RegistryObject<Item> CLAISEN_HEAD = ITEMS.register(
            "claisen_head",
            () -> new ClaisenHeadItem(new Item.Properties().stacksTo(16))
    );
    public static final RegistryObject<Item> DROPPING_FUNNEL = ITEMS.register(
            "dropping_funnel",
            () -> new DroppingFunnelItem(new Item.Properties().stacksTo(16))
    );
    /** 105° 真空蒸馏接收管（牛角管） */
    public static final RegistryObject<Item> RECEIVING_ADAPTER = ITEMS.register(
            "receiving_adapter",
            () -> new ReceivingAdapterItem(new Item.Properties().stacksTo(16))
    );

    /** 实验室厚壁乳胶/硅胶胶皮管（通冷凝水 + 抽真空专用管路） */
    public static final RegistryObject<Item> RUBBER_TUBING = ITEMS.register(
            "rubber_tubing",
            () -> new RubberTubingItem(new Item.Properties().stacksTo(32))
    );

    /** 实验室高压加厚导气橡胶管（气体钢瓶 → 烧瓶/手套箱专用导气管路） */
    public static final RegistryObject<Item> THICK_RUBBER_TUBING = ITEMS.register(
            "thick_rubber_tubing",
            () -> new ThickRubberTubingItem(new Item.Properties().stacksTo(32))
    );

    /** 高压气体钢瓶（带减压阀，盛装常温气体试剂与高纯保护气） */
    public static final RegistryObject<Item> GAS_CYLINDER = ITEMS.register(
            "gas_cylinder",
            () -> new GasCylinderBlockItem(ModBlocks.GAS_CYLINDER.get(), new Item.Properties().stacksTo(8))
    );

    /** 5×2×4 无水无氧惰性气体手套箱 */
    public static final RegistryObject<Item> GLOVEBOX = ITEMS.register(
            "glovebox",
            () -> new GloveboxItem(ModBlocks.GLOVEBOX.get(), new Item.Properties().stacksTo(4))
    );

    /** 10×2×4 大型双工位无水无氧惰性气体手套箱 */
    public static final RegistryObject<Item> LARGE_GLOVEBOX = ITEMS.register(
            "large_glovebox",
            () -> new GloveboxItem(ModBlocks.LARGE_GLOVEBOX.get(), new Item.Properties().stacksTo(4))
    );

    // ========= 有机化学实验室仪器总览新增全套方块物品与工具 =========

    public static final RegistryObject<Item> PEAR_SHAPED_FLASK = ITEMS.register("pear_shaped_flask", () -> new BlockItem(ModBlocks.PEAR_SHAPED_FLASK.get(), new Item.Properties()));
    public static final RegistryObject<Item> ERLENMEYER_FLASK = ITEMS.register("erlenmeyer_flask", () -> new BlockItem(ModBlocks.ERLENMEYER_FLASK.get(), new Item.Properties()));
    public static final RegistryObject<Item> LAB_BEAKER = ITEMS.register("lab_beaker", () -> new BlockItem(ModBlocks.LAB_BEAKER.get(), new Item.Properties()));
    public static final RegistryObject<Item> VOLUMETRIC_FLASK = ITEMS.register("volumetric_flask", () -> new BlockItem(ModBlocks.VOLUMETRIC_FLASK.get(), new Item.Properties()));
    public static final RegistryObject<Item> TEST_TUBE_RACK = ITEMS.register("test_tube_rack", () -> new BlockItem(ModBlocks.TEST_TUBE_RACK.get(), new Item.Properties()));
    public static final RegistryObject<Item> LAB_STAND = ITEMS.register("lab_stand", () -> new BlockItem(ModBlocks.LAB_STAND.get(), new Item.Properties()));
    public static final RegistryObject<Item> MORTAR_PESTLE = ITEMS.register("mortar_pestle", () -> new BlockItem(ModBlocks.MORTAR_PESTLE.get(), new Item.Properties()));
    public static final RegistryObject<Item> CRUCIBLE = ITEMS.register("crucible", () -> new CrucibleBlockItem(ModBlocks.CRUCIBLE.get(), new Item.Properties().stacksTo(16)));

    public static final RegistryObject<Item> HOTPLATE_STIRRER = ITEMS.register("hotplate_stirrer", () -> new BlockItem(ModBlocks.HOTPLATE_STIRRER.get(), new Item.Properties()));
    public static final RegistryObject<Item> WATER_BATH = ITEMS.register("water_bath", () -> new BlockItem(ModBlocks.WATER_BATH.get(), new Item.Properties()));
    public static final RegistryObject<Item> CHILLER_BATH = ITEMS.register("chiller_bath", () -> new BlockItem(ModBlocks.CHILLER_BATH.get(), new Item.Properties()));
    public static final RegistryObject<Item> OIL_SAND_BATH = ITEMS.register("oil_sand_bath", () -> new BlockItem(ModBlocks.OIL_SAND_BATH.get(), new Item.Properties()));
    public static final RegistryObject<Item> ICE_BATH = ITEMS.register("ice_bath", () -> new BlockItem(ModBlocks.ICE_BATH.get(), new Item.Properties()));
    public static final RegistryObject<Item> DRY_ICE_ACETONE_BATH = ITEMS.register("dry_ice_acetone_bath", () -> new BlockItem(ModBlocks.DRY_ICE_ACETONE_BATH.get(), new Item.Properties()));
    public static final RegistryObject<Item> DRY_ICE = ITEMS.register("dry_ice", () -> new com.yourmod.chemlab.item.DryIceItem(new Item.Properties().stacksTo(64)));
    public static final RegistryObject<Item> ALCOHOL_LAMP = ITEMS.register("alcohol_lamp", () -> new BlockItem(ModBlocks.ALCOHOL_LAMP.get(), new Item.Properties()));
    public static final RegistryObject<Item> MUFFLE_FURNACE = ITEMS.register("muffle_furnace", () -> new BlockItem(ModBlocks.MUFFLE_FURNACE.get(), new Item.Properties()));
    public static final RegistryObject<Item> VORTEX_MIXER = ITEMS.register("vortex_mixer", () -> new BlockItem(ModBlocks.VORTEX_MIXER.get(), new Item.Properties()));
    public static final RegistryObject<Item> ULTRASONIC_BATH = ITEMS.register("ultrasonic_bath", () -> new BlockItem(ModBlocks.ULTRASONIC_BATH.get(), new Item.Properties()));

    public static final RegistryObject<Item> CHROMATOGRAPHY_COLUMN = ITEMS.register("chromatography_column", () -> new BlockItem(ModBlocks.CHROMATOGRAPHY_COLUMN.get(), new Item.Properties()));
    public static final RegistryObject<Item> SOXHLET_EXTRACTOR = ITEMS.register("soxhlet_extractor", () -> new BlockItem(ModBlocks.SOXHLET_EXTRACTOR.get(), new Item.Properties()));
    public static final RegistryObject<Item> SUBLIMATION_APPARATUS = ITEMS.register("sublimation_apparatus", () -> new BlockItem(ModBlocks.SUBLIMATION_APPARATUS.get(), new Item.Properties()));
    public static final RegistryObject<Item> DESICCATOR = ITEMS.register("desiccator", () -> new BlockItem(ModBlocks.DESICCATOR.get(), new Item.Properties()));
    public static final RegistryObject<Item> VACUUM_OVEN = ITEMS.register("vacuum_oven", () -> new BlockItem(ModBlocks.VACUUM_OVEN.get(), new Item.Properties()));
    public static final RegistryObject<Item> OIL_VACUUM_PUMP = ITEMS.register("oil_vacuum_pump", () -> new BlockItem(ModBlocks.OIL_VACUUM_PUMP.get(), new Item.Properties()));
    public static final RegistryObject<Item> SCHLENK_LINE = ITEMS.register("schlenk_line", () -> new BlockItem(ModBlocks.SCHLENK_LINE.get(), new Item.Properties()));

    public static final RegistryObject<Item> ANALYTICAL_BALANCE = ITEMS.register("analytical_balance", () -> new BlockItem(ModBlocks.ANALYTICAL_BALANCE.get(), new Item.Properties()));
    public static final RegistryObject<Item> MELTING_POINT_APPARATUS = ITEMS.register("melting_point_apparatus", () -> new BlockItem(ModBlocks.MELTING_POINT_APPARATUS.get(), new Item.Properties()));
    public static final RegistryObject<Item> TLC_CHAMBER = ITEMS.register("tlc_chamber", () -> new BlockItem(ModBlocks.TLC_CHAMBER.get(), new Item.Properties()));
    public static final RegistryObject<Item> UV_LAMP = ITEMS.register("uv_lamp", () -> new BlockItem(ModBlocks.UV_LAMP.get(), new Item.Properties()));
    public static final RegistryObject<Item> PH_METER = ITEMS.register("ph_meter", () -> new BlockItem(ModBlocks.PH_METER.get(), new Item.Properties()));
    public static final RegistryObject<Item> IR_SPECTROMETER = ITEMS.register("ir_spectrometer", () -> new BlockItem(ModBlocks.IR_SPECTROMETER.get(), new Item.Properties()));
    public static final RegistryObject<Item> GC_MS_ANALYZER = ITEMS.register("gc_ms_analyzer", () -> new BlockItem(ModBlocks.GC_MS_ANALYZER.get(), new Item.Properties()));
    public static final RegistryObject<Item> NMR_SPECTROMETER = ITEMS.register("nmr_spectrometer", () -> new NmrSpectrometerItem(ModBlocks.NMR_SPECTROMETER.get(), new Item.Properties().stacksTo(4)));
    public static final RegistryObject<Item> RETROSYNTHESIS_WORKSTATION = ITEMS.register("retrosynthesis_workstation", () -> new BlockItem(ModBlocks.RETROSYNTHESIS_WORKSTATION.get(), new Item.Properties()));
    public static final RegistryObject<Item> AUTOCLAVE = ITEMS.register("autoclave", () -> new BlockItem(ModBlocks.AUTOCLAVE.get(), new Item.Properties()));
    public static final RegistryObject<Item> PHOTOCHEM_LAMP = ITEMS.register("photochem_lamp", () -> new BlockItem(ModBlocks.PHOTOCHEM_LAMP.get(), new Item.Properties()));

    /** 5 种新型烧瓶顶口磨口配件 */
    public static final RegistryObject<Item> VIGREUX_COLUMN = ITEMS.register("vigreux_column", () -> new CondenserItem(CondenserType.VIGREUX, new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> DEAN_STARK_TRAP = ITEMS.register("dean_stark_trap", () -> new CondenserItem(CondenserType.DEAN_STARK, new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> DRYING_TUBE = ITEMS.register("drying_tube", () -> new CondenserItem(CondenserType.DRYING_TUBE, new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> RUBBER_SEPTUM = ITEMS.register("rubber_septum", () -> new CondenserItem(CondenserType.RUBBER_SEPTUM, new Item.Properties().stacksTo(32)));
    public static final RegistryObject<Item> OVERHEAD_STIRRER = ITEMS.register("overhead_stirrer", () -> new CondenserItem(CondenserType.OVERHEAD_STIRRER, new Item.Properties().stacksTo(8)));

    /** 试管 / 离心管 / TLC 薄层色谱板 */
    public static final RegistryObject<Item> TEST_TUBE = ITEMS.register("test_tube", () -> new TestTubeItem(false, new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> CENTRIFUGE_TUBE = ITEMS.register("centrifuge_tube", () -> new TestTubeItem(true, new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> TLC_PLATE = ITEMS.register("tlc_plate", () -> new TlcPlateItem(new Item.Properties().stacksTo(32)));

    /** 有机化学实验室操作手册（全仪器参数、管路连接、波谱与安全指南） */
    public static final RegistryObject<Item> LAB_MANUAL = ITEMS.register(
            "lab_manual",
            () -> new LabManualItem(new Item.Properties().stacksTo(1).rarity(net.minecraft.world.item.Rarity.UNCOMMON))
    );

    /** 9 种实验室精密手持工具 */
    public static final RegistryObject<Item> MICROPIPETTE = ITEMS.register("micropipette", () -> new LabToolItem(LabToolItem.ToolKind.MICROPIPETTE, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> LAB_THERMOMETER = ITEMS.register("lab_thermometer", () -> new LabToolItem(LabToolItem.ToolKind.THERMOMETER, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> VACUUM_GAUGE = ITEMS.register("vacuum_gauge", () -> new LabToolItem(LabToolItem.ToolKind.VACUUM_GAUGE, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> LAB_SYRINGE = ITEMS.register("lab_syringe", () -> new LabToolItem(LabToolItem.ToolKind.SYRINGE, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> CRUCIBLE_TONGS = ITEMS.register("crucible_tongs", () -> new LabToolItem(LabToolItem.ToolKind.CRUCIBLE_TONGS, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> LAB_SPATULA = ITEMS.register("lab_spatula", () -> new LabToolItem(LabToolItem.ToolKind.SPATULA, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> LAB_SCRAPER = ITEMS.register("lab_scraper", () -> new LabToolItem(LabToolItem.ToolKind.SCRAPER, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> WASH_BOTTLE = ITEMS.register("wash_bottle", () -> new LabToolItem(LabToolItem.ToolKind.WASH_BOTTLE, new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> GLASS_ROD = ITEMS.register("glass_rod", () -> new LabToolItem(LabToolItem.ToolKind.GLASS_ROD, new Item.Properties().stacksTo(1)));
}
