package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.block.ReactionFlaskBlock;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.chemistry.ReactorPhaseModel;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 圆底烧瓶轻量液面与多构型 PTFE 磁力搅拌子渲染器：
 * - 复刻 5 种现实磁力搅拌子 3D 外形（橄榄形 / 八角枢轴环 / 十字形 / 三角棱柱 / 齿轮形）
 * - 未通电搅拌时静止躺于瓶底，开启电热套磁力驱动后按 RPM 实时旋转
 * - 无液体且无搅拌子时直接早退（0 顶点开销）
 */
public class ReactionFlaskRenderer implements BlockEntityRenderer<ReactionFlaskBlockEntity> {
    public static final ResourceLocation WHITE_TEX =
            new ResourceLocation(ChemLabMod.MOD_ID, "textures/block/liquid_white.png");

    public ReactionFlaskRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    @Override
    public boolean shouldRenderOffScreen(ReactionFlaskBlockEntity be) {
        return be.hasVacuumTubing() || be.hasCoolingTubing() || be.hasGasTubing() || be.hasSecondaryCondenser();
    }

    @Override
    public void render(ReactionFlaskBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        double totalMoles = be.getMixture().getTotalMoles();
        boolean hasLiquid = totalMoles > Mixture.EPSILON_MOLES;
        StirBarShape barShape = be.getStirBarShape();
        boolean hasTubes = be.hasVacuumTubing() || be.hasCoolingTubing() || be.hasGasTubing();
        CondenserType ct = be.getCondenserType();
        boolean hasDynamicTop = ct == CondenserType.VIGREUX || ct == CondenserType.DEAN_STARK
                || ct == CondenserType.DRYING_TUBE || ct == CondenserType.RUBBER_SEPTUM
                || ct == CondenserType.OVERHEAD_STIRRER || ct == CondenserType.DROPPING_FUNNEL
                || be.hasSecondaryCondenser();
        if (!hasLiquid && !barShape.isPresent() && !hasTubes && !hasDynamicTop) return;

        BlockState state = be.getBlockState();
        FlaskMount mount = state.hasProperty(ReactionFlaskBlock.MOUNT)
                ? state.getValue(ReactionFlaskBlock.MOUNT) : FlaskMount.BENCH;
        Direction facing = state.hasProperty(ReactionFlaskBlock.FACING)
                ? state.getValue(ReactionFlaskBlock.FACING) : Direction.SOUTH;
        float yShift = mount.getYOffsetBlocks();

        renderFlaskCore(be, partialTick, poseStack, bufferSource, packedLight, yShift);
        renderDynamicTopAttachment(be, partialTick, poseStack, bufferSource, packedLight, yShift, facing, 14.8f, false);
        renderFlaskTubing(be, poseStack, bufferSource, packedLight, yShift, facing);
    }

    /** 将以 facing=SOUTH (y=0) 为基准的局部块内 XZ 坐标旋至目标朝向（与 south=0/west=90/north=180/east=270 严格一致） */
    public static float[] rotateLocalXZSouthBase(float lx, float lz, Direction facing) {
        float dx = lx - 0.5f;
        float dz = lz - 0.5f;
        return switch (facing) {
            case WEST -> new float[]{0.5f - dz, 0.5f + dx};
            case NORTH -> new float[]{0.5f - dx, 0.5f - dz};
            case EAST -> new float[]{0.5f + dz, 0.5f - dx};
            default -> new float[]{lx, lz}; // SOUTH
        };
    }

    /** 将以 facing=NORTH (y=0) 为基准的局部块内 XZ 坐标旋至目标朝向（与 north=0/east=90/south=180/west=270 严格一致） */
    public static float[] rotateLocalXZNorthBase(float lx, float lz, Direction facing) {
        float dx = lx - 0.5f;
        float dz = lz - 0.5f;
        return switch (facing) {
            case EAST -> new float[]{0.5f - dz, 0.5f + dx};
            case SOUTH -> new float[]{0.5f - dx, 0.5f - dz};
            case WEST -> new float[]{0.5f + dz, 0.5f - dx};
            default -> new float[]{lx, lz}; // NORTH
        };
    }

