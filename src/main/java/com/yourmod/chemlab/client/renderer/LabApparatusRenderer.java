package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.*;
import com.yourmod.chemlab.block.entity.*;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.TestTubeItem;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

import static com.yourmod.chemlab.client.renderer.ReactionFlaskRenderer.WHITE_TEX;
import static com.yourmod.chemlab.client.renderer.ReactionFlaskRenderer.drawBox;

/**
 * 新增有机化学实验室仪器 3D BlockEntityRenderer 集合：
 * 严格遵循 Minecraft MultiBufferSource 分段绘制规范：
 *   第 1 阶段 entitySolid (全部不透明实体) -> 第 2 阶段 entityTranslucent (全部半透明液体) -> 第 3 阶段 glassNoDepth (全部透明玻璃器壁)
 * 杜绝共享 BufferBuilder 状态污染导致的“玻璃变实心白块”或“透明管穿透木架/金属”问题。
 */
public final class LabApparatusRenderer {
    private LabApparatusRenderer() {}

    private static final float P = 1.0f / 16.0f;

    private static void rotateFacing(PoseStack ps, Direction facing) {
        ps.translate(0.5, 0.0, 0.5);
        ps.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));
        ps.translate(-0.5, 0.0, -0.5);
    }

    private static float benchOffset(BlockState state, net.minecraft.world.level.block.state.properties.BooleanProperty prop) {
        return (state.hasProperty(prop) && state.getValue(prop)) ? -0.5f : 0.0f;
    }

    /** 绘制中空四壁开放式玻璃容器外壁（4 面薄玻璃 + 底板，顶口完全通透不遮挡内部液体） */
    private static void drawHollowOpenGlass(PoseStack ps, VertexConsumer vc,
                                            float x0, float y0, float z0, float x1, float y1, float z1,
                                            float wallT, float r, float g, float b, float a, int light) {
        // 底板
        drawBox(ps, vc, x0, y0, z0, x1, y0 + wallT, z1, r, g, b, a, light);
        // 前后左右四面薄玻璃壁
        drawBox(ps, vc, x0, y0 + wallT, z0, x1, y1, z0 + wallT, r, g, b, a, light);
        drawBox(ps, vc, x0, y0 + wallT, z1 - wallT, x1, y1, z1, r, g, b, a, light);
        drawBox(ps, vc, x0, y0 + wallT, z0 + wallT, x0 + wallT, y1, z1 - wallT, r, g, b, a, light);
        drawBox(ps, vc, x1 - wallT, y0 + wallT, z0 + wallT, x1, y1, z1 - wallT, r, g, b, a, light);
    }

    /** 绘制中空四条细边框（用于烧杯翻边、瓶口玻璃环，顶部完全中空开口） */
    private static void drawHollowRim(PoseStack ps, VertexConsumer vc,
                                      float x0, float y0, float z0, float x1, float y1, float z1,
                                      float rimT, float r, float g, float b, float a, int light) {
        drawBox(ps, vc, x0, y0, z0, x1, y1, z0 + rimT, r, g, b, a, light);
        drawBox(ps, vc, x0, y0, z1 - rimT, x1, y1, z1, r, g, b, a, light);
        drawBox(ps, vc, x0, y0, z0 + rimT, x0 + rimT, y1, z1 - rimT, r, g, b, a, light);
        drawBox(ps, vc, x1 - rimT, y0, z0 + rimT, x1, y1, z1 - rimT, r, g, b, a, light);
    }

    // ========= 1. 通用玻璃容器（茄形瓶 / 锥形瓶 / 烧杯 / 容量瓶） =========
    public static class LabVesselRenderer implements BlockEntityRenderer<LabVesselBlockEntity> {
        public LabVesselRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public boolean shouldRenderOffScreen(LabVesselBlockEntity be) {
            return be.hasVacuumTubing() || be.hasCoolingTubing() || be.hasGasTubing() || be.hasSecondaryCondenser();
        }

        @Override
        public void render(LabVesselBlockEntity be, float partialTick, PoseStack ps,
                           MultiBufferSource buf, int light, int overlay) {
            BlockState state = be.getBlockState();
            FlaskMount mount = state.hasProperty(ReactionFlaskBlock.MOUNT)
                    ? state.getValue(ReactionFlaskBlock.MOUNT) : FlaskMount.BENCH;
            Direction facing = state.hasProperty(ReactionFlaskBlock.FACING)
                    ? state.getValue(ReactionFlaskBlock.FACING) : Direction.SOUTH;
            float yShift = mount.getYOffsetBlocks();

            ps.pushPose();
            ps.translate(0, yShift, 0);
            rotateFacing(ps, facing);

            // 【第 1 阶段】仅绘制不透明实心配件（软木垫圈 / 中空杯口翻边 / 刻度线 / 定容蓝环 / 塞帽）
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            switch (be.getVesselKind()) {
                case PEAR_SHAPED -> {
                    drawHollowRim(ps, solid, 5.4f * P, 0f, 5.4f * P, 10.6f * P, 1.0f * P, 10.6f * P, 1.0f * P, 0.66f, 0.49f, 0.30f, 1f, light);
                    drawHollowRim(ps, solid, 6.4f * P, 11.8f * P, 6.4f * P, 9.6f * P, 12.5f * P, 9.6f * P, 0.5f * P, 0.84f, 0.90f, 0.94f, 1f, light);
                }
                case ERLENMEYER -> {
                    drawHollowRim(ps, solid, 6.1f * P, 12.3f * P, 6.1f * P, 9.9f * P, 12.9f * P, 9.9f * P, 0.5f * P, 0.84f, 0.90f, 0.95f, 1f, light);
                    for (int k = 0; k < 3; k++) {
                        drawBox(ps, solid, 3.65f * P, (2.2f + k * 2.0f) * P, 7.2f * P, 3.85f * P, (2.42f + k * 2.0f) * P, 8.8f * P, 0.96f, 0.98f, 1.0f, 1f, light);
                    }
                }
                case BEAKER -> {
                    // 中空四边玻璃翻边 + 左侧导流嘴（顶部完全开口可见内部溶液！）
                    drawHollowRim(ps, solid, 3.5f * P, 10.4f * P, 3.5f * P, 12.5f * P, 10.9f * P, 12.5f * P, 0.55f * P, 0.86f, 0.93f, 0.98f, 1f, light);
                    drawBox(ps, solid, 2.8f * P, 10.2f * P, 7.3f * P, 3.8f * P, 10.9f * P, 8.7f * P, 0.86f, 0.93f, 0.98f, 1f, light);
                    // 清晰白色容量刻度线（外贴前/侧面）
                    for (int k = 0; k < 4; k++) {
                        float w = (k % 2 == 0) ? 1.8f : 1.1f;
                        drawBox(ps, solid, 3.65f * P, (2.2f + k * 2.0f) * P, (8.0f - w * 0.5f) * P,
                                3.82f * P, (2.45f + k * 2.0f) * P, (8.0f + w * 0.5f) * P, 0.96f, 0.98f, 1.0f, 1f, light);
                        drawBox(ps, solid, (8.0f - w * 0.5f) * P, (2.2f + k * 2.0f) * P, 12.18f * P,
                                (8.0f + w * 0.5f) * P, (2.45f + k * 2.0f) * P, 12.35f * P, 0.96f, 0.98f, 1.0f, 1f, light);
                    }
                }
                case VOLUMETRIC -> {
                    // 刻度定容环线（中空蓝环）+ 磨口玻璃塞帽
                    drawHollowRim(ps, solid, 6.85f * P, 11.5f * P, 6.85f * P, 9.15f * P, 11.85f * P, 9.15f * P, 0.35f * P, 0.22f, 0.62f, 0.96f, 1f, light);
                    drawBox(ps, solid, 6.9f * P, 14.4f * P, 6.9f * P, 9.1f * P, 15.6f * P, 9.1f * P, 0.92f, 0.95f, 0.98f, 1f, light);
                }
            }

            // 【第 2 阶段】四相真实渲染：单/双液相分层 + 瓶底未溶沉淀颗粒层 + 纯气相雾化
            double total = be.getMixture().getTotalMoles();
            if (total > Mixture.EPSILON_MOLES) {
                com.yourmod.chemlab.core.chemistry.ReactorPhaseModel.PhaseSnapshot snap = be.getPhaseSnapshot();
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                // 仅当有液态相时绘制半透明液柱（支持双液相分层）；纯干固体只画底部固体堆，纯气相只画低透明度气雾
                if (snap.hasLiquid()) {
                    float ratio = (float) Math.max(0.16, Math.min(0.90, snap.liquidMoles() / 3.5));
                    float baseBot = switch (be.getVesselKind()) {
                        case PEAR_SHAPED -> 1.5f;
                        default -> 0.55f;
                    };
                    float maxLiqPx = switch (be.getVesselKind()) {
                        case PEAR_SHAPED -> 4.8f;
                        case ERLENMEYER -> 4.8f;
                        case BEAKER -> 7.6f;
                        case VOLUMETRIC -> 4.3f;
                    };
                    float totalPx = maxLiqPx * ratio;
                    float x0 = switch (be.getVesselKind()) { case PEAR_SHAPED -> 5.2f; case ERLENMEYER -> 4.1f; case BEAKER -> 4.35f; case VOLUMETRIC -> 4.8f; };
                    float x1 = 16.0f - x0;
                    if (snap.twoLiquidPhases()) {
                        double lowMol = snap.lowerLiquidMoles(), upMol = snap.upperLiquidMoles();
                        float lowPx = Math.max(0.45f, (float) (totalPx * (lowMol / Math.max(1e-6, lowMol + upMol))));
                        float upPx = Math.max(0.45f, totalPx - lowPx);
                        int lRgb = snap.lowerLiquidColorRgb(), uRgb = snap.upperLiquidColorRgb();
                        drawBox(ps, liq, x0 * P, baseBot * P, x0 * P, x1 * P, (baseBot + lowPx) * P, x1 * P,
                                ((lRgb >> 16) & 0xFF) / 255f, ((lRgb >> 8) & 0xFF) / 255f, (lRgb & 0xFF) / 255f, 0.78f, light);
                        drawBox(ps, liq, x0 * P, (baseBot + lowPx) * P, x0 * P, x1 * P, (baseBot + lowPx + upPx) * P, x1 * P,
                                ((uRgb >> 16) & 0xFF) / 255f, ((uRgb >> 8) & 0xFF) / 255f, (uRgb & 0xFF) / 255f, 0.68f, light);
                    } else {
                        int rgb = snap.aqueousMoles() >= snap.organicMoles() ? snap.aqueousColorRgb() : snap.organicColorRgb();
                        float liqAlpha = !snap.hasSolid() ? 0.72f : 0.82f;
                        drawBox(ps, liq, x0 * P, baseBot * P, x0 * P, x1 * P, (baseBot + totalPx) * P, x1 * P,
                                ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f, liqAlpha, light);
                    }
                } else if (snap.hasGas() && !snap.hasSolid()) {
                    int gRgb = snap.gasColorRgb() & 0x00FFFFFF;
                    boolean coloredGas = gRgb != 0xDDEEFF && gRgb != 0xFFFFFF;
                    float x0 = switch (be.getVesselKind()) { case PEAR_SHAPED -> 5.2f; case ERLENMEYER -> 4.1f; case BEAKER -> 4.35f; case VOLUMETRIC -> 4.8f; };
                    float x1 = 16.0f - x0;
                    drawBox(ps, liq, x0 * P, 1.0f * P, x0 * P, x1 * P, 5.5f * P, x1 * P,
                            ((gRgb >> 16) & 0xFF) / 255f, ((gRgb >> 8) & 0xFF) / 255f, (gRgb & 0xFF) / 255f,
                            coloredGas ? 0.28f : 0.08f, light);
                }
                if (snap.hasSolid()) {
                    int prgb = snap.solidColorRgb();
                    float pr = ((prgb >> 16) & 0xFF) / 255f;
                    float pg = ((prgb >> 8) & 0xFF) / 255f;
                    float pb = (prgb & 0xFF) / 255f;
                    float solidH = (float) Math.max(0.55, Math.min(2.4, snap.solidMoles() * 1.15));
                    switch (be.getVesselKind()) {
                        case PEAR_SHAPED -> drawBox(ps, liq, 5.4f * P, 1.45f * P, 5.4f * P, 10.6f * P, (1.45f + solidH * 0.75f) * P, 10.6f * P, pr, pg, pb, 0.96f, light);
                        case ERLENMEYER -> drawBox(ps, liq, 4.25f * P, 0.52f * P, 4.25f * P, 11.75f * P, (0.52f + solidH) * P, 11.75f * P, pr, pg, pb, 0.96f, light);
                        case BEAKER -> drawBox(ps, liq, 4.45f * P, 0.52f * P, 4.45f * P, 11.55f * P, (0.52f + solidH) * P, 11.55f * P, pr, pg, pb, 0.96f, light);
                        case VOLUMETRIC -> drawBox(ps, liq, 4.95f * P, 0.52f * P, 4.95f * P, 11.05f * P, (0.52f + solidH * 0.8f) * P, 11.05f * P, pr, pg, pb, 0.96f, light);
                    }
                }
            }

            // 【第 3 阶段】通透硼硅玻璃器壁（最后获取并绘制，绝不被 solid 覆盖）
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            switch (be.getVesselKind()) {
                case PEAR_SHAPED -> {
                    drawBox(ps, glass, 5.8f * P, 1.0f * P, 5.8f * P, 10.2f * P, 3.0f * P, 10.2f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
                    drawBox(ps, glass, 4.6f * P, 3.0f * P, 4.6f * P, 11.4f * P, 7.6f * P, 11.4f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
                    drawBox(ps, glass, 6.7f * P, 7.6f * P, 6.7f * P, 9.3f * P, 12.0f * P, 9.3f * P, 0.85f, 0.95f, 1.0f, 0.34f, light);
                }
                case ERLENMEYER -> {
                    drawHollowOpenGlass(ps, glass, 3.4f * P, 0.1f * P, 3.4f * P, 12.6f * P, 3.6f * P, 12.6f * P, 0.45f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
                    drawHollowRim(ps, glass, 4.5f * P, 3.6f * P, 4.5f * P, 11.5f * P, 6.8f * P, 11.5f * P, 0.45f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
                    drawHollowRim(ps, glass, 5.6f * P, 6.8f * P, 5.6f * P, 10.4f * P, 9.2f * P, 10.4f * P, 0.45f * P, 0.82f, 0.93f, 0.99f, 0.30f, light);
                    drawHollowRim(ps, glass, 6.4f * P, 9.2f * P, 6.4f * P, 9.6f * P, 12.3f * P, 9.6f * P, 0.42f * P, 0.85f, 0.95f, 1.0f, 0.34f, light);
                }
                case BEAKER -> {
                    // 4 片薄玻璃壁 + 玻璃底，清透立体无实心遮挡
                    drawHollowOpenGlass(ps, glass, 3.8f * P, 0.1f * P, 3.8f * P, 12.2f * P, 10.4f * P, 12.2f * P, 0.42f * P, 0.80f, 0.93f, 0.99f, 0.26f, light);
                }
                case VOLUMETRIC -> {
                    drawHollowOpenGlass(ps, glass, 4.2f * P, 0.1f * P, 4.2f * P, 11.8f * P, 5.2f * P, 11.8f * P, 0.45f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
                    drawHollowRim(ps, glass, 5.5f * P, 5.2f * P, 5.5f * P, 10.5f * P, 7.2f * P, 10.5f * P, 0.45f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
                    drawHollowRim(ps, glass, 7.0f * P, 7.2f * P, 7.0f * P, 9.0f * P, 14.4f * P, 9.0f * P, 0.36f * P, 0.85f, 0.95f, 1.0f, 0.34f, light);
                }
            }
            ps.popPose();
            float neckTopPx = switch (be.getVesselKind()) {
                case PEAR_SHAPED -> 12.5f;
                case ERLENMEYER -> 12.9f;
                case BEAKER -> 10.9f;
                case VOLUMETRIC -> 14.4f;
            };
            ReactionFlaskRenderer.renderDynamicTopAttachment(be, partialTick, ps, buf, light, yShift, facing, neckTopPx, true);
            ReactionFlaskRenderer.renderFlaskTubing(be, ps, buf, light, yShift, facing);
        }
    }

    // ========= 2. 6孔试管架 =========
    public static class TestTubeRackRenderer implements BlockEntityRenderer<TestTubeRackBlockEntity> {
        public TestTubeRackRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(TestTubeRackBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, TestTubeRackBlock.ON_BENCH), 0);
            rotateFacing(ps, st.getValue(TestTubeRackBlock.FACING));

            // 【第 1 阶段】不透明实木支架 + 离心管蓝盖（完整写入深度缓冲，确保试管被木梁正确遮挡）
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, solid, 1.5f * P, 0f, 4.5f * P, 14.5f * P, 1.0f * P, 11.5f * P, 0.72f, 0.56f, 0.38f, 1f, light);
            // 上层多孔木横梁（前后两条边梁 + 孔间横档，中空插管不穿模！）
            drawBox(ps, solid, 1.5f * P, 5.2f * P, 5.0f * P, 14.5f * P, 6.0f * P, 7.25f * P, 0.76f, 0.60f, 0.42f, 1f, light);
            drawBox(ps, solid, 1.5f * P, 5.2f * P, 8.75f * P, 14.5f * P, 6.0f * P, 11.0f * P, 0.76f, 0.60f, 0.42f, 1f, light);
            drawBox(ps, solid, 1.8f * P, 1.0f * P, 5.2f * P, 2.6f * P, 5.2f * P, 10.8f * P, 0.68f, 0.52f, 0.35f, 1f, light);
            drawBox(ps, solid, 13.4f * P, 1.0f * P, 5.2f * P, 14.2f * P, 5.2f * P, 10.8f * P, 0.68f, 0.52f, 0.35f, 1f, light);

            for (int i = 0; i < TestTubeRackBlockEntity.SLOT_COUNT; i++) {
                ItemStack tube = be.getTube(i);
                if (tube.isEmpty()) continue;
                float cx = (3.3f + i * 1.88f) * P;
                boolean cent = tube.getItem() instanceof TestTubeItem ti && ti.isCentrifuge();
                if (cent) {
                    drawBox(ps, solid, cx - 0.72f * P, 9.5f * P, 7.28f * P, cx + 0.72f * P, 10.6f * P, 8.72f * P, 0.16f, 0.48f, 0.84f, 1f, light);
                } else {
                    // 玻璃试管口细翻边环
                    drawHollowRim(ps, solid, cx - 0.72f * P, 9.35f * P, 7.28f * P, cx + 0.72f * P, 9.75f * P, 8.72f * P, 0.22f * P, 0.84f, 0.92f, 0.98f, 1f, light);
                }
            }

            // 【第 2 阶段】各试管内液体
            boolean anyLiq = false;
            for (int i = 0; i < TestTubeRackBlockEntity.SLOT_COUNT; i++) {
                if (be.getTubeMoles(i) > Mixture.EPSILON_MOLES) { anyLiq = true; break; }
            }
            if (anyLiq) {
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                for (int i = 0; i < TestTubeRackBlockEntity.SLOT_COUNT; i++) {
                    double mol = be.getTubeMoles(i);
                    if (mol <= Mixture.EPSILON_MOLES) continue;
                    float cx = (3.3f + i * 1.88f) * P;
                    int rgb = be.getTubeLiquidColor(i);
                    float r = ((rgb >> 16) & 0xFF) / 255f;
                    float g = ((rgb >> 8) & 0xFF) / 255f;
                    float b = (rgb & 0xFF) / 255f;
                    float h = (float) Math.min(5.8f, 1.6f + mol * 12.0f);
                    drawBox(ps, liq, cx - 0.48f * P, 1.25f * P, 7.52f * P, cx + 0.48f * P, (1.25f + h) * P, 8.48f * P, r, g, b, 0.86f, light);
                }
            }

            // 【第 3 阶段】透明玻璃试管外壁（最后获取并绘制，接受木架深度遮挡且清晰通透）
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            for (int i = 0; i < TestTubeRackBlockEntity.SLOT_COUNT; i++) {
                if (be.getTube(i).isEmpty()) continue;
                float cx = (3.3f + i * 1.88f) * P;
                drawBox(ps, glass, cx - 0.62f * P, 1.05f * P, 7.38f * P, cx + 0.62f * P, 9.5f * P, 8.62f * P, 0.84f, 0.94f, 1.0f, 0.30f, light);
            }
            ps.popPose();
        }
    }

    // ========= 3. 陶瓷研钵与研杵 =========
    public static class MortarPestleRenderer implements BlockEntityRenderer<MortarPestleBlockEntity> {
        public MortarPestleRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(MortarPestleBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, MortarPestleBlock.ON_BENCH), 0);
            if (st.hasProperty(MortarPestleBlock.FACING)) {
                rotateFacing(ps, st.getValue(MortarPestleBlock.FACING));
            }
            VertexConsumer vc = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, vc, 5.0f * P, 0f, 5.0f * P, 11.0f * P, 1.8f * P, 11.0f * P, 0.92f, 0.92f, 0.90f, 1f, light);
            drawHollowOpenGlass(ps, vc, 4.2f * P, 1.8f * P, 4.2f * P, 11.8f * P, 5.2f * P, 11.8f * P, 0.95f * P, 0.95f, 0.95f, 0.93f, 1f, light);
            if (!be.getContents().isEmpty()) {
                int rgb = be.getCachedColor();
                float r = ((rgb >> 16) & 0xFF) / 255f;
                float g = ((rgb >> 8) & 0xFF) / 255f;
                float b = (rgb & 0xFF) / 255f;
                float h = be.isFinePowder() ? 3.2f : 3.9f;
                drawBox(ps, vc, 5.2f * P, 2.2f * P, 5.2f * P, 10.8f * P, h * P, 10.8f * P, r, g, b, 1f, light);
            }
            ps.pushPose();
            ps.translate(8.5f * P, 3.0f * P, 8.0f * P);
            ps.mulPose(Axis.ZP.rotationDegrees(-32f));
            drawBox(ps, vc, -0.8f * P, 0f, -0.8f * P, 0.8f * P, 6.2f * P, 0.8f * P, 0.93f, 0.93f, 0.91f, 1f, light);
            ps.popPose();
            ps.popPose();
        }
    }

    // ========= 4. 陶瓷坩埚 =========
    public static class CrucibleRenderer implements BlockEntityRenderer<CrucibleBlockEntity> {
        public CrucibleRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(CrucibleBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            ps.pushPose();
            ps.translate(0, benchOffset(be.getBlockState(), CrucibleBlock.ON_BENCH), 0);
            VertexConsumer vc = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            float hotTint = be.isHot() ? 0.35f : 0.0f;
            drawBox(ps, vc, 5.4f * P, 0f, 5.4f * P, 10.6f * P, 2.0f * P, 10.6f * P, 0.94f, 0.92f - hotTint, 0.88f - hotTint, 1f, light);
            drawHollowOpenGlass(ps, vc, 4.8f * P, 2.0f * P, 4.8f * P, 11.2f * P, 5.4f * P, 11.2f * P, 0.7f * P, 0.96f, 0.94f - hotTint, 0.90f - hotTint, 1f, light);
            if (!be.getContents().isEmpty()) {
                int rgb = be.getCachedColor();
                drawBox(ps, vc, 5.5f * P, 2.4f * P, 5.5f * P, 10.5f * P, 4.4f * P, 10.5f * P,
                        ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f, 1f, light);
            }
            ps.popPose();
        }
    }

    // ========= 5. 加热磁力搅拌器 / 水浴锅 / 油沙浴锅 =========
    public static class LabHeaterRenderer implements BlockEntityRenderer<LabHeaterBlockEntity> {
        public LabHeaterRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(LabHeaterBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, LabHeaterBlock.ON_BENCH), 0);
            rotateFacing(ps, st.getValue(LabHeaterBlock.FACING));
            boolean on = be.isHeatingActive();

            // 【第 1 阶段】全部实体金属外壳与控温面板
            VertexConsumer vc = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            switch (be.getHeaterKind()) {
                case HOTPLATE_STIRRER -> {
                    drawBox(ps, vc, 1.5f * P, 0f, 1.5f * P, 14.5f * P, 5.2f * P, 14.5f * P, 0.16f, 0.28f, 0.42f, 1f, light);
                    drawBox(ps, vc, 2.2f * P, 5.2f * P, 2.2f * P, 13.8f * P, 6.4f * P, 13.8f * P,
                            on ? 0.96f : 0.88f, on ? 0.72f : 0.90f, on ? 0.65f : 0.92f, 1f, light);
                    drawBox(ps, vc, 2.8f * P, 2.2f * P, 14.5f * P, 7.6f * P, 4.2f * P, 14.75f * P,
                            on ? 0.12f : 0.08f, on ? 0.78f : 0.18f, on ? 0.56f : 0.24f, 1f, light);
                    drawBox(ps, vc, 9.2f * P, 2.0f * P, 14.5f * P, 10.8f * P, 3.6f * P, 15.2f * P, 0.86f, 0.88f, 0.92f, 1f, light);
                    drawBox(ps, vc, 11.6f * P, 2.0f * P, 14.5f * P, 13.2f * P, 3.6f * P, 15.2f * P, 0.86f, 0.88f, 0.92f, 1f, light);
                }
                case WATER_BATH -> {
                    drawHollowOpenGlass(ps, vc, 1.2f * P, 0f, 1.2f * P, 14.8f * P, 9.5f * P, 14.8f * P, 1.2f * P, 0.80f, 0.84f, 0.88f, 1f, light);
                    drawBox(ps, vc, 3.0f * P, 2.5f * P, 14.8f * P, 13.0f * P, 6.2f * P, 15.3f * P, 0.18f, 0.31f, 0.44f, 1f, light);
                    drawBox(ps, vc, 4.2f * P, 3.6f * P, 15.3f * P, 9.0f * P, 5.2f * P, 15.5f * P,
                            on ? 0.95f : 0.16f, on ? 0.32f : 0.25f, on ? 0.18f : 0.30f, 1f, light);
                }
                case CHILLER_BATH -> {
                    // 银灰不锈钢压缩机槽体与顶部保温边沿
                    drawHollowOpenGlass(ps, vc, 1.0f * P, 0f, 1.0f * P, 15.0f * P, 9.6f * P, 15.0f * P, 1.3f * P, 0.72f, 0.77f, 0.83f, 1f, light);
                    // 正面深蓝制冷控温面板与压缩机散热格栅
                    drawBox(ps, vc, 2.4f * P, 2.0f * P, 15.0f * P, 13.6f * P, 6.8f * P, 15.45f * P, 0.12f, 0.22f, 0.35f, 1f, light);
                    // 左侧散热百叶条
                    drawBox(ps, vc, 0.7f * P, 1.6f * P, 3.0f * P, 1.0f * P, 2.6f * P, 13.0f * P, 0.22f, 0.28f, 0.36f, 1f, light);
                    drawBox(ps, vc, 0.7f * P, 3.4f * P, 3.0f * P, 1.0f * P, 4.4f * P, 13.0f * P, 0.22f, 0.28f, 0.36f, 1f, light);
                    drawBox(ps, vc, 0.7f * P, 5.2f * P, 3.0f * P, 1.0f * P, 6.2f * P, 13.0f * P, 0.22f, 0.28f, 0.36f, 1f, light);
                    // 冰蓝数显屏（开机制冷冰蓝 / 加热橙红 / 关机暗灰）
                    boolean cooling = on && be.getTargetTempC() < 24.5;
                    boolean heating = on && be.getTargetTempC() > 25.5;
                    drawBox(ps, vc, 3.4f * P, 3.4f * P, 15.45f * P, 9.6f * P, 5.5f * P, 15.6f * P,
                            cooling ? 0.18f : (heating ? 0.96f : 0.10f),
                            cooling ? 0.78f : (heating ? 0.45f : 0.18f),
                            cooling ? 0.98f : (heating ? 0.18f : 0.24f),
                            1f, on ? 0xF000F0 : light);
                    // 右侧旋钮
                    drawBox(ps, vc, 10.6f * P, 3.4f * P, 15.45f * P, 12.6f * P, 5.4f * P, 15.9f * P, 0.85f, 0.90f, 0.95f, 1f, light);
                }
                case OIL_SAND_BATH -> {
                    drawHollowOpenGlass(ps, vc, 1.8f * P, 0f, 1.8f * P, 14.2f * P, 8.5f * P, 14.2f * P, 1.1f * P, 0.24f, 0.28f, 0.33f, 1f, light);
                    if (be.isSandMode()) {
                        drawBox(ps, vc, 2.9f * P, 1.1f * P, 2.9f * P, 13.1f * P, 7.8f * P, 13.1f * P, 0.88f, 0.78f, 0.52f, 1f, light);
                    }
                    drawBox(ps, vc, 4.0f * P, 2.0f * P, 14.2f * P, 12.0f * P, 4.8f * P, 14.6f * P,
                            on ? 0.92f : 0.16f, on ? 0.48f : 0.22f, 0.14f, 1f, light);
                }
            }

            // 【第 2 阶段】半透明浴液（水浴蓝水 / 硅油琥珀液）
            if (be.getHeaterKind() == LabHeaterBlock.HeaterKind.WATER_BATH) {
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, liq, 2.4f * P, 1.2f * P, 2.4f * P, 13.6f * P, 8.5f * P, 13.6f * P, 0.35f, 0.74f, 0.92f, 0.76f, light);
            } else if (be.getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, liq, 2.3f * P, 1.3f * P, 2.3f * P, 13.7f * P, 8.6f * P, 13.7f * P, 0.22f, 0.84f, 0.98f, 0.80f, light);
            } else if (be.getHeaterKind() == LabHeaterBlock.HeaterKind.OIL_SAND_BATH && !be.isSandMode()) {
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, liq, 2.9f * P, 1.1f * P, 2.9f * P, 13.1f * P, 7.6f * P, 13.1f * P, 0.88f, 0.68f, 0.22f, 0.84f, light);
            }
            ps.popPose();
        }
    }

    // ========= 6. 酒精灯 =========
    public static class AlcoholLampRenderer implements BlockEntityRenderer<AlcoholLampBlockEntity> {
        public AlcoholLampRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(AlcoholLampBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            ps.pushPose();
            ps.translate(0, benchOffset(be.getBlockState(), AlcoholLampBlock.ON_BENCH), 0);

            // 【第 1 阶段】不透明实体（灯芯座 / 棉芯 / 火焰 / 灯帽）
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, solid, 6.8f * P, 5.2f * P, 6.8f * P, 9.2f * P, 6.6f * P, 9.2f * P, 0.92f, 0.92f, 0.90f, 1f, light);
            drawBox(ps, solid, 7.65f * P, 6.6f * P, 7.65f * P, 8.35f * P, 7.7f * P, 8.35f * P, 0.85f, 0.80f, 0.70f, 1f, light);
            if (be.isLit()) {
                drawBox(ps, solid, 7.3f * P, 7.6f * P, 7.3f * P, 8.7f * P, 9.8f * P, 8.7f * P, 1.0f, 0.72f, 0.16f, 1f, 0xF000F0);
            } else {
                drawBox(ps, solid, 6.5f * P, 6.5f * P, 6.5f * P, 9.5f * P, 8.6f * P, 9.5f * P, 0.78f, 0.65f, 0.28f, 1f, light);
            }

            // 【第 2 阶段】内部酒精液面
            float fill = (float) Math.min(1.0, be.getEthanolMoles() / 2.5);
            if (fill > 0.02f) {
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, liq, 5.2f * P, 0.4f * P, 5.2f * P, 10.8f * P, (0.4f + 3.8f * fill) * P, 10.8f * P, 0.72f, 0.88f, 0.98f, 0.68f, light);
            }

            // 【第 3 阶段】透明玻璃壶身
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawBox(ps, glass, 4.7f * P, 0f, 4.7f * P, 11.3f * P, 5.2f * P, 11.3f * P, 0.84f, 0.94f, 1.0f, 0.28f, light);
            ps.popPose();
        }
    }

    // ========= 7. 高温马弗炉 =========
    public static class MuffleFurnaceRenderer implements BlockEntityRenderer<MuffleFurnaceBlockEntity> {
        public MuffleFurnaceRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(MuffleFurnaceBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, MuffleFurnaceBlock.ON_BENCH), 0);
            rotateFacing(ps, st.getValue(MuffleFurnaceBlock.FACING));
            VertexConsumer vc = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, vc, 1.0f * P, 0.8f * P, 1.0f * P, 15.0f * P, 13.8f * P, 14.5f * P, 0.18f, 0.30f, 0.44f, 1f, light);
            drawBox(ps, vc, 1.5f * P, 0f, 1.5f * P, 3.8f * P, 0.8f * P, 3.8f * P, 0.12f, 0.18f, 0.24f, 1f, light);
            drawBox(ps, vc, 12.2f * P, 0f, 1.5f * P, 14.5f * P, 0.8f * P, 3.8f * P, 0.12f, 0.18f, 0.24f, 1f, light);
            drawBox(ps, vc, 1.5f * P, 0f, 11.7f * P, 3.8f * P, 0.8f * P, 14.0f * P, 0.12f, 0.18f, 0.24f, 1f, light);
            drawBox(ps, vc, 12.2f * P, 0f, 11.7f * P, 14.5f * P, 0.8f * P, 14.0f * P, 0.12f, 0.18f, 0.24f, 1f, light);
            float heat = (float) Math.max(0.0, Math.min(1.0, (be.getCurrentTempC() - 250.0) / 700.0));
            drawBox(ps, vc, 2.2f * P, 3.2f * P, 14.5f * P, 10.6f * P, 12.2f * P, 15.2f * P, 0.84f, 0.87f, 0.90f, 1f, light);
            drawBox(ps, vc, 3.5f * P, 5.2f * P, 15.2f * P, 9.3f * P, 10.4f * P, 15.4f * P,
                    0.20f + 0.80f * heat, 0.22f + 0.24f * heat, 0.25f - 0.18f * heat, 1f, heat > 0.2f ? 0xF000F0 : light);
            drawBox(ps, vc, 11.2f * P, 4.0f * P, 14.5f * P, 14.2f * P, 10.8f * P, 14.9f * P, 0.10f, 0.16f, 0.22f, 1f, light);
            drawBox(ps, vc, 11.7f * P, 8.2f * P, 14.9f * P, 13.7f * P, 9.8f * P, 15.1f * P,
                    be.isRunning() ? 1.0f : 0.2f, be.isRunning() ? 0.35f : 0.65f, 0.20f, 1f, 0xF000F0);
            ps.popPose();
        }
    }

    // ========= 8. 硅胶层析柱 =========
    public static class ChromatographyColumnRenderer implements BlockEntityRenderer<ChromatographyColumnBlockEntity> {
        public ChromatographyColumnRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(ChromatographyColumnBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, ChromatographyColumnBlock.ON_BENCH), 0);
            if (st.hasProperty(ChromatographyColumnBlock.FACING)) {
                rotateFacing(ps, st.getValue(ChromatographyColumnBlock.FACING));
            }

            // 【第 1 阶段】铁架台 + 硅胶柱床 + 彩色色谱带 + 底部 PTFE 旋塞
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, solid, 2.5f * P, 0f, 5.5f * P, 13.5f * P, 0.8f * P, 10.5f * P, 0.22f, 0.28f, 0.36f, 1f, light);
            drawBox(ps, solid, 3.6f * P, 0.8f * P, 7.6f * P, 4.4f * P, 16.0f * P, 8.4f * P, 0.72f, 0.76f, 0.80f, 1f, light);
            drawBox(ps, solid, 4.4f * P, 10.5f * P, 7.7f * P, 6.4f * P, 11.2f * P, 8.3f * P, 0.62f, 0.66f, 0.72f, 1f, light);
            drawBox(ps, solid, 6.8f * P, 3.2f * P, 6.8f * P, 9.2f * P, 11.2f * P, 9.2f * P, 0.94f, 0.93f, 0.88f, 1f, light);
            List<Integer> bands = be.getBandColors();
            for (int i = 0; i < bands.size(); i++) {
                int rgb = bands.get(i);
                float y = (4.2f + i * 1.45f) * P;
                drawBox(ps, solid, 6.72f * P, y, 6.72f * P, 9.28f * P, y + 0.75f * P, 9.28f * P,
                        ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f, 1f, light);
            }
            drawBox(ps, solid, 6.0f * P, 1.8f * P, 7.2f * P, 10.6f * P, 2.8f * P, 8.8f * P, 0.95f, 0.95f, 0.96f, 1f, light);

            // 【第 2 阶段】洗脱剂透明液层
            VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
            drawBox(ps, liq, 6.8f * P, 11.2f * P, 6.8f * P, 9.2f * P, 14.0f * P, 9.2f * P, 0.68f, 0.86f, 0.96f, 0.65f, light);

            // 【第 3 阶段】透明玻璃柱壁与滴液嘴
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawBox(ps, glass, 6.4f * P, 2.8f * P, 6.4f * P, 9.6f * P, 15.6f * P, 9.6f * P, 0.84f, 0.94f, 1.0f, 0.28f, light);
            drawBox(ps, glass, 7.6f * P, 0.8f * P, 7.6f * P, 8.4f * P, 1.8f * P, 8.4f * P, 0.84f, 0.94f, 1.0f, 0.36f, light);
            ps.popPose();
        }
    }

    // ========= 9. 索氏提取器 =========
    public static class SoxhletExtractorRenderer implements BlockEntityRenderer<SoxhletExtractorBlockEntity> {
        public SoxhletExtractorRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(SoxhletExtractorBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, SoxhletExtractorBlock.ON_BENCH), 0);
            if (st.hasProperty(SoxhletExtractorBlock.FACING)) {
                rotateFacing(ps, st.getValue(SoxhletExtractorBlock.FACING));
            }

            // 【第 1 阶段】不透明滤纸套管
            if (be.getRemainingExtractMoles() > 0.01) {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.8f * P, 6.4f * P, 6.8f * P, 9.2f * P, 10.2f * P, 9.2f * P, 0.93f, 0.88f, 0.74f, 1f, light);
            }

            // 【第 2 阶段】瓶底萃取液 & 提取室动态虹吸液面
            if (!be.getFlaskExtract().isEmpty() || be.getSiphonLevel() > 0.02f) {
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                if (!be.getFlaskExtract().isEmpty()) {
                    drawBox(ps, liq, 5.4f * P, 0.8f * P, 5.4f * P, 10.6f * P, 3.2f * P, 10.6f * P, 0.72f, 0.56f, 0.22f, 0.82f, light);
                }
                if (be.getSiphonLevel() > 0.02f) {
                    drawBox(ps, liq, 6.1f * P, 6.2f * P, 6.1f * P, 9.9f * P, (6.2f + 4.4f * be.getSiphonLevel()) * P, 9.9f * P, 0.82f, 0.72f, 0.30f, 0.72f, light);
                }
            }

            // 【第 3 阶段】透明玻璃主体 + 侧边蒸汽导管 & 虹吸管 + 顶部球形冷凝管
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawBox(ps, glass, 4.8f * P, 0.2f * P, 4.8f * P, 11.2f * P, 5.2f * P, 11.2f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
            drawBox(ps, glass, 5.8f * P, 5.8f * P, 5.8f * P, 10.2f * P, 11.6f * P, 10.2f * P, 0.84f, 0.94f, 1.0f, 0.28f, light);
            drawBox(ps, glass, 10.2f * P, 5.0f * P, 7.6f * P, 11.2f * P, 11.2f * P, 8.4f * P, 0.84f, 0.94f, 1.0f, 0.36f, light);
            drawBox(ps, glass, 4.8f * P, 5.2f * P, 7.7f * P, 5.8f * P, 10.4f * P, 8.3f * P, 0.84f, 0.94f, 1.0f, 0.36f, light);
            drawBox(ps, glass, 6.5f * P, 11.6f * P, 6.5f * P, 9.5f * P, 16.0f * P, 9.5f * P, 0.80f, 0.93f, 1.0f, 0.32f, light);
            ps.popPose();
        }
    }

    // ========= 10. 升华装置 =========
    public static class SublimationApparatusRenderer implements BlockEntityRenderer<SublimationApparatusBlockEntity> {
        public SublimationApparatusRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(SublimationApparatusBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, SublimationApparatusBlock.ON_BENCH), 0);
            if (st.hasProperty(SublimationApparatusBlock.FACING)) {
                rotateFacing(ps, st.getValue(SublimationApparatusBlock.FACING));
            }

            // 【第 1 阶段】蒸发皿 + 粗品 + 冰蓝冷指 + 析出结晶
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, solid, 4.0f * P, 0f, 4.0f * P, 12.0f * P, 2.2f * P, 12.0f * P, 0.94f, 0.94f, 0.92f, 1f, light);
            if (!be.getCrudeMix().isEmpty()) {
                drawBox(ps, solid, 5.0f * P, 2.0f * P, 5.0f * P, 11.0f * P, 3.0f * P, 11.0f * P, 0.72f, 0.68f, 0.62f, 1f, light);
            }
            drawBox(ps, solid, 6.8f * P, 5.5f * P, 6.8f * P, 9.2f * P, 12.5f * P, 9.2f * P, 0.62f, 0.86f, 0.98f, 1f, light);
            if (!be.getSublimateCrystals().isEmpty()) {
                drawBox(ps, solid, 6.2f * P, 5.8f * P, 6.2f * P, 9.8f * P, 8.8f * P, 9.8f * P, 0.98f, 0.99f, 1.0f, 1f, light);
            }

            // 【第 2 阶段】外层透明玻璃升华罩
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawBox(ps, glass, 4.5f * P, 2.2f * P, 4.5f * P, 11.5f * P, 11.5f * P, 11.5f * P, 0.84f, 0.94f, 1.0f, 0.26f, light);
            ps.popPose();
        }
    }

    // ========= 11. 磨口玻璃干燥器 =========
    public static class DesiccatorRenderer implements BlockEntityRenderer<DesiccatorBlockEntity> {
        public DesiccatorRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public boolean shouldRenderOffScreen(DesiccatorBlockEntity be) {
            return be.getVacuumPumpPos() != null;
        }

        @Override
        public void render(DesiccatorBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            float yOff = benchOffset(be.getBlockState(), DesiccatorBlock.ON_BENCH);
            ps.pushPose();
            ps.translate(0, yOff, 0);

            // 【第 1 阶段】底部变色硅胶珠 + 多孔瓷隔板 + 中空磨口法兰边
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            float dry = be.getSilicaDryness() / 100.0f;
            float sr = 0.92f - 0.72f * dry;
            float sg = 0.42f + 0.06f * dry;
            float sb = 0.65f + 0.30f * dry;
            drawBox(ps, solid, 4.2f * P, 0.6f * P, 4.2f * P, 11.8f * P, 2.6f * P, 11.8f * P, sr, sg, sb, 1f, light);
            drawBox(ps, solid, 3.6f * P, 4.0f * P, 3.6f * P, 12.4f * P, 4.7f * P, 12.4f * P, 0.92f, 0.92f, 0.90f, 1f, light);
            drawHollowRim(ps, solid, 2.4f * P, 7.8f * P, 2.4f * P, 13.6f * P, 8.7f * P, 13.6f * P, 1.0f * P, 0.84f, 0.90f, 0.94f, 1f, light);

            // 【第 2 阶段】透明厚壁玻璃筒身与圆顶盖
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawHollowOpenGlass(ps, glass, 3.0f * P, 0f, 3.0f * P, 13.0f * P, 8.2f * P, 13.0f * P, 0.5f * P, 0.82f, 0.93f, 0.99f, 0.28f, light);
            drawBox(ps, glass, 3.4f * P, 8.7f * P, 3.4f * P, 12.6f * P, 11.2f * P, 12.6f * P, 0.84f, 0.94f, 1.0f, 0.30f, light);
            drawBox(ps, glass, 7.0f * P, 11.2f * P, 7.0f * P, 9.0f * P, 12.8f * P, 9.0f * P, 0.86f, 0.95f, 1.0f, 0.42f, light);
            ps.popPose();

            if (be.getVacuumPumpPos() != null) {
                TubingRenderHelper.renderVacuumTube(ps, buf, be.getBlockPos(),
                        8.0f * P, 12.2f * P + yOff, 8.0f * P, be.getVacuumPumpPos(), be.isUnderVacuum(), light);
            }
        }
    }

    // ========= 12. 真空干燥箱 / 鼓风烘箱 =========
    public static class VacuumOvenRenderer implements BlockEntityRenderer<VacuumOvenBlockEntity> {
        public VacuumOvenRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public boolean shouldRenderOffScreen(VacuumOvenBlockEntity be) {
            return be.getVacuumPumpPos() != null;
        }

        @Override
        public void render(VacuumOvenBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            float yOff = benchOffset(st, VacuumOvenBlock.ON_BENCH);
            ps.pushPose();
            ps.translate(0, yOff, 0);
            rotateFacing(ps, st.getValue(VacuumOvenBlock.FACING));
            VertexConsumer vc = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, vc, 1.0f * P, 0.6f * P, 1.0f * P, 15.0f * P, 13.4f * P, 14.5f * P, 0.82f, 0.86f, 0.90f, 1f, light);
            drawBox(ps, vc, 1.0f * P, 0.6f * P, 1.0f * P, 15.0f * P, 2.8f * P, 14.7f * P, 0.16f, 0.30f, 0.45f, 1f, light);
            drawBox(ps, vc, 2.2f * P, 3.6f * P, 14.5f * P, 10.6f * P, 12.0f * P, 15.1f * P, 0.24f, 0.34f, 0.44f, 1f, light);
            drawBox(ps, vc, 3.2f * P, 4.6f * P, 15.1f * P, 9.6f * P, 11.0f * P, 15.3f * P,
                    be.isPowerOn() ? 0.88f : 0.62f, be.isPowerOn() ? 0.78f : 0.72f, 0.62f, 1f, light);
            drawBox(ps, vc, 11.4f * P, 4.0f * P, 14.5f * P, 14.2f * P, 11.6f * P, 14.9f * P, 0.14f, 0.24f, 0.36f, 1f, light);
            drawBox(ps, vc, 11.9f * P, 9.0f * P, 14.9f * P, 13.7f * P, 10.8f * P, 15.15f * P,
                    be.isVacuumMode() ? 0.30f : 0.95f, be.isVacuumMode() ? 0.82f : 0.68f, 0.95f, 1f, 0xF000F0);
            ps.popPose();

            if (be.getVacuumPumpPos() != null) {
                float[] vxz = ReactionFlaskRenderer.rotateLocalXZSouthBase(13.0f * P, 8.0f * P, st.getValue(VacuumOvenBlock.FACING));
                TubingRenderHelper.renderVacuumTube(ps, buf, be.getBlockPos(),
                        vxz[0], 12.5f * P + yOff, vxz[1], be.getVacuumPumpPos(), be.isUnderVacuum(), light);
            }
        }
    }

    // ========= 13. 旋片式高真空油泵 =========
    public static class OilVacuumPumpRenderer implements BlockEntityRenderer<OilVacuumPumpBlockEntity> {
        public OilVacuumPumpRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(OilVacuumPumpBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, OilVacuumPumpBlock.ON_BENCH), 0);
            rotateFacing(ps, st.getValue(OilVacuumPumpBlock.FACING));
            VertexConsumer vc = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, vc, 1.5f * P, 0f, 2.5f * P, 14.5f * P, 1.4f * P, 13.5f * P, 0.15f, 0.17f, 0.20f, 1f, light);
            drawBox(ps, vc, 2.0f * P, 1.4f * P, 3.8f * P, 8.5f * P, 8.4f * P, 12.2f * P, 0.14f, 0.22f, 0.32f, 1f, light);
            drawBox(ps, vc, 8.5f * P, 1.4f * P, 3.4f * P, 14.0f * P, 8.8f * P, 12.6f * P, 0.24f, 0.28f, 0.34f, 1f, light);
            float oil = be.getOilHealth() / 100.0f;
            drawBox(ps, vc, 10.2f * P, 3.6f * P, 12.6f * P, 12.4f * P, 5.8f * P, 12.8f * P,
                    0.85f, 0.72f * oil + 0.15f, 0.28f * oil, 1f, light);
            drawBox(ps, vc, 10.4f * P, 8.8f * P, 6.8f * P, 12.4f * P, 11.2f * P, 9.2f * P, 0.78f, 0.82f, 0.86f, 1f, light);
            drawBox(ps, vc, 5.5f * P, 8.4f * P, 7.4f * P, 10.0f * P, 10.2f * P, 8.6f * P, 0.20f, 0.22f, 0.26f, 1f, light);
            drawBox(ps, vc, 3.2f * P, 6.2f * P, 12.2f * P, 4.4f * P, 7.2f * P, 12.4f * P,
                    be.isPowerOn() ? 0.18f : 0.35f, be.isPowerOn() ? 0.95f : 0.15f, 0.22f, 1f, be.isPowerOn() ? 0xF000F0 : light);
            ps.popPose();
        }
    }

    // ========= 14. Schlenk 双排管 =========
    public static class SchlenkLineRenderer implements BlockEntityRenderer<SchlenkLineBlockEntity> {
        public SchlenkLineRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public boolean shouldRenderOffScreen(SchlenkLineBlockEntity be) {
            return be.getVacuumPumpPos() != null || be.getGasCylinderPos() != null;
        }

        @Override
        public void render(SchlenkLineBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            float yOff = benchOffset(st, SchlenkLineBlock.ON_BENCH);
            ps.pushPose();
            ps.translate(0, yOff, 0);
            rotateFacing(ps, st.getValue(SchlenkLineBlock.FACING));

            // 【第 1 阶段】两侧支架立杆 + 3 组红褐色三通旋塞 + 鼓泡器硅油
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, solid, 0.8f * P, 0f, 6.5f * P, 2.2f * P, 14.5f * P, 9.5f * P, 0.55f, 0.60f, 0.66f, 1f, light);
            drawBox(ps, solid, 13.8f * P, 0f, 6.5f * P, 15.2f * P, 14.5f * P, 9.5f * P, 0.55f, 0.60f, 0.66f, 1f, light);
            for (int i = 0; i < 3; i++) {
                float cx = (4.2f + i * 3.8f) * P;
                drawBox(ps, solid, cx - 0.65f * P, 8.6f * P, 7.4f * P, cx + 0.65f * P, 10.8f * P, 8.6f * P, 0.82f, 0.36f, 0.16f, 1f, light);
            }
            drawBox(ps, solid, 12.6f * P, 1.4f * P, 7.0f * P, 14.2f * P, 3.0f * P, 9.0f * P, 0.86f, 0.68f, 0.26f, 1f, light);

            // 【第 2 阶段】全部透明玻璃双排管与油鼓泡器外壳
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawBox(ps, glass, 1.5f * P, 10.6f * P, 7.0f * P, 14.5f * P, 12.6f * P, 9.0f * P, 0.84f, 0.94f, 1.0f, 0.34f, light);
            drawBox(ps, glass, 1.5f * P, 6.8f * P, 7.0f * P, 14.5f * P, 8.8f * P, 9.0f * P,
                    be.isAnhydrousReady() ? 0.45f : 0.84f, 0.95f, be.isAnhydrousReady() ? 0.72f : 1.0f, 0.38f, light);
            for (int i = 0; i < 3; i++) {
                float cx = (4.2f + i * 3.8f) * P;
                drawBox(ps, glass, cx - 0.4f * P, 4.4f * P, 7.6f * P, cx + 0.4f * P, 6.8f * P, 8.4f * P, 0.84f, 0.94f, 1.0f, 0.36f, light);
            }
            drawBox(ps, glass, 12.4f * P, 1.2f * P, 6.8f * P, 14.4f * P, 6.0f * P, 9.2f * P, 0.86f, 0.94f, 0.98f, 0.32f, light);
            ps.popPose();

            Direction sf = st.getValue(SchlenkLineBlock.FACING);
            if (be.getVacuumPumpPos() != null) {
                float[] vxz = ReactionFlaskRenderer.rotateLocalXZSouthBase(2.0f * P, 8.0f * P, sf);
                TubingRenderHelper.renderVacuumTube(ps, buf, be.getBlockPos(),
                        vxz[0], 11.6f * P + yOff, vxz[1], be.getVacuumPumpPos(), be.isVacuumReady(), light);
            }
            if (be.getGasCylinderPos() != null) {
                float[] gxz = ReactionFlaskRenderer.rotateLocalXZSouthBase(14.0f * P, 8.0f * P, sf);
                TubingRenderHelper.renderThickGasTube(ps, buf, be.getBlockPos(),
                        gxz[0], 7.8f * P + yOff, gxz[1], be.getGasCylinderPos(), be.isGasFlowing(), be.getInertGasSmiles(), light);
            }
        }
    }

    // ========= 15. 冰水浴 / 低温冷却浴 =========
    public static class IceBathRenderer implements BlockEntityRenderer<IceBathBlockEntity> {
        public IceBathRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(IceBathBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            ps.pushPose();
            ps.translate(0, benchOffset(st, IceBathBlock.ON_BENCH), 0);

            // 【第 1 阶段】不锈钢杜瓦槽体 + 蓝白沿边 + 浮冰块
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawHollowOpenGlass(ps, solid, 1.5f * P, 0f, 1.5f * P, 14.5f * P, 8.4f * P, 14.5f * P, 1.2f * P, 0.76f, 0.82f, 0.88f, 1f, light);
            drawHollowRim(ps, solid, 1.3f * P, 8.2f * P, 1.3f * P, 14.7f * P, 8.9f * P, 14.7f * P, 1.4f * P, 0.24f, 0.52f, 0.78f, 1f, light);
            if (be.isActive() && be.getMode() != IceBathBlockEntity.CryoMode.LIQUID_NITROGEN) {
                drawBox(ps, solid, 3.2f * P, 6.8f * P, 3.4f * P, 5.4f * P, 8.0f * P, 5.4f * P, 0.90f, 0.97f, 1.0f, 1f, light);
                drawBox(ps, solid, 10.6f * P, 6.7f * P, 10.2f * P, 12.6f * P, 7.9f * P, 12.4f * P, 0.92f, 0.98f, 1.0f, 1f, light);
                drawBox(ps, solid, 10.4f * P, 6.9f * P, 3.6f * P, 12.2f * P, 7.8f * P, 5.2f * P, 0.88f, 0.96f, 1.0f, 1f, light);
                drawBox(ps, solid, 3.4f * P, 6.8f * P, 10.5f * P, 5.2f * P, 7.9f * P, 12.3f * P, 0.92f, 0.98f, 1.0f, 1f, light);
            }

            // 【第 2 阶段】低温冷浴半透明液体
            if (be.isActive()) {
                int rgb = be.getMode().getColorRgb();
                float r = ((rgb >> 16) & 0xFF) / 255f;
                float g = ((rgb >> 8) & 0xFF) / 255f;
                float b = (rgb & 0xFF) / 255f;
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, liq, 2.7f * P, 1.2f * P, 2.7f * P, 13.3f * P, 7.6f * P, 13.3f * P, r, g, b, 0.76f, light);
            }
            ps.popPose();
        }
    }

    // ========= 16. 316L 不锈钢高压加氢反应釜 =========
    public static class AutoclaveRenderer implements BlockEntityRenderer<AutoclaveBlockEntity> {
        public AutoclaveRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public boolean shouldRenderOffScreen(AutoclaveBlockEntity be) {
            return be.hasGasTubing() || be.hasVacuumTubing();
        }

        @Override
        public void render(AutoclaveBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            FlaskMount mount = st.hasProperty(ReactionFlaskBlock.MOUNT)
                    ? st.getValue(ReactionFlaskBlock.MOUNT) : FlaskMount.BENCH;
            Direction facing = st.hasProperty(ReactionFlaskBlock.FACING)
                    ? st.getValue(ReactionFlaskBlock.FACING) : Direction.SOUTH;
            float yShift = (mount == FlaskMount.LOW_BENCH || mount == FlaskMount.LOW_MANTLE) ? -0.5f : 0.0f;

            ps.pushPose();
            ps.translate(0, yShift, 0);
            rotateFacing(ps, facing);

            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            // 1. 底部加热炉座与工业控温屏
            drawBox(ps, solid, 2.0f * P, 0f, 2.0f * P, 14.0f * P, 4.4f * P, 14.0f * P, 0.16f, 0.25f, 0.36f, 1f, light);
            boolean hot = (be.getHeaterTargetTempK() - 273.15) > 35.0;
            boolean pressurized = be.getMixture().getPressurePa() >= 250_000.0;
            drawBox(ps, solid, 4.0f * P, 1.4f * P, 14.0f * P, 9.5f * P, 3.3f * P, 14.25f * P,
                    hot ? 0.92f : 0.14f, hot ? 0.45f : 0.72f, hot ? 0.18f : 0.56f, 1f, 0x00F000F0);
            drawBox(ps, solid, 10.4f * P, 1.8f * P, 14.0f * P, 12.2f * P, 3.0f * P, 14.3f * P,
                    pressurized ? 0.96f : 0.22f, pressurized ? 0.78f : 0.86f, 0.24f, 1f, 0x00F000F0);

            // 2. 316L 拉丝不锈钢高压釜体与厚壁上下法兰
            drawBox(ps, solid, 3.4f * P, 4.4f * P, 3.4f * P, 12.6f * P, 11.2f * P, 12.6f * P, 0.76f, 0.80f, 0.85f, 1f, light);
            drawBox(ps, solid, 2.4f * P, 10.6f * P, 2.4f * P, 13.6f * P, 12.2f * P, 13.6f * P, 0.66f, 0.71f, 0.76f, 1f, light);
            // 6 颗高强紧固法兰螺栓
            float[][] bolts = {{3.1f, 3.1f}, {8.0f, 2.8f}, {12.9f, 3.1f}, {3.1f, 12.9f}, {8.0f, 13.2f}, {12.9f, 12.9f}};
            for (float[] b : bolts) {
                drawBox(ps, solid, (b[0] - 0.55f) * P, 12.2f * P, (b[1] - 0.55f) * P,
                        (b[0] + 0.55f) * P, 13.0f * P, (b[1] + 0.55f) * P, 0.32f, 0.36f, 0.42f, 1f, light);
            }
            // 3. 顶部磁力耦合搅拌驱动头 + 压力表 + 双针阀（进气/放空）
            drawBox(ps, solid, 6.4f * P, 12.2f * P, 6.4f * P, 9.6f * P, 15.6f * P, 9.6f * P, 0.22f, 0.30f, 0.40f, 1f, light);
            // 左侧高压表立管与表盘
            drawBox(ps, solid, 4.0f * P, 12.2f * P, 7.6f * P, 4.8f * P, 14.2f * P, 8.4f * P, 0.72f, 0.76f, 0.80f, 1f, light);
            drawBox(ps, solid, 3.2f * P, 14.0f * P, 7.0f * P, 5.6f * P, 16.0f * P, 9.0f * P, 0.26f, 0.30f, 0.36f, 1f, light);
            drawBox(ps, solid, 3.5f * P, 14.3f * P, 8.95f * P, 5.3f * P, 15.7f * P, 9.12f * P,
                    pressurized ? 0.98f : 0.94f, pressurized ? 0.92f : 0.97f, pressurized ? 0.72f : 0.99f, 1f, 0x00F000F0);
            // 右侧进气针阀与放空手轮
            drawBox(ps, solid, 11.2f * P, 12.2f * P, 7.6f * P, 12.0f * P, 14.4f * P, 8.4f * P, 0.72f, 0.76f, 0.80f, 1f, light);
            drawBox(ps, solid, 10.6f * P, 14.3f * P, 7.2f * P, 12.6f * P, 15.0f * P, 8.8f * P, 0.86f, 0.24f, 0.24f, 1f, light);
            ps.popPose();

            // 4. 3D 厚壁导气橡胶管与真空管渲染
            ReactionFlaskRenderer.renderFlaskTubing(be, ps, buf, light, yShift, facing);
        }
    }

    // ========= 17. 专用丙酮-干冰低温杜瓦浴锅 (-78°C，带低温磁力搅拌底座) =========
    public static class DryIceAcetoneBathRenderer implements BlockEntityRenderer<DryIceAcetoneBathBlockEntity> {
        public DryIceAcetoneBathRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(DryIceAcetoneBathBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            Direction facing = st.hasProperty(DryIceAcetoneBathBlock.FACING)
                    ? st.getValue(DryIceAcetoneBathBlock.FACING) : Direction.SOUTH;
            ps.pushPose();
            ps.translate(0, benchOffset(st, DryIceAcetoneBathBlock.ON_BENCH), 0);
            rotateFacing(ps, facing);

            // 【第 1 阶段】低温磁力搅拌底座 + 双层不锈钢杜瓦槽体 + 深蓝保温防霜护套 + 干冰块
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            // 底部低温磁力搅拌底座
            drawBox(ps, solid, 1.4f * P, 0.0f, 1.4f * P, 14.6f * P, 2.2f * P, 14.6f * P, 0.16f, 0.22f, 0.30f, 1f, light);
            // 前端数字控温屏（冷蓝色发光指示）与磁力搅拌指示灯
            boolean cryo = be.isCryoEffective();
            boolean stir = be.isMagneticStirringActive();
            drawBox(ps, solid, 4.2f * P, 0.55f * P, 14.6f * P, 9.8f * P, 1.75f * P, 14.82f * P,
                    cryo ? 0.18f : 0.25f, cryo ? 0.78f : 0.30f, cryo ? 0.96f : 0.36f, 1f, 0x00F000F0);
            drawBox(ps, solid, 10.6f * P, 0.75f * P, 14.6f * P, 12.2f * P, 1.55f * P, 14.82f * P,
                    stir ? 0.25f : 0.28f, stir ? 0.90f : 0.32f, stir ? 0.45f : 0.36f, 1f, 0x00F000F0);

            // 外层深钴蓝防霜绝热保温杜瓦外壳
            drawHollowOpenGlass(ps, solid, 1.2f * P, 2.2f * P, 1.2f * P, 14.8f * P, 8.6f * P, 14.8f * P,
                    1.3f * P, 0.15f, 0.34f, 0.62f, 1f, light);
            // 顶部加厚拉丝不锈钢杜瓦敞口沿边
            drawHollowRim(ps, solid, 1.0f * P, 8.4f * P, 1.0f * P, 15.0f * P, 9.2f * P, 15.0f * P,
                    1.5f * P, 0.80f, 0.86f, 0.92f, 1f, light);

            // 白色块状干冰颗粒（随干冰余量显示多块浮冰与底部碎干冰）
            int dryIce = be.getDryIcePercent();
            if (be.isPowerOn() && dryIce > 0) {
                float topY = 7.2f * P;
                drawBox(ps, solid, 3.0f * P, topY - 0.8f * P, 3.1f * P, 5.1f * P, topY + 0.5f * P, 5.0f * P, 0.94f, 0.98f, 1.0f, 1f, light);
                drawBox(ps, solid, 10.8f * P, topY - 0.7f * P, 10.6f * P, 12.9f * P, topY + 0.4f * P, 12.7f * P, 0.95f, 0.99f, 1.0f, 1f, light);
                if (dryIce >= 35) {
                    drawBox(ps, solid, 10.5f * P, topY - 0.6f * P, 3.2f * P, 12.5f * P, topY + 0.55f * P, 5.1f * P, 0.92f, 0.97f, 1.0f, 1f, light);
                    drawBox(ps, solid, 3.2f * P, topY - 0.7f * P, 10.7f * P, 5.3f * P, topY + 0.45f * P, 12.6f * P, 0.93f, 0.98f, 1.0f, 1f, light);
                }
                if (dryIce >= 70) {
                    drawBox(ps, solid, 6.8f * P, topY - 0.9f * P, 3.0f * P, 8.9f * P, topY + 0.25f * P, 4.4f * P, 0.96f, 0.99f, 1.0f, 1f, light);
                    drawBox(ps, solid, 6.9f * P, topY - 0.9f * P, 11.4f * P, 9.0f * P, topY + 0.25f * P, 12.8f * P, 0.96f, 0.99f, 1.0f, 1f, light);
                }
            }

            // 【第 2 阶段】半透明低温丙酮/乙腈/乙醇液浴
            if (be.isPowerOn() && be.getSolventPercent() > 0) {
                int rgb = be.getRecipe().getLiquidRgb();
                float r = ((rgb >> 16) & 0xFF) / 255f;
                float g = ((rgb >> 8) & 0xFF) / 255f;
                float b = (rgb & 0xFF) / 255f;
                float liqTop = (2.8f + 4.9f * (be.getSolventPercent() / 100.0f)) * P;
                VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, liq, 2.5f * P, 2.5f * P, 2.5f * P, 13.5f * P, liqTop, 13.5f * P, r, g, b, 0.72f, light);
            }
            ps.popPose();
        }
    }

    // ========= 18. 专用光化学反应灯（高压汞灯 / 365 nm & 450 nm LED） =========
    public static class PhotochemLampRenderer implements BlockEntityRenderer<PhotochemLampBlockEntity> {
        public PhotochemLampRenderer(BlockEntityRendererProvider.Context ctx) {}

        @Override
        public void render(PhotochemLampBlockEntity be, float pt, PoseStack ps, MultiBufferSource buf, int light, int ov) {
            BlockState st = be.getBlockState();
            Direction facing = st.hasProperty(PhotochemLampBlock.FACING)
                    ? st.getValue(PhotochemLampBlock.FACING) : Direction.SOUTH;
            PhotochemLampBlockEntity.LampMode mode = be.getMode();
            boolean lit = mode.isLit();

            ps.pushPose();
            ps.translate(0, benchOffset(st, PhotochemLampBlock.ON_BENCH), 0);
            rotateFacing(ps, facing);

            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            // 1. 底部稳重电源控制器基座
            drawBox(ps, solid, 2.2f * P, 0.0f, 2.4f * P, 13.8f * P, 3.0f * P, 13.2f * P, 0.16f, 0.20f, 0.28f, 1f, light);
            // 前端发光波段指示屏
            int argb = mode.getArgb();
            float lr = ((argb >> 16) & 0xFF) / 255f;
            float lg = ((argb >> 8) & 0xFF) / 255f;
            float lb = (argb & 0xFF) / 255f;
            drawBox(ps, solid, 4.0f * P, 0.9f * P, 13.2f * P, 10.2f * P, 2.2f * P, 13.42f * P,
                    lit ? lr : 0.22f, lit ? lg : 0.26f, lit ? lb : 0.32f, 1f, lit ? 0x00F000F0 : light);
            drawBox(ps, solid, 11.0f * P, 1.1f * P, 13.2f * P, 12.4f * P, 2.0f * P, 13.42f * P,
                    lit ? 0.30f : 0.35f, lit ? 0.92f : 0.20f, lit ? 0.55f : 0.22f, 1f, lit ? 0x00F000F0 : light);

            // 2. 后侧不锈钢散热立柱与悬臂支架
            drawBox(ps, solid, 6.8f * P, 3.0f * P, 3.2f * P, 9.2f * P, 14.4f * P, 5.4f * P, 0.72f, 0.77f, 0.84f, 1f, light);
            drawBox(ps, solid, 6.6f * P, 13.0f * P, 4.4f * P, 9.4f * P, 14.8f * P, 10.8f * P, 0.56f, 0.62f, 0.70f, 1f, light);

            // 3. 铝制散热灯罩与石英冷却套高压灯管（朝前略倾）
            drawBox(ps, solid, 4.2f * P, 8.6f * P, 7.6f * P, 11.8f * P, 13.4f * P, 12.0f * P, 0.22f, 0.27f, 0.36f, 1f, light);
            // 两侧防眩遮光翼片
            drawBox(ps, solid, 3.8f * P, 8.2f * P, 11.4f * P, 4.6f * P, 13.6f * P, 13.2f * P, 0.18f, 0.22f, 0.30f, 1f, light);
            drawBox(ps, solid, 11.4f * P, 8.2f * P, 11.4f * P, 12.2f * P, 13.6f * P, 13.2f * P, 0.18f, 0.22f, 0.30f, 1f, light);
            // 发光石英灯管/紫外 LED 矩阵窗口
            drawBox(ps, solid, 5.0f * P, 9.2f * P, 11.85f * P, 11.0f * P, 12.8f * P, 12.35f * P,
                    lit ? Math.min(1f, lr + 0.22f) : 0.58f,
                    lit ? Math.min(1f, lg + 0.22f) : 0.62f,
                    lit ? Math.min(1f, lb + 0.22f) : 0.68f,
                    1f, lit ? 0x00F000F0 : light);

            // 【第 2 阶段】开启时的半透明前向紫外/蓝光光束晕影
            if (lit) {
                VertexConsumer glow = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, glow, 4.6f * P, 8.6f * P, 12.35f * P, 11.4f * P, 13.2f * P, 15.8f * P,
                        lr, lg, lb, 0.26f, 0x00F000F0);
            }
            ps.popPose();
        }
    }
}
