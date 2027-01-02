package com.yourmod.chemlab.client.screen;

import com.google.gson.reflect.TypeToken;
import com.mojang.blaze3d.vertex.PoseStack;
import com.yourmod.chemlab.client.screen.MoleculeDrawCanvas.Tool;
import com.yourmod.chemlab.client.tooltip.Molecule2DRenderer;
import com.yourmod.chemlab.client.tooltip.MoleculeGraph2D;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.CanvasMoleculeData;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroCompound;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroResult;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroRoute;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.RetroStep;
import com.yourmod.chemlab.core.retro.RetrosynthesisModels.SearchSuggestion;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.RetrosynthesisRequestPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.lang.reflect.Type;
import java.util.*;

/**
 * 计算机辅助逆合成分析工作站 (CASP) 主界面：
 * - 左侧：2D 分子绘图板（元素画笔、键阶、环模板/并环、撤销、整理、清空、实时价态校验）
 * - 右侧：L1 精确库 + L2 RDKit 正向验证多步逆合成路线展示、多方案切换、商业原料汇总、悬停 2D 结构预览
 * - 科研模式：允许对未合成/未解锁分子规划路线，但不解锁图鉴
 */
@OnlyIn(Dist.CLIENT)
public class RetrosynthesisScreen extends Screen {
    private static final String[] ELEMENTS = {"C", "N", "O", "S", "Cl", "Br", "F", "P", "I", "B", "Si"};
    private static final Type SUGGESTION_LIST_TYPE = new TypeToken<List<SearchSuggestion>>() {}.getType();

    // 会话级记忆：关闭重开保留上次绘图与分析结果
    private static final MoleculeDrawCanvas SHARED_CANVAS = new MoleculeDrawCanvas();
    private static String lastQueryText = "";
    private static int lastMaxDepth = 10;
    private static boolean lastAllowUnlocked = true;
    @Nullable
    private static RetroResult lastResult = null;
    private static int lastTabIndex = 0; // 0..routes-1 为方案，routes.size() 为原料清单
    private static int lastRouteIndex = 0; // 记住当前选中的方案索引（用于原料清单页签对应显示）

    private static int nextReqId = 1;
    private static int pendingAnalyzeReqId = -1;
    private static int pendingSuggestReqId = -1;
    private static int pendingLoadReqId = -1;

    private int panelW, panelH, left, top;
    private int leftPaneW, rightX, rightW;
    private int routeAreaX, routeAreaY, routeAreaW, routeAreaH;

    private EditBox searchBox;
    private Button depthBtn;
    private Button unlockedBtn;
    private Button analyzeBtn;
    private final List<Button> elemButtons = new ArrayList<>();
    private final List<Button> toolButtons = new ArrayList<>();

    private boolean analyzing = false;
    private String statusBanner = "可手绘结构或输入中文名/英文名/SMILES（科研模式：不解锁图鉴）";
    private List<SearchSuggestion> suggestions = List.of();
    private boolean showSuggestions = false;
    private long lastTypeTimeMs = 0L;
    private String lastSuggestedText = "";

    private int scrollPx = 0;
    private int contentTotalH = 0;
    @Nullable
    private final String initialPreloadSmiles;

    // 交互热区（用于点击芯片载入画板 & 悬停弹出 2D 结构预览）
    private record ChipHit(int x, int y, int w, int h, String smiles) {}
    private final List<ChipHit> chipHits = new ArrayList<>();
    private record TabHit(int x, int y, int w, int h, int tabIdx, String label) {}
    private final List<TabHit> tabHits = new ArrayList<>();
    @Nullable
    private String hoveredSmiles = null;

    public static void open(@Nullable String preloadSmiles) {
        Minecraft.getInstance().setScreen(new RetrosynthesisScreen(preloadSmiles));
    }

    public static void handleServerResponse(int requestId, int action, String jsonPayload) {
        Screen cur = Minecraft.getInstance().screen;
        if (!(cur instanceof RetrosynthesisScreen screen)) return;
        screen.onResponse(requestId, action, jsonPayload);
    }

    private RetrosynthesisScreen(@Nullable String preloadSmiles) {
        super(Component.literal("CASP · 逆合成分析工作站"));
        this.initialPreloadSmiles = preloadSmiles;
    }

    @Override
    protected void init() {
        this.panelW = Math.min(460, this.width - 12);
        this.panelH = Math.min(262, this.height - 12);
        this.left = (this.width - this.panelW) / 2;
        this.top = (this.height - this.panelH) / 2;

        this.leftPaneW = Math.max(182, (int) (this.panelW * 0.45));
        this.rightX = this.left + this.leftPaneW + 6;
        this.rightW = this.left + this.panelW - 6 - this.rightX;

        // 顶部栏
        int topY = this.top + 5;
        int rightCtrlX = this.left + this.panelW - 34;
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(rightCtrlX, topY, 28, 15).build());

        this.unlockedBtn = Button.builder(Component.literal(unlockedLabel()), b -> {
            lastAllowUnlocked = !lastAllowUnlocked;
            b.setMessage(Component.literal(unlockedLabel()));
        }).bounds(rightCtrlX - 56, topY, 54, 15).build();
        addRenderableWidget(this.unlockedBtn);

