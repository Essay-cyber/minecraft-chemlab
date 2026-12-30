package com.yourmod.chemlab.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.yourmod.chemlab.block.LabInfoBoardBlock;
import com.yourmod.chemlab.block.entity.LabInfoBoardBlockEntity;
import com.yourmod.chemlab.core.model.HazardSignType;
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

/**
 * 高校「实验室安全信息卡」3D 墙面实时渲染器：
 * 1:1 复刻参考图蓝白亚克力风格，将玩家自由填写的实验室名称、类别、风险等级、负责人、电话、
 * 4 枚重点警示图标、灭火要点勾选框、注意事项与应急电话直接清晰呈现在墙面挂牌上。
 */
public class LabInfoBoardRenderer implements BlockEntityRenderer<LabInfoBoardBlockEntity> {
    private final Font font;

    public LabInfoBoardRenderer(BlockEntityRendererProvider.Context ctx) {
        this.font = ctx.getFont();
    }

    @Override
    public void render(LabInfoBoardBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(LabInfoBoardBlock.FACING)
                ? state.getValue(LabInfoBoardBlock.FACING) : Direction.NORTH;

        poseStack.pushPose();
        poseStack.translate(0.5, 0.5, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(LabHazardSignRenderer.facingToYaw(facing)));
        poseStack.translate(0.0, 0.0, -0.5 + 1.24f / 16.0f);

        // 1. 绘制蓝白亚克力卡片底板结构（宽高 0.90 × 0.90 格）
        VertexConsumer solid = bufferSource.getBuffer(RenderType.entitySolid(ReactionFlaskRenderer.WHITE_TEX));
        Matrix4f mat = poseStack.last().pose();
        Matrix3f nrm = poseStack.last().normal();

        // 蓝色主题边框
        flatQuad(solid, mat, nrm, -0.45f, -0.45f, 0.45f, 0.45f, 0.0f, 0.08f, 0.29f, 0.62f, packedLight);
        // 顶部深蓝标题条
        flatQuad(solid, mat, nrm, -0.43f, 0.28f, 0.43f, 0.43f, 0.001f, 0.06f, 0.25f, 0.56f, packedLight);
        // 纯白信息主体区
        flatQuad(solid, mat, nrm, -0.42f, -0.36f, 0.42f, 0.27f, 0.001f, 0.96f, 0.98f, 1.00f, packedLight);
        // 重点提示蓝条
        flatQuad(solid, mat, nrm, -0.40f, -0.02f, 0.40f, 0.03f, 0.002f, 0.16f, 0.56f, 0.84f, packedLight);
        // 风险等级彩色小胶囊底板（与第一行“类别”严格平齐：y ∈ [0.192, 0.242] 对应 ty ∈ [-48, -38]）
        int riskRgb = be.getRiskGradeColor();
        flatQuad(solid, mat, nrm, 0.04f, 0.192f, 0.40f, 0.242f, 0.002f,
                ((riskRgb >> 16) & 0xFF) / 255f, ((riskRgb >> 8) & 0xFF) / 255f, (riskRgb & 0xFF) / 255f, packedLight);
        // 四角银色广告钉
        for (float cx : new float[]{-0.40f, 0.40f}) {
            for (float cy : new float[]{-0.405f, 0.395f}) {
                flatQuad(solid, mat, nrm, cx - 0.022f, cy - 0.022f, cx + 0.022f, cy + 0.022f,
                        0.003f, 0.80f, 0.84f, 0.89f, packedLight);
            }
        }

        // 2. 绘制 4 枚自选 64×64 高清重点警示小图标
        int[] slots = be.getHazardSlots();
        float iconSize = 0.155f;
        float startX = -0.365f;
        float gap = 0.19f;
        for (int i = 0; i < 4; i++) {
            int ord = slots[i];
            if (ord < 0 || ord >= HazardSignType.values().length) continue;
            HazardSignType sign = HazardSignType.values()[ord];
            float ix0 = startX + i * gap;
            float iy1 = -0.038f;
            float iy0 = iy1 - iconSize;
            VertexConsumer iconVc = bufferSource.getBuffer(RenderType.entityCutoutNoCull(sign.getTexture()));
            iconVc.vertex(mat, ix0, iy1, 0.003f).color(255, 255, 255, 255).uv(0, 0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(nrm, 0, 0, 1).endVertex();
            iconVc.vertex(mat, ix0, iy0, 0.003f).color(255, 255, 255, 255).uv(0, 1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(nrm, 0, 0, 1).endVertex();
            iconVc.vertex(mat, ix0 + iconSize, iy0, 0.003f).color(255, 255, 255, 255).uv(1, 1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(nrm, 0, 0, 1).endVertex();
            iconVc.vertex(mat, ix0 + iconSize, iy1, 0.003f).color(255, 255, 255, 255).uv(1, 0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight).normal(nrm, 0, 0, 1).endVertex();
        }

        // 3. 在 160×160 虚拟排版坐标系内绘制全部用户自定义中文信息
        poseStack.pushPose();
        poseStack.translate(0.0, 0.0, 0.0045f);
        float s = 0.0050f; // 1px 字体 = 0.005 格，0.84 格 ≈ 168px 宽，字迹清晰锐利
        poseStack.scale(s, -s, s);
        Matrix4f textMat = poseStack.last().pose();

        // 顶栏标题
        drawCentered(textMat, bufferSource, "实验室安全信息卡", 0, -82, 0xFFFFFF, packedLight);
        drawCentered(textMat, bufferSource, trim(be.getLabName(), 156), 0, -70, 0xD8EEFF, packedLight);

        // 第一行：类别 + 风险等级（左右完全齐平）
        drawLeft(textMat, bufferSource, "类别:" + trim(be.getLabCategory(), 62), -79, -46, 0x1A2430, packedLight);
        drawCentered(textMat, bufferSource, trim(be.getRiskGradeLabel(), 68), 44, -46, 0xFFFFFF, packedLight);

        // 第二行：负责人 + 手机（左右完全齐平）
        drawLeft(textMat, bufferSource, "负责:" + trim(be.getLeaderName(), 58), -79, -33, 0x1A2430, packedLight);
        drawLeft(textMat, bufferSource, "电话:" + trim(be.getPhone(), 68), 4, -33, 0x1A2430, packedLight);

        // 第三行：校内应急电话
        drawLeft(textMat, bufferSource, trim(be.getEmergencyPhone(), 158), -79, -20, 0x0F3C7A, packedLight);

        // 重点提示蓝条文字
        drawCentered(textMat, bufferSource, "重点提示  Safety Tips", 0, -4, 0xFFFFFF, packedLight);

        // 4 个警示小图标底部迷你名称
        for (int i = 0; i < 4; i++) {
            int ord = slots[i];
            if (ord < 0 || ord >= HazardSignType.values().length) continue;
            String n = trim(HazardSignType.values()[ord].getNameZh(), 36);
            float cx = (-0.365f + i * 0.19f + 0.0775f) / s;
            drawCentered(textMat, bufferSource, n, cx, 40, 0x26323F, packedLight);
        }

        // 灭火要点勾选汇总
        StringBuilder ext = new StringBuilder("灭火:");
        int mask = be.getExtinguishMask();
        for (int i = 0; i < LabInfoBoardBlockEntity.EXTINGUISH_LABELS.length; i++) {
            boolean checked = (mask & (1 << i)) != 0;
            ext.append(checked ? "■" : "□").append(LabInfoBoardBlockEntity.EXTINGUISH_LABELS[i]).append(" ");
        }
        drawLeft(textMat, bufferSource, trim(ext.toString(), 158), -79, 51, 0x1D2836, packedLight);

        // 注意事项
        String noteLine = be.getNotes().isBlank() ? "注意: 遵守实验室安全操作规程" : ("注意: " + be.getNotes());
        drawLeft(textMat, bufferSource, trim(noteLine, 158), -79, 61, 0x455364, packedLight);

        // 底部深蓝栏
        drawCentered(textMat, bufferSource, "火警 119    急救 120    安全第一", 0, 76, 0xE8F3FF, packedLight);

        poseStack.popPose();
        poseStack.popPose();
    }

    private void drawLeft(Matrix4f mat, MultiBufferSource buf, String text, float x, float y, int color, int light) {
        font.drawInBatch(text, x, y, color, false, mat, buf, Font.DisplayMode.NORMAL, 0, light);
    }

    private void drawCentered(Matrix4f mat, MultiBufferSource buf, String text, float cx, float y, int color, int light) {
        float w = font.width(text);
        font.drawInBatch(text, cx - w * 0.5f, y, color, false, mat, buf, Font.DisplayMode.NORMAL, 0, light);
    }

    private String trim(String text, int maxW) {
        if (text == null) return "";
        if (font.width(text) <= maxW) return text;
        int end = text.length();
        while (end > 1 && font.width(text.substring(0, end) + "…") > maxW) end--;
        return text.substring(0, end) + "…";
    }

    private static void flatQuad(VertexConsumer vc, Matrix4f mat, Matrix3f nrm,
                                 float x0, float y0, float x1, float y1, float z,
                                 float r, float g, float b, int light) {
        vc.vertex(mat, x0, y1, z).color(r, g, b, 1f).uv(0, 0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(nrm, 0, 0, 1).endVertex();
        vc.vertex(mat, x0, y0, z).color(r, g, b, 1f).uv(0, 1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(nrm, 0, 0, 1).endVertex();
        vc.vertex(mat, x1, y0, z).color(r, g, b, 1f).uv(1, 1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(nrm, 0, 0, 1).endVertex();
        vc.vertex(mat, x1, y1, z).color(r, g, b, 1f).uv(1, 0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(nrm, 0, 0, 1).endVertex();
    }
}
