package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.HeatingMantleBlock;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.menu.HeatingMantleMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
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

/**
 * 磁力控温电热套 BlockEntity（零 Tick 开销，纯事件驱动）：
 * - 支持 25°C ~ 350°C 连续精准控温与电源开关
 * - 支持独立磁力搅拌开关与转速档位（300 / 600 / 900 / 1200 RPM）
 * - 状态变更时自动同步给正上方烧瓶与客户端 UI
 */
public class HeatingMantleBlockEntity extends BlockEntity implements MenuProvider, ILabHeatSource {
    public static final double MIN_TEMP_C = 25.0;
    public static final double MAX_TEMP_C = 350.0;
    private static final int[] RPM_PRESETS = {300, 600, 900, 1200};

    private boolean powerOn = false;
    private double targetTempC = 85.0;
    private boolean stirring = true;
    private int stirRpm = 600;

    public HeatingMantleBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public HeatingMantleBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.HEATING_MANTLE.get(), pos, state);
    }

    public boolean isPowerOn() {
        return powerOn;
    }

    public double getTargetTempC() {
        return targetTempC;
    }

    @Override
    public boolean isHeatingActive() {
        return powerOn && targetTempC > MIN_TEMP_C + 0.5;
    }

    @Override
    public double getEffectiveTargetTempK() {
        return powerOn ? (targetTempC + 273.15) : Mixture.ROOM_TEMP_K;
    }

    @Override
    public boolean isMagneticStirringActive() {
        return stirring;
    }

    @Override
    public int getMagneticStirRpm() {
        return stirRpm;
    }

    @Override
    public double getMaxTempC() {
        return MAX_TEMP_C;
    }

    @Override
    public String getHeaterLabel() {
        return "磁力电热套";
    }

    public boolean isStirring() {
        return stirring;
    }

    public int getStirRpm() {
        return stirRpm;
    }

    public void setPowerOn(boolean powerOn) {
        this.powerOn = powerOn;
        applyStateAndPushToFlask();
    }

    public void setTargetTempC(double tempC) {
        if (!Double.isFinite(tempC)) return;
        double clamped = Math.round(Math.max(MIN_TEMP_C, Math.min(MAX_TEMP_C, tempC)));
        this.targetTempC = clamped;
        if (clamped <= MIN_TEMP_C + 0.01) {
            this.powerOn = false;
        } else if (!this.powerOn) {
            // 玩家主动调高温度或点击预设时自动通电加热
            this.powerOn = true;
        }
        applyStateAndPushToFlask();
    }

    public void setStirring(boolean stirring) {
        this.stirring = stirring;
        applyStateAndPushToFlask();
    }

    public void cycleStirRpm() {
        int idx = 0;
        for (int i = 0; i < RPM_PRESETS.length; i++) {
            if (RPM_PRESETS[i] == stirRpm) {
                idx = i;
                break;
            }
        }
        this.stirRpm = RPM_PRESETS[(idx + 1) % RPM_PRESETS.length];
        if (!this.stirring) {
            this.stirring = true;
        }
        applyStateAndPushToFlask();
    }

    public int computeHeatLevel() {
        if (!powerOn || targetTempC <= MIN_TEMP_C + 0.5) return 0;
        if (targetTempC < 75.0) return 1;
        if (targetTempC < 125.0) return 2;
        if (targetTempC < 185.0) return 3;
        return 4;
    }

    public void pushToAboveFlask() {
        if (level == null || level.isClientSide) return;
        if (level.getBlockEntity(worldPosition.above()) instanceof ReactionFlaskBlockEntity flask) {
            flask.setHeaterTargetTempK(getEffectiveTargetTempK());
            flask.setMagneticDrive(stirring, stirRpm);
        }
    }

    private void applyStateAndPushToFlask() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            int desiredLv = computeHeatLevel();
            boolean desiredOnBench = FlaskMount.isLowSupport(level.getBlockState(worldPosition.below()));
            BlockState updated = state;
            if (updated.hasProperty(HeatingMantleBlock.HEAT_LEVEL)
                    && updated.getValue(HeatingMantleBlock.HEAT_LEVEL) != desiredLv) {
                updated = updated.setValue(HeatingMantleBlock.HEAT_LEVEL, desiredLv);
            }
            if (updated.hasProperty(HeatingMantleBlock.ON_BENCH)
                    && updated.getValue(HeatingMantleBlock.ON_BENCH) != desiredOnBench) {
                updated = updated.setValue(HeatingMantleBlock.ON_BENCH, desiredOnBench);
            }
            if (updated != state) {
                level.setBlock(worldPosition, updated, Block.UPDATE_ALL);
                state = updated;
            }
            pushToAboveFlask();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.heating_mantle");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new HeatingMantleMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("PowerOn", powerOn);
        tag.putDouble("TargetTempC", targetTempC);
        tag.putBoolean("Stirring", stirring);
        tag.putInt("StirRpm", stirRpm);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        powerOn = tag.getBoolean("PowerOn");
        targetTempC = tag.contains("TargetTempC") ? tag.getDouble("TargetTempC") : 85.0;
        stirring = !tag.contains("Stirring") || tag.getBoolean("Stirring");
        stirRpm = tag.contains("StirRpm") ? tag.getInt("StirRpm") : 600;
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
