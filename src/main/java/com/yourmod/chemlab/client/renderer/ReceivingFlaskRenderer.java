package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yourmod.chemlab.block.ReactionFlaskBlock;
import com.yourmod.chemlab.block.ReceivingFlaskBlock;
import com.yourmod.chemlab.block.ThreeNeckFlaskBlock;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ReceivingFlaskBlockEntity;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 蒸馏接收瓶 BlockEntity 渲染器：
 * - 实时渲染随收集馏分摩尔数上升、按真实组分混色的半透明液面
 * - 装配牛角接收管且邻接蒸馏烧瓶时，动态绘制晶莹玻璃引流桥管连接到上游冷凝管出液口
 * - 支持渲染接在牛角管抽气支嘴上的 3D 真空胶皮管
 */
public class ReceivingFlaskRenderer implements BlockEntityRenderer<ReceivingFlaskBlockEntity> {

    public ReceivingFlaskRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    @Override
    public boolean shouldRenderOffScreen(ReceivingFlaskBlockEntity be) {
        return be.hasAdapter() && (be.getLinkedSourcePos() != null || be.hasVacuumTubing());
    }

    @Override
    public void render(ReceivingFlaskBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        boolean low = state.hasProperty(ReceivingFlaskBlock.ON_BENCH) && state.getValue(ReceivingFlaskBlock.ON_BENCH);
        Direction facing = state.hasProperty(ReceivingFlaskBlock.FACING)
                ? state.getValue(ReceivingFlaskBlock.FACING) : Direction.NORTH;
        float yShift = low ? -0.5f : 0.0f;
        float p = 1.0f / 16.0f;

        // 1. 渲染瓶内收集到的馏分液面
        double totalMoles = be.getContents().getTotalMoles();
        if (totalMoles > Mixture.EPSILON_MOLES) {
            float fillRatio = (float) Math.max(0.14, Math.min(0.92, totalMoles / 3.5));
            float baseY = 2.0f * p + yShift;
            float liquidH = 5.4f * p * fillRatio;

            int rgb = be.getCachedLiquidColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;

            VertexConsumer translucent = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
            float inset = 4.1f * p;
            ReactionFlaskRenderer.drawBox(poseStack, translucent,
                    inset, baseY, inset,
                    1.0f - inset, baseY + liquidH, 1.0f - inset,
                    r, g, b, 0.76f, packedLight);
        }

        // 2. 渲染牛角管与上游蒸馏烧瓶冷凝管出口之间的晶莹玻璃桥接管
        if (be.hasAdapter() && be.getLinkedSourcePos() != null) {
            Level level = Minecraft.getInstance().level;
            BlockPos srcPos = be.getLinkedSourcePos();
            if (level != null && level.getBlockEntity(srcPos) instanceof ReactionFlaskBlockEntity srcFlask
                    && srcFlask.canConnectDistillationReceiverAt(be.getBlockPos())) {
                BlockState srcState = srcFlask.getBlockState();
                FlaskMount mount = srcState.hasProperty(ReactionFlaskBlock.MOUNT)
                        ? srcState.getValue(ReactionFlaskBlock.MOUNT)
                        : (srcState.hasProperty(ThreeNeckFlaskBlock.MOUNT) ? srcState.getValue(ThreeNeckFlaskBlock.MOUNT) : FlaskMount.BENCH);
                Direction srcFacing = srcState.hasProperty(ReactionFlaskBlock.FACING)
                        ? srcState.getValue(ReactionFlaskBlock.FACING)
                        : (srcState.hasProperty(ThreeNeckFlaskBlock.FACING) ? srcState.getValue(ThreeNeckFlaskBlock.FACING) : Direction.SOUTH);
                float srcYShift = mount.getYOffsetBlocks();
                // 接收瓶牛角管顶部弯口（随接收瓶 FACING 旋转）-> 上游蒸馏头/直形冷凝管末端（随上游烧瓶 FACING 旋转）
                float[] startXZ = ReactionFlaskRenderer.rotateLocalXZNorthBase(8.0f * p, 3.7f * p, facing);
                float sx = startXZ[0];
                float sy = 17.2f * p + yShift;
                float sz = startXZ[1];

                float[] outOff = ReactionFlaskRenderer.getDistillationOutletWorldOffset(srcFlask, srcYShift, srcFacing);
                float ex = (srcPos.getX() - be.getBlockPos().getX()) + outOff[0];
                float ey = (srcPos.getY() - be.getBlockPos().getY()) + outOff[1];
                float ez = (srcPos.getZ() - be.getBlockPos().getZ()) + outOff[2];

                float distSq = (ex - sx) * (ex - sx) + (ey - sy) * (ey - sy) + (ez - sz) * (ez - sz);
                if (distSq <= 2.35f * 2.35f) {
                    VertexConsumer glassVc = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
                    renderGlassBridge(poseStack, glassVc, sx, sy, sz, ex, ey, ez, 0.042f, packedLight);
                }
            }
        }

        // 3. 渲染接在牛角管侧支嘴上的真空胶皮管（随接收瓶 FACING 精确对齐抽气支嘴）
        if (be.hasAdapter() && be.hasVacuumTubing()) {
            float[] vacXZ = ReactionFlaskRenderer.rotateLocalXZNorthBase(12.0f * p, 8.0f * p, facing);
            TubingRenderHelper.renderVacuumTube(poseStack, bufferSource,
                    be.getBlockPos(), vacXZ[0], 14.5f * p + yShift, vacXZ[1],
                    be.getVacuumPumpPos(), be.isUnderVacuum(), packedLight);
        }
    }

