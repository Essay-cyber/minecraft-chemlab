package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.menu.VacuumFiltrationMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * 布氏漏斗减压抽滤装置 BlockEntity（事件驱动 20-tick 步进）：
 * - 按各组分熔点 (mp_k) 与当前温度自动判定固/液相：
 *   * mp_k > tempK 的固态晶体/盐类被滤纸截留形成【固态滤饼 filterCake】
 *   * mp_k <= tempK 的液态溶剂/液态副产物透过滤纸进入下方抽滤瓶【滤液 filtrate】
 * - 胶皮管接通运行中的真空泵后，抽滤速度提升 10~20 倍，并自动抽干滤饼内夹带的微量残余溶剂
 */
public class VacuumFiltrationBlockEntity extends BlockEntity implements MenuProvider, ITubingTarget {
    private static final int STEP_INTERVAL = 20;

    private final Mixture slurry = new Mixture();
    private final Mixture filterCake = new Mixture();
    private final Mixture filtrate = new Mixture();

    @Nullable
    private BlockPos vacuumPumpPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
    private int tickCounter = 0;

    private int slurryColor = 0xD8E8F5;
    private int cakeColor = 0xF5F7FA;
    private int filtrateColor = 0xDDEEFF;

    public VacuumFiltrationBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public VacuumFiltrationBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.VACUUM_FILTRATION.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, VacuumFiltrationBlockEntity be) {
        if (level.isClientSide) return;
        boolean hasWetCake = be.isUnderVacuum() && be.hasWetSolventInCake();
        if (be.slurry.isEmpty() && !hasWetCake) {
            return;
        }
        if (++be.tickCounter < STEP_INTERVAL) return;
        be.tickCounter = 0;

        be.validateTubingLinks();
        boolean changed = false;

        // 冷却待滤浆液趋近室温，有利于高温热溶液结晶析出
        double temp = be.slurry.getTemperatureK();
        if (temp > Mixture.ROOM_TEMP_K + 1.0) {
            be.slurry.setTemperatureK(temp - (temp - Mixture.ROOM_TEMP_K) * 0.25);
            changed = true;
        }

        double vacFraction = 1.0 - (be.vacuumPressurePa / Mixture.ATM_PRESSURE_PA); // 0.0 ~ 0.975
        boolean underVac = be.isUnderVacuum();
        double liquidRate = underVac ? (0.28 + vacFraction * 0.42) : 0.03; // mol/s
        double solidSettleRate = underVac ? 0.55 : 0.12;

        // 1. 固液抽滤分离 slurry -> filterCake (未溶固态滤饼) + filtrate (澄清溶液，含溶剂与全部已溶解溶质)
        // 关键物理修正：先对当前完整 slurry 快照一次固液分区，再按相同比例将整个液相（溶剂 + 已溶解溶质）同步抽入抽滤瓶，
        // 彻底避免“先抽走溶剂导致尚未流完的已溶解溶质（如乙醚中的格氏试剂）瞬间浓缩析出到滤饼”！
        if (!be.slurry.isEmpty()) {
            double filterTemp = be.slurry.getTemperatureK();
            java.util.Map<String, Double> solidMap = new java.util.LinkedHashMap<>();
            java.util.Map<String, Double> liquidPhaseMap = new java.util.LinkedHashMap<>();
            double totalSolidMoles = 0.0;
            double totalLiquidPhaseMoles = 0.0;

            for (String smiles : List.copyOf(be.slurry.getPresentSpecies())) {
                double mol = be.slurry.getMoles(smiles);
                if (mol <= Mixture.EPSILON_MOLES) continue;
                double undissolvedSolid = SolubilityHelper.getUndissolvedSolidMolesForFiltration(be.slurry, smiles, filterTemp);
                double dissolvedPart = Math.max(0.0, mol - undissolvedSolid);
                if (undissolvedSolid > Mixture.EPSILON_MOLES) {
                    solidMap.put(smiles, undissolvedSolid);
                    totalSolidMoles += undissolvedSolid;
                }
                if (dissolvedPart > Mixture.EPSILON_MOLES) {
                    liquidPhaseMap.put(smiles, dissolvedPart);
                    totalLiquidPhaseMoles += dissolvedPart;
                }
            }

            // 1a. 真正不溶的固体/过饱和沉淀截留到滤纸滤饼
            if (totalSolidMoles > Mixture.EPSILON_MOLES) {
                double solidFrac = Math.min(1.0, solidSettleRate / totalSolidMoles);
                for (Map.Entry<String, Double> e : solidMap.entrySet()) {
                    double move = (solidFrac >= 0.999) ? e.getValue() : (e.getValue() * solidFrac);
                    if (move > Mixture.EPSILON_MOLES) {
                        be.slurry.consumeSpecies(e.getKey(), move);
                        be.filterCake.addSpecies(e.getKey(), move, Mixture.ROOM_TEMP_K);
                        changed = true;
                    }
                }
            }

            // 1b. 整个溶液相（溶剂 + 已溶解溶质）按恒定浓度比例同步穿过滤纸进入下方抽滤瓶
            if (totalLiquidPhaseMoles > Mixture.EPSILON_MOLES) {
                double liqFrac = Math.min(1.0, liquidRate / totalLiquidPhaseMoles);
                for (Map.Entry<String, Double> e : liquidPhaseMap.entrySet()) {
                    String smiles = e.getKey();
                    double move = (liqFrac >= 0.999) ? e.getValue() : (e.getValue() * liqFrac);
                    if (move <= Mixture.EPSILON_MOLES) continue;
                    be.slurry.consumeSpecies(smiles, move);
                    // 仅纯液态溶剂会在滤饼中短暂夹带微量残余母液（减压下会被迅速抽干）；已溶解溶质干净随滤液流入抽滤瓶
                    boolean pureLiquid = !isSolidSpecies(smiles, filterTemp);
                    double retained = (pureLiquid && !be.filterCake.isEmpty())
                            ? (underVac ? (move * 0.02) : (move * 0.12))
                            : 0.0;
                    double passed = move - retained;
                    if (passed > Mixture.EPSILON_MOLES) {
                        be.filtrate.addSpecies(smiles, passed, Mixture.ROOM_TEMP_K);
                    }
                    if (retained > Mixture.EPSILON_MOLES) {
                        be.filterCake.addSpecies(smiles, retained, Mixture.ROOM_TEMP_K);
                    }
                    changed = true;
                }
            }

            if (changed && level instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.DRIPPING_WATER,
                        pos.getX() + 0.5, pos.getY() + 0.46, pos.getZ() + 0.5,
                        underVac ? 3 : 1, 0.05, 0.03, 0.05, 0.0);
                if (underVac) {
                    sl.sendParticles(ParticleTypes.BUBBLE_POP,
                            pos.getX() + 0.5, pos.getY() + 0.22, pos.getZ() + 0.5,
                            1, 0.08, 0.04, 0.08, 0.01);
                }
            }
        }

        // 2. 减压抽干滤饼中残余的液态母液（重氮盐/叠氮化物滤饼严禁在室温下彻底抽干！）
        if (underVac && !be.filterCake.isEmpty()) {
            double dryBudget = 0.12 + vacFraction * 0.18;
            for (String smiles : List.copyOf(be.filterCake.getPresentSpecies())) {
                if (dryBudget <= Mixture.EPSILON_MOLES) break;
                if (!isSolidSpecies(smiles, Mixture.ROOM_TEMP_K)) {
                    double wet = be.filterCake.getMoles(smiles);
                    double move = Math.min(wet, dryBudget);
                    if (move > Mixture.EPSILON_MOLES) {
                        be.filterCake.consumeSpecies(smiles, move);
                        be.filtrate.addSpecies(smiles, move, Mixture.ROOM_TEMP_K);
                        dryBudget -= move;
                        changed = true;
                    }
                }
            }
            if (level instanceof ServerLevel sl) {
                EnergeticHazardHelper.HazardReport cakeHazard = EnergeticHazardHelper.analyze(be.filterCake, false);
                if (cakeHazard.isHazardous() && cakeHazard.isDryOrConcentrated() && cakeHazard.shockSensitive()
                        && cakeHazard.kind() == EnergeticHazardHelper.HazardKind.DIAZONIUM
                        && sl.random.nextFloat() < 0.25f) {
                    be.clearAll();
                    EnergeticHazardHelper.triggerExplosion(sl, pos, cakeHazard, "减压抽滤将重氮盐彻底抽干受气流震动引爆", true);
                    return;
                }
            }
        }

        if (changed) {
            be.recomputeColors();
            be.syncToClient();
        }
    }

    public static boolean isSolidSpecies(String smiles, double tempK) {
        return SolubilityHelper.isIntrinsicallySolid(smiles, tempK);
    }

    public boolean hasWetSolventInCake() {
        for (String smiles : filterCake.getPresentSpecies()) {
            if (!isSolidSpecies(smiles, Mixture.ROOM_TEMP_K)) return true;
        }
        return false;
    }

    public double getCakePurityPercent() {
        double total = filterCake.getTotalMoles();
        if (total <= Mixture.EPSILON_MOLES) return 0.0;
        double solidMol = 0.0;
        for (Map.Entry<String, Double> e : filterCake.getMolesView().entrySet()) {
            if (isSolidSpecies(e.getKey(), Mixture.ROOM_TEMP_K)) {
                solidMol += e.getValue();
            }
        }
        return Math.min(100.0, (solidMol / total) * 100.0);
    }

    public void pourSlurry(Mixture incoming) {
        slurry.mergeFrom(incoming);
        UnstableSpeciesHelper.decomposeNonIsolableForIsolation(slurry);
        // 保留非均相固相催化剂（Pd/C、Raney Ni、Lindlar 等）到滤饼中，避免抽滤后固相催化剂凭空消失
        if (!incoming.getCatalystsView().isEmpty()) {
            for (String cat : incoming.getCatalystsView()) {
                filterCake.addCatalyst(cat);
            }
            slurry.clearCatalysts();
        }
        recomputeColors();
        syncToClient();
    }

    public Mixture takeFilterCake() {
        Mixture out = filterCake.copy();
        filterCake.clear();
        recomputeColors();
        syncToClient();
        return out;
    }

    public Mixture takeFiltrate() {
        Mixture out = filtrate.copy();
        filtrate.clear();
        recomputeColors();
        syncToClient();
        return out;
    }

    public void clearAll() {
        slurry.clear();
        filterCake.clear();
        filtrate.clear();
        recomputeColors();
        syncToClient();
    }

    public Mixture getSlurry() { return slurry; }
    public Mixture getFilterCake() { return filterCake; }
    public Mixture getFiltrate() { return filtrate; }
    public boolean hasFilterCake() { return !filterCake.isEmpty(); }
    public boolean hasFiltrate() { return !filtrate.isEmpty(); }
    public int getSlurryColor() { return slurryColor; }
    public int getCakeColor() { return cakeColor; }
    public int getFiltrateColor() { return filtrateColor; }
    public double getVacuumPressurePa() { return vacuumPressurePa; }
    public boolean isUnderVacuum() { return vacuumPressurePa < Mixture.ATM_PRESSURE_PA - 1000.0; }
    public boolean hasVacuumTubing() { return vacuumPumpPos != null; }

    @Override
    public boolean acceptsVacuumTubing() { return true; }

    @Override
    public boolean acceptsCoolingWaterTubing() { return false; }

    @Nullable
    @Override
    public BlockPos getVacuumPumpPos() { return vacuumPumpPos; }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        this.vacuumPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.vacuumPumpPos == null) {
            this.vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
        }
        syncToClient();
    }

    @Nullable
    @Override
    public BlockPos getCoolingWaterPos() { return null; }

    @Override
    public void setCoolingWaterPos(@Nullable BlockPos waterPos) {}

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        double clamped = Math.max(50.0, Math.min(pressurePa, Mixture.ATM_PRESSURE_PA));
        if (Math.abs(this.vacuumPressurePa - clamped) > 5.0) {
            this.vacuumPressurePa = clamped;
            syncToClient();
        }
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide) return;
        if (vacuumPumpPos != null) {
            if (!ITubingTarget.isWithinRange(worldPosition, vacuumPumpPos)) {
                vacuumPumpPos = null;
                vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
                syncToClient();
            } else if (level.isLoaded(vacuumPumpPos)) {
                if (!ITubingTarget.isVacuumSource(level, vacuumPumpPos)) {
                    vacuumPumpPos = null;
                    vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
                    syncToClient();
                } else {
                    onVacuumPumpUpdated(ITubingTarget.getVacuumSourcePressurePa(level, vacuumPumpPos));
                }
            }
        }
    }

    @Override
    public int disconnectAllTubing() {
        if (vacuumPumpPos != null) {
            ITubingTarget.unlinkFromVacuumSource(level, vacuumPumpPos, worldPosition);
            vacuumPumpPos = null;
            vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
            syncToClient();
            return 1;
        }
        return 0;
    }

    private void recomputeColors() {
        slurryColor = slurry.computeBlendedColor(this::lookupColor);
        cakeColor = filterCake.computeBlendedColor(this::lookupColor);
        filtrateColor = filtrate.computeBlendedColor(this::lookupColor);
    }

    private int lookupColor(String smiles) {
        return ChemDatabase.getInstance().getCompound(smiles)
                .map(CompoundInfo::colorRgb)
                .orElse(0xDDEEFF);
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
        if (vacuumPumpPos != null) {
            box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        }
        return box;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.vacuum_filtration");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        return new VacuumFiltrationMenu(id, inv, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Slurry", slurry.saveToTag());
        tag.put("FilterCake", filterCake.saveToTag());
        tag.put("Filtrate", filtrate.saveToTag());
        tag.putDouble("VacuumPa", vacuumPressurePa);
        if (vacuumPumpPos != null) tag.putLong("VacuumPumpPos", vacuumPumpPos.asLong());
        tag.putInt("SlurryColor", slurryColor);
        tag.putInt("CakeColor", cakeColor);
        tag.putInt("FiltrateColor", filtrateColor);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Slurry")) slurry.loadFromTag(tag.getCompound("Slurry")); else slurry.clear();
        if (tag.contains("FilterCake")) filterCake.loadFromTag(tag.getCompound("FilterCake")); else filterCake.clear();
        if (tag.contains("Filtrate")) filtrate.loadFromTag(tag.getCompound("Filtrate")); else filtrate.clear();
        vacuumPressurePa = tag.contains("VacuumPa") ? tag.getDouble("VacuumPa") : Mixture.ATM_PRESSURE_PA;
        vacuumPumpPos = tag.contains("VacuumPumpPos") ? BlockPos.of(tag.getLong("VacuumPumpPos")) : null;
        slurryColor = tag.contains("SlurryColor") ? tag.getInt("SlurryColor") : 0xD8E8F5;
        cakeColor = tag.contains("CakeColor") ? tag.getInt("CakeColor") : 0xF5F7FA;
        filtrateColor = tag.contains("FiltrateColor") ? tag.getInt("FiltrateColor") : 0xDDEEFF;
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
