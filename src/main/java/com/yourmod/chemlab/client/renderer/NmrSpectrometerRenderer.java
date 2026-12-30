package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.NmrSpectrometerBlock;
import com.yourmod.chemlab.block.entity.NmrSpectrometerBlockEntity;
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
import org.joml.Vector3f;

/**
 * 大型 600 MHz 超导核磁共振波谱仪（Bruker AVANCE NEO 600 风格）高保真 3D 渲染器：
 * - 右侧：白色超导磁体圆筒 + 3 根深藏青圆筒支腿 + 顶部双低温塔柱与气动进样机械臂 + BRUKER / Ascend 600 标识
 * - 前右：SampleCase 自动进样转盘（漏斗外壳 + 8 支彩色帽核磁管平滑旋转）
 * - 中前：白色横纹液氮低温杜瓦罐 + 不锈钢脚轮底座 + 垂链银色金属编织传输软管
 * - 中后：AVANCE NEO 白色/藏青控制机柜 + 黄三角高压警示牌 + 散热格栅
 * - 最左：银白铝型材双屏控制工作站推车（主屏实时绘制核磁谱线）与黑色五爪实验转椅
 */
public class NmrSpectrometerRenderer implements BlockEntityRenderer<NmrSpectrometerBlockEntity> {
    private static final int CYL_SIDES = 12;
    private final Font font;

    public NmrSpectrometerRenderer(BlockEntityRendererProvider.Context ctx) {
        this.font = ctx.getFont();
    }

