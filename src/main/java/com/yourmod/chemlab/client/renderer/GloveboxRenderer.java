package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.GloveboxBlock;
import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 5×2×3.4 无水无氧手套箱高精度 3D 渲染器（DELOP GBOX-12 实验室工业造型，人体工学半砖台面高度）：
 * - 左侧 3 格 (X ∈ [-2.5, +0.5])：
 *   - 下部 (Y ∈ [0, 0.50])：半砖高度不锈钢主操作台（与实验台/大型通风橱完美齐平）+ 矮脚轮支架 + 前方脚踏开关
 *   - 中部 (Y ∈ [0.50, 2.75])：304 拉丝不锈钢内胆 + 后背双层搁板 + 胸前自然高度双黑色丁基长臂手套 + 防爆全景视窗
 *   - 顶部 (Y ∈ [2.75, 3.38])：斜眉面板 + 蓝色工业铭牌饰条 + 防爆 LED 顶灯（不顶 4 格实验室天花板）
 * - 右侧 2 格 (X ∈ [+0.5, +2.5])：
 *   - 下部 (Y ∈ [0, 1.32])：独立式气体净化机柜（万向轮、前检修门、门把、红急停钮）
 *   - 中部 (Y ∈ [1.32, 2.25])：大圆柱真空过渡舱（真空表、十字手轮、气弹簧立柱）+ 前侧小过渡舱
 *   - 上部 (Y ∈ [2.15, 2.84])：平视高度悬挂式 PLC 工业触摸屏控制箱
 */
