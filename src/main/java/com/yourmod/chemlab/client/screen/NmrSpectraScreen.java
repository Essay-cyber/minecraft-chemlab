package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.NmrSpectrometerBlockEntity.NmrScanRecord;
import com.yourmod.chemlab.core.chemistry.NmrSpectrumCalculator;
import com.yourmod.chemlab.core.chemistry.NmrSpectrumCalculator.CarbonPeak;
import com.yourmod.chemlab.core.chemistry.NmrSpectrumCalculator.NmrResult;
import com.yourmod.chemlab.core.chemistry.NmrSpectrumCalculator.NmrSolvent;
import com.yourmod.chemlab.core.chemistry.NmrSpectrumCalculator.ProtonPeak;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.network.LabInstrumentControlPacket;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Bruker AVANCE NEO 600 MHz 超导核磁共振波谱工作站交互 UI（纯客户端高清绘制）：
 * - 支持 ¹H NMR (600 MHz，含 n+1 裂分/J 偶合/可选积分阶梯曲线) 与 ¹³C NMR (151 MHz 质子去偶谱) 一键切换
 * - 支持 CDCl₃ / DMSO-d₆ / D₂O / CD₃OD 氘代溶剂切换（D₂O / CD₃OD 实时呈现活泼氢交换消失）
 * - 支持历史核磁谱图翻阅、单条删除与一键清空谱库
 * - 支持放大区间、鼠标悬停十字准星读取精确 δ ppm 与峰归属、分页峰表与超导磁体待机遥测控制台
 */
@OnlyIn(Dist.CLIENT)
public class NmrSpectraScreen extends Screen {
    private static final int PANEL_W = 392;
    private static final int PANEL_H = 264;

    private final List<NmrScanRecord> records = new ArrayList<>();
    private int recordIndex = 0;
    private Mixture sample;
    @Nullable
    private final BlockPos machinePos;

    private boolean isCarbonMode = false;
    private NmrSolvent solvent = NmrSolvent.CDCL3;
    private boolean showIntegral = true;
    private int zoomLevel = 0; // ¹H: 0=12..0, 1=10.5..6(芳区), 2=5.5..0(脂区); ¹³C: 0=220..0, 1=215..155, 2=150..0
    private int tablePage = 0;
    private int syncedRevision = -1;
    private NmrResult result;

    private Button modeBtn;
    private Button solventBtn;
    private Button zoomBtn;
    private Button integralBtn;
    private Button deleteBtn;
    private Button clearAllBtn;
    private Button prevRecBtn;
    private Button nextRecBtn;
    private Button prevPageBtn;
    private Button nextPageBtn;

    public static void open(Mixture sample, @Nullable BlockPos machinePos) {
        List<NmrScanRecord> list = new ArrayList<>();
        if (sample != null && !sample.isEmpty()) {
            list.add(new NmrScanRecord(sample.copy(), "当前样品"));
        }
        openWithHistory(list, 0, machinePos);
    }

    public static void openWithHistory(List<NmrScanRecord> history, int selectedIdx, @Nullable BlockPos machinePos) {
        Minecraft.getInstance().setScreen(new NmrSpectraScreen(history, selectedIdx, machinePos));
    }

    private NmrSpectraScreen(List<NmrScanRecord> history, int selectedIdx, @Nullable BlockPos machinePos) {
        super(Component.literal("Bruker AVANCE NEO 600 MHz 核磁共振波谱工作站"));
        if (history != null) {
            for (NmrScanRecord r : history) {
                if (r != null && r.mixture() != null && !r.mixture().isEmpty()) {
                    this.records.add(new NmrScanRecord(r.mixture().copy(), r.label()));
                }
            }
        }
        this.recordIndex = this.records.isEmpty() ? 0 : Math.max(0, Math.min(this.records.size() - 1, selectedIdx));
        this.machinePos = machinePos;
        syncActiveSample();
    }

    private void syncActiveSample() {
        if (records.isEmpty()) {
            this.sample = new Mixture();
            this.recordIndex = 0;
        } else {
            this.recordIndex = Math.max(0, Math.min(records.size() - 1, recordIndex));
            this.sample = records.get(recordIndex).mixture().copy();
        }
        recompute();
    }

    private void recompute() {
        this.result = NmrSpectrumCalculator.computeMixtureNmr(this.sample, this.solvent);
        this.syncedRevision = RealisticSynthesisManager.getClientRevision();
        this.tablePage = 0;
    }

