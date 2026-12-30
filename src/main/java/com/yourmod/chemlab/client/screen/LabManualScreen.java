package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.core.manual.LabManualContent;
import com.yourmod.chemlab.core.manual.LabManualContent.Category;
import com.yourmod.chemlab.core.manual.LabManualContent.ManualEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * ChemLab 有机化学实验室交互式操作手册界面（纯客户端高清绘制）：
 * - 顶部：标题 + 实时关键词搜索框 + 清空按钮 + 关闭按钮
 * - 左侧：8 大分类快捷标签 + 带真实物品图标的可滚动条目列表
 * - 右侧：条目卡片 + Scissor 裁剪平滑滚动正文（功能定位 / 核心参数 / 操作步骤 / 安全提示）
 * - 自动记忆上次浏览的分类与条目，下次右键无缝续读
 */
@OnlyIn(Dist.CLIENT)
public class LabManualScreen extends Screen {
    private static Category lastCategory = Category.GUIDE;
    private static String lastEntryId = "guide_basics";

    private int panelW;
    private int panelH;
    private int left;
    private int top;

    private final int navW = 148;
    private int listX, listY, listW, listH;
    private int bodyX, bodyY, bodyW, bodyH;

    private Category activeCategory = lastCategory;
    private String searchQuery = "";
    private List<ManualEntry> visibleEntries = new ArrayList<>();
    private ManualEntry selectedEntry = null;

    private int listScrollPx = 0;
    private int listContentH = 0;
    private int bodyScrollPx = 0;
    private int bodyContentH = 0;

    private EditBox searchBox;
    private final List<Button> categoryButtons = new ArrayList<>();
    private final int rowH = 22;

    public static void open() {
        Minecraft.getInstance().setScreen(new LabManualScreen());
    }

    private LabManualScreen() {
        super(Component.literal("ChemLab · 实验室仪器操作手册"));
    }

    @Override
    protected void init() {
        this.panelW = Math.min(416, this.width - 16);
        this.panelH = Math.min(256, this.height - 16);
        this.left = (this.width - this.panelW) / 2;
        this.top = (this.height - this.panelH) / 2;

        // 顶部搜索栏与控制按钮
        int searchW = Math.max(96, this.panelW - 246);
        int searchX = this.left + this.panelW - searchW - 62;
        int topBarY = this.top + 5;

        this.searchBox = new EditBox(this.font, searchX, topBarY, searchW, 14, Component.literal("搜索仪器或操作"));
        this.searchBox.setHint(Component.literal("搜索仪器/关键字..."));
        this.searchBox.setMaxLength(40);
        this.searchBox.setValue(this.searchQuery);
        this.searchBox.setResponder(text -> {
            this.searchQuery = text == null ? "" : text;
            this.listScrollPx = 0;
            refreshEntries(false);
        });
        addRenderableWidget(this.searchBox);

        addRenderableWidget(Button.builder(Component.literal("清"), b -> {
            this.searchBox.setValue("");
            this.searchQuery = "";
            this.listScrollPx = 0;
            refreshEntries(false);
        }).bounds(this.left + this.panelW - 58, topBarY - 1, 18, 16).build());

        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(this.left + this.panelW - 38, topBarY - 1, 32, 16).build());

        // 左侧 2 行 × 4 列分类标签按钮
        this.categoryButtons.clear();
        Category[] cats = Category.values();
        int btnGap = 2;
        int btnW = (this.navW - 8 - btnGap * 3) / 4;
        int catStartX = this.left + 6;
        int catStartY = this.top + 26;
        for (int i = 0; i < cats.length; i++) {
            Category c = cats[i];
            int col = i % 4;
            int row = i / 4;
            int bx = catStartX + col * (btnW + btnGap);
            int by = catStartY + row * 18;
            Button btn = Button.builder(Component.literal(c.shortLabel()), b -> {
                this.activeCategory = c;
                lastCategory = c;
                if (!this.searchQuery.isEmpty()) {
                    this.searchQuery = "";
                    this.searchBox.setValue("");
                }
                this.listScrollPx = 0;
                refreshEntries(false);
                updateCategoryButtons();
            }).bounds(bx, by, btnW, 16).build();
            this.categoryButtons.add(btn);
            addRenderableWidget(btn);
        }