        this.depthBtn = Button.builder(Component.literal(depthLabel()), b -> {
            lastMaxDepth = switch (lastMaxDepth) {
                case 4 -> 6;
                case 6 -> 8;
                case 8 -> 10;
                case 10 -> 15;
                case 15 -> 20;
                default -> 4;
            };
            b.setMessage(Component.literal(depthLabel()));
        }).bounds(rightCtrlX - 94, topY, 36, 15).build();
        addRenderableWidget(this.depthBtn);

        addRenderableWidget(Button.builder(Component.literal("载入"), b -> triggerLoadToCanvas(searchBox.getValue()))
                .bounds(rightCtrlX - 124, topY, 28, 15).build());

        int searchX = this.left + 88;
        int searchW = Math.max(64, (rightCtrlX - 127) - searchX);
        this.searchBox = new EditBox(this.font, searchX, topY + 1, searchW, 13, Component.literal("搜索分子"));
        this.searchBox.setHint(Component.literal("中文名 / 英文名 / SMILES"));
        this.searchBox.setMaxLength(160);
        this.searchBox.setValue(lastQueryText);
        this.searchBox.setResponder(txt -> {
            lastQueryText = txt == null ? "" : txt;
            lastTypeTimeMs = System.currentTimeMillis();
            if (lastQueryText.trim().isEmpty()) {
                suggestions = List.of();
                showSuggestions = false;
            }
        });
        addRenderableWidget(this.searchBox);

        // 左侧第 1 行：元素画笔
        this.elemButtons.clear();
        int lx = this.left + 6;
        int elY = this.top + 24;
        int availL = this.leftPaneW - 6;
        int elBaseW = (availL - (ELEMENTS.length - 1)) / ELEMENTS.length;
        int elRem = (availL - (ELEMENTS.length - 1)) % ELEMENTS.length;
        int ex = lx;
        for (int i = 0; i < ELEMENTS.length; i++) {
            final String el = ELEMENTS[i];
            int btnW = elBaseW + (i < elRem ? 1 : 0);
            Button eb = Button.builder(Component.literal(el), b -> {
                SHARED_CANVAS.setActiveElement(el);
                Tool curTool = SHARED_CANVAS.getActiveTool();
                if (curTool == Tool.ERASE || MoleculeDrawCanvas.isChargeTool(curTool)) {
                    SHARED_CANVAS.setActiveTool(Tool.BOND_1);
                }
                refreshToolStates();
            }).bounds(ex, elY, btnW, 13).build();
            ex += btnW + 1;
            this.elemButtons.add(eb);
            addRenderableWidget(eb);
        }

        // 左侧第 2 行：键阶与环模板
        this.toolButtons.clear();
        int tlY1 = elY + 14;
        String[] drawToolLabels = {"—", "=", "≡", "苯", "六", "五", "三"};
        int dCount = drawToolLabels.length;
        int dBaseW = (availL - (dCount - 1)) / dCount;
        int dRem = (availL - (dCount - 1)) % dCount;
        int tx = lx;
        for (int i = 0; i < dCount; i++) {
            final int idx = i;
            int btnW = dBaseW + (i < dRem ? 1 : 0);
            Button tb = Button.builder(Component.literal(drawToolLabels[i]), b -> onToolButton(idx))
                    .bounds(tx, tlY1, btnW, 13).build();
            tx += btnW + 1;
            this.toolButtons.add(tb);
            addRenderableWidget(tb);
        }

        // 左侧第 3 行：形式电荷与编辑操作
        int tlY2 = tlY1 + 14;
        String[] editToolLabels = {"正+", "负-", "擦除", "撤销", "整理", "清空"};
        int eCount = editToolLabels.length;
        int eBaseW = (availL - (eCount - 1)) / eCount;
        int eRem = (availL - (eCount - 1)) % eCount;
        tx = lx;
        for (int i = 0; i < eCount; i++) {
            final int idx = dCount + i;
            int btnW = eBaseW + (i < eRem ? 1 : 0);
            Button tb = Button.builder(Component.literal(editToolLabels[i]), b -> onToolButton(idx))
                    .bounds(tx, tlY2, btnW, 13).build();
            tx += btnW + 1;
            this.toolButtons.add(tb);
            addRenderableWidget(tb);
        }

        // 画板区域
        int canvasY = tlY2 + 15;
        int canvasH = (this.top + this.panelH - 36) - canvasY;
        SHARED_CANVAS.setBounds(lx, canvasY, availL, Math.max(96, canvasH));

        // 左侧底部主按钮
        this.analyzeBtn = Button.builder(Component.literal("开始逆合成分析"), b -> triggerAnalyzeFromCanvasOrQuery())
                .bounds(lx, this.top + this.panelH - 21, availL, 16).build();
        addRenderableWidget(this.analyzeBtn);

