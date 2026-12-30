package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.DryIceAcetoneBathBlock;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 丙酮-干冰浴锅 (-78°C) BlockEntity：
 * - 实现 ILabHeatSource，为上方圆底烧瓶/三颈烧瓶/烧杯/锥形瓶提供稳定超低温控温与同步磁力搅拌
 * - 支持真实丙酮/干冰液位余量与三档干冰低温浴配方：
 *   1. 丙酮-干冰浴 (-78°C / 195.15 K) —— 有机锂 (n-BuLi / t-BuLi)、LDA、锂-卤交换标准浴
 *   2. 乙腈-干冰浴 (-41°C / 232.15 K) —— 温和低温烯醇化与中低温亲核加成
 *   3. 乙醇-干冰控温 (-20°C / 253.15 K) —— 低温反应后缓慢回温与可控淬灭
 * - 内置低温磁力搅拌器驱动（默认 600 RPM，可调 400 / 600 / 800 RPM 或关闭），
 *   还原现代有机实验室低温浴直接置入磁力搅拌平台上的真实操作。
 */
public class DryIceAcetoneBathBlockEntity extends BlockEntity implements ILabHeatSource {
    public enum BathRecipe {
        ACETONE_DRY_ICE("丙酮-干冰浴 (-78°C)", "丙酮", -78.0, 0xC8ECFA),
        MECN_DRY_ICE("乙腈-干冰浴 (-41°C)", "乙腈", -41.0, 0xA8DCF4),
        ETHANOL_DRY_ICE("乙醇-干冰浴 (-20°C)", "乙醇", -20.0, 0x90CBEB);

        private final String label;
        private final String solventNameZh;
        private final double targetTempC;
        private final int liquidRgb;

        BathRecipe(String label, String solventNameZh, double targetTempC, int liquidRgb) {
            this.label = label;
            this.solventNameZh = solventNameZh;
            this.targetTempC = targetTempC;
            this.liquidRgb = liquidRgb;
        }

        public String getLabel() { return label; }
        public String getSolventNameZh() { return solventNameZh; }
        public double getTargetTempC() { return targetTempC; }
        public double getTargetTempK() { return targetTempC + 273.15; }
        public int getLiquidRgb() { return liquidRgb; }

        public static BathRecipe byIndex(int idx) {
            BathRecipe[] vals = values();
            return vals[Math.floorMod(idx, vals.length)];
        }
    }

    private static final int[] RPM_PRESETS = {400, 600, 800};

    private boolean powerOn = true;
    private BathRecipe recipe = BathRecipe.ACETONE_DRY_ICE;
    /** 干冰余量 (0~100%，满载可稳定运行约 45 分钟现实时间，支持投入干冰或在 UI 补充) */
    private int dryIcePercent = 100;
    /** 丙酮/传热有机溶剂液位 (0~100%) */
    private int solventPercent = 100;
    /** 内置低温磁力搅拌开关与转速 */
    private boolean stirringOn = true;
    private int stirRpmIndex = 1; // 默认 600 RPM
    private int sublimateCounter = 0;

