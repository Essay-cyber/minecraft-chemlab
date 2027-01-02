package com.yourmod.chemlab.client.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.yourmod.chemlab.client.tooltip.Molecule2DRenderer;
import com.yourmod.chemlab.client.tooltip.MoleculeGraph2D;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph;
import com.yourmod.chemlab.core.retro.OfflineGraphMatcher;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 游戏内轻量级 2D 分子结构式绘图板（类似简化 ChemDraw）：
 * - 支持元素画笔、单/双/三键、苯环/6/5/3 元环模板（空白放置 / 原子外接 / 键并环）
 * - 支持 30° 角度吸附拖拽成键、点击键循环升级键阶、右键快捷擦除、30 步撤销
 * - 实时凯库勒苯环芳构化显示、分子式计算与超价原子标红警告
 */
@OnlyIn(Dist.CLIENT)
public class MoleculeDrawCanvas {
    public enum Tool {
        BOND_1, BOND_2, BOND_3,
        RING_BENZENE, RING_6, RING_5, RING_3,
        CHARGE_PLUS, CHARGE_MINUS,
        ERASE
    }

    public static final class DrawAtom {
        public float x, y;
        public float z = 0.5f;
        public String symbol;
        public boolean aromatic;
        public int charge;

        public DrawAtom(float x, float y, String symbol, boolean aromatic, int charge) {
            this.x = x;
            this.y = y;
            this.symbol = symbol;
            this.aromatic = aromatic;
            this.charge = charge;
        }

        public DrawAtom copy() {
            DrawAtom c = new DrawAtom(x, y, symbol, aromatic, charge);
            c.z = this.z;
            return c;
        }
    }

    public static final class DrawBond {
        public int a, b;
        public int order; // 1, 2, 3, 4(芳香)

        public DrawBond(int a, int b, int order) {
            this.a = a;
            this.b = b;
            this.order = order;
        }

        public DrawBond copy() {
            return new DrawBond(a, b, order);
        }
    }

    private record Snapshot(List<DrawAtom> atoms, List<DrawBond> bonds, boolean hasDepth) {}

    public static final float DEFAULT_BOND_LEN = 22.0f;
    private static final float ATOM_HIT_R = 9.0f;
    private static final float BOND_HIT_DIST = 5.5f;
    private static final int MAX_UNDO = 30;

    private final List<DrawAtom> atoms = new ArrayList<>();
    private final List<DrawBond> bonds = new ArrayList<>();
    private final Deque<Snapshot> undoStack = new ArrayDeque<>();
    private boolean hasDepth = false;

    private int x, y, w, h;
    private Tool activeTool = Tool.BOND_1;
    private String activeElement = "C";

    // 拖拽交互状态
    private int dragStartAtom = -1;
    private float dragCurX = 0f, dragCurY = 0f;
    private boolean draggingFromAtom = false;
    private boolean dragAngleSnapped = false;
    private double dragAngleDeg = 0.0;
    private boolean panningCanvas = false;
    private float panLastX = 0f, panLastY = 0f;
    // 环模板按住拖拽自由旋转状态
    private boolean ringPressActive = false;
    private boolean draggingRing = false;
    private int ringAnchorAtom = -1;
    private float ringOriginX = 0f, ringOriginY = 0f;
    private double ringPreviewAngle = 0.0;
    private boolean ringAngleSnapped = false;
    private double ringAngleDeg = 0.0;
    private int hoverAtom = -1;
    private int hoverBond = -1;

    private static final float FIT_PADDING = 14.0f;
    private static final float MIN_BOND_LEN = 6.5f;
    private static final float MAX_BOND_LEN = 36.0f;

    // 缓存状态
    private String cachedSmiles = "";
    private String cachedFormula = "";
    private Set<Integer> badValenceAtoms = Set.of();
    private boolean dirty = true;

    public void setBounds(int x, int y, int w, int h) {
        boolean changed = (this.x != x || this.y != y || this.w != w || this.h != h);
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        if (changed && !atoms.isEmpty()) {
            ensureFitInBounds();
        }
    }

    public int getX() { return x; }
    public int getY() { return y; }
    public int getW() { return w; }
    public int getH() { return h; }

    private void resetDragState() {
        dragStartAtom = -1;
        draggingFromAtom = false;
        dragAngleSnapped = false;
        ringPressActive = false;
        draggingRing = false;
        ringAnchorAtom = -1;
        ringAngleSnapped = false;
    }

    public Tool getActiveTool() { return activeTool; }
    public void setActiveTool(Tool tool) {
        if (this.activeTool != tool) {
            resetDragState();
        }
        this.activeTool = tool;
    }

    public String getActiveElement() { return activeElement; }
    public void setActiveElement(String element) { this.activeElement = element; }

    public boolean isEmpty() { return atoms.isEmpty(); }
    public int getAtomCount() { return atoms.size(); }

    public static boolean isChargeTool(Tool t) {
        return t == Tool.CHARGE_PLUS || t == Tool.CHARGE_MINUS;
    }

    public int getNetCharge() {
        int sum = 0;
        for (DrawAtom a : atoms) sum += a.charge;
        return sum;
    }

    public void clear() {
        resetDragState();
        if (!atoms.isEmpty() || !bonds.isEmpty()) {
            pushUndo();
            atoms.clear();
            bonds.clear();
            hasDepth = false;
            dirty = true;
        }
    }

