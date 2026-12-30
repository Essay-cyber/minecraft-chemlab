package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.NmrSpectrometerBlock;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 600 MHz 超导核磁共振波谱仪智能放置物品（自动微调贴墙/贴角并精确提示阻挡位置）
 */
public class NmrSpectrometerItem extends BlockItem {
    public NmrSpectrometerItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult place(BlockPlaceContext ctx) {
        if (!ctx.canPlace()) {
            return InteractionResult.FAIL;
        }
        Level level = ctx.getLevel();
        Direction facing = ctx.getHorizontalDirection().getOpposite();
        Direction right = facing.getCounterClockWise();
        BlockPos clicked = ctx.getClickedPos();

        int[] frontOffsets = {0, 1};
        int[] sideOffsets = {0, 1, -1, 2, -2};

        BlockPos chosen = null;
        outer:
        for (int df : frontOffsets) {
            for (int du : sideOffsets) {
                BlockPos cand = clicked.relative(facing, df).relative(right, du);
                if (NmrSpectrometerBlock.findBlockingPos(level, cand, facing, ctx) == null) {
                    chosen = cand;
                    break outer;
                }
            }
        }

        if (chosen == null) {
            if (!level.isClientSide && ctx.getPlayer() != null) {
                BlockPos blocker = NmrSpectrometerBlock.findBlockingPos(level, clicked, facing, ctx);
                if (blocker != null) {
                    String blockName = level.getBlockState(blocker).getBlock().getName().getString();
                    int dy = blocker.getY() - clicked.getY();
                    String partHint = switch (dy) {
                        case 0 -> "底座/工作站/液氮杜瓦";
                        case 1 -> "机柜/超导磁体下腔";
                        case 2 -> "超导磁体主柱";
                        default -> "磁体顶部低温塔/自动进样机械臂";
                    };
                    ctx.getPlayer().displayClientMessage(
                            Component.literal(String.format(
                                    "[600 MHz 核磁共振仪] 空间不足（需长5×宽2×高4 L形净空）：%s (%d,%d,%d) 被「%s」阻挡",
                                    partHint, blocker.getX(), blocker.getY(), blocker.getZ(), blockName
                            )).withStyle(ChatFormatting.RED),
                            true
                    );
                } else {
                    ctx.getPlayer().displayClientMessage(
                            Component.literal("[600 MHz 核磁共振仪] 空间不足！需要长5×宽2×高4的 L 形净空区域").withStyle(ChatFormatting.RED),
                            true
                    );
                }
            }
            return InteractionResult.FAIL;
        }

        BlockPlaceContext adjusted = chosen.equals(clicked)
                ? ctx
                : BlockPlaceContext.at(ctx, chosen, Direction.UP);
        return super.place(adjusted);
    }

    @Override
    protected boolean canPlace(BlockPlaceContext ctx, BlockState state) {
        return state.canSurvive(ctx.getLevel(), ctx.getClickedPos());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("600 MHz / 14.1 T 超导核磁共振波谱仪 (Bruker Avance NEO 风格)").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("• 占地：长 5 × 宽 2 × 高 4（右侧磁体高 4 格，左侧机柜/工作站高 2 格）").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("• 配 SampleCase 自动进样转盘、液氮杜瓦与双屏操作工作站").withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.literal("• 手持试剂瓶/试管右键进样测 ¹H & ¹³C NMR 谱图，潜行空手右键弹出样品").withStyle(ChatFormatting.GREEN));
    }
}