    private static void renderGlassBridge(PoseStack poseStack, VertexConsumer vc,
                                          float x0, float y0, float z0,
                                          float x1, float y1, float z1,
                                          float radius, int light) {
        int segs = 10;
        Vector3f[] pts = new Vector3f[segs + 1];
        // 平滑二次贝塞尔弧线（从牛角管上口弧形顺滑接到上游冷凝管斜臂）
        float mx = (x0 + x1) * 0.5f;
        float my = Math.max(y0, y1) + 0.06f;
        float mz = (z0 + z1) * 0.5f;
        for (int i = 0; i <= segs; i++) {
            float t = (float) i / segs;
            float u = 1.0f - t;
            float px = u * u * x0 + 2 * u * t * mx + t * t * x1;
            float py = u * u * y0 + 2 * u * t * my + t * t * y1;
            float pz = u * u * z0 + 2 * u * t * mz + t * t * z1;
            pts[i] = new Vector3f(px, py, pz);
        }

        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();
        Vector3f[] prevRing = null;
        for (int i = 0; i <= segs; i++) {
            Vector3f tangent = new Vector3f();
            if (i == 0) pts[1].sub(pts[0], tangent);
            else if (i == segs) pts[segs].sub(pts[segs - 1], tangent);
            else pts[i + 1].sub(pts[i - 1], tangent);
            if (tangent.lengthSquared() < 1e-6f) tangent.set(0, 1, 0);
            else tangent.normalize();

            Vector3f up = Math.abs(tangent.y) > 0.92f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
            Vector3f right = new Vector3f();
            tangent.cross(up, right).normalize();
            Vector3f ortho = new Vector3f();
            right.cross(tangent, ortho).normalize();

            Vector3f[] ring = new Vector3f[4];
            ring[0] = new Vector3f(pts[i]).fma(radius, right).fma(radius, ortho);
            ring[1] = new Vector3f(pts[i]).fma(-radius, right).fma(radius, ortho);
            ring[2] = new Vector3f(pts[i]).fma(-radius, right).fma(-radius, ortho);
            ring[3] = new Vector3f(pts[i]).fma(radius, right).fma(-radius, ortho);

            if (prevRing != null) {
                for (int s = 0; s < 4; s++) {
                    int next = (s + 1) & 3;
                    float shade = (s == 0) ? 1.0f : 0.86f;
                    emitQuad(vc, pose, normal, prevRing[s], ring[s], ring[next], prevRing[next],
                            0.78f * shade, 0.92f * shade, 0.99f * shade, 0.64f, light);
                }
            }
            prevRing = ring;
        }
    }

    private static void emitQuad(VertexConsumer vc, Matrix4f pose, Matrix3f normal,
                                 Vector3f p1, Vector3f p2, Vector3f p3, Vector3f p4,
                                 float r, float g, float b, float a, int light) {
        Vector3f e1 = new Vector3f(p2).sub(p1);
        Vector3f e2 = new Vector3f(p3).sub(p1);
        Vector3f fn = e1.cross(e2);
        if (fn.lengthSquared() < 1e-8f) fn.set(0, 1, 0);
        else fn.normalize();
        vc.vertex(pose, p1.x, p1.y, p1.z).color(r, g, b, a).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
        vc.vertex(pose, p2.x, p2.y, p2.z).color(r, g, b, a).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
        vc.vertex(pose, p3.x, p3.y, p3.z).color(r, g, b, a).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
        vc.vertex(pose, p4.x, p4.y, p4.z).color(r, g, b, a).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, fn.x, fn.y, fn.z).endVertex();
    }
}
