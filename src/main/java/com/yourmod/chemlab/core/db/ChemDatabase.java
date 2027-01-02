package com.yourmod.chemlab.core.db;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.logging.LogUtils;
import com.yourmod.chemlab.core.model.AcidCatalysisRules;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.*;
import java.util.*;

/**
 * 极致轻量外置 SQLite 反应库：
 * - 数据库存放在 config/chemlab/reactions.db，不占堆内存
 * - 倒排索引 + HAVING COUNT 子集匹配，10万条反应查询 < 1ms
 * - 内置 512 条 LRU 缓存，支持运行时热写入实时生效
 */
public final class ChemDatabase {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new Gson();
    private static final Type MAP_TYPE = new TypeToken<Map<String, Double>>() {}.getType();
    private static final String BUNDLED_DB_RESOURCE = "/data/chemlab/reactions.db";

    private static final ChemDatabase INSTANCE = new ChemDatabase();

    private Connection connection;
    private final Map<String, Optional<CompoundInfo>> compoundCache = createLruCache(4096);
    private final Map<String, List<ReactionRecord>> reactionQueryCache = createLruCache(2048);
    private final Map<String, List<ReactionRecord>> reverseQueryCache = createLruCache(1024);

    private ChemDatabase() {}

    public static ChemDatabase getInstance() {
        return INSTANCE;
    }

