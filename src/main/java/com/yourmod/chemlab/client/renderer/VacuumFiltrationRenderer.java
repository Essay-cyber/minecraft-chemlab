package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yourmod.chemlab.block.VacuumFiltrationBlock;
import com.yourmod.chemlab.block.entity.VacuumFiltrationBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 布氏漏斗减压抽滤装置 3D 动态渲染器：
 * - 上部布氏漏斗滤纸上的结晶固态滤饼 + 待抽滤浆液面
 * - 下部锥形抽滤瓶内实时混色滤液（母液）
 * - 侧支抽气嘴连向循环水真空泵的 3D 垂挂真空胶皮管
 */
public class VacuumFiltrationRenderer implements BlockEntityRenderer<VacuumFiltrationBlockEntity> {
    public VacuumFiltrationRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(VacuumFiltrationBlockEntity be) {
        return be.hasVacuumTubing();
    }

    @Override
    public void render(VacuumFiltrationBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        float p = 1.0f / 16.0f;
        BlockState state = be.getBlockState();
        float yShift = (state.hasProperty(VacuumFiltrationBlock.ON_BENCH)
                && state.getValue(VacuumFiltrationBlock.ON_BENCH)) ? -0.5f : 0.0f;

        // 1. 瓷质布氏漏斗内固态滤饼（实心晶体层）
        double cakeMol = be.getFilterCake().getTotalMoles();
        float cakeHeight = 0f;
        if (cakeMol > Mixture.EPSILON_MOLES) {
            cakeHeight = (float) Math.max(0.45, Math.min(2.2, 0.45 + cakeMol * 0.85)) * p;
            int rgb = be.getCakeColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    5.2f * p, 11.4f * p + yShift, 5.2f * p,
                    10.8f * p, 11.4f * p + yShift + cakeHeight, 10.8f * p,
                    r, g, b, 1.0f, packedLight);
        }

        // 2. 布氏漏斗内待抽滤悬浊液（紧贴滤饼顶面之上绘制，避免与滤饼内部交错闪烁）
        double slurryMol = be.getSlurry().getTotalMoles();
        if (slurryMol > Mixture.EPSILON_MOLES) {
            float sh = (float) Math.max(0.45, Math.min(2.6, slurryMol * 1.1)) * p;
            float slurryBottom = 11.44f * p + cakeHeight;
            float slurryTop = Math.min(15.1f * p, slurryBottom + sh);
            if (slurryTop > slurryBottom + 0.05f * p) {
                int rgb = be.getSlurryColor();
                float r = ((rgb >> 16) & 0xFF) / 255.0f;
                float g = ((rgb >> 8) & 0xFF) / 255.0f;
                float b = (rgb & 0xFF) / 255.0f;
                VertexConsumer trans = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
                ReactionFlaskRenderer.drawBox(poseStack, trans,
                        5.2f * p, slurryBottom + yShift, 5.2f * p,
                        10.8f * p, slurryTop + yShift, 10.8f * p,
                        r, g, b, 0.78f, packedLight);
            }
        }

        // 3. 下部抽滤瓶清澈滤液
        double filMol = be.getFiltrate().getTotalMoles();
        if (filMol > Mixture.EPSILON_MOLES) {
            float fill = (float) Math.max(0.16, Math.min(0.88, filMol / 4.0));
            float fh = 5.2f * p * fill;
            int rgb = be.getFiltrateColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            VertexConsumer trans = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, trans,
                    4.2f * p, 0.8f * p + yShift, 4.2f * p,
                    11.8f * p, 0.8f * p + yShift + fh, 11.8f * p,
                    r, g, b, 0.72f, packedLight);
        }

        // 4. 侧支抽气嘴连向真空泵的 3D 垂挂真空胶皮管
        if (be.hasVacuumTubing()) {
            Direction facing = state.hasProperty(VacuumFiltrationBlock.FACING)
                    ? state.getValue(VacuumFiltrationBlock.FACING) : Direction.NORTH;
            Direction nozzleDir = facing.getClockWise();
            float sx = 0.5f + nozzleDir.getStepX() * (4.2f * p);
            float sz = 0.5f + nozzleDir.getStepZ() * (4.2f * p);
            TubingRenderHelper.renderVacuumTube(poseStack, bufferSource,
                    be.getBlockPos(), sx, 7.2f * p + yShift, sz,
                    be.getVacuumPumpPos(), be.isUnderVacuum(), packedLight);
        }
    }
}
