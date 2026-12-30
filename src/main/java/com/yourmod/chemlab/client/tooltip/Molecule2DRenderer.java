package com.yourmod.chemlab.client.tooltip;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.yourmod.chemlab.client.tooltip.MoleculeGraph2D.AromaticRing;
import com.yourmod.chemlab.client.tooltip.MoleculeGraph2D.AtomNode;
import com.yourmod.chemlab.client.tooltip.MoleculeGraph2D.BondEdge;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端高精度 2D 有机分子键线式矢量渲染器：
 * - 通过 POSITION_COLOR 四边形批次渲染任意角度平滑化学键（单键 / 双键 / 三键 / 芳环内切圆）
 * - 支持中点分段 CPK 双色化学键与杂原子标签端点自动避让
 * - 自动等比缩放并居中适配单分子大图或混合物微缩卡
 */
public final class Molecule2DRenderer {
    private static final int CARBON_BOND_RGB = 0xCFDCEB;
    private static final int AROMATIC_RING_RGB = 0x8CC4EC;
    /** 客户端兜底 2D 布局缓存：当旧存档或未同步 SMILES 缺少 graph_2d 时即时生成键线式，避免误显示为原始 SMILES */
    private static final Map<String, Optional<MoleculeGraph2D>> FALLBACK_GRAPH_CACHE = new ConcurrentHashMap<>();

    private Molecule2DRenderer() {}

