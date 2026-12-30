package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.PigReceiverBlock;
import com.yourmod.chemlab.block.ReactionFlaskBlock;
import com.yourmod.chemlab.block.ThreeNeckFlaskBlock;
import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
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
 * 三口猪头真空分馏接收器 3D 动态渲染器：
 * - 3 个圆底小分馏瓶随 activeSlot (0/1/2) 旋转定位，各自独立渲染液面高度与混色
 * - 自动绘制晶莹玻璃桥接弯管连接到相邻蒸馏烧瓶的克莱森蒸馏头 / 直形冷凝管出口
 * - 渲染侧面抽气口的 3D 真空胶皮管
 */
public class PigReceiverRenderer implements BlockEntityRenderer<PigReceiverBlockEntity> {
    public PigReceiverRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    @Override
    public boolean shouldRenderOffScreen(PigReceiverBlockEntity be) {
        return be.getLinkedSourcePos() != null || be.hasVacuumTubing();
    }

    @Override
    public void render(PigReceiverBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        boolean low = state.hasProperty(PigReceiverBlock.ON_BENCH) && state.getValue(PigReceiverBlock.ON_BENCH);
        Direction facing = state.hasProperty(PigReceiverBlock.FACING)
                ? state.getValue(PigReceiverBlock.FACING) : Direction.NORTH;
        float yShift = low ? -0.5f : 0.0f;
        float p = 1.0f / 16.0f;

        // 1. 渲染 3 个旋转挂接的分馏小圆底瓶及其独立液面（对齐猪头方块朝向）
        int active = be.getActiveSlot();
        poseStack.pushPose();
        poseStack.translate(0.5, yShift, 0.5);
        float facingYaw = switch (facing) {
            case EAST -> -90.0f;
            case SOUTH -> 180.0f;
            case WEST -> 90.0f;
            default -> 0.0f;
        };
        float baseYaw = facingYaw - active * 120.0f;
        poseStack.mulPose(Axis.YP.rotationDegrees(baseYaw));

        VertexConsumer translucent = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
        for (int i = 0; i < 3; i++) {
            poseStack.pushPose();
            poseStack.mulPose(Axis.YP.rotationDegrees(i * 120.0f));
            // 悬垂在猪头三个分支末端（偏心半径 3.4px）
            float cx = 0.0f;
            float cz = -3.4f * p;
            boolean isAct = (i == active);

            // 玻璃分支小颈
            ReactionFlaskRenderer.drawBox(poseStack, translucent,
                    cx - 0.7f * p, 6.2f * p, cz - 0.7f * p,
                    cx + 0.7f * p, 8.8f * p, cz + 0.7f * p,
                    isAct ? 0.55f : 0.76f, isAct ? 0.94f : 0.89f, 0.99f, 0.65f, packedLight);

            // 小分馏瓶玻璃球腹
            ReactionFlaskRenderer.drawBox(poseStack, translucent,
                    cx - 2.15f * p, 1.8f * p, cz - 2.15f * p,
                    cx + 2.15f * p, 6.2f * p, cz + 2.15f * p,
                    isAct ? 0.68f : 0.82f, isAct ? 0.95f : 0.92f, 1.0f, 0.42f, packedLight);

            // 瓶内独立馏分液面
            double moles = be.getSlotMixture(i).getTotalMoles();
            if (moles > Mixture.EPSILON_MOLES) {
                float fill = (float) Math.max(0.16, Math.min(0.88, moles / 2.5));
                int rgb = be.getSlotColor(i);
                float r = ((rgb >> 16) & 0xFF) / 255.0f;
                float g = ((rgb >> 8) & 0xFF) / 255.0f;
                float b = (rgb & 0xFF) / 255.0f;
                ReactionFlaskRenderer.drawBox(poseStack, translucent,
                        cx - 1.85f * p, 2.0f * p, cz - 1.85f * p,
                        cx + 1.85f * p, (2.0f + 3.8f * fill) * p, cz + 1.85f * p,
                        r, g, b, 0.84f, packedLight);
            }
            poseStack.popPose();
        }
        poseStack.popPose();

        // 2. 渲染连接到上游蒸馏烧瓶的玻璃桥接导管
        if (be.getLinkedSourcePos() != null) {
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

                float[] startXZ = ReactionFlaskRenderer.rotateLocalXZNorthBase(8.0f * p, 3.9f * p, facing);
                float sx = startXZ[0], sy = 16.0f * p + yShift, sz = startXZ[1];
                float[] outOff = ReactionFlaskRenderer.getDistillationOutletWorldOffset(srcFlask, srcYShift, srcFacing);
                float ex = (srcPos.getX() - be.getBlockPos().getX()) + outOff[0];
                float ey = (srcPos.getY() - be.getBlockPos().getY()) + outOff[1];
                float ez = (srcPos.getZ() - be.getBlockPos().getZ()) + outOff[2];
                float distSq = (ex - sx) * (ex - sx) + (ey - sy) * (ey - sy) + (ez - sz) * (ez - sz);
                if (distSq <= 2.35f * 2.35f) {
                    renderBridge(poseStack, translucent, sx, sy, sz, ex, ey, ez, 0.042f, packedLight);
                }
            }
        }

        // 3. 渲染侧面抽气口真空胶皮管（随猪头 FACING 精确对齐抽气嘴）
        if (be.hasVacuumTubing()) {
            float[] vacXZ = ReactionFlaskRenderer.rotateLocalXZNorthBase(12.3f * p, 8.0f * p, facing);
            TubingRenderHelper.renderVacuumTube(poseStack, bufferSource,
                    be.getBlockPos(), vacXZ[0], 12.2f * p + yShift, vacXZ[1],
                    be.getVacuumPumpPos(), be.isUnderVacuum(), packedLight);
        }
    }

    private static void renderBridge(PoseStack poseStack, VertexConsumer vc,
                                     float x0, float y0, float z0,
                                     float x1, float y1, float z1,
                                     float radius, int light) {
        int segs = 10;
        Vector3f[] pts = new Vector3f[segs + 1];
        float mx = (x0 + x1) * 0.5f, my = Math.max(y0, y1) + 0.06f, mz = (z0 + z1) * 0.5f;
        for (int i = 0; i <= segs; i++) {
            float t = (float) i / segs, u = 1.0f - t;
            pts[i] = new Vector3f(
                    u * u * x0 + 2 * u * t * mx + t * t * x1,
                    u * u * y0 + 2 * u * t * my + t * t * y1,
                    u * u * z0 + 2 * u * t * mz + t * t * z1
            );
        }
        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();
        Vector3f[] prevRing = null;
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
            right.cross(tan, ortho).normalize();
            Vector3f[] ring = new Vector3f[]{
                    new Vector3f(pts[i]).fma(radius, right).fma(radius, ortho),
                    new Vector3f(pts[i]).fma(-radius, right).fma(radius, ortho),
                    new Vector3f(pts[i]).fma(-radius, right).fma(-radius, ortho),
                    new Vector3f(pts[i]).fma(radius, right).fma(-radius, ortho)
            };
            if (prevRing != null) {
                for (int s = 0; s < 4; s++) {
                    int nxt = (s + 1) & 3;
                    float sh = s == 0 ? 1.0f : 0.86f;
                    emitQuad(vc, pose, normal, prevRing[s], ring[s], ring[nxt], prevRing[nxt],
                            0.76f * sh, 0.92f * sh, 0.99f * sh, 0.64f, light);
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
