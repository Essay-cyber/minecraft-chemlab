package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yourmod.chemlab.block.VacuumTrapBlock;
import com.yourmod.chemlab.block.entity.VacuumTrapBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 减压冷阱缓冲瓶渲染器：渲染冷阱内捕集液高度及接上游真空泵的 3D 真空胶皮管
 */
public class VacuumTrapRenderer implements BlockEntityRenderer<VacuumTrapBlockEntity> {
    public VacuumTrapRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    @Override
    public boolean shouldRenderOffScreen(VacuumTrapBlockEntity be) {
        return be.getVacuumPumpPos() != null;
    }

    @Override
    public void render(VacuumTrapBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        boolean low = state.hasProperty(VacuumTrapBlock.ON_BENCH) && state.getValue(VacuumTrapBlock.ON_BENCH);
        Direction facing = state.hasProperty(VacuumTrapBlock.FACING)
                ? state.getValue(VacuumTrapBlock.FACING) : Direction.NORTH;
        float yShift = low ? -0.5f : 0.0f;
        float p = 1.0f / 16.0f;

        double trapped = be.getTrappedVapor().getTotalMoles();
        if (trapped > Mixture.EPSILON_MOLES) {
            float fill = (float) Math.max(0.15, Math.min(0.90, trapped / 2.5));
            int rgb = be.getCachedLiquidColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, vc,
                    5.7f * p, 2.2f * p + yShift, 5.7f * p,
                    10.3f * p, (2.2f + 5.8f * fill) * p + yShift, 10.3f * p,
                    r, g, b, 0.78f, packedLight);
        }

        if (be.getVacuumPumpPos() != null) {
            float[] vacXZ = ReactionFlaskRenderer.rotateLocalXZNorthBase(12.2f * p, 8.0f * p, facing);
            TubingRenderHelper.renderVacuumTube(poseStack, bufferSource,
                    be.getBlockPos(), vacXZ[0], 12.6f * p + yShift, vacXZ[1],
                    be.getVacuumPumpPos(), be.isRunning(), packedLight);
        }
    }
}