    private static MoleculeGraph2D resolveFallbackGraph(String smiles) {
        if (smiles == null || smiles.isBlank() || smiles.length() <= 2) return null;
        return FALLBACK_GRAPH_CACHE.computeIfAbsent(smiles, s -> {
            try {
                PureJavaSmilesLayout.MolGraph mg = PureJavaSmilesLayout.parseSmiles(s);
                if (mg == null || mg.atoms.size() < 2 || mg.bonds.isEmpty()) {
                    return Optional.empty();
                }
                String json = PureJavaSmilesLayout.generateGraph2DJson(mg);
                MoleculeGraph2D parsed = MoleculeGraph2D.parseCached(json);
                return (parsed != null && parsed.isValid() && !parsed.bonds().isEmpty())
                        ? Optional.of(parsed) : Optional.empty();
            } catch (Exception ignored) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    public static void render(GuiGraphics g, Font font,
                              MoleculeGraph2D graph,
                              String smiles, String formula,
                              int boxX, int boxY, int boxW, int boxH,
                              boolean compact) {
        if (graph == null || !graph.isValid() || graph.bonds().isEmpty()) {
            MoleculeGraph2D fallback = resolveFallbackGraph(smiles);
            if (fallback != null) {
                graph = fallback;
            } else {
                renderNonBondedFormula(g, font, smiles, formula, boxX, boxY, boxW, boxH, compact);
                return;
            }
        }

        List<AtomNode> atoms = graph.atoms();
        float padX = compact ? 11.0f : 16.0f;
        float padY = compact ? 9.0f : 12.0f;
        float availW = Math.max(12.0f, boxW - padX * 2f);
        float availH = Math.max(12.0f, boxH - padY * 2f);

        float spanX = Math.max(graph.maxX() - graph.minX(), 0.001f);
        float spanY = Math.max(graph.maxY() - graph.minY(), 0.001f);

        float scale = Math.min(availW / spanX, availH / spanY);
        // 限制最大平均键长，防止双原子/极小分子拉伸成跨屏长棍
        float maxAvgBondPx = compact ? 18.0f : 26.0f;
        float estBondPx = graph.avgBondLength() * scale;
        if (estBondPx > maxAvgBondPx) {
            scale *= (maxAvgBondPx / estBondPx);
        }

        float midX = (graph.minX() + graph.maxX()) * 0.5f;
        float midY = (graph.minY() + graph.maxY()) * 0.5f;
        float centerX = boxX + boxW * 0.5f;
        float centerY = boxY + boxH * 0.5f;

        float[] sx = new float[atoms.size()];
        float[] sy = new float[atoms.size()];
        for (int i = 0; i < atoms.size(); i++) {
            AtomNode a = atoms.get(i);
            sx[i] = centerX + (a.x() - midX) * scale;
            sy[i] = centerY + (a.y() - midY) * scale;
        }

        float bondPx = graph.avgBondLength() * scale;
        float lineWidth = compact ? 1.05f : 1.28f;
        float doubleGap = Math.max(2.1f, Math.min(compact ? 2.9f : 3.6f, bondPx * 0.17f));
        float tripleGap = Math.max(2.0f, Math.min(compact ? 2.6f : 3.2f, bondPx * 0.15f));
        float textScale = compact ? 0.62f : 0.74f;
        float labelTrim = compact ? 4.3f : 5.4f;

        // 1. 批量绘制所有矢量化学键与芳香内切环
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        Matrix4f mat = g.pose().last().pose();
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        List<BondEdge> bondList = graph.bonds();
        int nb = bondList.size();
        boolean hasDepth = graph.hasDepth();
        List<float[]>[] gaps = null;
        Integer[] drawOrder = new Integer[nb];
        for (int i = 0; i < nb; i++) drawOrder[i] = i;

        if (hasDepth && nb >= 2) {
            int[] ba = new int[nb];
            int[] bb = new int[nb];
            float[] az = new float[atoms.size()];
            for (int i = 0; i < atoms.size(); i++) az[i] = atoms.get(i).z();
            for (int i = 0; i < nb; i++) {
                BondEdge e = bondList.get(i);
                ba[i] = e.a();
                bb[i] = e.b();
            }
            gaps = computeDepthGaps(sx, sy, az, ba, bb, lineWidth * 2.5f);
            java.util.Arrays.sort(drawOrder, Comparator.comparingDouble(idx ->
                    (az[ba[idx]] + az[bb[idx]]) * 0.5));
        }

        for (int oi = 0; oi < nb; oi++) {
            int bi = drawOrder[oi];
            BondEdge bond = bondList.get(bi);
            AtomNode a = atoms.get(bond.a());
            AtomNode b = atoms.get(bond.b());
            float x1 = sx[bond.a()], y1 = sy[bond.a()];
            float x2 = sx[bond.b()], y2 = sy[bond.b()];

            float dx = x2 - x1;
            float dy = y2 - y1;
            float len = (float) Math.hypot(dx, dy);
            if (len < 1.0f) continue;

            float ux = dx / len;
            float uy = dy / len;
            // 杂原子及带电荷标签中心留白，避免键线穿透字母与形式电荷符号
            float trimScaleA = (a.hasLabel() && a.displayLabel().length() >= 2) ? 1.25f : 1.0f;
            float trimScaleB = (b.hasLabel() && b.displayLabel().length() >= 2) ? 1.25f : 1.0f;
            float trimA = a.hasLabel() ? Math.min(labelTrim * trimScaleA, len * 0.30f) : 0f;
            float trimB = b.hasLabel() ? Math.min(labelTrim * trimScaleB, len * 0.30f) : 0f;
            if (trimA + trimB > len * 0.64f) {
                float s = (len * 0.64f) / (trimA + trimB);
                trimA *= s;
                trimB *= s;
            }
            float tStart = trimA / len;
            float tEnd = 1.0f - trimB / len;
            if (tEnd <= tStart + 0.01f) continue;

            int baseA = "C".equals(a.symbol()) ? CARBON_BOND_RGB : a.colorRgb();
            int baseB = "C".equals(b.symbol()) ? CARBON_BOND_RGB : b.colorRgb();
            float zAvg = (a.z() + b.z()) * 0.5f;
            int colorA = hasDepth ? shadeColor(baseA, ("C".equals(a.symbol()) ? 0.72f : 0.78f) + ("C".equals(a.symbol()) ? 0.28f : 0.22f) * zAvg) : baseA;
            int colorB = hasDepth ? shadeColor(baseB, ("C".equals(b.symbol()) ? 0.72f : 0.78f) + ("C".equals(b.symbol()) ? 0.28f : 0.22f) * zAvg) : baseB;
            List<float[]> bGaps = gaps != null ? gaps[bi] : null;

            float nx = -uy;
            float ny = ux;

            if (bond.type() == 2) {
                if (bond.hasRingCenter()) {
                    // 环内双键：主线位于环边，副线向环质心内侧缩进绘制（共用断口避免单侧穿模）
                    float rcx = centerX + (bond.ringCenterX() - midX) * scale;
                    float rcy = centerY + (bond.ringCenterY() - midY) * scale;
                    float toCx = rcx - (x1 + x2) * 0.5f;
                    float toCy = rcy - (y1 + y2) * 0.5f;
                    float sign = (toCx * nx + toCy * ny >= 0f) ? 1f : -1f;
                    addGappedSplitLine(buf, mat, x1, y1, x2, y2, 0f, 0f, tStart, tEnd, bGaps, lineWidth, colorA, colorB);
                    float baseInset = Math.min(2.6f, len * 0.14f);
                    float innerTrimA = Math.max(trimA, baseInset);
                    float innerTrimB = Math.max(trimB, baseInset);
                    if (innerTrimA + innerTrimB > len * 0.68f) {
                        float s = (len * 0.68f) / (innerTrimA + innerTrimB);
                        innerTrimA *= s;
                        innerTrimB *= s;
                    }
                    addGappedSplitLine(buf, mat, x1, y1, x2, y2, nx * sign * doubleGap, ny * sign * doubleGap,
                            innerTrimA / len, 1.0f - innerTrimB / len, bGaps, lineWidth * 0.9f, colorA, colorB);
                } else {
                    float half = doubleGap * 0.5f;
                    addGappedSplitLine(buf, mat, x1, y1, x2, y2, nx * half, ny * half, tStart, tEnd, bGaps, lineWidth * 0.92f, colorA, colorB);
                    addGappedSplitLine(buf, mat, x1, y1, x2, y2, -nx * half, -ny * half, tStart, tEnd, bGaps, lineWidth * 0.92f, colorA, colorB);
                }
            } else if (bond.type() == 3) {
                addGappedSplitLine(buf, mat, x1, y1, x2, y2, 0f, 0f, tStart, tEnd, bGaps, lineWidth * 0.92f, colorA, colorB);
                addGappedSplitLine(buf, mat, x1, y1, x2, y2, nx * tripleGap, ny * tripleGap, tStart, tEnd, bGaps, lineWidth * 0.85f, colorA, colorB);
                addGappedSplitLine(buf, mat, x1, y1, x2, y2, -nx * tripleGap, -ny * tripleGap, tStart, tEnd, bGaps, lineWidth * 0.85f, colorA, colorB);
            } else if (bond.type() == 4 && !bond.inAromaticRing()) {
                // 非 5/6 元环中的芳香键兜底双线
                float half = doubleGap * 0.45f;
                int aromCol = hasDepth ? shadeColor(AROMATIC_RING_RGB, 0.72f + 0.28f * zAvg) : AROMATIC_RING_RGB;
                addGappedSplitLine(buf, mat, x1, y1, x2, y2, nx * half, ny * half, tStart, tEnd, bGaps, lineWidth * 0.9f, colorA, colorB);
                addGappedSplitLine(buf, mat, x1, y1, x2, y2, -nx * half, -ny * half, tStart, tEnd, bGaps, lineWidth * 0.65f, aromCol, aromCol);
            } else if (bond.type() == 5) {
                // 三中心两电子桥键 (3c-2e，如乙硼烷 B2H6 双氢桥)：分段虚线矢量绘制
                float ax = x1 + ux * trimA, ay = y1 + uy * trimA;
                float bx = x2 - ux * trimB, by = y2 - uy * trimB;
                int segs = 4;
                float segLen = (float) Math.hypot(bx - ax, by - ay);
                if (segLen > 1.5f) {
                    for (int s = 0; s < segs; s++) {
                        float t0 = s / (float) segs;
                        float t1 = (s + 0.56f) / (float) segs;
                        float px0 = ax + (bx - ax) * t0;
                        float py0 = ay + (by - ay) * t0;
                        float px1 = ax + (bx - ax) * t1;
                        float py1 = ay + (by - ay) * t1;
                        int segColor = (t0 + t1) * 0.5f < 0.5f ? colorA : colorB;
                        addSplitLine(buf, mat, px0, py0, px1, py1, lineWidth * 0.85f, segColor, segColor);
                    }
                }
            } else {
                // 单键 或 芳香环外框单键
                addGappedSplitLine(buf, mat, x1, y1, x2, y2, 0f, 0f, tStart, tEnd, bGaps, lineWidth, colorA, colorB);
            }
        }

        // 绘制 5/6 元芳香环内切共轭圆环 / 3D 透视椭圆
        for (AromaticRing ring : graph.aromaticRings()) {
            float rcx = centerX + (ring.cx() - midX) * scale;
            float rcy = centerY + (ring.cy() - midY) * scale;
            float ax = ring.ax() * scale;
            float ay = ring.ay() * scale;
            float bx = ring.bx() * scale;
            float by = ring.by() * scale;
            float maxR = (float) Math.max(Math.hypot(ax, ay), Math.hypot(bx, by));
            if (maxR >= 2.2f) {
                addEllipseOutline(buf, mat, rcx, rcy, ax, ay, bx, by, lineWidth * 0.85f, AROMATIC_RING_RGB, 24);
            }
        }

        BufferUploader.drawWithShader(buf.end());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();

        // 2. 绘制杂原子与隐式氢符号标签
        PoseStack pose = g.pose();
        for (int i = 0; i < atoms.size(); i++) {
            AtomNode atom = atoms.get(i);
            if (!atom.hasLabel()) continue;
            String label = atom.displayLabel();
            int w = font.width(label);
            pose.pushPose();
            pose.translate(sx[i], sy[i], 0.0f);
            pose.scale(textScale, textScale, 1.0f);
            float tx = -w * 0.5f;
            float ty = -font.lineHeight * 0.5f + 0.5f;
            g.drawString(font, label, Math.round(tx), Math.round(ty), 0xFF000000 | atom.colorRgb(), true);
            pose.popPose();
        }
    }

    private static void renderNonBondedFormula(GuiGraphics g, Font font,
                                               String smiles, String formula,
                                               int boxX, int boxY, int boxW, int boxH,
                                               boolean compact) {
        String display = MoleculeGraph2D.formatNonBondedDisplay(smiles, formula);
        int color = 0xFF7FD9FF;
        if ("O".equals(smiles)) color = 0xFF66D9FF;
        else if (smiles.contains("Cl")) color = 0xFF5CE67A;
        else if (smiles.contains("Br")) color = 0xFFE67A52;
        else if (smiles.contains("Na") || smiles.contains("Mg")) color = 0xFF9AE8EE;

        float textScale = compact ? 0.95f : 1.25f;
        int tw = font.width(display);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(boxX + boxW * 0.5f, boxY + boxH * 0.5f - (compact ? 0f : 3f), 0.0f);
        pose.scale(textScale, textScale, 1.0f);
        g.drawString(font, display, Math.round(-tw * 0.5f), Math.round(-font.lineHeight * 0.5f), color, true);
        pose.popPose();

        if (!compact) {
            String sub = smiles.contains(".") ? "离子型化合物" : "无机 / 简单小分子";
            int sw = font.width(sub);
            pose.pushPose();
            pose.translate(boxX + boxW * 0.5f, boxY + boxH - 11f, 0.0f);
            pose.scale(0.68f, 0.68f, 1.0f);
            g.drawString(font, sub, Math.round(-sw * 0.5f), 0, 0xFF6F849E, false);
            pose.popPose();
        }
    }

    /** 计算 3D 投影交叉键对的靠后键断口区间（不依赖背景色，适配所有深浅卡片） */
    @SuppressWarnings("unchecked")
    public static List<float[]>[] computeDepthGaps(float[] sx, float[] sy, float[] az,
                                                   int[] ba, int[] bb, float gapHalfPx) {
        int nb = ba.length;
        List<float[]>[] gaps = new List[nb];
        for (int i = 0; i < nb; i++) {
            float x1 = sx[ba[i]], y1 = sy[ba[i]];
            float d1x = sx[bb[i]] - x1, d1y = sy[bb[i]] - y1;
            float l1 = (float) Math.hypot(d1x, d1y);
            if (l1 < 1.0f) continue;
            for (int j = i + 1; j < nb; j++) {
                if (ba[i] == ba[j] || ba[i] == bb[j] || bb[i] == ba[j] || bb[i] == bb[j]) continue;
                float x2 = sx[ba[j]], y2 = sy[ba[j]];
                float d2x = sx[bb[j]] - x2, d2y = sy[bb[j]] - y2;
                float l2 = (float) Math.hypot(d2x, d2y);
                if (l2 < 1.0f) continue;
                float denom = d1x * d2y - d1y * d2x;
                if (Math.abs(denom) < 1e-4f) continue;
                float dx = x2 - x1, dy = y2 - y1;
                float t1 = (dx * d2y - dy * d2x) / denom;
                float t2 = (dx * d1y - dy * d1x) / denom;
                if (t1 <= 0.06f || t1 >= 0.94f || t2 <= 0.06f || t2 >= 0.94f) continue;
                float z1 = az[ba[i]] + t1 * (az[bb[i]] - az[ba[i]]);
                float z2 = az[ba[j]] + t2 * (az[bb[j]] - az[ba[j]]);
                if (Math.abs(z1 - z2) <= 0.02f) continue;
                int backIdx = z1 < z2 ? i : j;
                float tBack = z1 < z2 ? t1 : t2;
                float lBack = z1 < z2 ? l1 : l2;
                float dt = Math.min(0.20f, gapHalfPx / lBack);
                float g0 = Math.max(0.0f, tBack - dt);
                float g1 = Math.min(1.0f, tBack + dt);
                if (gaps[backIdx] == null) gaps[backIdx] = new ArrayList<>();
                gaps[backIdx].add(new float[]{g0, g1});
            }
        }
        return gaps;
    }

    /** 绘制带可选交叉断口的双色化学键（颜色严格按整键 t=0.5 中点分段） */
    public static void addGappedSplitLine(BufferBuilder buf, Matrix4f mat,
                                          float x1, float y1, float x2, float y2,
                                          float ox, float oy,
                                          float tStart, float tEnd,
                                          List<float[]> gaps,
                                          float width, int rgbA, int rgbB) {
        if (tEnd <= tStart + 0.005f) return;
        float dx = x2 - x1, dy = y2 - y1;
        if (gaps == null || gaps.isEmpty()) {
            addSplitLine(buf, mat,
                    x1 + dx * tStart + ox, y1 + dy * tStart + oy,
                    x1 + dx * tEnd + ox, y1 + dy * tEnd + oy,
                    width, rgbA, rgbB);
            return;
        }
        List<float[]> sorted = new ArrayList<>(gaps);
        sorted.sort(Comparator.comparingDouble(g -> g[0]));
        float cur = tStart;
        for (float[] gap : sorted) {
            float g0 = Math.max(tStart, gap[0]);
            float g1 = Math.min(tEnd, gap[1]);
            if (g1 <= cur) continue;
            if (g0 > cur + 0.005f) {
                emitSplitSubSegment(buf, mat, x1, y1, dx, dy, ox, oy, cur, g0, width, rgbA, rgbB);
            }
            cur = Math.max(cur, g1);
        }
        if (tEnd > cur + 0.005f) {
            emitSplitSubSegment(buf, mat, x1, y1, dx, dy, ox, oy, cur, tEnd, width, rgbA, rgbB);
        }
    }

    private static void emitSplitSubSegment(BufferBuilder buf, Matrix4f mat,
                                            float x1, float y1, float dx, float dy,
                                            float ox, float oy, float t0, float t1,
                                            float width, int rgbA, int rgbB) {
        if (rgbA == rgbB || t1 <= 0.5f) {
            addQuadLine(buf, mat,
                    x1 + dx * t0 + ox, y1 + dy * t0 + oy,
                    x1 + dx * t1 + ox, y1 + dy * t1 + oy,
                    width, rgbA, 245);
        } else if (t0 >= 0.5f) {
            addQuadLine(buf, mat,
                    x1 + dx * t0 + ox, y1 + dy * t0 + oy,
                    x1 + dx * t1 + ox, y1 + dy * t1 + oy,
                    width, rgbB, 245);
        } else {
            addQuadLine(buf, mat,
                    x1 + dx * t0 + ox, y1 + dy * t0 + oy,
                    x1 + dx * 0.5f + ox, y1 + dy * 0.5f + oy,
                    width, rgbA, 245);
            addQuadLine(buf, mat,
                    x1 + dx * 0.5f + ox, y1 + dy * 0.5f + oy,
                    x1 + dx * t1 + ox, y1 + dy * t1 + oy,
                    width, rgbB, 245);
        }
    }

    public static int shadeColor(int rgb, float factor) {
        int r = Math.max(0, Math.min(255, Math.round(((rgb >> 16) & 0xFF) * factor)));
        int g = Math.max(0, Math.min(255, Math.round(((rgb >> 8) & 0xFF) * factor)));
        int b = Math.max(0, Math.min(255, Math.round((rgb & 0xFF) * factor)));
        return (r << 16) | (g << 8) | b;
    }

    /** 中点硬切双色化学键（前半段取原子 A 配色，后半段取原子 B 配色） */
    private static void addSplitLine(BufferBuilder buf, Matrix4f mat,
                                     float x1, float y1, float x2, float y2,
                                     float width, int rgbA, int rgbB) {
        if (rgbA == rgbB) {
            addQuadLine(buf, mat, x1, y1, x2, y2, width, rgbA, 245);
            return;
        }
        float mx = (x1 + x2) * 0.5f;
        float my = (y1 + y2) * 0.5f;
        addQuadLine(buf, mat, x1, y1, mx, my, width, rgbA, 245);
        addQuadLine(buf, mat, mx, my, x2, y2, width, rgbB, 245);
    }

    private static void addQuadLine(BufferBuilder buf, Matrix4f mat,
                                    float x1, float y1, float x2, float y2,
                                    float width, int rgb, int alpha) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.05f) return;
        float halfW = width * 0.5f;
        float px = (-dy / len) * halfW;
        float py = (dx / len) * halfW;

        int r = (rgb >> 16) & 0xFF;
        int gr = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;

        buf.vertex(mat, x1 + px, y1 + py, 0.0f).color(r, gr, b, alpha).endVertex();
        buf.vertex(mat, x1 - px, y1 - py, 0.0f).color(r, gr, b, alpha).endVertex();
        buf.vertex(mat, x2 - px, y2 - py, 0.0f).color(r, gr, b, alpha).endVertex();
        buf.vertex(mat, x2 + px, y2 + py, 0.0f).color(r, gr, b, alpha).endVertex();
    }

    /** 通用透视内切椭圆描边（ax,ay 与 bx,by 为正交或斜交共轭半径向量；平面芳环自动退化为精确圆） */
    public static void addEllipseOutline(BufferBuilder buf, Matrix4f mat,
                                         float cx, float cy,
                                         float ax, float ay, float bx, float by,
                                         float width, int rgb, int segments) {
        float halfW = width * 0.5f;
        int r = (rgb >> 16) & 0xFF;
        int gr = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int alpha = 215;

        double step = (Math.PI * 2.0) / segments;
        for (int i = 0; i < segments; i++) {
            double a0 = i * step;
            double a1 = (i + 1) * step;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float px0 = ax * c0 + bx * s0;
            float py0 = ay * c0 + by * s0;
            float px1 = ax * c1 + bx * s1;
            float py1 = ay * c1 + by * s1;
            float l0 = Math.max(0.5f, (float) Math.hypot(px0, py0));
            float l1 = Math.max(0.5f, (float) Math.hypot(px1, py1));
            float nx0 = px0 / l0 * halfW, ny0 = py0 / l0 * halfW;
            float nx1 = px1 / l1 * halfW, ny1 = py1 / l1 * halfW;

            buf.vertex(mat, cx + px0 + nx0, cy + py0 + ny0, 0.0f).color(r, gr, b, alpha).endVertex();
            buf.vertex(mat, cx + px0 - nx0, cy + py0 - ny0, 0.0f).color(r, gr, b, alpha).endVertex();
            buf.vertex(mat, cx + px1 - nx1, cy + py1 - ny1, 0.0f).color(r, gr, b, alpha).endVertex();
            buf.vertex(mat, cx + px1 + nx1, cy + py1 + ny1, 0.0f).color(r, gr, b, alpha).endVertex();
        }
    }
}
