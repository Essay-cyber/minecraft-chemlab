package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.RotaryEvaporatorBlock;
import com.yourmod.chemlab.block.entity.RotaryEvaporatorBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 旋转蒸发仪 3D 动态渲染器：
 * - 左侧 40° 倾斜并实时旋转的圆底蒸发瓶 + 瓶内彩色浓缩液
 * - 右侧下方透明圆底接收瓶 + 冷凝回收溶剂实时液面
 * - 顶部蛇形冷凝柱冷却水状态效 + 双 3D 垂挂胶皮管（真空管 + 冷凝水管）
 */
public class RotaryEvaporatorRenderer implements BlockEntityRenderer<RotaryEvaporatorBlockEntity> {
    public RotaryEvaporatorRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(RotaryEvaporatorBlockEntity be) {
        return be.hasVacuumTubing() || be.hasCoolingTubing();
    }

    @Override
    public void render(RotaryEvaporatorBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        float p = 1.0f / 16.0f;
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(RotaryEvaporatorBlock.FACING)
                ? state.getValue(RotaryEvaporatorBlock.FACING) : Direction.NORTH;
        float yShift = (state.hasProperty(RotaryEvaporatorBlock.ON_BENCH)
                && state.getValue(RotaryEvaporatorBlock.ON_BENCH)) ? -0.5f : 0.0f;

        // 按方块朝向旋转局部坐标系绘制内部旋转蒸发瓶与接收瓶
        poseStack.pushPose();
        poseStack.translate(0.5, yShift, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(facingToYaw(facing)));
        poseStack.translate(-0.5, 0.0, -0.5);

        // 1. 倾斜 38° 实时旋转的圆底蒸发瓶（先画 solid 磨口，再画 translucent 液体与玻璃，避免共享 Buffer 污染）
        poseStack.pushPose();
        poseStack.translate(4.6f * p, 6.6f * p, 8.0f * p);
        poseStack.mulPose(Axis.ZP.rotationDegrees(-38.0f));
        if (be.isRotating()) {
            long gt = be.getLevel() != null ? be.getLevel().getGameTime() : 0L;
            float speed = Math.max(40, be.getRotationRpm()) / 40.0f;
            float spin = ((gt + partialTick) * 6.5f * speed) % 360.0f;
            poseStack.mulPose(Axis.YP.rotationDegrees(spin));
        }

        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -0.8f * p, 2.0f * p, -0.8f * p,
                0.8f * p, 3.6f * p, 0.8f * p,
                0.88f, 0.93f, 0.98f, 1.0f, packedLight);

        VertexConsumer glass = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
        double eMol = be.getEvapMixture().getTotalMoles();
        if (eMol > Mixture.EPSILON_MOLES) {
            float fill = (float) Math.max(0.22, Math.min(0.86, eMol / 3.5));
            float lh = 3.4f * p * fill;
            int rgb = be.getEvapColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            ReactionFlaskRenderer.drawBox(poseStack, glass,
                    -1.7f * p, -1.8f * p, -1.7f * p,
                    1.7f * p, -1.8f * p + lh, 1.7f * p,
                    r, g, b, 0.80f, packedLight);
        }

        ReactionFlaskRenderer.drawBox(poseStack, glass,
                -2.0f * p, -2.0f * p, -2.0f * p,
                2.0f * p, 2.0f * p, 2.0f * p,
                0.80f, 0.94f, 1.0f, 0.36f, packedLight);
        poseStack.popPose();

        // 2. 右侧下方圆底接收瓶内冷凝回收溶剂
        double rMol = be.getReceivingMixture().getTotalMoles();
        if (rMol > Mixture.EPSILON_MOLES) {
            float fill = (float) Math.max(0.18, Math.min(0.88, rMol / 3.5));
            float rh = 3.2f * p * fill;
            int rgb = be.getReceivingColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            ReactionFlaskRenderer.drawBox(poseStack, glass,
                    10.2f * p, 3.0f * p, 6.2f * p,
                    13.8f * p, 3.0f * p + rh, 9.8f * p,
                    r, g, b, 0.78f, packedLight);
        }

        // 3. 通冷凝水时蛇形冷凝柱内部冰蓝流动光晕
        if (be.hasCoolingWater()) {
            ReactionFlaskRenderer.drawBox(poseStack, glass,
                    10.8f * p, 9.2f * p, 6.8f * p,
                    13.2f * p, 15.2f * p, 9.2f * p,
                    0.32f, 0.82f, 1.0f, 0.35f, packedLight);
        }

        poseStack.popPose();

        // 4. 世界空间 3D 垂挂双胶皮管（顶部真空接口 + 冷凝柱冷却水嘴）
        if (be.hasVacuumTubing()) {
            TubingRenderHelper.renderVacuumTube(poseStack, bufferSource,
                    be.getBlockPos(), 0.5f, 15.2f * p + yShift, 0.5f,
                    be.getVacuumPumpPos(), be.isUnderVacuum(), packedLight);
        }
        if (be.hasCoolingTubing()) {
            Direction side = facing.getClockWise();
            float wx = 0.5f + side.getStepX() * (3.5f * p);
            float wz = 0.5f + side.getStepZ() * (3.5f * p);
            TubingRenderHelper.renderCoolingWaterTube(poseStack, bufferSource,
                    be.getBlockPos(), wx, 11.5f * p + yShift, wz,
                    be.getCoolingWaterPos(), be.hasCoolingWater(), packedLight);
        }
    }

    private static float facingToYaw(Direction facing) {
        return switch (facing) {
            case SOUTH -> 180.0f;
            case WEST -> 90.0f;
            case EAST -> -90.0f;
            default -> 0.0f;
        };
    }
}
