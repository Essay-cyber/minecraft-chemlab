package com.yourmod.chemlab.registry;

import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.block.AlcoholLampBlock;
import com.yourmod.chemlab.block.AnalyticalBalanceBlock;
import com.yourmod.chemlab.block.AutoclaveBlock;
import com.yourmod.chemlab.block.ChromatographyColumnBlock;
import com.yourmod.chemlab.block.CrucibleBlock;
import com.yourmod.chemlab.block.DesiccatorBlock;
import com.yourmod.chemlab.block.DryIceAcetoneBathBlock;
import com.yourmod.chemlab.block.ExhaustDuctBlock;
import com.yourmod.chemlab.block.ExtraLargeFumeHoodBlock;
import com.yourmod.chemlab.block.FumeHoodBlock;
import com.yourmod.chemlab.block.GasCylinderBlock;
import com.yourmod.chemlab.block.GcMsAnalyzerBlock;
import com.yourmod.chemlab.block.GloveboxBlock;
import com.yourmod.chemlab.block.GloveboxPartBlock;
import com.yourmod.chemlab.block.HeatingMantleBlock;
import com.yourmod.chemlab.block.IceBathBlock;
import com.yourmod.chemlab.block.IrSpectrometerBlock;
import com.yourmod.chemlab.block.LabBenchBlock;
import com.yourmod.chemlab.block.LabExhaustFanBlock;
import com.yourmod.chemlab.block.LabFacingDecorBlock;
import com.yourmod.chemlab.block.LabHazardSignBlock;
import com.yourmod.chemlab.block.LabHeaterBlock;
import com.yourmod.chemlab.block.LabInfoBoardBlock;
import com.yourmod.chemlab.block.LabLightBlock;
import com.yourmod.chemlab.block.LabSecurityDoorBlock;
import com.yourmod.chemlab.block.LabSinkBlock;
import com.yourmod.chemlab.block.LabSlidingDoorBlock;
import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.block.LabVesselBlock;
import com.yourmod.chemlab.block.LargeFumeHoodBlock;
import com.yourmod.chemlab.block.LargeFumeHoodPartBlock;
import com.yourmod.chemlab.block.LargeGloveboxBlock;
import com.yourmod.chemlab.block.MeltingPointApparatusBlock;
import com.yourmod.chemlab.block.MortarPestleBlock;
import com.yourmod.chemlab.block.MuffleFurnaceBlock;
import com.yourmod.chemlab.block.NmrSpectrometerBlock;
import com.yourmod.chemlab.block.NmrSpectrometerPartBlock;
import com.yourmod.chemlab.block.OilVacuumPumpBlock;
import com.yourmod.chemlab.block.PhMeterBlock;
import com.yourmod.chemlab.block.PhotochemLampBlock;
import com.yourmod.chemlab.block.PigReceiverBlock;
import com.yourmod.chemlab.block.ReactionFlaskBlock;
import com.yourmod.chemlab.block.RetrosynthesisWorkstationBlock;
import com.yourmod.chemlab.block.ReagentCabinetBlock;
import com.yourmod.chemlab.block.ReagentRackBlock;
import com.yourmod.chemlab.block.ReceivingFlaskBlock;
import com.yourmod.chemlab.block.RotaryEvaporatorBlock;
import com.yourmod.chemlab.block.SchlenkLineBlock;
import com.yourmod.chemlab.block.SeparatoryFunnelBlock;
import com.yourmod.chemlab.block.SoxhletExtractorBlock;
import com.yourmod.chemlab.block.SublimationApparatusBlock;
import com.yourmod.chemlab.block.TestTubeRackBlock;
import com.yourmod.chemlab.block.ThreeNeckFlaskBlock;
import com.yourmod.chemlab.block.TlcChamberBlock;
import com.yourmod.chemlab.block.UltrasonicBathBlock;
import com.yourmod.chemlab.block.UvLampBlock;
import com.yourmod.chemlab.block.VacuumFiltrationBlock;
import com.yourmod.chemlab.block.VacuumOvenBlock;
import com.yourmod.chemlab.block.VacuumPumpBlock;
import com.yourmod.chemlab.block.VacuumTrapBlock;
import com.yourmod.chemlab.block.VortexMixerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GlassBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModBlocks {
    private ModBlocks() {}

    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, ChemLabMod.MOD_ID);

    /** 圆底反应烧瓶 */
    public static final RegistryObject<Block> REACTION_FLASK = BLOCKS.register(
            "reaction_flask",
            () -> new ReactionFlaskBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(0.4f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 磁力加热套（多档位控温热源） */
    public static final RegistryObject<Block> HEATING_MANTLE = BLOCKS.register(
            "heating_mantle",
            () -> new HeatingMantleBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(HeatingMantleBlock.HEAT_LEVEL) > 0 ? 6 : 0))
    );

    /** 三颈圆底烧瓶（多口有机合成核心反应器） */
    public static final RegistryObject<Block> THREE_NECK_FLASK = BLOCKS.register(
            "three_neck_flask",
            () -> new ThreeNeckFlaskBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(0.45f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 梨形分液漏斗（含铁架台支架，基于 logP 与密度自动萃取分层） */
    public static final RegistryObject<Block> SEPARATORY_FUNNEL = BLOCKS.register(
            "separatory_funnel",
            () -> new SeparatoryFunnelBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(0.5f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 蒸馏接收瓶（搭配蒸馏接收管/牛角管自动收集蒸馏馏分） */
    public static final RegistryObject<Block> RECEIVING_FLASK = BLOCKS.register(
            "receiving_flask",
            () -> new ReceivingFlaskBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(0.45f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 三口真空分馏接收器（猪头接收器，支持不断真空三瓶切换收集） */
    public static final RegistryObject<Block> PIG_RECEIVER = BLOCKS.register(
            "pig_receiver",
            () -> new PigReceiverBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(0.55f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 减压冷阱安全缓冲瓶（杜瓦冷浴 + 玻璃冷阱捕集，增效真空并防倒吸） */
    public static final RegistryObject<Block> VACUUM_TRAP = BLOCKS.register(
            "vacuum_trap",
            () -> new VacuumTrapBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(0.8f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 循环水式多用真空泵（低温减压蒸馏动力源） */
    public static final RegistryObject<Block> VACUUM_PUMP = BLOCKS.register(
            "vacuum_pump",
            () -> new VacuumPumpBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.2f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(VacuumPumpBlock.RUNNING) ? 5 : 0))
    );

    /** 布氏漏斗减压抽滤装置（瓷质布氏漏斗 + 滤纸 + 侧支抽滤瓶） */
    public static final RegistryObject<Block> VACUUM_FILTRATION = BLOCKS.register(
            "vacuum_filtration",
            () -> new VacuumFiltrationBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(0.6f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 旋转蒸发仪（恒温水浴 + 旋转斜瓶 + 蛇形冷凝柱 + 接收瓶） */
    public static final RegistryObject<Block> ROTARY_EVAPORATOR = BLOCKS.register(
            "rotary_evaporator",
            () -> new RotaryEvaporatorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.4f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(RotaryEvaporatorBlock.RUNNING) ? 6 : 0))
    );

    /** 耐腐蚀环氧树脂中央实验台（自带 9 格台下抽屉） */
    public static final RegistryObject<Block> LAB_BENCH = BLOCKS.register(
            "lab_bench",
            () -> new LabBenchBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(2.5f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 耐腐蚀玻璃门试剂柜（27 格大容量药品与玻璃器皿柜） */
    public static final RegistryObject<Block> REAGENT_CABINET = BLOCKS.register(
            "reagent_cabinet",
            () -> new ReagentCabinetBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ)
                    .strength(2.2f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 实验台桌面双层试剂架（18 格快取陈列架） */
    public static final RegistryObject<Block> REAGENT_RACK = BLOCKS.register(
            "reagent_rack",
            () -> new ReagentRackBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.5f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 实验室水槽（带 3D 鹅颈纯水龙头：接水 & 清洗试剂瓶） */
    public static final RegistryObject<Block> LAB_SINK = BLOCKS.register(
            "lab_sink",
            () -> new LabSinkBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(2.5f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 实验室通风橱排风罩（悬装在反应区上方，带防溅玻璃与 LED 照明） */
    public static final RegistryObject<Block> FUME_HOOD = BLOCKS.register(
            "fume_hood",
            () -> new FumeHoodBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ)
                    .strength(2.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(FumeHoodBlock.ACTIVE) ? 12 : 0))
    );

    // ========= 实验室建筑装饰方块（墙面 / 观察窗 / 地板 / 灯具） =========

    /** 实验室洁净模块化墙板 */
    public static final RegistryObject<Block> LAB_WALL_PANEL = BLOCKS.register(
            "lab_wall_panel",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ)
                    .strength(2.0f)
                    .sound(SoundType.STONE))
    );

    /** 实验室白蓝双色防腐蚀护墙板（踢脚线+蓝灰护墙） */
    public static final RegistryObject<Block> LAB_WALL_DADO = BLOCKS.register(
            "lab_wall_dado",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ)
                    .strength(2.0f)
                    .sound(SoundType.STONE))
    );

    /** 实验室安全警示标识壁板 */
    public static final RegistryObject<Block> LAB_SAFETY_SIGN = BLOCKS.register(
            "lab_safety_sign",
            () -> new LabFacingDecorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ)
                    .strength(2.0f)
                    .sound(SoundType.STONE))
    );

    /** 实验室双层防爆观察窗玻璃 */
    public static final RegistryObject<Block> LAB_WINDOW_GLASS = BLOCKS.register(
            "lab_window_glass",
            () -> new GlassBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.NONE)
                    .strength(1.0f)
                    .sound(SoundType.GLASS)
                    .noOcclusion()
                    .isValidSpawn((s, l, p, t) -> false)
                    .isRedstoneConductor((s, l, p) -> false)
                    .isSuffocating((s, l, p) -> false)
                    .isViewBlocking((s, l, p) -> false))
    );

    /** 实验室防静电环氧地砖 */
    public static final RegistryObject<Block> LAB_FLOOR_TILE = BLOCKS.register(
            "lab_floor_tile",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_LIGHT_GRAY)
                    .strength(2.0f)
                    .sound(SoundType.STONE))
    );

    /** 实验室黄黑安全警示防滑地砖 */
    public static final RegistryObject<Block> LAB_FLOOR_HAZARD = BLOCKS.register(
            "lab_floor_hazard",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_YELLOW)
                    .strength(2.0f)
                    .sound(SoundType.STONE))
    );

    /** 实验室嵌入式 LED 吸顶面板灯（右键开关，亮度 15） */
    public static final RegistryObject<Block> LAB_CEILING_LIGHT = BLOCKS.register(
            "lab_ceiling_light",
            () -> new LabLightBlock(
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.QUARTZ)
                            .strength(1.0f)
                            .sound(SoundType.GLASS)
                            .noOcclusion()
                            .lightLevel(state -> state.getValue(LabLightBlock.LIT) ? 15 : 0),
                    Block.box(1.0, 14.5, 1.0, 15.0, 16.0, 15.0),
                    Block.box(1.0, 14.5, 1.0, 15.0, 16.0, 15.0)
            )
    );

    /** 实验室防爆双管长条吊灯（随朝向排布，右键开关，亮度 15） */
    public static final RegistryObject<Block> LAB_TUBE_LIGHT = BLOCKS.register(
            "lab_tube_light",
            () -> new LabLightBlock(
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.METAL)
                            .strength(1.2f)
                            .sound(SoundType.GLASS)
                            .noOcclusion()
                            .lightLevel(state -> state.getValue(LabLightBlock.LIT) ? 15 : 0),
                    Block.box(0.0, 10.5, 4.5, 16.0, 16.0, 11.5),
                    Block.box(4.5, 10.5, 0.0, 11.5, 16.0, 16.0)
            )
    );

    /** 实验室防爆观察窗平开安全门 */
    public static final RegistryObject<Block> LAB_SECURITY_DOOR = BLOCKS.register(
            "lab_security_door",
            () -> new LabSecurityDoorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 实验室电动可伸缩推拉安全门（支持双门对开联动与红石信号控制） */
    public static final RegistryObject<Block> LAB_SLIDING_DOOR = BLOCKS.register(
            "lab_sliding_door",
            () -> new LabSlidingDoorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 贴墙式实验室国标警示标志牌（内置 20 种高清国标安全标志） */
    public static final RegistryObject<Block> LAB_HAZARD_SIGN = BLOCKS.register(
            "lab_hazard_sign",
            () -> new LabHazardSignBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.QUARTZ)
                    .strength(0.8f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 贴墙式实验室安全信息卡（全字段可自定义编辑并实时上墙展示） */
    public static final RegistryObject<Block> LAB_INFO_BOARD = BLOCKS.register(
            "lab_info_board",
            () -> new LabInfoBoardBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLUE)
                    .strength(1.0f)
                    .sound(SoundType.GLASS)
                    .noOcclusion())
    );

    /** 2×5×4 大型实验室通风橱主控方块（半砖耐腐蚀台面 + 5格宽可升降防爆玻璃 + 顶部排风口） */
    public static final RegistryObject<Block> LARGE_FUME_HOOD = BLOCKS.register(
            "large_fume_hood",
            () -> new LargeFumeHoodBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(2.8f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 10×2×4 超大型双工位实验室通风橱主控方块（中央 8×2 贯通工位 + 顶部双排风法兰口） */
    public static final RegistryObject<Block> EXTRA_LARGE_FUME_HOOD = BLOCKS.register(
            "extra_large_fume_hood",
            () -> new ExtraLargeFumeHoodBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 2×5×4 大型实验室通风橱从属底座/集风顶罩/排风法兰口方块 */
    public static final RegistryObject<Block> LARGE_FUME_HOOD_PART = BLOCKS.register(
            "large_fume_hood_part",
            () -> new LargeFumeHoodPartBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(2.8f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(LargeFumeHoodPartBlock.LIT) ? 15 : 0))
    );

    /** 实验室防腐蚀 PP/镀锌排气管（6向自动连接通风橱与排风风扇） */
    public static final RegistryObject<Block> EXHAUST_DUCT = BLOCKS.register(
            "exhaust_duct",
            () -> new ExhaustDuctBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.6f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 实验室防爆排风风扇（通过排气管驱动通风橱负压抽风） */
    public static final RegistryObject<Block> LAB_EXHAUST_FAN = BLOCKS.register(
            "lab_exhaust_fan",
            () -> new LabExhaustFanBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.4f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(LabExhaustFanBlock.RUNNING) ? 6 : 0))
    );

    /** 2 格高高压气体钢瓶（盛装各类气态试剂与高纯惰性保护气） */
    public static final RegistryObject<Block> GAS_CYLINDER = BLOCKS.register(
            "gas_cylinder",
            () -> new GasCylinderBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.5f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 5×2×4 无水无氧惰性气体手套箱主控核心方块 */
    public static final RegistryObject<Block> GLOVEBOX = BLOCKS.register(
            "glovebox",
            () -> new GloveboxBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 10×2×4 大型双工位无水无氧惰性气体手套箱主控核心方块 */
    public static final RegistryObject<Block> LARGE_GLOVEBOX = BLOCKS.register(
            "large_glovebox",
            () -> new LargeGloveboxBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.2f)
                    .sound(SoundType.METAL)
                    .noOcclusion())
    );

    /** 5×2×4 无水无氧惰性气体手套箱从属碰撞/台面/照明方块 */
    public static final RegistryObject<Block> GLOVEBOX_PART = BLOCKS.register(
            "glovebox_part",
            () -> new GloveboxPartBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(GloveboxPartBlock.LIT) ? 15 : 0))
    );

    // ========= 有机化学实验室总览扩充全套实验仪器 =========

    public static final RegistryObject<Block> PEAR_SHAPED_FLASK = BLOCKS.register(
            "pear_shaped_flask",
            () -> new LabVesselBlock(LabVesselBlock.VesselKind.PEAR_SHAPED,
                    BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.4f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> ERLENMEYER_FLASK = BLOCKS.register(
            "erlenmeyer_flask",
            () -> new LabVesselBlock(LabVesselBlock.VesselKind.ERLENMEYER,
                    BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.4f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> LAB_BEAKER = BLOCKS.register(
            "lab_beaker",
            () -> new LabVesselBlock(LabVesselBlock.VesselKind.BEAKER,
                    BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.4f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> VOLUMETRIC_FLASK = BLOCKS.register(
            "volumetric_flask",
            () -> new LabVesselBlock(LabVesselBlock.VesselKind.VOLUMETRIC,
                    BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.4f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> TEST_TUBE_RACK = BLOCKS.register(
            "test_tube_rack",
            () -> new TestTubeRackBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(1.0f).sound(SoundType.WOOD).noOcclusion())
    );
    public static final RegistryObject<Block> LAB_STAND = BLOCKS.register(
            "lab_stand",
            () -> new LabStandBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.8f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> MORTAR_PESTLE = BLOCKS.register(
            "mortar_pestle",
            () -> new MortarPestleBlock(BlockBehaviour.Properties.of().mapColor(MapColor.QUARTZ).strength(1.2f).sound(SoundType.STONE).noOcclusion())
    );
    public static final RegistryObject<Block> CRUCIBLE = BLOCKS.register(
            "crucible",
            () -> new CrucibleBlock(BlockBehaviour.Properties.of().mapColor(MapColor.QUARTZ).strength(1.2f).sound(SoundType.STONE).noOcclusion())
    );

    public static final RegistryObject<Block> HOTPLATE_STIRRER = BLOCKS.register(
            "hotplate_stirrer",
            () -> new LabHeaterBlock(LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER,
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.0f).sound(SoundType.METAL).noOcclusion()
                            .lightLevel(s -> s.getValue(LabHeaterBlock.ACTIVE) ? 6 : 0))
    );
    public static final RegistryObject<Block> WATER_BATH = BLOCKS.register(
            "water_bath",
            () -> new LabHeaterBlock(LabHeaterBlock.HeaterKind.WATER_BATH,
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.0f).sound(SoundType.METAL).noOcclusion()
                            .lightLevel(s -> s.getValue(LabHeaterBlock.ACTIVE) ? 4 : 0))
    );
    public static final RegistryObject<Block> CHILLER_BATH = BLOCKS.register(
            "chiller_bath",
            () -> new LabHeaterBlock(LabHeaterBlock.HeaterKind.CHILLER_BATH,
                    BlockBehaviour.Properties.of().mapColor(MapColor.ICE).strength(2.0f).sound(SoundType.METAL).noOcclusion()
                            .lightLevel(s -> s.getValue(LabHeaterBlock.ACTIVE) ? 5 : 0))
    );
    public static final RegistryObject<Block> OIL_SAND_BATH = BLOCKS.register(
            "oil_sand_bath",
            () -> new LabHeaterBlock(LabHeaterBlock.HeaterKind.OIL_SAND_BATH,
                    BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.0f).sound(SoundType.METAL).noOcclusion()
                            .lightLevel(s -> s.getValue(LabHeaterBlock.ACTIVE) ? 5 : 0))
    );
    public static final RegistryObject<Block> ICE_BATH = BLOCKS.register(
            "ice_bath",
            () -> new IceBathBlock(BlockBehaviour.Properties.of().mapColor(MapColor.ICE).strength(1.6f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> DRY_ICE_ACETONE_BATH = BLOCKS.register(
            "dry_ice_acetone_bath",
            () -> new DryIceAcetoneBathBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_LIGHT_BLUE).strength(1.8f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> ALCOHOL_LAMP = BLOCKS.register(
            "alcohol_lamp",
            () -> new AlcoholLampBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.5f).sound(SoundType.GLASS).noOcclusion()
                    .lightLevel(s -> s.getValue(AlcoholLampBlock.LIT) ? 12 : 0))
    );
    public static final RegistryObject<Block> MUFFLE_FURNACE = BLOCKS.register(
            "muffle_furnace",
            () -> new MuffleFurnaceBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.0f).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(s -> s.getValue(MuffleFurnaceBlock.RUNNING) ? 11 : 0))
    );
    public static final RegistryObject<Block> VORTEX_MIXER = BLOCKS.register(
            "vortex_mixer",
            () -> new VortexMixerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.8f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> ULTRASONIC_BATH = BLOCKS.register(
            "ultrasonic_bath",
            () -> new UltrasonicBathBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.0f).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(s -> s.getValue(UltrasonicBathBlock.ACTIVE) ? 5 : 0))
    );

    public static final RegistryObject<Block> CHROMATOGRAPHY_COLUMN = BLOCKS.register(
            "chromatography_column",
            () -> new ChromatographyColumnBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.6f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> SOXHLET_EXTRACTOR = BLOCKS.register(
            "soxhlet_extractor",
            () -> new SoxhletExtractorBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.6f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> SUBLIMATION_APPARATUS = BLOCKS.register(
            "sublimation_apparatus",
            () -> new SublimationApparatusBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.6f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> DESICCATOR = BLOCKS.register(
            "desiccator",
            () -> new DesiccatorBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.8f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> VACUUM_OVEN = BLOCKS.register(
            "vacuum_oven",
            () -> new VacuumOvenBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.6f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> OIL_VACUUM_PUMP = BLOCKS.register(
            "oil_vacuum_pump",
            () -> new OilVacuumPumpBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.5f).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(s -> s.getValue(OilVacuumPumpBlock.RUNNING) ? 4 : 0))
    );
    public static final RegistryObject<Block> SCHLENK_LINE = BLOCKS.register(
            "schlenk_line",
            () -> new SchlenkLineBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.7f).sound(SoundType.GLASS).noOcclusion())
    );

    public static final RegistryObject<Block> ANALYTICAL_BALANCE = BLOCKS.register(
            "analytical_balance",
            () -> new AnalyticalBalanceBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.8f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> MELTING_POINT_APPARATUS = BLOCKS.register(
            "melting_point_apparatus",
            () -> new MeltingPointApparatusBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.8f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> TLC_CHAMBER = BLOCKS.register(
            "tlc_chamber",
            () -> new TlcChamberBlock(BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.5f).sound(SoundType.GLASS).noOcclusion())
    );
    public static final RegistryObject<Block> UV_LAMP = BLOCKS.register(
            "uv_lamp",
            () -> new UvLampBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.6f).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(s -> s.getValue(UvLampBlock.MODE) > 0 ? 11 : 0))
    );
    public static final RegistryObject<Block> PH_METER = BLOCKS.register(
            "ph_meter",
            () -> new PhMeterBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.6f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> IR_SPECTROMETER = BLOCKS.register(
            "ir_spectrometer",
            () -> new IrSpectrometerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.5f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> GC_MS_ANALYZER = BLOCKS.register(
            "gc_ms_analyzer",
            () -> new GcMsAnalyzerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2.8f).sound(SoundType.METAL).noOcclusion())
    );

    /** 600 MHz / 14.1 T 大型超导核磁共振波谱仪主控方块（长5×宽2×高4 L形多方块） */
    public static final RegistryObject<Block> NMR_SPECTROMETER = BLOCKS.register(
            "nmr_spectrometer",
            () -> new NmrSpectrometerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.SNOW).strength(3.2f).sound(SoundType.METAL).noOcclusion())
    );

    /** 600 MHz 超导核磁共振波谱仪从属结构方块 */
    public static final RegistryObject<Block> NMR_SPECTROMETER_PART = BLOCKS.register(
            "nmr_spectrometer_part",
            () -> new NmrSpectrometerPartBlock(BlockBehaviour.Properties.of().mapColor(MapColor.SNOW).strength(3.2f).sound(SoundType.METAL).noOcclusion())
    );
    /** 计算机辅助逆合成分析工作站 (CASP) */
    public static final RegistryObject<Block> RETROSYNTHESIS_WORKSTATION = BLOCKS.register(
            "retrosynthesis_workstation",
            () -> new RetrosynthesisWorkstationBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.2f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> 4))
    );
    public static final RegistryObject<Block> AUTOCLAVE = BLOCKS.register(
            "autoclave",
            () -> new AutoclaveBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.2f).sound(SoundType.METAL).noOcclusion())
    );
    public static final RegistryObject<Block> PHOTOCHEM_LAMP = BLOCKS.register(
            "photochem_lamp",
            () -> new PhotochemLampBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(1.8f).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(s -> switch (s.getValue(PhotochemLampBlock.MODE)) {
                        case 1 -> 12;
                        case 2 -> 15;
                        case 3 -> 13;
                        default -> 0;
                    }))
    );
}
