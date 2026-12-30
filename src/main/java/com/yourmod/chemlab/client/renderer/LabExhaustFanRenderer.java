package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.LabExhaustFanBlock;
import com.yourmod.chemlab.block.entity.LabExhaustFanBlockEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 实验室防爆排风风扇 3D 旋转叶片渲染器：
 * 运行时 6 片金属工业风叶高速平滑旋转，停机时静止。
 */
public class LabExhaustFanRenderer implements BlockEntityRenderer<LabExhaustFanBlockEntity> {
    public LabExhaustFanRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(LabExhaustFanBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(LabExhaustFanBlock.FACING)
                ? state.getValue(LabExhaustFanBlock.FACING) : Direction.NORTH;

        float p = 1.0f / 16.0f;
        poseStack.pushPose();
        poseStack.translate(0.5, 0.5, 0.5);
        applyFacingRotation(poseStack, facing);

        // 移动到出风口前侧叶轮腔 (+Z 为出风方向)
        poseStack.translate(0.0, 0.0, 4.6f * p);

        if (be.isRunning()) {
            long gt = be.getLevel() != null ? be.getLevel().getGameTime() : 0L;
            float angle = ((gt + partialTick) * 28.0f) % 360.0f;
            poseStack.mulPose(Axis.ZP.rotationDegrees(angle));
        }

        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
        // 中央轮毂
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -1.3f * p, -1.3f * p, -0.7f * p,
                1.3f * p, 1.3f * p, 0.7f * p,
                0.24f, 0.30f, 0.38f, 1.0f, packedLight);
        // 6 片铝合金风叶
        for (int i = 0; i < 6; i++) {
            poseStack.pushPose();
            poseStack.mulPose(Axis.ZP.rotationDegrees(i * 60.0f));
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    -0.75f * p, 1.1f * p, -0.35f * p,
                    0.75f * p, 5.1f * p, 0.35f * p,
                    0.76f, 0.82f, 0.88f, 1.0f, packedLight);
            poseStack.popPose();
        }

        poseStack.popPose();
    }

    private static void applyFacingRotation(PoseStack poseStack, Direction facing) {
        switch (facing) {
            case SOUTH -> {}
            case NORTH -> poseStack.mulPose(Axis.YP.rotationDegrees(180.0f));
            case EAST -> poseStack.mulPose(Axis.YP.rotationDegrees(90.0f));
            case WEST -> poseStack.mulPose(Axis.YP.rotationDegrees(-90.0f));
            case UP -> poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f));
            case DOWN -> poseStack.mulPose(Axis.XP.rotationDegrees(90.0f));
        }
    }
}
