package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.IceBathBlock;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 实验室冰水浴 / 低温冷却浴 BlockEntity：
 * 实现 ILabHeatSource 接口，为上方烧瓶/三颈瓶/锥形瓶/烧杯提供稳定低温冷浴控温：
 * - 0 档：冰水浴 (0°C / 273.15 K) —— 重氮化、硝化、放热中和与低温结晶
 * - 1 档：冰盐浴 (-15°C / 258.15 K) —— 强放热反应压温、防副反应
 * - 2 档：干冰-丙酮浴 (-78°C / 195.15 K) —— 锂试剂、格氏反应、Swern 氧化标准低温浴
 * - 3 档：液氮深冷浴 (-196°C / 77.15 K) —— 极低温冷冻脱气与超敏感中间体稳定
 */
public class IceBathBlockEntity extends BlockEntity implements ILabHeatSource {
    public enum CryoMode {
        ICE_WATER("冰水浴 (0°C)", 0.0, 0x7EC8F2),
        ICE_SALT("冰盐浴 (-15°C)", -15.0, 0xB8E4FA),
        DRY_ICE_ACETONE("干冰-丙酮浴 (-78°C)", -78.0, 0xDCEEF8),
        LIQUID_NITROGEN("液氮深冷浴 (-196°C)", -196.0, 0x5CA8FF);

        private final String label;
        private final double tempC;
        private final int colorRgb;

        CryoMode(String label, double tempC, int colorRgb) {
            this.label = label;
            this.tempC = tempC;
            this.colorRgb = colorRgb;
        }

        public String getLabel() { return label; }
        public double getTempC() { return tempC; }
        public double getTempK() { return tempC + 273.15; }
        public int getColorRgb() { return colorRgb; }

        public static CryoMode byIndex(int idx) {
            CryoMode[] vals = values();
            return vals[Math.floorMod(idx, vals.length)];
        }
    }

    private boolean active = true;
    private CryoMode mode = CryoMode.ICE_WATER;

    public IceBathBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ICE_BATH.get(), pos, state);
    }

    public boolean isActive() { return active; }
    public CryoMode getMode() { return mode; }

    public void cycleMode() {
        mode = CryoMode.byIndex(mode.ordinal() + 1);
        active = true;
        applyAndPush();
    }

    public void setMode(CryoMode targetMode) {
        if (targetMode == null) return;
        mode = targetMode;
        active = true;
        applyAndPush();
    }

    public void toggleActive() {
        active = !active;
        applyAndPush();
    }

    @Override
    public boolean isHeatingActive() {
        return active;
    }

    @Override
    public double getEffectiveTargetTempK() {
        return active ? mode.getTempK() : Mixture.ROOM_TEMP_K;
    }

    @Override
    public double getMaxTempC() {
        return mode.getTempC();
    }

    @Override
    public String getHeaterLabel() {
        return active ? mode.getLabel() : "低温冷却浴（未加冷剂）";
    }

    public void pushToAbove() {
        if (level == null || level.isClientSide) return;
        if (level.getBlockEntity(worldPosition.above()) instanceof ReactionFlaskBlockEntity flask) {
            flask.setHeaterTargetTempK(getEffectiveTargetTempK());
            flask.setMagneticDrive(false, 0);
        }
    }

    private void applyAndPush() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            BlockState updated = state;
            if (updated.hasProperty(IceBathBlock.MODE)) {
                updated = updated.setValue(IceBathBlock.MODE, active ? (mode.ordinal() + 1) : 0);
            }
            if (updated.hasProperty(IceBathBlock.ON_BENCH)) {
                updated = updated.setValue(IceBathBlock.ON_BENCH, FlaskMount.isLowSupport(level.getBlockState(worldPosition.below())));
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
        tag.putBoolean("Active", active);
        tag.putInt("Mode", mode.ordinal());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        active = !tag.contains("Active") || tag.getBoolean("Active");
        mode = CryoMode.byIndex(tag.getInt("Mode"));
    }

    @Override public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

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
