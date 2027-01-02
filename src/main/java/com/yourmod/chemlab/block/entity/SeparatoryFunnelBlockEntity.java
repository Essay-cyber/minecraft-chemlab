package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.SeparatoryFunnelBlock;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.menu.SeparatoryFunnelMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * 梨形分液漏斗 BlockEntity（基于真实 logP 分配系数与密度自动分相萃取）：
 * - 倒入粗产物与萃取剂（如水 / 有机溶剂）后点击振荡分层
 * - 按 logP 自动分配有机相与水相，并按加权密度决定谁在上层、谁在下层
 * - 下口 PTFE 旋塞放出下层液，上口倒出上层液
 */
public class SeparatoryFunnelBlockEntity extends BlockEntity implements MenuProvider {
    private final Mixture upperPhase = new Mixture();
    private final Mixture lowerPhase = new Mixture();
    private boolean separated = false;
    private boolean hasStopper = false;
    private boolean upperIsOrganic = true;
    private double upperDensity = 0.90;
    private double lowerDensity = 1.00;
    private int upperColor = 0xFFFBE0;
    private int lowerColor = 0xA8D8FF;

    public SeparatoryFunnelBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public SeparatoryFunnelBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.SEPARATORY_FUNNEL.get(), pos, state);
    }

    public void pourIn(Mixture incoming) {
        if (incoming == null || incoming.isEmpty()) return;
        // 若此前已分层，新加入液体后合并待重新振荡分层
        if (!upperPhase.isEmpty()) {
            lowerPhase.mergeFrom(upperPhase);
            upperPhase.clear();
        }
        lowerPhase.mergeFrom(incoming);
        UnstableSpeciesHelper.decomposeNonIsolableForIsolation(lowerPhase);
        separated = false;
        recomputeVisuals();
        syncToClient();
    }

    /** 与水常温完全互溶的极性有机溶剂（无盐析条件下不与水形成两相，亦不会与非极性溶剂无水假分层！） */
    private static final java.util.Set<String> WATER_MISCIBLE_SOLVENTS = java.util.Set.of(
            "CO", "CCO", "CCCO", "CC(C)O", "OCCO", "OCC(O)CO",
            "CC(C)=O", "C1CCOC1", "CC#N", "CN(C)C=O", "CS(C)=O",
            "c1ccncc1", "O=CO", "CC(=O)O"
    );

    /** 盐析时可与浓盐水分层的弱极性溶剂 */
    private static final java.util.Set<String> SALTING_OUT_SOLVENTS = java.util.Set.of(
            "C1CCOC1", "CC(C)=O"
    );

    /** 常温下与水不互溶的经典有机萃取溶剂（避免乙酸乙酯/正丁醇等因 logP 略低于 0.85 被误判为互溶） */
    private static final java.util.Set<String> WATER_IMMISCIBLE_ORGANIC_SOLVENTS = java.util.Set.of(
            "CCOC(C)=O", "CCCCO", "CCCCOC(C)=O", "CCOCC", "ClCCl", "ClC(Cl)Cl",
            "c1ccccc1", "Cc1ccccc1", "Cc1ccc(C)cc1", "CCCCCC", "CCCCC",
            "C1CCCCC1", "COc1ccccc1", "CCN(CC)CC", "Brc1ccccc1", "Ic1ccccc1", "CCc1ccccc1"
    );

    /**
     * 充分振荡静置：基于真实水-有机互溶规则、两相体积比与 pKa/酸碱电离系数 (logD) 进行液-液萃取分相
     */
    public void shakeAndSeparate() {
        Mixture total = new Mixture();
        total.mergeFrom(lowerPhase);
        total.mergeFrom(upperPhase);
        upperPhase.clear();
        lowerPhase.clear();

        if (total.isEmpty()) {
            separated = false;
            recomputeVisuals();
            syncToClient();
            return;
        }

        // 1. 严格互溶校验：必须同时存在真实水相 (H2O >= 0.02 mol) 与非水溶有机相 (>= 0.02 mol)
        double waterMol = total.getMoles(Mixture.WATER_SMILES);
        double immiscibleOrgMol = 0.0;
        double miscibleOrgMol = 0.0;
        double saltMol = 0.0;
        double saltingOutOrgMol = 0.0;
        for (Map.Entry<String, Double> e : total.getMolesView().entrySet()) {
            String s = e.getKey();
            double m = e.getValue();
            if (m <= Mixture.EPSILON_MOLES || Mixture.WATER_SMILES.equals(s)) continue;
            if (s.contains(".") && (s.contains("+") || s.contains("-"))) {
                saltMol += m;
                continue;
            }
            if (WATER_MISCIBLE_SOLVENTS.contains(s)) {
                miscibleOrgMol += m;
                if (SALTING_OUT_SOLVENTS.contains(s)) saltingOutOrgMol += m;
                continue;
            }
            if (SALTING_OUT_SOLVENTS.contains(s)) {
                saltingOutOrgMol += m;
            }
            double logP = ChemDatabase.getInstance().getCompound(s).map(CompoundInfo::logP).orElse(0.0);
            double mpK = ChemDatabase.getInstance().getCompound(s).map(CompoundInfo::meltingPointK).orElse(250.0);
            if ((logP >= 0.85 || WATER_IMMISCIBLE_ORGANIC_SOLVENTS.contains(s)) && mpK <= total.getTemperatureK() + 10.0) {
                immiscibleOrgMol += m;
            }
        }
        boolean saltedOut = waterMol >= 0.02 && saltMol >= waterMol * 0.35 && saltingOutOrgMol >= 0.05;
        boolean hasTwoPhases = waterMol >= 0.02
                && (immiscibleOrgMol >= 0.02 || saltedOut)
                && miscibleOrgMol <= 2.5 * (waterMol + immiscibleOrgMol + (saltedOut ? saltingOutOrgMol : 0.0));

        if (!hasTwoPhases) {
            // 无水有机混溶（如无水甲醇+甲苯）或全互溶体系（如 THF+水）均保持单相，不假分层
            lowerPhase.mergeFrom(total);
            separated = false;
            recomputeVisuals();
            syncToClient();
            return;
        }

        // 2. 估算有机相/水相真实体积比 R = V_org / V_aq（按 n * MW / density 计算）
        double volOrg = 0.0;
        double volAq = 0.0;
        for (Map.Entry<String, Double> e : total.getMolesView().entrySet()) {
            String s = e.getKey();
            double m = e.getValue();
            if (m <= Mixture.EPSILON_MOLES) continue;
            var info = ChemDatabase.getInstance().getCompound(s);
            double mw = info.map(CompoundInfo::molarMass).orElse(60.0);
            double den = Math.max(0.5, info.map(CompoundInfo::density).orElse(1.0));
            double v = (m * mw) / den;
            if (Mixture.WATER_SMILES.equals(s) || (s.contains(".") && (s.contains("+") || s.contains("-")))) {
                volAq += v;
            } else if (!WATER_MISCIBLE_SOLVENTS.contains(s) || (saltedOut && SALTING_OUT_SOLVENTS.contains(s))) {
                double logP = info.map(CompoundInfo::logP).orElse(0.0);
                if (logP >= 0.85 || WATER_IMMISCIBLE_ORGANIC_SOLVENTS.contains(s) || (saltedOut && SALTING_OUT_SOLVENTS.contains(s))) volOrg += v;
            }
        }
        double phaseVolumeRatio = (volAq > 1e-4) ? Math.max(0.05, Math.min(20.0, volOrg / volAq)) : 1.0;

        // 3. 核算水相酸碱当量，按 pKa/logD + 真实相比分配各组分
        AcidCatalysisRules.AcidBaseBalance bal = AcidCatalysisRules.computeAcidBaseBalance(total);
        double aqStrongBase = bal.netAcidEquiv() < 0 ? Math.min(bal.strongBaseEquiv(), -bal.netAcidEquiv()) : 0.0;
        double aqWeakBase = bal.netAcidEquiv() < 0 ? Math.max(0.0, -bal.netAcidEquiv() - aqStrongBase) : 0.0;
        double aqAcid = bal.netAcidEquiv() > 0 ? bal.netAcidEquiv() : 0.0;

        Mixture organic = new Mixture();
        Mixture aqueous = new Mixture();
        double temp = total.getTemperatureK();

        for (Map.Entry<String, Double> e : total.getMolesView().entrySet()) {
            String smiles = e.getKey();
            double mol = e.getValue();
            var info = ChemDatabase.getInstance().getCompound(smiles);
            double logP = info.map(CompoundInfo::logP).orElse(0.0);
            Double pKa = info.map(CompoundInfo::pKa).orElse(null);
            double orgFrac = ChemPhysics.organicPhaseFraction(
                    smiles, logP, pKa, phaseVolumeRatio, aqStrongBase, aqWeakBase, aqAcid);
            double orgMol = mol * orgFrac;
            double aqMol = mol - orgMol;
            if (orgMol > Mixture.EPSILON_MOLES) organic.addSpecies(smiles, orgMol, temp);
            if (aqMol > Mixture.EPSILON_MOLES) aqueous.addSpecies(smiles, aqMol, temp);
        }

        if (organic.isEmpty() || aqueous.isEmpty()) {
            lowerPhase.mergeFrom(total);
            separated = false;
            recomputeVisuals();
            syncToClient();
            return;
        }

        double orgDensity = computeWeightedDensity(organic);
        double aqDensity = computeWeightedDensity(aqueous);

        if (orgDensity <= aqDensity) {
            // 有机相更轻（如乙酸乙酯 0.90、苯 0.88）-> 有机相浮在上层，水相在下层
            upperPhase.mergeFrom(organic);
            lowerPhase.mergeFrom(aqueous);
            upperIsOrganic = true;
            upperDensity = orgDensity;
            lowerDensity = aqDensity;
        } else {
            // 有机相更重（如溴苯 1.50、硝基苯 1.20、二氯甲烷 1.33）-> 水相在上层，有机相沉在下层
            upperPhase.mergeFrom(aqueous);
            lowerPhase.mergeFrom(organic);
            upperIsOrganic = false;
            upperDensity = aqDensity;
            lowerDensity = orgDensity;
        }

        separated = true;
        recomputeVisuals();
        syncToClient();
    }

    public Mixture drainLowerPhase() {
        Mixture out = lowerPhase.extractFraction(1.0);
        lowerPhase.clear();
        // 下层放完后，若还有上层液则自然滑落至漏斗底部，标记为单层
        if (!upperPhase.isEmpty()) {
            lowerPhase.mergeFrom(upperPhase);
            upperPhase.clear();
            separated = false;
        }
        recomputeVisuals();
        syncToClient();
        return out;
    }

    public Mixture pourUpperPhase() {
        if (upperPhase.isEmpty()) return new Mixture();
        Mixture out = upperPhase.extractFraction(1.0);
        upperPhase.clear();
        separated = false;
        recomputeVisuals();
        syncToClient();
        return out;
    }

    public void clearAll() {
        upperPhase.clear();
        lowerPhase.clear();
        separated = false;
        recomputeVisuals();
        syncToClient();
    }

    public boolean isHasStopper() {
        return hasStopper;
    }

    public void setHasStopper(boolean hasStopper) {
        this.hasStopper = hasStopper;
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(SeparatoryFunnelBlock.HAS_STOPPER)
                    && state.getValue(SeparatoryFunnelBlock.HAS_STOPPER) != hasStopper) {
                level.setBlock(worldPosition, state.setValue(SeparatoryFunnelBlock.HAS_STOPPER, hasStopper), Block.UPDATE_ALL);
            }
        }
        syncToClient();
    }

    public Mixture getUpperPhase() {
        return upperPhase;
    }

    public Mixture getLowerPhase() {
        return lowerPhase;
    }

    public boolean isSeparated() {
        return separated && !upperPhase.isEmpty() && !lowerPhase.isEmpty();
    }

    public boolean isUpperIsOrganic() {
        return upperIsOrganic;
    }

    public double getUpperDensity() {
        return upperDensity;
    }

    public double getLowerDensity() {
        return lowerDensity;
    }

    public int getUpperColor() {
        return upperColor;
    }

    public int getLowerColor() {
        return lowerColor;
    }

    public double getTotalMoles() {
        return upperPhase.getTotalMoles() + lowerPhase.getTotalMoles();
    }

    private double computeWeightedDensity(Mixture mix) {
        double totalMass = 0.0;
        double totalVol = 0.0;
        for (Map.Entry<String, Double> e : mix.getMolesView().entrySet()) {
            double mol = e.getValue();
            if (mol <= Mixture.EPSILON_MOLES) continue;
            var info = ChemDatabase.getInstance().getCompound(e.getKey());
            double mw = info.map(CompoundInfo::molarMass).orElse(60.0);
            double rawD = info.map(CompoundInfo::density).orElse(1.0);
            // 溶解于液相的气体(如 HCl/NH3 气态密度<0.1)按等效液相密度下限计，防止体积爆炸或拉崩水相密度
            double effD = (Double.isFinite(rawD) && rawD >= 0.45) ? rawD : 0.85;
            double mass = mol * Math.max(1.0, mw);
            totalMass += mass;
            totalVol += mass / effD;
        }
        return totalVol > 1e-9 ? (totalMass / totalVol) : 1.0;
    }

    private void recomputeVisuals() {
        upperColor = upperPhase.computeBlendedColor(s ->
                ChemDatabase.getInstance().getCompound(s).map(CompoundInfo::colorRgb).orElse(0xFFFBE0));
        lowerColor = lowerPhase.computeBlendedColor(s ->
                ChemDatabase.getInstance().getCompound(s).map(CompoundInfo::colorRgb).orElse(0xA8D8FF));
        if (!separated && !lowerPhase.isEmpty()) {
            lowerDensity = computeWeightedDensity(lowerPhase);
        }
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.separatory_funnel");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new SeparatoryFunnelMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Upper", upperPhase.saveToTag());
        tag.put("Lower", lowerPhase.saveToTag());
        tag.putBoolean("Separated", separated);
        tag.putBoolean("HasStopper", hasStopper);
        tag.putBoolean("UpperOrg", upperIsOrganic);
        tag.putDouble("UpperDen", upperDensity);
        tag.putDouble("LowerDen", lowerDensity);
        tag.putInt("UpperColor", upperColor);
        tag.putInt("LowerColor", lowerColor);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Upper")) upperPhase.loadFromTag(tag.getCompound("Upper"));
        else upperPhase.clear();
        if (tag.contains("Lower")) lowerPhase.loadFromTag(tag.getCompound("Lower"));
        else lowerPhase.clear();
        separated = tag.getBoolean("Separated");
        hasStopper = tag.getBoolean("HasStopper");
        upperIsOrganic = !tag.contains("UpperOrg") || tag.getBoolean("UpperOrg");
        upperDensity = tag.contains("UpperDen") ? tag.getDouble("UpperDen") : 0.90;
        lowerDensity = tag.contains("LowerDen") ? tag.getDouble("LowerDen") : 1.00;
        upperColor = tag.contains("UpperColor") ? tag.getInt("UpperColor") : 0xFFFBE0;
        lowerColor = tag.contains("LowerColor") ? tag.getInt("LowerColor") : 0xA8D8FF;
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
