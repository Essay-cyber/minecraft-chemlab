package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.ChromatographyColumnBlockEntity;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 现代有机分析表征谱图工作站（纯客户端高清绘制）：
 * - FTIR 红外光谱模式：4000 ~ 400 cm^-1 实时透过率 (%T) 洛伦兹曲线 + 官能团吸收峰标注
 * - GC-MS 气质联用模式：TIC 总离子流色谱图 + 可切换组分的 EI 质谱棒图 (m/z, M+, 特征碎片)
 * - TLC 紫外显色模式：254 / 365 nm 暗箱荧光薄层色谱板可视化，精确展示原点线、前沿线与 Rf 值
 */
@OnlyIn(Dist.CLIENT)
public class ChemSpectraScreen extends Screen {
    public enum Mode { IR, GCMS, TLC }

    private final Mode mode;
    private final Mixture sample;
    private final int eluentLevel;
    private final int uvWaveNm;

    private List<ChemAnalyticsHelper.IrPeak> irPeaks = List.of();
    private List<ChemAnalyticsHelper.GcPeak> gcPeaks = List.of();
    private int selectedGcIndex = 0;
    private int syncedRevision = -1;

    private record TlcSpot(String nameZh, double rf, int rgb) {}
    private List<TlcSpot> tlcSpots = List.of();

    public static void openIr(Mixture sample) {
        Minecraft.getInstance().setScreen(new ChemSpectraScreen(Mode.IR, sample, 2, 254));
    }

    public static void openGcMs(Mixture sample) {
        Minecraft.getInstance().setScreen(new ChemSpectraScreen(Mode.GCMS, sample, 2, 254));
    }

    public static void openTlc(Mixture sample, int eluentLevel, int uvWaveNm) {
        Minecraft.getInstance().setScreen(new ChemSpectraScreen(Mode.TLC, sample, eluentLevel, uvWaveNm));
    }

    private ChemSpectraScreen(Mode mode, Mixture sample, int eluentLevel, int uvWaveNm) {
        super(Component.literal(switch (mode) {
            case IR -> "FTIR-ATR 傅里叶变换红外光谱工作站";
            case GCMS -> "GC-MS 气相色谱-质谱联用分析工作站";
            case TLC -> "TLC 薄层色谱紫外荧光显色暗箱 (" + uvWaveNm + " nm)";
        }));
        this.mode = mode;
        this.sample = sample != null ? sample.copy() : new Mixture();
        this.eluentLevel = eluentLevel;
        this.uvWaveNm = uvWaveNm;

        if (mode == Mode.IR) {
            this.irPeaks = ChemAnalyticsHelper.computeIrSpectrum(this.sample);
        } else if (mode == Mode.GCMS) {
            this.gcPeaks = ChemAnalyticsHelper.computeGcMs(this.sample);
        } else {
            rebuildTlcSpots();
        }
        this.syncedRevision = RealisticSynthesisManager.getClientRevision();
    }

    private void rebuildTlcSpots() {
        List<TlcSpot> list = new ArrayList<>();
        for (String smi : this.sample.getPresentSpecies()) {
            double rf = ChemAnalyticsHelper.computeTlcRf(smi, eluentLevel);
            var info = ChemDatabase.getInstance().getCompound(smi);
            String rawName = info.map(CompoundInfo::nameZh).orElse(smi);
            String name = RealisticSynthesisManager.displayName(null, smi, rawName);
            int rgb = info.map(CompoundInfo::colorRgb).orElse(0x66EEFF);
            list.add(new TlcSpot(name, rf, rgb));
        }
        list.sort(Comparator.comparingDouble(TlcSpot::rf).reversed());
        this.tlcSpots = list;
    }

