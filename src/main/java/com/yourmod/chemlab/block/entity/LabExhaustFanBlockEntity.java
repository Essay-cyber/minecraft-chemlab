package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabExhaustFanBlock;
import com.yourmod.chemlab.core.tubing.ExhaustNetworkHelper;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 实验室排风风扇 BlockEntity：
 * 运行时向出风方向吹出轻柔排气粒子，并沿排气管为连通的大型通风橱提供负压抽风动力。
 */
public class LabExhaustFanBlockEntity extends BlockEntity {
    private boolean running = true;
    private int tickCounter = 0;

    public LabExhaustFanBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public LabExhaustFanBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.LAB_EXHAUST_FAN.get(), pos, state);
    }

    public boolean isRunning() {
        return running;
    }

    public void setRunning(boolean running) {
        this.running = running;
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            if (st.hasProperty(LabExhaustFanBlock.RUNNING) && st.getValue(LabExhaustFanBlock.RUNNING) != running) {
                st = st.setValue(LabExhaustFanBlock.RUNNING, running);
                level.setBlock(worldPosition, st, Block.UPDATE_ALL);
            }
            ExhaustNetworkHelper.notifyConnectedHoods(level, worldPosition);
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, LabExhaustFanBlockEntity be) {
        if (!be.running) return;
        if (++be.tickCounter < 25) return;
        be.tickCounter = 0;
        if (level instanceof ServerLevel sl) {
            Direction out = state.hasProperty(LabExhaustFanBlock.FACING)
                    ? state.getValue(LabExhaustFanBlock.FACING) : Direction.NORTH;
            double px = pos.getX() + 0.5 + out.getStepX() * 0.6;
            double py = pos.getY() + 0.5 + out.getStepY() * 0.6;
            double pz = pos.getZ() + 0.5 + out.getStepZ() * 0.6;
            sl.sendParticles(ParticleTypes.CLOUD, px, py, pz, 1,
                    out.getStepX() * 0.12, out.getStepY() * 0.12, out.getStepZ() * 0.12, 0.02);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("Running", running);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        running = !tag.contains("Running") || tag.getBoolean("Running");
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