    private double[] getAxisRange() {
        if (isCarbonMode) {
            return switch (zoomLevel) {
                case 1 -> new double[]{215.0, 155.0};
                case 2 -> new double[]{150.0, 0.0};
                default -> new double[]{220.0, 0.0};
            };
        }
        return switch (zoomLevel) {
            case 1 -> new double[]{10.5, 6.0};
            case 2 -> new double[]{5.5, 0.0};
            default -> new double[]{12.0, 0.0};
        };
    }

    private String getZoomLabel() {
        if (isCarbonMode) {
            return switch (zoomLevel) {
                case 1 -> "缩放:羰基区";
                case 2 -> "缩放:0~150";
                default -> "缩放:全谱";
            };
        }
        return switch (zoomLevel) {
            case 1 -> "缩放:芳/醛区";
            case 2 -> "缩放:脂肪区";
            default -> "缩放:全谱";
        };
    }

    @Override
    protected void init() {
        int left = (this.width - PANEL_W) / 2;
        int top = (this.height - PANEL_H) / 2;
        int barY = top + 24;

        // 顶部功能工具栏（总宽 376px：56+2+68+2+64+2+46+2+48+2+48+2+34 = 376）
        modeBtn = addRenderableWidget(Button.builder(Component.literal(isCarbonMode ? "¹³C → ¹H" : "¹H → ¹³C"), b -> {
            isCarbonMode = !isCarbonMode;
            zoomLevel = 0;
            tablePage = 0;
            updateButtons();
        }).bounds(left + 8, barY, 56, 16).build());

        solventBtn = addRenderableWidget(Button.builder(Component.literal("溶剂:" + solvent.label()), b -> {
            solvent = solvent.next();
            recompute();
            updateButtons();
        }).bounds(left + 66, barY, 68, 16).build());

        zoomBtn = addRenderableWidget(Button.builder(Component.literal(getZoomLabel()), b -> {
            zoomLevel = (zoomLevel + 1) % 3;
            updateButtons();
        }).bounds(left + 136, barY, 64, 16).build());

        integralBtn = addRenderableWidget(Button.builder(Component.literal(showIntegral ? "积分:开" : "积分:关"), b -> {
            showIntegral = !showIntegral;
            updateButtons();
        }).bounds(left + 202, barY, 46, 16).build());

        deleteBtn = addRenderableWidget(Button.builder(Component.literal("删除此谱"), b -> {
            if (records.isEmpty()) return;
            int delIdx = recordIndex;
            if (machinePos != null) {
                ModNetwork.sendToServer(new LabInstrumentControlPacket(
                        machinePos, LabInstrumentControlPacket.Action.PRIMARY_ACTION, delIdx));
            }
            records.remove(delIdx);
            if (recordIndex >= records.size()) recordIndex = Math.max(0, records.size() - 1);
            syncActiveSample();
            updateButtons();
        }).bounds(left + 250, barY, 48, 16).build());

        clearAllBtn = addRenderableWidget(Button.builder(Component.literal("清空谱库"), b -> {
            if (records.isEmpty()) return;
            if (machinePos != null) {
                ModNetwork.sendToServer(new LabInstrumentControlPacket(
                        machinePos, LabInstrumentControlPacket.Action.CLEAR_CONTENTS, 0));
            }
            records.clear();
            recordIndex = 0;
            syncActiveSample();
            updateButtons();
        }).bounds(left + 300, barY, 48, 16).build());

        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + 350, barY, 34, 16).build());

        // 历史谱图切换按钮（位于工具栏下方独立记录条左侧）
        int recBarY = top + 43;
        prevRecBtn = addRenderableWidget(Button.builder(Component.literal("◀"), b -> {
            if (recordIndex > 0) {
                recordIndex--;
                syncActiveSample();
                if (machinePos != null) {
                    ModNetwork.sendToServer(new LabInstrumentControlPacket(
                            machinePos, LabInstrumentControlPacket.Action.SET_STAGE, recordIndex));
                }
                updateButtons();
            }
        }).bounds(left + 12, recBarY, 16, 14).build());

        nextRecBtn = addRenderableWidget(Button.builder(Component.literal("▶"), b -> {
            if (recordIndex + 1 < records.size()) {
                recordIndex++;
                syncActiveSample();
                if (machinePos != null) {
                    ModNetwork.sendToServer(new LabInstrumentControlPacket(
                            machinePos, LabInstrumentControlPacket.Action.SET_STAGE, recordIndex));
                }
                updateButtons();
            }
        }).bounds(left + 30, recBarY, 16, 14).build());

        prevPageBtn = addRenderableWidget(Button.builder(Component.literal("◀"), b -> {
            if (tablePage > 0) tablePage--;
        }).bounds(left + PANEL_W - 44, top + PANEL_H - 22, 18, 16).build());

        nextPageBtn = addRenderableWidget(Button.builder(Component.literal("▶"), b -> {
            int maxPage = getMaxTablePage();
            if (tablePage < maxPage) tablePage++;
        }).bounds(left + PANEL_W - 24, top + PANEL_H - 22, 18, 16).build());

        updateButtons();
    }

    private void updateButtons() {
        if (modeBtn != null) modeBtn.setMessage(Component.literal(isCarbonMode ? "¹³C → ¹H" : "¹H → ¹³C"));
        if (solventBtn != null) solventBtn.setMessage(Component.literal("溶剂:" + solvent.label()));
        if (zoomBtn != null) zoomBtn.setMessage(Component.literal(getZoomLabel()));
        if (integralBtn != null) {
            integralBtn.setMessage(Component.literal(showIntegral ? "积分:开" : "积分:关"));
            integralBtn.active = !isCarbonMode;
        }
        boolean hasRecords = !records.isEmpty();
        if (deleteBtn != null) deleteBtn.active = hasRecords;
        if (clearAllBtn != null) clearAllBtn.active = hasRecords;
        if (prevRecBtn != null) prevRecBtn.active = recordIndex > 0;
        if (nextRecBtn != null) nextRecBtn.active = recordIndex + 1 < records.size();
    }

    private int getMaxTablePage() {
        int count = isCarbonMode ? result.cPeaks().size() : result.hPeaks().size();
        return Math.max(0, (count - 1) / 5);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (this.syncedRevision != RealisticSynthesisManager.getClientRevision()) {
            recompute();
        }
        renderBackground(g);
        int left = (this.width - PANEL_W) / 2;
        int top = (this.height - PANEL_H) / 2;

        // 外框与深蓝科研界面背景
        g.fill(left - 2, top - 2, left + PANEL_W + 2, top + PANEL_H + 2, 0xFF1E3248);
        g.fill(left, top, left + PANEL_W, top + PANEL_H, 0xFF0B141E);
        g.fill(left, top, left + PANEL_W, top + 21, 0xFF142A44);
        g.drawString(font, title, left + 10, top + 6, 0xFFEAF6FF, false);
        String lockStr = "14.1 T · 4.2K He · Lock: " + solvent.label();
        g.drawString(font, lockStr, left + PANEL_W - font.width(lockStr) - 10, top + 6, 0xFF5EE8B0, false);

        // 历史核磁谱图状态条（工具栏下方独立一行，不与谱图或坐标重叠）
        int recY = top + 43;
        g.fill(left + 50, recY, left + PANEL_W - 12, recY + 14, 0xFF0E1B2A);
        if (records.isEmpty()) {
            g.drawString(font, "已存谱图: 0 条（手持试剂瓶/试管/气体钢瓶右键核磁共振仪即可进样采谱）", left + 56, recY + 3, 0xFF7D97B0, false);
        } else {
            NmrScanRecord curRec = records.get(recordIndex);
            String shownLabel = maskRecordLabel(curRec);
            String rsNote = RealisticSynthesisManager.buildSpectraStatusLine(null, curRec.mixture());
            if (!rsNote.isEmpty()) {
                String compactNote = rsNote.replace("真实合成: ", "");
                int noteW = font.width(compactNote);
                String recPrefix = String.format("记录 %d/%d · %s", recordIndex + 1, records.size(), shorten(shownLabel, 14));
                g.drawString(font, recPrefix, left + 56, recY + 3, 0xFFBCE6FF, false);
                int noteCol = compactNote.contains("无法解锁") ? 0xFFFFB74D : (compactNote.contains("已识别") ? 0xFF7CFF8B : 0xFF5CE1E6);
                g.drawString(font, compactNote, left + PANEL_W - 16 - noteW, recY + 3, noteCol, false);
            } else {
                String recInfo = String.format("谱图记录 %d/%d · %s",
                        recordIndex + 1, records.size(), shorten(shownLabel, 28));
                g.drawString(font, recInfo, left + 56, recY + 3, 0xFFBCE6FF, false);
            }
        }

        if (sample.isEmpty() || result.totalOrganicMoles() <= 1e-6) {
            renderStandbyConsole(g, left, top);
        } else {
            renderSpectrumPlot(g, left, top, mouseX, mouseY);
            renderPeakTable(g, left, top);
        }

        if (prevPageBtn != null) prevPageBtn.active = tablePage > 0 && result.totalOrganicMoles() > 1e-6;
        if (nextPageBtn != null) nextPageBtn.active = tablePage < getMaxTablePage() && result.totalOrganicMoles() > 1e-6;

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderStandbyConsole(GuiGraphics g, int left, int top) {
        int bx = left + 16;
        int by = top + 62;
        int bw = PANEL_W - 32;
        int bh = 186;
        g.fill(bx, by, bx + bw, by + bh, 0xFF081018);
        g.fill(bx, by, bx + bw, by + 1, 0xFF28507A);

        g.drawString(font, "超导磁体遥测与低温监控台 (待机就绪)", bx + 12, by + 12, 0xFF7FD4FF, false);
        g.drawString(font, "主磁场强度 : 14.10 T  (¹H: 600.13 MHz | ¹³C: 150.90 MHz)", bx + 12, by + 34, 0xFFD9F2FF, false);
        g.drawString(font, "液氦储量   : 4.2 K  · 94.2%  (稳态超导，零失超风险)", bx + 12, by + 50, 0xFF5CE8A8, false);
        g.drawString(font, "液氮杜瓦   : 77.3 K · 88.6%  (编织传输软管已连接)", bx + 12, by + 66, 0xFF76C9FF, false);
        g.drawString(font, "低温探头   : TCI 5mm CryoProbe · 恒温 298.0 K", bx + 12, by + 82, 0xFFD9F2FF, false);
        g.drawString(font, "自动进样器 : SampleCase 24 位转盘就绪 · 锁场状态: 待进样", bx + 12, by + 98, 0xFFFFD873, false);

        g.fill(bx + 12, by + 118, bx + bw - 12, by + 119, 0xFF1E364E);
        if (sample.isEmpty()) {
            g.drawString(font, "操作指引：手持装有有机物的「试剂瓶」「试管」或「气体钢瓶」右键本机即可进样测谱。", bx + 12, by + 130, 0xFFB8D4E8, false);
        } else {
            g.drawString(font, "当前样品不含可检测有机碳/质子信号（纯水或纯无机盐无法在 ¹H/¹³C NMR 中出峰）。", bx + 12, by + 130, 0xFFFFA880, false);
            if (RealisticSynthesisManager.isEnabled(null)) {
                String rsLine = RealisticSynthesisManager.buildSpectraStatusLine(null, sample);
                if (!rsLine.isEmpty()) {
                    g.drawString(font, "说明：若纯度达标，本次核磁采样仍已记入真实合成表征进度。 " + rsLine, bx + 12, by + 162, 0xFF5CE1E6, false);
                }
            }
        }
        g.drawString(font, "提示：潜行 + 空手右键可弹出磁体腔内上一支样品管。", bx + 12, by + 146, 0xFF8AA4B8, false);
    }

    private void renderSpectrumPlot(GuiGraphics g, int left, int top, int mouseX, int mouseY) {
        int gx = left + 14;
        int gy = top + 61;
        int gw = PANEL_W - 28;
        int gh = 102;

        g.fill(gx, gy, gx + gw, gy + gh, 0xFF070F17);
        g.fill(gx, gy, gx + gw, gy + 1, 0xFF1F3852);
        g.fill(gx, gy + gh - 1, gx + gw, gy + gh, 0xFF2B4D70);

        double[] range = getAxisRange();
        double maxPpm = range[0];
        double minPpm = range[1];
        double span = maxPpm - minPpm;

        // 垂直刻度线与 δ ppm 坐标（刻度数字与轴标题分行排布，彻底杜绝文字重叠）
        int tickCount = isCarbonMode ? 8 : 10;
        for (int i = 0; i <= tickCount; i++) {
            double ppm = maxPpm - (i / (double) tickCount) * span;
            int tx = gx + (int) ((i / (double) tickCount) * gw);
            g.fill(tx, gy, tx + 1, gy + gh, 0xFF132434);
            String label = isCarbonMode ? String.format("%.0f", ppm) : String.format("%.1f", ppm);
            int lw = font.width(label);
            int lx = Math.min(gx + gw - lw, Math.max(gx, tx - lw / 2));
            g.drawString(font, label, lx, gy + gh + 2, 0xFF88A6BF, false);
        }
        String axisTitle = isCarbonMode ? "¹³C δ (ppm) · 150.9 MHz" : "¹H δ (ppm) · 600.1 MHz";
        g.drawString(font, axisTitle,
                gx + (gw - font.width(axisTitle)) / 2, gy + gh + 12, 0xFF9AC8E8, false);

        // 采样高分辨波形
        int samples = gw;
        double[] values = new double[samples];
        double maxVal = 0.25;
        for (int px = 0; px < samples; px++) {
            double ppm = maxPpm - (px / (double) samples) * span;
            double v = isCarbonMode
                    ? NmrSpectrumCalculator.sampleCarbonIntensity(result.cPeaks(), ppm)
                    : NmrSpectrumCalculator.sampleProtonIntensity(result.hPeaks(), ppm, NmrSpectrumCalculator.DEFAULT_FIELD_MHZ);
            values[px] = v;
            if (v > maxVal) maxVal = v;
        }

        int baseLineY = gy + gh - 12;
        int plotH = gh - 26;

        // 可选积分阶梯曲线（仅 ¹H 模式）
        if (!isCarbonMode && showIntegral) {
            double[] integ = new double[samples];
            double acc = 0.0;
            for (int px = 0; px < samples; px++) {
                // 从低场向高场积分
                acc += values[px];
                integ[px] = acc;
            }
            if (acc > 1e-6) {
                int prevIY = baseLineY - 2;
                for (int px = 0; px < samples; px++) {
                    int iy = baseLineY - 2 - (int) ((integ[px] / acc) * (plotH * 0.72));
                    int y0 = Math.min(prevIY, iy);
                    int y1 = Math.max(prevIY, iy);
                    g.fill(gx + px, y0, gx + px + 1, y1 + 1, 0x8838B6FF);
                    prevIY = iy;
                }
            }
        }

        // 主谱线（¹H 亮翠绿，¹³C 琥珀金）
        int lineCol = isCarbonMode ? 0xFFFFC857 : 0xFF39E8A4;
        int prevY = baseLineY;
        for (int px = 0; px < samples; px++) {
            int py = baseLineY - (int) (Math.min(1.0, values[px] / maxVal) * plotH);
            int y0 = Math.min(prevY, py);
            int y1 = Math.max(prevY, py);
            g.fill(gx + px, y0, gx + px + 1, y1 + 1, lineCol);
            prevY = py;
        }

        // 标注溶剂峰与前 8 个主要信号峰顶部位置
        if (!isCarbonMode) {
            for (ProtonPeak p : result.hPeaks()) {
                if (p.ppm() < minPpm || p.ppm() > maxPpm) continue;
                int px = gx + (int) (((maxPpm - p.ppm()) / span) * gw);
                int col = p.isSolvent() ? 0xFF6B859E : 0xFFFFE07A;
                g.fill(px, gy + 4, px + 1, gy + 9, col);
                if (p.isSolvent()) {
                    g.drawString(font, solvent.label(), Math.min(gx + gw - 34, Math.max(gx + 2, px - 12)), gy + 10, 0xFF7C9CB8, false);
                }
            }
        } else {
            for (CarbonPeak p : result.cPeaks()) {
                if (p.ppm() < minPpm || p.ppm() > maxPpm) continue;
                int px = gx + (int) (((maxPpm - p.ppm()) / span) * gw);
                int col = p.isSolvent() ? 0xFF6B859E : 0xFFFFB266;
                g.fill(px, gy + 4, px + 1, gy + 9, col);
            }
        }

        // 鼠标悬停十字准星与实时化学位移读数
        if (mouseX >= gx && mouseX <= gx + gw && mouseY >= gy && mouseY <= gy + gh) {
            double hoverPpm = maxPpm - ((mouseX - gx) / (double) gw) * span;
            g.fill(mouseX, gy, mouseX + 1, gy + gh, 0x88FFFFFF);
            String tip = String.format("δ = %.2f ppm", hoverPpm);
            String peakInfo = findNearestPeakText(hoverPpm);
            if (!peakInfo.isEmpty()) tip += "  |  " + peakInfo;
            int tw = font.width(tip) + 8;
            int tx = Math.min(gx + gw - tw, Math.max(gx + 2, mouseX + 6));
            int ty = gy + 4;
            g.fill(tx, ty, tx + tw, ty + 12, 0xCC0A1520);
            g.drawString(font, tip, tx + 4, ty + 2, 0xFFEAF6FF, false);
        }
    }

    private String findNearestPeakText(double ppm) {
        double tol = isCarbonMode ? 4.5 : 0.35;
        if (!isCarbonMode) {
            ProtonPeak best = null;
            double bestD = tol;
            for (ProtonPeak p : result.hPeaks()) {
                double d = Math.abs(p.ppm() - ppm);
                if (d < bestD) { bestD = d; best = p; }
            }
            if (best == null) return "";
            if (best.isSolvent()) return best.groupLabel();
            String dispName = RealisticSynthesisManager.displayName(null, best.smiles(), best.compoundName());
            return String.format("%s (%.1fH) %s · %s", best.multiplicity(), best.integration(), best.groupLabel(), dispName);
        } else {
            CarbonPeak best = null;
            double bestD = tol;
            for (CarbonPeak p : result.cPeaks()) {
                double d = Math.abs(p.ppm() - ppm);
                if (d < bestD) { bestD = d; best = p; }
            }
            if (best == null) return "";
            String dispName = best.isSolvent() ? best.compoundName()
                    : RealisticSynthesisManager.displayName(null, best.smiles(), best.compoundName());
            return String.format("%s ×%d · %s", best.groupLabel(), best.carbonCount(), dispName);
        }
    }

    private void renderPeakTable(GuiGraphics g, int left, int top) {
        int tx = left + 12;
        int ty = top + 186;
        int tw = PANEL_W - 24;
        g.fill(tx, ty, tx + tw, top + PANEL_H - 6, 0xFF0A131C);
        g.fill(tx, ty, tx + tw, ty + 12, 0xFF15293D);

        if (!isCarbonMode) {
            g.drawString(font, "δ (ppm)   裂分 / J        积分      归属基团 · 组分", tx + 6, ty + 2, 0xFF9AC8E8, false);
            List<ProtonPeak> list = result.hPeaks();
            int start = tablePage * 5;
            for (int i = 0; i < 5 && start + i < list.size(); i++) {
                ProtonPeak p = list.get(start + i);
                int ry = ty + 15 + i * 10;
                String jStr = p.jHz() > 0.0 ? String.format("%.1fHz", p.jHz()) : "-";
                String intStr = p.isSolvent() ? "溶剂" : String.format("%.2fH", p.integration());
                String dispName = p.isSolvent() ? p.compoundName()
                        : RealisticSynthesisManager.displayName(null, p.smiles(), p.compoundName());
                String row = String.format("%6.2f    %-6s %-6s   %-6s    %s (%s)",
                        p.ppm(), p.multiplicity(), jStr, intStr, p.groupLabel(), shorten(dispName, 16));
                int col = p.isSolvent() ? 0xFF7D97B0 : (p.exchangeable() ? 0xFFFFD873 : 0xFFE6F4FF);
                g.drawString(font, row, tx + 6, ry, col, false);
            }
        } else {
            g.drawString(font, "δ (ppm)   碳数    信号类型              组分名称", tx + 6, ty + 2, 0xFFFFD873, false);
            List<CarbonPeak> list = result.cPeaks();
            int start = tablePage * 5;
            for (int i = 0; i < 5 && start + i < list.size(); i++) {
                CarbonPeak p = list.get(start + i);
                int ry = ty + 15 + i * 10;
                String cntStr = p.isSolvent() ? (p.carbonCount() + "重") : (p.carbonCount() + "C");
                String dispName = p.isSolvent() ? p.compoundName()
                        : RealisticSynthesisManager.displayName(null, p.smiles(), p.compoundName());
                String row = String.format("%6.1f    %-4s    %-16s      %s",
                        p.ppm(), cntStr, p.groupLabel(), shorten(dispName, 22));
                g.drawString(font, row, tx + 6, ry, p.isSolvent() ? 0xFF7D97B0 : 0xFFFFEAC0, false);
            }
        }

        int maxPage = getMaxTablePage() + 1;
        g.drawString(font, (tablePage + 1) + "/" + maxPage, left + PANEL_W - 72, top + PANEL_H - 18, 0xFF8AA4B8, false);
    }

    private static String maskRecordLabel(NmrScanRecord rec) {
        if (rec == null || rec.mixture() == null) return "";
        if (!RealisticSynthesisManager.hasHiddenSpecies(null, rec.mixture())) {
            return rec.label();
        }
        if (rec.mixture().getPresentSpecies().size() == 1) {
            String only = rec.mixture().getPresentSpecies().iterator().next();
            return RealisticSynthesisManager.unknownLabel(only);
        }
        return "待表征混合物";
    }

    private static String shorten(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen - 1) + "…";
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
