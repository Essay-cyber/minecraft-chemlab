package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.GasCylinderBlock;
import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 2 格高高压气体钢瓶 3D 渲染器：
 * - 按气体种类自动渲染国标 GB/T 7144 瓶身主色 + 肩部醒目色环
 * - 含底部防倾底座环、圆柱瓶身、弧形瓶肩、黄铜截止阀手轮、双表头减压阀（高压表/低压表）与侧向宝塔气嘴
 */
public class GasCylinderRenderer implements BlockEntityRenderer<GasCylinderBlockEntity> {
    public GasCylinderRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(GasCylinderBlockEntity be) {
        return true;
    }

    @Override
    public void render(GasCylinderBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(GasCylinderBlock.FACING)
                ? state.getValue(GasCylinderBlock.FACING) : Direction.NORTH;

        String gas = be.getGasSmiles();
        int bodyRgb = GasChemistryHelper.getCylinderBodyColor(gas);
        int bandRgb = GasChemistryHelper.getCylinderBandColor(gas);
        float br = ((bodyRgb >> 16) & 0xFF) / 255.0f;
        float bg = ((bodyRgb >> 8) & 0xFF) / 255.0f;
        float bb = (bodyRgb & 0xFF) / 255.0f;

        float cr = ((bandRgb >> 16) & 0xFF) / 255.0f;
        float cg = ((bandRgb >> 8) & 0xFF) / 255.0f;
        float cb = (bandRgb & 0xFF) / 255.0f;

        float p = 1.0f / 16.0f;
        boolean open = be.isActivelySupplying();
        boolean onBench = state.hasProperty(GasCylinderBlock.ON_BENCH) && state.getValue(GasCylinderBlock.ON_BENCH);

        poseStack.pushPose();
        poseStack.translate(0.5, onBench ? -0.5 : 0.0, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));

        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));

        // 1. 底部厚重防倾钢底座环 (Y = 0..1.4px)
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -4.8f * p, 0.0f, -4.8f * p, 4.8f * p, 1.4f * p, 4.8f * p,
                0.20f, 0.23f, 0.27f, 1.0f, packedLight);

        // 2. 钢瓶圆柱主躯干（用正交八棱柱近似平滑钢瓶外观, Y = 1.4..21.2px）
        drawOctCylinder(poseStack, solid, 1.4f * p, 21.2f * p, 4.35f * p, br, bg, bb, packedLight);

        // 3. 防震橡胶护圈（中下与中上两条深黑橡胶防撞环）
        drawOctCylinder(poseStack, solid, 5.4f * p, 6.4f * p, 4.55f * p, 0.14f, 0.16f, 0.18f, packedLight);
        drawOctCylinder(poseStack, solid, 16.2f * p, 17.2f * p, 4.55f * p, 0.14f, 0.16f, 0.18f, packedLight);

        // 4. 国标气体色环（位于瓶身中上部最显眼位置 Y = 17.8..19.8px）
        drawOctCylinder(poseStack, solid, 17.8f * p, 19.8f * p, 4.46f * p, cr, cg, cb, packedLight);

        // 5. 瓶肩收口曲面（三阶圆弧渐收至瓶颈 Y = 21.2..24.6px）
        drawOctCylinder(poseStack, solid, 21.2f * p, 22.6f * p, 3.65f * p, br * 0.96f, bg * 0.96f, bb * 0.96f, packedLight);
        drawOctCylinder(poseStack, solid, 22.6f * p, 23.8f * p, 2.55f * p, br * 0.92f, bg * 0.92f, bb * 0.92f, packedLight);
        // 瓶颈丝扣金属箍环
        drawOctCylinder(poseStack, solid, 23.8f * p, 25.0f * p, 1.55f * p, 0.72f, 0.76f, 0.80f, packedLight);

        // 6. 黄铜主气阀与顶部防滑手轮 (Y = 25.0..29.2px)
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -0.95f * p, 25.0f * p, -0.95f * p, 0.95f * p, 27.8f * p, 0.95f * p,
                0.82f, 0.68f, 0.28f, 1.0f, packedLight);
        // 手轮转盘（开阀时轻微抬高 0.4px 并高亮指示）
        float wheelY = open ? 28.4f * p : 27.9f * p;
        float wr = open ? 0.22f : 0.76f;
        float wg = open ? 0.78f : 0.24f;
        float wb = open ? 0.42f : 0.24f;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -2.6f * p, wheelY, -0.65f * p, 2.6f * p, wheelY + 0.8f * p, 0.65f * p,
                wr, wg, wb, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -0.65f * p, wheelY, -2.6f * p, 0.65f * p, wheelY + 0.8f * p, 2.6f * p,
                wr, wg, wb, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -1.8f * p, wheelY - 0.1f * p, -1.8f * p, 1.8f * p, wheelY + 0.7f * p, 1.8f * p,
                0.24f, 0.27f, 0.31f, 1.0f, packedLight);

        // 7. 侧向减压阀总成（位于正面偏右，含双压力表表盘 + 减压调节旋钮 + 宝塔导气嘴）
        // 进气铜接头
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                0.8f * p, 25.7f * p, -0.7f * p, 3.6f * p, 27.1f * p, 0.7f * p,
                0.84f, 0.70f, 0.30f, 1.0f, packedLight);
        // 减压阀阀体（镀铬银灰）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.6f * p, 25.0f * p, -1.4f * p, 5.2f * p, 27.6f * p, 1.4f * p,
                0.78f, 0.82f, 0.86f, 1.0f, packedLight);
        // 黑色 T 型减压调节手把（朝正前方 +Z）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                3.4f * p, 25.8f * p, 1.4f * p, 4.4f * p, 26.8f * p, 2.8f * p,
                0.15f, 0.17f, 0.20f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.6f * p, 25.9f * p, 2.5f * p, 5.2f * p, 26.7f * p, 3.2f * p,
                0.18f, 0.21f, 0.25f, 1.0f, packedLight);

        // 左压力表（高压瓶压表）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                1.9f * p, 27.6f * p, -0.5f * p, 3.7f * p, 29.8f * p, 0.7f * p,
                0.22f, 0.25f, 0.29f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.15f * p, 27.9f * p, 0.7f * p, 3.45f * p, 29.5f * p, 0.85f * p,
                0.95f, 0.97f, 0.98f, 1.0f, 0x00F000F0);
        // 瓶压指针
        float pRatio = (float) Math.min(1.0, be.getGasMoles() / 100.0);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.68f * p, 28.6f * p, 0.86f * p, (2.68f + 0.6f * pRatio) * p, 28.85f * p, 0.95f * p,
                0.85f, 0.18f, 0.18f, 1.0f, 0x00F000F0);

        // 右压力表（低压输出表）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                4.1f * p, 27.6f * p, -0.5f * p, 5.9f * p, 29.8f * p, 0.7f * p,
                0.22f, 0.25f, 0.29f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                4.35f * p, 27.9f * p, 0.7f * p, 5.65f * p, 29.5f * p, 0.85f * p,
                open ? 0.88f : 0.94f, open ? 0.99f : 0.96f, open ? 0.92f : 0.97f, 1.0f, 0x00F000F0);

        // 8. 侧向宝塔导气出口嘴（供厚壁橡胶管连接）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                5.2f * p, 25.85f * p, -0.55f * p, 7.1f * p, 26.75f * p, 0.55f * p,
                0.86f, 0.72f, 0.30f, 1.0f, packedLight);

        // 正面气体状态微指示灯（位于防撞环上方居中）
        float lr = open ? 0.20f : (be.hasGas() ? 0.94f : 0.45f);
        float lg = open ? 0.96f : (be.hasGas() ? 0.75f : 0.48f);
        float lb = open ? 0.48f : (be.hasGas() ? 0.22f : 0.52f);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                -0.8f * p, 14.2f * p, 4.35f * p, 0.8f * p, 15.2f * p, 4.55f * p,
                lr, lg, lb, 1.0f, 0x00F000F0);

        poseStack.popPose();
    }

    private static void drawOctCylinder(PoseStack poseStack, VertexConsumer vc,
                                        float y0, float y1, float radius,
                                        float r, float g, float b, int light) {
        float c = radius * 0.72f;
        ReactionFlaskRenderer.drawBox(poseStack, vc,
                -radius, y0, -c, radius, y1, c, r, g, b, 1.0f, light);
        ReactionFlaskRenderer.drawBox(poseStack, vc,
                -c, y0, -radius, c, y1, radius, r * 0.96f, g * 0.96f, b * 0.96f, 1.0f, light);
    }
}
