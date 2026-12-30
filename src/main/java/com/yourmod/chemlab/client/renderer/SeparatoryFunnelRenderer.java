package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yourmod.chemlab.block.SeparatoryFunnelBlock;
import com.yourmod.chemlab.block.entity.SeparatoryFunnelBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 梨形分液漏斗 3D 双层液面渲染器：
 * 真实呈现液-液萃取后的上下两相不同颜色液体及清晰分界面
 */
public class SeparatoryFunnelRenderer implements BlockEntityRenderer<SeparatoryFunnelBlockEntity> {
    public SeparatoryFunnelRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(SeparatoryFunnelBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        double total = be.getTotalMoles();
        if (total <= Mixture.EPSILON_MOLES) return;

        float p = 1.0f / 16.0f;
        BlockState state = be.getBlockState();
        float yShift = (state.hasProperty(SeparatoryFunnelBlock.ON_BENCH)
                && state.getValue(SeparatoryFunnelBlock.ON_BENCH)) ? -0.5f : 0.0f;
        float baseY = 6.2f * p + yShift;
        float maxH = 5.6f * p;
        float fill = (float) Math.max(0.20, Math.min(0.92, total / 4.0));
        float totalH = maxH * fill;

        double lowerM = be.getLowerPhase().getTotalMoles();
        float lowerH = totalH * (float) (lowerM / total);
        float upperH = totalH - lowerH;

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));

        // 下层相（略收窄贴合梨形下部）
        if (lowerH > 0.002f) {
            int rgb = be.getLowerColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            ReactionFlaskRenderer.drawBox(poseStack, vc,
                    5.6f * p, baseY, 5.6f * p,
                    10.4f * p, baseY + lowerH, 10.4f * p,
                    r, g, b, 0.78f, packedLight);
        }

        // 上层相（浮在下层相之上，贴合梨形宽腹）
        if (upperH > 0.002f) {
            int rgb = be.getUpperColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            ReactionFlaskRenderer.drawBox(poseStack, vc,
                    5.2f * p, baseY + lowerH + 0.05f * p, 5.2f * p,
                    10.8f * p, baseY + lowerH + upperH, 10.8f * p,
                    r, g, b, 0.76f, packedLight);
        }
    }
}