    @Override
    public boolean shouldRenderOffScreen(NmrSpectrometerBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    @Override
    public void render(NmrSpectrometerBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(NmrSpectrometerBlock.FACING)
                ? state.getValue(NmrSpectrometerBlock.FACING) : Direction.NORTH;

        float carouselAngle = be.getInterpolatedCarouselAngle(partialTick);
        float shuttle = be.getInterpolatedShuttleProgress(partialTick);
        boolean hasSample = be.hasSample();
        boolean scanning = be.isScanning();

        poseStack.pushPose();
        poseStack.translate(0.5, 0.0, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));

        // 【Pass 1】全部不透明金属/外壳/线缆实体
        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));

        renderSuperconductingMagnet(poseStack, solid, packedLight, hasSample, scanning, shuttle);
        renderSampleCaseCarousel(poseStack, solid, packedLight, carouselAngle, hasSample, scanning);
        renderLiquidNitrogenDewar(poseStack, solid, packedLight);
        renderAvanceNeoConsole(poseStack, solid, packedLight);
        renderWorkstationAndChair(poseStack, solid, packedLight, hasSample, scanning);

        // 【Pass 2】顶部进样动画的半透明玻璃核磁管（仅进样扫描时上下升降）
        if (shuttle > 0.01f) {
            VertexConsumer glass = bufferSource.getBuffer(ModRenderTypes.glassNoDepth(ReactionFlaskRenderer.WHITE_TEX));
            float tubeBaseY = 3.42f - shuttle * 0.48f;
            drawCylinder12(poseStack, glass, 1.12f, -0.60f, tubeBaseY, tubeBaseY + 0.34f, 0.032f, 0.032f,
                    0.78f, 0.94f, 1.0f, 0.55f, 0x00F000F0);
        }

        // 【Pass 3】3D 机身文字标识（独立放在实体绘制之后，避免共享 VertexConsumer 状态冲突）
        renderLabels(poseStack, bufferSource, packedLight);

        poseStack.popPose();
    }

    // ==================== 1. 右侧 600 MHz 超导磁体与顶部机械臂 ====================

    private void renderSuperconductingMagnet(PoseStack ps, VertexConsumer vc, int light,
                                             boolean hasSample, boolean scanning, float shuttle) {
        float mx = 1.12f;
        float mz = -0.60f;

        // 地面深灰钢 Y 形防震底架
        ReactionFlaskRenderer.drawBox(ps, vc, 0.30f, 0.00f, -0.14f, 1.96f, 0.06f, 0.06f, 0.16f, 0.18f, 0.21f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, 1.02f, 0.00f, -1.36f, 1.22f, 0.06f, -0.04f, 0.16f, 0.18f, 0.21f, 1f, light);

        // 三根深藏青色圆筒防震支腿（前左、前右、后中）
        float[][] legs = {{0.40f, -0.04f}, {1.86f, -0.04f}, {1.12f, -1.30f}};
        for (float[] leg : legs) {
            float lx = leg[0], lz = leg[1];
            // 底部钢法兰圆盘
            drawCylinder12(ps, vc, lx, lz, 0.05f, 0.11f, 0.23f, 0.21f, 0.10f, 0.13f, 0.20f, 1f, light);
            // 深藏青立柱主体
            drawCylinder12(ps, vc, lx, lz, 0.11f, 1.54f, 0.18f, 0.18f, 0.09f, 0.13f, 0.24f, 1f, light);
            // 顶部斜切收口帽
            drawCylinder12(ps, vc, lx, lz, 1.54f, 1.65f, 0.18f, 0.13f, 0.12f, 0.16f, 0.28f, 1f, light);
        }

        // 白色超导低温恒温器主圆筒 (Y = 1.04 .. 2.98)
        drawCylinder12(ps, vc, mx, mz, 1.04f, 2.98f, 0.65f, 0.65f, 0.93f, 0.94f, 0.96f, 1f, light);
        // 阶梯弧形顶盖 (Y = 2.98 .. 3.18)
        drawCylinder12(ps, vc, mx, mz, 2.98f, 3.10f, 0.65f, 0.56f, 0.91f, 0.93f, 0.95f, 1f, light);
        drawCylinder12(ps, vc, mx, mz, 3.10f, 3.18f, 0.56f, 0.42f, 0.88f, 0.90f, 0.93f, 1f, light);
        // 正面中部 Ascend 600 深红/藏青竖向饰条
        ReactionFlaskRenderer.drawBox(ps, vc, mx + 0.15f, 1.80f, mz + 0.64f, mx + 0.21f, 2.48f, mz + 0.67f,
                0.70f, 0.14f, 0.16f, 1f, light);

        // 底部深灰探头/匀场接口舱 + 镀铬射频接头 + 黑色信号线缆束
        drawCylinder12(ps, vc, mx, mz, 0.72f, 1.04f, 0.44f, 0.52f, 0.22f, 0.25f, 0.30f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, mx - 0.30f, 0.64f, mz - 0.20f, mx + 0.30f, 0.72f, mz + 0.22f,
                0.55f, 0.58f, 0.62f, 1f, light);
        // 镀铬射频插座与黑缆束
        for (float cx : new float[]{mx - 0.22f, mx - 0.06f, mx + 0.10f, mx + 0.24f}) {
            drawCylinder12(ps, vc, cx, mz + 0.28f, 0.66f, 0.84f, 0.032f, 0.032f, 0.72f, 0.75f, 0.79f, 1f, light);
            drawTube(ps, vc, cx, 0.66f, mz + 0.28f, cx * 0.98f, 0.06f, mz - 0.32f, 0.024f, 0.10f, 0.11f, 0.13f, light, 0.22f);
        }

        // 顶部双低温液氦/液氮加注塔柱 + 横向不锈钢连接桥
        for (float tx : new float[]{mx - 0.34f, mx + 0.34f}) {
            drawCylinder12(ps, vc, tx, mz, 3.16f, 3.74f, 0.075f, 0.075f, 0.90f, 0.92f, 0.95f, 1f, light);
            // 橙黄警示环
            drawCylinder12(ps, vc, tx, mz, 3.58f, 3.65f, 0.082f, 0.082f, 0.95f, 0.68f, 0.14f, 1f, light);
            // 顶部黑色防尘阀帽
            drawCylinder12(ps, vc, tx, mz, 3.74f, 3.90f, 0.055f, 0.045f, 0.14f, 0.16f, 0.18f, 1f, light);
        }
        // 不锈钢横向连接桥
        ReactionFlaskRenderer.drawBox(ps, vc, mx - 0.36f, 3.50f, mz - 0.05f, mx + 0.36f, 3.56f, mz + 0.05f,
                0.76f, 0.80f, 0.84f, 1f, light);
        // 中央红色超导匀场进样口
        drawCylinder12(ps, vc, mx, mz, 3.16f, 3.38f, 0.11f, 0.09f, 0.78f, 0.18f, 0.16f, 1f, light);

        // 向右延伸的铝制横梁与白色气动自动进样机械臂滑车 (SampleCase Shuttle)
        ReactionFlaskRenderer.drawBox(ps, vc, mx - 0.04f, 3.54f, mz - 0.08f, 2.08f, 3.62f, mz + 0.08f,
                0.78f, 0.82f, 0.86f, 1f, light);
        // 右侧垂直支撑铝杆（连接至 SampleCase 后侧）
        ReactionFlaskRenderer.drawBox(ps, vc, 1.82f, 1.98f, mz + 0.36f, 1.90f, 3.56f, mz + 0.44f,
                0.78f, 0.82f, 0.86f, 1f, light);
        // 顶部白色机械臂滑车箱
        float armOffset = (shuttle > 0.01f) ? -shuttle * 0.45f : 0.0f;
        ReactionFlaskRenderer.drawBox(ps, vc, 1.56f + armOffset, 3.44f, mz - 0.16f,
                2.08f + armOffset, 3.88f, mz + 0.20f, 0.92f, 0.93f, 0.95f, 1f, light);
        // 滑车底部亮翠绿/青蓝状态 LED
        float lr = scanning ? 0.15f : (hasSample ? 0.22f : 0.18f);
        float lg = scanning ? 0.95f : (hasSample ? 0.98f : 0.82f);
        float lb = scanning ? 1.00f : (hasSample ? 0.50f : 0.45f);
        ReactionFlaskRenderer.drawBox(ps, vc, 1.72f + armOffset, 3.40f, mz + 0.08f,
                1.92f + armOffset, 3.44f, mz + 0.16f, lr, lg, lb, 1f, 0x00F000F0);

        // 进样中绘制蓝帽涡轮转子顶部
        if (shuttle > 0.01f) {
            float rotorY = 3.42f - shuttle * 0.48f;
            drawCylinder12(ps, vc, mx, mz, rotorY + 0.34f, rotorY + 0.42f, 0.055f, 0.055f, 0.16f, 0.45f, 0.88f, 1f, 0x00F000F0);
        }
    }

    // ==================== 2. 前右 SampleCase 自动进样转盘 ====================

    private void renderSampleCaseCarousel(PoseStack ps, VertexConsumer vc, int light,
                                          float angleDeg, boolean hasSample, boolean scanning) {
        float sx = 1.74f;
        float sz = 0.16f;

        // 挂接磁体的深灰斜支架
        ReactionFlaskRenderer.drawBox(ps, vc, 1.46f, 1.38f, -0.22f, 1.82f, 1.50f, 0.04f, 0.20f, 0.24f, 0.30f, 1f, light);
        // 白色上宽下窄漏斗状外壳
        drawCylinder12(ps, vc, sx, sz, 1.00f, 1.24f, 0.15f, 0.21f, 0.90f, 0.92f, 0.95f, 1f, light);
        drawCylinder12(ps, vc, sx, sz, 1.24f, 1.66f, 0.21f, 0.30f, 0.93f, 0.94f, 0.96f, 1f, light);
        drawCylinder12(ps, vc, sx, sz, 1.66f, 1.80f, 0.30f, 0.31f, 0.91f, 0.93f, 0.95f, 1f, light);
        // 顶部深炭灰样品盘底槽
        drawCylinder12(ps, vc, sx, sz, 1.80f, 1.83f, 0.28f, 0.28f, 0.16f, 0.18f, 0.22f, 1f, light);

        // 顶部白色定位拱门
        ReactionFlaskRenderer.drawBox(ps, vc, sx - 0.18f, 1.83f, sz - 0.24f, sx + 0.18f, 2.02f, sz - 0.10f,
                0.92f, 0.94f, 0.96f, 1f, light);
        // 转盘状态指示灯
        float lr = scanning ? 0.20f : (hasSample ? 0.25f : 0.22f);
        float lg = scanning ? 0.96f : (hasSample ? 0.92f : 0.65f);
        float lb = scanning ? 1.00f : (hasSample ? 0.45f : 0.35f);
        ReactionFlaskRenderer.drawBox(ps, vc, sx - 0.05f, 1.88f, sz - 0.09f, sx + 0.05f, 1.94f, sz - 0.06f,
                lr, lg, lb, 1f, 0x00F000F0);

        // 8 支环绕排列的微缩核磁管 + 彩色塑料管帽（随 carouselAngle 旋转）
        float[][] capColors = {
                {0.18f, 0.56f, 0.96f}, {0.94f, 0.30f, 0.26f}, {0.22f, 0.80f, 0.46f}, {0.96f, 0.78f, 0.20f},
                {0.72f, 0.38f, 0.92f}, {0.96f, 0.52f, 0.18f}, {0.20f, 0.82f, 0.86f}, {0.90f, 0.90f, 0.92f}
        };
        float rad = (float) Math.toRadians(angleDeg);
        for (int i = 0; i < 8; i++) {
            double a = rad + i * (Math.PI * 2.0 / 8.0);
            float tx = sx + (float) Math.cos(a) * 0.19f;
            float tz = sz + (float) Math.sin(a) * 0.19f;
            // 细玻璃管体
            ReactionFlaskRenderer.drawBox(ps, vc, tx - 0.016f, 1.83f, tz - 0.016f,
                    tx + 0.016f, 1.94f, tz + 0.016f, 0.78f, 0.88f, 0.96f, 1f, light);
            // 彩色管帽
            float[] c = capColors[i];
            ReactionFlaskRenderer.drawBox(ps, vc, tx - 0.022f, 1.94f, tz - 0.022f,
                    tx + 0.022f, 1.99f, tz + 0.022f, c[0], c[1], c[2], 1f, light);
        }
    }

    // ==================== 3. 中前液氮杜瓦罐与编织金属软管 ====================

    private void renderLiquidNitrogenDewar(PoseStack ps, VertexConsumer vc, int light) {
        float dx = -0.44f;
        float dz = 0.02f;

        // 不锈钢方形带轮托盘
        ReactionFlaskRenderer.drawBox(ps, vc, dx - 0.36f, 0.03f, dz - 0.36f, dx + 0.36f, 0.08f, dz + 0.36f,
                0.70f, 0.73f, 0.76f, 1f, light);
        for (float wx : new float[]{dx - 0.30f, dx + 0.30f}) {
            for (float wz : new float[]{dz - 0.30f, dz + 0.30f}) {
                ReactionFlaskRenderer.drawBox(ps, vc, wx - 0.03f, 0.00f, wz - 0.03f, wx + 0.03f, 0.03f, wz + 0.03f,
                        0.16f, 0.17f, 0.19f, 1f, light);
            }
        }

        // 白色圆柱形杜瓦主体 (Y = 0.08 .. 1.18)
        drawCylinder12(ps, vc, dx, dz, 0.08f, 1.18f, 0.29f, 0.29f, 0.93f, 0.94f, 0.96f, 1f, light);
        // 6 道标志性水平加强凸环
        for (int i = 0; i < 6; i++) {
            float ry = 0.20f + i * 0.16f;
            drawCylinder12(ps, vc, dx, dz, ry, ry + 0.032f, 0.308f, 0.308f, 0.86f, 0.88f, 0.91f, 1f, light);
        }
        // 圆顶肩部与颈口
        drawCylinder12(ps, vc, dx, dz, 1.18f, 1.32f, 0.29f, 0.18f, 0.91f, 0.93f, 0.95f, 1f, light);
        drawCylinder12(ps, vc, dx, dz, 1.32f, 1.40f, 0.18f, 0.12f, 0.88f, 0.90f, 0.93f, 1f, light);
        // 两侧白色提手
        ReactionFlaskRenderer.drawBox(ps, vc, dx - 0.34f, 0.84f, dz - 0.05f, dx - 0.29f, 0.98f, dz + 0.05f, 0.84f, 0.86f, 0.89f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, dx + 0.29f, 0.84f, dz - 0.05f, dx + 0.34f, 0.98f, dz + 0.05f, 0.84f, 0.86f, 0.89f, 1f, light);

        // 顶部不锈钢压力阀塔 + 液位数字表头 + 黄色安全三角标
        drawCylinder12(ps, vc, dx, dz, 1.40f, 1.66f, 0.055f, 0.045f, 0.74f, 0.77f, 0.81f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, dx - 0.18f, 1.24f, dz + 0.14f, dx - 0.02f, 1.38f, dz + 0.24f,
                0.22f, 0.25f, 0.30f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, dx - 0.15f, 1.28f, dz + 0.24f, dx - 0.05f, 1.34f, dz + 0.26f,
                0.35f, 0.88f, 0.96f, 1f, 0x00F000F0);
        // 杜瓦肩部警示黄贴
        ReactionFlaskRenderer.drawBox(ps, vc, dx + 0.10f, 1.04f, dz + 0.27f, dx + 0.21f, 1.13f, dz + 0.30f,
                0.96f, 0.82f, 0.16f, 1f, light);

        // 优雅垂弯的银色金属编织低温传输软管（从杜瓦阀顶接入磁体底部低温探头口）
        drawTube(ps, vc, dx + 0.04f, 1.46f, dz + 0.02f, 0.98f, 0.76f, -0.32f,
                0.036f, 0.76f, 0.79f, 0.83f, light, 0.62f);
        // 伴随的橙色信号线
        drawTube(ps, vc, dx + 0.06f, 1.50f, dz - 0.06f, 0.86f, 0.82f, -0.46f,
                0.016f, 0.92f, 0.36f, 0.14f, light, 0.38f);
    }

    // ==================== 4. 中后 AVANCE NEO 主控机柜 ====================

    private void renderAvanceNeoConsole(PoseStack ps, VertexConsumer vc, int light) {
        float x0 = -1.42f, x1 = -0.54f;
        float z0 = -1.42f, z1 = -0.52f;

        // 4 只黑色脚轮
        for (float wx : new float[]{x0 + 0.10f, x1 - 0.10f}) {
            for (float wz : new float[]{z0 + 0.10f, z1 - 0.10f}) {
                ReactionFlaskRenderer.drawBox(ps, vc, wx - 0.04f, 0.00f, wz - 0.04f, wx + 0.04f, 0.08f, wz + 0.04f,
                        0.12f, 0.13f, 0.15f, 1f, light);
            }
        }
        // 白色主柜体
        ReactionFlaskRenderer.drawBox(ps, vc, x0, 0.08f, z0, x1, 1.54f, z1, 0.92f, 0.93f, 0.95f, 1f, light);
        // 顶部深藏青额饰带
        ReactionFlaskRenderer.drawBox(ps, vc, x0 - 0.01f, 1.54f, z0 - 0.01f, x1 + 0.01f, 1.70f, z1 + 0.01f,
                0.09f, 0.13f, 0.24f, 1f, light);
        // 机柜正面黑色散热竖条格栅
        for (int i = 0; i < 4; i++) {
            float gy = 0.22f + i * 0.09f;
            ReactionFlaskRenderer.drawBox(ps, vc, x0 + 0.12f, gy, z1, x0 + 0.42f, gy + 0.03f, z1 + 0.012f,
                    0.20f, 0.23f, 0.28f, 1f, light);
        }
        // 右上方黄色三角形高压警示牌（黑框 + 黄芯 + 闪电符号条）
        ReactionFlaskRenderer.drawBox(ps, vc, x1 - 0.28f, 1.24f, z1, x1 - 0.08f, 1.44f, z1 + 0.014f,
                0.10f, 0.10f, 0.10f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, x1 - 0.26f, 1.26f, z1 + 0.014f, x1 - 0.10f, 1.42f, z1 + 0.020f,
                0.96f, 0.84f, 0.14f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, x1 - 0.19f, 1.29f, z1 + 0.020f, x1 - 0.17f, 1.39f, z1 + 0.024f,
                0.12f, 0.12f, 0.12f, 1f, light);
    }

    // ==================== 5. 最左双屏操作工作站推车与转椅 ====================

    private void renderWorkstationAndChair(PoseStack ps, VertexConsumer vc, int light,
                                           boolean hasSample, boolean scanning) {
        float wx0 = -2.44f, wx1 = -1.56f;
        float wz0 = -1.36f, wz1 = -0.60f;

        // 银白铝型材支架 + 4 只万向脚轮
        for (float lx : new float[]{wx0 + 0.06f, wx1 - 0.06f}) {
            for (float lz : new float[]{wz0 + 0.06f, wz1 - 0.06f}) {
                ReactionFlaskRenderer.drawBox(ps, vc, lx - 0.03f, 0.00f, lz - 0.03f, lx + 0.03f, 0.08f, lz + 0.03f,
                        0.15f, 0.16f, 0.18f, 1f, light);
                ReactionFlaskRenderer.drawBox(ps, vc, lx - 0.025f, 0.08f, lz - 0.025f, lx + 0.025f, 1.72f, lz + 0.025f,
                        0.76f, 0.80f, 0.84f, 1f, light);
            }
        }
        // 底层主机托板与桌面
        ReactionFlaskRenderer.drawBox(ps, vc, wx0, 0.10f, wz0, wx1, 0.16f, wz1, 0.82f, 0.85f, 0.88f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 - 0.02f, 0.80f, wz0, wx1 + 0.02f, 0.86f, wz1 + 0.12f, 0.86f, 0.88f, 0.91f, 1f, light);
        // 顶层副屏托架与横梁
        ReactionFlaskRenderer.drawBox(ps, vc, wx0, 1.50f, wz0, wx1, 1.55f, wz0 + 0.44f, 0.80f, 0.83f, 0.86f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, wx0, 1.70f, wz0, wx1, 1.76f, wz0 + 0.08f, 0.76f, 0.80f, 0.84f, 1f, light);

        // 黑色键盘与鼠标
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 + 0.16f, 0.86f, wz1 - 0.14f, wx1 - 0.24f, 0.885f, wz1 + 0.06f,
                0.14f, 0.15f, 0.17f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, wx1 - 0.18f, 0.86f, wz1 - 0.10f, wx1 - 0.10f, 0.89f, wz1 + 0.02f,
                0.16f, 0.18f, 0.20f, 1f, light);

        // 主宽屏显示器 + 自发光核磁谱图屏幕
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 + 0.14f, 0.98f, wz0 + 0.18f, wx1 - 0.14f, 1.40f, wz0 + 0.24f,
                0.10f, 0.12f, 0.15f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 + 0.17f, 1.01f, wz0 + 0.24f, wx1 - 0.17f, 1.37f, wz0 + 0.252f,
                0.88f, 0.94f, 0.99f, 1f, 0x00F000F0);
        // 屏幕上的实时蓝色/翠绿核磁峰线条
        float pColR = scanning ? 0.12f : (hasSample ? 0.14f : 0.30f);
        float pColG = scanning ? 0.78f : (hasSample ? 0.72f : 0.56f);
        float pColB = scanning ? 0.96f : (hasSample ? 0.54f : 0.86f);
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 + 0.21f, 1.09f, wz0 + 0.252f, wx1 - 0.21f, 1.11f, wz0 + 0.258f,
                pColR, pColG, pColB, 1f, 0x00F000F0);
        float[] peaks = {0.26f, 0.38f, 0.42f, 0.62f, 0.65f, 0.76f};
        float[] pHeights = {0.10f, 0.18f, 0.12f, 0.22f, 0.14f, 0.16f};
        for (int i = 0; i < peaks.length; i++) {
            float px = wx0 + (wx1 - wx0) * peaks[i];
            ReactionFlaskRenderer.drawBox(ps, vc, px - 0.01f, 1.11f, wz0 + 0.252f, px + 0.01f, 1.11f + pHeights[i], wz0 + 0.258f,
                    pColR, pColG, pColB, 1f, 0x00F000F0);
        }

        // 顶层副屏黑显
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 + 0.24f, 1.55f, wz0 + 0.12f, wx1 - 0.24f, 1.84f, wz0 + 0.18f,
                0.08f, 0.09f, 0.11f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, wx0 + 0.27f, 1.58f, wz0 + 0.18f, wx1 - 0.27f, 1.81f, wz0 + 0.19f,
                0.14f, 0.18f, 0.22f, 1f, light);

        // 桌前黑色五爪带轮实验转椅
        float cx = -1.98f;
        float cz = -0.10f;
        for (int i = 0; i < 5; i++) {
            double a = i * (Math.PI * 2.0 / 5.0);
            float ex = cx + (float) Math.cos(a) * 0.28f;
            float ez = cz + (float) Math.sin(a) * 0.28f;
            drawTube(ps, vc, cx, 0.08f, cz, ex, 0.05f, ez, 0.022f, 0.12f, 0.13f, 0.15f, light, 0.0f);
            ReactionFlaskRenderer.drawBox(ps, vc, ex - 0.03f, 0.00f, ez - 0.03f, ex + 0.03f, 0.05f, ez + 0.03f,
                    0.10f, 0.10f, 0.12f, 1f, light);
        }
        drawCylinder12(ps, vc, cx, cz, 0.08f, 0.44f, 0.038f, 0.038f, 0.16f, 0.17f, 0.20f, 1f, light);
        // 坐垫
        ReactionFlaskRenderer.drawBox(ps, vc, cx - 0.23f, 0.44f, cz - 0.22f, cx + 0.23f, 0.51f, cz + 0.22f,
                0.10f, 0.11f, 0.13f, 1f, light);
        // 椅背
        ReactionFlaskRenderer.drawBox(ps, vc, cx - 0.21f, 0.56f, cz + 0.18f, cx + 0.21f, 1.00f, cz + 0.25f,
                0.10f, 0.11f, 0.13f, 1f, light);
        // 左右扶手
        ReactionFlaskRenderer.drawBox(ps, vc, cx - 0.26f, 0.51f, cz - 0.04f, cx - 0.22f, 0.70f, cz + 0.18f,
                0.12f, 0.13f, 0.15f, 1f, light);
        ReactionFlaskRenderer.drawBox(ps, vc, cx + 0.22f, 0.51f, cz - 0.04f, cx + 0.26f, 0.70f, cz + 0.18f,
                0.12f, 0.13f, 0.15f, 1f, light);
    }

    // ==================== 6. 3D 机身铭牌文字 ====================

    private void renderLabels(PoseStack ps, MultiBufferSource buf, int light) {
        // 磁体前上方 "BRUKER"
        drawText(ps, buf, "BRUKER", 1.12f, 2.74f, 0.068f, 0.0115f, 0x10284A, light, 0f);
        // 磁体正面 "Ascend 600"
        drawText(ps, buf, "Ascend 600", 1.12f, 2.24f, 0.068f, 0.0115f, 0x1E2634, light, 0f);
        // SampleCase 前面标识（圆筒前沿在 z=0.16+0.30=0.46，外偏 0.015 避免裁切/Z-fighting）
        drawText(ps, buf, "SampleCase", 1.74f, 1.56f, 0.475f, 0.0068f, 0x163052, light, 0f);
        // AVANCE NEO 机柜正面铭牌
        drawText(ps, buf, "AVANCE NEO", -0.98f, 1.02f, -0.505f, 0.0092f, 0x142A4C, light, 0f);
    }

    private void drawText(PoseStack ps, MultiBufferSource buf, String text,
                          float x, float y, float z, float scale, int color, int light, float rotZ) {
        ps.pushPose();
        ps.translate(x, y, z);
        if (rotZ != 0f) ps.mulPose(Axis.ZP.rotationDegrees(rotZ));
        ps.scale(scale, -scale, scale);
        float w = font.width(text);
        font.drawInBatch(text, -w * 0.5f, 0f, color, false,
                ps.last().pose(), buf, Font.DisplayMode.NORMAL, 0, light);
        ps.popPose();
    }

    // ==================== 几何辅助：12 边形光滑圆柱/圆锥台与垂链软管 ====================

    private static void drawCylinder12(PoseStack ps, VertexConsumer vc,
                                       float cx, float cz, float y0, float y1,
                                       float rBottom, float rTop,
                                       float r, float g, float b, float a, int light) {
        Matrix4f pose = ps.last().pose();
        Matrix3f normal = ps.last().normal();
        int alpha = (int) (a * 255.0f);

        for (int i = 0; i < CYL_SIDES; i++) {
            double a0 = i * (Math.PI * 2.0 / CYL_SIDES);
            double a1 = (i + 1) * (Math.PI * 2.0 / CYL_SIDES);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float nx = (c0 + c1) * 0.5f;
            float nz = (s0 + s1) * 0.5f;
            // 柔和方向光伪着色，让白色圆筒更有立体弧度
            float shade = 0.84f + 0.16f * (nx * 0.35f + nz * 0.65f);
            int cr = clamp255(r * shade);
            int cg = clamp255(g * shade);
            int cb = clamp255(b * shade);

            float bx0 = cx + c0 * rBottom, bz0 = cz + s0 * rBottom;
            float bx1 = cx + c1 * rBottom, bz1 = cz + s1 * rBottom;
            float tx0 = cx + c0 * rTop, tz0 = cz + s0 * rTop;
            float tx1 = cx + c1 * rTop, tz1 = cz + s1 * rTop;

            // 逆时针外向绕序 (b0 -> t0 -> t1 -> b1)，确保 OpenGL 背面剔除保留圆筒外表面而非内壁
            vc.vertex(pose, bx0, y0, bz0).color(cr, cg, cb, alpha).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, 0f, nz).endVertex();
            vc.vertex(pose, tx0, y1, tz0).color(cr, cg, cb, alpha).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, 0f, nz).endVertex();
            vc.vertex(pose, tx1, y1, tz1).color(cr, cg, cb, alpha).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, 0f, nz).endVertex();
            vc.vertex(pose, bx1, y0, bz1).color(cr, cg, cb, alpha).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, 0f, nz).endVertex();

            // 顶盖扇面
            int tr = clamp255(r * 0.98f), tg = clamp255(g * 0.98f), tb = clamp255(b * 0.98f);
            vc.vertex(pose, cx, y1, cz).color(tr, tg, tb, alpha).uv(0.5f, 0.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, 1f, 0f).endVertex();
            vc.vertex(pose, tx1, y1, tz1).color(tr, tg, tb, alpha).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, 1f, 0f).endVertex();
            vc.vertex(pose, tx0, y1, tz0).color(tr, tg, tb, alpha).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, 1f, 0f).endVertex();
            vc.vertex(pose, cx, y1, cz).color(tr, tg, tb, alpha).uv(0.5f, 0.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, 1f, 0f).endVertex();

            // 底盖扇面
            int dr = clamp255(r * 0.72f), dg = clamp255(g * 0.72f), db = clamp255(b * 0.72f);
            vc.vertex(pose, cx, y0, cz).color(dr, dg, db, alpha).uv(0.5f, 0.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, -1f, 0f).endVertex();
            vc.vertex(pose, bx0, y0, bz0).color(dr, dg, db, alpha).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, -1f, 0f).endVertex();
            vc.vertex(pose, bx1, y0, bz1).color(dr, dg, db, alpha).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, -1f, 0f).endVertex();
            vc.vertex(pose, cx, y0, cz).color(dr, dg, db, alpha).uv(0.5f, 0.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0f, -1f, 0f).endVertex();
        }
    }

    private static void drawTube(PoseStack ps, VertexConsumer vc,
                                 float x0, float y0, float z0,
                                 float x1, float y1, float z1,
                                 float radius, float r, float g, float b, int light, float sag) {
        int segs = 12;
        Vector3f[] pts = new Vector3f[segs + 1];
        for (int i = 0; i <= segs; i++) {
            float t = i / (float) segs;
            pts[i] = new Vector3f(
                    x0 + (x1 - x0) * t,
                    y0 + (y1 - y0) * t - sag * 4.0f * t * (1.0f - t),
                    z0 + (z1 - z0) * t
            );
        }

        Matrix4f pose = ps.last().pose();
        Matrix3f normal = ps.last().normal();
        int cr = clamp255(r), cg = clamp255(g), cb = clamp255(b);
        Vector3f[] prev = null;

        for (int i = 0; i <= segs; i++) {
            Vector3f tan = new Vector3f();
            if (i == 0) pts[1].sub(pts[0], tan);
            else if (i == segs) pts[segs].sub(pts[segs - 1], tan);
            else pts[i + 1].sub(pts[i - 1], tan);
            if (tan.lengthSquared() < 1e-6f) tan.set(0, 1, 0);
            else tan.normalize();

            Vector3f up = Math.abs(tan.y) > 0.92f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
            Vector3f right = new Vector3f();
            tan.cross(up, right).normalize();
            Vector3f ortho = new Vector3f();
            // 右手系 (right, ortho, tan)：tan × right = ortho，保证管壁四面均为外向 CCW 绕序
            tan.cross(right, ortho).normalize();

            Vector3f[] ring = new Vector3f[4];
            ring[0] = new Vector3f(pts[i]).fma(radius, right).fma(radius, ortho);
            ring[1] = new Vector3f(pts[i]).fma(-radius, right).fma(radius, ortho);
            ring[2] = new Vector3f(pts[i]).fma(-radius, right).fma(-radius, ortho);
            ring[3] = new Vector3f(pts[i]).fma(radius, right).fma(-radius, ortho);

            if (prev != null) {
                Vector3f[] faceNormals = {
                        ortho,
                        new Vector3f(right).negate(),
                        new Vector3f(ortho).negate(),
                        right
                };
                for (int k = 0; k < 4; k++) {
                    int kn = (k + 1) % 4;
                    Vector3f fn = faceNormals[k];
                    vc.vertex(pose, prev[k].x, prev[k].y, prev[k].z).color(cr, cg, cb, 255).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
                    vc.vertex(pose, prev[kn].x, prev[kn].y, prev[kn].z).color(cr, cg, cb, 255).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
                    vc.vertex(pose, ring[kn].x, ring[kn].y, ring[kn].z).color(cr, cg, cb, 255).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
                    vc.vertex(pose, ring[k].x, ring[k].y, ring[k].z).color(cr, cg, cb, 255).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
                }
            }
            prev = ring;
        }
    }

    private static int clamp255(float v) {
        return Math.max(0, Math.min(255, (int) (v * 255.0f)));
    }
}