    @Override
    protected void init() {
        int panelW = 340;
        int panelH = 224;
        int left = (this.width - panelW) / 2;
        int top = (this.height - panelH) / 2;

        if (mode == Mode.GCMS && gcPeaks.size() > 1) {
            addRenderableWidget(Button.builder(Component.literal("◀ 上一峰"), btn -> {
                selectedGcIndex = (selectedGcIndex - 1 + gcPeaks.size()) % gcPeaks.size();
            }).bounds(left + 12, top + panelH - 26, 68, 18).build());

            addRenderableWidget(Button.builder(Component.literal("下一峰 ▶"), btn -> {
                selectedGcIndex = (selectedGcIndex + 1) % gcPeaks.size();
            }).bounds(left + 86, top + panelH - 26, 68, 18).build());
        }

        addRenderableWidget(Button.builder(Component.literal("关闭报告"), btn -> onClose())
                .bounds(left + panelW - 76, top + panelH - 26, 64, 18).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (this.syncedRevision != RealisticSynthesisManager.getClientRevision()) {
            if (mode == Mode.GCMS) {
                this.gcPeaks = ChemAnalyticsHelper.computeGcMs(this.sample);
            } else if (mode == Mode.TLC) {
                rebuildTlcSpots();
            }
            this.syncedRevision = RealisticSynthesisManager.getClientRevision();
        }
        renderBackground(g);
        int panelW = 340;
        int panelH = 224;
        int left = (this.width - panelW) / 2;
        int top = (this.height - panelH) / 2;

        // 工业深蓝金属外壳
        g.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF1A2A3B);
        g.fill(left, top, left + panelW, top + panelH, 0xFF0E1722);
        g.fill(left, top, left + panelW, top + 20, 0xFF1B334B);
        g.drawString(font, title, left + 10, top + 6, 0xFFE6F4FF, false);

        switch (mode) {
            case IR -> renderIr(g, left, top, panelW, panelH);
            case GCMS -> renderGcMs(g, left, top, panelW, panelH);
            case TLC -> renderTlc(g, left, top, panelW, panelH);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderIr(GuiGraphics g, int left, int top, int panelW, int panelH) {
        int gx = left + 30;
        int gy = top + 30;
        int gw = panelW - 44;
        int gh = 114;

        g.fill(gx, gy, gx + gw, gy + gh, 0xFF081018);
        // 网格线
        for (int i = 0; i <= 4; i++) {
            int y = gy + i * gh / 4;
            g.fill(gx, y, gx + gw, y + 1, 0xFF182A3C);
            g.drawString(font, (100 - i * 25) + "%", gx - 24, y - 3, 0xFF8AA4B8, false);
        }
        int[] ticks = {4000, 3500, 3000, 2500, 2000, 1500, 1000, 400};
        for (int wn : ticks) {
            int x = gx + (int) ((4000.0 - wn) / 3600.0 * gw);
            g.fill(x, gy, x + 1, gy + gh, 0xFF182A3C);
            g.drawString(font, String.valueOf(wn), x - 10, gy + gh + 3, 0xFF8AA4B8, false);
        }
        g.drawString(font, "波数 Wavenumber (cm⁻¹)  |  %T 透过率", gx + gw / 2 - 72, gy + gh + 14, 0xFF9AC8E8, false);

        // 绘制 4000 -> 400 cm^-1 实时红外谱线
        int prevY = -1;
        for (int px = 0; px < gw; px++) {
            double wn = 4000.0 - (px / (double) gw) * 3600.0;
            double trans = ChemAnalyticsHelper.sampleIrTransmittance(irPeaks, wn);
            int py = gy + (int) ((1.0 - trans) * (gh - 8)) + 4;
            if (prevY >= 0) {
                int yMin = Math.min(prevY, py);
                int yMax = Math.max(prevY, py);
                g.fill(gx + px, yMin, gx + px + 1, yMax + 1, 0xFF42E8A8);
            } else {
                g.fill(gx + px, py, gx + px + 1, py + 1, 0xFF42E8A8);
            }
            prevY = py;
        }

        // 标注前 6 个主要特征峰
        g.drawString(font, "检出特征官能团吸收峰:", left + 12, top + 162, 0xFFFFD873, false);
        int col = 0, row = 0;
        for (int i = 0; i < Math.min(6, irPeaks.size()); i++) {
            var p = irPeaks.get(i);
            int px = gx + (int) ((4000.0 - p.wavenumber()) / 3600.0 * gw);
            g.fill(px - 1, gy + 2, px + 2, gy + 6, 0xFFFFC857);
            String txt = String.format("%.0f %s", p.wavenumber(), p.label());
            g.drawString(font, txt, left + 12 + col * 108, top + 174 + row * 11, 0xFFD9F2FF, false);
            if (++col >= 3) { col = 0; row++; }
        }
        if (irPeaks.isEmpty()) {
            g.drawString(font, "未检出明显中红外特征有机吸收峰（可能为纯无机单质/惰性物）", left + 12, top + 176, 0xFFAAB8C4, false);
        }
        String rsStatus = RealisticSynthesisManager.buildSpectraStatusLine(null, sample);
        if (!rsStatus.isEmpty()) {
            int rsCol = rsStatus.contains("无法解锁") ? 0xFFFFB74D : (rsStatus.contains("已识别") ? 0xFF7CFF8B : 0xFF5CE1E6);
            g.drawString(font, rsStatus, left + 12, top + panelH - 21, rsCol, false);
        }
    }

    private void renderGcMs(GuiGraphics g, int left, int top, int panelW, int panelH) {
        int gx = left + 26;
        int gw = panelW - 40;

        // 上半部：TIC 总离子流色谱图
        int ticY = top + 28;
        int ticH = 62;
        g.fill(gx, ticY, gx + gw, ticY + ticH, 0xFF081018);
        g.drawString(font, "GC 总离子流色谱图 (TIC, RT 0~25 min)", gx + 4, ticY + 3, 0xFF7FD4FF, false);

        if (gcPeaks.isEmpty()) {
            g.drawString(font, "无气化有机组分（无机盐无法通过气相毛细管柱）", gx + 20, ticY + 28, 0xFFFF9880, false);
            return;
        }

        for (int i = 0; i < gcPeaks.size(); i++) {
            var p = gcPeaks.get(i);
            int px = gx + (int) (p.retentionMin() / 25.0 * (gw - 16)) + 8;
            int ph = Math.max(10, (int) (Math.min(100.0, p.areaPct()) / 100.0 * (ticH - 18)));
            boolean sel = (i == selectedGcIndex);
            int col = sel ? 0xFFFFD15C : 0xFF39C89A;
            // 高斯峰形近似
            for (int dx = -4; dx <= 4; dx++) {
                int h = (int) (ph * Math.exp(-(dx * dx) / 4.5));
                g.fill(px + dx, ticY + ticH - 2 - h, px + dx + 1, ticY + ticH - 2, col);
            }
            if (sel) {
                g.drawString(font, String.format("RT %.1fm (%.0f%%)", p.retentionMin(), p.areaPct()),
                        Math.min(gx + gw - 74, Math.max(gx + 2, px - 24)), ticY + 13, 0xFFFFE590, false);
            }
        }

        // 下半部：当前选中峰的 EI 质谱棒图
        var active = gcPeaks.get(Math.min(selectedGcIndex, gcPeaks.size() - 1));
        int msY = top + 100;
        int msH = 88;
        g.fill(gx, msY, gx + gw, msY + msH, 0xFF081018);
        if (RealisticSynthesisManager.isHidden(null, active.smiles())) {
            String anon = RealisticSynthesisManager.unknownLabel(active.smiles());
            g.drawString(font, String.format("EI 质谱图 (70 eV) · %s | 占比 %.1f%%", anon, active.areaPct()),
                    gx + 4, msY + 4, 0xFFFFD166, false);
            g.drawString(font, "该组分尚未解锁，已隐藏分子量 (M⁺) 与质谱碎片详情", gx + 20, msY + 34, 0xFFFF9F68, false);
            g.drawString(font, "请纯化至杂质 ≤ 5% 并完成 NMR + FTIR 测定后查看", gx + 20, msY + 50, 0xFF9AC8E8, false);
            g.drawString(font, "进度: " + RealisticSynthesisManager.formatScanProgress(null, active.smiles()),
                    gx + 20, msY + 66, 0xFF5CE1E6, false);
            return;
        }
        g.drawString(font, String.format("EI 质谱图 (70 eV) · %s | M⁺=%d | 占比 %.1f%%",
                active.nameZh(), active.molecularIon(), active.areaPct()), gx + 4, msY + 3, 0xFF9CE8B8, false);

        int maxMz = Math.max(100, active.molecularIon() + 20);
        for (var frag : active.fragments()) {
            int fx = gx + 10 + (int) ((frag.mz() / (double) maxMz) * (gw - 24));
            int fh = Math.max(8, (int) (frag.relIntensity() * (msH - 24)));
            boolean isM = frag.mz() == active.molecularIon();
            int color = isM ? 0xFFFF7A66 : 0xFF55C2FF;
            g.fill(fx, msY + msH - 12 - fh, fx + 2, msY + msH - 12, color);
            g.drawString(font, String.valueOf(frag.mz()), fx - 6, msY + msH - 10, 0xFFC8E0F4, false);
            if (isM || frag.relIntensity() >= 0.99) {
                g.drawString(font, frag.note(), Math.min(gx + gw - 54, Math.max(gx + 4, fx - 12)),
                        msY + msH - 22 - fh, isM ? 0xFFFFB2A6 : 0xFFFFE082, false);
            }
        }
    }

    private void renderTlc(GuiGraphics g, int left, int top, int panelW, int panelH) {
        // 左侧绘制暗箱硅胶板，右侧绘制每个斑点详细 Rf 表
        int plateX = left + 26;
        int plateY = top + 30;
        int plateW = 92;
        int plateH = 154;

        // 254 nm 绿荧光底色，365 nm 暗紫底色
        int bgCol = (uvWaveNm == 254) ? 0xFF2B6F4B : 0xFF24163D;
        g.fill(plateX - 2, plateY - 2, plateX + plateW + 2, plateY + plateH + 2, 0xFF4A3D6B);
        g.fill(plateX, plateY, plateX + plateW, plateY + plateH, bgCol);

        int originY = plateY + plateH - 18;
        int frontY = plateY + 14;
        g.fill(plateX + 6, originY, plateX + plateW - 6, originY + 1, 0xAAFFFFFF);
        g.fill(plateX + 6, frontY, plateX + plateW - 6, frontY + 1, 0xAA88D4FF);
        g.drawString(font, "前沿", plateX + plateW + 4, frontY - 3, 0xFF88D4FF, false);
        g.drawString(font, "原点", plateX + plateW + 4, originY - 3, 0xFFCCCCCC, false);

        int listX = left + 152;
        String elName = ChromatographyColumnBlockEntity.ELUENT_NAMES[Math.max(0, Math.min(5, eluentLevel))];
        g.drawString(font, "波长: " + uvWaveNm + " nm  |  展开剂: " + elName, listX, top + 32, 0xFFD9B8FF, false);
        g.drawString(font, "检出斑点与比移值 (Rf):", listX, top + 48, 0xFFFFDF80, false);

        for (int i = 0; i < tlcSpots.size(); i++) {
            TlcSpot s = tlcSpots.get(i);
            int sy = originY - (int) (s.rf() * (originY - frontY));
            int sx = plateX + plateW / 2 + ((i % 2 == 0) ? -4 : 4);
            int spotCol = (uvWaveNm == 254) ? 0xFF14211A : (0xFF000000 | s.rgb());
            g.fill(sx - 6, sy - 3, sx + 7, sy + 4, spotCol);
            g.fill(sx - 4, sy - 4, sx + 5, sy + 5, spotCol);

            if (i < 9) {
                g.drawString(font, String.format("Rf=%.2f  %s", s.rf(), s.nameZh()),
                        listX, top + 64 + i * 13, 0xFFEAF6FF, false);
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
