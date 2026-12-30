package com.yourmod.chemlab.core.model;

import com.yourmod.chemlab.block.DryIceAcetoneBathBlock;
import com.yourmod.chemlab.block.GloveboxBlock;
import com.yourmod.chemlab.block.GloveboxPartBlock;
import com.yourmod.chemlab.block.HeatingMantleBlock;
import com.yourmod.chemlab.block.IceBathBlock;
import com.yourmod.chemlab.block.LabBenchBlock;
import com.yourmod.chemlab.block.LabHeaterBlock;
import com.yourmod.chemlab.block.LabSinkBlock;
import com.yourmod.chemlab.block.LargeFumeHoodBlock;
import com.yourmod.chemlab.block.LargeFumeHoodPartBlock;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * 烧瓶与桌面实验仪器的底座承托高度状态：
 * - BENCH: 放置于普通完整方块顶面 (Y 偏移 0px)
 * - LOW_BENCH: 放置于半砖高度实验台或原版下半砖顶面 (Y 偏移 -8.0px)
 * - MANTLE: 嵌合于普通完整方块上的电热套加热碗内 (Y 偏移 -9.3px)
 * - LOW_MANTLE: 嵌合于半砖实验台上的电热套加热碗内 (Y 偏移 -16.4px)
 */
public enum FlaskMount implements StringRepresentable {
    BENCH("bench", 0.0f, false),
    LOW_BENCH("low_bench", -8.0f, false),
    MANTLE("mantle", -9.3f, true),
    LOW_MANTLE("low_mantle", -16.4f, true);

    private final String id;
    private final float yOffsetPx;
    private final boolean onMantle;

    FlaskMount(String id, float yOffsetPx, boolean onMantle) {
        this.id = id;
        this.yOffsetPx = yOffsetPx;
        this.onMantle = onMantle;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    public float getYOffsetPx() {
        return yOffsetPx;
    }

    public float getYOffsetBlocks() {
        return yOffsetPx / 16.0f;
    }

    public boolean isOnMantle() {
        return onMantle;
    }

    /** 判断下方方块是否为半砖高度台面（实验台 / 半砖水槽 / 大型通风橱底座 / 原版下半砖） */
    public static boolean isLowSupport(BlockState belowState) {
        if (belowState.getBlock() instanceof LabBenchBlock
                || belowState.getBlock() instanceof LabSinkBlock
                || belowState.getBlock() instanceof LargeFumeHoodBlock
                || belowState.getBlock() instanceof GloveboxBlock) {
            return true;
        }
        if (belowState.getBlock() instanceof LargeFumeHoodPartBlock
                && belowState.hasProperty(LargeFumeHoodPartBlock.ROLE)
                && belowState.getValue(LargeFumeHoodPartBlock.ROLE) == LargeFumeHoodPartBlock.PartRole.BASE) {
            return true;
        }
        if (belowState.getBlock() instanceof GloveboxPartBlock
                && belowState.hasProperty(GloveboxPartBlock.ROLE)
                && belowState.getValue(GloveboxPartBlock.ROLE) == GloveboxPartBlock.PartRole.WORK_BENCH) {
            return true;
        }
        return belowState.getBlock() instanceof SlabBlock
                && belowState.hasProperty(SlabBlock.TYPE)
                && belowState.getValue(SlabBlock.TYPE) == SlabType.BOTTOM;
    }

    /** 根据下方方块自动判定烧瓶应采用的精确贴合状态 */
    public static FlaskMount detectForFlask(BlockState belowState) {
        if (belowState.getBlock() instanceof HeatingMantleBlock) {
            boolean mantleLow = belowState.hasProperty(HeatingMantleBlock.ON_BENCH)
                    && belowState.getValue(HeatingMantleBlock.ON_BENCH);
            return mantleLow ? LOW_MANTLE : MANTLE;
        }
        if (belowState.getBlock() instanceof LabHeaterBlock) {
            boolean heaterLow = belowState.hasProperty(LabHeaterBlock.ON_BENCH)
                    && belowState.getValue(LabHeaterBlock.ON_BENCH);
            return heaterLow ? LOW_MANTLE : MANTLE;
        }
        if (belowState.getBlock() instanceof IceBathBlock) {
            boolean bathLow = belowState.hasProperty(IceBathBlock.ON_BENCH)
                    && belowState.getValue(IceBathBlock.ON_BENCH);
            return bathLow ? LOW_MANTLE : MANTLE;
        }
        if (belowState.getBlock() instanceof DryIceAcetoneBathBlock) {
            boolean bathLow = belowState.hasProperty(DryIceAcetoneBathBlock.ON_BENCH)
                    && belowState.getValue(DryIceAcetoneBathBlock.ON_BENCH);
            return bathLow ? LOW_MANTLE : MANTLE;
        }
        return isLowSupport(belowState) ? LOW_BENCH : BENCH;
    }
}
