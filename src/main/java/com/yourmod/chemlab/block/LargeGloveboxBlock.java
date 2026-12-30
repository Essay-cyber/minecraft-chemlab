package com.yourmod.chemlab.block;

import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.world.item.Item;

/**
 * 长 10 × 宽 2 × 高 4 大型双工位无水无氧惰性气体手套箱主控核心方块（位于前排偏中 u=0, d=0, h=0）：
 * - 体积：长 10（横向 u=-4..+5）× 宽 2（进深 d=0..1）× 高 4（h=0..3）
 * - 左侧 8 格 (u=-4..+3) 为超宽 8×2 双工位无水无氧主操作腔（半砖不锈钢操作台、16 个实验工位、四只黑色丁基橡胶长臂手套、双段防爆照明与双脚踏开关）
 * - 右侧 2 格 (u=+4..+5) 为大通量双柱气体净化循环机柜、大/小圆柱真空过渡舱与平视高度 PLC 工业触摸屏
 */
public class LargeGloveboxBlock extends GloveboxBlock {
    public LargeGloveboxBlock(Properties properties) {
        super(properties);
    }

    @Override
    public int getMinU() {
        return -4;
    }

    @Override
    public int getMaxU() {
        return 5;
    }

    @Override
    public int getChamberMaxU() {
        return 3;
    }

    @Override
    public boolean isLargeGlovebox() {
        return true;
    }

    @Override
    public Item getDropItem() {
        return ModItems.LARGE_GLOVEBOX.get();
    }
}