    public void undo() {
        resetDragState();
        Snapshot snap = undoStack.pollLast();
        if (snap == null) return;
        atoms.clear();
        bonds.clear();
        for (DrawAtom a : snap.atoms) atoms.add(a.copy());
        for (DrawBond b : snap.bonds) bonds.add(b.copy());
        hasDepth = snap.hasDepth;
        dirty = true;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public Snapshot exportSnapshot() {
        List<DrawAtom> ac = new ArrayList<>();
        List<DrawBond> bc = new ArrayList<>();
        for (DrawAtom a : atoms) ac.add(a.copy());
        for (DrawBond b : bonds) bc.add(b.copy());
        return new Snapshot(ac, bc, hasDepth);
    }

    private void pushUndo() {
        if (undoStack.size() >= MAX_UNDO) {
            undoStack.pollFirst();
        }
        undoStack.addLast(exportSnapshot());
    }

    public String getSmiles() {
        ensureMetrics();
        return cachedSmiles;
    }

    public String getFormula() {
        ensureMetrics();
        return cachedFormula;
    }

    public int getBadValenceCount() {
        ensureMetrics();
        return badValenceAtoms.size();
    }

    public MolGraph toMolGraph() {
        MolGraph g = new MolGraph();
        for (DrawAtom a : atoms) {
            g.addAtom(a.symbol, a.aromatic, a.charge, -1, false);
        }
        for (DrawBond b : bonds) {
            if (b.a >= 0 && b.a < atoms.size() && b.b >= 0 && b.b < atoms.size() && b.a != b.b) {
                g.addBond(b.a, b.b, b.order);
            }
        }
        OfflineGraphMatcher.aromatizeKekuleRings(g);
        OfflineGraphMatcher.normalizePentavalentNitrogen(g);
        return g;
    }

    private void ensureMetrics() {
        if (!dirty) return;
        dirty = false;
        if (atoms.isEmpty()) {
            cachedSmiles = "";
            cachedFormula = "";
            badValenceAtoms = Set.of();
            return;
        }
        MolGraph g = toMolGraph();
        cachedSmiles = PureJavaSmilesLayout.toSmiles(g);
        cachedFormula = OfflineGraphMatcher.computeFormula(g);
        badValenceAtoms = OfflineGraphMatcher.validateValence(g);
    }

    /** 将服务端返回的 SMILES / graph_2d 载入画板中央并自动缩放适配 */
    public void loadFromGraph2D(String smiles, @Nullable String graph2dJson) {
        String g2d = graph2dJson;
        if (g2d == null || g2d.isBlank()) {
            MolGraph mg = PureJavaSmilesLayout.parseSmiles(smiles);
            if (mg != null && !mg.atoms.isEmpty()) {
                OfflineGraphMatcher.aromatizeKekuleRings(mg);
                g2d = PureJavaSmilesLayout.generateGraph2DJson(mg);
            }
        }
        MoleculeGraph2D parsed = MoleculeGraph2D.parseCached(g2d);
        if (parsed == null || !parsed.isValid()) return;

        resetDragState();
        pushUndo();
        atoms.clear();
        bonds.clear();

        float spanX = Math.max(parsed.maxX() - parsed.minX(), 0.001f);
        float spanY = Math.max(parsed.maxY() - parsed.minY(), 0.001f);
        float availW = Math.max(24f, w - 34f);
        float availH = Math.max(24f, h - 28f);
        float scale = Math.min(availW / spanX, availH / spanY);
        float estBond = parsed.avgBondLength() * scale;
        if (estBond > 28f) scale *= (28f / estBond);
        if (parsed.bonds().isEmpty()) scale = 1.0f;

        float midX = (parsed.minX() + parsed.maxX()) * 0.5f;
        float midY = (parsed.minY() + parsed.maxY()) * 0.5f;
        float cx = x + w * 0.5f;
        float cy = y + h * 0.5f;

        for (MoleculeGraph2D.AtomNode an : parsed.atoms()) {
            float ax = cx + (an.x() - midX) * scale;
            float ay = cy + (an.y() - midY) * scale;
            DrawAtom da = new DrawAtom(ax, ay, an.symbol(), false, an.charge());
            da.z = an.z();
            atoms.add(da);
        }
        hasDepth = parsed.hasDepth();
        for (MoleculeGraph2D.BondEdge be : parsed.bonds()) {
            if (be.a() >= 0 && be.a() < atoms.size() && be.b() >= 0 && be.b() < atoms.size()) {
                int ord = be.type() == 4 ? 4 : Math.max(1, Math.min(3, be.type()));
                bonds.add(new DrawBond(be.a(), be.b(), ord));
                if (ord == 4) {
                    atoms.get(be.a()).aromatic = true;
                    atoms.get(be.b()).aromatic = true;
                }
            }
        }
        dirty = true;
    }

    /** 自动重新计算 2D 规整构象并居中显示 */
    public void autoLayout() {
        if (atoms.isEmpty()) return;
        MolGraph mg = toMolGraph();
        String g2d = PureJavaSmilesLayout.generateGraph2DJson(mg);
        loadFromGraph2D(PureJavaSmilesLayout.toSmiles(mg), g2d);
    }

    /** 以默认苯环预置或复制（方便新玩家快速体验） */
    public void copyFrom(MoleculeDrawCanvas other) {
        atoms.clear();
        bonds.clear();
        for (DrawAtom a : other.atoms) atoms.add(a.copy());
        for (DrawBond b : other.bonds) bonds.add(b.copy());
        hasDepth = other.hasDepth;
        dirty = true;
    }

    public boolean isInside(double mx, double my) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    public void updateHover(double mx, double my) {
        if (!isInside(mx, my)) {
            hoverAtom = -1;
            hoverBond = -1;
            return;
        }
        hoverAtom = hitAtom((float) mx, (float) my);
        hoverBond = hoverAtom >= 0 ? -1 : hitBond((float) mx, (float) my);
    }

    public boolean mouseClicked(double mx, double my, int button) {
        if (!isInside(mx, my)) return false;
        float fx = (float) mx;
        float fy = (float) my;

        // 鼠标中键拖拽：整体刚性平移画板
        if (button == 2) {
            panningCanvas = true;
            panLastX = fx;
            panLastY = fy;
            return true;
        }

        int aIdx = hitAtom(fx, fy);
        int bIdx = aIdx >= 0 ? -1 : hitBond(fx, fy);

        // 形式电荷工具：左键 ±1（限幅 -4..+4），右键归零且不删原子；点击空白/键直接消费
        if (isChargeTool(activeTool)) {
            if (aIdx >= 0) {
                DrawAtom atom = atoms.get(aIdx);
                if (button == 0) {
                    int next = activeTool == Tool.CHARGE_PLUS
                            ? Math.min(4, atom.charge + 1)
                            : Math.max(-4, atom.charge - 1);
                    if (next != atom.charge) {
                        pushUndo();
                        atom.charge = next;
                        sanitizeAromaticState();
                        hasDepth = false;
                        dirty = true;
                    }
                } else if (button == 1 && atom.charge != 0) {
                    pushUndo();
                    atom.charge = 0;
                    sanitizeAromaticState();
                    hasDepth = false;
                    dirty = true;
                }
            }
            return true;
        }

        // 右键快捷擦除
        if (button == 1 || activeTool == Tool.ERASE) {
            if (aIdx >= 0) {
                pushUndo();
                removeAtom(aIdx);
                hasDepth = false;
                dirty = true;
                return true;
            }
            if (bIdx >= 0) {
                pushUndo();
                bonds.remove(bIdx);
                sanitizeAromaticState();
                hasDepth = false;
                dirty = true;
                return true;
            }
            return true;
        }

        if (button != 0) return false;

        // 环模板工具：点键直接并环；点原子或空白支持短按快捷落环 / 按住拖拽 360° 自由旋转落环
        if (isRingTool(activeTool)) {
            if (bIdx >= 0) {
                pushUndo();
                int size = ringToolSize(activeTool);
                boolean benzene = (activeTool == Tool.RING_BENZENE);
                fuseRingOnBond(bIdx, size, benzene);
                hasDepth = false;
                dirty = true;
                return true;
            }
            ringPressActive = true;
            draggingRing = false;
            ringAnchorAtom = aIdx;
            if (aIdx >= 0) {
                DrawAtom anc = atoms.get(aIdx);
                ringOriginX = anc.x;
                ringOriginY = anc.y;
                ringPreviewAngle = findMostOpenAngle(aIdx, 1);
            } else {
                ringOriginX = fx;
                ringOriginY = fy;
                ringPreviewAngle = -Math.PI * 0.5;
            }
            ringAngleSnapped = false;
            ringAngleDeg = 0.0;
            return true;
        }

        // 画键工具
        int targetOrder = toolBondOrder(activeTool);
        if (aIdx >= 0) {
            DrawAtom atom = atoms.get(aIdx);
            if (!atom.symbol.equals(activeElement)) {
                pushUndo();
                atom.symbol = activeElement;
                sanitizeAromaticState();
                hasDepth = false;
                dirty = true;
                return true;
            }
            // 同元素原子：准备拖拽或单击时自动沿空旷 120° 延伸
            dragStartAtom = aIdx;
            dragCurX = fx;
            dragCurY = fy;
            draggingFromAtom = false;
            return true;
        }

        if (bIdx >= 0) {
            pushUndo();
            DrawBond b = bonds.get(bIdx);
            if (activeTool == Tool.BOND_2 || activeTool == Tool.BOND_3) {
                int newOrd = (b.order == targetOrder) ? 1 : targetOrder;
                b.order = newOrd;
            } else if (b.order == 4) {
                b.order = 1;
            } else {
                b.order = (b.order % 3) + 1;
            }
            sanitizeAromaticState();
            hasDepth = false;
            dirty = true;
            return true;
        }

        // 空白处放置原子
        pushUndo();
        atoms.add(new DrawAtom(fx, fy, activeElement, false, 0));
        hasDepth = false;
        dirty = true;
        return true;
    }

    public boolean mouseDragged(double mx, double my, int button) {
        if (button == 2 && panningCanvas) {
            float dx = (float) mx - panLastX;
            float dy = (float) my - panLastY;
            panLastX = (float) mx;
            panLastY = (float) my;
            translateAll(dx, dy);
            return true;
        }
        if (button != 0) return false;

        boolean freeMode = net.minecraft.client.gui.screens.Screen.hasShiftDown()
                || net.minecraft.client.gui.screens.Screen.hasAltDown();
        boolean gridMode = net.minecraft.client.gui.screens.Screen.hasControlDown();

        // 环模板按住拖拽自由旋转
        if (ringPressActive && isRingTool(activeTool)) {
            float dx = (float) mx - ringOriginX;
            float dy = (float) my - ringOriginY;
            float dist = (float) Math.hypot(dx, dy);
            if (dist > 6.0f) {
                draggingRing = true;
                double rawAngle = Math.atan2(dy, dx);
                double[] resolved = resolveSmoothAngle(ringAnchorAtom, rawAngle, freeMode, gridMode);
                ringPreviewAngle = resolved[0];
                ringAngleSnapped = resolved[1] > 0.5;
                ringAngleDeg = resolved[2];
            }
            return true;
        }

        if (dragStartAtom < 0 || dragStartAtom >= atoms.size()) return false;
        DrawAtom start = atoms.get(dragStartAtom);
        float dx = (float) mx - start.x;
        float dy = (float) my - start.y;
        float dist = (float) Math.hypot(dx, dy);
        if (dist > 6.0f) {
            draggingFromAtom = true;
            int snapAtom = hitAtom((float) mx, (float) my);
            if (snapAtom >= 0 && snapAtom != dragStartAtom) {
                dragCurX = atoms.get(snapAtom).x;
                dragCurY = atoms.get(snapAtom).y;
                double snapAng = Math.atan2(dragCurY - start.y, dragCurX - start.x);
                dragAngleSnapped = true;
                dragAngleDeg = computeDisplayAngleDeg(dragStartAtom, snapAng);
            } else {
                // 平滑自由旋转 + 温和化学键角磁吸（按住 Shift/Alt 纯自由；按住 Ctrl 15° 网格）
                double rawAngle = Math.atan2(dy, dx);
                double[] resolved = resolveSmoothAngle(dragStartAtom, rawAngle, freeMode, gridMode);
                double angle = resolved[0];
                dragAngleSnapped = resolved[1] > 0.5;
                dragAngleDeg = resolved[2];
                float curLen = effectiveBondLen();
                float len;
                if (!freeMode && Math.abs(dist - curLen) <= curLen * 0.22f) {
                    len = curLen;
                } else {
                    len = Math.max(curLen * 0.65f, Math.min(curLen * 1.65f, dist));
                }
                dragCurX = start.x + (float) Math.cos(angle) * len;
                dragCurY = start.y + (float) Math.sin(angle) * len;
            }
        }
        return true;
    }

    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 2 && panningCanvas) {
            panningCanvas = false;
            return true;
        }
        if (button == 0 && ringPressActive) {
            int anchor = ringAnchorAtom;
            boolean wasDrag = draggingRing;
            float ox = ringOriginX, oy = ringOriginY;
            double ang = ringPreviewAngle;
            ringPressActive = false;
            draggingRing = false;
            ringAnchorAtom = -1;
            ringAngleSnapped = false;
            if (!isRingTool(activeTool)) return false;
            pushUndo();
            int size = ringToolSize(activeTool);
            boolean benzene = (activeTool == Tool.RING_BENZENE);
            if (anchor >= 0 && anchor < atoms.size()) {
                if (wasDrag) {
                    attachRingToAtom(anchor, size, benzene, ang);
                } else {
                    attachRingToAtom(anchor, size, benzene);
                }
            } else {
                if (wasDrag) {
                    placeRingAt(ox, oy, size, benzene, ang);
                } else {
                    placeRingAt(ox, oy, size, benzene);
                }
            }
            hasDepth = false;
            dirty = true;
            return true;
        }
        if (button != 0 || dragStartAtom < 0 || dragStartAtom >= atoms.size()) {
            dragStartAtom = -1;
            draggingFromAtom = false;
            dragAngleSnapped = false;
            return false;
        }
        int sIdx = dragStartAtom;
        boolean wasDrag = draggingFromAtom;
        dragStartAtom = -1;
        draggingFromAtom = false;
        dragAngleSnapped = false;