        // 右侧路线显示区
        this.routeAreaX = this.rightX;
        this.routeAreaY = this.top + 66;
        this.routeAreaW = this.rightW;
        this.routeAreaH = (this.top + this.panelH - 8) - this.routeAreaY;

        refreshToolStates();

        // 若手持已解锁样品右键打开，自动载入画板并分析
        if (this.initialPreloadSmiles != null && !this.initialPreloadSmiles.isBlank()) {
            this.searchBox.setValue(this.initialPreloadSmiles);
            lastQueryText = this.initialPreloadSmiles;
            triggerLoadToCanvas(this.initialPreloadSmiles);
            triggerAnalyze(this.initialPreloadSmiles, true);
        }
    }

    private String unlockedLabel() {
        return lastAllowUnlocked ? "已解锁:开" : "已解锁:关";
    }

    private String depthLabel() {
        return "≤" + lastMaxDepth + "步";
    }

    private void onToolButton(int idx) {
        switch (idx) {
            case 0 -> SHARED_CANVAS.setActiveTool(Tool.BOND_1);
            case 1 -> SHARED_CANVAS.setActiveTool(Tool.BOND_2);
            case 2 -> SHARED_CANVAS.setActiveTool(Tool.BOND_3);
            case 3 -> SHARED_CANVAS.setActiveTool(Tool.RING_BENZENE);
            case 4 -> SHARED_CANVAS.setActiveTool(Tool.RING_6);
            case 5 -> SHARED_CANVAS.setActiveTool(Tool.RING_5);
            case 6 -> SHARED_CANVAS.setActiveTool(Tool.RING_3);
            case 7 -> SHARED_CANVAS.setActiveTool(Tool.CHARGE_PLUS);
            case 8 -> SHARED_CANVAS.setActiveTool(Tool.CHARGE_MINUS);
            case 9 -> SHARED_CANVAS.setActiveTool(Tool.ERASE);
            case 10 -> SHARED_CANVAS.undo();
            case 11 -> SHARED_CANVAS.autoLayout();
            case 12 -> SHARED_CANVAS.clear();
        }
        refreshToolStates();
    }

    private void refreshToolStates() {
        for (int i = 0; i < ELEMENTS.length && i < elemButtons.size(); i++) {
            elemButtons.get(i).active = !ELEMENTS[i].equals(SHARED_CANVAS.getActiveElement());
        }
        Tool t = SHARED_CANVAS.getActiveTool();
        Tool[] map = {
                Tool.BOND_1, Tool.BOND_2, Tool.BOND_3,
                Tool.RING_BENZENE, Tool.RING_6, Tool.RING_5, Tool.RING_3,
                Tool.CHARGE_PLUS, Tool.CHARGE_MINUS, Tool.ERASE
        };
        for (int i = 0; i < map.length && i < toolButtons.size(); i++) {
            toolButtons.get(i).active = (t != map[i]);
        }
    }

    private void triggerAnalyzeFromCanvasOrQuery() {
        String canvasSmi = SHARED_CANVAS.getSmiles();
        if (!SHARED_CANVAS.isEmpty() && !canvasSmi.isBlank()) {
            if (SHARED_CANVAS.getBadValenceCount() > 0) {
                this.statusBanner = "⚠ 画板存在超价原子（红圈标出），请先修正价态后再分析";
                return;
            }
            triggerAnalyze(canvasSmi, true);
            return;
        }
        String q = searchBox.getValue().trim();
        if (!q.isEmpty()) {
            triggerLoadToCanvas(q);
            triggerAnalyze(q, false);
        } else {
            this.statusBanner = "请先在左侧画板绘制分子，或在顶部输入分子名称/SMILES";
        }
    }

    private void triggerAnalyze(String input, boolean isSmiles) {
        if (input == null || input.isBlank()) return;
        this.showSuggestions = false;
        this.analyzing = true;
        this.analyzeBtn.active = false;
        this.statusBanner = "正在执行 L1/L2 双层逆合成分析与正向闭环校验...";
        int reqId = nextReqId++;
        pendingAnalyzeReqId = reqId;
        int action = isSmiles ? RetrosynthesisRequestPacket.ACTION_ANALYZE_SMILES
                : RetrosynthesisRequestPacket.ACTION_ANALYZE_QUERY;
        ModNetwork.sendToServer(new RetrosynthesisRequestPacket(reqId, action, input.trim(), lastMaxDepth, lastAllowUnlocked));
    }

    private void triggerLoadToCanvas(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return;
        this.showSuggestions = false;
        int reqId = nextReqId++;
        pendingLoadReqId = reqId;
        ModNetwork.sendToServer(new RetrosynthesisRequestPacket(
                reqId, RetrosynthesisRequestPacket.ACTION_LOAD_TO_CANVAS, q, lastMaxDepth, lastAllowUnlocked));
    }

    private void onResponse(int requestId, int action, String jsonPayload) {
        if (action == RetrosynthesisRequestPacket.ACTION_SEARCH_SUGGESTIONS) {
            if (requestId != pendingSuggestReqId) return;
            try {
                List<SearchSuggestion> list = RetrosynthesisModels.GSON.fromJson(jsonPayload, SUGGESTION_LIST_TYPE);
                this.suggestions = list != null ? list : List.of();
                this.showSuggestions = !this.suggestions.isEmpty() && this.searchBox.isFocused();
            } catch (Exception ignored) {
                this.suggestions = List.of();
            }
            return;
        }
        if (action == RetrosynthesisRequestPacket.ACTION_LOAD_TO_CANVAS) {
            if (requestId != pendingLoadReqId) return;
            try {
                CanvasMoleculeData data = RetrosynthesisModels.fromJson(jsonPayload, CanvasMoleculeData.class);
                if (data != null && data.ok()) {
                    SHARED_CANVAS.loadFromGraph2D(data.smiles(), data.graph2d());
                    this.statusBanner = "已载入：" + data.nameZh() + (data.formula().isBlank() ? "" : (" (" + data.formula() + ")"));
                } else if (data != null && data.errorMessage() != null) {
                    this.statusBanner = data.errorMessage();
                }
            } catch (Exception ignored) {}
            return;
        }
        if (requestId != pendingAnalyzeReqId) return;
        this.analyzing = false;
        this.analyzeBtn.active = true;
        try {
            RetroResult res = RetrosynthesisModels.fromJson(jsonPayload, RetroResult.class);
            lastResult = res;
            lastTabIndex = 0;
            lastRouteIndex = 0;
            scrollPx = 0;
            if (res != null && res.ok()) {
                this.statusBanner = res.summaryMessage();
                // 若当前画板为空，自动同步载入目标分子 2D 构象
                if (SHARED_CANVAS.isEmpty() && res.compounds() != null) {
                    RetroCompound tc = res.compounds().get(res.targetSmiles());
                    if (tc != null) {
                        SHARED_CANVAS.loadFromGraph2D(tc.smiles(), tc.graph2d());
                    }
                }
            } else if (res != null && res.errorMessage() != null) {
                this.statusBanner = res.errorMessage();
            }
        } catch (Exception e) {
            this.statusBanner = "解析结果失败: " + e.getMessage();
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (this.searchBox != null && this.searchBox.isFocused()) {
            String cur = this.searchBox.getValue().trim();
            if (!cur.isEmpty() && !cur.equals(lastSuggestedText)
                    && System.currentTimeMillis() - lastTypeTimeMs >= 260L) {
                lastSuggestedText = cur;
                int reqId = nextReqId++;
                pendingSuggestReqId = reqId;
                ModNetwork.sendToServer(new RetrosynthesisRequestPacket(
                        reqId, RetrosynthesisRequestPacket.ACTION_SEARCH_SUGGESTIONS, cur, lastMaxDepth, lastAllowUnlocked));
            }
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        // 主面板底框
        g.fill(left, top, left + panelW, top + panelH, 0xF00D1824);
        g.renderOutline(left, top, panelW, panelH, 0xFF395D82);
        g.fill(left + 1, top + 1, left + panelW - 1, top + 22, 0xFF142538);
        g.fill(left + leftPaneW + 2, top + 24, left + leftPaneW + 3, top + panelH - 5, 0xFF284360);

        g.drawString(this.font, "§bCASP 逆合成分析", left + 7, top + 8, 0xFFFFFFFF, false);

        // 左侧 2D 画板 + 状态栏
        SHARED_CANVAS.updateHover(mouseX, mouseY);
        SHARED_CANVAS.render(g, this.font);
        renderCanvasFooter(g);

        // 右侧目标头卡、方案页签、滚动步骤区
        this.chipHits.clear();
        this.tabHits.clear();
        this.hoveredSmiles = null;
        renderRightPanel(g, mouseX, mouseY);

        super.render(g, mouseX, mouseY, partialTick);

        // 搜索下拉联想菜单（最上层）
        if (this.showSuggestions && !this.suggestions.isEmpty()) {
            renderSuggestionsDropdown(g, mouseX, mouseY);
        }

        // 悬停分子芯片弹出高清 2D 键线式悬浮卡
        if (!this.showSuggestions && this.hoveredSmiles != null && lastResult != null && lastResult.compounds() != null) {
            RetroCompound rc = lastResult.compounds().get(this.hoveredSmiles);
            if (rc != null) {
                renderMoleculeHoverCard(g, rc, mouseX, mouseY);
            }
        }
    }

    private void renderCanvasFooter(GuiGraphics g) {
        int fy = this.top + this.panelH - 33;
        int fx = this.left + 6;
        if (SHARED_CANVAS.isEmpty()) {
            g.drawString(this.font, "§7画板为空 · 可直接输入名称", fx, fy, 0xFF9AB0C8, false);
            return;
        }
        String form = SHARED_CANVAS.getFormula()
                + MoleculeGraph2D.formatChargeSuperscript(SHARED_CANVAS.getNetCharge());
        int bad = SHARED_CANVAS.getBadValenceCount();
        String msg = bad > 0
                ? ("§c超价原子×" + bad + " §7| " + form)
                : ("§a" + form + " §7(" + SHARED_CANVAS.getAtomCount() + "重原子)");
        g.drawString(this.font, msg, fx, fy, 0xFFFFFFFF, false);
    }

    private void renderRightPanel(GuiGraphics g, int mouseX, int mouseY) {
        // 头卡
        int hx = rightX;
        int hy = top + 25;
        int hh = 24;
        g.fill(hx, hy, hx + rightW, hy + hh, 0xFF102031);
        g.renderOutline(hx, hy, rightW, hh, 0xFF284664);

        if (analyzing) {
            g.drawString(this.font, "§e计算中… §7L1/L2 逆合成与正向校验", hx + 5, hy + 4, 0xFFFFFFFF, false);
            g.drawString(this.font, "§8科研模式：结果不会自动解锁图鉴", hx + 5, hy + 14, 0xFF7D97B3, false);
        } else if (lastResult != null && lastResult.ok()) {
            String title = lastResult.targetNameZh()
                    + (lastResult.targetFormula().isBlank() ? "" : " · " + lastResult.targetFormula())
                    + (lastResult.targetIsCommercial() ? " §a[商业可得]" : " §e[待合成]");
            drawClipped(g, title, hx + 5, hy + 3, rightW - 10, 0xFFFFFFFF);
            drawClipped(g, "§7" + lastResult.summaryMessage(), hx + 5, hy + 14, rightW - 10, 0xFF95B2CF);
        } else {
            drawClipped(g, "§7" + statusBanner, hx + 5, hy + 3, rightW - 10, 0xFFA2BCD6);
            g.drawString(this.font, "§8提示：悬停分子可看2D结构，点击可载入画板", hx + 5, hy + 14, 0xFF6B859F, false);
        }

        // 页签条
        int ty = hy + hh + 3;
        List<RetroRoute> routes = (lastResult != null && lastResult.routes() != null) ? lastResult.routes() : List.of();
        if (!routes.isEmpty()) {
            int tx = hx;
            int tabH = 13;
            for (int i = 0; i < routes.size(); i++) {
                RetroRoute r = routes.get(i);
                String lbl = "方案" + (i + 1) + "(" + r.steps().size() + ")";
                int tw = this.font.width(lbl) + 8;
                if (tx + tw > hx + rightW - 44) break;
                boolean sel = (lastTabIndex == i);
                g.fill(tx, ty, tx + tw, ty + tabH, sel ? 0xFF1F4B73 : 0xFF122335);
                g.renderOutline(tx, ty, tw, tabH, sel ? 0xFF5FB8FF : 0xFF2B4664);
                g.drawString(this.font, lbl, tx + 4, ty + 3, sel ? 0xFFFFFFFF : 0xFF9DB6CF, false);
                tabHits.add(new TabHit(tx, ty, tw, tabH, i, lbl));
                tx += tw + 2;
            }
            int matIdx = routes.size();
            String matLbl = "原料清单";
            int mw = this.font.width(matLbl) + 8;
            boolean matSel = (lastTabIndex == matIdx);
            g.fill(tx, ty, tx + mw, ty + tabH, matSel ? 0xFF1E5643 : 0xFF122335);
            g.renderOutline(tx, ty, mw, tabH, matSel ? 0xFF5CE6A0 : 0xFF2B4664);
            g.drawString(this.font, matLbl, tx + 4, ty + 3, matSel ? 0xFFFFFFFF : 0xFF9DB6CF, false);
            tabHits.add(new TabHit(tx, ty, mw, tabH, matIdx, matLbl));
        }

        // 内容滚动区
        g.fill(routeAreaX, routeAreaY, routeAreaX + routeAreaW, routeAreaY + routeAreaH, 0xFF0A141F);
        g.renderOutline(routeAreaX, routeAreaY, routeAreaW, routeAreaH, 0xFF233B54);

        if (routes.isEmpty()) {
            String emptyMsg = analyzing ? "正在搜索并正向校验..." : "暂无逆合成路线";
            g.drawCenteredString(this.font, "§7" + emptyMsg, routeAreaX + routeAreaW / 2, routeAreaY + routeAreaH / 2 - 4, 0xFF7B94AE);
            return;
        }

        g.enableScissor(routeAreaX + 1, routeAreaY + 1, routeAreaX + routeAreaW - 1, routeAreaY + routeAreaH - 1);
        int curY = routeAreaY + 4 - scrollPx;
        Map<String, RetroCompound> dict = lastResult.compounds() != null ? lastResult.compounds() : Map.of();

        if (lastTabIndex >= routes.size()) {
            RetroRoute chosen = routes.get(Math.max(0, Math.min(lastRouteIndex, routes.size() - 1)));
            curY = renderMaterialSummary(g, chosen, dict, routeAreaX + 4, curY, routeAreaW - 10, mouseX, mouseY);
        } else {
            RetroRoute active = routes.get(Math.max(0, Math.min(lastTabIndex, routes.size() - 1)));
            // 路线概览行
            String modeZh = switch (active.engineMode()) {
                case "l1_exact" -> "§a[精确库]";
                case "hybrid" -> "§b[L1+L2融合]";
                default -> "§e[RDKit实证]";
            };
            String overview = modeZh + (active.complete() ? (active.usesUnlockedStart() ? " §d[含已解锁起点]" : " §a直达商业原料") : " §6部分路线")
                    + " §7| 共 " + active.steps().size() + " 步 | 估收率 " + Math.round(active.estimatedYield() * 100) + "%";
            drawClipped(g, overview, routeAreaX + 5, curY, routeAreaW - 12, 0xFFFFFFFF);
            curY += 12;

            for (int i = 0; i < active.steps().size(); i++) {
                curY = renderStepCard(g, i + 1, active.steps().get(i), dict,
                        routeAreaX + 4, curY, routeAreaW - 10, mouseX, mouseY);
                curY += 4;
            }
        }
        this.contentTotalH = (curY + scrollPx) - (routeAreaY + 4);
        clampScroll();
        g.disableScissor();

        // 简易滚动条
        if (contentTotalH > routeAreaH) {
            int trackH = routeAreaH - 4;
            int thumbH = Math.max(14, (int) (trackH * (routeAreaH / (float) contentTotalH)));
            int maxScroll = Math.max(1, contentTotalH - routeAreaH);
            int thumbY = routeAreaY + 2 + (int) ((trackH - thumbH) * (scrollPx / (float) maxScroll));
            g.fill(routeAreaX + routeAreaW - 4, routeAreaY + 2, routeAreaX + routeAreaW - 2, routeAreaY + routeAreaH - 2, 0xFF16283B);
            g.fill(routeAreaX + routeAreaW - 4, thumbY, routeAreaX + routeAreaW - 2, thumbY + thumbH, 0xFF4F88B8);
        }
    }

    private int renderStepCard(GuiGraphics g, int stepNo, RetroStep st, Map<String, RetroCompound> dict,
                               int x, int y, int w, int mouseX, int mouseY) {
        int cardH = 44;
        g.fill(x, y, x + w, y + cardH, 0xFF112132);
        g.renderOutline(x, y, w, cardH, 0xFF2B4866);

        String srcTag = switch (st.source()) {
            case "builtin_db" -> "§a[库]";
            case "l1_bridge" -> "§b[接轨]";
            case "db_reverse" -> "§d[逆平衡]";
            default -> "§e[已验]";
        };
        drawClipped(g, "§f第" + stepNo + "步 " + srcTag + " §7" + st.name(), x + 4, y + 3, w - 8, 0xFFFFFFFF);

        // 反应物/产物芯片行
        int cx = x + 4;
        int cy = y + 14;
        int maxX = x + w - 4;
        for (String rs : st.reactants().keySet()) {
            cx = drawMoleculeChip(g, rs, dict, cx, cy, maxX, mouseX, mouseY, false);
            if (cx + 10 >= maxX) break;
        }
        if (cx + 10 < maxX) {
            g.drawString(this.font, "§b→", cx + 1, cy + 2, 0xFF7FD9FF, false);
            cx += 11;
        }
        for (String ps : st.products().keySet()) {
            cx = drawMoleculeChip(g, ps, dict, cx, cy, maxX, mouseX, mouseY, true);
            if (cx + 6 >= maxX) break;
        }

        // 条件行
        int tMin = (int) Math.round(st.minTempK() - 273.15);
        int tMax = (int) Math.round(st.maxTempK() - 273.15);
        StringBuilder cond = new StringBuilder();
        cond.append("§7").append(tMin).append("~").append(tMax).append("°C");
        if (st.catalyst() != null && !st.catalyst().isBlank()) {
            cond.append(" | §b").append(st.catalystDisplayZh());
        }
        if (st.waterSensitive()) cond.append(" §6[无水]");
        if (st.releasesGas()) cond.append(" §e[产气]");
        cond.append(" §8(").append(Math.round(st.yieldRatio() * 100)).append("%)");
        drawClipped(g, cond.toString(), x + 4, y + 31, w - 8, 0xFF9EB5CC);
        return y + cardH;
    }

    private int drawMoleculeChip(GuiGraphics g, String smi, Map<String, RetroCompound> dict,
                                 int cx, int cy, int maxX, int mouseX, int mouseY, boolean isProduct) {
        RetroCompound rc = dict.get(smi);
        String rawName = rc != null ? rc.nameZh() : smi;
        String label = trimToChars(rawName, 7);
        int cw = Math.min(maxX - cx, Math.max(20, this.font.width(label) + 6));
        if (cw < 18) return maxX;

        boolean comm = rc != null && rc.isCommercial();
        boolean unlk = rc != null && rc.isUnlockedStart();
        boolean isTgt = rc != null && rc.isTarget();
        int border = isTgt ? 0xFF56C8FF : (comm ? 0xFF4AD991 : (unlk ? 0xFFC586FF : 0xFFE6B450));
        int bg = isTgt ? 0xFF16384F : (comm ? 0xFF123329 : (unlk ? 0xFF281A3D : 0xFF2D2515));

        boolean hover = mouseX >= cx && mouseX <= cx + cw && mouseY >= cy && mouseY <= cy + 12
                && mouseY >= routeAreaY && mouseY <= routeAreaY + routeAreaH;
        g.fill(cx, cy, cx + cw, cy + 12, hover ? 0xFF274A6E : bg);
        g.renderOutline(cx, cy, cw, 12, hover ? 0xFFFFFFFF : border);
        drawClipped(g, label, cx + 3, cy + 2, cw - 6, 0xFFE8F1FA);

        chipHits.add(new ChipHit(cx, cy, cw, 12, smi));
        if (hover) this.hoveredSmiles = smi;
        return cx + cw + 2;
    }

    private int renderMaterialSummary(GuiGraphics g, RetroRoute route, Map<String, RetroCompound> dict,
                                      int x, int y, int w, int mouseX, int mouseY) {
        g.drawString(this.font, "§a■ 方案" + route.index() + " 所需起始原料（创造栏 / 已解锁）", x + 2, y, 0xFFFFFFFF, false);
        y += 12;
        if (route.startingMaterials().isEmpty()) {
            g.drawString(this.font, "§7无额外商业/已解锁有机原料记录", x + 4, y, 0xFF8FA8C2, false);
            y += 12;
        } else {
            for (String smi : route.startingMaterials()) {
                RetroCompound rc = dict.get(smi);
                String name = rc != null ? rc.nameZh() : smi;
                String form = rc != null && !rc.formula().isBlank() ? " (" + rc.formula() + ")" : "";
                boolean unlk = rc != null && rc.isUnlockedStart();
                boolean hover = mouseX >= x + 2 && mouseX <= x + w - 2 && mouseY >= y && mouseY <= y + 12
                        && mouseY >= routeAreaY && mouseY <= routeAreaY + routeAreaH;
                int rowBg = unlk ? (hover ? 0xFF3E265F : 0xFF221536) : (hover ? 0xFF1F4235 : 0xFF0E221B);
                String badge = unlk ? "§d[已解锁] " : "§a[商业] ";
                g.fill(x + 2, y, x + w - 2, y + 12, rowBg);
                drawClipped(g, badge + "§f" + name + "§7" + form, x + 5, y + 2, w - 12, 0xFFFFFFFF);
                chipHits.add(new ChipHit(x + 2, y, w - 4, 12, smi));
                if (hover) this.hoveredSmiles = smi;
                y += 14;
            }
        }
        y += 4;
        g.drawString(this.font, "§b■ 本方案所需催化剂 / 反应条件", x + 2, y, 0xFFFFFFFF, false);
        y += 12;
        if (route.catalystsUsed().isEmpty()) {
            g.drawString(this.font, "§7无需额外催化剂", x + 4, y, 0xFF8FA8C2, false);
            y += 12;
        } else {
            Set<String> seen = new LinkedHashSet<>();
            for (RetroStep st : route.steps()) {
                if (st.catalyst() != null && !st.catalyst().isBlank() && seen.add(st.catalystDisplayZh())) {
                    drawClipped(g, "§b• §f" + st.catalystDisplayZh(), x + 5, y, w - 10, 0xFFFFFFFF);
                    y += 11;
                }
            }
        }
        return y;
    }

    private void renderSuggestionsDropdown(GuiGraphics g, int mouseX, int mouseY) {
        int dx = searchBox.getX();
        int dy = searchBox.getY() + searchBox.getHeight() + 1;
        int dw = Math.max(searchBox.getWidth() + 30, 150);
        int maxItems = Math.min(6, suggestions.size());
        int dh = maxItems * 14 + 2;
        g.pose().pushPose();
        g.pose().translate(0, 0, 300f);
        g.fill(dx, dy, dx + dw, dy + dh, 0xF80F1C2B);
        g.renderOutline(dx, dy, dw, dh, 0xFF4F88B8);
        for (int i = 0; i < maxItems; i++) {
            SearchSuggestion sg = suggestions.get(i);
            int iy = dy + 1 + i * 14;
            boolean hov = mouseX >= dx && mouseX <= dx + dw && mouseY >= iy && mouseY <= iy + 14;
            if (hov) g.fill(dx + 1, iy, dx + dw - 1, iy + 14, 0xFF1F3D5A);
            String txt = (sg.isCommercial() ? "§a" : "§f") + sg.nameZh()
                    + (sg.formula().isBlank() ? "" : " §7" + sg.formula());
            drawClipped(g, txt, dx + 4, iy + 3, dw - 8, 0xFFFFFFFF);
        }
        g.pose().popPose();
    }

    private void renderMoleculeHoverCard(GuiGraphics g, RetroCompound rc, int mouseX, int mouseY) {
        int cw = 132;
        int ch = 92;
        int px = mouseX + 12;
        int py = mouseY - 12;
        if (px + cw > this.width - 4) px = mouseX - cw - 8;
        if (py + ch > this.height - 4) py = this.height - ch - 4;
        if (py < 4) py = 4;

        g.pose().pushPose();
        g.pose().translate(0, 0, 350f);
        g.fill(px, py, px + cw, py + ch, 0xF50B1622);
        g.renderOutline(px, py, cw, ch, rc.isTarget() ? 0xFF56C8FF : (rc.isCommercial() ? 0xFF4AD991 : (rc.isUnlockedStart() ? 0xFFC586FF : 0xFFE6B450)));

        drawClipped(g, rc.nameZh(), px + 4, py + 3, cw - 8, 0xFFFFFFFF);
        MoleculeGraph2D graph = MoleculeGraph2D.parseCached(rc.graph2d());
        Molecule2DRenderer.render(g, this.font, graph, rc.smiles(), rc.formula(), px + 4, py + 13, cw - 8, 56, true);

        String tag = rc.isTarget() ? "§b目标分子"
                : (rc.isCommercial() ? "§a创造栏商业可得"
                : (rc.isUnlockedStart() ? "§d已解锁分子起点" : "§e需前步合成中间体"));
        drawClipped(g, tag + " §7" + rc.formula(), px + 4, py + 71, cw - 8, 0xFFD2E4F5);
        drawClipped(g, "§8" + rc.smiles() + " (点击载入画板)", px + 4, py + 81, cw - 8, 0xFF7D97B3);
        g.pose().popPose();
    }

    private void drawClipped(GuiGraphics g, String text, int x, int y, int maxW, int color) {
        if (this.font.width(text) <= maxW) {
            g.drawString(this.font, text, x, y, color, false);
            return;
        }
        String trimmed = this.font.plainSubstrByWidth(text, Math.max(8, maxW - 6)) + "…";
        g.drawString(this.font, trimmed, x, y, color, false);
    }

    private static String trimToChars(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private void clampScroll() {
        int maxScroll = Math.max(0, contentTotalH - routeAreaH + 6);
        scrollPx = Math.max(0, Math.min(scrollPx, maxScroll));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // 1. 优先拦截下拉联想框点击
        if (this.showSuggestions && !this.suggestions.isEmpty()) {
            int dx = searchBox.getX();
            int dy = searchBox.getY() + searchBox.getHeight() + 1;
            int dw = Math.max(searchBox.getWidth() + 30, 150);
            int maxItems = Math.min(6, suggestions.size());
            int dh = maxItems * 14 + 2;
            if (mx >= dx && mx <= dx + dw && my >= dy && my <= dy + dh) {
                int idx = (int) ((my - dy - 1) / 14);
                if (idx >= 0 && idx < maxItems) {
                    SearchSuggestion sg = suggestions.get(idx);
                    this.searchBox.setValue(sg.nameZh());
                    lastQueryText = sg.nameZh();
                    this.showSuggestions = false;
                    triggerLoadToCanvas(sg.smiles());
                    triggerAnalyze(sg.smiles(), true);
                }
                return true;
            }
            this.showSuggestions = false;
        }

        // 2. 方案切换页签
        for (TabHit th : tabHits) {
            if (mx >= th.x && mx <= th.x + th.w && my >= th.y && my <= th.y + th.h) {
                lastTabIndex = th.tabIdx;
                if (lastResult != null && lastResult.routes() != null && th.tabIdx < lastResult.routes().size()) {
                    lastRouteIndex = th.tabIdx;
                }
                scrollPx = 0;
                return true;
            }
        }

        // 3. 点击分子芯片：一键载入左侧画板继续单独分析/修改
        if (mx >= routeAreaX && mx <= routeAreaX + routeAreaW && my >= routeAreaY && my <= routeAreaY + routeAreaH) {
            for (ChipHit ch : chipHits) {
                if (mx >= ch.x && mx <= ch.x + ch.w && my >= ch.y && my <= ch.y + ch.h) {
                    triggerLoadToCanvas(ch.smiles);
                    this.searchBox.setValue(ch.smiles);
                    lastQueryText = ch.smiles;
                    return true;
                }
            }
        }

        // 4. 左侧 2D 画板交互
        if (SHARED_CANVAS.mouseClicked(mx, my, button)) {
            return true;
        }

        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (SHARED_CANVAS.mouseDragged(mx, my, button)) {
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (SHARED_CANVAS.mouseReleased(mx, my, button)) {
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (mx >= routeAreaX && mx <= routeAreaX + routeAreaW && my >= routeAreaY && my <= routeAreaY + routeAreaH) {
            scrollPx -= (int) (delta * 18);
            clampScroll();
            return true;
        }
        if (SHARED_CANVAS.mouseScrolled(mx, my, delta)) {
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (this.showSuggestions) {
                this.showSuggestions = false;
                return true;
            }
            onClose();
            return true;
        }
        if (this.searchBox != null && this.searchBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                String q = searchBox.getValue().trim();
                if (!q.isEmpty()) {
                    triggerLoadToCanvas(q);
                    triggerAnalyze(q, false);
                }
                return true;
            }
            // 搜索框聚焦时阻止外层 E 键关闭界面，同时允许正常输入字母 e/E
            if (keyCode == GLFW.GLFW_KEY_E) {
                this.searchBox.keyPressed(keyCode, scanCode, modifiers);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
