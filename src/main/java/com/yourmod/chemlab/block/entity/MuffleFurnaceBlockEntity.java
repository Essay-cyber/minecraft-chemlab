package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.MuffleFurnaceBlock;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 高温箱式马弗炉 BlockEntity（最高 1100°C）：
 * - 程序控温：600 / 800 / 1000°C 三档煅烧
 * - 放入带样品陶瓷坩埚后自动升温灼烧：脱除结晶水/有机物灰化、高温活化无机固体，完成后保留余温需坩埚钳取出
 */
public class MuffleFurnaceBlockEntity extends BlockEntity {
    private boolean running = false;
    private double targetTempC = 800.0;
    private double currentTempC = 25.0;
    private boolean hasCrucible = false;
    private final Mixture crucibleMix = new Mixture();
    private boolean calcined = false;
    private int cookTicks = 0;

    public MuffleFurnaceBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.MUFFLE_FURNACE.get(), pos, state);
    }

    public boolean isRunning() { return running; }
    public double getTargetTempC() { return targetTempC; }
    public double getCurrentTempC() { return currentTempC; }
    public boolean hasCrucible() { return hasCrucible; }
    public Mixture getCrucibleMix() { return crucibleMix; }
    public boolean isCalcined() { return calcined; }

    public static void serverTick(Level level, BlockPos pos, BlockState state, MuffleFurnaceBlockEntity be) {
        if (level.isClientSide) return;
        double goal = be.running ? be.targetTempC : 25.0;
        if (Math.abs(be.currentTempC - goal) < 1.0 && (!be.running || !be.hasCrucible || be.calcined)) {
            return;
        }
        if (level.getGameTime() % 10 != 0) return;

        if (be.currentTempC < goal) {
            be.currentTempC = Math.min(goal, be.currentTempC + 35.0);
        } else if (be.currentTempC > goal) {
            be.currentTempC = Math.max(goal, be.currentTempC - 22.0);
        }

        if (be.running && be.hasCrucible && !be.calcined && be.currentTempC >= 550.0) {
            be.cookTicks += 10;
            if (be.cookTicks >= 60) {
                be.performCalcination();
                be.cookTicks = 0;
            }
        }
        be.sync();
    }

    /** 执行高温灼烧/灰化/煅烧：脱除全部水分与易燃有机杂质，保留或转化耐高温无机灰分 */
    private void performCalcination() {
        if (crucibleMix.isEmpty()) {
            calcined = true;
            return;
        }
        // 脱除水分
        crucibleMix.consumeSpecies("O", crucibleMix.getMoles("O"));
        // 碳酸氢钠高温煅烧：2 NaHCO3 -> Na2CO3 + H2O↑ + CO2↑（兼容 reactions.db 规范主键与旧写法）
        double nahco3Main = crucibleMix.getMoles("O=C([O-])O.[Na+]");
        double nahco3Alt = crucibleMix.getMoles("O=C(O)[O-].[Na+]");
        double nahco3 = nahco3Main + nahco3Alt;
        if (nahco3 > Mixture.EPSILON_MOLES) {
            if (nahco3Main > Mixture.EPSILON_MOLES) crucibleMix.consumeSpecies("O=C([O-])O.[Na+]", nahco3Main);
            if (nahco3Alt > Mixture.EPSILON_MOLES) crucibleMix.consumeSpecies("O=C(O)[O-].[Na+]", nahco3Alt);
            crucibleMix.addSpecies("O=C([O-])[O-].[Na+].[Na+]", nahco3 * 0.5, Mixture.ROOM_TEMP_K);
        }
        calcined = true;
    }

    public boolean insertCrucible(Mixture mix, boolean alreadyCalcined) {
        if (hasCrucible) return false;
        hasCrucible = true;
        crucibleMix.clear();
        if (mix != null && !mix.isEmpty()) crucibleMix.mergeFrom(mix);
        calcined = alreadyCalcined;
        cookTicks = 0;
        sync();
        return true;
    }

    public Mixture removeCrucible() {
        Mixture out = crucibleMix.copy();
        crucibleMix.clear();
        hasCrucible = false;
        calcined = false;
        cookTicks = 0;
        sync();
        return out;
    }

    public void cycleTempAndPower() {
        if (!running) {
            running = true;
            targetTempC = 600.0;
        } else if (targetTempC < 750.0) {
            targetTempC = 850.0;
        } else if (targetTempC < 1000.0) {
            targetTempC = 1050.0;
        } else {
            running = false;
        }
        sync();
    }

    public void toggleRunning() {
        running = !running;
        sync();
    }

    public void setTargetTempC(double tempC) {
        targetTempC = Math.max(100.0, Math.min(1200.0, Math.round(tempC)));
        running = true;
        sync();
    }

    public void adjustTargetTempC(double deltaC) {
        setTargetTempC(targetTempC + deltaC);
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            boolean glow = running && currentTempC >= 300.0;
            if (state.hasProperty(MuffleFurnaceBlock.RUNNING) && state.getValue(MuffleFurnaceBlock.RUNNING) != glow) {
                state = state.setValue(MuffleFurnaceBlock.RUNNING, glow);
                level.setBlock(worldPosition, state, Block.UPDATE_ALL);
            }
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("Running", running);
        tag.putDouble("TargetC", targetTempC);
        tag.putDouble("CurrentC", currentTempC);
        tag.putBoolean("HasCrucible", hasCrucible);
        tag.put("CrucibleMix", crucibleMix.saveToTag());
        tag.putBoolean("Calcined", calcined);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        running = tag.getBoolean("Running");
        targetTempC = tag.contains("TargetC") ? tag.getDouble("TargetC") : 800.0;
        currentTempC = tag.contains("CurrentC") ? tag.getDouble("CurrentC") : 25.0;
        hasCrucible = tag.getBoolean("HasCrucible");
        if (tag.contains("CrucibleMix")) crucibleMix.loadFromTag(tag.getCompound("CrucibleMix"));
        calcined = tag.getBoolean("Calcined");
    }

    @Override
    public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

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
