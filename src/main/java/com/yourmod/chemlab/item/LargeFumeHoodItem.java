package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.LargeFumeHoodBlock;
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
 * 2×5×4 大型通风橱智能放置物品：
 * - 自动适配靠墙、贴墙角放置：若点击贴墙地板导致后排撞墙或侧边撞墙，自动向空旷方向微调 1~2 格严丝合缝贴墙放下
 * - 即使玩家脚尖靠近底座边缘也不会被原版单格实体碰撞误拦
 * - 若净空确实不足，精确播报具体受阻方位与阻挡方块名称
 */
public class LargeFumeHoodItem extends BlockItem {
    public LargeFumeHoodItem(Block block, Properties properties) {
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

        LargeFumeHoodBlock hood = (getBlock() instanceof LargeFumeHoodBlock h) ? h : null;
        int minU = hood != null ? hood.getMinU() : -2;
        int maxU = hood != null ? hood.getMaxU() : 2;
        boolean xl = hood != null && hood.isExtraLarge();

        // 按最近优先尝试微调：df=0(原位), df=1(前移1格以贴紧后墙); du 按尺寸自适应贴左右墙角
        int[] frontOffsets = {0, 1};
        int[] sideOffsets = xl
                ? new int[]{0, 1, -1, 2, -2, 3, -3, 4, -4, 5}
                : new int[]{0, 1, -1, 2, -2};

        BlockPos chosen = null;
        outer:
        for (int df : frontOffsets) {
            for (int du : sideOffsets) {
                BlockPos cand = clicked.relative(facing, df).relative(right, du);
                if (LargeFumeHoodBlock.findBlockingPos(level, cand, facing, ctx, minU, maxU) == null) {
                    chosen = cand;
                    break outer;
                }
            }
        }

        if (chosen == null) {
            if (!level.isClientSide && ctx.getPlayer() != null) {
                String title = xl ? "[超大型通风橱]" : "[大型通风橱]";
                String sizeText = xl ? "长10×宽2×高4" : "长5×宽2×高4";
                BlockPos blocker = LargeFumeHoodBlock.findBlockingPos(level, clicked, facing, ctx, minU, maxU);
                if (blocker != null) {
                    String blockName = level.getBlockState(blocker).getBlock().getName().getString();
                    int dy = blocker.getY() - clicked.getY();
                    String layerHint = switch (dy) {
                        case 0 -> "底层台面";
                        case 1, 2 -> "中部操作腔";
                        default -> "顶部第4层集风罩";
                    };
                    ctx.getPlayer().displayClientMessage(
                            Component.literal(String.format(
                                    "%s 空间不足（需%s）：%s (%d,%d,%d) 被「%s」阻挡",
                                    title, sizeText, layerHint, blocker.getX(), blocker.getY(), blocker.getZ(), blockName
                            )).withStyle(ChatFormatting.RED),
                            true
                    );
                } else {
                    ctx.getPlayer().displayClientMessage(
                            Component.literal(title + " 空间不足！需要 " + sizeText + " 的净空区域").withStyle(ChatFormatting.RED),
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
        // 多方块区域已由 LargeFumeHoodItem.place 与 LargeFumeHoodBlock.getStateForPlacement 完成精确空间校验，
        // 避免玩家站得稍近时被原版单格实体碰撞误判为“放不出来”
        return state.canSurvive(ctx.getLevel(), ctx.getClickedPos());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        boolean xl = getBlock() instanceof LargeFumeHoodBlock h && h.isExtraLarge();
        if (xl) {
            tooltip.add(Component.literal("长 10 × 宽 2 × 高 4 超大型双工位实验室通风橱").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.literal("• 中央 8×2（16 格半砖耐腐蚀台面）可同时布置双套合成与分离装置").withStyle(ChatFormatting.GOLD));
            tooltip.add(Component.literal("• 顶部后排双排风法兰口，任一端口经排气管接运行中的排风风扇即可负压抽风").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("• 空手右键 3 档升降防爆玻璃视窗，潜行右键开关双条防爆照明").withStyle(ChatFormatting.GREEN));
        } else {
            tooltip.add(Component.literal("长 5 × 宽 2 × 高 4 工业级实验室通风橱").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.literal("• 中央 3×2（6 格半砖耐腐蚀台面）自由放置实验仪器").withStyle(ChatFormatting.GOLD));
            tooltip.add(Component.literal("• 顶部后中排风法兰口可接排气管与实验室排风风扇").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("• 空手右键 3 档升降防爆玻璃视窗，潜行右键开关防爆照明").withStyle(ChatFormatting.GREEN));
        }
    }
}