    /** 绕方块中心 (0.5, 0, 0.5) 将 PoseStack 按 SOUTH 基准朝向旋转（与 blockstate south=0/west=90/north=180/east=270 完全重合） */
    public static void rotateByFacingSouthBase(PoseStack ps, Direction facing) {
        ps.translate(0.5, 0.0, 0.5);
        ps.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));
        ps.translate(-0.5, 0.0, -0.5);
    }

    /**
     * 动态 3D 渲染烧瓶顶口装置（全部随 FACING 旋转，并通过内插磨砂标准口与烧瓶颈口严丝合缝贴合）。
     * @param neckTopPx 烧瓶/容器磨口唇顶高度（像素，如圆底/三颈烧瓶 14.8f，茄形瓶 12.5f，锥形瓶 12.9f）
     * @param includeAllTypes 为 true 时也动态渲染蒸馏头/克莱森头/冷凝管（供纯 BER 渲染的茄形瓶/锥形瓶使用）
     */
    public static void renderDynamicTopAttachment(ReactionFlaskBlockEntity be, float partialTick, PoseStack ps,
                                                  MultiBufferSource buf, int light, float yShift,
                                                  Direction facing, float neckTopPx, boolean includeAllTypes) {
        CondenserType ct = be.getCondenserType();
        if (!ct.isPresent()) return;
        boolean drawPrimary = includeAllTypes
                || ct == CondenserType.VIGREUX || ct == CondenserType.DEAN_STARK
                || ct == CondenserType.DRYING_TUBE || ct == CondenserType.RUBBER_SEPTUM
                || ct == CondenserType.OVERHEAD_STIRRER || ct == CondenserType.DROPPING_FUNNEL;
        CondenserType sec = be.getSecondaryCondenser();
        if (!drawPrimary && !sec.isPresent()) {
            return;
        }
        float p = 1.0f / 16.0f;
        // 内插标准磨口起始高度：向下深入烧瓶颈口 2.2px，保证零缝隙严丝合缝
        float jointBottomY = (neckTopPx - 2.2f) * p + yShift;
        float topY = neckTopPx * p + yShift;

        ps.pushPose();
        rotateByFacingSouthBase(ps, facing);
        if (drawPrimary) {
            switch (ct) {
            case VIGREUX -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                // 磨砂标准内插口与紧固环
                drawBox(ps, solid, 6.5f * p, jointBottomY, 6.5f * p, 9.5f * p, topY + 0.5f * p, 9.5f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                for (int i = 0; i < 4; i++) {
                    float sy = topY + (2.0f + i * 2.5f) * p;
                    drawBox(ps, solid, 7.0f * p, sy, 7.6f * p, 9.0f * p, sy + 0.6f * p, 8.4f * p, 0.78f, 0.88f, 0.94f, 1f, light);
                }
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 6.6f * p, topY - 0.2f * p, 6.6f * p, 9.4f * p, topY + 12.6f * p, 9.4f * p, 0.85f, 0.94f, 1.0f, 0.30f, light);
            }
            case DEAN_STARK -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.5f * p, jointBottomY, 6.5f * p, 9.5f * p, topY + 0.5f * p, 9.5f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                drawBox(ps, solid, 10.4f * p, topY + 0.4f * p, 7.4f * p, 13.0f * p, topY + 1.2f * p, 8.6f * p, 0.95f, 0.95f, 0.96f, 1f, light);
                double wMol = be.getDistillate().getMoles("O");
                if (wMol > 0.005) {
                    VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                    float h = (float) Math.min(5.2, 1.0 + wMol * 3.0);
                    drawBox(ps, liq, 10.9f * p, topY + 1.4f * p, 7.2f * p, 12.5f * p, topY + (1.4f + h) * p, 8.8f * p, 0.35f, 0.76f, 0.96f, 0.82f, light);
                }
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 6.9f * p, topY - 0.2f * p, 6.9f * p, 9.1f * p, topY + 9.4f * p, 9.1f * p, 0.85f, 0.94f, 1.0f, 0.30f, light);
                drawBox(ps, glass, 9.0f * p, topY + 6.4f * p, 7.3f * p, 12.2f * p, topY + 8.1f * p, 8.7f * p, 0.85f, 0.94f, 1.0f, 0.30f, light);
                drawBox(ps, glass, 10.6f * p, topY + 1.0f * p, 6.9f * p, 12.8f * p, topY + 11.4f * p, 9.1f * p, 0.85f, 0.94f, 1.0f, 0.30f, light);
            }
            case DRYING_TUBE -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.6f * p, jointBottomY, 6.6f * p, 9.4f * p, topY + 0.5f * p, 9.4f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                drawBox(ps, solid, 7.3f * p, topY + 4.4f * p, 7.3f * p, 12.2f * p, topY + 5.8f * p, 8.7f * p, 0.22f, 0.56f, 0.92f, 1f, light);
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 7.0f * p, topY - 0.2f * p, 7.0f * p, 9.0f * p, topY + 5.2f * p, 9.0f * p, 0.86f, 0.95f, 1.0f, 0.32f, light);
                drawBox(ps, glass, 7.0f * p, topY + 4.2f * p, 7.0f * p, 12.5f * p, topY + 6.2f * p, 9.0f * p, 0.86f, 0.95f, 1.0f, 0.32f, light);
                drawBox(ps, glass, 10.5f * p, topY + 1.8f * p, 7.0f * p, 12.5f * p, topY + 6.2f * p, 9.0f * p, 0.86f, 0.95f, 1.0f, 0.32f, light);
            }
            case RUBBER_SEPTUM -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                // 经典红褐色翻口橡胶塞（翻边紧密包裹烧瓶唇口）
                drawBox(ps, solid, 5.9f * p, topY - 1.6f * p, 5.9f * p, 10.1f * p, topY + 0.6f * p, 10.1f * p, 0.72f, 0.28f, 0.16f, 1f, light);
                drawBox(ps, solid, 6.6f * p, topY + 0.6f * p, 6.6f * p, 9.4f * p, topY + 1.6f * p, 9.4f * p, 0.78f, 0.34f, 0.20f, 1f, light);
            }
            case OVERHEAD_STIRRER -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.4f * p, jointBottomY, 6.4f * p, 9.6f * p, topY + 0.5f * p, 9.6f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                drawBox(ps, solid, 5.2f * p, topY + 7.0f * p, 5.2f * p, 10.8f * p, topY + 12.5f * p, 10.8f * p, 0.16f, 0.30f, 0.45f, 1f, light);
                drawBox(ps, solid, 6.2f * p, topY + 8.7f * p, 10.8f * p, 9.8f * p, topY + 10.9f * p, 11.1f * p, 0.30f, 0.86f, 0.96f, 1f, 0xF000F0);
                ps.pushPose();
                ps.translate(0.5, 0.0, 0.5);
                long gt = be.getLevel() != null ? be.getLevel().getGameTime() : 0L;
                float angle = ((gt + partialTick) * 16.0f) % 360.0f;
                ps.mulPose(Axis.YP.rotationDegrees(angle));
                drawBox(ps, solid, -0.35f * p, 2.8f * p + yShift, -0.35f * p, 0.35f * p, topY + 7.1f * p, 0.35f * p, 0.82f, 0.86f, 0.90f, 1f, light);
                drawBox(ps, solid, -2.0f * p, 2.6f * p + yShift, -0.3f * p, 2.0f * p, 3.9f * p + yShift, 0.3f * p, 0.92f, 0.95f, 0.98f, 1f, light);
                ps.popPose();
            }
            case DISTILLATION_HEAD -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                // 标准磨口内插套 + 顶部温度计橡胶塞与红液温度计
                drawBox(ps, solid, 6.5f * p, jointBottomY, 6.5f * p, 9.5f * p, topY + 0.6f * p, 9.5f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                drawBox(ps, solid, 7.0f * p, topY + 5.8f * p, 7.0f * p, 9.0f * p, topY + 6.7f * p, 9.0f * p, 0.25f, 0.28f, 0.32f, 1f, light);
                drawBox(ps, solid, 7.65f * p, topY + 1.8f * p, 7.65f * p, 8.35f * p, topY + 9.2f * p, 8.35f * p, 0.92f, 0.22f, 0.20f, 1f, light);
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 6.8f * p, topY + 0.2f * p, 6.8f * p, 9.2f * p, topY + 5.9f * p, 9.2f * p, 0.84f, 0.94f, 1.0f, 0.34f, light);
                ps.pushPose();
                ps.translate(9.2f * p, topY + 4.4f * p, 8.0f * p);
                ps.mulPose(Axis.ZP.rotationDegrees(-22.5f));
                drawBox(ps, glass, -0.4f * p, -0.8f * p, -0.85f * p, 6.6f * p, 0.8f * p, 0.85f * p, 0.84f, 0.94f, 1.0f, 0.34f, light);
                ps.popPose();
            }
            case CLAISEN_HEAD -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.5f * p, jointBottomY, 6.5f * p, 9.5f * p, topY + 0.6f * p, 9.5f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                drawBox(ps, solid, 7.65f * p, topY - 4.0f * p, 7.65f * p, 8.35f * p, topY + 8.6f * p, 8.35f * p, 0.85f, 0.90f, 0.95f, 1f, light);
                drawBox(ps, solid, 11.1f * p, topY + 4.0f * p, 7.65f * p, 11.8f * p, topY + 10.2f * p, 8.35f * p, 0.92f, 0.22f, 0.20f, 1f, light);
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 6.8f * p, topY + 0.2f * p, 6.8f * p, 9.2f * p, topY + 6.0f * p, 9.2f * p, 0.84f, 0.94f, 1.0f, 0.34f, light);
                drawBox(ps, glass, 10.4f * p, topY + 3.8f * p, 7.1f * p, 12.4f * p, topY + 7.2f * p, 8.9f * p, 0.84f, 0.94f, 1.0f, 0.34f, light);
                ps.pushPose();
                ps.translate(9.0f * p, topY + 3.4f * p, 8.0f * p);
                ps.mulPose(Axis.ZP.rotationDegrees(22.5f));
                drawBox(ps, glass, -0.3f * p, -0.7f * p, -0.75f * p, 2.6f * p, 0.7f * p, 0.75f * p, 0.84f, 0.94f, 1.0f, 0.34f, light);
                ps.popPose();
                ps.pushPose();
                ps.translate(12.2f * p, topY + 5.8f * p, 8.0f * p);
                ps.mulPose(Axis.ZP.rotationDegrees(-22.5f));
                drawBox(ps, glass, -0.3f * p, -0.7f * p, -0.75f * p, 4.0f * p, 0.7f * p, 0.75f * p, 0.84f, 0.94f, 1.0f, 0.34f, light);
                ps.popPose();
            }
            case LIEBIG, ALLIHN, GRAHAM -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.5f * p, jointBottomY, 6.5f * p, 9.5f * p, topY + 0.6f * p, 9.5f * p, 0.86f, 0.91f, 0.95f, 1f, light);
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 6.2f * p, topY + 0.8f * p, 6.2f * p, 9.8f * p, topY + 8.6f * p, 9.8f * p, 0.78f, 0.93f, 1.0f, 0.30f, light);
                drawBox(ps, glass, 7.2f * p, topY + 0.2f * p, 7.2f * p, 8.8f * p, topY + 9.4f * p, 8.8f * p, 0.88f, 0.96f, 1.0f, 0.42f, light);
                if (ct == CondenserType.LIEBIG) {
                    ps.pushPose();
                    ps.translate(8.8f * p, topY + 8.0f * p, 8.0f * p);
                    ps.mulPose(Axis.ZP.rotationDegrees(-22.5f));
                    drawBox(ps, glass, -0.2f * p, -0.6f * p, -0.6f * p, 6.4f * p, 0.6f * p, 0.6f * p, 0.84f, 0.94f, 1.0f, 0.36f, light);
                    ps.popPose();
                }
            }
            case STOPPER -> {
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.6f * p, jointBottomY, 6.6f * p, 9.4f * p, topY + 0.8f * p, 9.4f * p, 0.84f, 0.91f, 0.96f, 1f, light);
                drawBox(ps, solid, 6.2f * p, topY + 0.8f * p, 6.2f * p, 9.8f * p, topY + 1.8f * p, 9.8f * p, 0.92f, 0.96f, 1.0f, 1f, light);
            }
            case DROPPING_FUNNEL -> {
                // Pass 1: 磨砂内插接头 + PTFE 白色旋塞阀 + 顶部玻璃塞
                VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
                drawBox(ps, solid, 6.5f * p, jointBottomY, 6.5f * p, 9.5f * p, topY + 0.6f * p, 9.5f * p, 0.86f, 0.91f, 0.96f, 1f, light);
                drawBox(ps, solid, 6.4f * p, topY + 1.3f * p, 7.5f * p, 9.6f * p, topY + 2.1f * p, 8.5f * p, 0.95f, 0.97f, 0.99f, 1f, light);
                drawBox(ps, solid, 7.0f * p, topY + 8.6f * p, 7.0f * p, 9.0f * p, topY + 9.6f * p, 9.0f * p, 0.90f, 0.95f, 1.0f, 1f, light);

                // Pass 2: 储液腔内实时液面
                double dMol = be.getDropperMixture().getTotalMoles();
                if (dMol > Mixture.EPSILON_MOLES) {
                    VertexConsumer liq = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                    float fill = (float) Math.max(0.16, Math.min(0.88, dMol / 2.0));
                    float h = 5.2f * p * fill;
                    int rgb = be.getCachedDropperColor();
                    float r = ((rgb >> 16) & 0xFF) / 255.0f;
                    float g = ((rgb >> 8) & 0xFF) / 255.0f;
                    float b = (rgb & 0xFF) / 255.0f;
                    drawBox(ps, liq, 6.5f * p, topY + 2.7f * p, 6.5f * p, 9.5f * p, topY + 2.7f * p + h, 9.5f * p, r, g, b, 0.80f, light);
                }

                // Pass 3: 透明储液柱 + 侧支压力平衡玻璃管
                VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
                drawBox(ps, glass, 7.3f * p, topY + 0.2f * p, 7.3f * p, 8.7f * p, topY + 2.6f * p, 8.7f * p, 0.82f, 0.94f, 1.0f, 0.36f, light);
                drawBox(ps, glass, 6.1f * p, topY + 2.5f * p, 6.1f * p, 9.9f * p, topY + 8.6f * p, 9.9f * p, 0.78f, 0.93f, 1.0f, 0.30f, light);
                // 右侧压力平衡支管
                drawBox(ps, glass, 10.6f * p, topY + 1.0f * p, 7.6f * p, 11.3f * p, topY + 8.0f * p, 8.4f * p, 0.85f, 0.96f, 1.0f, 0.38f, light);
                drawBox(ps, glass, 9.8f * p, topY + 7.4f * p, 7.6f * p, 11.3f * p, topY + 8.0f * p, 8.4f * p, 0.85f, 0.96f, 1.0f, 0.38f, light);
                drawBox(ps, glass, 8.6f * p, topY + 1.0f * p, 7.6f * p, 11.3f * p, topY + 1.6f * p, 8.4f * p, 0.85f, 0.96f, 1.0f, 0.38f, light);
            }
            default -> {}
            }
        }

        // 渲染串接在主件上的副冷凝管（严格按 entitySolid -> entityTranslucent -> glassNoDepth 分段绘制）
        if (sec == CondenserType.LIEBIG) {
            // 按主件支臂末端位置定位：磨口蒸馏头 / 克莱森蒸馏头 / 刺形分馏柱
            float armX;
            float armY;
            if (ct == CondenserType.CLAISEN_HEAD) {
                armX = 15.2f * p;
                armY = topY + 4.35f * p;
            } else if (ct == CondenserType.VIGREUX) {
                armX = 9.0f * p;
                armY = topY + 12.0f * p;
            } else {
                armX = 14.8f * p;
                armY = topY + 2.05f * p;
            }
            ps.pushPose();
            ps.translate(armX, armY, 8.0f * p);
            ps.mulPose(Axis.ZP.rotationDegrees(-22.5f));

            // Pass 1: 磨砂对接标准口、末端磨口、进水/出水玻璃嘴与紧固塑料夹
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            // 入口标准磨砂接头（向支臂内插入 1.2px 彻底无缝）
            drawBox(ps, solid, -1.2f * p, -0.95f * p, -0.95f * p, 1.2f * p, 0.95f * p, 0.95f * p, 0.86f, 0.91f, 0.96f, 1f, light);
            // 红色 Keck 标准磨口紧固夹
            drawBox(ps, solid, -0.35f * p, -1.15f * p, -1.15f * p, 0.45f * p, 1.15f * p, 1.15f * p, 0.86f, 0.24f, 0.22f, 1f, light);
            // 下进水嘴（靠低端）与上出水嘴（靠高端）
            drawBox(ps, solid, 2.0f * p, 1.45f * p, -0.45f * p, 2.9f * p, 2.75f * p, 0.45f * p, 0.78f, 0.88f, 0.94f, 1f, light);
            drawBox(ps, solid, 8.2f * p, -2.75f * p, -0.45f * p, 9.1f * p, -1.45f * p, 0.45f * p, 0.78f, 0.88f, 0.94f, 1f, light);
            // 末端磨砂出液口
            drawBox(ps, solid, 10.1f * p, -0.85f * p, -0.85f * p, 11.4f * p, 0.85f * p, 0.85f * p, 0.86f, 0.91f, 0.96f, 1f, light);

            // Pass 2: 通冷凝水时夹套内冰蓝流动冷却水层
            if (be.hasCoolingWater()) {
                VertexConsumer water = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, water, 1.3f * p, -1.25f * p, -1.25f * p, 9.9f * p, 1.25f * p, 1.25f * p,
                        0.28f, 0.78f, 0.98f, 0.40f, light);
            }

            // Pass 3: 晶莹玻璃内管与外层水冷夹套
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            // 中心细蒸汽冷凝内管
            drawBox(ps, glass, -0.6f * p, -0.55f * p, -0.55f * p, 11.2f * p, 0.55f * p, 0.55f * p, 0.90f, 0.96f, 1.0f, 0.42f, light);
            // 外层冷却水玻璃夹套
            drawBox(ps, glass, 1.1f * p, -1.50f * p, -1.50f * p, 10.1f * p, 1.50f * p, 1.50f * p, 0.78f, 0.93f, 1.0f, 0.28f, light);
            ps.popPose();
        } else if ((sec == CondenserType.ALLIHN || sec == CondenserType.GRAHAM) && ct == CondenserType.DEAN_STARK) {
            // Dean-Stark 分水器回流口顶部垂直串接球形/蛇形冷凝管
            float baseX = 11.7f * p;
            float baseY = topY + 10.4f * p;
            VertexConsumer solid = buf.getBuffer(RenderType.entitySolid(WHITE_TEX));
            drawBox(ps, solid, baseX - 1.1f * p, baseY - 0.8f * p, 6.9f * p, baseX + 1.1f * p, baseY + 1.0f * p, 9.1f * p, 0.86f, 0.91f, 0.96f, 1f, light);
            if (sec == CondenserType.ALLIHN) {
                for (int i = 0; i < 3; i++) {
                    float by = baseY + (1.8f + i * 2.4f) * p;
                    drawBox(ps, solid, baseX - 0.85f * p, by, 7.15f * p, baseX + 0.85f * p, by + 1.4f * p, 8.85f * p, 0.82f, 0.92f, 0.98f, 1f, light);
                }
            } else {
                for (int i = 0; i < 4; i++) {
                    float by = baseY + (1.4f + i * 1.8f) * p;
                    drawBox(ps, solid, baseX - 1.05f * p, by, 7.25f * p, baseX + 1.05f * p, by + 0.55f * p, 8.75f * p, 0.88f, 0.95f, 1.0f, 1f, light);
                }
            }
            if (be.hasCoolingWater()) {
                VertexConsumer water = buf.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
                drawBox(ps, water, baseX - 1.3f * p, baseY + 1.0f * p, 6.7f * p, baseX + 1.3f * p, baseY + 8.8f * p, 9.3f * p,
                        0.28f, 0.78f, 0.98f, 0.34f, light);
            }
            VertexConsumer glass = buf.getBuffer(ModRenderTypes.glassNoDepth(WHITE_TEX));
            drawBox(ps, glass, baseX - 1.5f * p, baseY + 0.8f * p, 6.5f * p, baseX + 1.5f * p, baseY + 9.2f * p, 9.5f * p, 0.78f, 0.93f, 1.0f, 0.28f, light);
        }
        ps.popPose();
    }

    /** 计算蒸馏烧瓶出液口（含串接直型冷凝管末端）的块内世界偏移 (dx, dy, dz) */
    public static float[] getDistillationOutletWorldOffset(ReactionFlaskBlockEntity srcFlask, float srcYShift, Direction srcFacing) {
        float p = 1.0f / 16.0f;
        float lx = 15.2f * p;
        float ly = 16.8f * p + srcYShift;
        if (srcFlask.hasAttachedLiebig()) {
            CondenserType ct = srcFlask.getCondenserType();
            if (ct == CondenserType.CLAISEN_HEAD) {
                lx = 25.0f * p;
                ly = 14.9f * p + srcYShift;
            } else if (ct == CondenserType.VIGREUX) {
                lx = 18.8f * p;
                ly = 22.6f * p + srcYShift;
            } else {
                lx = 24.6f * p;
                ly = 12.6f * p + srcYShift;
            }
        }
        float[] xz = rotateLocalXZSouthBase(lx, 8.0f * p, srcFacing);
        return new float[]{xz[0], ly, xz[1]};
    }

    public static void renderFlaskTubing(ReactionFlaskBlockEntity be, PoseStack poseStack,
                                         MultiBufferSource bufferSource, int packedLight, float yShift,
                                         Direction facing) {
        float p = 1.0f / 16.0f;
        if (be.hasVacuumTubing()) {
            float[] pt = rotateLocalXZSouthBase(10.5f * p, 8.0f * p, facing);
            TubingRenderHelper.renderVacuumTube(poseStack, bufferSource,
                    be.getBlockPos(), pt[0], 13.0f * p + yShift, pt[1],
                    be.getVacuumPumpPos(), be.isUnderVacuum(), packedLight);
        }
        if (be.hasCoolingTubing()) {
            float coolLx = 5.2f * p;
            float condY = be.hasCondenser() ? (19.5f * p + yShift) : (13.8f * p + yShift);
            if (be.hasAttachedLiebig()) {
                coolLx = (be.getCondenserType() == CondenserType.VIGREUX ? 16.8f : 22.0f) * p;
                condY = (be.getCondenserType() == CondenserType.CLAISEN_HEAD ? 14.0f
                        : (be.getCondenserType() == CondenserType.VIGREUX ? 21.6f : 11.7f)) * p + yShift;
            }
            float[] pt = rotateLocalXZSouthBase(coolLx, 8.0f * p, facing);
            TubingRenderHelper.renderCoolingWaterTube(poseStack, bufferSource,
                    be.getBlockPos(), pt[0], condY, pt[1],
                    be.getCoolingWaterPos(), be.hasCoolingWater(), packedLight);
        }
        if (be.hasGasTubing()) {
            java.util.List<net.minecraft.core.BlockPos> cyls = be.getGasCylinderPositions();
            boolean isAutoclave = be instanceof com.yourmod.chemlab.block.entity.AutoclaveBlockEntity;
            // 多路进气歧管错位接管口（高压反应釜分布在顶法兰四侧针阀，烧瓶分布在瓶口周围）
            float[][] ports = isAutoclave
                    ? new float[][]{{11.6f, 8.0f, 14.5f}, {4.4f, 8.0f, 14.5f}, {8.0f, 4.4f, 14.5f}, {8.0f, 11.6f, 14.5f}}
                    : new float[][]{{8.0f, 6.2f, 13.6f}, {6.4f, 8.0f, 13.6f}, {9.6f, 8.0f, 13.6f}, {8.0f, 9.8f, 13.6f}};
            for (int i = 0; i < cyls.size(); i++) {
                net.minecraft.core.BlockPos cp = cyls.get(i);
                float[] port = ports[i % ports.length];
                float[] pt = rotateLocalXZSouthBase(port[0] * p, port[1] * p, facing);
                boolean flowing = be.isGasSupplyActive();
                String smiles = be.getActiveGasSmiles();
                if (be.getLevel() != null && be.getLevel().getBlockEntity(cp) instanceof com.yourmod.chemlab.block.entity.GasCylinderBlockEntity cylBe) {
                    flowing = cylBe.isActivelySupplying() || cylBe.isActivelyCollecting();
                    smiles = cylBe.getGasSmiles();
                }
                TubingRenderHelper.renderThickGasTube(poseStack, bufferSource,
                        be.getBlockPos(), pt[0], port[2] * p + yShift, pt[1],
                        cp, flowing, smiles, packedLight);
            }
        }
    }

    public static void renderFlaskCore(ReactionFlaskBlockEntity be, float partialTick, PoseStack poseStack,
                                       MultiBufferSource bufferSource, int packedLight, float yShift) {
        double totalMoles = be.getMixture().getTotalMoles();
        boolean hasLiquid = totalMoles > Mixture.EPSILON_MOLES;
        StirBarShape barShape = be.getStirBarShape();
        if (!hasLiquid && !barShape.isPresent()) return;

        // 与各 FlaskMount 瓶腹内腔坐标严格对齐，确保不穿模
        float baseY = (2.6f / 16.0f) + yShift;

        // 1. 渲染放入瓶内的具体构型 PTFE 磁力搅拌子
        if (barShape.isPresent()) {
            poseStack.pushPose();
            poseStack.translate(0.5, baseY + 0.48f / 16.0f, 0.5);

            if (be.isEffectivelyStirring()) {
                long gameTime = be.getLevel() != null ? be.getLevel().getGameTime() : 0L;
                float rpmFactor = Math.max(300, be.getMagneticDriveRpm()) / 600.0f;
                float angle = ((gameTime + partialTick) * 18.0f * rpmFactor) % 360.0f;
                poseStack.mulPose(Axis.YP.rotationDegrees(angle));
            }

            VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(WHITE_TEX));
            renderStirBarGeometry(barShape, poseStack, solid, packedLight);
            poseStack.popPose();
        }

        // 2. 真实四相 3D 渲染：瓶底固相堆积 + 单/双液相分层 + 顶空气雾（纯气体不再渲染液柱）
        if (hasLiquid) {
            ReactorPhaseModel.PhaseSnapshot snap = be.getPhaseSnapshot();
            VertexConsumer translucent = bufferSource.getBuffer(RenderType.entityTranslucent(WHITE_TEX));
            float inset = 3.55f / 16.0f;
            float maxH = 5.1f / 16.0f;
            float curY = baseY;

            if (snap.hasSolid()) {
                float sFrac = (float) Math.max(0.10, Math.min(0.45, snap.solidMoles() / 3.0));
                float sH = maxH * sFrac;
                int sRgb = snap.solidColorRgb();
                drawBox(poseStack, translucent,
                        inset + 0.01f, curY, inset + 0.01f,
                        1.0f - inset - 0.01f, curY + sH, 1.0f - inset - 0.01f,
                        ((sRgb >> 16) & 0xFF) / 255.0f, ((sRgb >> 8) & 0xFF) / 255.0f, (sRgb & 0xFF) / 255.0f,
                        0.96f, packedLight);
                curY += sH;
            }

            if (snap.hasLiquid()) {
                float availH = Math.max(0.02f, (baseY + maxH) - curY);
                float lFrac = (float) Math.max(0.16, Math.min(0.92, snap.liquidMoles() / 3.5));
                float totalLiqH = Math.min(availH, maxH * lFrac);
                if (snap.twoLiquidPhases()) {
                    double lowMol = snap.lowerLiquidMoles(), upMol = snap.upperLiquidMoles();
                    float lowRatio = (float) (lowMol / Math.max(1e-6, lowMol + upMol));
                    float lowH = Math.max(0.015f, Math.min(totalLiqH - 0.015f, totalLiqH * lowRatio));
                    float upH = Math.max(0.015f, totalLiqH - lowH);
                    int lowRgb = snap.lowerLiquidColorRgb();
                    int upRgb = snap.upperLiquidColorRgb();
                    drawBox(poseStack, translucent,
                            inset, curY, inset,
                            1.0f - inset, curY + lowH, 1.0f - inset,
                            ((lowRgb >> 16) & 0xFF) / 255.0f, ((lowRgb >> 8) & 0xFF) / 255.0f, (lowRgb & 0xFF) / 255.0f,
                            0.76f, packedLight);
                    drawBox(poseStack, translucent,
                            inset, curY + lowH, inset,
                            1.0f - inset, curY + lowH + upH, 1.0f - inset,
                            ((upRgb >> 16) & 0xFF) / 255.0f, ((upRgb >> 8) & 0xFF) / 255.0f, (upRgb & 0xFF) / 255.0f,
                            0.66f, packedLight);
                    curY += lowH + upH;
                } else {
                    int rgb = snap.aqueousMoles() >= snap.organicMoles() ? snap.aqueousColorRgb() : snap.organicColorRgb();
                    drawBox(poseStack, translucent,
                            inset, curY, inset,
                            1.0f - inset, curY + totalLiqH, 1.0f - inset,
                            ((rgb >> 16) & 0xFF) / 255.0f, ((rgb >> 8) & 0xFF) / 255.0f, (rgb & 0xFF) / 255.0f,
                            0.72f, packedLight);
                    curY += totalLiqH;
                }
            }

            if (snap.hasGas() && !snap.hasLiquid() && !snap.hasSolid()) {
                int gRgb = snap.gasColorRgb() & 0x00FFFFFF;
                boolean coloredGas = gRgb != 0xDDEEFF && gRgb != 0xFFFFFF;
                drawBox(poseStack, translucent,
                        inset, baseY, inset,
                        1.0f - inset, baseY + maxH * 0.85f, 1.0f - inset,
                        ((gRgb >> 16) & 0xFF) / 255.0f, ((gRgb >> 8) & 0xFF) / 255.0f, (gRgb & 0xFF) / 255.0f,
                        coloredGas ? 0.30f : 0.10f, packedLight);
            }
        }
    }

    private static void renderStirBarGeometry(StirBarShape shape, PoseStack poseStack,
                                              VertexConsumer vc, int light) {
        final float p = 1.0f / 16.0f;
        // PTFE 纯白略带微灰高光
        final float wr = 0.96f, wg = 0.97f, wb = 0.99f;

        switch (shape) {
            case OLIVE -> {
                // 橄榄形 / 蛋形：中腹圆润饱满，两端收尖
                drawBox(poseStack, vc, -1.0f * p, -0.52f * p, -0.66f * p, 1.0f * p, 0.52f * p, 0.66f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -1.65f * p, -0.36f * p, -0.44f * p, 1.65f * p, 0.36f * p, 0.44f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -2.05f * p, -0.20f * p, -0.24f * p, 2.05f * p, 0.20f * p, 0.24f * p, 0.91f, 0.93f, 0.96f, 1f, light);
            }
            case OCTAGONAL -> {
                // 八角形带中枢枢轴环：细长八角柱 + 凸起淡蓝灰中枢环
                drawBox(poseStack, vc, -1.95f * p, -0.30f * p, -0.44f * p, 1.95f * p, 0.30f * p, 0.44f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -1.90f * p, -0.42f * p, -0.28f * p, 1.90f * p, 0.42f * p, 0.28f * p, 0.93f, 0.95f, 0.98f, 1f, light);
                // 中枢防摩擦环
                drawBox(poseStack, vc, -0.26f * p, -0.54f * p, -0.58f * p, 0.26f * p, 0.54f * p, 0.58f * p, 0.80f, 0.89f, 0.98f, 1f, light);
            }
            case CROSS -> {
                // 十字形搅拌子：双正交搅拌臂 + 中心加厚轴毂
                drawBox(poseStack, vc, -1.75f * p, -0.34f * p, -0.42f * p, 1.75f * p, 0.34f * p, 0.42f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -0.42f * p, -0.34f * p, -1.75f * p, 0.42f * p, 0.34f * p, 1.75f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -0.55f * p, -0.46f * p, -0.55f * p, 0.55f * p, 0.46f * p, 0.55f * p, 0.88f, 0.93f, 0.97f, 1f, light);
            }
            case TRIANGULAR -> {
                // 三角形 / 楔形刮底搅拌子：宽平刮底 + 渐收棱脊
                drawBox(poseStack, vc, -1.90f * p, -0.42f * p, -0.66f * p, 1.90f * p, -0.06f * p, 0.66f * p, 0.91f, 0.93f, 0.96f, 1f, light);
                drawBox(poseStack, vc, -1.85f * p, -0.06f * p, -0.40f * p, 1.85f * p, 0.24f * p, 0.40f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -1.75f * p, 0.24f * p, -0.16f * p, 1.75f * p, 0.52f * p, 0.16f * p, 0.99f, 0.99f, 1.0f, 1f, light);
            }
            case GEAR -> {
                // 齿轮形 / 八齿星形搅拌子：中心圆盘 + 0°/45° 八向搅拌齿
                drawBox(poseStack, vc, -1.05f * p, -0.38f * p, -1.05f * p, 1.05f * p, 0.38f * p, 1.05f * p, 0.92f, 0.95f, 0.98f, 1f, light);
                drawBox(poseStack, vc, -1.75f * p, -0.32f * p, -0.32f * p, 1.75f * p, 0.32f * p, 0.32f * p, wr, wg, wb, 1f, light);
                drawBox(poseStack, vc, -0.32f * p, -0.32f * p, -1.75f * p, 0.32f * p, 0.32f * p, 1.75f * p, wr, wg, wb, 1f, light);
                poseStack.pushPose();
                poseStack.mulPose(Axis.YP.rotationDegrees(45.0f));
                drawBox(poseStack, vc, -1.68f * p, -0.30f * p, -0.28f * p, 1.68f * p, 0.30f * p, 0.28f * p, 0.87f, 0.93f, 0.99f, 1f, light);
                drawBox(poseStack, vc, -0.28f * p, -0.30f * p, -1.68f * p, 0.28f * p, 0.30f * p, 1.68f * p, 0.87f, 0.93f, 0.99f, 1f, light);
                poseStack.popPose();
            }
            case NONE -> {}
        }
    }

    public static void drawBox(PoseStack poseStack, VertexConsumer vc,
                                float minX, float minY, float minZ,
                                float maxX, float maxY, float maxZ,
                                float r, float g, float b, float a, int light) {
        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();

        // Top (+Y)
        quad(vc, pose, normal, minX, maxY, minZ, minX, maxY, maxZ, maxX, maxY, maxZ, maxX, maxY, minZ, 0, 1, 0, r, g, b, a, light);
        // Bottom (-Y)
        quad(vc, pose, normal, minX, minY, maxZ, minX, minY, minZ, maxX, minY, minZ, maxX, minY, maxZ, 0, -1, 0, r * 0.7f, g * 0.7f, b * 0.7f, a, light);
        // North (-Z)
        quad(vc, pose, normal, maxX, minY, minZ, minX, minY, minZ, minX, maxY, minZ, maxX, maxY, minZ, 0, 0, -1, r * 0.88f, g * 0.88f, b * 0.88f, a, light);
        // South (+Z)
        quad(vc, pose, normal, minX, minY, maxZ, maxX, minY, maxZ, maxX, maxY, maxZ, minX, maxY, maxZ, 0, 0, 1, r * 0.88f, g * 0.88f, b * 0.88f, a, light);
        // West (-X)
        quad(vc, pose, normal, minX, minY, minZ, minX, minY, maxZ, minX, maxY, maxZ, minX, maxY, minZ, -1, 0, 0, r * 0.82f, g * 0.82f, b * 0.82f, a, light);
        // East (+X)
        quad(vc, pose, normal, maxX, minY, maxZ, maxX, minY, minZ, maxX, maxY, minZ, maxX, maxY, maxZ, 1, 0, 0, r * 0.82f, g * 0.82f, b * 0.82f, a, light);
    }

    private static void quad(VertexConsumer vc, Matrix4f pose, Matrix3f normal,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             float x4, float y4, float z4,
                             float nx, float ny, float nz,
                             float r, float g, float b, float a, int light) {
        vc.vertex(pose, x1, y1, z1).color(r, g, b, a).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, ny, nz).endVertex();
        vc.vertex(pose, x2, y2, z2).color(r, g, b, a).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, ny, nz).endVertex();
        vc.vertex(pose, x3, y3, z3).color(r, g, b, a).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, ny, nz).endVertex();
        vc.vertex(pose, x4, y4, z4).color(r, g, b, a).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, nx, ny, nz).endVertex();
    }
}
