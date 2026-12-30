package com.yourmod.chemlab.core.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * PubChem PUG-REST 实时在线分子检索客户端（基于 JDK 17 内置 HttpClient，零额外依赖）：
 * - 按 SMILES 或英文名实时查询 PubChem CID、规范化 SMILES、分子式、精确分子量、XLogP、通用名
 * - 直接拉取 PubChem 官方 2D 构象 JSON 并转换为与 MoleculeGraph2D 完全兼容的 graph_2d 坐标
 */
public final class PubChemClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String BASE_URL = "https://pubchem.ncbi.nlm.nih.gov/rest/pug/compound";

    private static final String[] ELEMENT_SYMBOLS = {
            "", "H", "He", "Li", "Be", "B", "C", "N", "O", "F", "Ne",
            "Na", "Mg", "Al", "Si", "P", "S", "Cl", "Ar", "K", "Ca",
            "Sc", "Ti", "V", "Cr", "Mn", "Fe", "Co", "Ni", "Cu", "Zn",
            "Ga", "Ge", "As", "Se", "Br", "Kr", "Rb", "Sr", "Y", "Zr",
            "Nb", "Mo", "Tc", "Ru", "Rh", "Pd", "Ag", "Cd", "In", "Sn",
            "Sb", "Te", "I", "Xe", "Cs", "Ba"
    };

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private PubChemClient() {}

    /** 按 SMILES 或英文名实时从 PubChem 拉取完整 CompoundInfo（含权威 2D 键线式坐标） */
    public static Optional<CompoundInfo> fetchCompound(String query, boolean isSmiles,
                                                       @Nullable String preferredNameZh,
                                                       int timeoutMs) {
        if (query == null || query.isBlank()) return Optional.empty();
        try {
            String encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8).replace("+", "%20");
            String namespace = isSmiles ? "smiles" : "name";
            String propUrl = BASE_URL + "/" + namespace + "/" + encoded
                    + "/property/CanonicalSMILES,ConnectivitySMILES,MolecularFormula,MolecularWeight,XLogP,Title,IUPACName/JSON";

            JsonObject propJson = getJson(propUrl, timeoutMs);
            if (propJson == null || !propJson.has("PropertyTable")) return Optional.empty();
            JsonArray props = propJson.getAsJsonObject("PropertyTable").getAsJsonArray("Properties");
            if (props == null || props.isEmpty()) return Optional.empty();

            JsonObject p = props.get(0).getAsJsonObject();
            int cid = p.has("CID") ? p.get("CID").getAsInt() : -1;
            String smiles = firstString(p, "CanonicalSMILES", "ConnectivitySMILES", isSmiles ? query.trim() : null);
            if (smiles == null || smiles.isBlank()) return Optional.empty();

            String formula = firstString(p, "MolecularFormula", null, "");
            double mw = p.has("MolecularWeight") ? parseDoubleSafe(p.get("MolecularWeight"), 0.0) : 0.0;
            Double xlogP = p.has("XLogP") ? parseDoubleSafe(p.get("XLogP"), Double.NaN) : null;
            if (xlogP != null && !Double.isFinite(xlogP)) xlogP = null;
            String title = firstString(p, "Title", "IUPACName", smiles);

            // 以纯 Java 物性估算打底，再覆盖 PubChem 权威物性
            CompoundInfo est = PureJavaSmilesLayout.buildEstimatedCompound(smiles, null);
            double finalMw = mw > 0.1 ? mw : (est != null ? est.molarMass() : 100.0);
            double finalLogP = xlogP != null ? xlogP : (est != null ? est.logP() : 1.0);
            double bpK = est != null ? est.boilingPointK() : 373.15;
            double mpK = est != null ? est.meltingPointK() : 273.15;
            double density = est != null ? est.density() : 1.0;
            int colorRgb = est != null ? est.colorRgb() : 0xDDEEFF;
            String finalFormula = !formula.isBlank() ? formula : (est != null ? est.formula() : "");

            // 拉取 PubChem 官方 2D 原子坐标
            String graph2d = cid > 0 ? fetch2DGraphByCid(cid, timeoutMs) : null;
            if (graph2d == null && est != null) {
                graph2d = est.graph2d();
            }

            String displayName = (preferredNameZh != null && !preferredNameZh.isBlank())
                    ? preferredNameZh
                    : title;

            return Optional.of(new CompoundInfo(
                    smiles, displayName, finalFormula, finalMw, bpK, mpK, density, finalLogP, null, colorRgb, graph2d
            ));
        } catch (Exception e) {
            LOGGER.debug("[ChemLab] PubChem 查询 '{}' 失败: {}", query, e.getMessage());
            return Optional.empty();
        }
    }

    @Nullable
    private static String fetch2DGraphByCid(int cid, int timeoutMs) {
        try {
            String url = BASE_URL + "/cid/" + cid + "/JSON?record_type=2d";
            JsonObject root = getJson(url, timeoutMs);
            if (root == null || !root.has("PC_Compounds")) return null;
            JsonArray arr = root.getAsJsonArray("PC_Compounds");
            if (arr == null || arr.isEmpty()) return null;
            JsonObject comp = arr.get(0).getAsJsonObject();

            JsonObject atomsObj = comp.getAsJsonObject("atoms");
            JsonArray aids = atomsObj.getAsJsonArray("aid");
            JsonArray elems = atomsObj.getAsJsonArray("element");

            JsonArray coordsArr = comp.getAsJsonArray("coords");
            if (coordsArr == null || coordsArr.isEmpty()) return null;
            JsonObject firstCoords = coordsArr.get(0).getAsJsonObject();
            JsonArray coordAids = firstCoords.getAsJsonArray("aid");
            JsonArray conformers = firstCoords.getAsJsonArray("conformers");
            if (conformers == null || conformers.isEmpty()) return null;
            JsonObject conf = conformers.get(0).getAsJsonObject();
            JsonArray xs = conf.getAsJsonArray("x");
            JsonArray ys = conf.getAsJsonArray("y");

            Map<Integer, double[]> xyByAid = new HashMap<>();
            for (int i = 0; i < coordAids.size() && i < xs.size() && i < ys.size(); i++) {
                xyByAid.put(coordAids.get(i).getAsInt(), new double[]{xs.get(i).getAsDouble(), ys.get(i).getAsDouble()});
            }

            // 过滤掉显式氢原子（除非分子本身只有氢）
            int heavyCount = 0;
            for (int i = 0; i < elems.size(); i++) {
                if (elems.get(i).getAsInt() != 1) heavyCount++;
            }

            Map<Integer, Integer> aidToIdx = new HashMap<>();
            JsonArray outAtoms = new JsonArray();
            for (int i = 0; i < aids.size() && i < elems.size(); i++) {
                int aid = aids.get(i).getAsInt();
                int z = elems.get(i).getAsInt();
                if (heavyCount > 0 && z == 1) continue;
                double[] xy = xyByAid.get(aid);
                if (xy == null) continue;
                String sym = (z > 0 && z < ELEMENT_SYMBOLS.length) ? ELEMENT_SYMBOLS[z] : "C";
                int idx = outAtoms.size();
                aidToIdx.put(aid, idx);
                JsonArray item = new JsonArray();
                item.add(sym);
                item.add(Math.round(xy[0] * 100.0) / 100.0);
                item.add(Math.round(xy[1] * 100.0) / 100.0);
                outAtoms.add(item);
            }
            if (outAtoms.isEmpty()) return null;

            JsonArray outBonds = new JsonArray();
            if (comp.has("bonds")) {
                JsonObject bondsObj = comp.getAsJsonObject("bonds");
                JsonArray aid1 = bondsObj.getAsJsonArray("aid1");
                JsonArray aid2 = bondsObj.getAsJsonArray("aid2");
                JsonArray order = bondsObj.getAsJsonArray("order");
                for (int i = 0; i < aid1.size(); i++) {
                    Integer u = aidToIdx.get(aid1.get(i).getAsInt());
                    Integer v = aidToIdx.get(aid2.get(i).getAsInt());
                    if (u == null || v == null) continue;
                    int rawOrd = order.get(i).getAsInt();
                    int mapped = (rawOrd >= 1 && rawOrd <= 3) ? rawOrd : 1;
                    JsonArray item = new JsonArray();
                    item.add(u);
                    item.add(v);
                    item.add(mapped);
                    outBonds.add(item);
                }
            }

            JsonObject result = new JsonObject();
            result.add("a", outAtoms);
            result.add("b", outBonds);
            return result.toString();
        } catch (Exception e) {
            LOGGER.debug("[ChemLab] PubChem 2D 坐标解析失败 CID={}: {}", cid, e.getMessage());
            return null;
        }
    }

    @Nullable
    private static JsonObject getJson(String url, int timeoutMs) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Accept", "application/json")
                .header("User-Agent", "ChemLab-MC-Mod/0.1.0")
                .GET()
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
            return null;
        }
        JsonElement el = JsonParser.parseString(resp.body());
        return el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    @Nullable
    private static String firstString(JsonObject obj, String k1, @Nullable String k2, @Nullable String fallback) {
        if (obj.has(k1) && !obj.get(k1).isJsonNull()) {
            String s = obj.get(k1).getAsString();
            if (!s.isBlank()) return s;
        }
        if (k2 != null && obj.has(k2) && !obj.get(k2).isJsonNull()) {
            String s = obj.get(k2).getAsString();
            if (!s.isBlank()) return s;
        }
        return fallback;
    }

    private static double parseDoubleSafe(JsonElement el, double def) {
        try {
            if (el == null || el.isJsonNull()) return def;
            if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) return el.getAsDouble();
            return Double.parseDouble(el.getAsString());
        } catch (Exception ignored) {
            return def;
        }
    }
}
