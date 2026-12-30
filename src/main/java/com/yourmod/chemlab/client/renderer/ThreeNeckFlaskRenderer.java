package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yourmod.chemlab.block.ThreeNeckFlaskBlock;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity.SideAttachment;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 三颈烧瓶 3D 渲染器：
 * - 复用瓶内混色液面与 5 种构型旋转磁力搅拌子
 * - 渲染左口恒压滴液漏斗（含压力平衡支管、PTFE 旋塞与漏斗内实时液面）或玻璃塞
 * - 渲染右口玻璃塞或真空减压接口
 */
public class ThreeNeckFlaskRenderer implements BlockEntityRenderer<ThreeNeckFlaskBlockEntity> {
    public ThreeNeckFlaskRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(ThreeNeckFlaskBlockEntity be) {
        return be.hasVacuumTubing() || be.hasCoolingTubing() || be.hasGasTubing() || be.hasSecondaryCondenser();
    }

    @Override
    public void render(ThreeNeckFlaskBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        FlaskMount mount = state.hasProperty(ThreeNeckFlaskBlock.MOUNT)
                ? state.getValue(ThreeNeckFlaskBlock.MOUNT) : FlaskMount.BENCH;
        Direction facing = state.hasProperty(ThreeNeckFlaskBlock.FACING)
                ? state.getValue(ThreeNeckFlaskBlock.FACING) : Direction.SOUTH;
        float yShift = mount.getYOffsetBlocks();

        // 1. 主烧瓶内的液面与搅拌子 + 新型顶口动态装置 + 3D 垂挂真空/冷凝水胶皮管
        ReactionFlaskRenderer.renderFlaskCore(be, partialTick, poseStack, bufferSource, packedLight, yShift);
        ReactionFlaskRenderer.renderDynamicTopAttachment(be, partialTick, poseStack, bufferSource, packedLight, yShift, facing, 14.8f, false);
        ReactionFlaskRenderer.renderFlaskTubing(be, poseStack, bufferSource, packedLight, yShift, facing);

        float p = 1.0f / 16.0f;

        // 2 & 3. 按三颈烧瓶 FACING 旋转左右侧颈配件（与旋转后的三颈烧瓶左右口 100% 严丝合缝）
        poseStack.pushPose();
        ReactionFlaskRenderer.rotateByFacingSouthBase(poseStack, facing);

        // 2. 左口配件（X = 2.6..5.4, Z = 6.6..9.4, 颈口顶 Y = 12.6 + yShift）
        SideAttachment left = be.getLeftAttachment();
        if (left == SideAttachment.STOPPER) {
            VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    3.2f * p, 12.0f * p + yShift, 7.2f * p,
                    4.8f * p, 13.6f * p + yShift, 8.8f * p,
                    0.84f, 0.91f, 0.96f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    2.9f * p, 13.6f * p + yShift, 6.9f * p,
                    5.1f * p, 14.4f * p + yShift, 9.1f * p,
                    0.92f, 0.96f, 1.0f, 1.0f, packedLight);
        } else if (left == SideAttachment.DROPPING_FUNNEL) {
            // 先画不透明实体（PTFE 旋塞 + 顶盖塞）
            VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    2.6f * p, 13.2f * p + yShift, 7.6f * p,
                    5.4f * p, 13.9f * p + yShift, 8.4f * p,
                    0.95f, 0.97f, 0.99f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    3.1f * p, 19.6f * p + yShift, 7.1f * p,
                    4.9f * p, 20.5f * p + yShift, 8.9f * p,
                    0.90f, 0.95f, 1.0f, 1.0f, packedLight);

            // 再画储液腔内液体
            VertexConsumer glass = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
            double dMol = be.getDropperMixture().getTotalMoles();
            if (dMol > Mixture.EPSILON_MOLES) {
                float fill = (float) Math.max(0.16, Math.min(0.88, dMol / 2.0));
                float h = 4.6f * p * fill;
                int rgb = be.getCachedDropperColor();
                float r = ((rgb >> 16) & 0xFF) / 255.0f;
                float g = ((rgb >> 8) & 0xFF) / 255.0f;
                float b = (rgb & 0xFF) / 255.0f;
                ReactionFlaskRenderer.drawBox(poseStack, glass,
                        2.5f * p, 14.5f * p + yShift, 6.5f * p,
                        5.5f * p, 14.5f * p + yShift + h, 9.5f * p,
                        r, g, b, 0.80f, packedLight);
            }

            // 最后画透明玻璃筒体与压力平衡支管
            VertexConsumer wallGlass = bufferSource.getBuffer(ModRenderTypes.glassNoDepth(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, wallGlass,
                    3.4f * p, 12.2f * p + yShift, 7.4f * p,
                    4.6f * p, 14.4f * p + yShift, 8.6f * p,
                    0.82f, 0.94f, 1.0f, 0.36f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, wallGlass,
                    2.1f * p, 14.3f * p + yShift, 6.1f * p,
                    5.9f * p, 19.6f * p + yShift, 9.9f * p,
                    0.78f, 0.93f, 1.0f, 0.30f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, wallGlass,
                    1.1f * p, 13.0f * p + yShift, 7.6f * p,
                    1.8f * p, 19.2f * p + yShift, 8.4f * p,
                    0.85f, 0.96f, 1.0f, 0.40f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, wallGlass,
                    1.1f * p, 18.6f * p + yShift, 7.6f * p,
                    2.2f * p, 19.2f * p + yShift, 8.4f * p,
                    0.85f, 0.96f, 1.0f, 0.40f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, wallGlass,
                    1.1f * p, 13.0f * p + yShift, 7.6f * p,
                    3.4f * p, 13.6f * p + yShift, 8.4f * p,
                    0.85f, 0.96f, 1.0f, 0.40f, packedLight);
        }

        // 3. 右口配件（X = 10.6..13.4, Z = 6.6..9.4, 颈口顶 Y = 12.6 + yShift）
        SideAttachment right = be.getRightAttachment();
        if (right == SideAttachment.STOPPER) {
            VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    11.2f * p, 12.0f * p + yShift, 7.2f * p,
                    12.8f * p, 13.6f * p + yShift, 8.8f * p,
                    0.84f, 0.91f, 0.96f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    10.9f * p, 13.6f * p + yShift, 6.9f * p,
                    13.1f * p, 14.4f * p + yShift, 9.1f * p,
                    0.92f, 0.96f, 1.0f, 1.0f, packedLight);
        } else if (be.isUnderVacuum()) {
            // 连接相邻循环水真空泵的抽气橡胶接头
            VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    11.4f * p, 12.2f * p + yShift, 7.4f * p,
                    12.6f * p, 13.6f * p + yShift, 8.6f * p,
                    0.26f, 0.72f, 0.86f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    12.6f * p, 12.8f * p + yShift, 7.5f * p,
                    15.6f * p, 13.5f * p + yShift, 8.5f * p,
                    0.22f, 0.28f, 0.34f, 1.0f, packedLight);
        }
        poseStack.popPose();
    }
}
