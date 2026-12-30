package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.LabSlidingDoorBlock;
import com.yourmod.chemlab.block.entity.LabSlidingDoorBlockEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;

/**
 * 实验室可伸缩电动推拉安全门 3D 平滑动画渲染器：
 * - 开门时门扇沿门框轨道向铰链侧平滑伸缩收纳进侧槽（绝不向隔壁空气穿模）
 * - 含洁净白门板、实验室蓝灰腰线、双层透明防爆观察窗、不锈钢防撞条与红/绿门禁指示灯
 */
public class LabSlidingDoorRenderer implements BlockEntityRenderer<LabSlidingDoorBlockEntity> {
    public LabSlidingDoorRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(LabSlidingDoorBlockEntity be) {
        return true;
    }

    @Override
    public void render(LabSlidingDoorBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!state.hasProperty(LabSlidingDoorBlock.FACING)) return;

        Direction facing = state.getValue(LabSlidingDoorBlock.FACING);
        DoorHingeSide hinge = state.getValue(LabSlidingDoorBlock.HINGE);
        boolean open = state.getValue(LabSlidingDoorBlock.OPEN);
        float slide = be.getInterpolatedSlide(partialTick); // 0.0=关闭, 1.0=完全缩进门槽

        float p = 1.0f / 16.0f;

        poseStack.pushPose();
        poseStack.translate(0.5, 0.0, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(facingToYaw(facing)));

        // 计算门扇可见区间 [xMin, xMax]（位于局部 [-0.5, +0.5] 内）
        // 坐标系验证：facingToYaw 旋转后局部 +X 恒为 facing.getCounterClockWise() (LEFT 缩进侧)，
        // 局部 -X 恒为 facing.getClockWise() (RIGHT 缩进侧)，与碰撞箱及双门向两侧外墙对开完全一致
        boolean slideToNegX = (hinge == DoorHingeSide.RIGHT);
        float retractSpan = 13.4f * p * slide;
        float xMin = slideToNegX ? (-7.6f * p) : (-7.6f * p + retractSpan);
        float xMax = slideToNegX ? (7.6f * p - retractSpan) : (7.6f * p);

        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));

        float z0 = -1.1f * p;
        float z1 = 1.1f * p;
        float width = xMax - xMin;

        if (width > 0.5f * p) {
            // 1. 下半截金属防撞底板 (Y = 0.0 .. 12.5px)
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    xMin, 0.2f * p, z0, xMax, 3.0f * p, z1,
                    0.56f, 0.62f, 0.68f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    xMin, 3.0f * p, z0, xMax, 13.0f * p, z1,
                    0.88f, 0.91f, 0.95f, 1.0f, packedLight);

            // 2. 实验室蓝灰安全腰线 (Y = 13.0 .. 16.8px)
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    xMin, 13.0f * p, z0 - 0.08f * p, xMax, 16.8f * p, z1 + 0.08f * p,
                    0.14f, 0.36f, 0.64f, 1.0f, packedLight);

            // 3. 上半部门框与透明防爆观察窗 (Y = 16.8 .. 31.2px)
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    xMin, 28.5f * p, z0, xMax, 31.2f * p, z1,
                    0.88f, 0.91f, 0.95f, 1.0f, packedLight);

            float sideBorder = Math.min(2.2f * p, width * 0.28f);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    xMin, 16.8f * p, z0, xMin + sideBorder, 28.5f * p, z1,
                    0.88f, 0.91f, 0.95f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    xMax - sideBorder, 16.8f * p, z0, xMax, 28.5f * p, z1,
                    0.88f, 0.91f, 0.95f, 1.0f, packedLight);

            // 4. 门扇边缘黑色橡胶气密条 + 不锈钢拉手
            float edgeX0 = slideToNegX ? (xMax - 0.55f * p) : xMin;
            float edgeX1 = slideToNegX ? xMax : (xMin + 0.55f * p);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    edgeX0, 0.2f * p, z0 - 0.1f * p, edgeX1, 31.2f * p, z1 + 0.1f * p,
                    0.18f, 0.21f, 0.25f, 1.0f, packedLight);

            if (width > 3.5f * p) {
                float handleX = slideToNegX ? (xMax - 2.2f * p) : (xMin + 1.4f * p);
                ReactionFlaskRenderer.drawBox(poseStack, solid,
                        handleX, 12.2f * p, z0 - 0.55f * p,
                        handleX + 0.8f * p, 19.2f * p, z1 + 0.55f * p,
                        0.76f, 0.82f, 0.88f, 1.0f, packedLight);
            }
        }

        // 5. 顶部门框电动滑轨指示灯（开门绿灯 / 关门蓝红待机灯）
        float ledR = open ? 0.20f : 0.90f;
        float ledG = open ? 0.92f : 0.25f;
        float ledB = open ? 0.45f : 0.25f;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -1.6f * p, 31.3f * p, -1.9f * p,
                1.6f * p, 31.9f * p, 1.9f * p,
                ledR, ledG, ledB, 1.0f, 0x00F000F0);

        // 6. 最后单独获取透明观察窗玻璃缓冲，杜绝与 solid 缓冲互相污染
        if (width > 0.5f * p) {
            float sideBorder = Math.min(2.2f * p, width * 0.28f);
            if (width > sideBorder * 2.1f) {
                VertexConsumer glass = bufferSource.getBuffer(ModRenderTypes.glassNoDepth(ReactionFlaskRenderer.WHITE_TEX));
                ReactionFlaskRenderer.drawBox(poseStack, glass,
                        xMin + sideBorder, 17.0f * p, -0.45f * p,
                        xMax - sideBorder, 28.3f * p, 0.45f * p,
                        0.68f, 0.88f, 0.98f, 0.42f, packedLight);
            }
        }

        poseStack.popPose();
    }

    private static float facingToYaw(Direction facing) {
        return switch (facing) {
            case SOUTH -> 0.0f;
            case EAST -> 90.0f;
            case NORTH -> 180.0f;
            case WEST -> -90.0f;
            default -> 0.0f;
        };
    }
}