        int order = toolBondOrder(activeTool);
        if (!wasDrag) {
            // 单击同元素原子：自动沿 sp 180° 或最空旷方向长出一个等长键 + 新原子
            pushUndo();
            double angle = findMostOpenAngle(sIdx, order);
            DrawAtom s = atoms.get(sIdx);
            float bondLen = effectiveBondLen();
            float nx = s.x + (float) Math.cos(angle) * bondLen;
            float ny = s.y + (float) Math.sin(angle) * bondLen;
            int targetIdx = hitAtom(nx, ny);
            if (targetIdx >= 0 && targetIdx != sIdx) {
                addOrUpgradeBond(sIdx, targetIdx, order);
            } else {
                int newId = atoms.size();
                atoms.add(new DrawAtom(nx, ny, activeElement, false, 0));
                bonds.add(new DrawBond(sIdx, newId, order));
            }
            ensureFitInBounds();
            hasDepth = false;
            dirty = true;
            return true;
        }

        int endHit = hitAtom(dragCurX, dragCurY);
        pushUndo();
        if (endHit >= 0 && endHit != sIdx) {
            addOrUpgradeBond(sIdx, endHit, order);
        } else {
            int newId = atoms.size();
            atoms.add(new DrawAtom(dragCurX, dragCurY, activeElement, false, 0));
            bonds.add(new DrawBond(sIdx, newId, order));
        }
        ensureFitInBounds();
        hasDepth = false;
        dirty = true;
        return true;
    }

    /** 鼠标滚轮围绕光标位置等比缩放画板中的分子结构（严格保持全部键角与纵横比） */
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (!isInside(mx, my) || atoms.isEmpty() || Math.abs(delta) < 1e-6) return false;
        float curLen = effectiveBondLen();
        float factor = delta > 0 ? 1.12f : (1.0f / 1.12f);
        float targetLen = Math.max(MIN_BOND_LEN, Math.min(MAX_BOND_LEN, curLen * factor));
        float realFactor = targetLen / Math.max(0.001f, curLen);
        if (Math.abs(realFactor - 1.0f) < 1e-4f) return true;
        float px = (float) mx;
        float py = (float) my;
        for (DrawAtom a : atoms) {
            a.x = px + (a.x - px) * realFactor;
            a.y = py + (a.y - py) * realFactor;
        }
        if (realFactor < 1.0f) {
            ensureFitInBounds();
        }
        return true;
    }

    private void addOrUpgradeBond(int u, int v, int order) {
        DrawBond existing = findBond(u, v);
        if (existing != null) {
            existing.order = (existing.order == 4) ? 1 : ((existing.order % 3) + 1);
            sanitizeAromaticState();
        } else {
            bonds.add(new DrawBond(u, v, order));
        }
    }

    private void removeAtom(int idx) {
        atoms.remove(idx);
        Iterator<DrawBond> it = bonds.iterator();
        while (it.hasNext()) {
            DrawBond b = it.next();
            if (b.a == idx || b.b == idx) {
                it.remove();
            } else {
                if (b.a > idx) b.a--;
                if (b.b > idx) b.b--;
            }
        }
        sanitizeAromaticState();
    }

    /** 清理被编辑破坏后的孤立芳香原子与 order=4 键，避免导出非法 SMILES */
    private void sanitizeAromaticState() {
        int n = atoms.size();
        if (n == 0) return;
        List<List<Integer>> aromAdj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) aromAdj.add(new ArrayList<>());
        for (DrawBond b : bonds) {
            if (b.order == 4 && b.a >= 0 && b.a < n && b.b >= 0 && b.b < n) {
                aromAdj.get(b.a).add(b.b);
                aromAdj.get(b.b).add(b.a);
            }
        }
        List<int[]> cycles = findCanvasCycles(aromAdj, n, 5, 6);
        Set<Long> validEdges = new HashSet<>();
        Set<Integer> validAtoms = new HashSet<>();
        for (int[] cycle : cycles) {
            int m = cycle.length;
            Set<Integer> inCycle = new HashSet<>(m * 2);
            for (int idx : cycle) inCycle.add(idx);
            boolean valid = true;
            for (int idx : cycle) {
                DrawAtom a = atoms.get(idx);
                boolean okAtom = (m == 6)
                        ? (("C".equals(a.symbol) && a.charge == 0)
                            || ("N".equals(a.symbol) && (a.charge == 0 || a.charge == 1))
                            || ("O".equals(a.symbol) && a.charge == 1))
                        : (("C".equals(a.symbol) && (a.charge == 0 || a.charge == -1))
                            || ("N".equals(a.symbol) && (a.charge == 0 || a.charge == 1))
                            || ("O".equals(a.symbol) && a.charge == 0)
                            || ("S".equals(a.symbol) && a.charge == 0));
                if (!okAtom) {
                    valid = false;
                    break;
                }
                for (DrawBond b : bonds) {
                    if (b.a == idx || b.b == idx) {
                        int other = b.a == idx ? b.b : b.a;
                        if (!inCycle.contains(other) && (b.order == 2 || b.order == 3)) {
                            valid = false;
                            break;
                        }
                    }
                }
                if (!valid) break;
            }
            if (valid) {
                for (int i = 0; i < m; i++) {
                    validAtoms.add(cycle[i]);
                    validEdges.add(canvasEdgeKey(cycle[i], cycle[(i + 1) % m]));
                }
            }
        }
        for (DrawBond b : bonds) {
            if (b.order == 4 && !validEdges.contains(canvasEdgeKey(b.a, b.b))) {
                b.order = 1;
            }
        }
        for (int i = 0; i < n; i++) {
            atoms.get(i).aromatic = validAtoms.contains(i);
        }
    }

    private void placeRingAt(float cx, float cy, int n, boolean benzene) {
        placeRingAt(cx, cy, n, benzene, -Math.PI * 0.5);
    }

    private void placeRingAt(float cx, float cy, int n, boolean benzene, double startAngle) {
        float bondLen = effectiveBondLen();
        float r = (float) (bondLen / (2.0 * Math.sin(Math.PI / n)));
        int base = atoms.size();
        for (int i = 0; i < n; i++) {
            double ang = startAngle + (2.0 * Math.PI * i) / n;
            atoms.add(new DrawAtom(
                    cx + (float) Math.cos(ang) * r,
                    cy + (float) Math.sin(ang) * r,
                    "C", false, 0));
        }
        for (int i = 0; i < n; i++) {
            int ord = benzene ? ((i % 2 == 0) ? 2 : 1) : 1;
            bonds.add(new DrawBond(base + i, base + ((i + 1) % n), ord));
        }
        ensureFitInBounds();
    }

    private void attachRingToAtom(int anchorIdx, int n, boolean benzene) {
        attachRingToAtom(anchorIdx, n, benzene, findMostOpenAngle(anchorIdx, 1));
    }

    private void attachRingToAtom(int anchorIdx, int n, boolean benzene, double dir) {
        DrawAtom anc = atoms.get(anchorIdx);
        float bondLen = effectiveBondLen();
        float r = (float) (bondLen / (2.0 * Math.sin(Math.PI / n)));
        float cx = anc.x + (float) Math.cos(dir) * (bondLen + r);
        float cy = anc.y + (float) Math.sin(dir) * (bondLen + r);
        int base = atoms.size();
        double startAng = dir + Math.PI;
        for (int i = 0; i < n; i++) {
            double ang = startAng + (2.0 * Math.PI * i) / n;
            atoms.add(new DrawAtom(
                    cx + (float) Math.cos(ang) * r,
                    cy + (float) Math.sin(ang) * r,
                    "C", false, 0));
        }
        for (int i = 0; i < n; i++) {
            int ord = benzene ? ((i % 2 == 0) ? 2 : 1) : 1;
            bonds.add(new DrawBond(base + i, base + ((i + 1) % n), ord));
        }
        bonds.add(new DrawBond(anchorIdx, base, 1));
        ensureFitInBounds();
    }

    private void fuseRingOnBond(int bondIdx, int n, boolean benzene) {
        DrawBond b = bonds.get(bondIdx);
        DrawAtom a = atoms.get(b.a);
        DrawAtom c = atoms.get(b.b);
        float dx = c.x - a.x;
        float dy = c.y - a.y;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1.0f) return;
        float mx = (a.x + c.x) * 0.5f;
        float my = (a.y + c.y) * 0.5f;
        float nx = -dy / len;
        float ny = dx / len;
        // 选择远离已有原子的外法线一侧
        float scorePos = 0f, scoreNeg = 0f;
        for (int i = 0; i < atoms.size(); i++) {
            if (i == b.a || i == b.b) continue;
            DrawAtom o = atoms.get(i);
            float proj = (o.x - mx) * nx + (o.y - my) * ny;
            if (proj > 0) scorePos += 1f;
            else scoreNeg += 1f;
        }
        if (scorePos > scoreNeg) {
            nx = -nx;
            ny = -ny;
        }

        double apothem = len / (2.0 * Math.tan(Math.PI / n));
        float cx = mx + nx * (float) apothem;
        float cy = my + ny * (float) apothem;
        double angA = Math.atan2(a.y - cy, a.x - cx);
        double angC = Math.atan2(c.y - cy, c.x - cx);
        double diff = angC - angA;
        while (diff > Math.PI) diff -= 2 * Math.PI;
        while (diff < -Math.PI) diff += 2 * Math.PI;
        double step = (diff >= 0 ? -1.0 : 1.0) * (2.0 * Math.PI / n);
        float rad = (float) Math.hypot(a.x - cx, a.y - cy);

        int prev = b.a;
        for (int k = 1; k <= n - 2; k++) {
            double ang = angA + step * k;
            float px = cx + (float) Math.cos(ang) * rad;
            float py = cy + (float) Math.sin(ang) * rad;
            int id = atoms.size();
            atoms.add(new DrawAtom(px, py, "C", false, 0));
            int ord = benzene ? ((k % 2 == 1) ? 1 : 2) : 1;
            bonds.add(new DrawBond(prev, id, ord));
            prev = id;
        }
        int lastOrd = benzene ? (((n - 1) % 2 == 1) ? 1 : 2) : 1;
        bonds.add(new DrawBond(prev, b.b, lastOrd));
        ensureFitInBounds();
    }

    private double findMostOpenAngle(int atomIdx, int newBondOrder) {
        DrawAtom a = atoms.get(atomIdx);
        List<Double> usedAngles = new ArrayList<>();
        List<Integer> usedNeighbors = new ArrayList<>();
        List<Integer> usedOrders = new ArrayList<>();
        for (DrawBond b : bonds) {
            if (b.a == atomIdx || b.b == atomIdx) {
                int o = b.a == atomIdx ? b.b : b.a;
                DrawAtom oa = atoms.get(o);
                usedAngles.add(Math.atan2(oa.y - a.y, oa.x - a.x));
                usedNeighbors.add(o);
                usedOrders.add(b.order);
            }
        }
        if (usedAngles.isEmpty()) return -Math.PI / 6.0;
        if (usedAngles.size() == 1) {
            int oldOrder = usedOrders.get(0);
            int pIdx = usedNeighbors.get(0);
            boolean isSpLinear = ((oldOrder == 3 && newBondOrder == 1)
                    || (oldOrder == 1 && newBondOrder == 3)
                    || (oldOrder == 2 && newBondOrder == 2
                        && (("C".equals(a.symbol) && a.charge == 0) || ("N".equals(a.symbol) && a.charge >= 0))));
            if (isSpLinear) {
                return usedAngles.get(0) + Math.PI; // 精确 180° 直线延伸
            }
            // 若父节点已有其他键，交替反式 120° 锯齿延伸
            DrawAtom pAtom = atoms.get(pIdx);
            for (DrawBond pb : bonds) {
                if ((pb.a == pIdx || pb.b == pIdx) && pb.a != atomIdx && pb.b != atomIdx) {
                    int gpIdx = (pb.a == pIdx) ? pb.b : pb.a;
                    DrawAtom gp = atoms.get(gpIdx);
                    double cross = (pAtom.x - gp.x) * (a.y - pAtom.y) - (pAtom.y - gp.y) * (a.x - pAtom.x);
                    if (Math.abs(cross) > 1e-3) {
                        double inAng = Math.atan2(a.y - pAtom.y, a.x - pAtom.x);
                        return inAng + (cross > 0 ? -Math.PI / 3.0 : Math.PI / 3.0);
                    }
                    break;
                }
            }
            return usedAngles.get(0) + (2.0 * Math.PI / 3.0);
        }

        double bestAngle = 0.0;
        double bestMinGap = -1.0;
        for (int k = 0; k < 72; k++) {
            double cand = (2.0 * Math.PI * k) / 72.0 - Math.PI;
            double minGap = Math.PI;
            for (double ua : usedAngles) {
                double g = Math.abs(cand - ua);
                while (g > Math.PI) g = Math.abs(g - 2.0 * Math.PI);
                if (g < minGap) minGap = g;
            }
            if (minGap > bestMinGap) {
                bestMinGap = minGap;
                bestAngle = cand;
            }
        }
        return bestAngle;
    }

    /**
     * 平滑自由旋转 + 温和化学键角磁吸：
     * - freeMode (Shift/Alt)：纯自由 360° 连续角度，零磁吸
     * - gridMode (Ctrl)：吸附至最近 15° 网格
     * - 默认：优先在 ±4.5° 内温和磁吸相对化学标准角（180°/±120°/±90°/±60°），其次全局 30° 倍数；其余区间完全跟随鼠标连续平滑旋转
     * 返回 [finalAngleRad, snappedFlag(1/0), displayDeg]
     */
    private double[] resolveSmoothAngle(int anchorAtomIdx, double rawAngle, boolean freeMode, boolean gridMode) {
        double chosen = rawAngle;
        boolean snapped = false;
        if (freeMode) {
            chosen = rawAngle;
        } else if (gridMode) {
            chosen = Math.round(rawAngle / (Math.PI / 12.0)) * (Math.PI / 12.0);
            snapped = true;
        } else {
            double snapTol = Math.toRadians(4.5);
            double bestChemAngle = rawAngle;
            double bestChemDiff = Double.POSITIVE_INFINITY;
            if (anchorAtomIdx >= 0 && anchorAtomIdx < atoms.size()) {
                DrawAtom a = atoms.get(anchorAtomIdx);
                double[] relDegs = {180.0, 120.0, -120.0, 90.0, -90.0, 60.0, -60.0};
                for (DrawBond b : bonds) {
                    if (b.a != anchorAtomIdx && b.b != anchorAtomIdx) continue;
                    int o = b.a == anchorAtomIdx ? b.b : b.a;
                    DrawAtom oa = atoms.get(o);
                    double ua = Math.atan2(oa.y - a.y, oa.x - a.x);
                    for (double rd : relDegs) {
                        double cand = ua + Math.toRadians(rd);
                        double diff = angularDiffAbs(rawAngle, cand);
                        if (diff < bestChemDiff) {
                            bestChemDiff = diff;
                            bestChemAngle = cand;
                        }
                    }
                }
            }
            if (bestChemDiff <= snapTol) {
                chosen = bestChemAngle;
                snapped = true;
            } else {
                double gridCand = Math.round(rawAngle / (Math.PI / 6.0)) * (Math.PI / 6.0);
                if (angularDiffAbs(rawAngle, gridCand) <= snapTol) {
                    chosen = gridCand;
                    snapped = true;
                }
            }
        }
        double deg = computeDisplayAngleDeg(anchorAtomIdx, chosen);
        return new double[]{chosen, snapped ? 1.0 : 0.0, deg};
    }

    private double computeDisplayAngleDeg(int anchorAtomIdx, double angleRad) {
        if (anchorAtomIdx >= 0 && anchorAtomIdx < atoms.size()) {
            DrawAtom a = atoms.get(anchorAtomIdx);
            double minRel = Double.POSITIVE_INFINITY;
            for (DrawBond b : bonds) {
                if (b.a != anchorAtomIdx && b.b != anchorAtomIdx) continue;
                int o = b.a == anchorAtomIdx ? b.b : b.a;
                DrawAtom oa = atoms.get(o);
                double ua = Math.atan2(oa.y - a.y, oa.x - a.x);
                double diff = angularDiffAbs(angleRad, ua);
                if (diff < minRel) minRel = diff;
            }
            if (minRel < Double.POSITIVE_INFINITY) {
                return Math.round(Math.toDegrees(minRel));
            }
        }
        double deg = Math.toDegrees(angleRad);
        while (deg < 0.0) deg += 360.0;
        while (deg >= 360.0) deg -= 360.0;
        return Math.round(deg);
    }

    private static double angularDiffAbs(double a, double b) {
        double d = Math.abs(a - b) % (2.0 * Math.PI);
        return d > Math.PI ? (2.0 * Math.PI - d) : d;
    }

    private int hitAtom(float mx, float my) {
        int best = -1;
        float curLen = effectiveBondLen();
        float bestD = Math.min(ATOM_HIT_R, Math.max(4.5f, curLen * 0.40f));
        for (int i = 0; i < atoms.size(); i++) {
            DrawAtom a = atoms.get(i);
            float d = (float) Math.hypot(mx - a.x, my - a.y);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private int hitBond(float mx, float my) {
        int best = -1;
        float curLen = effectiveBondLen();
        float bestD = Math.min(BOND_HIT_DIST, Math.max(3.0f, curLen * 0.26f));
        for (int i = 0; i < bonds.size(); i++) {
            DrawBond b = bonds.get(i);
            DrawAtom a = atoms.get(b.a);
            DrawAtom c = atoms.get(b.b);
            float d = distPointToSegment(mx, my, a.x, a.y, c.x, c.y);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private static float distPointToSegment(float px, float py, float x1, float y1, float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1;
        float l2 = dx * dx + dy * dy;
        if (l2 < 1e-4f) return (float) Math.hypot(px - x1, py - y1);
        float t = Math.max(0f, Math.min(1f, ((px - x1) * dx + (py - y1) * dy) / l2));
        return (float) Math.hypot(px - (x1 + t * dx), py - (y1 + t * dy));
    }

    @Nullable
    private DrawBond findBond(int u, int v) {
        for (DrawBond b : bonds) {
            if ((b.a == u && b.b == v) || (b.a == v && b.b == u)) return b;
        }
        return null;
    }

    /** 当前结构的中位等效键长（限制在 [7.5, DEFAULT_BOND_LEN]，确保缩小后继续加环/加键与现有比例一致） */
    public float effectiveBondLen() {
        if (bonds.isEmpty()) return DEFAULT_BOND_LEN;
        float[] lens = new float[bonds.size()];
        int cnt = 0;
        for (DrawBond b : bonds) {
            if (b.a < 0 || b.a >= atoms.size() || b.b < 0 || b.b >= atoms.size()) continue;
            DrawAtom a = atoms.get(b.a);
            DrawAtom c = atoms.get(b.b);
            float d = (float) Math.hypot(c.x - a.x, c.y - a.y);
            if (d > 0.5f) lens[cnt++] = d;
        }
        if (cnt == 0) return DEFAULT_BOND_LEN;
        Arrays.sort(lens, 0, cnt);
        float median = (cnt % 2 == 1) ? lens[cnt / 2] : (lens[cnt / 2 - 1] + lens[cnt / 2]) * 0.5f;
        return Math.max(7.5f, Math.min(DEFAULT_BOND_LEN, median));
    }

    /** 刚性整体平移全部原子 */
    public void translateAll(float dx, float dy) {
        if (Math.abs(dx) < 1e-4f && Math.abs(dy) < 1e-4f) return;
        for (DrawAtom a : atoms) {
            a.x += dx;
            a.y += dy;
        }
    }

    /** 整体刚性平移或等比缩放以适配画板安全边界，杜绝单顶点 clamp 造成的键角与环畸变 */
    public void ensureFitInBounds() {
        if (atoms.isEmpty() || w <= FIT_PADDING * 2 + 4 || h <= FIT_PADDING * 2 + 4) return;
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (DrawAtom a : atoms) {
            if (a.x < minX) minX = a.x;
            if (a.x > maxX) maxX = a.x;
            if (a.y < minY) minY = a.y;
            if (a.y > maxY) maxY = a.y;
        }
        float left = x + FIT_PADDING;
        float right = x + w - FIT_PADDING;
        float top = y + FIT_PADDING;
        float bottom = y + h - FIT_PADDING;
        if (minX >= left && maxX <= right && minY >= top && maxY <= bottom) return;

        float availW = Math.max(12.0f, right - left);
        float availH = Math.max(12.0f, bottom - top);
        float spanX = maxX - minX;
        float spanY = maxY - minY;

        if (spanX <= availW && spanY <= availH) {
            // 仅需整体刚性平移，零角度/键长变化
            float dx = 0f, dy = 0f;
            if (minX < left) dx = left - minX;
            else if (maxX > right) dx = right - maxX;
            if (minY < top) dy = top - minY;
            else if (maxY > bottom) dy = bottom - maxY;
            translateAll(dx, dy);
        } else {
            // 结构超出可视尺寸：严格各向同性等比缩放并居中
            float scale = Math.min(availW / Math.max(0.001f, spanX), availH / Math.max(0.001f, spanY));
            float midX = (minX + maxX) * 0.5f;
            float midY = (minY + maxY) * 0.5f;
            float cx = (left + right) * 0.5f;
            float cy = (top + bottom) * 0.5f;
            for (DrawAtom a : atoms) {
                a.x = cx + (a.x - midX) * scale;
                a.y = cy + (a.y - midY) * scale;
            }
        }
    }

    private static boolean isRingTool(Tool t) {
        return t == Tool.RING_BENZENE || t == Tool.RING_6 || t == Tool.RING_5 || t == Tool.RING_3;
    }

    private static int ringToolSize(Tool t) {
        return switch (t) {
            case RING_3 -> 3;
            case RING_5 -> 5;
            default -> 6;
        };
    }

    private static int toolBondOrder(Tool t) {
        return switch (t) {
            case BOND_2 -> 2;
            case BOND_3 -> 3;
            default -> 1;
        };
    }

    public void render(GuiGraphics g, Font font) {
        ensureMetrics();

        // 背景与网格点
        g.fill(x, y, x + w, y + h, 0xFF0A1420);
        g.renderOutline(x, y, w, h, 0xFF2B4664);

        for (int gx = x + 14; gx < x + w - 6; gx += 18) {
            for (int gy = y + 14; gy < y + h - 6; gy += 18) {
                g.fill(gx, gy, gx + 1, gy + 1, 0xFF17273B);
            }
        }

        if (atoms.isEmpty() && !draggingRing) {
            String hint1 = "单击放原子/环 · 拖拽自由旋转";
            String hint2 = "Shift纯自由 · Ctrl 15° · 右键擦";
            g.drawCenteredString(font, hint1, x + w / 2, y + h / 2 - 8, 0xFF4B6684);
            g.drawCenteredString(font, hint2, x + w / 2, y + h / 2 + 4, 0xFF3E5670);
            return;
        }

        g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);

        // 1. 矢量化学键渲染
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        Matrix4f mat = g.pose().last().pose();
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        // 预计算 5/6 元芳香环内切圆与 3..8 元环内双键质心偏移
        int atomCount = atoms.size();
        List<List<Integer>> allAdj = new ArrayList<>(atomCount);
        List<List<Integer>> aromAdj = new ArrayList<>(atomCount);
        for (int i = 0; i < atomCount; i++) {
            allAdj.add(new ArrayList<>());
            aromAdj.add(new ArrayList<>());
        }
        for (DrawBond b : bonds) {
            allAdj.get(b.a).add(b.b);
            allAdj.get(b.b).add(b.a);
            if (b.order == 4) {
                aromAdj.get(b.a).add(b.b);
                aromAdj.get(b.b).add(b.a);
            }
        }
        List<int[]> aromCycles = findCanvasCycles(aromAdj, atomCount, 5, 6);
        Set<Long> aromRingEdges = new HashSet<>();
        List<float[]> aromCircles = new ArrayList<>();
        for (int[] cycle : aromCycles) {
            int m = cycle.length;
            float rcx = 0f, rcy = 0f;
            for (int idx : cycle) { rcx += atoms.get(idx).x; rcy += atoms.get(idx).y; }
            rcx /= m;
            rcy /= m;
            float ax = 0f, ay = 0f, bx = 0f, by = 0f;
            for (int i = 0; i < m; i++) {
                int u = cycle[i], v = cycle[(i + 1) % m];
                aromRingEdges.add(canvasEdgeKey(u, v));
                double th = (2.0 * Math.PI * i) / m;
                float c = (float) Math.cos(th), s = (float) Math.sin(th);
                float ddx = atoms.get(u).x - rcx, ddy = atoms.get(u).y - rcy;
                ax += ddx * c; ay += ddy * c;
                bx += ddx * s; by += ddy * s;
            }
            float inner = (float) Math.cos(Math.PI / m) * 0.64f * (2.0f / m);
            aromCircles.add(new float[]{rcx, rcy, ax * inner, ay * inner, bx * inner, by * inner});
        }
        List<int[]> genCycles = findCanvasCycles(allAdj, atomCount, 3, 8);
        genCycles.sort((c1, c2) -> Integer.compare(c1.length, c2.length));
        Map<Long, float[]> edgeToRingCenter = new HashMap<>();
        for (int[] cycle : genCycles) {
            float rcx = 0f, rcy = 0f;
            for (int idx : cycle) { rcx += atoms.get(idx).x; rcy += atoms.get(idx).y; }
            rcx /= cycle.length;
            rcy /= cycle.length;
            for (int i = 0; i < cycle.length; i++) {
                edgeToRingCenter.putIfAbsent(canvasEdgeKey(cycle[i], cycle[(i + 1) % cycle.length]), new float[]{rcx, rcy});
            }
        }

        int nb = bonds.size();
        List<float[]>[] depthGaps = null;
        Integer[] bondOrderIdx = new Integer[nb];
        for (int i = 0; i < nb; i++) bondOrderIdx[i] = i;
        if (hasDepth && nb >= 2) {
            float[] sxArr = new float[atomCount];
            float[] syArr = new float[atomCount];
            float[] azArr = new float[atomCount];
            for (int i = 0; i < atomCount; i++) {
                sxArr[i] = atoms.get(i).x;
                syArr[i] = atoms.get(i).y;
                azArr[i] = atoms.get(i).z;
            }
            int[] baArr = new int[nb];
            int[] bbArr = new int[nb];
            for (int i = 0; i < nb; i++) {
                baArr[i] = bonds.get(i).a;
                bbArr[i] = bonds.get(i).b;
            }
            depthGaps = Molecule2DRenderer.computeDepthGaps(sxArr, syArr, azArr, baArr, bbArr, 3.2f);
            Arrays.sort(bondOrderIdx, Comparator.comparingDouble(idx ->
                    (azArr[baArr[idx]] + azArr[bbArr[idx]]) * 0.5));
        }

        for (int oi = 0; oi < nb; oi++) {
            int i = bondOrderIdx[oi];
            DrawBond b = bonds.get(i);
            DrawAtom a = atoms.get(b.a);
            DrawAtom c = atoms.get(b.b);
            boolean isHover = (i == hoverBond);
            int baseA = isHover ? 0x5CE1FF : ("C".equals(a.symbol) ? 0xCFDCEB : elementColor(a.symbol));
            int baseB = isHover ? 0x5CE1FF : ("C".equals(c.symbol) ? 0xCFDCEB : elementColor(c.symbol));
            float zAvg = (a.z + c.z) * 0.5f;
            int colA = (hasDepth && !isHover) ? Molecule2DRenderer.shadeColor(baseA, ("C".equals(a.symbol) ? 0.72f : 0.78f) + ("C".equals(a.symbol) ? 0.28f : 0.22f) * zAvg) : baseA;
            int colB = (hasDepth && !isHover) ? Molecule2DRenderer.shadeColor(baseB, ("C".equals(c.symbol) ? 0.72f : 0.78f) + ("C".equals(c.symbol) ? 0.28f : 0.22f) * zAvg) : baseB;

            float dx = c.x - a.x, dy = c.y - a.y;
            float len = (float) Math.hypot(dx, dy);
            if (len < 1f) continue;
            float ux = dx / len, uy = dy / len;
            float nx = -uy, ny = ux;
            boolean showA = shouldShowAtomLabel(b.a);
            boolean showB = shouldShowAtomLabel(b.b);
            float trimA = 0f;
            float trimB = 0f;
            if (showA) {
                int lenA = buildAtomDisplayLabel(b.a).length();
                trimA = (lenA >= 3) ? Math.min(7.5f, len * 0.35f)
                        : ((lenA >= 2) ? Math.min(6.0f, len * 0.31f) : Math.min(5.0f, len * 0.27f));
            }
            if (showB) {
                int lenB = buildAtomDisplayLabel(b.b).length();
                trimB = (lenB >= 3) ? Math.min(7.5f, len * 0.35f)
                        : ((lenB >= 2) ? Math.min(6.0f, len * 0.31f) : Math.min(5.0f, len * 0.27f));
            }
            if (trimA + trimB > len * 0.62f) {
                float s = (len * 0.62f) / (trimA + trimB);
                trimA *= s;
                trimB *= s;
            }
            float tStart = trimA / len;
            float tEnd = 1.0f - trimB / len;
            float lw = isHover ? 2.0f : 1.35f;
            long eKey = canvasEdgeKey(b.a, b.b);
            List<float[]> bGaps = depthGaps != null ? depthGaps[i] : null;

            if (b.order == 2) {
                float[] rCenter = edgeToRingCenter.get(eKey);
                if (rCenter != null) {
                    float toCx = rCenter[0] - (a.x + c.x) * 0.5f;
                    float toCy = rCenter[1] - (a.y + c.y) * 0.5f;
                    float sign = (toCx * nx + toCy * ny >= 0f) ? 1f : -1f;
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, 0f, 0f, tStart, tEnd, bGaps, lw, colA, colB);
                    float baseInset = Math.min(2.6f, len * 0.14f);
                    float innerTrimA = Math.max(trimA, baseInset);
                    float innerTrimB = Math.max(trimB, baseInset);
                    if (innerTrimA + innerTrimB > len * 0.68f) {
                        float s = (len * 0.68f) / (innerTrimA + innerTrimB);
                        innerTrimA *= s;
                        innerTrimB *= s;
                    }
                    float off = Math.max(2.1f, Math.min(3.1f, len * 0.16f));
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y,
                            nx * sign * off, ny * sign * off, innerTrimA / len, 1.0f - innerTrimB / len, bGaps, lw * 0.9f, colA, colB);
                } else {
                    float off = Math.max(1.25f, Math.min(2.2f, len * 0.105f));
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, nx * off, ny * off, tStart, tEnd, bGaps, lw * 0.9f, colA, colB);
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, -nx * off, -ny * off, tStart, tEnd, bGaps, lw * 0.9f, colA, colB);
                }
            } else if (b.order == 3) {
                float off = Math.max(1.75f, Math.min(2.8f, len * 0.135f));
                Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, 0f, 0f, tStart, tEnd, bGaps, lw * 0.85f, colA, colB);
                Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, nx * off, ny * off, tStart, tEnd, bGaps, lw * 0.82f, colA, colB);
                Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, -nx * off, -ny * off, tStart, tEnd, bGaps, lw * 0.82f, colA, colB);
            } else if (b.order == 4) {
                if (aromRingEdges.contains(eKey)) {
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, 0f, 0f, tStart, tEnd, bGaps, lw, colA, colB);
                } else {
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, 0f, 0f, tStart, tEnd, bGaps, lw, colA, colB);
                    float off = Math.max(1.3f, Math.min(2.2f, len * 0.105f));
                    int aromCol = (hasDepth && !isHover) ? Molecule2DRenderer.shadeColor(0x8CC4EC, 0.72f + 0.28f * zAvg) : 0x8CC4EC;
                    Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, nx * off, ny * off, tStart, tEnd, bGaps, 0.75f, aromCol, aromCol);
                }
            } else {
                Molecule2DRenderer.addGappedSplitLine(buf, mat, a.x, a.y, c.x, c.y, 0f, 0f, tStart, tEnd, bGaps, lw, colA, colB);
            }
        }

        // 绘制 5/6 元芳香环内切共轭圆环 / 3D 透视椭圆（与 Molecule2DRenderer 统一）
        for (float[] ac : aromCircles) {
            float maxR = (float) Math.max(Math.hypot(ac[2], ac[3]), Math.hypot(ac[4], ac[5]));
            if (maxR >= 2.2f) {
                Molecule2DRenderer.addEllipseOutline(buf, mat, ac[0], ac[1], ac[2], ac[3], ac[4], ac[5], 1.1f, 0x8CC4EC, 24);
            }
        }

        // 拖拽画键预览线（吸附标准化学角呈亮青绿，自由连续角呈亮青）
        if (draggingFromAtom && dragStartAtom >= 0 && dragStartAtom < atoms.size()) {
            DrawAtom s = atoms.get(dragStartAtom);
            int previewCol = dragAngleSnapped ? 0x5CE6A0 : 0x5CE1FF;
            addQuadLine(buf, mat, s.x, s.y, dragCurX, dragCurY, 1.45f, previewCol, 210);
        }

        // 拖拽环模板预览轮廓（支持 360° 自由旋转落环）
        if (draggingRing && isRingTool(activeTool)) {
            int n = ringToolSize(activeTool);
            float bondLen = effectiveBondLen();
            float r = (float) (bondLen / (2.0 * Math.sin(Math.PI / n)));
            int previewCol = ringAngleSnapped ? 0x5CE6A0 : 0x5CE1FF;
            float cx, cy, startAng;
            if (ringAnchorAtom >= 0 && ringAnchorAtom < atoms.size()) {
                DrawAtom anc = atoms.get(ringAnchorAtom);
                cx = anc.x + (float) Math.cos(ringPreviewAngle) * (bondLen + r);
                cy = anc.y + (float) Math.sin(ringPreviewAngle) * (bondLen + r);
                startAng = (float) (ringPreviewAngle + Math.PI);
                float bx = cx + (float) Math.cos(startAng) * r;
                float by = cy + (float) Math.sin(startAng) * r;
                addQuadLine(buf, mat, anc.x, anc.y, bx, by, 1.35f, previewCol, 195);
            } else {
                cx = ringOriginX;
                cy = ringOriginY;
                startAng = (float) ringPreviewAngle;
            }
            for (int i = 0; i < n; i++) {
                double a0 = startAng + (2.0 * Math.PI * i) / n;
                double a1 = startAng + (2.0 * Math.PI * (i + 1)) / n;
                float x0 = cx + (float) Math.cos(a0) * r;
                float y0 = cy + (float) Math.sin(a0) * r;
                float x1 = cx + (float) Math.cos(a1) * r;
                float y1 = cy + (float) Math.sin(a1) * r;
                addQuadLine(buf, mat, x0, y0, x1, y1, 1.35f, previewCol, 185);
            }
            if (activeTool == Tool.RING_BENZENE) {
                addCircleOutline(buf, mat, cx, cy, r * 0.62f, 1.0f, previewCol, 20);
            }
        }

        // 悬停高亮圈与超价红圈
        for (int i = 0; i < atoms.size(); i++) {
            DrawAtom a = atoms.get(i);
            if (badValenceAtoms.contains(i)) {
                addCircleOutline(buf, mat, a.x, a.y, 7.2f, 1.4f, 0xFF4D4D, 16);
            }
            if (i == hoverAtom || i == dragStartAtom || (draggingRing && i == ringAnchorAtom)) {
                int hoverCol = (i == hoverAtom && activeTool == Tool.CHARGE_PLUS) ? 0xFF7B6B : 0x5CE1FF;
                addCircleOutline(buf, mat, a.x, a.y, 6.2f, 1.2f, hoverCol, 16);
            }
        }

        BufferUploader.drawWithShader(buf.end());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();

        // 2. 绘制杂原子标签（含隐式氢，字号随等效键长温和自适应）
        PoseStack pose = g.pose();
        float labelScale = Math.max(0.56f, Math.min(0.82f, 0.78f * (effectiveBondLen() / DEFAULT_BOND_LEN * 0.65f + 0.35f)));
        for (int i = 0; i < atoms.size(); i++) {
            if (!shouldShowAtomLabel(i)) continue;
            DrawAtom a = atoms.get(i);
            String label = buildAtomDisplayLabel(i);
            int lw = font.width(label);
            pose.pushPose();
            pose.translate(a.x, a.y, 0.0f);
            pose.scale(labelScale, labelScale, 1.0f);
            g.drawString(font, label, Math.round(-lw * 0.5f), Math.round(-font.lineHeight * 0.5f + 0.5f),
                    0xFF000000 | elementColor(a.symbol), true);
            pose.popPose();
        }

        // 3. 拖拽时绘制轻量角度读数提示
        if (draggingFromAtom && dragStartAtom >= 0 && dragStartAtom < atoms.size()) {
            String angText = ((int) Math.round(dragAngleDeg)) + "°";
            int angCol = dragAngleSnapped ? 0xFF5CE6A0 : 0xFF5CE1FF;
            float tx = Math.max(x + 4, Math.min(x + w - 26, dragCurX + 7));
            float ty = Math.max(y + 4, Math.min(y + h - 10, dragCurY - 8));
            pose.pushPose();
            pose.translate(tx, ty, 0.0f);
            pose.scale(0.72f, 0.72f, 1.0f);
            g.drawString(font, angText, 0, 0, angCol, true);
            pose.popPose();
        } else if (draggingRing) {
            String angText = ((int) Math.round(ringAngleDeg)) + "°";
            int angCol = ringAngleSnapped ? 0xFF5CE6A0 : 0xFF5CE1FF;
            float tx = Math.max(x + 4, Math.min(x + w - 26, ringOriginX + 7));
            float ty = Math.max(y + 4, Math.min(y + h - 10, ringOriginY - 12));
            pose.pushPose();
            pose.translate(tx, ty, 0.0f);
            pose.scale(0.72f, 0.72f, 1.0f);
            g.drawString(font, angText, 0, 0, angCol, true);
            pose.popPose();
        }

        // 4. 电荷工具激活时在左上角提示交互方式
        if (!atoms.isEmpty() && isChargeTool(activeTool)) {
            String tip = activeTool == Tool.CHARGE_PLUS
                    ? "§c正电荷(+) §7左键+1 · 右键归零"
                    : "§b负电荷(-) §7左键-1 · 右键归零";
            pose.pushPose();
            pose.translate(x + 4, y + 4, 0.0f);
            pose.scale(0.72f, 0.72f, 1.0f);
            g.drawString(font, tip, 0, 0, 0xFFFFFFFF, true);
            pose.popPose();
        }

        g.disableScissor();
    }

    private boolean shouldShowAtomLabel(int idx) {
        DrawAtom a = atoms.get(idx);
        if (!"C".equals(a.symbol)) return true;
        if (a.charge != 0) return true;
        if (atoms.size() <= 2) return true; // 双原子碳分子（如 C=C / C#C / CC）显式显示
        int deg = 0;
        int dblCnt = 0;
        for (DrawBond b : bonds) {
            if (b.a == idx || b.b == idx) {
                deg++;
                if (b.order == 2) dblCnt++;
            }
        }
        if (deg == 0) return true; // 孤立甲烷碳显示 CH4
        return deg == 2 && dblCnt == 2; // sp 累积双键中心 (=C=) 显式标 C，防止两段双键粘连
    }

    private String buildAtomDisplayLabel(int idx) {
        DrawAtom a = atoms.get(idx);
        double orderSum = 0.0;
        int deg = 0;
        int dblCnt = 0;
        for (DrawBond b : bonds) {
            if (b.a == idx || b.b == idx) {
                orderSum += (b.order == 4 ? 1.5 : b.order);
                deg++;
                if (b.order == 2) dblCnt++;
            }
        }
        if ("C".equals(a.symbol) && a.charge == 0 && deg == 2 && dblCnt == 2) {
            return "C";
        }
        int stdVal = PureJavaSmilesLayout.defaultValenceForCharge(a.symbol, a.charge);
        int hCount = Math.max(0, stdVal - (int) Math.ceil(orderSum - 1e-6));
        String chargeSup = MoleculeGraph2D.formatChargeSuperscript(a.charge);
        if (hCount <= 0) {
            return a.symbol + chargeSup;
        }
        if (deg == 0 && a.charge == 0 && hCount == 1
                && ("F".equals(a.symbol) || "Cl".equals(a.symbol) || "Br".equals(a.symbol) || "I".equals(a.symbol))) {
            return "H" + a.symbol;
        }
        return (hCount == 1 ? (a.symbol + "H") : (a.symbol + "H" + hCount)) + chargeSup;
    }

    private static long canvasEdgeKey(int u, int v) {
        int a = Math.min(u, v);
        int b = Math.max(u, v);
        return (((long) a) << 32) | (b & 0xFFFFFFFFL);
    }

    private static List<int[]> findCanvasCycles(List<List<Integer>> adj, int n, int minLen, int maxLen) {
        List<int[]> cycles = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] path = new int[maxLen];
        boolean[] visited = new boolean[n];
        for (int start = 0; start < n; start++) {
            if (adj.get(start).size() < 2) continue;
            Arrays.fill(visited, false);
            visited[start] = true;
            path[0] = start;
            dfsCanvasCycle(adj, start, start, 1, minLen, maxLen, path, visited, seen, cycles);
        }
        return cycles;
    }

    private static void dfsCanvasCycle(List<List<Integer>> adj, int start, int curr, int depth,
                                       int minLen, int maxLen, int[] path, boolean[] visited,
                                       Set<String> seen, List<int[]> out) {
        if (out.size() >= 24) return;
        for (int next : adj.get(curr)) {
            if (next == start && depth >= minLen) {
                int[] cycle = Arrays.copyOf(path, depth);
                int[] sorted = cycle.clone();
                Arrays.sort(sorted);
                if (seen.add(Arrays.toString(sorted))) out.add(cycle);
            } else if (depth < maxLen && next > start && !visited[next]) {
                visited[next] = true;
                path[depth] = next;
                dfsCanvasCycle(adj, start, next, depth + 1, minLen, maxLen, path, visited, seen, out);
                visited[next] = false;
            }
        }
    }

    public static int elementColor(String sym) {
        return switch (sym) {
            case "O" -> 0xFF6B6B;
            case "N" -> 0x6AA8FF;
            case "S" -> 0xF2D45C;
            case "P" -> 0xFFA24D;
            case "F" -> 0x7CE87C;
            case "Cl" -> 0x5CE67A;
            case "Br" -> 0xE67A52;
            case "I" -> 0xB882F5;
            case "B" -> 0xFFB8C4;
            case "Si" -> 0xC8A888;
            default -> 0xE4ECF5;
        };
    }

    private static void addSplitLine(BufferBuilder buf, Matrix4f mat,
                                     float x1, float y1, float x2, float y2,
                                     float width, int rgbA, int rgbB) {
        if (rgbA == rgbB) {
            addQuadLine(buf, mat, x1, y1, x2, y2, width, rgbA, 240);
            return;
        }
        float mx = (x1 + x2) * 0.5f, my = (y1 + y2) * 0.5f;
        addQuadLine(buf, mat, x1, y1, mx, my, width, rgbA, 240);
        addQuadLine(buf, mat, mx, my, x2, y2, width, rgbB, 240);
    }

    private static void addQuadLine(BufferBuilder buf, Matrix4f mat,
                                    float x1, float y1, float x2, float y2,
                                    float width, int rgb, int alpha) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.05f) return;
        float halfW = width * 0.5f;
        float px = (-dy / len) * halfW, py = (dx / len) * halfW;
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        buf.vertex(mat, x1 + px, y1 + py, 0f).color(r, g, b, alpha).endVertex();
        buf.vertex(mat, x1 - px, y1 - py, 0f).color(r, g, b, alpha).endVertex();
        buf.vertex(mat, x2 - px, y2 - py, 0f).color(r, g, b, alpha).endVertex();
        buf.vertex(mat, x2 + px, y2 + py, 0f).color(r, g, b, alpha).endVertex();
    }

    private static void addCircleOutline(BufferBuilder buf, Matrix4f mat,
                                         float cx, float cy, float radius,
                                         float width, int rgb, int segments) {
        float halfW = width * 0.5f;
        float rIn = Math.max(0.5f, radius - halfW);
        float rOut = radius + halfW;
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        double step = (Math.PI * 2.0) / segments;
        for (int i = 0; i < segments; i++) {
            double a0 = i * step, a1 = (i + 1) * step;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.vertex(mat, cx + c0 * rOut, cy + s0 * rOut, 0f).color(r, g, b, 210).endVertex();
            buf.vertex(mat, cx + c0 * rIn, cy + s0 * rIn, 0f).color(r, g, b, 210).endVertex();
            buf.vertex(mat, cx + c1 * rIn, cy + s1 * rIn, 0f).color(r, g, b, 210).endVertex();
            buf.vertex(mat, cx + c1 * rOut, cy + s1 * rOut, 0f).color(r, g, b, 210).endVertex();
        }
    }
}