public class GloveboxRenderer implements BlockEntityRenderer<GloveboxBlockEntity> {
    public GloveboxRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(GloveboxBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    @Override
    public void render(GloveboxBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(GloveboxBlock.FACING)
                ? state.getValue(GloveboxBlock.FACING) : Direction.NORTH;

        float p = 1.0f / 16.0f;
        boolean large = be.isLargeGlovebox();
        boolean ready = be.isInertReady();
        boolean purifier = be.isPurifierOn();
        boolean lightOn = be.isLightOn();

        poseStack.pushPose();
        poseStack.translate(0.5, 0.0, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));

        // 【第 1 阶段】仅获取 entitySolid，绘制全部不透明金属/不锈钢/橡胶/PLC 实体
        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));

        float leftX = large ? -4.5f : -2.5f;
        float splitX = large ? 3.5f : 0.5f;
        float rightX = large ? 5.5f : 2.5f;
        float rightShift = splitX - 0.5f; // 标准版 0.0f，大型 10×2×4 版 +3.0f
        float backZ = -1.5f;
        float frontZ = 0.5f;
        float benchTopY = 0.50f;    // 与实验台、大型通风橱完全齐平的半砖高度！
        float chamberTopY = 2.75f;  // 2.25 格净空，放三颈烧瓶+冷凝管毫不压抑
        float roofTopY = 3.38f;     // 总高 3.38 格，与 4 格实验室吊顶保留舒展空隙

        // ==================== 1. 左侧底部矮钢架、万向脚轮、底托与脚踏开关 (Y = 0 .. 0.50) ====================
        float legW = 2.0f * p;
        float wheelH = 1.8f * p;
        float[][] legCoords = large
                ? new float[][]{
                {leftX + 0.08f, backZ + 0.08f},
                {leftX + 0.08f, frontZ - 0.08f - legW},
                {-0.5f - legW * 0.5f, backZ + 0.08f},
                {-0.5f - legW * 0.5f, frontZ - 0.08f - legW},
                {splitX - 0.08f - legW, backZ + 0.08f},
                {splitX - 0.08f - legW, frontZ - 0.08f - legW}
        }
                : new float[][]{
                {leftX + 0.08f, backZ + 0.08f},
                {leftX + 0.08f, frontZ - 0.08f - legW},
                {splitX - 0.08f - legW, backZ + 0.08f},
                {splitX - 0.08f - legW, frontZ - 0.08f - legW}
        };
        for (float[] lc : legCoords) {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    lc[0] + 0.2f * p, 0.0f, lc[1] + 0.2f * p,
                    lc[0] + legW - 0.2f * p, wheelH, lc[1] + legW - 0.2f * p,
                    0.16f, 0.18f, 0.21f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    lc[0], wheelH, lc[1],
                    lc[0] + legW, benchTopY - 0.12f, lc[1] + legW,
                    0.82f, 0.85f, 0.88f, 1.0f, packedLight);
        }
        // 底层拉杆与不锈钢半砖主操作台底板 (Y = 0.36 .. 0.50)
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.08f, 0.12f, backZ + 0.08f,
                splitX - 0.08f, 0.18f, frontZ - 0.08f,
                0.76f, 0.80f, 0.84f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, benchTopY - 0.14f, backZ,
                splitX, benchTopY, frontZ,
                0.86f, 0.89f, 0.92f, 1.0f, packedLight);
        // 地面脚踏压力控制开关（标准版 1 个，大型双工位版左右各 1 个）
        float[] pedalCentersX = large ? new float[]{-2.50f, 1.50f} : new float[]{-1.10f};
        for (float px : pedalCentersX) {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    px - 0.25f, 0.0f, frontZ - 0.10f,
                    px + 0.25f, 1.4f * p, frontZ + 0.24f,
                    0.56f, 0.60f, 0.65f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    px - 0.18f, 1.4f * p, frontZ - 0.02f,
                    px + 0.18f, 2.0f * p, frontZ + 0.18f,
                    0.24f, 0.28f, 0.33f, 1.0f, packedLight);
        }

        // ==================== 2. 左侧不锈钢主操作箱体 (Y = 0.50 .. 3.38) ====================
        float wallT = 1.8f * p;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, benchTopY, backZ,
                leftX + wallT, chamberTopY, frontZ,
                0.84f, 0.87f, 0.90f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX - wallT, benchTopY, backZ,
                splitX, chamberTopY, frontZ,
                0.82f, 0.85f, 0.89f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + wallT, benchTopY, backZ,
                splitX - wallT, chamberTopY, backZ + wallT,
                0.80f, 0.84f, 0.88f, 1.0f, packedLight);
        // 箱内后壁双层不锈钢小物品搁板
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.22f, 1.42f, backZ + wallT,
                splitX - 0.22f, 1.48f, backZ + 0.42f,
                0.88f, 0.91f, 0.94f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.22f, 2.02f, backZ + wallT,
                splitX - 0.22f, 2.08f, backZ + 0.36f,
                0.88f, 0.91f, 0.94f, 1.0f, packedLight);

        // 主箱顶盖与前斜眉 (Y = 2.75 .. 3.38)
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, chamberTopY, backZ,
                splitX, roofTopY, frontZ,
                0.84f, 0.87f, 0.91f, 1.0f, packedLight);
        // 顶部品牌蓝色标识条
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX + 0.14f, 2.98f, frontZ - 0.05f * p,
                leftX + 0.95f, 3.16f, frontZ + 0.25f * p,
                0.12f, 0.34f, 0.64f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX - 0.95f, 2.98f, frontZ - 0.05f * p,
                splitX - 0.16f, 3.16f, frontZ + 0.25f * p,
                0.12f, 0.34f, 0.64f, 1.0f, packedLight);
        if (large) {
            // 大型双工位中央顶眉状态灯条与双工位标识牌
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    -1.15f, 2.98f, frontZ - 0.05f * p,
                    0.15f, 3.16f, frontZ + 0.25f * p,
                    0.12f, 0.34f, 0.64f, 1.0f, packedLight);
            // 中央不锈钢视窗加强中柱（划分左右双 4×2 操作工位）
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    -0.57f, benchTopY, frontZ - 1.3f * p,
                    -0.43f, chamberTopY, frontZ + 0.25f * p,
                    0.76f, 0.80f, 0.85f, 1.0f, packedLight);
        }
        // 顶盖下方防爆照明 LED 灯管（大型版为双段式防爆长灯管）
        int ledLight = lightOn ? 0x00F000F0 : packedLight;
        float lr = lightOn ? 0.97f : 0.55f;
        float lg = lightOn ? 0.99f : 0.58f;
        float lb = lightOn ? 1.00f : 0.62f;
        if (large) {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    leftX + 0.35f, chamberTopY - 0.07f, -0.75f,
                    -0.85f, chamberTopY, -0.45f,
                    lr, lg, lb, 1.0f, ledLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    -0.15f, chamberTopY - 0.07f, -0.75f,
                    splitX - 0.35f, chamberTopY, -0.45f,
                    lr, lg, lb, 1.0f, ledLight);
        } else {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    leftX + 0.30f, chamberTopY - 0.07f, -0.75f,
                    splitX - 0.30f, chamberTopY, -0.45f,
                    lr, lg, lb, 1.0f, ledLight);
        }

        // 前视窗四周密封压条框架
        float frameT = 1.4f * p;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, benchTopY, frontZ - 1.2f * p,
                splitX, benchTopY + frameT, frontZ + 0.2f * p,
                0.74f, 0.78f, 0.83f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                leftX, chamberTopY - frameT, frontZ - 1.2f * p,
                splitX, chamberTopY, frontZ + 0.2f * p,
                0.74f, 0.78f, 0.83f, 1.0f, packedLight);

        // ==================== 3. 正面黑色丁基橡胶长臂手套口（标准 2 只，大型双工位 4 只！） ====================
        float[] gloveCentersX = large
                ? new float[]{-3.35f, -1.65f, 0.65f, 2.35f}
                : new float[]{-1.72f, -0.42f};
        float gloveY = 1.34f;
        for (float gx : gloveCentersX) {
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    gx - 0.26f, gloveY - 0.24f, frontZ - 0.06f,
                    gx + 0.26f, gloveY + 0.24f, frontZ + 0.09f,
                    0.12f, 0.14f, 0.17f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    gx - 0.18f, gloveY - 0.16f, frontZ + 0.09f,
                    gx + 0.18f, gloveY + 0.16f, frontZ + 0.32f,
                    0.15f, 0.16f, 0.19f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    gx - 0.24f, gloveY - 0.12f, frontZ + 0.28f,
                    gx + 0.06f, gloveY + 0.12f, frontZ + 0.48f,
                    0.17f, 0.18f, 0.21f, 1.0f, packedLight);
            ReactionFlaskRenderer.drawBox(poseStack, solid,
                    gx - 0.29f, gloveY - 0.09f, frontZ + 0.46f,
                    gx - 0.03f, gloveY + 0.09f, frontZ + 0.58f,
                    0.14f, 0.15f, 0.18f, 1.0f, packedLight);
        }

        // ==================== 4. 右侧下部：独立式气体净化循环机柜 (Y = 0 .. 1.32) ====================
        float cabX0 = splitX + 0.08f;
        float cabX1 = rightX - 0.04f;
        float cabZ0 = backZ + 0.06f;
        float cabZ1 = frontZ - 0.04f;
        float cabTopY = 1.32f;
        for (float wx : new float[]{cabX0 + 0.12f, cabX1 - 0.28f}) {
            for (float wz : new float[]{cabZ0 + 0.12f, cabZ1 - 0.28f}) {
                ReactionFlaskRenderer.drawBox(poseStack, solid,
                        wx, 0.0f, wz, wx + 0.16f, 1.8f * p, wz + 0.16f,
                        0.14f, 0.16f, 0.19f, 1.0f, packedLight);
            }
        }
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                cabX0, 1.8f * p, cabZ0, cabX1, cabTopY, cabZ1,
                0.86f, 0.89f, 0.92f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                cabX0 + 0.08f, 0.18f, cabZ1, cabX1 - 0.08f, cabTopY - 0.28f, cabZ1 + 0.04f,
                0.82f, 0.86f, 0.90f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                cabX0 + 0.14f, 0.52f, cabZ1 + 0.04f, cabX0 + 0.22f, 0.82f, cabZ1 + 0.10f,
                0.68f, 0.72f, 0.77f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                cabX0 + 0.12f, cabTopY - 0.20f, cabZ1 - 0.01f, cabX0 + 0.82f, cabTopY - 0.08f, cabZ1 + 0.04f,
                0.12f, 0.34f, 0.64f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                cabX1 - 0.02f, cabTopY - 0.22f, cabZ1 - 0.30f,
                cabX1 + 0.08f, cabTopY - 0.10f, cabZ1 - 0.18f,
                0.88f, 0.16f, 0.18f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX + 0.32f, cabTopY, -0.58f, splitX + 0.44f, 1.66f, -0.46f,
                0.68f, 0.74f, 0.78f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX + 1.08f, cabTopY, -0.56f, splitX + 1.22f, 1.62f, -0.42f,
                0.42f, 0.62f, 0.50f, 1.0f, packedLight);

        // ==================== 5. 右侧中部：大圆柱真空过渡舱 + 小过渡舱 ====================
        float anteY = 1.82f;
        float anteZ = -0.52f;
        float anteR = 0.42f;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX, anteY - anteR, anteZ - anteR * 0.72f,
                2.14f + rightShift, anteY + anteR, anteZ + anteR * 0.72f,
                0.83f, 0.86f, 0.90f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX, anteY - anteR * 0.72f, anteZ - anteR,
                2.14f + rightShift, anteY + anteR * 0.72f, anteZ + anteR,
                0.80f, 0.84f, 0.88f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.14f + rightShift, anteY - anteR * 0.92f, anteZ - anteR * 0.92f,
                2.24f + rightShift, anteY + anteR * 0.92f, anteZ + anteR * 0.92f,
                0.74f, 0.78f, 0.83f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.24f + rightShift, anteY - 0.05f, anteZ - 0.05f,
                2.42f + rightShift, anteY + 0.05f, anteZ + 0.05f,
                0.68f, 0.72f, 0.77f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.34f + rightShift, anteY - 0.26f, anteZ - 0.04f,
                2.40f + rightShift, anteY + 0.26f, anteZ + 0.04f,
                0.86f, 0.89f, 0.93f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.34f + rightShift, anteY - 0.04f, anteZ - 0.26f,
                2.40f + rightShift, anteY + 0.04f, anteZ + 0.26f,
                0.86f, 0.89f, 0.93f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                1.24f + rightShift, anteY + anteR, anteZ - 0.05f,
                1.34f + rightShift, anteY + anteR + 0.12f, anteZ + 0.05f,
                0.66f, 0.70f, 0.74f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                1.18f + rightShift, anteY + anteR + 0.12f, anteZ - 0.08f,
                1.40f + rightShift, anteY + anteR + 0.32f, anteZ + 0.08f,
                0.24f, 0.27f, 0.32f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                1.21f + rightShift, anteY + anteR + 0.15f, anteZ + 0.08f,
                1.37f + rightShift, anteY + anteR + 0.29f, anteZ + 0.10f,
                be.isAntechamberPurged() ? 0.82f : 0.95f, 0.98f, 0.92f, 1.0f, 0x00F000F0);
        // 气弹簧支撑立柱
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.16f + rightShift, anteY + anteR * 0.5f, anteZ - 0.07f,
                2.28f + rightShift, 2.86f, anteZ + 0.07f,
                0.82f, 0.85f, 0.89f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.28f + rightShift, 2.74f, anteZ - 0.07f,
                2.44f + rightShift, 2.86f, anteZ + 0.07f,
                0.82f, 0.85f, 0.89f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                2.35f + rightShift, 2.24f, anteZ - 0.04f,
                2.41f + rightShift, 2.74f, anteZ + 0.04f,
                0.18f, 0.20f, 0.24f, 1.0f, packedLight);

        // 前侧小圆柱真空过渡舱
        float smY = 1.54f;
        float smZ = 0.16f;
        float smR = 0.20f;
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX, smY - smR, smZ - smR,
                1.12f + rightShift, smY + smR, smZ + smR,
                0.84f, 0.87f, 0.91f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                1.12f + rightShift, smY - 0.11f, smZ - 0.11f,
                1.22f + rightShift, smY + 0.11f, smZ + 0.11f,
                0.16f, 0.18f, 0.22f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                0.76f + rightShift, smY + smR, smZ - 0.06f,
                0.92f + rightShift, smY + smR + 0.16f, smZ + 0.06f,
                0.93f, 0.96f, 0.98f, 1.0f, 0x00F000F0);

        // ==================== 6. 右侧上部：平视高度 PLC 工业触摸屏控制箱 (Y = 2.15 .. 2.84) ====================
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX + 0.04f, 2.16f, -0.10f,
                splitX + 0.78f, 2.82f, 0.36f,
                0.86f, 0.89f, 0.92f, 1.0f, packedLight);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX + 0.11f, 2.26f, 0.35f,
                splitX + 0.71f, 2.72f, 0.39f,
                0.28f, 0.34f, 0.42f, 1.0f, packedLight);
        float pr = ready ? 0.16f : (purifier ? 0.22f : 0.78f);
        float pg = ready ? 0.88f : (purifier ? 0.66f : 0.56f);
        float pb = ready ? 0.54f : (purifier ? 0.95f : 0.22f);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX + 0.16f, 2.32f, 0.39f,
                splitX + 0.66f, 2.66f, 0.41f,
                pr, pg, pb, 1.0f, 0x00F000F0);
        ReactionFlaskRenderer.drawBox(poseStack, solid,
                splitX + 0.38f, cabTopY, 0.26f,
                splitX + 0.46f, 2.16f, 0.34f,
                0.56f, 0.60f, 0.65f, 1.0f, packedLight);

        // ==================== 7. 【第 2 阶段】最后单独获取玻璃缓冲绘制全景防爆前窗 ====================
        VertexConsumer glass = bufferSource.getBuffer(ModRenderTypes.glassNoDepth(ReactionFlaskRenderer.WHITE_TEX));
        ReactionFlaskRenderer.drawBox(poseStack, glass,
                leftX + wallT, benchTopY + frameT, frontZ - 0.9f * p,
                splitX - wallT, chamberTopY - frameT, frontZ - 0.35f * p,
                ready ? 0.74f : 0.78f,
                ready ? 0.96f : 0.90f,
                ready ? 0.94f : 0.96f,
                0.22f, packedLight);

        poseStack.popPose();

        // ==================== 8. 世界空间渲染：厚壁导气橡胶管 ====================
        if (be.hasGasTubing() && be.getGasCylinderPos() != null) {
            Direction right = facing.getCounterClockWise();
            Direction back = facing.getOpposite();
            float tubeU = large ? 5.15f : 2.15f;
            float sx = 0.5f + right.getStepX() * tubeU + back.getStepX() * 0.85f;
            float sy = 1.15f;
            float sz = 0.5f + right.getStepZ() * tubeU + back.getStepZ() * 0.85f;
            TubingRenderHelper.renderThickGasTube(poseStack, bufferSource,
                    be.getBlockPos(), sx, sy, sz,
                    be.getGasCylinderPos(), be.hasActiveInertSupply(), be.getWorkingGasSmiles(), packedLight);
        }
    }
}
