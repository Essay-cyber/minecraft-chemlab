package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabSlidingDoorBlock;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * 实验室可伸缩推拉门轻量客户端动画实体（仅客户端插值，服务端零 Tick 零开销）
 */
public class LabSlidingDoorBlockEntity extends BlockEntity {
    private float prevSlideProgress = 0.0f;
    private float slideProgress = 0.0f;
    private boolean initialized = false;

    public LabSlidingDoorBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public LabSlidingDoorBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.LAB_SLIDING_DOOR.get(), pos, state);
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, LabSlidingDoorBlockEntity be) {
        boolean open = state.hasProperty(LabSlidingDoorBlock.OPEN) && state.getValue(LabSlidingDoorBlock.OPEN);
        float target = open ? 1.0f : 0.0f;
        if (!be.initialized) {
            be.slideProgress = target;
            be.prevSlideProgress = target;
            be.initialized = true;
            return;
        }
        be.prevSlideProgress = be.slideProgress;
        if (Math.abs(be.slideProgress - target) < 0.01f) {
            be.slideProgress = target;
        } else {
            // 平滑阻尼电动伸缩曲线
            be.slideProgress += (target - be.slideProgress) * 0.28f;
        }
    }

    public float getInterpolatedSlide(float partialTick) {
        if (!initialized) {
            BlockState st = getBlockState();
            return (st.hasProperty(LabSlidingDoorBlock.OPEN) && st.getValue(LabSlidingDoorBlock.OPEN)) ? 1.0f : 0.0f;
        }
        return Mth.lerp(partialTick, prevSlideProgress, slideProgress);
    }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition, worldPosition.offset(1, 2, 1));
    }
}
