package com.yourmod.chemlab.block;

import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BlockSetType;

/**
 * 实验室防爆观察窗平开安全门（支持手推开合与红石门禁信号）
 */
public class LabSecurityDoorBlock extends DoorBlock {
    public LabSecurityDoorBlock(Properties properties) {
        super(properties, BlockSetType.OAK);
    }
}
