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

/** 陶瓷研钵与研杵 BlockEntity：研磨固体样品至细粉（3 击完成） */
public class MortarPestleBlockEntity extends BlockEntity {
    private final Mixture contents = new Mixture();
    private int grindProgress = 0; // 0..3
    private int cachedColor = 0xEFECE4;

    public MortarPestleBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.MORTAR_PESTLE.get(), pos, state);
    }

    public Mixture getContents() { return contents; }
    public int getGrindProgress() { return grindProgress; }
    public boolean isFinePowder() { return grindProgress >= 3 && !contents.isEmpty(); }
    public int getCachedColor() { return cachedColor; }

    public void addMixture(Mixture incoming) {
        if (incoming == null || incoming.isEmpty()) return;
        contents.mergeFrom(incoming);
        grindProgress = 0;
        recomputeColorAndSync();
    }

    public boolean grindStep() {
        if (contents.isEmpty()) return false;
        if (grindProgress < 3) {
            grindProgress++;
            recomputeColorAndSync();
            return true;
        }
        return false;
    }

    public Mixture takeAll() {
        Mixture out = contents.copy();
        contents.clear();
        grindProgress = 0;
        recomputeColorAndSync();
        return out;
    }

    private void recomputeColorAndSync() {
        cachedColor = contents.isEmpty() ? 0xEFECE4 : contents.computeBlendedColor(smi ->
                ChemDatabase.getInstance().getCompound(smi).map(CompoundInfo::colorRgb).orElse(0xEAE6DC));
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Contents", contents.saveToTag());
        tag.putInt("Grind", grindProgress);
        tag.putInt("Color", cachedColor);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Contents")) contents.loadFromTag(tag.getCompound("Contents"));
        grindProgress = tag.getInt("Grind");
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
