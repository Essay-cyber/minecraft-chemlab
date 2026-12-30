package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yourmod.chemlab.block.GasCylinderBlock;
import com.yourmod.chemlab.block.LabSinkBlock;
import com.yourmod.chemlab.block.OilVacuumPumpBlock;
import com.yourmod.chemlab.block.VacuumPumpBlock;
import com.yourmod.chemlab.block.VacuumTrapBlock;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 实验室 3D 垂挂弧线胶皮管渲染器：
 * - 真空管路：厚壁乳胶琥珀色胶皮管（抽真空运行中呈现高亮负压质感）
 * - 冷凝水管路：半透明清澈水蓝色硅胶冷却水管
 */
public final class TubingRenderHelper {
    private static final int SEGMENTS = 14;

    private TubingRenderHelper() {}

    public static void renderVacuumTube(PoseStack poseStack, MultiBufferSource bufferSource,
                                        BlockPos fromPos, float sx, float sy, float sz,
                                        BlockPos pumpPos, boolean activeVacuum, int light) {
        if (pumpPos == null) return;
        float pumpX = 0.28f;
        float pumpY = 0.78f;
        float pumpZ = 0.42f;
        Level level = Minecraft.getInstance().level;
        if (level != null) {
            BlockState ps = level.getBlockState(pumpPos);
            if (ps.getBlock() instanceof VacuumTrapBlock) {
                Direction tf = ps.hasProperty(VacuumTrapBlock.FACING) ? ps.getValue(VacuumTrapBlock.FACING) : Direction.NORTH;
                float[] xz = ReactionFlaskRenderer.rotateLocalXZNorthBase(0.30f, 0.50f, tf);
                pumpX = xz[0];
                pumpY = 0.79f;
                pumpZ = xz[1];
                if (ps.hasProperty(VacuumTrapBlock.ON_BENCH) && ps.getValue(VacuumTrapBlock.ON_BENCH)) {
                    pumpY -= 0.5f;
                }
            } else if (ps.getBlock() instanceof OilVacuumPumpBlock) {
                Direction of = ps.hasProperty(OilVacuumPumpBlock.FACING) ? ps.getValue(OilVacuumPumpBlock.FACING) : Direction.NORTH;
                float[] xz = ReactionFlaskRenderer.rotateLocalXZSouthBase(11.4f / 16.0f, 8.0f / 16.0f, of);
                pumpX = xz[0];
                pumpY = 11.2f / 16.0f;
                pumpZ = xz[1];
                if (ps.hasProperty(OilVacuumPumpBlock.ON_BENCH) && ps.getValue(OilVacuumPumpBlock.ON_BENCH)) {
                    pumpY -= 0.5f;
                }
            } else if (ps.getBlock() instanceof VacuumPumpBlock) {
                Direction pf = ps.hasProperty(VacuumPumpBlock.FACING) ? ps.getValue(VacuumPumpBlock.FACING) : Direction.NORTH;
                float[] xz = ReactionFlaskRenderer.rotateLocalXZNorthBase(0.28f, 0.42f, pf);
                pumpX = xz[0];
                pumpY = 0.78f;
                pumpZ = xz[1];
                if (ps.hasProperty(VacuumPumpBlock.ON_BENCH) && ps.getValue(VacuumPumpBlock.ON_BENCH)) {
                    pumpY -= 0.5f;
                }
            }
        }
        float ex = (pumpPos.getX() - fromPos.getX()) + pumpX;
        float ey = (pumpPos.getY() - fromPos.getY()) + pumpY;
        float ez = (pumpPos.getZ() - fromPos.getZ()) + pumpZ;

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
        float r = activeVacuum ? 0.82f : 0.60f;
        float g = activeVacuum ? 0.56f : 0.44f;
        float b = activeVacuum ? 0.22f : 0.24f;
        renderCatenaryTube(poseStack, vc, sx, sy, sz, ex, ey, ez, 0.032f, r, g, b, 1.0f, light);
    }

