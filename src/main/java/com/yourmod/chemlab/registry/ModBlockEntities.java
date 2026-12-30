package com.yourmod.chemlab.registry;

import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.block.entity.AlcoholLampBlockEntity;
import com.yourmod.chemlab.block.entity.AutoclaveBlockEntity;
import com.yourmod.chemlab.block.entity.ChromatographyColumnBlockEntity;
import com.yourmod.chemlab.block.entity.CrucibleBlockEntity;
import com.yourmod.chemlab.block.entity.DesiccatorBlockEntity;
import com.yourmod.chemlab.block.entity.DryIceAcetoneBathBlockEntity;
import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.block.entity.IceBathBlockEntity;
import com.yourmod.chemlab.block.entity.LabExhaustFanBlockEntity;
import com.yourmod.chemlab.block.entity.LabHazardSignBlockEntity;
import com.yourmod.chemlab.block.entity.LabHeaterBlockEntity;
import com.yourmod.chemlab.block.entity.LabInfoBoardBlockEntity;
import com.yourmod.chemlab.block.entity.LabSlidingDoorBlockEntity;
import com.yourmod.chemlab.block.entity.LabStorageBlockEntity;
import com.yourmod.chemlab.block.entity.LabVesselBlockEntity;
import com.yourmod.chemlab.block.entity.LargeFumeHoodBlockEntity;
import com.yourmod.chemlab.block.entity.NmrSpectrometerBlockEntity;
import com.yourmod.chemlab.block.entity.MortarPestleBlockEntity;
import com.yourmod.chemlab.block.entity.MuffleFurnaceBlockEntity;
import com.yourmod.chemlab.block.entity.OilVacuumPumpBlockEntity;
import com.yourmod.chemlab.block.entity.PhotochemLampBlockEntity;
import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ReceivingFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.RotaryEvaporatorBlockEntity;
import com.yourmod.chemlab.block.entity.SchlenkLineBlockEntity;
import com.yourmod.chemlab.block.entity.SeparatoryFunnelBlockEntity;
import com.yourmod.chemlab.block.entity.SoxhletExtractorBlockEntity;
import com.yourmod.chemlab.block.entity.SublimationApparatusBlockEntity;
import com.yourmod.chemlab.block.entity.TestTubeRackBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumFiltrationBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumOvenBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumPumpBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumTrapBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModBlockEntities {
    private ModBlockEntities() {}

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, ChemLabMod.MOD_ID);

    public static final RegistryObject<BlockEntityType<ReactionFlaskBlockEntity>> REACTION_FLASK =
            BLOCK_ENTITIES.register(
                    "reaction_flask",
                    () -> BlockEntityType.Builder.of(
                            (pos, state) -> new ReactionFlaskBlockEntity(ModBlockEntities.REACTION_FLASK.get(), pos, state),
                            ModBlocks.REACTION_FLASK.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<HeatingMantleBlockEntity>> HEATING_MANTLE =
            BLOCK_ENTITIES.register(
                    "heating_mantle",
                    () -> BlockEntityType.Builder.of(
                            HeatingMantleBlockEntity::new,
                            ModBlocks.HEATING_MANTLE.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<ThreeNeckFlaskBlockEntity>> THREE_NECK_FLASK =
            BLOCK_ENTITIES.register(
                    "three_neck_flask",
                    () -> BlockEntityType.Builder.of(
                            ThreeNeckFlaskBlockEntity::new,
                            ModBlocks.THREE_NECK_FLASK.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<SeparatoryFunnelBlockEntity>> SEPARATORY_FUNNEL =
            BLOCK_ENTITIES.register(
                    "separatory_funnel",
                    () -> BlockEntityType.Builder.of(
                            SeparatoryFunnelBlockEntity::new,
                            ModBlocks.SEPARATORY_FUNNEL.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<ReceivingFlaskBlockEntity>> RECEIVING_FLASK =
            BLOCK_ENTITIES.register(
                    "receiving_flask",
                    () -> BlockEntityType.Builder.of(
                            ReceivingFlaskBlockEntity::new,
                            ModBlocks.RECEIVING_FLASK.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<PigReceiverBlockEntity>> PIG_RECEIVER =
            BLOCK_ENTITIES.register(
                    "pig_receiver",
                    () -> BlockEntityType.Builder.of(
                            PigReceiverBlockEntity::new,
                            ModBlocks.PIG_RECEIVER.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<VacuumTrapBlockEntity>> VACUUM_TRAP =
            BLOCK_ENTITIES.register(
                    "vacuum_trap",
                    () -> BlockEntityType.Builder.of(
                            VacuumTrapBlockEntity::new,
                            ModBlocks.VACUUM_TRAP.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<VacuumPumpBlockEntity>> VACUUM_PUMP =
            BLOCK_ENTITIES.register(
                    "vacuum_pump",
                    () -> BlockEntityType.Builder.of(
                            VacuumPumpBlockEntity::new,
                            ModBlocks.VACUUM_PUMP.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<VacuumFiltrationBlockEntity>> VACUUM_FILTRATION =
            BLOCK_ENTITIES.register(
                    "vacuum_filtration",
                    () -> BlockEntityType.Builder.of(
                            VacuumFiltrationBlockEntity::new,
                            ModBlocks.VACUUM_FILTRATION.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<RotaryEvaporatorBlockEntity>> ROTARY_EVAPORATOR =
            BLOCK_ENTITIES.register(
                    "rotary_evaporator",
                    () -> BlockEntityType.Builder.of(
                            RotaryEvaporatorBlockEntity::new,
                            ModBlocks.ROTARY_EVAPORATOR.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabStorageBlockEntity>> LAB_BENCH =
            BLOCK_ENTITIES.register(
                    "lab_bench",
                    () -> BlockEntityType.Builder.of(
                            LabStorageBlockEntity::createBench,
                            ModBlocks.LAB_BENCH.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabStorageBlockEntity>> REAGENT_RACK =
            BLOCK_ENTITIES.register(
                    "reagent_rack",
                    () -> BlockEntityType.Builder.of(
                            LabStorageBlockEntity::createRack,
                            ModBlocks.REAGENT_RACK.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabStorageBlockEntity>> REAGENT_CABINET =
            BLOCK_ENTITIES.register(
                    "reagent_cabinet",
                    () -> BlockEntityType.Builder.of(
                            LabStorageBlockEntity::createCabinet,
                            ModBlocks.REAGENT_CABINET.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabSlidingDoorBlockEntity>> LAB_SLIDING_DOOR =
            BLOCK_ENTITIES.register(
                    "lab_sliding_door",
                    () -> BlockEntityType.Builder.of(
                            LabSlidingDoorBlockEntity::new,
                            ModBlocks.LAB_SLIDING_DOOR.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabHazardSignBlockEntity>> LAB_HAZARD_SIGN =
            BLOCK_ENTITIES.register(
                    "lab_hazard_sign",
                    () -> BlockEntityType.Builder.of(
                            LabHazardSignBlockEntity::new,
                            ModBlocks.LAB_HAZARD_SIGN.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabInfoBoardBlockEntity>> LAB_INFO_BOARD =
            BLOCK_ENTITIES.register(
                    "lab_info_board",
                    () -> BlockEntityType.Builder.of(
                            LabInfoBoardBlockEntity::new,
                            ModBlocks.LAB_INFO_BOARD.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LargeFumeHoodBlockEntity>> LARGE_FUME_HOOD =
            BLOCK_ENTITIES.register(
                    "large_fume_hood",
                    () -> BlockEntityType.Builder.of(
                            LargeFumeHoodBlockEntity::new,
                            ModBlocks.LARGE_FUME_HOOD.get(),
                            ModBlocks.EXTRA_LARGE_FUME_HOOD.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<NmrSpectrometerBlockEntity>> NMR_SPECTROMETER =
            BLOCK_ENTITIES.register(
                    "nmr_spectrometer",
                    () -> BlockEntityType.Builder.of(
                            NmrSpectrometerBlockEntity::new,
                            ModBlocks.NMR_SPECTROMETER.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabExhaustFanBlockEntity>> LAB_EXHAUST_FAN =
            BLOCK_ENTITIES.register(
                    "lab_exhaust_fan",
                    () -> BlockEntityType.Builder.of(
                            LabExhaustFanBlockEntity::new,
                            ModBlocks.LAB_EXHAUST_FAN.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<GasCylinderBlockEntity>> GAS_CYLINDER =
            BLOCK_ENTITIES.register(
                    "gas_cylinder",
                    () -> BlockEntityType.Builder.of(
                            GasCylinderBlockEntity::new,
                            ModBlocks.GAS_CYLINDER.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<GloveboxBlockEntity>> GLOVEBOX =
            BLOCK_ENTITIES.register(
                    "glovebox",
                    () -> BlockEntityType.Builder.of(
                            GloveboxBlockEntity::new,
                            ModBlocks.GLOVEBOX.get(),
                            ModBlocks.LARGE_GLOVEBOX.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<LabVesselBlockEntity>> LAB_VESSEL =
            BLOCK_ENTITIES.register(
                    "lab_vessel",
                    () -> BlockEntityType.Builder.of(
                            LabVesselBlockEntity::new,
                            ModBlocks.PEAR_SHAPED_FLASK.get(),
                            ModBlocks.ERLENMEYER_FLASK.get(),
                            ModBlocks.LAB_BEAKER.get(),
                            ModBlocks.VOLUMETRIC_FLASK.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<TestTubeRackBlockEntity>> TEST_TUBE_RACK =
            BLOCK_ENTITIES.register("test_tube_rack",
                    () -> BlockEntityType.Builder.of(TestTubeRackBlockEntity::new, ModBlocks.TEST_TUBE_RACK.get()).build(null));

    public static final RegistryObject<BlockEntityType<MortarPestleBlockEntity>> MORTAR_PESTLE =
            BLOCK_ENTITIES.register("mortar_pestle",
                    () -> BlockEntityType.Builder.of(MortarPestleBlockEntity::new, ModBlocks.MORTAR_PESTLE.get()).build(null));

    public static final RegistryObject<BlockEntityType<CrucibleBlockEntity>> CRUCIBLE =
            BLOCK_ENTITIES.register("crucible",
                    () -> BlockEntityType.Builder.of(CrucibleBlockEntity::new, ModBlocks.CRUCIBLE.get()).build(null));

    public static final RegistryObject<BlockEntityType<LabHeaterBlockEntity>> LAB_HEATER =
            BLOCK_ENTITIES.register(
                    "lab_heater",
                    () -> BlockEntityType.Builder.of(
                            LabHeaterBlockEntity::new,
                            ModBlocks.HOTPLATE_STIRRER.get(),
                            ModBlocks.WATER_BATH.get(),
                            ModBlocks.CHILLER_BATH.get(),
                            ModBlocks.OIL_SAND_BATH.get()
                    ).build(null)
            );

    public static final RegistryObject<BlockEntityType<AlcoholLampBlockEntity>> ALCOHOL_LAMP =
            BLOCK_ENTITIES.register("alcohol_lamp",
                    () -> BlockEntityType.Builder.of(AlcoholLampBlockEntity::new, ModBlocks.ALCOHOL_LAMP.get()).build(null));

    public static final RegistryObject<BlockEntityType<MuffleFurnaceBlockEntity>> MUFFLE_FURNACE =
            BLOCK_ENTITIES.register("muffle_furnace",
                    () -> BlockEntityType.Builder.of(MuffleFurnaceBlockEntity::new, ModBlocks.MUFFLE_FURNACE.get()).build(null));

    public static final RegistryObject<BlockEntityType<ChromatographyColumnBlockEntity>> CHROMATOGRAPHY_COLUMN =
            BLOCK_ENTITIES.register("chromatography_column",
                    () -> BlockEntityType.Builder.of(ChromatographyColumnBlockEntity::new, ModBlocks.CHROMATOGRAPHY_COLUMN.get()).build(null));

    public static final RegistryObject<BlockEntityType<SoxhletExtractorBlockEntity>> SOXHLET_EXTRACTOR =
            BLOCK_ENTITIES.register("soxhlet_extractor",
                    () -> BlockEntityType.Builder.of(SoxhletExtractorBlockEntity::new, ModBlocks.SOXHLET_EXTRACTOR.get()).build(null));

    public static final RegistryObject<BlockEntityType<SublimationApparatusBlockEntity>> SUBLIMATION_APPARATUS =
            BLOCK_ENTITIES.register("sublimation_apparatus",
                    () -> BlockEntityType.Builder.of(SublimationApparatusBlockEntity::new, ModBlocks.SUBLIMATION_APPARATUS.get()).build(null));

    public static final RegistryObject<BlockEntityType<DesiccatorBlockEntity>> DESICCATOR =
            BLOCK_ENTITIES.register("desiccator",
                    () -> BlockEntityType.Builder.of(DesiccatorBlockEntity::new, ModBlocks.DESICCATOR.get()).build(null));

    public static final RegistryObject<BlockEntityType<VacuumOvenBlockEntity>> VACUUM_OVEN =
            BLOCK_ENTITIES.register("vacuum_oven",
                    () -> BlockEntityType.Builder.of(VacuumOvenBlockEntity::new, ModBlocks.VACUUM_OVEN.get()).build(null));

    public static final RegistryObject<BlockEntityType<OilVacuumPumpBlockEntity>> OIL_VACUUM_PUMP =
            BLOCK_ENTITIES.register("oil_vacuum_pump",
                    () -> BlockEntityType.Builder.of(OilVacuumPumpBlockEntity::new, ModBlocks.OIL_VACUUM_PUMP.get()).build(null));

    public static final RegistryObject<BlockEntityType<SchlenkLineBlockEntity>> SCHLENK_LINE =
            BLOCK_ENTITIES.register("schlenk_line",
                    () -> BlockEntityType.Builder.of(SchlenkLineBlockEntity::new, ModBlocks.SCHLENK_LINE.get()).build(null));

    public static final RegistryObject<BlockEntityType<IceBathBlockEntity>> ICE_BATH =
            BLOCK_ENTITIES.register("ice_bath",
                    () -> BlockEntityType.Builder.of(IceBathBlockEntity::new, ModBlocks.ICE_BATH.get()).build(null));

    public static final RegistryObject<BlockEntityType<DryIceAcetoneBathBlockEntity>> DRY_ICE_ACETONE_BATH =
            BLOCK_ENTITIES.register("dry_ice_acetone_bath",
                    () -> BlockEntityType.Builder.of(DryIceAcetoneBathBlockEntity::new, ModBlocks.DRY_ICE_ACETONE_BATH.get()).build(null));

    public static final RegistryObject<BlockEntityType<AutoclaveBlockEntity>> AUTOCLAVE =
            BLOCK_ENTITIES.register("autoclave",
                    () -> BlockEntityType.Builder.of(AutoclaveBlockEntity::new, ModBlocks.AUTOCLAVE.get()).build(null));

    public static final RegistryObject<BlockEntityType<PhotochemLampBlockEntity>> PHOTOCHEM_LAMP =
            BLOCK_ENTITIES.register("photochem_lamp",
                    () -> BlockEntityType.Builder.of(PhotochemLampBlockEntity::new, ModBlocks.PHOTOCHEM_LAMP.get()).build(null));
}