        // 列表与正文区域坐标
        this.listX = this.left + 6;
        this.listY = catStartY + 40;
        this.listW = this.navW - 8;
        this.listH = this.top + this.panelH - 8 - this.listY;

        this.bodyX = this.left + this.navW + 6;
        this.bodyY = this.top + 26;
        this.bodyW = this.left + this.panelW - 8 - this.bodyX;
        this.bodyH = this.top + this.panelH - 8 - this.bodyY;

        refreshEntries(true);
        updateCategoryButtons();
    }

    private void updateCategoryButtons() {
        boolean searching = !this.searchQuery.trim().isEmpty();
        Category[] cats = Category.values();
        for (int i = 0; i < this.categoryButtons.size(); i++) {
            this.categoryButtons.get(i).active = searching || (cats[i] != this.activeCategory);
        }
    }

    private void refreshEntries(boolean restoreLast) {
        if (!this.searchQuery.trim().isEmpty()) {
            this.visibleEntries = new ArrayList<>(LabManualContent.search(this.searchQuery));
        } else {
            this.visibleEntries = new ArrayList<>(LabManualContent.getByCategory(this.activeCategory));
        }
        this.listContentH = this.visibleEntries.size() * this.rowH;
        clampListScroll();

        ManualEntry nextSelected = null;
        String targetId = restoreLast ? lastEntryId : (this.selectedEntry != null ? this.selectedEntry.id() : lastEntryId);
        for (ManualEntry e : this.visibleEntries) {
            if (e.id().equals(targetId)) {
                nextSelected = e;
                break;
            }
        }
        if (nextSelected == null && !this.visibleEntries.isEmpty()) {
            nextSelected = this.visibleEntries.get(0);
        }
        if (nextSelected != this.selectedEntry) {
            this.selectedEntry = nextSelected;
            this.bodyScrollPx = 0;
            if (nextSelected != null) {
                lastEntryId = nextSelected.id();
                if (this.searchQuery.trim().isEmpty()) {
                    lastCategory = nextSelected.category();
                }
            }
        }
        updateCategoryButtons();
    }

    private void clampListScroll() {
        int max = Math.max(0, this.listContentH - this.listH);
        this.listScrollPx = Math.max(0, Math.min(max, this.listScrollPx));
    }

    private void clampBodyScroll() {
        int viewH = this.bodyH - 40;
        int max = Math.max(0, this.bodyContentH - viewH);
        this.bodyScrollPx = Math.max(0, Math.min(max, this.bodyScrollPx));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        // 主外壳与深蓝科研书本底色
        g.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF28425E);
        g.fill(left, top, left + panelW, top + panelH, 0xFF0D1622);
        g.fill(left, top, left + panelW, top + 22, 0xFF162C46);
        g.fill(left, top + 22, left + panelW, top + 23, 0xFF2E4D6E);
        g.drawString(this.font, this.title, left + 8, top + 7, 0xFFEAF6FF, false);

        // 左侧导航与右侧阅读分隔线
        g.fill(left + navW, top + 23, left + navW + 1, top + panelH - 4, 0xFF243B54);

        renderEntryList(g, mouseX, mouseY);
        renderEntryBody(g);

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderEntryList(GuiGraphics g, int mouseX, int mouseY) {
        g.fill(listX, listY, listX + listW, listY + listH, 0xFF08101A);
        g.renderOutline(listX, listY, listW, listH, 0xFF22374E);

        if (visibleEntries.isEmpty()) {
            g.drawString(this.font, "未找到匹配条目", listX + 12, listY + 14, 0xFF8AA4B8, false);
            return;
        }

        g.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
        for (int i = 0; i < visibleEntries.size(); i++) {
            ManualEntry e = visibleEntries.get(i);
            int ry = listY + 2 + i * rowH - listScrollPx;
            if (ry + rowH < listY || ry > listY + listH) continue;

            boolean selected = (e == selectedEntry);
            boolean hovered = mouseX >= listX + 1 && mouseX <= listX + listW - 4
                    && mouseY >= Math.max(listY + 1, ry) && mouseY <= Math.min(listY + listH - 1, ry + rowH - 1);
            if (selected) {
                g.fill(listX + 2, ry, listX + listW - 5, ry + rowH - 2, 0xFF1E4066);
                g.fill(listX + 2, ry, listX + 4, ry + rowH - 2, 0xFF42E0A8);
            } else if (hovered) {
                g.fill(listX + 2, ry, listX + listW - 5, ry + rowH - 2, 0xFF142436);
            }

            // 真实物品图标
            g.renderItem(e.iconSupplier().get(), listX + 6, ry + 2);
            String label = shorten(e.title(), 13);
            g.drawString(this.font, label, listX + 26, ry + 6, selected ? 0xFFFFFFFF : 0xFFCDE2F5, false);
        }
        g.disableScissor();

        // 列表滚动条
        if (listContentH > listH) {
            int trackH = listH - 4;
            int thumbH = Math.max(14, (int) (trackH * (listH / (float) listContentH)));
            int maxScroll = listContentH - listH;
            int thumbY = listY + 2 + (int) ((trackH - thumbH) * (listScrollPx / (float) Math.max(1, maxScroll)));
            g.fill(listX + listW - 3, listY + 2, listX + listW - 1, listY + listH - 2, 0xFF162638);
            g.fill(listX + listW - 3, thumbY, listX + listW - 1, thumbY + thumbH, 0xFF4C80B0);
        }
    }

    private void renderEntryBody(GuiGraphics g) {
        g.fill(bodyX, bodyY, bodyX + bodyW, bodyY + bodyH, 0xFF09121C);
        g.renderOutline(bodyX, bodyY, bodyW, bodyH, 0xFF243D57);

        if (selectedEntry == null) {
            g.drawString(this.font, "请在左侧选择仪器或尝试更换搜索关键词", bodyX + 16, bodyY + 24, 0xFF8AA4B8, false);
            return;
        }

        // 顶部标题卡片
        g.fill(bodyX + 1, bodyY + 1, bodyX + bodyW - 1, bodyY + 36, 0xFF112236);
        g.fill(bodyX + 1, bodyY + 36, bodyX + bodyW - 1, bodyY + 37, 0xFF294869);
        g.renderItem(selectedEntry.iconSupplier().get(), bodyX + 8, bodyY + 10);
        g.drawString(this.font, selectedEntry.title(), bodyX + 30, bodyY + 7, 0xFFFFFFFF, false);
        g.drawString(this.font, selectedEntry.subtitle(), bodyX + 30, bodyY + 20, 0xFF7AD4FF, false);

        // 分类小徽章
        String badge = selectedEntry.category().shortLabel();
        int bw = this.font.width(badge) + 8;
        int bx = bodyX + bodyW - bw - 8;
        g.fill(bx, bodyY + 7, bx + bw, bodyY + 19, 0xFF1D4D42);
        g.drawString(this.font, badge, bx + 4, bodyY + 9, 0xFF66F2BA, false);

        // 可滚动正文区
        int contentX = bodyX + 8;
        int contentY = bodyY + 40;
        int contentW = bodyW - 20;
        int viewH = bodyH - 42;

        List<StyledLine> lines = layoutBodyLines(selectedEntry, contentW);
        int lineH = 11;
        this.bodyContentH = lines.size() * lineH + 10;
        clampBodyScroll();

        g.enableScissor(bodyX + 1, bodyY + 37, bodyX + bodyW - 1, bodyY + bodyH - 1);
        int curY = contentY + 4 - this.bodyScrollPx;
        for (StyledLine sl : lines) {
            if (curY + lineH >= bodyY + 36 && curY <= bodyY + bodyH) {
                g.drawString(this.font, sl.text, contentX + sl.indent, curY, sl.color, false);
            }
            curY += sl.height;
        }
        g.disableScissor();

        // 正文滚动条
        if (bodyContentH > viewH) {
            int trackH = viewH - 4;
            int thumbH = Math.max(16, (int) (trackH * (viewH / (float) bodyContentH)));
            int maxScroll = bodyContentH - viewH;
            int thumbY = contentY + 2 + (int) ((trackH - thumbH) * (bodyScrollPx / (float) Math.max(1, maxScroll)));
            g.fill(bodyX + bodyW - 5, contentY + 2, bodyX + bodyW - 2, bodyY + bodyH - 3, 0xFF132232);
            g.fill(bodyX + bodyW - 5, thumbY, bodyX + bodyW - 2, thumbY + thumbH, 0xFF43B596);
        }
    }

    private record StyledLine(FormattedCharSequence text, int color, int indent, int height) {}

    private List<StyledLine> layoutBodyLines(ManualEntry e, int wrapW) {
        List<StyledLine> out = new ArrayList<>();

        addSectionHeader(out, "【核心参数与规格】", 0xFFFFD873);
        addWrapped(out, e.specs(), wrapW - 4, 0xFFFFECB3, 4);
        addSpacer(out, 4);

        addSectionHeader(out, "【功能定位】", 0xFF7AD4FF);
        addWrapped(out, e.summary(), wrapW - 4, 0xFFD9ECFF, 4);
        addSpacer(out, 4);

        addSectionHeader(out, "【标准操作与连接步骤】", 0xFF5CE8A8);
        for (int i = 0; i < e.steps().size(); i++) {
            addWrapped(out, (i + 1) + ". " + e.steps().get(i), wrapW - 4, 0xFFEAF6FF, 4);
        }
        addSpacer(out, 4);

        if (!e.tips().isEmpty()) {
            addSectionHeader(out, "【实验技巧与安全提示】", 0xFFFFA573);
            for (String tip : e.tips()) {
                addWrapped(out, "• " + tip, wrapW - 4, 0xFFFFDEC8, 4);
            }
        }
        return out;
    }

    private void addSectionHeader(List<StyledLine> out, String title, int color) {
        out.add(new StyledLine(Component.literal(title).getVisualOrderText(), color, 0, 12));
    }

    private void addSpacer(List<StyledLine> out, int px) {
        out.add(new StyledLine(FormattedCharSequence.EMPTY, 0, 0, px));
    }

    private void addWrapped(List<StyledLine> out, String text, int width, int color, int indent) {
        for (FormattedCharSequence line : this.font.split(Component.literal(text), Math.max(40, width))) {
            out.add(new StyledLine(line, color, indent, 11));
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= listX + 1 && mouseX <= listX + listW - 4
                && mouseY >= listY + 1 && mouseY <= listY + listH - 1) {
            int idx = (int) ((mouseY - listY - 2 + listScrollPx) / rowH);
            if (idx >= 0 && idx < visibleEntries.size()) {
                ManualEntry picked = visibleEntries.get(idx);
                if (picked != selectedEntry) {
                    selectedEntry = picked;
                    lastEntryId = picked.id();
                    if (searchQuery.trim().isEmpty()) {
                        lastCategory = picked.category();
                    }
                    bodyScrollPx = 0;
                    if (this.minecraft != null && this.minecraft.player != null) {
                        this.minecraft.player.playSound(SoundEvents.BOOK_PAGE_TURN, 0.45f, 1.15f);
                    }
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int step = (int) (-delta * 20);
        if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listY && mouseY <= listY + listH) {
            listScrollPx += step;
            clampListScroll();
            return true;
        }
        if (mouseX >= bodyX && mouseX <= bodyX + bodyW && mouseY >= bodyY && mouseY <= bodyY + bodyH) {
            bodyScrollPx += step;
            clampBodyScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // 搜索框聚焦时优先交由输入框处理字符/退格键，避免按 E 误关手册
        if (this.searchBox != null && this.searchBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                this.searchBox.setFocused(false);
                return true;
            }
            if (this.searchBox.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        if (keyCode == GLFW.GLFW_KEY_DOWN) {
            bodyScrollPx += 18;
            clampBodyScroll();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP) {
            bodyScrollPx -= 18;
            clampBodyScroll();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
