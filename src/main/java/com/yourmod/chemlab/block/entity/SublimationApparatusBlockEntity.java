package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 冷指升华提纯装置 BlockEntity：
 * 底部蒸发皿缓慢加热（>= 75°C），将樟脑、萘、苯甲酸、水杨酸、碘、咖啡因、蒽等易升华固体
 * 凝华析出在上方冷指外壁，与不挥发杂质完全分离，使用不锈钢刮刀或空试剂瓶收取纯品结晶。
 */
public class SublimationApparatusBlockEntity extends BlockEntity {
    private final Mixture crudeMix = new Mixture();
    private final Mixture sublimateCrystals = new Mixture();

    public SublimationApparatusBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.SUBLIMATION_APPARATUS.get(), pos, state);
    }

    public Mixture getCrudeMix() { return crudeMix; }
    public Mixture getSublimateCrystals() { return sublimateCrystals; }

    public void addCrudeSample(Mixture mix) {
        if (mix == null || mix.isEmpty()) return;
        crudeMix.mergeFrom(mix);
        sync();
    }

    public Mixture scrapeCrystals() {
        Mixture out = sublimateCrystals.copy();
        sublimateCrystals.clear();
        sync();
        return out;
    }

    public void clearResidue() {
        crudeMix.clear();
        sync();
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, SublimationApparatusBlockEntity be) {
        if (level.isClientSide || be.crudeMix.isEmpty()) return;
        if (level.getGameTime() % 12 != 0) return;

        boolean heated = false;
        if (level.getBlockEntity(pos.below()) instanceof ILabHeatSource heater) {
            heated = heater.isHeatingActive() && heater.getEffectiveTargetTempK() >= 348.15; // >= 75°C
        } else if (level.getBlockState(pos.below()).getBlock() instanceof LabStandBlock
                && level.getBlockEntity(pos.below(2)) instanceof ILabHeatSource lampHeater) {
            heated = lampHeater.isHeatingActive() && lampHeater.getEffectiveTargetTempK() >= 348.15;
        }
        if (!heated) return;

        boolean moved = false;
        for (String smi : List.copyOf(be.crudeMix.getPresentSpecies())) {
            if (ChemAnalyticsHelper.isSublimableSolid(smi)) {
                double avail = be.crudeMix.getMoles(smi);
                double step = Math.min(avail, 0.08);
                be.crudeMix.consumeSpecies(smi, step);
                be.sublimateCrystals.addSpecies(smi, step, Mixture.ROOM_TEMP_K);
                moved = true;
            }
        }
        if (moved) {
            if (level instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.SNOWFLAKE, pos.getX() + 0.5, pos.getY() + 0.55, pos.getZ() + 0.5,
                        2, 0.06, 0.05, 0.06, 0.01);
            }
            be.sync();
        }
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Crude", crudeMix.saveToTag());
        tag.put("Crystals", sublimateCrystals.saveToTag());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Crude")) crudeMix.loadFromTag(tag.getCompound("Crude"));
        if (tag.contains("Crystals")) sublimateCrystals.loadFromTag(tag.getCompound("Crystals"));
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
