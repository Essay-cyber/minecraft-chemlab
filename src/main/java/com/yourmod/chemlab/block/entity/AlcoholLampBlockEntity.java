package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.AlcoholLampBlock;
import com.yourmod.chemlab.block.LabStandBlock;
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

/** 实验室玻璃酒精灯 BlockEntity：提供 185°C 外焰温和加热，支持乙醇补燃料 */
public class AlcoholLampBlockEntity extends BlockEntity implements ILabHeatSource {
    private boolean lit = false;
    private double ethanolMoles = 2.0; // 默认满壶 2.0 mol 乙醇

    public AlcoholLampBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ALCOHOL_LAMP.get(), pos, state);
    }

    public boolean isLit() { return lit && ethanolMoles > 0.01; }
    public double getEthanolMoles() { return ethanolMoles; }

    public void addEthanol(double moles) {
        this.ethanolMoles = Math.min(3.0, this.ethanolMoles + Math.max(0.0, moles));
        syncAndPush();
    }

    public boolean toggleLit() {
        if (!lit && ethanolMoles <= 0.01) return false;
        lit = !lit;
        syncAndPush();
        return true;
    }

    @Override
    public boolean isHeatingActive() { return isLit(); }

    @Override
    public double getEffectiveTargetTempK() {
        return isLit() ? (185.0 + 273.15) : Mixture.ROOM_TEMP_K;
    }

    @Override
    public double getMaxTempC() { return 185.0; }

    @Override
    public String getHeaterLabel() { return "酒精灯"; }

    public void syncAndPush() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(AlcoholLampBlock.LIT) && state.getValue(AlcoholLampBlock.LIT) != isLit()) {
                state = state.setValue(AlcoholLampBlock.LIT, isLit());
                level.setBlock(worldPosition, state, Block.UPDATE_ALL);
            }
            // 同时推送给正上方容器，或铁架台上方一格的悬空容器
            pushToPos(worldPosition.above());
            if (level.getBlockState(worldPosition.above()).getBlock() instanceof LabStandBlock) {
                pushToPos(worldPosition.above(2));
            }
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    private void pushToPos(BlockPos targetPos) {
        if (level != null && level.getBlockEntity(targetPos) instanceof ReactionFlaskBlockEntity flask) {
            flask.setHeaterTargetTempK(getEffectiveTargetTempK());
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("Lit", lit);
        tag.putDouble("Ethanol", ethanolMoles);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        lit = tag.getBoolean("Lit");
        ethanolMoles = tag.contains("Ethanol") ? tag.getDouble("Ethanol") : 2.0;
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
