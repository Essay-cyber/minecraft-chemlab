package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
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

/** 耐高温陶瓷坩埚 BlockEntity：盛装固体用于马弗炉高温灼烧/灰化/煅烧，记录余温 */
public class CrucibleBlockEntity extends BlockEntity {
    private final Mixture contents = new Mixture();
    private double temperatureC = 25.0;
    private boolean calcined = false;
    private int cachedColor = 0xE6E0D4;

    public CrucibleBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.CRUCIBLE.get(), pos, state);
    }

    public Mixture getContents() { return contents; }
    public double getTemperatureC() { return temperatureC; }
    public boolean isHot() { return temperatureC >= 70.0; }
    public boolean isCalcined() { return calcined; }
    public int getCachedColor() { return cachedColor; }

    public void setTemperatureC(double tempC) {
        this.temperatureC = Math.max(20.0, Math.min(1200.0, tempC));
        sync();
    }

    public void setCalcined(boolean calcined) {
        this.calcined = calcined;
        sync();
    }

    public void addMixture(Mixture in) {
        if (in == null || in.isEmpty()) return;
        contents.mergeFrom(in);
        calcined = false;
        recomputeColor();
        sync();
    }

    public Mixture takeAll() {
        Mixture out = contents.copy();
        contents.clear();
        calcined = false;
        recomputeColor();
        sync();
        return out;
    }

    public void recomputeColor() {
        cachedColor = contents.isEmpty() ? 0xE6E0D4 : contents.computeBlendedColor(smi ->
                ChemDatabase.getInstance().getCompound(smi).map(CompoundInfo::colorRgb).orElse(0xD8D2C6));
    }

    public void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Contents", contents.saveToTag());
        tag.putDouble("TempC", temperatureC);
        tag.putBoolean("Calcined", calcined);
        tag.putInt("Color", cachedColor);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Contents")) contents.loadFromTag(tag.getCompound("Contents"));
        temperatureC = tag.contains("TempC") ? tag.getDouble("TempC") : 25.0;
        calcined = tag.getBoolean("Calcined");
        if (tag.contains("Color")) cachedColor = tag.getInt("Color");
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