    public DryIceAcetoneBathBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.DRY_ICE_ACETONE_BATH.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, DryIceAcetoneBathBlockEntity be) {
        if (level.isClientSide) return;
        if (!be.isCryoEffective()) return;
        // 每 27 秒自然升华消耗 1% 干冰（满载约 45 分钟，避免打断实验又保持真实补冰感）
        if (++be.sublimateCounter >= 540) {
            be.sublimateCounter = 0;
            if (be.dryIcePercent > 0) {
                be.dryIcePercent = Math.max(0, be.dryIcePercent - 1);
                be.applyAndPush();
            }
        }
    }

    public boolean isPowerOn() { return powerOn; }
    public BathRecipe getRecipe() { return recipe; }
    public int getDryIcePercent() { return dryIcePercent; }
    public int getSolventPercent() { return solventPercent; }
    public boolean isStirringSetting() { return stirringOn; }
    public int getStirRpmSetting() { return RPM_PRESETS[Math.floorMod(stirRpmIndex, RPM_PRESETS.length)]; }

    /** 是否具备有效深冷能力（开启且存在干冰） */
    public boolean isCryoEffective() {
        return powerOn && dryIcePercent > 0;
    }

    public String getEffectiveLabel() {
        if (!powerOn) return "丙酮-干冰浴锅（待机）";
        if (dryIcePercent <= 0) return "干冰已升华耗尽（请补充干冰）";
        if (solventPercent <= 0) return "干冰干冷 (-45°C · 建议加注丙酮)";
        return recipe.getLabel();
    }

    public void setRecipe(BathRecipe target) {
        if (target == null) return;
        this.recipe = target;
        this.powerOn = true;
        if (this.solventPercent < 40) this.solventPercent = 100;
        if (this.dryIcePercent < 20) this.dryIcePercent = 100;
        applyAndPush();
    }

    public void togglePower() {
        this.powerOn = !this.powerOn;
        applyAndPush();
    }

    public void toggleStirring() {
        this.stirringOn = !this.stirringOn;
        applyAndPush();
    }

    public void cycleRpm() {
        this.stirRpmIndex = (this.stirRpmIndex + 1) % RPM_PRESETS.length;
        this.stirringOn = true;
        applyAndPush();
    }

    public void addDryIceCharge(int amount) {
        this.dryIcePercent = Math.min(100, this.dryIcePercent + Math.max(10, amount));
        this.powerOn = true;
        applyAndPush();
    }

    public void addSolventCharge(BathRecipe newRecipe, int amount) {
        if (newRecipe != null) {
            this.recipe = newRecipe;
        }
        this.solventPercent = Math.min(100, this.solventPercent + Math.max(10, amount));
        this.powerOn = true;
        applyAndPush();
    }

    public void refillAll() {
        this.dryIcePercent = 100;
        this.solventPercent = 100;
        this.powerOn = true;
        applyAndPush();
    }

    public void emptyBath() {
        this.dryIcePercent = 0;
        this.solventPercent = 0;
        this.powerOn = false;
        applyAndPush();
    }

    @Override
    public boolean isHeatingActive() {
        return isCryoEffective();
    }

    @Override
    public double getEffectiveTargetTempK() {
        if (!isCryoEffective()) return Mixture.ROOM_TEMP_K;
        // 仅有干冰颗粒无丙酮液浴时传热差，只能维持约 -45°C；加入丙酮形成良好导热浆液即可稳定锁定 -78°C！
        if (solventPercent <= 0) {
            return Math.max(228.15, recipe.getTargetTempK());
        }
        return recipe.getTargetTempK();
    }

    @Override
    public boolean isMagneticStirringActive() {
        return stirringOn;
    }

    @Override
    public int getMagneticStirRpm() {
        return stirringOn ? getStirRpmSetting() : 0;
    }

    @Override
    public double getMaxTempC() {
        return recipe.getTargetTempC();
    }

    @Override
    public String getHeaterLabel() {
        return getEffectiveLabel();
    }

    public void pushToAbove() {
        if (level == null || level.isClientSide) return;
        if (level.getBlockEntity(worldPosition.above()) instanceof ReactionFlaskBlockEntity flask) {
            flask.setHeaterTargetTempK(getEffectiveTargetTempK());
            flask.setMagneticDrive(isMagneticStirringActive(), getMagneticStirRpm());
        }
    }

    private void applyAndPush() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            BlockState updated = state;
            if (updated.hasProperty(DryIceAcetoneBathBlock.ACTIVE)) {
                updated = updated.setValue(DryIceAcetoneBathBlock.ACTIVE, isCryoEffective());
            }
            if (updated.hasProperty(DryIceAcetoneBathBlock.ON_BENCH)) {
                updated = updated.setValue(DryIceAcetoneBathBlock.ON_BENCH,
                        FlaskMount.isLowSupport(level.getBlockState(worldPosition.below())));
            }
            if (updated != state) {
                level.setBlock(worldPosition, updated, Block.UPDATE_ALL);
                state = updated;
            }
            pushToAbove();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("PowerOn", powerOn);
        tag.putInt("Recipe", recipe.ordinal());
        tag.putInt("DryIcePct", dryIcePercent);
        tag.putInt("SolventPct", solventPercent);
        tag.putBoolean("StirOn", stirringOn);
        tag.putInt("StirIdx", stirRpmIndex);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        powerOn = !tag.contains("PowerOn") || tag.getBoolean("PowerOn");
        recipe = BathRecipe.byIndex(tag.getInt("Recipe"));
        dryIcePercent = tag.contains("DryIcePct") ? Math.max(0, Math.min(100, tag.getInt("DryIcePct"))) : 100;
        solventPercent = tag.contains("SolventPct") ? Math.max(0, Math.min(100, tag.getInt("SolventPct"))) : 100;
        stirringOn = !tag.contains("StirOn") || tag.getBoolean("StirOn");
        stirRpmIndex = Math.floorMod(tag.getInt("StirIdx"), RPM_PRESETS.length);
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
