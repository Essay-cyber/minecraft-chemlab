package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.model.HazardSignType;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 贴墙式实验室警示标志牌 BlockEntity（零 Tick，仅持久化当前选中的国标标志）
 */
public class LabHazardSignBlockEntity extends BlockEntity {
    private HazardSignType signType = HazardSignType.FLAMMABLE_LIQUID;

    public LabHazardSignBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public LabHazardSignBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.LAB_HAZARD_SIGN.get(), pos, state);
    }

    public HazardSignType getSignType() {
        return signType;
    }

    public void setSignType(HazardSignType type) {
        if (type == null) return;
        this.signType = type;
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("SignType", signType.getId());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("SignType")) {
            signType = HazardSignType.byId(tag.getString("SignType"));
        }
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
