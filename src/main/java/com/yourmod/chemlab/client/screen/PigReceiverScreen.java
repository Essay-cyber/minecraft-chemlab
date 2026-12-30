package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.menu.PigReceiverMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.PigReceiverControlPacket;
import com.yourmod.chemlab.network.PigReceiverControlPacket.Action;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 三口猪头真空分馏接收器控制台 UI：
 * - 实时监测当前系统真空度（kPa）与上游蒸馏烧瓶温度
 * - 并排呈现 3 个分馏接收瓶（#1 前馏分 / #2 主馏分 / #3 尾馏分）液位、颜色与组分
 * - 一键不断真空切换接收瓶、单独装瓶收取或清空
 */
public class PigReceiverScreen extends AbstractContainerScreen<PigReceiverMenu> {
    private final Button[] selectBtns = new Button[3];
    private final Button[] bottleBtns = new Button[3];

    public PigReceiverScreen(PigReceiverMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 286;
        this.imageHeight = 204;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;
        for (int i = 0; i < 3; i++) {
            int slot = i;
            int cx = x + 10 + i * 90;
            selectBtns[i] = addRenderableWidget(Button.builder(Component.literal("切到此瓶"), btn ->
                    ModNetwork.sendToServer(new PigReceiverControlPacket(menu.getBlockPos(), Action.SELECT_SLOT, slot))
            ).bounds(cx, y + 148, 84, 18).build());

            bottleBtns[i] = addRenderableWidget(Button.builder(Component.literal("装瓶收取"), btn ->
                    ModNetwork.sendToServer(new PigReceiverControlPacket(menu.getBlockPos(), Action.BOTTLE_SLOT, slot))
            ).bounds(cx, y + 170, 56, 18).build());

            addRenderableWidget(Button.builder(Component.literal("清"), btn ->
                    ModNetwork.sendToServer(new PigReceiverControlPacket(menu.getBlockPos(), Action.CLEAR_SLOT, slot))
            ).bounds(cx + 59, y + 170, 25, 18).build());
        }
        refreshButtons();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtons();
    }

    private void refreshButtons() {
        PigReceiverBlockEntity be = menu.getBlockEntity();
        if (be == null) return;
        int active = be.getActiveSlot();
        for (int i = 0; i < 3; i++) {
            selectBtns[i].setMessage(Component.literal(i == active ? "● 正在接液" : "旋转切到此瓶"));
            selectBtns[i].active = (i != active);
            bottleBtns[i].active = !be.getSlotMixture(i).isEmpty();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos, y = this.topPos, w = this.imageWidth, h = this.imageHeight;
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E526A);
        g.fill(x, y, x + w, y + h, 0xFF141C25);
        g.fill(x, y, x + w, y + 22, 0xFF1F2B3A);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4E66);

        // 顶部遥测状态条
        g.fill(x + 10, y + 27, x + w - 10, y + 45, 0xFF0D141C);
        g.renderOutline(x + 10, y + 27, w - 20, 18, 0xFF2F445C);

        PigReceiverBlockEntity be = menu.getBlockEntity();
        int active = be != null ? be.getActiveSlot() : 0;

