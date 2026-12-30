package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.AutoclaveBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 316L 不锈钢高压加氢反应釜方块：
 * - 耐压高达 15.0 MPa (150 atm)，专为芳环催化加氢、高压还原胺化、高压腈加氢与羰基化反应设计
 * - 内置电加热控温 (25~350°C) 与强力磁力耦合搅拌，无需额外垫电热套或放搅拌子
 * - 支持通过厚壁导气橡胶管连接 H2 / 甲胺 / NH3 / CO / Ar 等高压气体钢瓶直充增压，亦可在 UI 内充压/泄压与控温
 */
public class AutoclaveBlock extends ReactionFlaskBlock {
    private static final VoxelShape SHAPE_BENCH = Block.box(2.0, 0.0, 2.0, 14.0, 16.0, 14.0);
    private static final VoxelShape SHAPE_LOW = Block.box(2.0, -8.0, 2.0, 14.0, 8.0, 14.0);

    public AutoclaveBlock(Properties properties) {
        super(properties);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        FlaskMount mount = state.getValue(MOUNT);
        return (mount == FlaskMount.LOW_BENCH || mount == FlaskMount.LOW_MANTLE) ? SHAPE_LOW : SHAPE_BENCH;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AutoclaveBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.AUTOCLAVE.get(), ReactionFlaskBlockEntity::serverTick);
    }

    @Override
    protected void syncBelowHeater(Level level, BlockPos pos) {
        // 高压反应釜自带内置电加热与磁力耦合搅拌，不受下方外部热源覆盖
    }
}
