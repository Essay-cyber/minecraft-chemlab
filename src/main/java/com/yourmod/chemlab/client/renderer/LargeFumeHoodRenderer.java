package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.LargeFumeHoodBlock;
import com.yourmod.chemlab.block.entity.LargeFumeHoodBlockEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 2×5×4 大型实验室通风橱 3D 渲染器：
 * - 精准绘制 5 格宽 × 2 格深 × 4 格高的防腐蚀侧壁、导流背板、LED 照明灯带与顶部状态灯
 * - 正面 5 格宽钢化防爆玻璃视窗支持 3 档平滑升降（采用无深度写入玻璃层，透过玻璃可 100% 清晰看到橱内全部烧瓶与仪器）
 */
public class LargeFumeHoodRenderer implements BlockEntityRenderer<LargeFumeHoodBlockEntity> {
    public LargeFumeHoodRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(LargeFumeHoodBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    @Override
    public void render(LargeFumeHoodBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(LargeFumeHoodBlock.FACING)
                ? state.getValue(LargeFumeHoodBlock.FACING) : Direction.NORTH;

        float p = 1.0f / 16.0f;
        float sash = be.getInterpolatedSash(partialTick); // 0=全开升顶, 0.52=半开, 1.0=全关

        poseStack.pushPose();
        poseStack.translate(0.5, 0.0, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));

        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));

        // 局部空间范围：5×2×4 为 X ∈ [-2.5, +2.5]；10×2×4 为 X ∈ [-4.5, +5.5]
        boolean extraLarge = be.isExtraLarge();
        float leftX = extraLarge ? -4.5f : -2.5f;
        float rightX = extraLarge ? 5.5f : 2.5f;
        float centerX = extraLarge ? 0.5f : 0.0f;
        float backZ = -1.5f;
        float frontZ = 0.5f;
        float benchY = 0.5f;
        float hoodBottomY = 3.25f;

        // 1. 左右防腐蚀双侧壁 + 铝合金防爆滑轨立柱
        float wallThick = 2.2f * p;
        // 左侧壁
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, benchY, backZ, leftX + wallThick, hoodBottomY, frontZ - 2.0f * p,
                0.86f, 0.90f, 0.94f, 1.0f, packedLight);
        // 右侧壁
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                rightX - wallThick, benchY, backZ, rightX, hoodBottomY, frontZ - 2.0f * p,
                0.86f, 0.90f, 0.94f, 1.0f, packedLight);
        // 左右前缘深蓝灰立柱（内嵌升降玻璃滑轨）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, benchY, frontZ - 2.4f * p, leftX + 2.8f * p, hoodBottomY, frontZ,
                0.15f, 0.34f, 0.56f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                rightX - 2.8f * p, benchY, frontZ - 2.4f * p, rightX, hoodBottomY, frontZ,
                0.15f, 0.34f, 0.56f, 1.0f, packedLight);
        // 左右防爆观察小侧窗装饰条
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX - 0.04f * p, 1.55f, backZ + 0.25f, leftX + wallThick + 0.04f * p, 1.72f, frontZ - 0.25f,
                0.18f, 0.42f, 0.68f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                rightX - wallThick - 0.04f * p, 1.55f, backZ + 0.25f, rightX + 0.04f * p, 1.72f, frontZ - 0.25f,
                0.18f, 0.42f, 0.68f, 1.0f, packedLight);

        // 2. 后背耐酸碱陶瓷背板 + 三层抽风导流格栅 (Baffle)
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + wallThick, benchY, backZ, rightX - wallThick, hoodBottomY, backZ + 1.8f * p,
                0.82f, 0.86f, 0.91f, 1.0f, packedLight);
        // 内部悬浮式导流板（上下留抽风缝隙，复刻真实实验室通风橱后导流结构）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.25f, benchY + 0.28f, backZ + 2.4f * p,
                rightX - 0.25f, hoodBottomY - 0.32f, backZ + 3.2f * p,
                0.90f, 0.93f, 0.96f, 1.0f, packedLight);
        // 三条水平深色抽风导流条
        for (float by : new float[]{benchY + 0.14f, 1.85f, hoodBottomY - 0.18f}) {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    leftX + 0.32f, by, backZ + 1.8f * p,
                    rightX - 0.32f, by + 1.2f * p, backZ + 2.45f * p,
                    0.20f, 0.26f, 0.34f, 1.0f, packedLight);
        }

        // 3. 顶部双条防爆 LED 照明灯带（位于操作腔天花板下方，随尺寸全宽延伸）
        int ledLight = be.isLightOn() ? 0x00F000F0 : packedLight;
        float lr = be.isLightOn() ? 0.96f : 0.56f;
        float lg = be.isLightOn() ? 0.99f : 0.62f;
        float lb = be.isLightOn() ? 1.00f : 0.68f;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.5f, hoodBottomY - 0.6f * p, -0.85f,
                rightX - 0.5f, hoodBottomY, -0.65f,
                lr, lg, lb, 1.0f, ledLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.5f, hoodBottomY - 0.6f * p, -0.15f,
                rightX - 0.5f, hoodBottomY, 0.05f,
                lr, lg, lb, 1.0f, ledLight);

        // 4. 顶罩正前方面板：工业蓝饰条 + 排风运行绿/红状态指示灯 + 控制微面板
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.08f, 3.28f, frontZ - 0.2f * p,
                rightX - 0.08f, 3.44f, frontZ + 0.25f * p,
                0.14f, 0.36f, 0.62f, 1.0f, packedLight);
        // 中央黑底液晶控制盒
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                centerX - 0.65f, 3.48f, frontZ - 0.1f * p,
                centerX + 0.65f, 3.88f, frontZ + 0.35f * p,
                0.12f, 0.16f, 0.22f, 1.0f, packedLight);
        // 排风状态 LED（连通且风机运行=亮翠绿；连管但停机=亮琥珀黄；未接风扇=暗红）
        float sr = be.isExhaustActive() ? 0.18f : (be.isFanConnected() ? 0.95f : 0.92f);
        float sg = be.isExhaustActive() ? 0.96f : (be.isFanConnected() ? 0.72f : 0.24f);
        float sb = be.isExhaustActive() ? 0.45f : (be.isFanConnected() ? 0.18f : 0.24f);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                centerX - 0.52f, 3.58f, frontZ + 0.35f * p,
                centerX - 0.18f, 3.78f, frontZ + 0.48f * p,
                sr, sg, sb, 1.0f, 0x00F000F0);
        // 照明状态指示灯（青蓝）
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                centerX + 0.18f, 3.58f, frontZ + 0.35f * p,
                centerX + 0.52f, 3.78f, frontZ + 0.48f * p,
                be.isLightOn() ? 0.30f : 0.25f,
                be.isLightOn() ? 0.85f : 0.30f,
                be.isLightOn() ? 1.00f : 0.35f,
                1.0f, be.isLightOn() ? 0x00F000F0 : packedLight);

        // 10×2×4 双工位额外风口运行指示灯（分别对应左工位 x=-2.0 与右工位 x=+3.0）
        if (extraLarge) {
            for (float sx : new float[]{-2.0f, 3.0f}) {
                ReactionFlaskRenderer.drawBox(poseStack, solid,
                        sx - 0.34f, 3.55f, frontZ - 0.05f * p,
                        sx + 0.34f, 3.79f, frontZ + 0.28f * p,
                        0.12f, 0.16f, 0.22f, 1.0f, packedLight);
                ReactionFlaskRenderer.drawBox(poseStack, solid,
                        sx - 0.22f, 3.61f, frontZ + 0.28f * p,
                        sx + 0.22f, 3.73f, frontZ + 0.40f * p,
                        sr, sg, sb, 1.0f, 0x00F000F0);
            }
        }

        // 5. 正面超宽可平滑升降钢化防爆玻璃视窗 (Sash)
        // sash=0 -> 下沿在 Y=2.92 (全开); sash=0.52 -> 下沿在 Y=1.70 (半开工作位); sash=1.0 -> 下沿在 Y=0.56 (全关贴台)
        float glassBottomY = 2.92f - sash * (2.92f - 0.56f);
        float glassTopY = hoodBottomY;
        float gx0 = leftX + 2.8f * p;
        float gx1 = rightX - 2.8f * p;
        float gz0 = frontZ - 1.55f * p;
        float gz1 = frontZ - 0.95f * p;

        // 下沿全宽不锈钢拉手横梁 + 黑色气密防撞胶条
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                gx0, glassBottomY - 0.6f * p, gz0 - 0.25f * p,
                gx1, glassBottomY + 0.7f * p, gz1 + 0.25f * p,
                0.76f, 0.82f, 0.88f, 1.0f, packedLight);
        // 不锈钢外凸拉手握把（5×2×4 单居中，10×2×4 左右双工位双拉手）
        if (extraLarge) {
            for (float hx : new float[]{-2.0f, 3.0f}) {
                ReactionFlaskRenderer.drawBox(poseStack, solid,
                        hx - 0.55f, glassBottomY - 0.1f * p, gz1 + 0.25f * p,
                        hx + 0.55f, glassBottomY + 0.6f * p, gz1 + 1.15f * p,
                        0.86f, 0.90f, 0.94f, 1.0f, packedLight);
            }
        } else {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    -0.55f, glassBottomY - 0.1f * p, gz1 + 0.25f * p,
                    0.55f, glassBottomY + 0.6f * p, gz1 + 1.15f * p,
                    0.86f, 0.90f, 0.94f, 1.0f, packedLight);
        }
        // 左右玻璃镶边竖框
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                gx0, glassBottomY + 0.7f * p, gz0,
                gx0 + 0.7f * p, glassTopY, gz1,
                0.68f, 0.75f, 0.82f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                gx1 - 0.7f * p, glassBottomY + 0.7f * p, gz0,
                gx1, glassTopY, gz1,
                0.68f, 0.75f, 0.82f, 1.0f, packedLight);
        // 10×2×4 双工位细不锈钢玻璃中挺
        if (extraLarge) {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    centerX - 0.45f * p, glassBottomY + 0.7f * p, gz0,
                    centerX + 0.45f * p, glassTopY, gz1,
                    0.68f, 0.75f, 0.82f, 1.0f, packedLight);
        }

        // 透明防爆玻璃本体（使用无深度写入 RenderType，保证透过玻璃 100% 清晰看到橱内全部仪器与液体！）
        if (glassTopY - (glassBottomY + 0.7f * p) > 0.05f) {
            VertexConsumer glass = bufferSource.getBuffer(ModRenderTypes.glassNoDepth(ReactionFlaskRenderer.WHITE_TEX));
            ReactionFlaskRenderer.drawBox(poseStack, glass,
                    gx0 + 0.7f * p, glassBottomY + 0.7f * p, gz0 + 0.12f * p,
                    gx1 - 0.7f * p, glassTopY, gz1 - 0.12f * p,
                    0.70f, 0.90f, 0.98f, 0.28f, packedLight);
        }

        poseStack.popPose();
    }
}