    public static void renderCoolingWaterTube(PoseStack poseStack, MultiBufferSource bufferSource,
                                              BlockPos fromPos, float sx, float sy, float sz,
                                              BlockPos waterPos, boolean activeWater, int light) {
        if (waterPos == null) return;
        float waterX = 0.5f;
        float waterY = 0.72f;
        float waterZ = 0.5f;
        Level level = Minecraft.getInstance().level;
        if (level != null) {
            BlockState ws = level.getBlockState(waterPos);
            if (ws.getBlock() instanceof LabSinkBlock) {
                waterY = 0.56f;
            } else if (ws.getBlock() instanceof VacuumPumpBlock) {
                Direction pf = ws.hasProperty(VacuumPumpBlock.FACING) ? ws.getValue(VacuumPumpBlock.FACING) : Direction.NORTH;
                float[] xz = ReactionFlaskRenderer.rotateLocalXZNorthBase(0.74f, 0.42f, pf);
                waterX = xz[0];
                waterY = 0.78f;
                waterZ = xz[1];
                if (ws.hasProperty(VacuumPumpBlock.ON_BENCH) && ws.getValue(VacuumPumpBlock.ON_BENCH)) {
                    waterY -= 0.5f;
                }
            }
        }
        float ex = (waterPos.getX() - fromPos.getX()) + waterX;
        float ey = (waterPos.getY() - fromPos.getY()) + waterY;
        float ez = (waterPos.getZ() - fromPos.getZ()) + waterZ;

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucent(ReactionFlaskRenderer.WHITE_TEX));
        float r = activeWater ? 0.28f : 0.52f;
        float g = activeWater ? 0.78f : 0.60f;
        float b = activeWater ? 0.98f : 0.68f;
        float a = activeWater ? 0.88f : 0.68f;
        renderCatenaryTube(poseStack, vc, sx, sy, sz, ex, ey, ez, 0.027f, r, g, b, a, light);
    }

    /** 渲染加粗厚壁高压导气橡胶管（连接高压气体钢瓶减压阀宝塔口至烧瓶或手套箱） */
    public static void renderThickGasTube(PoseStack poseStack, MultiBufferSource bufferSource,
                                          BlockPos fromPos, float sx, float sy, float sz,
                                          BlockPos cylinderPos, boolean gasFlowing,
                                          @javax.annotation.Nullable String gasSmiles, int light) {
        if (cylinderPos == null) return;
        float cylX = 0.5f;
        float cylY = 1.64f;
        float cylZ = 0.5f;
        Level level = Minecraft.getInstance().level;
        if (level != null) {
            BlockState cs = level.getBlockState(cylinderPos);
            if (cs.getBlock() instanceof GasCylinderBlock && cs.hasProperty(GasCylinderBlock.FACING)) {
                Direction facing = cs.getValue(GasCylinderBlock.FACING);
                Direction right = facing.getCounterClockWise();
                cylX = 0.5f + right.getStepX() * 0.40f;
                cylZ = 0.5f + right.getStepZ() * 0.40f;
                if (cs.hasProperty(GasCylinderBlock.ON_BENCH) && cs.getValue(GasCylinderBlock.ON_BENCH)) {
                    cylY = 1.14f;
                }
            }
        }
        float ex = (cylinderPos.getX() - fromPos.getX()) + cylX;
        float ey = (cylinderPos.getY() - fromPos.getY()) + cylY;
        float ez = (cylinderPos.getZ() - fromPos.getZ()) + cylZ;

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
        // 厚壁高压橡胶管外观：深炭黑/耐压暗红厚壁，开阀通气时隐约透出对应气体色标高亮
        float r = 0.19f;
        float g = 0.16f;
        float b = 0.17f;
        if (gasFlowing && gasSmiles != null && !gasSmiles.isBlank()) {
            int band = GasChemistryHelper.getCylinderBandColor(gasSmiles);
            float br = ((band >> 16) & 0xFF) / 255.0f;
            float bg = ((band >> 8) & 0xFF) / 255.0f;
            float bb = (band & 0xFF) / 255.0f;
            r = 0.18f + br * 0.28f;
            g = 0.16f + bg * 0.28f;
            b = 0.17f + bb * 0.28f;
        }
        renderCatenaryTube(poseStack, vc, sx, sy, sz, ex, ey, ez, 0.048f, r, g, b, 1.0f, light);
    }

    private static void renderCatenaryTube(PoseStack poseStack, VertexConsumer vc,
                                           float x0, float y0, float z0,
                                           float x1, float y1, float z1,
                                           float radius,
                                           float r, float g, float b, float a, int light) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dz = z1 - z0;
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 0.05f) return;

        float sag = Math.min(0.52f, 0.12f + dist * 0.055f);

        Vector3f[] pts = new Vector3f[SEGMENTS + 1];
        for (int i = 0; i <= SEGMENTS; i++) {
            float t = (float) i / SEGMENTS;
            float px = x0 + dx * t;
            float py = y0 + dy * t - sag * 4.0f * t * (1.0f - t);
            float pz = z0 + dz * t;
            pts[i] = new Vector3f(px, py, pz);
        }

        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();

        Vector3f[] prevRing = null;
        for (int i = 0; i <= SEGMENTS; i++) {
            Vector3f tangent = new Vector3f();
            if (i == 0) {
                pts[1].sub(pts[0], tangent);
            } else if (i == SEGMENTS) {
                pts[SEGMENTS].sub(pts[SEGMENTS - 1], tangent);
            } else {
                pts[i + 1].sub(pts[i - 1], tangent);
            }
            if (tangent.lengthSquared() < 1e-6f) {
                tangent.set(0, 1, 0);
            } else {
                tangent.normalize();
            }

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
                    float shade = (s == 0) ? 1.0f : (s == 2 ? 0.72f : 0.86f);
                    // 右手定则朝外 CCW 绕序：避免 entitySolid 背面剔除导致看到管壁内侧
                    emitQuad(vc, pose, normal,
                            prevRing[s], ring[s], ring[next], prevRing[next],
                            r * shade, g * shade, b * shade, a, light);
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
