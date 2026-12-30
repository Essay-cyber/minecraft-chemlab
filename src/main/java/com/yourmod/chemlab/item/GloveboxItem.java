package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.GloveboxBlock;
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
 * 5×2×4 无水无氧手套箱智能放置物品：
 * - 自动微调贴墙/贴角位置，避免因站位靠近或靠墙导致放不出来
 * - 净空不足时精确提示受阻楼层与阻挡方块
 */
public class GloveboxItem extends BlockItem {
    public GloveboxItem(Block block, Properties properties) {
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

        GloveboxBlock gb = (getBlock() instanceof GloveboxBlock g) ? g : null;
        int minU = gb != null ? gb.getMinU() : -2;
        int maxU = gb != null ? gb.getMaxU() : 2;
        boolean large = gb != null && gb.isLargeGlovebox();

        int[] frontOffsets = {0, 1};
        int[] sideOffsets = large
                ? new int[]{0, 1, -1, 2, -2, 3, -3, 4, -4, 5}
                : new int[]{0, 1, -1, 2, -2};

        BlockPos chosen = null;
        outer:
        for (int df : frontOffsets) {
            for (int du : sideOffsets) {
                BlockPos cand = clicked.relative(facing, df).relative(right, du);
                if (GloveboxBlock.findBlockingPos(level, cand, facing, ctx, minU, maxU) == null) {
                    chosen = cand;
                    break outer;
                }
            }
        }

        if (chosen == null) {
            if (!level.isClientSide && ctx.getPlayer() != null) {
                String title = large ? "[大型无水无氧手套箱]" : "[无水无氧手套箱]";
                String sizeText = large ? "长10×宽2×高4" : "长5×宽2×高4";
                BlockPos blocker = GloveboxBlock.findBlockingPos(level, clicked, facing, ctx, minU, maxU);
                if (blocker != null) {
                    String blockName = level.getBlockState(blocker).getBlock().getName().getString();
                    int dy = blocker.getY() - clicked.getY();
                    String layerHint = switch (dy) {
                        case 0 -> "底层台面/净化柜";
                        case 1 -> "主操作工作腔/大小过渡舱";
                        case 2 -> "工作腔上部/PLC触摸屏";
                        default -> "主箱顶盖与防爆照明";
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
        return state.canSurvive(ctx.getLevel(), ctx.getClickedPos());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        boolean large = getBlock() instanceof GloveboxBlock g && g.isLargeGlovebox();
        if (large) {
            tooltip.add(Component.literal("长 10 × 宽 2 × 高 4 大型双工位无水无氧惰性气体手套箱").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.literal("• 用「厚壁导气橡胶管」接入高纯氩气(Ar)或氮气(N2)钢瓶").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("• 左侧 8×2 超宽双工位（16 格台面 + 4 只丁基手套）可同时摆放整套合成与分离仪器").withStyle(ChatFormatting.GOLD));
            tooltip.add(Component.literal("• 启动净化循环可将整箱 H2O / O2 降至 < 0.1 ppm，所有腔内烧瓶自动无水无氧保护").withStyle(ChatFormatting.GREEN));
        } else {
            tooltip.add(Component.literal("长 5 × 宽 2 × 高 4 工业级无水无氧惰性气体手套箱").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.literal("• 用「厚壁导气橡胶管」接入高纯氩气(Ar)或氮气(N2)钢瓶").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("• 启动净化循环可将箱内 H2O / O2 降至 < 0.1 ppm").withStyle(ChatFormatting.GREEN));
            tooltip.add(Component.literal("• 左侧 3×2 工作腔可直接摆放烧瓶与电热套进行水氧敏感合成").withStyle(ChatFormatting.GOLD));
        }
    }
}