    private static <K, V> Map<K, V> createLruCache(int maxSize) {
        return Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > maxSize;
            }
        });
    }

    public synchronized void open() {
        if (connection != null) return;
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("chemlab");
            Files.createDirectories(dir);
            Path dbPath = dir.resolve("reactions.db");

            if (!Files.exists(dbPath) || Files.size(dbPath) == 0L) {
                extractBundledDatabase(dbPath);
            }

            String url = "jdbc:sqlite:" + dbPath.toAbsolutePath();
            // 直接通过 Driver 实例建立连接，规避 Forge ModLauncher 类加载器隔离导致 DriverManager 找不到驱动的问题
            Driver driver = (Driver) Class.forName("org.sqlite.JDBC").getDeclaredConstructor().newInstance();
            connection = driver.connect(url, new Properties());
            if (connection == null) {
                connection = DriverManager.getConnection(url);
            }

            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode = WAL;");
                st.execute("PRAGMA synchronous = NORMAL;");
                st.execute("PRAGMA cache_size = -4096;");
                st.execute("PRAGMA temp_store = MEMORY;");
            }

            initSchema();
            upgradeLegacyBuiltinIfNeeded(dbPath);
            migrateReversibleHydrolysisIfNeeded();
            migrateGraph2dChargesIfNeeded();
            migrateInorganicMetalReagentsIfNeeded();
            seedDefaultsIfEmpty();
            LOGGER.info("[ChemLab] SQLite reaction database ready: {}", dbPath);
        } catch (IOException | ReflectiveOperationException | SQLException e) {
            LOGGER.error("[ChemLab] Failed to initialize SQLite database", e);
        }
    }

    public synchronized void close() {
        compoundCache.clear();
        reactionQueryCache.clear();
        reverseQueryCache.clear();
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                LOGGER.warn("[ChemLab] Error closing SQLite connection", e);
            } finally {
                connection = null;
            }
        }
    }

    /** 游戏内热重载：关闭并重新连接 config/chemlab/reactions.db */
    public synchronized void reload() {
        close();
        open();
    }

    /** 将 JAR 内置的完整 reactions.db 重新释放到 config/chemlab/reactions.db 并重载 */
    public synchronized boolean resetToBundledDatabase() {
        close();
        Path dbPath = getDatabasePath();
        boolean extracted = false;
        try {
            Files.createDirectories(dbPath.getParent());
            Files.deleteIfExists(dbPath.resolveSibling("reactions.db-wal"));
            Files.deleteIfExists(dbPath.resolveSibling("reactions.db-shm"));
            extracted = extractBundledDatabase(dbPath);
        } catch (IOException e) {
            LOGGER.error("[ChemLab] Failed to reset bundled reaction database", e);
        }
        open();
        return extracted;
    }

    private boolean extractBundledDatabase(Path targetPath) throws IOException {
        InputStream in = ChemDatabase.class.getResourceAsStream(BUNDLED_DB_RESOURCE);
        if (in == null) {
            ClassLoader cl = ChemDatabase.class.getClassLoader();
            if (cl != null) {
                in = cl.getResourceAsStream(BUNDLED_DB_RESOURCE.substring(1));
            }
        }
        if (in == null) {
            LOGGER.warn("[ChemLab] Bundled database resource {} not found, falling back to minimal seed", BUNDLED_DB_RESOURCE);
            return false;
        }

        try (InputStream stream = in) {
            Path tempPath = targetPath.resolveSibling("reactions.db.tmp");
            Files.copy(stream, tempPath, StandardCopyOption.REPLACE_EXISTING);
            Files.move(tempPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("[ChemLab] Extracted bundled reaction database to {}", targetPath);
            return true;
        }
    }

    public Path getDatabasePath() {
        return FMLPaths.CONFIGDIR.get().resolve("chemlab").resolve("reactions.db");
    }

    /** 返回当前数据库中的 [化合物总数, 反应总数] */
    public synchronized int[] getStats() {
        if (connection == null) return new int[]{0, 0};
        try (Statement st = connection.createStatement()) {
            int compounds = 0;
            int reactions = 0;
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM compounds")) {
                if (rs.next()) compounds = rs.getInt(1);
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM reactions")) {
                if (rs.next()) reactions = rs.getInt(1);
            }
            return new int[]{compounds, reactions};
        } catch (SQLException e) {
            return new int[]{0, 0};
        }
    }

    private void initSchema() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS compounds (
                    smiles TEXT PRIMARY KEY,
                    name_zh TEXT NOT NULL,
                    formula TEXT NOT NULL,
                    molar_mass REAL NOT NULL,
                    bp_k REAL NOT NULL,
                    mp_k REAL NOT NULL,
                    density REAL NOT NULL,
                    logp REAL NOT NULL,
                    pka REAL,
                    color_rgb INTEGER NOT NULL,
                    graph_2d TEXT
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS reactions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL,
                    reactant_count INTEGER NOT NULL,
                    reactants_json TEXT NOT NULL,
                    products_json TEXT NOT NULL,
                    catalyst TEXT,
                    water_sensitive INTEGER NOT NULL DEFAULT 0,
                    min_temp_k REAL NOT NULL,
                    max_temp_k REAL NOT NULL,
                    base_rate REAL NOT NULL DEFAULT 0.05,
                    yield_ratio REAL NOT NULL DEFAULT 0.85,
                    enthalpy_kj REAL NOT NULL DEFAULT -20.0,
                    releases_gas INTEGER NOT NULL DEFAULT 0,
                    source TEXT NOT NULL DEFAULT 'builtin'
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS reaction_reactants (
                    reactant_smiles TEXT NOT NULL,
                    reaction_id INTEGER NOT NULL,
                    PRIMARY KEY (reactant_smiles, reaction_id)
                ) WITHOUT ROWID;
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS reaction_products (
                    product_smiles TEXT NOT NULL,
                    reaction_id INTEGER NOT NULL
                );
            """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_reaction_products_smiles ON reaction_products(product_smiles)");
            // 若旧存档 reaction_products 为空，启动时自动回填
            boolean needProdBackfill = false;
            try (ResultSet rsP = st.executeQuery("SELECT COUNT(*) FROM reaction_products");
                 ResultSet rsR = st.executeQuery("SELECT COUNT(*) FROM reactions")) {
                int pCnt = rsP.next() ? rsP.getInt(1) : 0;
                int rCnt = rsR.next() ? rsR.getInt(1) : 0;
                needProdBackfill = (rCnt > 0 && pCnt == 0);
            } catch (SQLException ignored) {}
            if (needProdBackfill) {
                rebuildReactionProductsIndex();
            }

            // 平滑升级：为旧版 compounds 表补充 is_live 标记列（区分实时推演/拉取的新分子与内置分子）
            boolean hasIsLive = false;
            try (ResultSet rs = st.executeQuery("PRAGMA table_info(compounds)")) {
                while (rs.next()) {
                    if ("is_live".equalsIgnoreCase(rs.getString("name"))) {
                        hasIsLive = true;
                        break;
                    }
                }
            }
            if (!hasIsLive) {
                st.execute("ALTER TABLE compounds ADD COLUMN is_live INTEGER NOT NULL DEFAULT 0");
            }
        }
    }

    public Optional<CompoundInfo> getCompound(String smiles) {
        if (smiles == null || smiles.isBlank()) return Optional.empty();
        Optional<CompoundInfo> cached = compoundCache.get(smiles);
        if (cached != null) return cached;

        synchronized (this) {
            if (connection == null) {
                open();
                if (connection == null) return Optional.empty();
            }
            String sql = "SELECT * FROM compounds WHERE smiles = ? LIMIT 1";
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, smiles);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        double pkaVal = rs.getDouble("pka");
                        Double pka = rs.wasNull() ? null : pkaVal;
                        CompoundInfo info = new CompoundInfo(
                                rs.getString("smiles"),
                                rs.getString("name_zh"),
                                rs.getString("formula"),
                                rs.getDouble("molar_mass"),
                                rs.getDouble("bp_k"),
                                rs.getDouble("mp_k"),
                                rs.getDouble("density"),
                                rs.getDouble("logp"),
                                pka,
                                rs.getInt("color_rgb"),
                                rs.getString("graph_2d")
                        );
                        Optional<CompoundInfo> res = Optional.of(info);
                        compoundCache.put(smiles, res);
                        return res;
                    }
                }
            } catch (SQLException e) {
                LOGGER.error("[ChemLab] Failed to query compound {}", smiles, e);
            }
            compoundCache.put(smiles, Optional.empty());
            return Optional.empty();
        }
    }

    public List<ReactionRecord> queryExecutableReactions(
            Set<String> presentSmiles,
            Set<String> catalysts,
            double tempK,
            boolean hasWater
    ) {
        if (presentSmiles == null || presentSmiles.isEmpty()) return List.of();

        List<String> sortedSmiles = new ArrayList<>(presentSmiles);
        Collections.sort(sortedSmiles);
        List<String> sortedCats = new ArrayList<>(catalysts);
        Collections.sort(sortedCats);
        long tempBucket = Math.round(tempK / 2.0);
        String cacheKey = String.join("|", sortedSmiles) + "#" + String.join(",", sortedCats) + "#" + tempBucket + "#" + hasWater;

        List<ReactionRecord> cached = reactionQueryCache.get(cacheKey);
        if (cached != null) return cached;

        synchronized (this) {
            if (connection == null) {
                open();
                if (connection == null) return List.of();
            }

            String placeholders = String.join(",", Collections.nCopies(sortedSmiles.size(), "?"));
            String sql = """
                SELECT r.*
                FROM reactions r
                JOIN reaction_reactants rr ON r.id = rr.reaction_id
                WHERE rr.reactant_smiles IN (%s)
                  AND r.min_temp_k <= ?
                  AND r.max_temp_k >= ?
                  AND (? = 0 OR r.water_sensitive = 0)
                GROUP BY r.id
                HAVING COUNT(rr.reactant_smiles) = r.reactant_count
                ORDER BY CASE
                    WHEN r.name LIKE '强碱水解淬灭%%' THEN 0
                    WHEN r.name LIKE '芳胺重氮化：%%NaNO2%%' THEN 2
                    ELSE 1 END, r.reactant_count DESC, r.id ASC
            """.formatted(placeholders);

            List<ReactionRecord> results = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                int idx = 1;
                for (String s : sortedSmiles) {
                    ps.setString(idx++, s);
                }
                ps.setDouble(idx++, tempK + 1e-4);
                ps.setDouble(idx++, tempK - 1e-4);
                ps.setInt(idx, hasWater ? 1 : 0);

                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String reqCat = rs.getString("catalyst");
                        if (!AcidCatalysisRules.isSatisfied(reqCat, presentSmiles, catalysts)) {
                            continue;
                        }
                        Map<String, Double> reactants = GSON.fromJson(rs.getString("reactants_json"), MAP_TYPE);
                        Map<String, Double> products = GSON.fromJson(rs.getString("products_json"), MAP_TYPE);

                        String source=rs.getString("source");
                        if (source!=null && source.startsWith("live_")
                                && !com.yourmod.chemlab.core.live.LiveBalance.balanced(reactants,products)) continue;
                        results.add(new ReactionRecord(
                                rs.getInt("id"),
                                rs.getString("name"),
                                reactants,
                                products,
                                reqCat,
                                rs.getInt("water_sensitive") != 0,
                                rs.getDouble("min_temp_k"),
                                rs.getDouble("max_temp_k"),
                                rs.getDouble("base_rate"),
                                rs.getDouble("yield_ratio"),
                                rs.getDouble("enthalpy_kj"),
                                rs.getInt("releases_gas") != 0,
                                rs.getString("source")
                        ));
                    }
                }
            } catch (SQLException e) {
                LOGGER.error("[ChemLab] Reaction query failed", e);
            }

            List<ReactionRecord> immutable = List.copyOf(results);
            reactionQueryCache.put(cacheKey, immutable);
            return immutable;
        }
    }

    /** 基于完整 Mixture 的反应检索重载：带净酸碱方向/水稀释度缓存键，催化路径优先于无催化路径 */
    public List<ReactionRecord> queryExecutableReactions(
            com.yourmod.chemlab.core.model.Mixture mixture,
            Set<String> catalysts,
            double tempK,
            boolean hasWater
    ) {
        if (mixture == null || mixture.isEmpty()) return List.of();
        Set<String> presentSmiles = mixture.getPresentSpecies();
        if (presentSmiles.isEmpty()) return List.of();
        List<String> sortedSmiles = new ArrayList<>(presentSmiles);
        Collections.sort(sortedSmiles);
        List<String> sortedCats = new ArrayList<>(catalysts);
        Collections.sort(sortedCats);
        var bal = AcidCatalysisRules.computeAcidBaseBalance(mixture);
        String acidState = bal.isNetAcidic() ? "A" : (bal.isNetBasic() ? "B" : "N");
        boolean dehydOk = AcidCatalysisRules.isDehydrationAcidSufficient(mixture);
        boolean nitOk = AcidCatalysisRules.isNitrationAcidSufficient(mixture);
        boolean hasLewis = AcidCatalysisRules.hasLewisAcidReagent(mixture);
        double waterMol = mixture.getMoles(com.yourmod.chemlab.core.model.Mixture.WATER_SMILES);
        int waterBucket = waterMol < 1e-4 ? 0 : (waterMol > 0.15 ? 2 : 1);
        long tempBucket = Math.round(tempK / 2.0);
        String cacheKey = "MIX|" + String.join("|", sortedSmiles) + "#" + String.join(",", sortedCats)
                + "#" + tempBucket + "#" + hasWater + "#" + acidState + "#" + waterBucket
                + "#" + (dehydOk ? 1 : 0) + (nitOk ? 1 : 0) + (hasLewis ? 1 : 0);

        List<ReactionRecord> cached = reactionQueryCache.get(cacheKey);
        if (cached != null) return cached;

        synchronized (this) {
            if (connection == null) {
                open();
                if (connection == null) return List.of();
            }
            String placeholders = String.join(",", Collections.nCopies(sortedSmiles.size(), "?"));
            String sql = """
                SELECT r.*
                FROM reactions r
                JOIN reaction_reactants rr ON r.id = rr.reaction_id
                WHERE rr.reactant_smiles IN (%s)
                  AND r.min_temp_k <= ?
                  AND r.max_temp_k >= ?
                  AND (? = 0 OR r.water_sensitive = 0)
                GROUP BY r.id
                HAVING COUNT(rr.reactant_smiles) = r.reactant_count
                ORDER BY CASE
                    WHEN r.name LIKE '强碱水解淬灭%%' THEN 0
                    WHEN r.name LIKE '芳胺重氮化：%%NaNO2%%' THEN 2
                    ELSE 1 END,
                  CASE WHEN r.catalyst IS NOT NULL AND TRIM(r.catalyst) != '' THEN 0 ELSE 1 END,
                  r.reactant_count DESC,
                  r.base_rate DESC,
                  r.id ASC
            """.formatted(placeholders);

            List<ReactionRecord> results = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                int idx = 1;
                for (String s : sortedSmiles) ps.setString(idx++, s);
                ps.setDouble(idx++, tempK + 1e-4);
                ps.setDouble(idx++, tempK - 1e-4);
                ps.setInt(idx, hasWater ? 1 : 0);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String reqCat = rs.getString("catalyst");
                        if (!AcidCatalysisRules.isSatisfied(reqCat, mixture, catalysts)) {
                            continue;
                        }
                        Map<String, Double> reactants = GSON.fromJson(rs.getString("reactants_json"), MAP_TYPE);
                        Map<String, Double> products = GSON.fromJson(rs.getString("products_json"), MAP_TYPE);
                        String source = rs.getString("source");
                        if (source != null && source.startsWith("live_")
                                && !com.yourmod.chemlab.core.live.LiveBalance.balanced(reactants, products)) continue;
                        results.add(new ReactionRecord(
                                rs.getInt("id"),
                                rs.getString("name"),
                                reactants,
                                products,
                                reqCat,
                                rs.getInt("water_sensitive") != 0,
                                rs.getDouble("min_temp_k"),
                                rs.getDouble("max_temp_k"),
                                rs.getDouble("base_rate"),
                                rs.getDouble("yield_ratio"),
                                rs.getDouble("enthalpy_kj"),
                                rs.getInt("releases_gas") != 0,
                                source
                        ));
                        if (results.size() >= 40) break;
                    }
                }
            } catch (SQLException e) {
                LOGGER.error("[ChemLab] Mixture reaction query failed", e);
            }
            List<ReactionRecord> immutable = List.copyOf(results);
            reactionQueryCache.put(cacheKey, immutable);
            return immutable;
        }
    }

    /** L1 本地库近命中诊断：找出“反应物已齐备，但因温度/水分/催化剂差 1~2 个条件未触发”的反应提示 */
    public List<String> diagnoseNearMisses(
            com.yourmod.chemlab.core.model.Mixture mixture,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            int maxHints
    ) {
        if (mixture == null || mixture.isEmpty() || maxHints <= 0) return List.of();
        Set<String> presentSmiles = mixture.getPresentSpecies();
        if (presentSmiles.isEmpty()) return List.of();
        List<String> sortedSmiles = new ArrayList<>(presentSmiles);
        Collections.sort(sortedSmiles);
        synchronized (this) {
            if (connection == null) {
                open();
                if (connection == null) return List.of();
            }
            String placeholders = String.join(",", Collections.nCopies(sortedSmiles.size(), "?"));
            String sql = """
                SELECT r.name, r.catalyst, r.water_sensitive, r.min_temp_k, r.max_temp_k
                FROM reactions r
                JOIN reaction_reactants rr ON r.id = rr.reaction_id
                WHERE rr.reactant_smiles IN (%s)
                GROUP BY r.id
                HAVING COUNT(rr.reactant_smiles) = r.reactant_count
                ORDER BY r.reactant_count DESC, r.id ASC
                LIMIT 24
            """.formatted(placeholders);
            List<String> hints = new ArrayList<>();
            Set<String> seenNames = new LinkedHashSet<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                int idx = 1;
                for (String s : sortedSmiles) ps.setString(idx++, s);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next() && hints.size() < maxHints) {
                        String name = rs.getString("name");
                        if (name == null || seenNames.contains(name)) continue;
                        String reqCat = rs.getString("catalyst");
                        boolean waterSensitive = rs.getInt("water_sensitive") != 0;
                        double minT = rs.getDouble("min_temp_k");
                        double maxT = rs.getDouble("max_temp_k");

                        List<String> reasons = new ArrayList<>();
                        if (tempK < minT) {
                            reasons.add(String.format("需升温至 ≥ %.0f°C（当前 %.1f°C）", minT - 273.15, tempK - 273.15));
                        } else if (tempK > maxT) {
                            reasons.add(String.format("需降温至 ≤ %.0f°C（当前 %.1f°C）", maxT - 273.15, tempK - 273.15));
                        }
                        if (hasWater && waterSensitive) {
                            reasons.add("体系含水（该反应严格无水）");
                        }
                        if (reqCat != null && !reqCat.isBlank()
                                && !AcidCatalysisRules.isSatisfied(reqCat, mixture, catalysts)) {
                            reasons.add("缺少催化剂：" + describeCatalystZh(reqCat));
                        }
                        if (!reasons.isEmpty() && reasons.size() <= 2) {
                            seenNames.add(name);
                            hints.add("「" + name + "」：" + String.join("；", reasons));
                        }
                    }
                }
            } catch (SQLException e) {
                LOGGER.debug("[ChemLab] Near-miss diagnosis query failed: {}", e.getMessage());
            }
            return hints;
        }
    }

    private static String describeCatalystZh(String req) {
        return AcidCatalysisRules.describeCatalyst(req);
    }

    /** 利用 reaction_products 倒排索引检索可逆反应的合成逆通道（兼容旧 5 参调用，默认敞口） */
    public List<ReactionRecord> querySyntheticReverseReactions(
            com.yourmod.chemlab.core.model.Mixture mixture,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            Set<Integer> excludeForwardIds
    ) {
        return querySyntheticReverseReactions(mixture, catalysts, tempK, hasWater, excludeForwardIds, false);
    }

    /** 利用 reaction_products 倒排索引检索可逆反应的合成逆通道（支持敞口/密闭态区分，带 LRU 缓存与 2K 分桶） */
    public List<ReactionRecord> querySyntheticReverseReactions(
            com.yourmod.chemlab.core.model.Mixture mixture,
            Set<String> catalysts,
            double tempK,
            boolean hasWater,
            Set<Integer> excludeForwardIds,
            boolean sealed
    ) {
        if (mixture == null || mixture.isEmpty()) return List.of();
        Set<String> presentSmiles = mixture.getPresentSpecies();
        if (presentSmiles.isEmpty()) return List.of();
        List<String> sortedSmiles = new ArrayList<>(presentSmiles);
        Collections.sort(sortedSmiles);
        List<String> sortedCats = new ArrayList<>(catalysts);
        Collections.sort(sortedCats);
        var bal = AcidCatalysisRules.computeAcidBaseBalance(mixture);
        String acidState = bal.isNetAcidic() ? "A" : (bal.isNetBasic() ? "B" : "N");
        boolean dehydOk = AcidCatalysisRules.isDehydrationAcidSufficient(mixture);
        boolean nitOk = AcidCatalysisRules.isNitrationAcidSufficient(mixture);
        boolean hasLewis = AcidCatalysisRules.hasLewisAcidReagent(mixture);
        double waterMol = mixture.getMoles(com.yourmod.chemlab.core.model.Mixture.WATER_SMILES);
        int waterBucket = waterMol < 1e-4 ? 0 : (waterMol > 0.15 ? 2 : 1);
        long tempBucket = Math.round(tempK / 2.0);
        String revCacheKey = "REV|" + String.join("|", sortedSmiles) + "#" + String.join(",", sortedCats)
                + "#" + tempBucket + "#" + hasWater + "#" + acidState + "#" + waterBucket
                + "#" + (dehydOk ? 1 : 0) + (nitOk ? 1 : 0) + (hasLewis ? 1 : 0)
                + "#" + (sealed ? "S" : "O");

        List<ReactionRecord> cached = reverseQueryCache.get(revCacheKey);
        if (cached != null) {
            if (excludeForwardIds == null || excludeForwardIds.isEmpty() || cached.isEmpty()) {
                return cached;
            }
            List<ReactionRecord> filtered = new ArrayList<>(cached.size());
            for (ReactionRecord r : cached) {
                if (!excludeForwardIds.contains(-r.id())) filtered.add(r);
            }
            return filtered;
        }

        synchronized (this) {
            if (connection == null) {
                open();
                if (connection == null) return List.of();
            }
            String placeholders = String.join(",", Collections.nCopies(sortedSmiles.size(), "?"));
            String gasFilter = sealed ? "" : "AND r.releases_gas = 0";
            String sql = """
                SELECT r.*
                FROM reactions r
                JOIN reaction_products rp ON r.id = rp.reaction_id
                WHERE rp.product_smiles IN (%s)
                  AND r.min_temp_k <= ?
                  AND r.max_temp_k >= ?
                  %s
                  AND (? = 0 OR r.water_sensitive = 0)
                GROUP BY r.id
                HAVING COUNT(DISTINCT rp.product_smiles) = (
                    SELECT COUNT(DISTINCT rp2.product_smiles)
                    FROM reaction_products rp2
                    WHERE rp2.reaction_id = r.id
                )
                LIMIT 30
            """.formatted(placeholders, gasFilter);
            List<ReactionRecord> revList = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                int idx = 1;
                for (String s : sortedSmiles) ps.setString(idx++, s);
                ps.setDouble(idx++, tempK + 1e-4);
                ps.setDouble(idx++, tempK - 1e-4);
                ps.setInt(idx, hasWater ? 1 : 0);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        int fwdId = rs.getInt("id");
                        String reqCat = rs.getString("catalyst");
                        if (!AcidCatalysisRules.isSatisfied(reqCat, mixture, catalysts)) continue;
                        Map<String, Double> fwdR = GSON.fromJson(rs.getString("reactants_json"), MAP_TYPE);
                        Map<String, Double> fwdP = GSON.fromJson(rs.getString("products_json"), MAP_TYPE);
                        if (fwdP.isEmpty() || !presentSmiles.containsAll(fwdP.keySet())) continue;
                        ReactionRecord fwd = new ReactionRecord(
                                fwdId, rs.getString("name"), fwdR, fwdP, reqCat,
                                rs.getInt("water_sensitive") != 0,
                                rs.getDouble("min_temp_k"), rs.getDouble("max_temp_k"),
                                rs.getDouble("base_rate"), rs.getDouble("yield_ratio"),
                                rs.getDouble("enthalpy_kj"), rs.getInt("releases_gas") != 0,
                                rs.getString("source")
                        );
                        if (!com.yourmod.chemlab.core.chemistry.ReactionEquilibrium.isTrueBidirectionalEquilibrium(fwd, sealed)) {
                            continue;
                        }
                        revList.add(new ReactionRecord(
                                -Math.max(1, fwdId),
                                "[逆] " + fwd.name(),
                                fwdP, fwdR, reqCat, fwd.waterSensitive(),
                                fwd.minTempK(), fwd.maxTempK(),
                                Math.max(0.01, fwd.baseRateMolPerSec() * 0.65),
                                1.0,
                                -fwd.enthalpyKjMol(),
                                false,
                                "synthetic_reverse"
                        ));
                    }
                }
            } catch (SQLException e) {
                LOGGER.debug("[ChemLab] Synthetic reverse query failed: {}", e.getMessage());
            }
            List<ReactionRecord> immutable = List.copyOf(revList);
            reverseQueryCache.put(revCacheKey, immutable);
            if (excludeForwardIds == null || excludeForwardIds.isEmpty() || immutable.isEmpty()) {
                return immutable;
            }
            List<ReactionRecord> filtered = new ArrayList<>(immutable.size());
            for (ReactionRecord r : immutable) {
                if (!excludeForwardIds.contains(-r.id())) filtered.add(r);
            }
            return filtered;
        }
    }

    private void rebuildReactionProductsIndex() {
        if (connection == null) return;
        try (Statement st = connection.createStatement()) {
            st.execute("DELETE FROM reaction_products");
            try (ResultSet rs = st.executeQuery("SELECT id, products_json FROM reactions");
                 PreparedStatement ins = connection.prepareStatement(
                         "INSERT INTO reaction_products (product_smiles, reaction_id) VALUES (?, ?)")) {
                while (rs.next()) {
                    int rid = rs.getInt(1);
                    String pj = rs.getString(2);
                    if (pj == null || pj.isBlank()) continue;
                    Map<String, Double> prods = GSON.fromJson(pj, MAP_TYPE);
                    if (prods == null) continue;
                    for (String psmi : prods.keySet()) {
                        ins.setString(1, psmi);
                        ins.setInt(2, rid);
                        ins.addBatch();
                    }
                }
                ins.executeBatch();
            }
        } catch (SQLException e) {
            LOGGER.warn("[ChemLab] 重建 reaction_products 索引失败: {}", e.getMessage());
        }
    }

    public synchronized void upsertCompound(CompoundInfo c) throws SQLException {
        upsertCompound(c, false);
    }

    public synchronized void upsertCompound(CompoundInfo c, boolean isLive) throws SQLException {
        if (connection == null) return;
        String sql = """
            INSERT OR REPLACE INTO compounds
            (smiles, name_zh, formula, molar_mass, bp_k, mp_k, density, logp, pka, color_rgb, graph_2d, is_live)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, c.smiles());
            ps.setString(2, c.nameZh());
            ps.setString(3, c.formula());
            ps.setDouble(4, c.molarMass());
            ps.setDouble(5, c.boilingPointK());
            ps.setDouble(6, c.meltingPointK());
            ps.setDouble(7, c.density());
            ps.setDouble(8, c.logP());
            if (c.pKa() == null) ps.setNull(9, Types.REAL);
            else ps.setDouble(9, c.pKa());
            ps.setInt(10, c.colorRgb());
            ps.setString(11, c.graph2d());
            ps.setInt(12, isLive ? 1 : 0);
            ps.executeUpdate();
        }
        compoundCache.put(c.smiles(), Optional.of(c));
    }

    /** 联机客户端收到 SyncCompoundPacket 后更新本地内存缓存，无需打开客户端 SQLite 即可实时渲染 2D 键线式 */
    public void putClientCompound(CompoundInfo c) {
        if (c == null || c.smiles() == null || c.smiles().isBlank()) return;
        compoundCache.put(c.smiles(), Optional.of(c));
    }

    /** 查询当前库中由实时推演/在线拉取产生的新反应数量 */
    public synchronized int getLiveReactionCount() {
        if (connection == null) return 0;
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM reactions WHERE source LIKE 'live_%'")) {
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) {
            return 0;
        }
    }

    /** 读取实时推演/在线拉取产生的化合物列表（仅同步 is_live = 1 的新分子，避免登录时冗余广播内置库） */
    public synchronized List<CompoundInfo> getLiveCompounds(int limit) {
        List<CompoundInfo> out = new ArrayList<>();
        if (connection == null) return out;
        String sql = "SELECT * FROM compounds WHERE is_live = 1 ORDER BY rowid DESC LIMIT ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, Math.min(512, limit)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    double pkaVal = rs.getDouble("pka");
                    Double pka = rs.wasNull() ? null : pkaVal;
                    out.add(new CompoundInfo(
                            rs.getString("smiles"),
                            rs.getString("name_zh"),
                            rs.getString("formula"),
                            rs.getDouble("molar_mass"),
                            rs.getDouble("bp_k"),
                            rs.getDouble("mp_k"),
                            rs.getDouble("density"),
                            rs.getDouble("logp"),
                            pka,
                            rs.getInt("color_rgb"),
                            rs.getString("graph_2d")
                    ));
                }
            }
        } catch (SQLException e) {
            LOGGER.debug("[ChemLab] 读取动态化合物失败: {}", e.getMessage());
        }
        return out;
    }

    public synchronized void insertReaction(
            String name,
            Map<String, Double> reactants,
            Map<String, Double> products,
            @Nullable String catalyst,
            boolean waterSensitive,
            double minTempK,
            double maxTempK,
            double baseRate,
            double yieldRatio,
            double enthalpyKj,
            boolean releasesGas,
            String source
    ) throws SQLException {
        if (connection == null || reactants.isEmpty()) return;
        String reactantsJson = GSON.toJson(new TreeMap<>(reactants));
        String productsJson = GSON.toJson(new TreeMap<>(products));
        String catNorm = catalyst == null ? "" : catalyst;

        // 防止多烧瓶并发或重启后重复插入同一反应；若命中旧版 live_* 缓存行，则同步刷新其最新温度/焓变/速率参数
        String dupSql = "SELECT id, source FROM reactions WHERE reactants_json = ? AND products_json = ? AND COALESCE(catalyst, '') = ? LIMIT 1";
        try (PreparedStatement dupPs = connection.prepareStatement(dupSql)) {
            dupPs.setString(1, reactantsJson);
            dupPs.setString(2, productsJson);
            dupPs.setString(3, catNorm);
            try (ResultSet rs = dupPs.executeQuery()) {
                if (rs.next()) {
                    int existingId = rs.getInt("id");
                    String existingSource = rs.getString("source");
                    if (existingSource != null && existingSource.startsWith("live_") && source != null && source.startsWith("live_")) {
                        try (PreparedStatement upPs = connection.prepareStatement("""
                            UPDATE reactions
                            SET name = ?, water_sensitive = ?, min_temp_k = ?, max_temp_k = ?,
                                base_rate = ?, yield_ratio = ?, enthalpy_kj = ?, releases_gas = ?
                            WHERE id = ?
                        """)) {
                            upPs.setString(1, name);
                            upPs.setInt(2, waterSensitive ? 1 : 0);
                            upPs.setDouble(3, minTempK);
                            upPs.setDouble(4, maxTempK);
                            upPs.setDouble(5, baseRate);
                            upPs.setDouble(6, yieldRatio);
                            upPs.setDouble(7, enthalpyKj);
                            upPs.setInt(8, releasesGas ? 1 : 0);
                            upPs.setInt(9, existingId);
                            upPs.executeUpdate();
                        }
                    }
                    reactionQueryCache.clear();
                    reverseQueryCache.clear();
                    return;
                }
            }
        }

        boolean oldAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            String sql = """
                INSERT INTO reactions
                (name, reactant_count, reactants_json, products_json, catalyst, water_sensitive,
                 min_temp_k, max_temp_k, base_rate, yield_ratio, enthalpy_kj, releases_gas, source)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
            int reactionId;
            try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, name);
                ps.setInt(2, reactants.size());
                ps.setString(3, reactantsJson);
                ps.setString(4, productsJson);
                ps.setString(5, catalyst);
                ps.setInt(6, waterSensitive ? 1 : 0);
                ps.setDouble(7, minTempK);
                ps.setDouble(8, maxTempK);
                ps.setDouble(9, baseRate);
                ps.setDouble(10, yieldRatio);
                ps.setDouble(11, enthalpyKj);
                ps.setInt(12, releasesGas ? 1 : 0);
                ps.setString(13, source);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) throw new SQLException("No generated reaction id");
                    reactionId = keys.getInt(1);
                }
            }

            try (PreparedStatement psIdx = connection.prepareStatement(
                    "INSERT OR IGNORE INTO reaction_reactants (reactant_smiles, reaction_id) VALUES (?, ?)")) {
                for (String rSmiles : reactants.keySet()) {
                    psIdx.setString(1, rSmiles);
                    psIdx.setInt(2, reactionId);
                    psIdx.addBatch();
                }
                psIdx.executeBatch();
            }

            try (PreparedStatement psProd = connection.prepareStatement(
                    "INSERT OR IGNORE INTO reaction_products (product_smiles, reaction_id) VALUES (?, ?)")) {
                for (String pSmiles : products.keySet()) {
                    psProd.setString(1, pSmiles);
                    psProd.setInt(2, reactionId);
                    psProd.addBatch();
                }
                psProd.executeBatch();
            }

            connection.commit();
            reactionQueryCache.clear();
            reverseQueryCache.clear();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(oldAutoCommit);
        }
    }

    /**
     * 若旧存档中释放的是早期未含新强酸试剂（三氟甲磺酸等）且无自定义 live/ord 反应的旧内置库，
     * 启动时自动升级为最新内嵌完整反应库，无需玩家手动执行 /chemlab resetdb。
     */
    /** 按中文名、分子式或 SMILES 模糊查找化合物（用于 /chemlab give / recipe） */
    public synchronized Optional<CompoundInfo> findCompoundByQuery(String query) {
        if (query == null || query.isBlank()) return Optional.empty();
        if (connection == null) {
            open();
            if (connection == null) return Optional.empty();
        }
        String q = query.trim();
        Optional<CompoundInfo> exact = getCompound(q);
        if (exact.isPresent()) return exact;

        String sql = """
            SELECT * FROM compounds
            WHERE name_zh = ? OR lower(formula) = lower(?) OR name_zh LIKE ? OR smiles LIKE ?
            ORDER BY CASE
                WHEN name_zh = ? THEN 0
                WHEN lower(formula) = lower(?) THEN 1
                WHEN name_zh LIKE ? THEN 2
                ELSE 3
            END, length(name_zh) ASC
            LIMIT 1
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, q);
            ps.setString(2, q);
            ps.setString(3, "%" + q + "%");
            ps.setString(4, "%" + q + "%");
            ps.setString(5, q);
            ps.setString(6, q);
            ps.setString(7, q + "%");
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    double pkaVal = rs.getDouble("pka");
                    Double pka = rs.wasNull() ? null : pkaVal;
                    return Optional.of(new CompoundInfo(
                            rs.getString("smiles"),
                            rs.getString("name_zh"),
                            rs.getString("formula"),
                            rs.getDouble("molar_mass"),
                            rs.getDouble("bp_k"),
                            rs.getDouble("mp_k"),
                            rs.getDouble("density"),
                            rs.getDouble("logp"),
                            pka,
                            rs.getInt("color_rgb"),
                            rs.getString("graph_2d")
                    ));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("[ChemLab] Compound search failed for {}", query, e);
        }
        return Optional.empty();
    }

    /** 按关键词搜索反应（匹配反应名、反应物/产物中文名或 SMILES） */
    public synchronized List<ReactionRecord> searchReactions(String keyword, int limit) {
        if (keyword == null || keyword.isBlank()) return List.of();
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        String kw = keyword.trim();
        Optional<CompoundInfo> matchedComp = findCompoundByQuery(kw);
        String smiPattern = matchedComp.map(c -> "%\"" + c.smiles() + "\"%").orElse("%" + kw + "%");
        String sql = """
            SELECT * FROM reactions
            WHERE name LIKE ? OR reactants_json LIKE ? OR products_json LIKE ?
            ORDER BY id ASC
            LIMIT ?
        """;
        List<ReactionRecord> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, "%" + kw + "%");
            ps.setString(2, smiPattern);
            ps.setString(3, smiPattern);
            ps.setInt(4, Math.max(1, Math.min(limit, 25)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readReactionRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("[ChemLab] Reaction search failed for {}", keyword, e);
        }
        return out;
    }

    /** 查询指定 SMILES 作为产物（合成路线）或作为反应物（下游用途）的反应 */
    public synchronized List<ReactionRecord> findReactionsForCompound(String smiles, boolean asProduct, int limit) {
        if (smiles == null || smiles.isBlank()) return List.of();
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        String col = asProduct ? "products_json" : "reactants_json";
        String sql = "SELECT * FROM reactions WHERE " + col + " LIKE ? ORDER BY id ASC LIMIT ?";
        List<ReactionRecord> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, "%\"" + smiles + "\"%");
            ps.setInt(2, Math.max(1, Math.min(limit, 20)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readReactionRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("[ChemLab] Recipe query failed for {}", smiles, e);
        }
        return out;
    }

    /** 基于 reaction_products 倒排索引精确检索生成指定产物的反应（按 builtin 优先、收率降序） */
    public synchronized List<ReactionRecord> findReactionsProducingExact(String productSmiles, int limit) {
        if (productSmiles == null || productSmiles.isBlank()) return List.of();
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        String sql = """
            SELECT DISTINCT r.*
            FROM reactions r
            JOIN reaction_products rp ON r.id = rp.reaction_id
            WHERE rp.product_smiles = ?
            ORDER BY CASE WHEN r.source = 'builtin' THEN 0 ELSE 1 END ASC, r.yield_ratio DESC, r.id ASC
            LIMIT ?
        """;
        List<ReactionRecord> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, productSmiles.trim());
            ps.setInt(2, Math.max(1, Math.min(limit, 80)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readReactionRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.debug("[ChemLab] Exact product retro query failed for {}: {}", productSmiles, e.getMessage());
        }
        return out;
    }

    /** 检索可逆反应的合成逆通道（以 targetSmiles 作为正向反应物，经严格双向平衡校验） */
    public synchronized List<ReactionRecord> findReversibleReactionsWithReactant(String targetSmiles, int limit) {
        if (targetSmiles == null || targetSmiles.isBlank()) return List.of();
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        String sql = """
            SELECT DISTINCT r.*
            FROM reactions r
            JOIN reaction_reactants rr ON r.id = rr.reaction_id
            WHERE rr.reactant_smiles = ?
              AND r.releases_gas = 0
            ORDER BY r.id ASC
            LIMIT ?
        """;
        List<ReactionRecord> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, targetSmiles.trim());
            ps.setInt(2, Math.max(1, Math.min(limit, 40)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ReactionRecord fwd = readReactionRow(rs);
                    if (!com.yourmod.chemlab.core.chemistry.ReactionEquilibrium.isTrueBidirectionalEquilibrium(fwd)) {
                        continue;
                    }
                    out.add(new ReactionRecord(
                            -Math.max(1, fwd.id()),
                            "[逆] " + fwd.name(),
                            fwd.products(), fwd.reactants(),
                            fwd.catalyst(), fwd.waterSensitive(),
                            fwd.minTempK(), fwd.maxTempK(),
                            Math.max(0.01, fwd.baseRateMolPerSec() * 0.65),
                            1.0,
                            -fwd.enthalpyKjMol(),
                            false,
                            "db_reverse"
                    ));
                }
            }
        } catch (SQLException e) {
            LOGGER.debug("[ChemLab] Reversible retro query failed for {}: {}", targetSmiles, e.getMessage());
        }
        return out;
    }

    /** 按中文名、分子式或 SMILES 检索多条候选化合物（供逆合成工作站搜索下拉联想） */
    public synchronized List<CompoundInfo> searchCompoundsByQuery(String query, int limit) {
        if (query == null || query.isBlank()) return List.of();
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        String q = query.trim();
        String sql = """
            SELECT * FROM compounds
            WHERE name_zh = ? OR lower(formula) = lower(?) OR smiles = ?
               OR name_zh LIKE ? OR lower(formula) LIKE lower(?) OR smiles LIKE ?
            ORDER BY CASE
                WHEN name_zh = ? THEN 0
                WHEN smiles = ? THEN 1
                WHEN lower(formula) = lower(?) THEN 2
                WHEN name_zh LIKE ? THEN 3
                WHEN lower(formula) LIKE lower(?) THEN 4
                ELSE 5
            END, length(name_zh) ASC
            LIMIT ?
        """;
        List<CompoundInfo> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, q);
            ps.setString(2, q);
            ps.setString(3, q);
            ps.setString(4, "%" + q + "%");
            ps.setString(5, q + "%");
            ps.setString(6, "%" + q + "%");
            ps.setString(7, q);
            ps.setString(8, q);
            ps.setString(9, q);
            ps.setString(10, q + "%");
            ps.setString(11, q + "%");
            ps.setInt(12, Math.max(1, Math.min(limit, 25)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readCompoundRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.debug("[ChemLab] Compound multi-search failed for {}: {}", query, e.getMessage());
        }
        return out;
    }

    /** 按分子式检索同分异构体候选（供无 RDKit 离线手绘分子图同构匹配） */
    public synchronized List<CompoundInfo> getCompoundsByFormula(String formula) {
        if (formula == null || formula.isBlank()) return List.of();
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        String sql = "SELECT * FROM compounds WHERE formula = ? LIMIT 80";
        List<CompoundInfo> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, formula.trim());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readCompoundRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.debug("[ChemLab] Formula lookup failed for {}: {}", formula, e.getMessage());
        }
        return out;
    }

    /** 一次性读取全部 builtin 反应快照，供逆合成可达性预计算与高速 L1 AND-OR 图搜索 */
    public synchronized List<ReactionRecord> getAllBuiltinReactionsForRetro() {
        if (connection == null) {
            open();
            if (connection == null) return List.of();
        }
        List<ReactionRecord> out = new ArrayList<>(4000);
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM reactions WHERE source = 'builtin' ORDER BY id ASC")) {
            while (rs.next()) {
                out.add(readReactionRow(rs));
            }
        } catch (SQLException e) {
            LOGGER.debug("[ChemLab] Builtin retro snapshot failed: {}", e.getMessage());
        }
        return out;
    }

    private CompoundInfo readCompoundRow(ResultSet rs) throws SQLException {
        double pkaVal = rs.getDouble("pka");
        Double pka = rs.wasNull() ? null : pkaVal;
        return new CompoundInfo(
                rs.getString("smiles"),
                rs.getString("name_zh"),
                rs.getString("formula"),
                rs.getDouble("molar_mass"),
                rs.getDouble("bp_k"),
                rs.getDouble("mp_k"),
                rs.getDouble("density"),
                rs.getDouble("logp"),
                pka,
                rs.getInt("color_rgb"),
                rs.getString("graph_2d")
        );
    }

    private ReactionRecord readReactionRow(ResultSet rs) throws SQLException {
        Map<String, Double> reactants = GSON.fromJson(rs.getString("reactants_json"), MAP_TYPE);
        Map<String, Double> products = GSON.fromJson(rs.getString("products_json"), MAP_TYPE);
        return new ReactionRecord(
                rs.getInt("id"),
                rs.getString("name"),
                reactants,
                products,
                rs.getString("catalyst"),
                rs.getInt("water_sensitive") != 0,
                rs.getDouble("min_temp_k"),
                rs.getDouble("max_temp_k"),
                rs.getDouble("base_rate"),
                rs.getDouble("yield_ratio"),
                rs.getDouble("enthalpy_kj"),
                rs.getInt("releases_gas") != 0,
                rs.getString("source")
        );
    }

    private void upgradeLegacyBuiltinIfNeeded(Path dbPath) throws SQLException {
        int builtinCount = 0;
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM reactions WHERE source = 'builtin'")) {
            if (rs.next()) builtinCount = rs.getInt(1);
        }
        if (builtinCount >= 150) return;

        int customCount = 0;
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM reactions WHERE source != 'builtin'")) {
            if (rs.next()) customCount = rs.getInt(1);
        }
        if (customCount > 0) return;

        try {
            connection.close();
        } catch (SQLException ignored) {}
        connection = null;
        try {
            Files.deleteIfExists(dbPath.resolveSibling("reactions.db-wal"));
            Files.deleteIfExists(dbPath.resolveSibling("reactions.db-shm"));
            extractBundledDatabase(dbPath);
            String url = "jdbc:sqlite:" + dbPath.toAbsolutePath();
            Driver driver = (Driver) Class.forName("org.sqlite.JDBC").getDeclaredConstructor().newInstance();
            connection = driver.connect(url, new Properties());
            if (connection == null) {
                connection = DriverManager.getConnection(url);
            }
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode = WAL;");
                st.execute("PRAGMA synchronous = NORMAL;");
                st.execute("PRAGMA cache_size = -4096;");
                st.execute("PRAGMA temp_store = MEMORY;");
            }
            initSchema();
            LOGGER.info("[ChemLab] 已自动将旧内置反应库升级至新版强酸分级催化库");
        } catch (IOException | ReflectiveOperationException e) {
            throw new SQLException("Failed to upgrade bundled reactions.db", e);
        }
    }

    /**
     * 旧存档平滑迁移：将早期 RDKit 实时推演写入的无条件“通用酯酸催化水解”校准为合理高温慢速参数，
     * 配合 ReactionEquilibrium 的高水比与 Q/K_eq 平衡门控，彻底避免旧存档中酯化刚完成就迅速水解。
     */
    private void migrateReversibleHydrolysisIfNeeded() {
        if (connection == null) return;
        try (Statement st = connection.createStatement()) {
            int updated = st.executeUpdate("""
                UPDATE reactions
                SET min_temp_k = CASE WHEN min_temp_k < 353.15 THEN 353.15 ELSE min_temp_k END,
                    base_rate = CASE WHEN base_rate > 0.02 THEN 0.018 ELSE base_rate END
                WHERE name LIKE '%酯酸催化水解%' OR name LIKE '%酯酸性水解%'
            """);
            if (updated > 0) {
                reactionQueryCache.clear();
                LOGGER.info("[ChemLab] 已平滑校准旧存档中 {} 条酯酸催化水解反应动力学参数", updated);
            }
        } catch (SQLException e) {
            LOGGER.warn("[ChemLab] 校准酯酸催化水解记录时发生轻微异常: {}", e.getMessage());
        }
    }

    /**
     * 旧存档平滑迁移：同步新版带精确形式电荷与显式氢 (5 元素) 的 graph_2d、修正氯化重氮苯错误低沸点，
     * 并无损补齐新增重氮/叠氮化合物，同时保留旧存档内玩家自定义的反应与实时推演记录。
     */
    private void migrateGraph2dChargesIfNeeded() {
        if (connection == null) return;
        boolean needsUpgrade = false;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT bp_k, graph_2d FROM compounds WHERE smiles = 'N#[N+]c1ccccc1.[Cl-]'");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                double bp = rs.getDouble(1);
                String g = rs.getString(2);
                if (bp < 450.0 || g == null || !g.contains(",-1,0]")) {
                    needsUpgrade = true;
                }
            }
        } catch (SQLException ignored) {
        }
        if (!needsUpgrade) return;

        Path tempBundled = null;
        try {
            tempBundled = Files.createTempFile("chemlab_bundled_", ".db");
            extractBundledDatabase(tempBundled);
            if (!Files.exists(tempBundled) || Files.size(tempBundled) == 0L) return;

            String attachPath = tempBundled.toAbsolutePath().toString().replace("'", "''");
            try (Statement st = connection.createStatement()) {
                st.execute("ATTACH DATABASE '" + attachPath + "' AS bundled_src");
                try {
                    // 1. 更新已有内置化合物的 5 元素带电荷 graph_2d
                    st.executeUpdate("""
                        UPDATE compounds
                        SET graph_2d = (
                            SELECT b.graph_2d FROM bundled_src.compounds b
                            WHERE b.smiles = compounds.smiles
                        )
                        WHERE EXISTS (
                            SELECT 1 FROM bundled_src.compounds b
                            WHERE b.smiles = compounds.smiles AND b.graph_2d IS NOT NULL
                        )
                    """);
                    // 2. 修正氯化重氮苯物性（不可蒸馏的高能离子盐）
                    st.executeUpdate("""
                        UPDATE compounds
                        SET bp_k = 590.0, mp_k = 325.15
                        WHERE smiles = 'N#[N+]c1ccccc1.[Cl-]'
                    """);
                    // 3. 无损补齐新增叠氮/重氮等化合物
                    st.executeUpdate("""
                        INSERT OR IGNORE INTO compounds
                            (smiles, name_zh, formula, molar_mass, bp_k, mp_k, density, logp, pka, color_rgb, graph_2d)
                        SELECT smiles, name_zh, formula, molar_mass, bp_k, mp_k, density, logp, pka, color_rgb, graph_2d
                        FROM bundled_src.compounds
                    """);
                } finally {
                    try {
                        st.execute("DETACH DATABASE bundled_src");
                    } catch (SQLException ignored) {}
                }
            }
            compoundCache.clear();
            LOGGER.info("[ChemLab] 已自动将旧存档化合物 2D 结构式升级为精确形式电荷格式并修正重氮盐物性");
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] 迁移带电荷 graph_2d 失败: {}", e.getMessage());
        } finally {
            if (tempBundled != null) {
                try { Files.deleteIfExists(tempBundled); } catch (IOException ignored) {}
            }
        }
    }

    /** 内置反应库语义版本号：每次扩充内置反应库递增即可自动无损同步所有旧存档 */
    // Migrate by old builtin names. Numeric IDs can be occupied by player reactions.
    // Replacing a formula and rebuilding its inverted index are one atomic change.
    private void migrateStoichiometry(Statement st) throws SQLException {
        st.execute("SAVEPOINT patch_recipes");
        try {
            st.execute("""
                CREATE TEMP TABLE recipe_ids AS
                SELECT r.id local_id, b.id bundled_id FROM main.reactions r
                JOIN bundled_inorg.balance_patch p ON p.old_name=r.name
                JOIN bundled_inorg.reactions b ON b.name=p.new_name
                WHERE r.source='builtin' AND b.source='builtin'
            """);
            st.executeUpdate("""
                UPDATE main.reactions AS r SET name=b.name,reactant_count=b.reactant_count,
                    reactants_json=b.reactants_json, products_json=b.products_json, catalyst=b.catalyst,
                    water_sensitive=b.water_sensitive,releases_gas=b.releases_gas,
                    base_rate=b.base_rate,enthalpy_kj=b.enthalpy_kj
                FROM recipe_ids m JOIN bundled_inorg.reactions b ON m.bundled_id=b.id
                WHERE r.id=m.local_id
            """);
            st.executeUpdate("DELETE FROM main.reaction_reactants WHERE reaction_id IN (SELECT local_id FROM recipe_ids)");
            st.executeUpdate("""
                INSERT INTO main.reaction_reactants(reactant_smiles,reaction_id)
                SELECT i.reactant_smiles,m.local_id FROM recipe_ids m
                JOIN bundled_inorg.reaction_reactants i ON i.reaction_id=m.bundled_id
            """);
            st.execute("DROP TABLE recipe_ids");
        } catch (SQLException ex) {
            st.execute("ROLLBACK TO patch_recipes");
            throw ex;
        } finally {
            st.execute("RELEASE patch_recipes");
        }
    }


    private static final String BUILTIN_LIBRARY_VERSION = "2026.12.v53_fix_solid_liquid_physics";

    /**
     * 旧存档平滑迁移：基于 db_meta 版本号自动增量同步新增的内置化合物与反应（严格保留玩家自定义与实时推演记录，避免 ID 冲突）。
     */
    private void migrateInorganicMetalReagentsIfNeeded() {
        if (connection == null) return;
        boolean needsUpgrade = false;
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT value FROM db_meta WHERE key = 'builtin_library_version'");
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || !BUILTIN_LIBRARY_VERSION.equals(rs.getString(1))) {
                    needsUpgrade = true;
                }
            }
        } catch (SQLException ignored) {
            needsUpgrade = true;
        }
        if (!needsUpgrade) return;

        Path tempBundled = null;
        try {
            tempBundled = Files.createTempFile("chemlab_inorganic_", ".db");
            extractBundledDatabase(tempBundled);
            if (!Files.exists(tempBundled) || Files.size(tempBundled) == 0L) return;

            String attachPath = tempBundled.toAbsolutePath().toString().replace("'", "''");
            int addedReactions = 0;
            try (Statement st = connection.createStatement()) {
                st.execute("ATTACH DATABASE '" + attachPath + "' AS bundled_inorg");
                try {
                    // 1. 增量导入新增内置化合物并清理历史误建的错误环己酮肟 SMILES 与过度硝化实时缓存
                    st.executeUpdate("DELETE FROM reaction_reactants WHERE reaction_id IN (SELECT id FROM reactions WHERE reactants_json LIKE '%O=C1CCCCC1=NO%' OR products_json LIKE '%O=C1CCCCC1=NO%')");
                    st.executeUpdate("DELETE FROM reactions WHERE reactants_json LIKE '%O=C1CCCCC1=NO%' OR products_json LIKE '%O=C1CCCCC1=NO%'");
                    st.executeUpdate("DELETE FROM compounds WHERE smiles = 'O=C1CCCCC1=NO'");
                    // 清理早期无电子效应限制时 RDKit 误推演入库的过度硝化/强钝化傅克实时记录（保留合法推演与内置库）
                    st.executeUpdate("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%'
                              AND (
                                  (name LIKE '%芳环混酸硝化%' AND (reactants_json LIKE '%[N+](=O)[O-]%[N+](=O)[O-]%[N+](=O)[O-]%' OR products_json LIKE '%[N+](=O)[O-]%[N+](=O)[O-]%[N+](=O)[O-]%[N+](=O)[O-]%'))
                                  OR (name LIKE '%Friedel-Crafts%' AND reactants_json LIKE '%[N+](=O)[O-]%')
                              )
                        )
                    """);
                    st.executeUpdate("""
                        DELETE FROM reactions
                        WHERE source LIKE 'live%'
                          AND (
                              (name LIKE '%芳环混酸硝化%' AND (reactants_json LIKE '%[N+](=O)[O-]%[N+](=O)[O-]%[N+](=O)[O-]%' OR products_json LIKE '%[N+](=O)[O-]%[N+](=O)[O-]%[N+](=O)[O-]%[N+](=O)[O-]%'))
                              OR (name LIKE '%Friedel-Crafts%' AND reactants_json LIKE '%[N+](=O)[O-]%')
                          )
                    """);
                    st.executeUpdate("""
                        INSERT OR IGNORE INTO compounds
                            (smiles, name_zh, formula, molar_mass, bp_k, mp_k, density, logp, pka, color_rgb, graph_2d)
                        SELECT smiles, name_zh, formula, molar_mass, bp_k, mp_k, density, logp, pka, color_rgb, graph_2d
                        FROM bundled_inorg.compounds
                    """);
                    // v24 generated three-field atoms without charges. Only replace bundled diagrams.
                    st.executeUpdate("""
                        UPDATE compounds SET graph_2d = (
                            SELECT b.graph_2d FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles)
                        WHERE is_live = 0 AND EXISTS (
                            SELECT 1 FROM bundled_inorg.compounds b
                            WHERE b.smiles = compounds.smiles AND b.graph_2d IS NOT NULL
                              AND compounds.graph_2d IS NOT b.graph_2d)
                    """);
                    st.executeUpdate("""
                        UPDATE reactions SET products_json = (SELECT b.products_json FROM bundled_inorg.reactions b
                            WHERE b.name=reactions.name AND b.source='builtin')
                        WHERE source='builtin' AND name='酸化析晶：苯甲酸钠 + 硫酸制苯甲酸'
                    """);
                    // 同步内置化合物的准确中文名、真实物性（沸点/熔点/密度/logP/摩尔质量）与 2D 坐标，修复旧存档中被早期 live 粗估覆盖的物性（如 1,1-二氯环丙烷 24°C -> 74°C）
                    st.executeUpdate("""
                        UPDATE compounds
                        SET name_zh = (SELECT b.name_zh FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles),
                            molar_mass = (SELECT b.molar_mass FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles),
                            bp_k = (SELECT b.bp_k FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles),
                            mp_k = (SELECT b.mp_k FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles),
                            density = (SELECT b.density FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles),
                            logp = (SELECT b.logp FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles),
                            graph_2d = COALESCE((SELECT b.graph_2d FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles), graph_2d),
                            is_live = 0
                        WHERE EXISTS (SELECT 1 FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles)
                    """);
                    st.executeUpdate("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions WHERE source = 'live_java' AND name LIKE '通用羧酸盐酸化%'
                        )
                    """);
                    st.executeUpdate("DELETE FROM reactions WHERE source = 'live_java' AND name LIKE '通用羧酸盐酸化%'");
                    // v29: 清理旧存档中 t-BuLi 误走亲核加成的实时缓存，以及违反 pKa 梯度的无取代/2-甲基缩硫醛 LDA 拔氢
                    st.executeUpdate("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE (source LIKE 'live%' AND reactants_json LIKE '%[Li][C](C)(C)C%'
                                   AND (name LIKE '%亲核加成%' OR name LIKE '%干冰羧化%' OR name LIKE '%DMF 甲酰化%' OR name LIKE '%叔膦配体%'))
                               OR (source = 'builtin' AND name IN (
                                   'Corey-Seebach 极性反转拔氢：1,3-二硫戊环 + LDA 制 2-锂代-1,3-二硫戊环',
                                   'Corey-Seebach 极性反转拔氢：2-甲基-1,3-二硫戊环 + LDA 制 2-锂代-2-甲基-1,3-二硫戊环',
                                   'Corey-Seebach 极性反转拔氢：1,3-二噻烷 + LDA 制 2-锂代-1,3-二噻烷',
                                   'Corey-Seebach 极性反转拔氢：2-甲基-1,3-二噻烷 + LDA 制 2-锂代-2-甲基-1,3-二噻烷'
                               ))
                        )
                    """);
                    st.executeUpdate("""
                        DELETE FROM reactions
                        WHERE (source LIKE 'live%' AND reactants_json LIKE '%[Li][C](C)(C)C%'
                               AND (name LIKE '%亲核加成%' OR name LIKE '%干冰羧化%' OR name LIKE '%DMF 甲酰化%' OR name LIKE '%叔膦配体%'))
                           OR (source = 'builtin' AND name IN (
                               'Corey-Seebach 极性反转拔氢：1,3-二硫戊环 + LDA 制 2-锂代-1,3-二硫戊环',
                               'Corey-Seebach 极性反转拔氢：2-甲基-1,3-二硫戊环 + LDA 制 2-锂代-2-甲基-1,3-二硫戊环',
                               'Corey-Seebach 极性反转拔氢：1,3-二噻烷 + LDA 制 2-锂代-1,3-二噻烷',
                               'Corey-Seebach 极性反转拔氢：2-甲基-1,3-二噻烷 + LDA 制 2-锂代-2-甲基-1,3-二噻烷'
                           ))
                    """);
                    // v30: 清理旧存档中早期 RDKit 误推演的吡啶低温混酸硝化实时缓存
                    st.executeUpdate("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%' AND name LIKE '%芳环混酸硝化%' AND reactants_json LIKE '%"c1ccncc1"%'
                        )
                    """);
                    st.executeUpdate("""
                        DELETE FROM reactions
                        WHERE source LIKE 'live%' AND name LIKE '%芳环混酸硝化%' AND reactants_json LIKE '%"c1ccncc1"%'
                    """);
                    st.executeUpdate("UPDATE compounds SET name_zh='亚硝酸 (HNO2 / 仅限冷稀水溶液原位生成，不可分离)' WHERE smiles IN ('O=NO','ON=O')");
                    st.executeUpdate("UPDATE reactions SET max_temp_k = 298.15 WHERE products_json LIKE '%\"O=NO\"%' AND max_temp_k > 298.15");
                    migrateStoichiometry(st);
                    // 2. 按反应名去重增量导入新增内置反应并重建 reaction_reactants 索引（规避旧存档自增 ID 冲突）
                    List<ReactionRecord> pending = new ArrayList<>();
                    try (ResultSet rs = st.executeQuery("""
                        SELECT b.id, b.name, b.reactants_json, b.products_json, b.catalyst,
                               b.water_sensitive, b.min_temp_k, b.max_temp_k, b.base_rate,
                               b.yield_ratio, b.enthalpy_kj, b.releases_gas, b.source
                        FROM bundled_inorg.reactions b
                        WHERE b.source = 'builtin'
                          AND NOT EXISTS (SELECT 1 FROM reactions r WHERE r.name = b.name)
                    """)) {
                        while (rs.next()) {
                            Map<String, Double> reactants = GSON.fromJson(rs.getString("reactants_json"), MAP_TYPE);
                            Map<String, Double> products = GSON.fromJson(rs.getString("products_json"), MAP_TYPE);
                            pending.add(new ReactionRecord(
                                    rs.getInt("id"),
                                    rs.getString("name"),
                                    reactants,
                                    products,
                                    rs.getString("catalyst"),
                                    rs.getInt("water_sensitive") != 0,
                                    rs.getDouble("min_temp_k"),
                                    rs.getDouble("max_temp_k"),
                                    rs.getDouble("base_rate"),
                                    rs.getDouble("yield_ratio"),
                                    rs.getDouble("enthalpy_kj"),
                                    rs.getInt("releases_gas") != 0,
                                    rs.getString("source")
                            ));
                        }
                    }
                    for (ReactionRecord rec : pending) {
                        insertReaction(
                                rec.name(), rec.reactants(), rec.products(), rec.catalyst(),
                                rec.waterSensitive(), rec.minTempK(), rec.maxTempK(),
                                rec.baseRateMolPerSec(), rec.yieldRatio(), rec.enthalpyKjMol(),
                                rec.releasesGas(), rec.source()
                        );
                        addedReactions++;
                    }
                    // 清理已废弃的假单体 P2O5（已升级为真实金刚烷笼状十氧化四磷 P4O10）与假单体 BH3（已升级为双氢桥乙硼烷 B2H6）
                    st.execute("DELETE FROM reaction_reactants WHERE reaction_id IN (SELECT reaction_id FROM reaction_reactants WHERE reactant_smiles IN ('O=P(=O)OP(=O)=O', 'B'))");
                    st.execute("DELETE FROM reactions WHERE reactants_json LIKE '%O=P(=O)OP(=O)=O%' OR reactants_json LIKE '%\"B\":%' OR products_json LIKE '%\"B\":%'");
                    st.execute("DELETE FROM compounds WHERE smiles IN ('O=P(=O)OP(=O)=O', 'B')");
                    // 同步放宽旧存档中格氏试剂 / NaH / LiAlH4 遇水淬灭的低温下限至 -78°C (195.15 K)
                    st.execute("""
                        UPDATE reactions SET min_temp_k = 195.15
                        WHERE source = 'builtin' AND min_temp_k > 195.15
                          AND (name LIKE '格氏试剂遇水%' OR name LIKE '乙基溴化镁遇水%' OR name LIKE '甲基溴化镁遇水%'
                               OR name LIKE '苄基溴化镁遇水%' OR name LIKE '氢化钠遇水%' OR name LIKE '氢化铝锂 (LiAlH4) 遇水%')
                    """);
                    // 同步校准旧存档中全部内置反应的最新真实反应焓变、温度窗口、水敏/放气标记与无水两步化化学计量
                    st.execute("""
                        UPDATE reactions
                        SET catalyst = COALESCE((SELECT b.catalyst FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), catalyst),
                            min_temp_k = COALESCE((SELECT b.min_temp_k FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), min_temp_k),
                            max_temp_k = COALESCE((SELECT b.max_temp_k FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), max_temp_k),
                            enthalpy_kj = COALESCE((SELECT b.enthalpy_kj FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), enthalpy_kj),
                            water_sensitive = COALESCE((SELECT b.water_sensitive FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), water_sensitive),
                            releases_gas = COALESCE((SELECT b.releases_gas FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), releases_gas),
                            reactants_json = COALESCE((SELECT b.reactants_json FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), reactants_json),
                            products_json = COALESCE((SELECT b.products_json FROM bundled_inorg.reactions b WHERE b.name = reactions.name AND b.source = 'builtin' LIMIT 1), products_json)
                        WHERE source = 'builtin'
                    """);
                    // v37: 清理 4 个已规范化替换的旧纯有机非规范 SMILES 主键
                    st.executeUpdate("DELETE FROM compounds WHERE smiles IN ('OC(c1ccccc1)[Si](C)(C)C', 'O=C(N=[N+]=[N-])c1ccccc1', 'BrC1CCC=CC1', 'C=CCOC(=O)C')");
                    // v37: 移除已两步化替换的 DB#1055-1058 与去重后的冗余内置反应，并清理旧版错误机理的 live 缓存
                    st.execute("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source = 'builtin' AND name IN (
                                '极性反转亲核加成：2-锂代-2-甲基-1,3-二硫戊环 + 苯甲醛 + H2O 制 α-羟基缩硫酮',
                                'Corey-Seebach 亲核加成：2-锂代-2-甲基-1,3-二噻烷 + 苯甲醛 + H2O 制 α-羟基缩硫酮',
                                'Corey-Seebach 亲核加成：2-锂代-1,3-二噻烷 + 苯甲醛 + H2O 制 2-(α-羟基苄基)-1,3-二噻烷',
                                'Corey-Seebach 环氧开环：2-锂代-2-甲基-1,3-二噻烷 + 环氧乙烷 + H2O 制 β-羟基缩硫酮',
                                '碱金属安全销毁：2 金属钠 + 2 乙醇温和放氢制乙醇钠',
                                '碱金属安全销毁：2 金属钠 + 2 甲醇放氢制甲醇钠',
                                'Reimer-Tiemann 甲酰化：苯酚 + 氯仿 + 强碱制水杨醛',
                                'Knoevenagel 缩合脱羧：苯甲醛 + 丙二酸制肉桂酸',
                                'Baeyer-Villiger 氧化：环己酮 + mCPBA 制 ε-己内酯',
                                'Hofmann 酰胺降解：苯甲酰胺 + Br2 + NaOH 制苯胺',
                                'LiAlH4 强还原：乙酸乙酯 · 生成四乙氧基铝酸锂',
                                '乙基溴化镁遇水剧烈淬灭（副反应）',
                                '甲基溴化镁遇水剧烈淬灭（副反应）',
                                '苄基溴化镁遇水剧烈淬灭（副反应）',
                                '氢化钠安全淬灭：NaH + 乙醇放氢制乙醇钠',
                                '氨基 Boc 脱保护：N-Boc-苯胺酸解脱 Boc',
                                '苄醚脱保护：苄基苯基醚 Pd/C 氢解脱苄制苯酚',
                                'Pinacol 重排：频哪醇酸催化重排制频哪酮',
                                'Claisen 重排：烯丙基苯基醚热重排制邻烯丙基苯酚',
                                '二苯乙醇酸重排：苯偶酰强碱重排制二苯乙醇酸',
                                '铵盐中和：氯化铵 + 氢氧化钙',
                                '碱金属安全销毁：2 金属钾 + 2 乙醇放氢制乙醇钾',
                                'Wittig 季鏻盐制备：三苯基膦 + 溴乙烷制乙基三苯基溴化鏻',
                                'Wittig 季鏻盐制备：三苯基膦 + 苄基氯制苄基三苯基氯化鏻',
                                '季鏻盐脱质子生成磷叶立德：甲基三苯基碘化鏻 + 正丁基锂',
                                '季鏻盐脱质子生成磷叶立德：甲基三苯基碘化鏻 + 叔丁基锂',
                                '季鏻盐脱质子生成磷叶立德：三乙基甲基碘化鏻 + 叔丁基锂',
                                '季鏻盐脱质子生成磷叶立德：三乙基甲基碘化鏻 + 正丁基锂',
                                '季鏻盐脱质子生成磷叶立德：乙基三苯基溴化鏻 + 正丁基锂',
                                '季鏻盐脱质子生成磷叶立德：苄基三苯基溴化鏻 + 正丁基锂',
                                '季鏻盐脱质子生成磷叶立德：苄基三乙基溴化鏻 + 叔丁基锂'
                            )
                        )
                    """);
                    st.execute("""
                        DELETE FROM reactions
                        WHERE source = 'builtin' AND name IN (
                            '极性反转亲核加成：2-锂代-2-甲基-1,3-二硫戊环 + 苯甲醛 + H2O 制 α-羟基缩硫酮',
                            'Corey-Seebach 亲核加成：2-锂代-2-甲基-1,3-二噻烷 + 苯甲醛 + H2O 制 α-羟基缩硫酮',
                            'Corey-Seebach 亲核加成：2-锂代-1,3-二噻烷 + 苯甲醛 + H2O 制 2-(α-羟基苄基)-1,3-二噻烷',
                            'Corey-Seebach 环氧开环：2-锂代-2-甲基-1,3-二噻烷 + 环氧乙烷 + H2O 制 β-羟基缩硫酮',
                            '碱金属安全销毁：2 金属钠 + 2 乙醇温和放氢制乙醇钠',
                            '碱金属安全销毁：2 金属钠 + 2 甲醇放氢制甲醇钠',
                            'Reimer-Tiemann 甲酰化：苯酚 + 氯仿 + 强碱制水杨醛',
                            'Knoevenagel 缩合脱羧：苯甲醛 + 丙二酸制肉桂酸',
                            'Baeyer-Villiger 氧化：环己酮 + mCPBA 制 ε-己内酯',
                            'Hofmann 酰胺降解：苯甲酰胺 + Br2 + NaOH 制苯胺',
                            'LiAlH4 强还原：乙酸乙酯 · 生成四乙氧基铝酸锂',
                            '乙基溴化镁遇水剧烈淬灭（副反应）',
                            '甲基溴化镁遇水剧烈淬灭（副反应）',
                            '苄基溴化镁遇水剧烈淬灭（副反应）',
                            '氢化钠安全淬灭：NaH + 乙醇放氢制乙醇钠',
                            '氨基 Boc 脱保护：N-Boc-苯胺酸解脱 Boc',
                            '苄醚脱保护：苄基苯基醚 Pd/C 氢解脱苄制苯酚',
                            'Pinacol 重排：频哪醇酸催化重排制频哪酮',
                            'Claisen 重排：烯丙基苯基醚热重排制邻烯丙基苯酚',
                            '二苯乙醇酸重排：苯偶酰强碱重排制二苯乙醇酸',
                            '铵盐中和：氯化铵 + 氢氧化钙',
                            '碱金属安全销毁：2 金属钾 + 2 乙醇放氢制乙醇钾',
                            'Wittig 季鏻盐制备：三苯基膦 + 溴乙烷制乙基三苯基溴化鏻',
                            'Wittig 季鏻盐制备：三苯基膦 + 苄基氯制苄基三苯基氯化鏻',
                            '季鏻盐脱质子生成磷叶立德：甲基三苯基碘化鏻 + 正丁基锂',
                            '季鏻盐脱质子生成磷叶立德：甲基三苯基碘化鏻 + 叔丁基锂',
                            '季鏻盐脱质子生成磷叶立德：三乙基甲基碘化鏻 + 叔丁基锂',
                            '季鏻盐脱质子生成磷叶立德：三乙基甲基碘化鏻 + 正丁基锂',
                            '季鏻盐脱质子生成磷叶立德：乙基三苯基溴化鏻 + 正丁基锂',
                            '季鏻盐脱质子生成磷叶立德：苄基三苯基溴化鏻 + 正丁基锂',
                            '季鏻盐脱质子生成磷叶立德：苄基三乙基溴化鏻 + 叔丁基锂'
                        )
                    """);
                    // v37: 清理旧存档中早期错误推演的叔卤代烷 SN2、钝化芳环傅克、误定向卤代及同锅加水还原缓存
                    st.execute("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%'
                              AND (
                                  ((name LIKE '%Friedel-Crafts%' OR name LIKE '%Gattermann-Koch%')
                                   AND (reactants_json LIKE '%[N+](=O)[O-]%' OR reactants_json LIKE '%"c1ccncc1"%'))
                                  OR (name LIKE '%芳环催化溴代%' AND products_json LIKE '%Oc1ccc(Br)c(Br)c1%')
                                  OR ((name LIKE '%Williamson%' OR name LIKE '%Kolbe 氰化%' OR name LIKE '%Finkelstein%' OR name LIKE '%Arbuzov%' OR name LIKE '%亲核叠氮化%')
                                      AND (reactants_json LIKE '%CC(C)(C)Br%' OR reactants_json LIKE '%CC(C)(C)Cl%'))
                                  OR (name LIKE '%LiAlH4%' AND reactants_json LIKE '%"O":%' AND name NOT LIKE '%后处理%')
                                  OR (name LIKE '%DIBAL-H%' AND reactants_json LIKE '%"O":%' AND name NOT LIKE '%后处理%')
                                  OR (name LIKE '%Vilsmeier-Haack 甲酰化%' AND reactants_json LIKE '%"O":%')
                                  OR (name LIKE '%DMF 甲酰化制醛%' AND reactants_json LIKE '%"O":%')
                                  OR (name LIKE '%低温硼化制芳硼酸%' AND reactants_json LIKE '%"O":%')
                                  OR (name LIKE '%极性反转亲核加成醛酮%' AND reactants_json LIKE '%"O":%')
                                  OR (name LIKE '%极性反转环氧化物开环%' AND reactants_json LIKE '%"O":%')
                              )
                        )
                    """);
                    st.execute("""
                        DELETE FROM reactions
                        WHERE source LIKE 'live%'
                          AND (
                              ((name LIKE '%Friedel-Crafts%' OR name LIKE '%Gattermann-Koch%')
                               AND (reactants_json LIKE '%[N+](=O)[O-]%' OR reactants_json LIKE '%"c1ccncc1"%'))
                              OR (name LIKE '%芳环催化溴代%' AND products_json LIKE '%Oc1ccc(Br)c(Br)c1%')
                              OR ((name LIKE '%Williamson%' OR name LIKE '%Kolbe 氰化%' OR name LIKE '%Finkelstein%' OR name LIKE '%Arbuzov%' OR name LIKE '%亲核叠氮化%')
                                  AND (reactants_json LIKE '%CC(C)(C)Br%' OR reactants_json LIKE '%CC(C)(C)Cl%'))
                              OR (name LIKE '%LiAlH4%' AND reactants_json LIKE '%"O":%' AND name NOT LIKE '%后处理%')
                              OR (name LIKE '%DIBAL-H%' AND reactants_json LIKE '%"O":%' AND name NOT LIKE '%后处理%')
                              OR (name LIKE '%Vilsmeier-Haack 甲酰化%' AND reactants_json LIKE '%"O":%')
                              OR (name LIKE '%DMF 甲酰化制醛%' AND reactants_json LIKE '%"O":%')
                              OR (name LIKE '%低温硼化制芳硼酸%' AND reactants_json LIKE '%"O":%')
                              OR (name LIKE '%极性反转亲核加成醛酮%' AND reactants_json LIKE '%"O":%')
                              OR (name LIKE '%极性反转环氧化物开环%' AND reactants_json LIKE '%"O":%')
                          )
                    """);
                    // 重建 reaction_reactants 索引以确保内置/规范化键同步
                    st.execute("DELETE FROM reaction_reactants");
                    try (ResultSet rrs = st.executeQuery("SELECT id, reactants_json FROM reactions");
                         PreparedStatement rrIns = connection.prepareStatement(
                                 "INSERT OR IGNORE INTO reaction_reactants (reactant_smiles, reaction_id) VALUES (?, ?)")) {
                        while (rrs.next()) {
                            int rid = rrs.getInt(1);
                            String rj = rrs.getString(2);
                            if (rj == null || rj.isBlank()) continue;
                            Map<String, Double> rmap = GSON.fromJson(rj, MAP_TYPE);
                            if (rmap == null) continue;
                            for (String rsmi : rmap.keySet()) {
                                rrIns.setString(1, rsmi);
                                rrIns.setInt(2, rid);
                                rrIns.addBatch();
                            }
                        }
                        rrIns.executeBatch();
                    }
                    // 同步修复旧存档中由历史 RDKit/Java 缓存的卡宾一锅环丙烷化与卡宾加成反应（放宽低温下限至 -78°C 并校准强放热焓变）
                    st.execute("""
                        UPDATE reactions
                        SET min_temp_k = 195.15,
                            max_temp_k = CASE WHEN max_temp_k > 328.15 THEN 328.15 ELSE max_temp_k END,
                            enthalpy_kj = CASE WHEN name LIKE '%一锅%' THEN -210.0 ELSE -162.0 END
                        WHERE source LIKE 'live_%'
                          AND (name LIKE '%氯仿/NaOH%' OR name LIKE '%氯仿/KOH%' OR name LIKE '%溴仿/NaOH%' OR name LIKE '%溴仿/KOH%'
                               OR name LIKE '%氯仿/叔丁醇钾%' OR name LIKE '%溴仿/叔丁醇钾%'
                               OR name LIKE '%二氯卡宾%环加成%' OR name LIKE '%二溴卡宾%环加成%' OR name LIKE '%亚甲基卡宾%环加成%')
                    """);
                    // v35/v38/v51: 全量清理旧存档中历史 live* 的 Diels-Alder / 异常巨分子聚合 / Claisen / 酰胺误缩合 / 高张力环丙烯 E2 错误缓存
                    st.execute("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%'
                              AND (
                                  name LIKE '%Diels-Alder%'
                                  OR LENGTH(products_json) > 120
                                  OR (name LIKE '%Claisen 酯缩合%' AND reactants_json LIKE '%CCOC(=O)CC(C)=O%')
                                  OR (name LIKE '%亚胺 Schiff 碱%' AND reactants_json LIKE '%CC(=O)Nc1ccccc1%')
                                  OR (name LIKE '%乙酸酐选择性 N-乙酰化%' AND reactants_json LIKE '%CC(=O)Nc1ccccc1%')
                                  OR (name LIKE '%E2 消除%'
                                      AND (products_json LIKE '%ClC1=CC1%'
                                           OR products_json LIKE '%BrC1=CC1%'
                                           OR products_json LIKE '%C1=CC1%'
                                           OR reactants_json LIKE '%ClC1(Cl)CC1%'
                                           OR reactants_json LIKE '%BrC1(Br)CC1%'))
                              )
                        )
                    """);
                    st.execute("""
                        DELETE FROM reaction_products WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%'
                              AND (
                                  name LIKE '%Diels-Alder%'
                                  OR LENGTH(products_json) > 120
                                  OR (name LIKE '%Claisen 酯缩合%' AND reactants_json LIKE '%CCOC(=O)CC(C)=O%')
                                  OR (name LIKE '%亚胺 Schiff 碱%' AND reactants_json LIKE '%CC(=O)Nc1ccccc1%')
                                  OR (name LIKE '%乙酸酐选择性 N-乙酰化%' AND reactants_json LIKE '%CC(=O)Nc1ccccc1%')
                                  OR (name LIKE '%E2 消除%'
                                      AND (products_json LIKE '%ClC1=CC1%'
                                           OR products_json LIKE '%BrC1=CC1%'
                                           OR products_json LIKE '%C1=CC1%'
                                           OR reactants_json LIKE '%ClC1(Cl)CC1%'
                                           OR reactants_json LIKE '%BrC1(Br)CC1%'))
                              )
                        )
                    """);
                    st.execute("""
                        DELETE FROM reactions
                        WHERE source LIKE 'live%'
                          AND (
                              name LIKE '%Diels-Alder%'
                              OR LENGTH(products_json) > 120
                              OR (name LIKE '%Claisen 酯缩合%' AND reactants_json LIKE '%CCOC(=O)CC(C)=O%')
                              OR (name LIKE '%亚胺 Schiff 碱%' AND reactants_json LIKE '%CC(=O)Nc1ccccc1%')
                              OR (name LIKE '%乙酸酐选择性 N-乙酰化%' AND reactants_json LIKE '%CC(=O)Nc1ccccc1%')
                              OR (name LIKE '%E2 消除%'
                                  AND (products_json LIKE '%ClC1=CC1%'
                                       OR products_json LIKE '%BrC1=CC1%'
                                       OR products_json LIKE '%C1=CC1%'
                                       OR reactants_json LIKE '%ClC1(Cl)CC1%'
                                       OR reactants_json LIKE '%BrC1(Br)CC1%'))
                          )
                    """);
                    // v42: 清理旧存档中已废除的 P4O10 脱水制羧酸酐内置反应与历史 live* 缓存
                    st.execute("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE (name LIKE '%P4O10%' OR name LIKE '%十氧化四磷%' OR reactants_json LIKE '%P12OP3%')
                              AND (name LIKE '%制酸酐%' OR name LIKE '%制邻苯二甲酸酐%' OR name LIKE '%制乙酸酐%' OR name LIKE '%制丙酸酐%' OR name LIKE '%制苯甲酸酐%' OR name LIKE '%对称酸酐%')
                        )
                    """);
                    st.execute("""
                        DELETE FROM reaction_products WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE (name LIKE '%P4O10%' OR name LIKE '%十氧化四磷%' OR reactants_json LIKE '%P12OP3%')
                              AND (name LIKE '%制酸酐%' OR name LIKE '%制邻苯二甲酸酐%' OR name LIKE '%制乙酸酐%' OR name LIKE '%制丙酸酐%' OR name LIKE '%制苯甲酸酐%' OR name LIKE '%对称酸酐%')
                        )
                    """);
                    st.execute("""
                        DELETE FROM reactions
                        WHERE (name LIKE '%P4O10%' OR name LIKE '%十氧化四磷%' OR reactants_json LIKE '%P12OP3%')
                          AND (name LIKE '%制酸酐%' OR name LIKE '%制邻苯二甲酸酐%' OR name LIKE '%制乙酸酐%' OR name LIKE '%制丙酸酐%' OR name LIKE '%制苯甲酸酐%' OR name LIKE '%对称酸酐%')
                    """);
                    // v44: 清理旧存档中抗布雷特双高立方烷烯酮 E2 误推演缓存，并规范化内置反应催化剂标签
                    st.execute("""
                        DELETE FROM reaction_reactants WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%'
                              AND (products_json LIKE '%O=C1C2=C3C4C1C1C4C(=O)C3(Br)C21%'
                                   OR (reactants_json LIKE '%O=C1C2C3C4C(=O)C5(Br)C3C1(Br)C5C24%' AND name LIKE '%E2%'))
                        )
                    """);
                    st.execute("""
                        DELETE FROM reaction_products WHERE reaction_id IN (
                            SELECT id FROM reactions
                            WHERE source LIKE 'live%'
                              AND (products_json LIKE '%O=C1C2=C3C4C1C1C4C(=O)C3(Br)C21%'
                                   OR (reactants_json LIKE '%O=C1C2C3C4C(=O)C5(Br)C3C1(Br)C5C24%' AND name LIKE '%E2%'))
                        )
                    """);
                    st.execute("""
                        DELETE FROM reactions
                        WHERE source LIKE 'live%'
                          AND (products_json LIKE '%O=C1C2=C3C4C1C1C4C(=O)C3(Br)C21%'
                               OR (reactants_json LIKE '%O=C1C2C3C4C(=O)C5(Br)C3C1(Br)C5C24%' AND name LIKE '%E2%'))
                    """);
                    st.execute("UPDATE reactions SET catalyst = 'cat:hv' WHERE catalyst = 'hv'");
                    st.execute("UPDATE reactions SET catalyst = 'CC[O-].[Na+]' WHERE catalyst = '[Na+].[O-]CC'");
                    try (PreparedStatement metaPs = connection.prepareStatement(
                            "INSERT OR REPLACE INTO db_meta (key, value) VALUES ('builtin_library_version', ?)")) {
                        metaPs.setString(1, BUILTIN_LIBRARY_VERSION);
                        metaPs.executeUpdate();
                    }
                    // 同步拥挤分子（如苯频哪醇）的最新防重叠 graph_2d
                    st.execute("""
                        UPDATE compounds
                        SET graph_2d = (SELECT b.graph_2d FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles)
                        WHERE smiles = 'OC(c1ccccc1)(c1ccccc1)C(O)(c1ccccc1)c1ccccc1'
                          AND EXISTS (SELECT 1 FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles AND b.graph_2d IS NOT NULL)
                    """);
                    // 原地修复旧存档中含弯折 sp 直线中心（如离线缓存的丙二烯 C=C=C）的 graph_2d
                    repairBentSpGraph2dInPlace(st);
                    // 原地修复旧存档中实时缓存的 3D 笼状/桥环或严重畸变 graph_2d
                    repairDistorted3dGraph2dInPlace(st);
                    // 原地修复旧存档中占位符化合物名称（如 "酮类衍生物 (C10H7Br2ClO2)"、"合成烯烃产物 (...)"）
                    repairPlaceholderCompoundNamesInPlace(st);
                    // v52: 归并旧存档中 8 组分裂重复 SMILES、去重重复内置反应
                    mergeSplitCanonicalSmilesInPlace(st);
                    rebuildReactionProductsIndex();
                } finally {
                    try {
                        st.execute("DETACH DATABASE bundled_inorg");
                    } catch (SQLException ignored) {}
                }
            }
            compoundCache.clear();
            reactionQueryCache.clear();
            reverseQueryCache.clear();
            LOGGER.info("[ChemLab] 已自动向旧存档增量同步内置库 {}，新增 {} 条反应", BUILTIN_LIBRARY_VERSION, addedReactions);
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] 迁移无机金属试剂失败: {}", e.getMessage());
        } finally {
            if (tempBundled != null) {
                try { Files.deleteIfExists(tempBundled); } catch (IOException ignored) {}
            }
        }
    }

    private void repairPlaceholderCompoundNamesInPlace(Statement st) {
        try {
            // 优先使用 bundled_inorg 中的权威中文名覆盖
            try {
                st.execute("""
                    UPDATE compounds
                    SET name_zh = (SELECT b.name_zh FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles)
                    WHERE EXISTS (SELECT 1 FROM bundled_inorg.compounds b WHERE b.smiles = compounds.smiles)
                      AND (name_zh LIKE '%衍生物 (%' OR name_zh LIKE '%衍生物'
                           OR name_zh LIKE '合成%' OR name_zh LIKE '有机化合物 (%'
                           OR name_zh LIKE '有机钠盐 (%' OR name_zh LIKE '硝基有机物 (%'
                           OR name_zh LIKE '芳基重氮盐%' OR name_zh LIKE '%芳基环%'
                           OR name_zh LIKE '%芳基双环%' OR name_zh LIKE '%芳基多环%'
                           OR name_zh LIKE '%环甲烷%' OR name_zh LIKE '%环甲胺%' OR name_zh LIKE '%环甲醇%' OR name_zh LIKE '%环乙烷%' OR name_zh LIKE '%环乙胺%')
                """);
            } catch (SQLException ignored) {}

            List<String[]> toUpdate = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT smiles, name_zh, formula FROM compounds WHERE is_live = 1 OR name_zh LIKE '%衍生物 (%' OR name_zh LIKE '合成%' OR name_zh LIKE '有机化合物 (%' OR name_zh LIKE '芳基重氮盐%' OR name_zh LIKE '%芳基环%' OR name_zh LIKE '%芳基双环%' OR name_zh LIKE '%芳基多环%' OR name_zh LIKE '%环甲烷%' OR name_zh LIKE '%环甲胺%' OR name_zh LIKE '%环甲醇%' OR name_zh LIKE '%环乙烷%' OR name_zh LIKE '%环乙胺%'")) {
                while (rs.next()) {
                    String smi = rs.getString(1);
                    String oldName = rs.getString(2);
                    String formula = rs.getString(3);
                    if (!com.yourmod.chemlab.core.live.ChineseIupacNamer.isPlaceholderName(oldName)) continue;
                    com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph mg =
                            com.yourmod.chemlab.core.live.PureJavaSmilesLayout.parseSmiles(smi);
                    if (mg == null || mg.atoms.isEmpty()) continue;
                    String newName = com.yourmod.chemlab.core.live.ChineseIupacNamer.name(mg, formula);
                    if (newName != null && !newName.isBlank() && !newName.equals(oldName)) {
                        toUpdate.add(new String[]{newName, smi});
                    }
                }
            }
            if (!toUpdate.isEmpty()) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE compounds SET name_zh = ? WHERE smiles = ?")) {
                    for (String[] pair : toUpdate) {
                        ps.setString(1, pair[0]);
                        ps.setString(2, pair[1]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                LOGGER.info("[ChemLab] 已自动修复旧存档中 {} 个占位符化合物的系统中文名", toUpdate.size());
            }
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] 修复旧存档占位符化合物名称时发生异常: {}", e.getMessage());
        }
    }

    /** v52: 归并旧存档中 8 组分裂重复 SMILES，清理重复内置反应与废弃旧化合物行 */
    private void mergeSplitCanonicalSmilesInPlace(Statement st) {
        Map<String, String> mergeMap = Map.of(
                "CCC(=O)C", "CCC(C)=O",
                "Cc1[nH]c2ccccc2c1", "Cc1cc2ccccc2[nH]1",
                "[Cl][Zn][Cl]", "Cl[Zn]Cl",
                "O=C(N=[N+]=[N-])c1ccccc1", "[N-]=[N+]=NC(=O)c1ccccc1",
                "O=C1CCC=C1", "O=C1C=CCC1",
                "O=C1CCCC=C1", "O=C1C=CCCC1",
                "O=C1c2ccccc2C(=O)c2ccccc12", "O=C1c2ccccc2C(=O)c2ccccc21",
                "[O]=[Mn]=[O]", "O=[Mn]=O"
        );
        try {
            List<Object[]> updates = new ArrayList<>();
            Map<String, List<Integer>> builtinBySig = new HashMap<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT id, reactants_json, products_json, catalyst, source FROM reactions ORDER BY id ASC")) {
                while (rs.next()) {
                    int id = rs.getInt(1);
                    String rj = rs.getString(2);
                    String pj = rs.getString(3);
                    String cat = rs.getString(4);
                    String src = rs.getString(5);

                    Map<String, Double> rm = GSON.fromJson(rj, MAP_TYPE);
                    Map<String, Double> pm = GSON.fromJson(pj, MAP_TYPE);
                    if (rm == null || pm == null) continue;

                    boolean changed = false;
                    TreeMap<String, Double> newRm = new TreeMap<>();
                    for (Map.Entry<String, Double> e : rm.entrySet()) {
                        String nk = mergeMap.getOrDefault(e.getKey(), e.getKey());
                        if (!nk.equals(e.getKey())) changed = true;
                        newRm.merge(nk, e.getValue(), Double::sum);
                    }
                    TreeMap<String, Double> newPm = new TreeMap<>();
                    for (Map.Entry<String, Double> e : pm.entrySet()) {
                        String nk = mergeMap.getOrDefault(e.getKey(), e.getKey());
                        if (!nk.equals(e.getKey())) changed = true;
                        newPm.merge(nk, e.getValue(), Double::sum);
                    }
                    String newCat = cat != null ? mergeMap.getOrDefault(cat, cat) : null;
                    if (cat != null && !cat.equals(newCat)) changed = true;

                    String newRj = GSON.toJson(newRm);
                    String newPj = GSON.toJson(newPm);
                    if (changed) {
                        updates.add(new Object[]{newRj, newPj, newCat, newRm.size(), id});
                    }
                    if ("builtin".equals(src)) {
                        String sig = newRj + "|" + newPj + "|" + (newCat == null ? "" : newCat);
                        builtinBySig.computeIfAbsent(sig, k -> new ArrayList<>()).add(id);
                    }
                }
            }
            if (!updates.isEmpty()) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE reactions SET reactants_json = ?, products_json = ?, catalyst = ?, reactant_count = ? WHERE id = ?")) {
                    for (Object[] u : updates) {
                        ps.setString(1, (String) u[0]);
                        ps.setString(2, (String) u[1]);
                        if (u[2] == null) ps.setNull(3, Types.VARCHAR);
                        else ps.setString(3, (String) u[2]);
                        ps.setInt(4, (Integer) u[3]);
                        ps.setInt(5, (Integer) u[4]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            List<Integer> dupIds = new ArrayList<>();
            for (List<Integer> ids : builtinBySig.values()) {
                if (ids.size() > 1) {
                    for (int i = 1; i < ids.size(); i++) {
                        dupIds.add(ids.get(i));
                    }
                }
            }
            if (!dupIds.isEmpty()) {
                try (PreparedStatement delR = connection.prepareStatement("DELETE FROM reactions WHERE id = ?")) {
                    for (int did : dupIds) {
                        delR.setInt(1, did);
                        delR.addBatch();
                    }
                    delR.executeBatch();
                }
            }
            // 删除 8 条已归并的旧重复化合物行（仅当新规范 SMILES 已存在，避免误删唯一条目）
            try (PreparedStatement delC = connection.prepareStatement(
                    "DELETE FROM compounds WHERE smiles = ? AND EXISTS (SELECT 1 FROM compounds c2 WHERE c2.smiles = ?)")) {
                for (Map.Entry<String, String> e : mergeMap.entrySet()) {
                    delC.setString(1, e.getKey());
                    delC.setString(2, e.getValue());
                    delC.addBatch();
                }
                delC.executeBatch();
            }
            // 同步重建 reaction_reactants 索引，确保归并后的底物能被准确检索
            st.execute("DELETE FROM reaction_reactants");
            List<Object[]> rrRows = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("SELECT id, reactants_json FROM reactions")) {
                while (rs.next()) {
                    int rid = rs.getInt(1);
                    Map<String, Double> rm = GSON.fromJson(rs.getString(2), MAP_TYPE);
                    if (rm == null) continue;
                    for (String s : rm.keySet()) rrRows.add(new Object[]{s, rid});
                }
            }
            try (PreparedStatement ins = connection.prepareStatement(
                    "INSERT INTO reaction_reactants (reactant_smiles, reaction_id) VALUES (?, ?)")) {
                for (Object[] row : rrRows) {
                    ins.setString(1, (String) row[0]);
                    ins.setInt(2, (Integer) row[1]);
                    ins.addBatch();
                }
                ins.executeBatch();
            }
            if (!updates.isEmpty() || !dupIds.isEmpty()) {
                LOGGER.info("[ChemLab] v52 旧存档 SMILES 归并完成：重写 {} 条反应，清理 {} 条重复内置反应", updates.size(), dupIds.size());
            }
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] v52 归并旧存档分裂 SMILES 时发生异常: {}", e.getMessage());
        }
    }

    private void repairBentSpGraph2dInPlace(Statement st) {
        try {
            List<String[]> toUpdate = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT smiles, graph_2d FROM compounds WHERE graph_2d IS NOT NULL AND (smiles LIKE '%=%=%' OR smiles LIKE '%#%')")) {
                while (rs.next()) {
                    String smi = rs.getString(1);
                    String g2d = rs.getString(2);
                    if (!hasBentSpCenterJson(g2d)) continue;
                    com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph mg =
                            com.yourmod.chemlab.core.live.PureJavaSmilesLayout.parseSmiles(smi);
                    if (mg == null || mg.atoms.size() < 3) continue;
                    String fixed = com.yourmod.chemlab.core.live.PureJavaSmilesLayout.generateGraph2DJson(mg);
                    if (fixed != null && !fixed.isBlank()) {
                        toUpdate.add(new String[]{fixed, smi});
                    }
                }
            }
            if (!toUpdate.isEmpty()) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE compounds SET graph_2d = ? WHERE smiles = ?")) {
                    for (String[] pair : toUpdate) {
                        ps.setString(1, pair[0]);
                        ps.setString(2, pair[1]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                LOGGER.info("[ChemLab] 已自动修复旧存档中 {} 个弯折 sp 直线中心分子的 2D 结构坐标", toUpdate.size());
            }
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] 修复旧存档 sp 2D 坐标时发生异常: {}", e.getMessage());
        }
    }

    private void repairDistorted3dGraph2dInPlace(Statement st) {
        try {
            List<String[]> toUpdate = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT smiles, graph_2d FROM compounds WHERE is_live = 1 AND graph_2d IS NOT NULL AND graph_2d NOT LIKE '%\"z\"%'")) {
                while (rs.next()) {
                    String smi = rs.getString(1);
                    String g2d = rs.getString(2);
                    com.yourmod.chemlab.core.live.PureJavaSmilesLayout.MolGraph mg =
                            com.yourmod.chemlab.core.live.PureJavaSmilesLayout.parseSmiles(smi);
                    if (mg == null || mg.atoms.size() < 4) continue;
                    boolean is3d = com.yourmod.chemlab.core.live.PureJavaSmilesLayout.is3dCageGraph(mg);
                    if (!is3d && !hasDistortedBondRatioJson(g2d)) continue;
                    String fixed = com.yourmod.chemlab.core.live.PureJavaSmilesLayout.generateGraph2DJson(mg);
                    if (fixed != null && !fixed.isBlank()) {
                        toUpdate.add(new String[]{fixed, smi});
                    }
                }
            }
            if (!toUpdate.isEmpty()) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE compounds SET graph_2d = ? WHERE smiles = ?")) {
                    for (String[] pair : toUpdate) {
                        ps.setString(1, pair[0]);
                        ps.setString(2, pair[1]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                LOGGER.info("[ChemLab] 已自动修复旧存档中 {} 个立体笼状/畸变实时缓存分子的 3D 结构坐标", toUpdate.size());
            }
        } catch (Exception e) {
            LOGGER.warn("[ChemLab] 修复旧存档 3D 笼状坐标时发生异常: {}", e.getMessage());
        }
    }

    private static boolean hasDistortedBondRatioJson(String g2d) {
        try {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(g2d).getAsJsonObject();
            com.google.gson.JsonArray aArr = root.getAsJsonArray("a");
            com.google.gson.JsonArray bArr = root.getAsJsonArray("b");
            if (aArr == null || bArr == null || bArr.size() < 3) return false;
            int n = aArr.size();
            double[] xs = new double[n];
            double[] ys = new double[n];
            for (int i = 0; i < n; i++) {
                com.google.gson.JsonArray a = aArr.get(i).getAsJsonArray();
                xs[i] = a.get(1).getAsDouble();
                ys[i] = a.get(2).getAsDouble();
            }
            double sum = 0.0, maxB = 0.0;
            int cnt = 0;
            for (com.google.gson.JsonElement el : bArr) {
                com.google.gson.JsonArray b = el.getAsJsonArray();
                int u = b.get(0).getAsInt(), v = b.get(1).getAsInt();
                if (u < 0 || u >= n || v < 0 || v >= n) continue;
                double d = Math.hypot(xs[v] - xs[u], ys[v] - ys[u]);
                sum += d;
                if (d > maxB) maxB = d;
                cnt++;
            }
            if (cnt == 0 || sum < 1e-6) return false;
            return (maxB / (sum / cnt)) > 1.55;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean hasBentSpCenterJson(String g2d) {
        try {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(g2d).getAsJsonObject();
            com.google.gson.JsonArray atoms = root.getAsJsonArray("a");
            com.google.gson.JsonArray bonds = root.getAsJsonArray("b");
            if (atoms == null || bonds == null || atoms.size() < 3) return false;
            int n = atoms.size();
            List<List<int[]>> adj = new ArrayList<>(n);
            for (int i = 0; i < n; i++) adj.add(new ArrayList<>());
            for (com.google.gson.JsonElement el : bonds) {
                com.google.gson.JsonArray b = el.getAsJsonArray();
                int u = b.get(0).getAsInt();
                int v = b.get(1).getAsInt();
                int t = b.get(2).getAsInt();
                if (u < 0 || u >= n || v < 0 || v >= n) continue;
                adj.get(u).add(new int[]{v, t});
                adj.get(v).add(new int[]{u, t});
            }
            for (int i = 0; i < n; i++) {
                if (adj.get(i).size() != 2) continue;
                com.google.gson.JsonArray a = atoms.get(i).getAsJsonArray();
                String sym = a.get(0).getAsString();
                int charge = a.size() >= 4 ? a.get(3).getAsInt() : 0;
                int t1 = adj.get(i).get(0)[1];
                int t2 = adj.get(i).get(1)[1];
                boolean isLinear = ((t1 == 3 && t2 == 1) || (t1 == 1 && t2 == 3)
                        || (t1 == 2 && t2 == 2 && (("C".equals(sym) && charge == 0) || ("N".equals(sym) && charge >= 0))));
                if (!isLinear) continue;
                com.google.gson.JsonArray p1 = atoms.get(adj.get(i).get(0)[0]).getAsJsonArray();
                com.google.gson.JsonArray p2 = atoms.get(adj.get(i).get(1)[0]).getAsJsonArray();
                double ax = p1.get(1).getAsDouble() - a.get(1).getAsDouble();
                double ay = p1.get(2).getAsDouble() - a.get(2).getAsDouble();
                double bx = p2.get(1).getAsDouble() - a.get(1).getAsDouble();
                double by = p2.get(2).getAsDouble() - a.get(2).getAsDouble();
                double l1 = Math.hypot(ax, ay);
                double l2 = Math.hypot(bx, by);
                if (l1 < 1e-5 || l2 < 1e-5) continue;
                double cos = Math.max(-1.0, Math.min(1.0, (ax * bx + ay * by) / (l1 * l2)));
                if (Math.toDegrees(Math.acos(cos)) < 165.0) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void seedDefaultsIfEmpty() throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM reactions")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }

        upsertCompound(new CompoundInfo("O", "水", "H2O", 18.015, 373.15, 273.15, 1.00, -1.38, 15.7, 0xA8D8FF, null));
        upsertCompound(new CompoundInfo("CCO", "乙醇", "C2H6O", 46.07, 351.45, 159.05, 0.789, -0.31, 16.0, 0xE8F4FF, null));
        upsertCompound(new CompoundInfo("CC(=O)O", "乙酸", "C2H4O2", 60.05, 391.05, 289.75, 1.049, -0.17, 4.76, 0xF0F5FA, null));
        upsertCompound(new CompoundInfo("CCOC(C)=O", "乙酸乙酯", "C4H8O2", 88.11, 350.25, 189.55, 0.902, 0.73, null, 0xFFFBE0, null));
        upsertCompound(new CompoundInfo("c1ccccc1", "苯", "C6H6", 78.11, 353.25, 278.65, 0.876, 2.13, null, 0xF5F7FF, null));
        upsertCompound(new CompoundInfo("O=[N+]([O-])O", "浓硝酸", "HNO3", 63.01, 356.15, 231.15, 1.51, -0.21, -1.4, 0xFFF2B2, null));
        upsertCompound(new CompoundInfo("O=[N+]([O-])c1ccccc1", "硝基苯", "C6H5NO2", 123.11, 484.05, 278.85, 1.20, 1.85, null, 0xF2DC79, null));
        upsertCompound(new CompoundInfo("O=S(=O)(O)O", "浓硫酸", "H2SO4", 98.08, 610.15, 283.15, 1.83, -1.4, -3.0, 0xF0F0E8, null));
        upsertCompound(new CompoundInfo("O=S(=O)(O)C(F)(F)F", "三氟甲磺酸 (TfOH)", "CHF3O3S", 150.08, 435.15, 233.15, 1.696, -0.4, -14.7, 0xEDF4F8, null));

        insertReaction(
                "费歇尔酯化：合成乙酸乙酯",
                Map.of("CCO", 1.0, "CC(=O)O", 1.0),
                Map.of("CCOC(C)=O", 1.0, "O", 1.0),
                "acid:fischer_esterification", false, 333.15, 393.15, 0.04, 0.78, -10.0, false, "builtin"
        );
    }
}
