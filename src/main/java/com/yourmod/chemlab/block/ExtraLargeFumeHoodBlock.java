package com.yourmod.chemlab.block;

import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.world.item.Item;

/**
 * 长 10 × 宽 2 × 高 4 超大型双工位实验室通风橱主控核心方块（位于前排偏中 u=0, d=0, h=0）：
 * - 体积：长 10（横向 u=-4..+5）× 宽 2（进深 d=0..1）× 高 4（h=0..3）
 * - 中央 8×2（u=-3..+4，共 16 个完整工位）完全贯通镂空，可同时布置双套有机合成与分离装置
 * - 顶部后排 u=-2 与 u=+3 配双排风法兰口，任一端口连通运行中的排风风扇即可提供全宽负压抽风
 */
public class ExtraLargeFumeHoodBlock extends LargeFumeHoodBlock {
    public ExtraLargeFumeHoodBlock(Properties properties) {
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
    public boolean isExtraLarge() {
        return true;
    }

    @Override
    public Item getDropItem() {
        return ModItems.EXTRA_LARGE_FUME_HOOD.get();
    }
}
