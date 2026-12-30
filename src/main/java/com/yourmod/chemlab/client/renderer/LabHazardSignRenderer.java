package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.LabHazardSignBlock;
import com.yourmod.chemlab.block.entity.LabHazardSignBlockEntity;
import com.yourmod.chemlab.core.model.HazardSignType;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 贴墙式实验室国标警示标志牌 3D 渲染器：
 * 在亚克力挂牌正面高清渲染 64×64 国标危险符号 + 中文规范标识名称
 */
public class LabHazardSignRenderer implements BlockEntityRenderer<LabHazardSignBlockEntity> {
    private final Font font;

    public LabHazardSignRenderer(BlockEntityRendererProvider.Context ctx) {
        this.font = ctx.getFont();
    }

    @Override
    public void render(LabHazardSignBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(LabHazardSignBlock.FACING)
                ? state.getValue(LabHazardSignBlock.FACING) : Direction.NORTH;
        HazardSignType sign = be.getSignType();

        poseStack.pushPose();
        poseStack.translate(0.5, 0.5, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(facingToYaw(facing)));
        // 紧贴在亚克力挂牌（厚度 1.0px）正前方 1.06px 处，零 Z-fighting
        poseStack.translate(0.0, 0.0, -0.5 + 1.06f / 16.0f);

        // 1. 高清 64x64 警示图标贴图
        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityCutoutNoCull(sign.getTexture()));
        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();
        float halfW = 0.27f;
        float topY = 0.33f;
        float botY = -0.21f;
        vc.vertex(pose, -halfW, topY, 0).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(normal, 0, 0, 1).endVertex();
        vc.vertex(pose, -halfW, botY, 0).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(normal, 0, 0, 1).endVertex();
        vc.vertex(pose, halfW, botY, 0).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(normal, 0, 0, 1).endVertex();
        vc.vertex(pose, halfW, topY, 0).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(normal, 0, 0, 1).endVertex();

        // 2. 下方规范中文名称
        poseStack.pushPose();
        poseStack.translate(0.0, -0.265f, 0.002f);
        float textScale = 0.0095f;
        poseStack.scale(textScale, -textScale, textScale);
        String name = sign.getNameZh();
        float tw = font.width(name);
        font.drawInBatch(name, -tw * 0.5f, 0, 0x1A222C, false,
                poseStack.last().pose(), bufferSource, Font.DisplayMode.NORMAL, 0, packedLight);
        poseStack.popPose();

        poseStack.popPose();
    }

    public static float facingToYaw(Direction facing) {
        return switch (facing) {
            case SOUTH -> 0.0f;
            case EAST -> 90.0f;
            case NORTH -> 180.0f;
            case WEST -> -90.0f;
            default -> 0.0f;
        };
    }
}