        for (int i = 0; i < 3; i++) {
            int cx = x + 10 + i * 90;
            int cy = y + 50;
            int cw = 84;
            int ch = 94;
            g.fill(cx, cy, cx + cw, cy + ch, i == active ? 0xFF132232 : 0xFF0D141D);
            g.renderOutline(cx, cy, cw, ch, i == active ? 0xFF4BE0F5 : 0xFF2D3F54);

            // 迷你瓶液位可视化柱
            int bx = cx + 8, by = cy + 20, bw = 18, bh = 54;
            g.fill(bx, by, bx + bw, by + bh, 0xFF0A1017);
            g.renderOutline(bx, by, bw, bh, 0xFF47607A);
            if (be != null) {
                double moles = be.getSlotMixture(i).getTotalMoles();
                if (moles > Mixture.EPSILON_MOLES) {
                    int fillH = Math.max(4, Math.min(bh - 2, (int) Math.round((bh - 2) * Math.min(1.0, moles / 3.0))));
                    int rgb = be.getSlotColor(i) & 0xFFFFFF;
                    g.fill(bx + 1, by + bh - 1 - fillH, bx + bw - 1, by + bh - 1, 0xCC000000 | rgb);
                }
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        PigReceiverBlockEntity be = menu.getBlockEntity();
        g.drawString(font, "三口猪头真空分馏接收器（不断真空切瓶）", 10, 7, 0xFFE6F0FA, false);
        if (be == null) return;

        String vacBadge = be.isUnderVacuum()
                ? String.format("● 减压 %.1fkPa", be.getVacuumPressurePa() / 1000.0)
                : "○ 常压";
        g.drawString(font, vacBadge, imageWidth - font.width(vacBadge) - 10, 7,
                be.isUnderVacuum() ? 0xFF5CE1E6 : 0xFF8C9BB0, false);

        // 上游蒸馏源信息
        String srcInfo = "上游蒸馏瓶: 未检测到相邻蒸馏头";
        int srcCol = 0xFFFFC15E;
        Level level = Minecraft.getInstance().level;
        BlockPos srcPos = be.getLinkedSourcePos();
        if (level != null && srcPos != null && level.getBlockEntity(srcPos) instanceof ReactionFlaskBlockEntity flask) {
            double tempC = flask.getMixture().getTemperatureK() - 273.15;
            double bpC = flask.getMixture().isEmpty() ? 0.0 : (flask.computeLowestBoilingPointK() - 273.15);
            String bpStr = RealisticSynthesisManager.hasHiddenSpecies(null, flask.getMixture())
                    ? "未知" : String.format("%.0f°C", bpC);
            srcInfo = String.format("已对接 %s | 瓶温 %.1f°C | 当前沸点 %s",
                    flask.getCondenserType().getNameZh(), tempC, bpStr);
            srcCol = 0xFF7CFF8B;
        }
        g.drawString(font, trim(srcInfo, 260), 16, 32, srcCol, false);

        // 3 个分馏瓶文字信息
        for (int i = 0; i < 3; i++) {
            int cx = 10 + i * 90;
            boolean isAct = (i == be.getActiveSlot());
            g.drawString(font, PigReceiverBlockEntity.SLOT_NAMES[i], cx + 5, 55,
                    isAct ? 0xFF5CE1E6 : 0xFFC5D2E0, false);

            Mixture mix = be.getSlotMixture(i);
            if (mix.isEmpty()) {
                g.drawString(font, "空瓶", cx + 32, 82, 0xFF607286, false);
                g.drawString(font, "0.00mol", cx + 32, 95, 0xFF4F6072, false);
            } else {
                List<Map.Entry<String, Double>> top = mix.getMolesView().entrySet().stream()
                        .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                        .limit(2)
                        .toList();
                int ty = 72;
                for (var e : top) {
                    String rawName = ChemDatabase.getInstance().getCompound(e.getKey())
                            .map(CompoundInfo::nameZh).orElse(e.getKey());
                    String name = RealisticSynthesisManager.displayShortName(null, e.getKey(), rawName);
                    int nameCol = RealisticSynthesisManager.isHidden(null, e.getKey()) ? 0xFFFFD166 : 0xFFE6F0FA;
                    g.drawString(font, trim(name, 50), cx + 30, ty, nameCol, false);
                    g.drawString(font, String.format("%.2fm", e.getValue()), cx + 30, ty + 10, 0xFF8BE89C, false);
                    ty += 22;
                }
                g.drawString(font, String.format("共%.2fmol", mix.getTotalMoles()), cx + 8, 129, 0xFFAAD2F0, false);
            }
        }
    }

    private String trim(String s, int maxW) {
        if (font.width(s) <= maxW) return s;
        int end = s.length();
        while (end > 1 && font.width(s.substring(0, end) + "…") > maxW) end--;
        return s.substring(0, end) + "…";
    }
}
