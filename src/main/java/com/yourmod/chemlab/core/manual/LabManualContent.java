package com.yourmod.chemlab.core.manual;

import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.RegistryObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * ChemLab 有机化学实验室操作手册数据仓库（无客户端依赖，可在服务端与离线单元测试中安全加载）：
 * 收录 8 大分类共 44 个核心条目，覆盖全部实验仪器、磨口配件、管路、波谱分析仪、安全设施与手持工具。
 */
public final class LabManualContent {
    private LabManualContent() {}

    public enum Category {
        GUIDE("入门", "快速入门与经典实验流程"),
        VESSELS("容器", "反应与接收容器"),
        THERMAL("温控", "加热、冷却、搅拌与光化学"),
        GLASSWARE("玻璃", "磨口玻璃与搅拌配件"),
        SEPARATION("分离", "分离纯化与干燥系统"),
        VACUUM_GAS("气路", "真空、气体钢瓶与管路"),
        ANALYTICS("分析", "表征与现代波谱仪器"),
        FACILITIES("设施", "安全设施与手持工具");

        private final String shortLabel;
        private final String fullTitle;

        Category(String shortLabel, String fullTitle) {
            this.shortLabel = shortLabel;
            this.fullTitle = fullTitle;
        }

        public String shortLabel() { return shortLabel; }
        public String fullTitle() { return fullTitle; }
    }

    public record ManualEntry(
            String id,
            Category category,
            String title,
            String subtitle,
            Supplier<ItemStack> iconSupplier,
            String specs,
            String summary,
            List<String> steps,
            List<String> tips
    ) {
        public boolean matches(String queryLower) {
            if (queryLower == null || queryLower.isEmpty()) return true;
            if (title.toLowerCase(Locale.ROOT).contains(queryLower)) return true;
            if (subtitle.toLowerCase(Locale.ROOT).contains(queryLower)) return true;
            if (specs.toLowerCase(Locale.ROOT).contains(queryLower)) return true;
            if (summary.toLowerCase(Locale.ROOT).contains(queryLower)) return true;
            for (String s : steps) {
                if (s.toLowerCase(Locale.ROOT).contains(queryLower)) return true;
            }
            for (String t : tips) {
                if (t.toLowerCase(Locale.ROOT).contains(queryLower)) return true;
            }
            return false;
        }
    }

    private static List<ManualEntry> ALL_ENTRIES;
    private static Map<Category, List<ManualEntry>> BY_CATEGORY;

    private static Supplier<ItemStack> icon(RegistryObject<Item> item) {
        return () -> new ItemStack(item.get());
    }

    private static void ensureInit() {
        if (ALL_ENTRIES != null) return;
        List<ManualEntry> list = new ArrayList<>();

        // ==================== 1. 入门与经典流程 ====================
        list.add(new ManualEntry(
                "guide_realistic_synthesis", Category.GUIDE,
                "真实合成与波谱解锁", "默认开启 · 双谱表征机制",
                icon(ModItems.NMR_SPECTROMETER),
                "杂质 ≤ 5% · NMR + FTIR · 指令开关",
                "开启「真实合成」模式（默认开启）后，凡创造模式物品栏中未预置的新合成产物，在完成表征解锁前均会隐藏其 2D 结构式、SMILES、分子式、名称与全部物性（如沸点、熔点、分子量、logP），高度还原真实有机合成科研流程。",
                List.of(
                        "先通过蒸馏、分液、抽滤、重结晶、升华或硅胶柱层析将目标产物纯化，使主组分摩尔占比 ≥ 95%（杂质含量 ≤ 5%）。",
                        "手持纯化后的试剂瓶、试管或气体钢瓶，依次右键「600 MHz 核磁共振仪」与「FTIR 红外光谱仪」完成两次测谱（顺序不限）。",
                        "集齐 NMR + FTIR 后立即全服解锁该分子，此后所有界面均完整显示其结构式、名称与物性。",
                        "使用指令 /chemlab realsyn <on|off|status|unlock <分子>|reset> 可随时查看进度、切换开关或手动解锁/重置。"
                ),
                List.of(
                        "混合物（杂质 > 5%）测核磁或红外仍可查看谱图，但不会记录任何解锁进度。",
                        "若样品中主组分已解锁而未知痕量杂质 ≤ 5%，同样无法单独解锁该杂质。",
                        "关闭开关不会丢失本存档已解锁的分子记录，重新开启后进度保留。"
                )
        ));

        list.add(new ManualEntry(
                "guide_basics", Category.GUIDE,
                "加料、取样与搅拌", "实验室通用基础操作",
                icon(ModItems.REAGENT_BOTTLE),
                "通用容器 · 催化剂包 · 磁子",
                "模组内所有烧瓶、烧杯、锥形瓶与接收器均使用真实的物质的量（mol）、内温与反应平衡体系。试剂瓶保存混合物 NBT，可自由在任意容器之间转移与分析。",
                List.of(
                        "手持装有试剂的「试剂瓶」右键烧瓶/烧杯/三颈烧瓶即可倒入物料。",
                        "手持「空试剂瓶」右键容器即可将当前混合产物或馏分抽取装瓶。",
                        "手持「化学催化剂包」右键烧瓶可加入 Pd/C、FeBr3、AlCl3、Raney Ni 等催化剂。",
                        "放入任意「PTFE 磁力搅拌子」后置于电热套或磁力搅拌器上开启搅拌，可显著加快反应与溶解速率。",
                        "空手右键容器打开实时控制台，查看组分、内温、沸点、催化剂与当前进行的反应。"
                ),
                List.of(
                        "蒸馏与挥发均严格以容器内温为准，而非下方热源设定温度。",
                        "有机反应多为可逆平衡，可结合 Dean-Stark 分水器或蒸出产物推动平衡右移。",
                        "用「PTFE 磁子回收棒」右键烧瓶可无损吸出磁子。"
                )
        ));

        list.add(new ManualEntry(
                "guide_distill", Category.GUIDE,
                "常压与减压蒸馏", "经典分离提纯全套搭建",
                icon(ModItems.DISTILLATION_HEAD),
                "蒸馏头 · 直冷 · 牛角管/猪头 · 冷阱",
                "常压蒸馏适用于热稳定且沸点差异明显的液体混合物；高沸点或热敏化合物请改用克莱森减压蒸馏套件配合深冷冷阱与真空泵。",
                List.of(
                        "在电热套/水浴/油浴上放置圆底或三颈烧瓶，装入待蒸馏混合物。",
                        "常压：烧瓶顶口安装「75° 磨口蒸馏头」，再接「直形冷凝管」；减压：改用「克莱森蒸馏头（带防暴沸毛细管）」。",
                        "用「实验室胶皮管」连接【实验水槽/循环水泵冷却口】↔【冷凝管】通入冷却水。",
                        "在蒸馏输出端旁摆放「蒸馏接收瓶（加装 105° 牛角管）」或「三口猪头真空分馏接收器」，自动对接接收馏分。",
                        "减压蒸馏时用胶皮管串联【旋片油泵/循环水泵】↔【深冷冷阱】↔【猪头接收器/蒸馏体系】，降低系统气压即可显著压低沸点。"
                ),
                List.of(
                        "蒸馏近沸点相近的混合物时，优先选用「刺形分馏柱」提升理论塔板数。",
                        "乙硼烷 (B2H6) 等极低沸点气态产物必须通过「深冷冷阱」低温捕集收集。",
                        "三口猪头可旋转 3 档切换 #1 前馏分 / #2 主馏分 / #3 尾馏分。"
                )
        ));

        list.add(new ManualEntry(
                "guide_airfree", Category.GUIDE,
                "无水无氧合成", "手套箱、Schlenk 线与翻口塞",
                icon(ModItems.GLOVEBOX),
                "Ar/N2 惰气 · <0.1 ppm 水氧",
                "格氏试剂、正丁基锂 (n-BuLi)、叔丁基锂 (t-BuLi)、氢化铝锂 (LiAlH4) 等强水氧敏感试剂必须在无水无氧环境下操作，否则会剧烈分解或失活。",
                List.of(
                        "方案 A（手套箱）：放置 5×2×4 或 10×2×4 无水无氧手套箱，用「厚壁高压导气橡胶管」接入高纯 Ar/N2 钢瓶并开阀；空手右键开 PLC 启动净化，待 H2O/O2 < 0.1 ppm 后直接把烧瓶/仪器放进腔内。",
                        "方案 B（Schlenk 双排管）：上排用普通胶皮管接真空泵/油泵，下排用厚壁导气管接 Ar/N2 钢瓶，执行 3 次抽充置换（3/3）后自动保护周围 3 格内全部烧瓶。",
                        "封闭加料：烧瓶顶口装「气密橡胶翻口塞」，副手持隔膜试剂瓶，主手持「气密玻璃注射器」右键翻口塞即可无破气定量注入。"
                ),
                List.of(
                        "往手套箱内摆放烧瓶、电热套或气瓶时直接手持方块右键台面，不会误弹 PLC 界面。",
                        "高活性有机锂与格式试剂强烈建议配合「丙酮-干冰浴 (-78°C)」压温控制。"
                )
        ));

        list.add(new ManualEntry(
                "guide_pressure", Category.GUIDE,
                "加压氢化与收气", "高压反应釜与多路钢瓶进气",
                icon(ModItems.AUTOCLAVE),
                "≤350°C · ≤15 MPa · 多路钢瓶",
                "316L 高压反应釜专用于催化加氢（如 Raney Ni / Pd-C）、羰基化与高温高压有机合成，支持同时接入多路高压气体钢瓶并将生成的气体回收至空钢瓶。",
                List.of(
                        "摆放「316L 高压反应釜」，加入底物、溶剂与催化剂（如 Raney Ni）。",
                        "用「厚壁高压导气橡胶管」将 H2 / CO / NH3 等原料钢瓶接入反应釜并开启钢瓶主阀。",
                        "若反应会产生目标气态产物，再拿一只「空气体钢瓶」用厚壁导气管连到反应釜：系统会自动将其设为「收气充装」模式并开启进气阀。",
                        "右键反应釜控制台设定目标温度（最高 350°C）与工作压力（最高安全值 15 MPa），反应完成后先泄压再取料。"
                ),
                List.of(
                        "多路进气最多同时连接多个钢瓶，潜行手持厚壁导气管右键可逐根拔除。",
                        "切勿将强氧化性气体与高浓度可燃气体在高温高压下随意混充。"
                )
        ));

        list.add(new ManualEntry(
                "guide_safety", Category.GUIDE,
                "光化学与安全红线", "危险品防护与防爆规范",
                icon(ModItems.PHOTOCHEM_LAMP),
                "UV 照射 · 爆燃防护 · 强碱淬灭",
                "模组还原了真实有机实验室的危险化学特性：含能重氮/叠氮物、遇水自燃碱金属、自燃有机锂与催泪性 α-卤代酮均须严格遵循安全规范。",
                List.of(
                        "光催化自由基反应：在烧瓶旁 3 格内摆放「光化学反应灯」并开机（254nm 高压汞灯等），即可触发丙酮/烷烃/苄位光卤代、苯频哪醇偶联及 [2+2] 光环加成。",
                        "重氮盐与叠氮化物：严禁敞口高温放置或用研钵研磨，必须置于冰水浴 (0°C) 或通风橱（玻璃拉下至半开/全关）内操作。",
                        "叔丁基锂/正丁基锂淬灭：低温 (-78°C) 惰性气氛下缓慢滴加异丙醇淬灭，切勿直接倒水！",
                        "催泪性产物（一氯丙酮/溴丙酮/苯甲酰氯）：务必置于连通排风风扇的大型/超大型通风橱内进行。"
                ),
                List.of(
                        "严禁向燃着的酒精灯添加乙醇；需先盖帽熄灭。",
                        "炉温 ≥120°C 的马弗炉坩埚严禁徒手夹取，必须使用「不锈钢坩埚钳」。",
                        "金属钠/钾等碱金属遇水会剧烈反应放热放氢，注意隔绝水分。"
                )
        ));

        // ==================== 2. 反应与接收容器 ====================
        list.add(new ManualEntry(
                "vessel_flask", Category.VESSELS,
                "圆底反应烧瓶", "最核心的单口反应容器",
                icon(ModItems.REACTION_FLASK),
                "单磨口 · 实时动力学 · 多管路兼容",
                "圆底反应烧瓶是模组最常用的合成容器，自动匹配半砖实验台/水槽/通风橱/手套箱与电热套加热碗高度，支持完整的热力学平衡、多反应并发与蒸发蒸馏。",
                List.of(
                        "直接放在实验台、电热套、水浴/油浴/低温恒温槽、冰水浴或丙酮-干冰浴正上方即可联动控温。",
                        "顶口可安装：直形/球形/蛇形冷凝管、75°/克莱森蒸馏头、刺形分馏柱、Dean-Stark 分水器、恒压滴液漏斗、干燥管、翻口塞、顶置搅拌器或玻璃塞。",
                        "可用「实验室胶皮管」连接冷却水或真空泵，也可用「厚壁导气管」连接气体钢瓶。",
                        "空手右键打开实时分析控制台，查看组分、内温、气压、催化剂及启停按钮。"
                ),
                List.of(
                        "烧瓶支持并行发生多个化学反应及物理蒸发/冷凝过程。",
                        "装有翻口塞时需用「气密玻璃注射器」穿刺加料/取样。"
                )
        ));

        list.add(new ManualEntry(
                "vessel_three_neck", Category.VESSELS,
                "三颈圆底烧瓶", "多口同步合成反应容器",
                icon(ModItems.THREE_NECK_FLASK),
                "左/中/右 3 独立磨口 · 恒压滴加",
                "三颈烧瓶拥有左、中、右三个独立磨口，可同时装配回流冷凝管、恒压滴液漏斗与温度计/塞子/干燥管，完美复刻标准有机多步合成装置。",
                List.of(
                        "右键安装磨口玻璃配件：推荐左口装「恒压滴液漏斗」，中口装「球形/蛇形冷凝管」或「蒸馏头」，右口装「翻口塞/干燥管/玻璃塞」。",
                        "潜行 + 手持「试剂瓶」右键三颈烧瓶，可将试剂装入恒压滴液漏斗的滴液槽。",
                        "打开控制台后可独立控制滴加启停、拆装任意接口以及切换密闭状态与温度调试。"
                ),
                List.of(
                        "三颈烧瓶同样兼容通风橱、手套箱、Schlenk 线及多路气瓶进气。",
                        "放置时自动根据玩家朝向对齐操作面。"
                )
        ));

        list.add(new ManualEntry(
                "vessel_autoclave", Category.VESSELS,
                "316L 高压反应釜", "耐高压耐腐蚀合成釜",
                icon(ModItems.AUTOCLAVE),
                "≤350°C · 安全耐压 15 MPa · 多路进气",
                "不锈钢 316L 釜体支持高温高压气液固三相催化反应，配备独立温控与压力调节面板，可同时连接多只气体钢瓶。",
                List.of(
                        "手持试剂瓶倒入底物与溶剂，手持催化剂包投入 Raney Ni 或 Pd/C 等催化剂。",
                        "使用「厚壁高压导气橡胶管」将 1 个或多个原料钢瓶连至反应釜进气口。",
                        "如需收集反应生成的气体，将「空气体钢瓶」用厚壁导气管连上反应釜即可自动进入收气充装模式。",
                        "空手右键打开控制台设置目标温度与压力，完成反应后先降压至常压再取出产物。"
                ),
                List.of(
                        "常规压力调节上限 12 MPa，绝对安全耐压 15 MPa。",
                        "与普通玻璃烧瓶相比，釜体可安全耐受较高 H2/CO/NH3 压力。"
                )
        ));

        list.add(new ManualEntry(
                "vessel_receivers", Category.VESSELS,
                "蒸馏接收瓶 & 猪头", "常压/减压馏分收集器",
                icon(ModItems.RECEIVING_FLASK),
                "牛角管对接 · 3 档旋转切馏分",
                "「蒸馏接收瓶」用于常压蒸馏收集单个馏分；「三口猪头真空分馏接收器」自带 3 个接收瓶（前/主/尾），适合减压精密分馏切段收集。",
                List.of(
                        "蒸馏接收瓶：置于冷凝管出口旁，手持「105° 蒸馏接收管（牛角管）」右键装上后自动对接蒸馏源。",
                        "三口猪头：可经胶皮管接冷阱/真空泵保持减压，在 UI 或右键中旋转切换 #1 前馏分 / #2 主馏分 / #3 尾馏分。",
                        "手持「空试剂瓶」右键接收瓶或猪头，即可将当前收集到的馏分完整抽取装瓶。"
                ),
                List.of(
                        "支持收集混合馏分后重新倒入烧瓶或旋蒸进行二次分离。",
                        "UI 面板可直观查看牛角管装配状态、对接状态与真空度。"
                )
        ));

        list.add(new ManualEntry(
                "vessel_glassware", Category.VESSELS,
                "茄形/锥形/烧杯/容量瓶", "常规台面玻璃器皿",
                icon(ModItems.LAB_BEAKER),
                "溶解 · 搅拌 · 定容 · 刮取固体",
                "覆盖实验室四大基础台面器皿：硼硅烧杯（配液溶解）、锥形瓶（滴定振荡）、茄形烧瓶（旋蒸收样/刮取固体）、精密容量瓶（定容配液）。",
                List.of(
                        "右键任意烧杯/锥形瓶/茄形瓶/容量瓶即可打开容器界面查看成分与温度。",
                        "手持试剂瓶右键倒入物料，手持「硼硅玻璃棒」右键烧杯或烧瓶可手动搅拌加速溶解。",
                        "茄形烧瓶蒸干后得到固体产物时，手持「不锈钢刮刀」右键可完整刮取装瓶。"
                ),
                List.of(
                        "物质溶解遵循真实溶剂极性溶解度（例如季戊四醇溶于水但不溶于丙酮）。",
                        "所有玻璃器皿均自动贴合半砖实验台高度。"
                )
        ));

        list.add(new ManualEntry(
                "vessel_tubes", Category.VESSELS,
                "试管架 / 试管 / 离心管", "微量小试与快速表征容器",
                icon(ModItems.TEST_TUBE_RACK),
                "6 孔插放 · 可视液面 · 直接送检",
                "六孔试管架可同时插放最多 6 支硼硅玻璃试管或带刻度锥底离心管，实时渲染液位颜色，试管可直接用于涡旋、超声和光谱分析。",
                List.of(
                        "手持空试管或装样试管/离心管右键试管架即可插入孔位。",
                        "右键试管架控制台可查看全部 6 个孔位的液体颜色、物种与物质的量。",
                        "手持装有待测物的试管直接右键 FTIR / GC-MS / 600 MHz NMR / 涡旋振荡器 / 超声波清洗仪即可操作。"
                ),
                List.of(
                        "小试验证反应或表征产物时，试管比大烧瓶更省样便捷。"
                )
        ));

        list.add(new ManualEntry(
                "vessel_ceramic", Category.VESSELS,
                "陶瓷坩埚与研钵研杵", "高温煅烧与固体研磨",
                icon(ModItems.MORTAR_PESTLE),
                "3 步研细 · 耐高温陶瓷",
                "陶瓷研钵用于将块状固体研磨成均匀细粉以提升反应与熔点测定精度；耐高温陶瓷坩埚配合马弗炉完成 ≥550°C 的高温煅烧。",
                List.of(
                        "研钵：手持固体试剂瓶右键装入，在 UI 中点击「研磨一步」完成 3/3 研细，再用「不锈钢刮刀」刮出装瓶。",
                        "坩埚：手持试剂瓶装样后用「坩埚钳」夹取放入马弗炉，高温煅烧后取出移入「玻璃干燥器」冷却。",
                        "冷却后可放在分析天平上精确称重。"
                ),
                List.of(
                        "严禁在研钵中研磨干燥的重氮盐、叠氮盐等撞击敏感含能物！",
                        "坩埚温度 ≥70°C 会有灼热提示，≥120°C 必须用坩埚钳操作。"
                )
        ));

        // ==================== 3. 温控与光化学 ====================
        list.add(new ManualEntry(
                "thermal_mantle", Category.THERMAL,
                "磁力控温电热套", "圆底烧瓶专用加热碗",
                icon(ModItems.HEATING_MANTLE),
                "25 ~ 350°C · 300/600/900/1200 RPM",
                "贴合圆底烧瓶底部的弧形纤维电热套，同时集成磁力搅拌器，加热均匀且支持高沸点有机合成。",
                List.of(
                        "将圆底烧瓶或三颈烧瓶直接放在电热套上方，自动嵌合进加热碗内。",
                        "空手右键电热套打开 UI，调节目标温度（25~350°C）并开关磁力搅拌。",
                        "在 300 / 600 / 900 / 1200 RPM 之间循环切换搅拌转速。"
                ),
                List.of(
                        "记得在烧瓶内投入「PTFE 磁力搅拌子」，搅拌功能才会实际起效。",
                        "可与上方烧瓶联动，在控制台界面实时查看烧瓶内温。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_hotplate", Category.THERMAL,
                "加热磁力搅拌器", "平底/烧杯通用加热台",
                icon(ModItems.HOTPLATE_STIRRER),
                "25 ~ 380°C · 300~1500 RPM",
                "平顶耐腐陶瓷面板加热磁力搅拌器，适合烧杯、锥形瓶、烧瓶及溶剂溶解混匀操作，最高温度可达 380°C。",
                List.of(
                        "将烧杯、锥形瓶或烧瓶放置在加热盘正上方。",
                        "右键打开控制台设定温度（25~380°C）、开关加热与搅拌电源。",
                        "切换搅拌转速档位（最高 1500 RPM）。"
                ),
                List.of(
                        "电源关闭时上方容器自动回落至室温 25°C。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_baths", Category.THERMAL,
                "恒温水浴锅 & 油/沙浴", "温和恒温与高温均匀加热",
                icon(ModItems.WATER_BATH),
                "水浴 25~100°C · 硅油 ≤220°C · 沙浴 ≤400°C",
                "恒温水浴锅控温柔和、绝无局部过热冲料；硅油浴/沙浴锅支持一键切换介质，既能胜任 100~220°C 回流蒸馏，也能切换石英沙浴直达 400°C。",
                List.of(
                        "将反应容器放置在浴锅正上方。",
                        "右键打开控制台调节目标温度并开启加热电源。",
                        "使用油浴/沙浴锅时，点击模式按钮可在「硅油 (≤220°C)」与「沙浴 (≤400°C)」间切换。"
                ),
                List.of(
                        "低沸点酯化、水解或温和重排推荐使用恒温水浴锅防暴沸。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_chiller", Category.THERMAL,
                "低温恒温槽", "0~25°C 精准制冷控温",
                icon(ModItems.CHILLER_BATH),
                "-20 ~ 50°C · 压缩机制冷 + 磁力搅拌",
                "专为 0~25°C 区间与轻度低温反应设计的压缩机制冷恒温循环槽，填补了冰水浴与室温加热台之间的温控空白，同时自带磁力搅拌。",
                List.of(
                        "将反应烧瓶或烧杯放在低温恒温槽正上方。",
                        "右键打开控制台设定目标温度（-20 ~ 50°C），默认即开启制冷恒温。",
                        "开启磁力搅拌并按需调节 RPM 转速。"
                ),
                List.of(
                        "非常适合控制温和放热反应（如 5°C、10°C、15°C 控温酰化/重氮化或低温结晶）。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_ice", Category.THERMAL,
                "冰水浴 / 低温冷却浴", "0°C 冰水与低温压温冷浴",
                icon(ModItems.ICE_BATH),
                "冷媒多档切换 · 强放热压温",
                "非压缩机式冷浴槽，可快速装填/切换冰水等不同冷浴配方，用于重氮化制备、强放热反应压温与低温重结晶析晶。",
                List.of(
                        "将烧瓶或烧杯放在冰水浴正上方。",
                        "右键打开控制台切换冷浴档位或开关冷媒装填状态。",
                        "控制台下方可实时查看上方反应容器的当前内温与物质的量。"
                ),
                List.of(
                        "需要 -78°C 超低温时请改用「丙酮-干冰浴锅」。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_dry_ice", Category.THERMAL,
                "丙酮-干冰浴锅 (-78°C)", "超低温深冷与干冰补料",
                icon(ModItems.DRY_ICE_ACETONE_BATH),
                "-78°C 深度冷却 · 低温磁力搅拌",
                "使用固态干冰 (CO2) 与丙酮（或其他低温溶剂配方）配制 -78°C 深冷浴，内置低温磁力搅拌，是有机锂 (n-BuLi / t-BuLi) 与立体选择性低温反应的必备设备。",
                List.of(
                        "摆放浴锅后将反应烧瓶置于正上方。",
                        "右键打开控制台查看干冰百分比与溶剂液位，切换冷浴配方并开启低温磁力搅拌。",
                        "当干冰消耗偏低时，手持「干冰 (固态 CO2)」右键浴锅补加维持 -78°C。"
                ),
                List.of(
                        "操作正丁基锂/叔丁基锂时务必配合无水无氧环境（手套箱或 Schlenk 线）。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_flame_furnace", Category.THERMAL,
                "酒精灯 & 高温马弗炉", "火焰加热与 1200°C 煅烧炉",
                icon(ModItems.MUFFLE_FURNACE),
                "酒精灯 185°C · 马弗炉 ≤1200°C",
                "酒精灯适合搭配铁架台进行传统温和火焰加热；高温箱式马弗炉专用于 ≥550°C 的无机氧化物制备、灰化与催化剂高温煅烧。",
                List.of(
                        "酒精灯：置于「铁架台」正下方，右键点火/盖帽熄灭；熄灭后手持「乙醇试剂瓶」右键补加燃料（上限 3.00 mol）。",
                        "马弗炉：手持装有样品的「陶瓷坩埚」右键装入炉膛，打开控制台开启程序升温。",
                        "炉温 ≥550°C 自动开始煅烧，结束后用「不锈钢坩埚钳」取出移入干燥器冷却。"
                ),
                List.of(
                        "严禁向燃着的酒精灯添加乙醇！",
                        "炉温 ≥120°C 时严禁徒手取坩埚。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_photochem", Category.THERMAL,
                "光化学反应灯 (UV)", "自由基光催化与光环加成光源",
                icon(ModItems.PHOTOCHEM_LAMP),
                "高压汞灯/UV · 照射半径 3 格",
                "专用光化学反应器光源，提供可控 hν 辐射（含 254nm UVC 等波段），驱动自由基取代、光还原偶联与周环光反应。",
                List.of(
                        "将光化学反应灯摆放在反应烧瓶周围 3 格范围内。",
                        "右键打开控制台开启电源并切换照射波段（页面实时显示当前覆盖的容器数）。",
                        "适用反应：丙酮+Cl2（一氯丙酮）、烷烃/苄位光卤代、NBS 烯丙/苄位溴代、苯+Cl2 加成、苯频哪醇偶联、[2+2] 光环加成。"
                ),
                List.of(
                        "暗处加 FeCl3 走芳环亲电取代；开灯 hν 则走侧链自由基卤代！",
                        "254nm UVC 属强紫外辐射，建议在大型通风橱内操作。"
                )
        ));

        list.add(new ManualEntry(
                "thermal_disperse", Category.THERMAL,
                "涡旋振荡器 & 超声波仪", "瞬间混匀与超声分散助溶",
                icon(ModItems.ULTRASONIC_BATH),
                "涡旋 2800 RPM · 超声 40 kHz",
                "台式涡旋振荡器用于快速打散试管/离心管微相分层；40 kHz 超声波清洗仪通过空化效应加速难溶固体溶解并脱除溶剂溶解氧。",
                List.of(
                        "涡旋振荡器：手持试管、离心管或试剂瓶右键触压式振荡头立即高速混匀。",
                        "超声波清洗仪：右键打开控制台开启 40 kHz 超声，再手持试剂瓶或试管右键水浴槽处理。"
                ),
                List.of(
                        "配置液相或做水氧敏感反应前，可用超声脱除溶剂中的溶解氧。"
                )
        ));

        // ==================== 4. 磨口玻璃与搅拌配件 ====================
        list.add(new ManualEntry(
                "glass_condensers", Category.GLASSWARE,
                "直形/球形/蛇形冷凝管", "蒸馏与回流专用玻璃冷凝器",
                icon(ModItems.CONDENSER_LIEBIG),
                "直形蒸馏 · 球形回流 · 蛇形深冷",
                "三种经典标准磨口冷凝管分别对应蒸馏收集、常规回流与极低沸点深冷回流，必须通过胶皮管接入冷却水源方可发挥冷凝效果。",
                List.of(
                        "直形冷凝管：接在蒸馏头或克莱森蒸馏头上，冷凝并收集蒸气。",
                        "球形冷凝管：垂直装在烧瓶顶口，串珠球泡防液泛，适合沸点 ≥50°C 溶剂无损回流。",
                        "蛇形冷凝管：超大螺旋换热面积，适合乙醚/二氯甲烷等低沸点溶剂 100% 零损耗深冷回流。",
                        "用「实验室胶皮管」连接【实验水槽/循环水泵冷却口】↔【冷凝管】通水。"
                ),
                List.of(
                        "冷凝管必须接通冷却水！未通水回流时低沸点组分会持续挥发逃逸。"
                )
        ));

        list.add(new ManualEntry(
                "glass_distill_heads", Category.GLASSWARE,
                "蒸馏头/分馏柱/牛角管", "精馏与减压蒸馏玻璃件",
                icon(ModItems.CLAISEN_HEAD),
                "75° 蒸馏头 · 克莱森 · 刺形柱 · 105° 牛角管",
                "完整的磨口蒸馏接头家族，按实验沸点与热敏性灵活组合。",
                List.of(
                        "75° 磨口蒸馏头：装于烧瓶顶口，接直形冷凝管进行常规常压蒸馏。",
                        "克莱森蒸馏头：双颈含毛细管防暴沸结构，专用于减压蒸馏高沸点/易爆沸物料。",
                        "刺形分馏柱：多级刺形凸起等效多块理论塔板，适合分离沸点接近的混合物。",
                        "105° 牛角管（蒸馏接收管）：装在「蒸馏接收瓶」上用于自动承接冷凝馏分。"
                ),
                List.of(
                        "不要将直形冷凝管直接硬接在不带接口的普通塞子上，务必经蒸馏头转接。"
                )
        ));

        list.add(new ManualEntry(
                "glass_funnel_ds", Category.GLASSWARE,
                "滴液漏斗 & 分水器", "恒压滴加与共沸除水配件",
                icon(ModItems.DROPPING_FUNNEL),
                "侧支压力平衡 · 共沸带水",
                "恒压滴液漏斗用于在密闭/回流体系下缓慢匀速滴加放热试剂；Dean-Stark 分水器通过甲苯/苯共沸带水实时移除反应生成的水。",
                List.of(
                        "恒压滴液漏斗：装在单口烧瓶或三颈烧瓶任一口上，潜行 + 手持试剂瓶右键烧瓶即可装入滴液槽，打开控制台启停滴加。",
                        "Dean-Stark 分水器：装在酯化、缩醛或缩合反应的烧瓶顶口，实时分离生成的水，强效推动可逆反应平衡向产物移动。"
                ),
                List.of(
                        "强放热酰化、硝化与滴加淬灭操作强烈推荐使用恒压滴液漏斗。"
                )
        ));

        list.add(new ManualEntry(
                "glass_stoppers", Category.GLASSWARE,
                "塞子/干燥管/顶置搅拌", "密闭、防潮与强力搅拌",
                icon(ModItems.RUBBER_SEPTUM),
                "玻璃塞 · 干燥管 · 翻口塞 · 搅拌桨",
                "四大实用顶口磨口功能件，覆盖密封、吸潮防护、穿刺进样与高黏度大体积强力搅拌。",
                List.of(
                        "磨口玻璃塞：物理密封防溶剂挥发，形成密闭反应环境。",
                        "硅胶防潮干燥管：隔绝空气湿气，保护对水敏感的敞口回流体系。",
                        "气密橡胶翻口塞：配合「气密玻璃注射器」无破气穿刺加料/取样，保持无水无氧。",
                        "顶置机械搅拌器：无需磁子即可大扭矩搅拌高黏度或大体积体系，反应显著提速。"
                ),
                List.of(
                        "装有翻口塞时请勿使用普通微量移液枪，系统会提示改用气密玻璃注射器。"
                )
        ));

        list.add(new ManualEntry(
                "glass_stir_bars", Category.GLASSWARE,
                "PTFE 磁力搅拌子", "5 种形状搅拌子与回收棒",
                icon(ModItems.STIR_BAR_OCTAGONAL),
                "橄榄/八角/十字/三角/齿轮 · 回收棒",
                "在烧瓶内投入 PTFE 包覆磁力搅拌子，置于电热套、加热磁力搅拌器或低温恒温槽上即可形成高速漩涡搅拌，加速传质与溶解。",
                List.of(
                        "手持任意形状搅拌子右键烧瓶/三颈烧瓶投入。",
                        "在下方磁力加热/制冷设备控制台开启搅拌并设定 RPM 转速。",
                        "反应结束后手持「PTFE 磁子回收棒」右键烧瓶，即可干净吸出磁子。"
                ),
                List.of(
                        "不同形状适合不同容器底形与黏度，例如橄榄形适配圆底烧瓶，八角/齿轮形剪切力更强。"
                )
        ));

        // ==================== 5. 分离纯化与干燥系统 ====================
        list.add(new ManualEntry(
                "sep_rotovap", Category.SEPARATION,
                "旋转蒸发仪", "减压快速蒸除溶剂",
                icon(ModItems.ROTARY_EVAPORATOR),
                "水浴 + 旋转 + 减压冷凝回收",
                "将反应后含大量挥发性溶剂的混合物快速减压浓缩，溶剂蒸汽冷凝至接收瓶，留下浓缩产物或粗品固体。",
                List.of(
                        "用「实验室胶皮管」将旋转蒸发仪同时连接到【真空泵/冷阱】与【水槽/循环水冷凝口】。",
                        "手持装有混合液的试剂瓶右键旋蒸装料。",
                        "右键打开旋蒸控制台设定水浴温度、转速并启动运行，结束后用空试剂瓶分别取回浓缩产物与回收溶剂。"
                ),
                List.of(
                        "串联「深冷冷阱」至旋片油泵前，可避免有机溶剂蒸汽损坏真空泵油。"
                )
        ));

        list.add(new ManualEntry(
                "sep_funnel", Category.SEPARATION,
                "梨形分液漏斗", "液-液萃取与水/有机相分离",
                icon(ModItems.SEPARATORY_FUNNEL),
                "水相/有机相自动分层 · 旋塞分液",
                "依据真实密度与极性分配系数将混合液静置分为上下两相（有机相与水相），旋开活塞即可分别放出下层与上层装瓶。",
                List.of(
                        "手持反应混合液试剂瓶右键分液漏斗倒入。",
                        "打开分液漏斗控制台查看上下两相组分与密度分层状态。",
                        "依次放出下层与上层并用空试剂瓶收集目标有机相。"
                ),
                List.of(
                        "若目标产物在二氯甲烷等重质卤代溶剂中，有机相会位于下层；乙醚/乙酸乙酯等则位于上层。"
                )
        ));

        list.add(new ManualEntry(
                "sep_filtration", Category.SEPARATION,
                "布氏漏斗减压抽滤", "固液快速真空过滤装置",
                icon(ModItems.VACUUM_FILTRATION),
                "滤饼 + 滤液分离 · 接真空泵",
                "通过真空负压快速将悬浊液中的固体结晶（滤饼）与母液（滤液）彻底分离。",
                List.of(
                        "用「实验室胶皮管」连接【循环水真空泵】↔【布氏漏斗抽滤装置】并开机抽真空。",
                        "手持含固体沉淀的混合物试剂瓶右键抽滤装置进行过滤。",
                        "打开控制台或用空瓶分别收取上层滤饼固体与下层抽滤瓶滤液。"
                ),
                List.of(
                        "重结晶析晶后使用减压抽滤可获得干燥度更高的晶体产物。"
                )
        ));

        list.add(new ManualEntry(
                "sep_column", Category.SEPARATION,
                "硅胶层析柱", "6 档极性梯度柱色谱分离",
                icon(ModItems.CHROMATOGRAPHY_COLUMN),
                "6 档展开剂极性 · 分段接纯品",
                "利用不同化合物在硅胶固定相与流动相之间极性吸附差异，高效分离结构相近的有机粗产物。",
                List.of(
                        "手持装有混合物的试剂瓶右键层析柱上样。",
                        "右键打开控制台切换流动相（展开剂）极性梯度（由弱至强共 6 档）。",
                        "手持「空试剂瓶」多次右键层析柱，即可按极性顺序分段接出各高纯组分。"
                ),
                List.of(
                        "上柱前可先用「TLC 展开缸」与「紫外灯」摸索合适的展开剂极性。"
                )
        ));

        list.add(new ManualEntry(
                "sep_soxhlet_sub", Category.SEPARATION,
                "索氏提取 & 升华提纯", "连续虹吸萃取与冷指升华",
                icon(ModItems.SOXHLET_EXTRACTOR),
                "索氏 ≥65°C · 升华 ≥75°C · 刮刀收晶",
                "索氏提取器利用溶剂循环虹吸连续高效萃取固体中可溶组分；冷指升华装置专用于易升华固体（如樟脑、苯甲酸、萘等）的高纯度无溶剂提纯。",
                List.of(
                        "索氏提取器：置于热源上方（设定 ≥65°C），装入套管样品后自动执行虹吸循环并富集至底部提取瓶。",
                        "升华提纯装置：置于热源上方（设定 ≥75°C），手持粗品试剂瓶装料后自动在冷指表面结晶。",
                        "升华完成后，手持「不锈钢刮刀」或空瓶右键即可刮取高纯升华结晶装瓶。"
                ),
                List.of(
                        "控制台可实时查看索氏虹吸液位/循环次数以及冷指结晶摩尔数。"
                )
        ));

        list.add(new ManualEntry(
                "sep_dry", Category.SEPARATION,
                "干燥器 & 真空/鼓风烘箱", "深度除水与溶剂烘干设备",
                icon(ModItems.DESICCATOR),
                "变色硅胶 · 真空 ≤200°C · 鼓风 ≤250°C",
                "磨口玻璃干燥器内置变色硅胶（深蓝有效/粉红吸湿饱和），既能除水又能隔潮冷却灼热坩埚；干燥箱支持真空低温脱溶剂与鼓风烘器皿双模式。",
                List.of(
                        "干燥器：手持含水试剂瓶右键深度除水，或手持灼热坩埚右键安全冷却至 25°C；可接真空泵实现双倍除水速率。",
                        "真空/鼓风烘箱：右键打开控制台切换模式并设定温度；手持待干试剂瓶右键进箱处理。"
                ),
                List.of(
                        "鼓风烘箱模式严禁放入含易燃有机溶剂的样品！含溶剂干燥务必切换「真空干燥模式」并可接真空泵。"
                )
        ));

        // ==================== 6. 真空、气体钢瓶与管路 ====================
        list.add(new ManualEntry(
                "vg_rubber_tube", Category.VACUUM_GAS,
                "实验室胶皮管", "真空与冷凝水循环专用管",
                icon(ModItems.RUBBER_TUBING),
                "最大长度 8 格 · 自动识别正反顺序",
                "用于连接真空源（循环水泵、旋片油泵、冷阱）或冷凝水源（实验水槽、静态水、循环水泵冷却口）至烧瓶、旋蒸、抽滤与 Schlenk 双排管。",
                List.of(
                        "手持胶皮管先右键起点设备，再右键终点设备（距离 ≤8 格），正反点击顺序均可。",
                        "接循环水真空泵冷却水：对水泵连续点击两次可切换至【循环冷却水口】，或连第二根胶皮管时自动补接冷却水。",
                        "潜行右键已连管仪器即可拔管并回收胶皮管；潜行右键空气可取消当前起点。"
                ),
                List.of(
                        "冷阱串联顺序：循环水泵/旋片油泵 ↔ 深冷冷阱 ↔ 下游减压仪器。"
                )
        ));

        list.add(new ManualEntry(
                "vg_thick_tube", Category.VACUUM_GAS,
                "厚壁高压导气橡胶管", "气体钢瓶专用输送/收气管",
                icon(ModItems.THICK_RUBBER_TUBING),
                "最大长度 10 格 · 供气/收气双模式",
                "专用于高压气体钢瓶与圆底/三颈烧瓶、高压反应釜、Schlenk 双排管、无水无氧手套箱之间的气体连接，严禁与普通胶皮管混淆。",
                List.of(
                        "右键任意高压气体钢瓶（上下格均可）选定气源，再右键目标仪器（≤10 格）即刻连通。",
                        "若连接的是「空钢瓶」↔「反应釜/烧瓶」，系统会自动将该钢瓶设为「收气充装」模式并开阀收集气态产物！",
                        "潜行右键已连接仪器或钢瓶可逐根拔除导气管并收回物品。"
                ),
                List.of(
                        "单个钢瓶可同时分气连接多台设备；手套箱与 Schlenk 管连新钢瓶会自动替换旧管。"
                )
        ));

        list.add(new ManualEntry(
                "vg_cylinder", Category.VACUUM_GAS,
                "高压气体钢瓶", "气体试剂与惰气标准容器",
                icon(ModItems.GAS_CYLINDER),
                "2 格高 · 供气/收气 · 减压阀控制台",
                "所有常温气体试剂（Ar / N2 / H2 / Cl2 / CO2 / NH3 / HCl / C2H4 等）均盛装于专用高压气体钢瓶中，按国标色环区分气体种类。",
                List.of(
                        "放置后空手右键打开钢瓶控制台，可开关主阀、调节状态以及在「供气」与「收气充装」模式间切换。",
                        "使用「厚壁高压导气橡胶管」接通烧瓶、反应釜、Schlenk 线或手套箱。",
                        "冷阱捕集到的低温气体（如乙硼烷）也可用空钢瓶右键冷阱回收。"
                ),
                List.of(
                        "务必确认已「开启钢瓶主阀」，否则下游设备无法获得惰气或反应气！"
                )
        ));

        list.add(new ManualEntry(
                "vg_pumps_trap", Category.VACUUM_GAS,
                "真空泵 / 油泵 / 深冷冷阱", "多级减压与蒸汽捕集系统",
                icon(ModItems.VACUUM_TRAP),
                "水泵 2.5~40 kPa · 油泵极限高真空",
                "循环水真空泵可兼供轻中度减压（40 / 15 / 5.0 / 2.5 kPa）与循环冷却水；旋片式油泵提供更高极限真空；深冷冷阱用于捕集低温气体与保护油泵。",
                List.of(
                        "循环水真空泵：右键选档开机即可通过胶皮管抽真空兼供冷却水。",
                        "旋片式油真空泵：真空度更高，建议在油泵前串联「深冷冷阱」防止有机蒸汽污染泵油（UI 内可查看并维护泵油健康度）。",
                        "深冷冷阱：右键切换冷媒档位（如液氮/干冰），反应完成后点「取出捕集物」或手持空试剂瓶/空钢瓶右键收取。"
                ),
                List.of(
                        "配合「指针式真空压力表」右键任意节点可随时读取精确 atm / kPa / Torr。"
                )
        ));

        list.add(new ManualEntry(
                "vg_schlenk", Category.VACUUM_GAS,
                "Schlenk 双排管", "台面无水无氧保护中枢",
                icon(ModItems.SCHLENK_LINE),
                "上排真空 · 下排惰气 · 3 格保护范围",
                "经典的真空/惰气双排玻璃支管，不占用手套箱体积即可在实验台上建立无水无氧操作区。",
                List.of(
                        "上排接口用「实验室胶皮管」连接循环水真空泵或旋片油泵。",
                        "下排接口用「厚壁高压导气橡胶管」连接高纯 Ar 或 N2 钢瓶并开阀。",
                        "右键打开控制台在「真空线」与「惰气线」间切换，完成 3 次抽充置换（进度 3/3）。",
                        "显示「无水无氧已就绪」后，自动保护周围 3 格内的全部反应烧瓶！"
                ),
                List.of(
                        "若缺少真空泵或惰气源，控制台会明确标记「缺真空泵✗」或「缺Ar/N2✗」。"
                )
        ));

        // ==================== 7. 表征与现代波谱分析 ====================
        list.add(new ManualEntry(
                "ana_nmr", Category.ANALYTICS,
                "600 MHz 超导核磁共振", "Bruker AVANCE NEO ¹H / ¹³C NMR",
                icon(ModItems.NMR_SPECTROMETER),
                "14.1 T · 600 MHz · 长5×宽2×高4 L形",
                "旗舰级大型超导核磁共振波谱仪（含 600 MHz 超导磁体、SampleCase 自动进样转盘、液氮杜瓦、AVANCE NEO 机柜与双屏工作站），内置基于分子图对称性的真实 ¹H / ¹³C NMR 计算引擎。",
                List.of(
                        "放置需 L 形净空：右侧磁体 3 格高 4 格，左侧工作站/机柜/杜瓦 2 格高 2 格（自动贴墙微调）。",
                        "手持装有待测物的「试剂瓶」或「试管」右键核磁仪任意部位，自动触发进样动画并打开波谱工作站。",
                        "界面支持一键切换 ¹H / ¹³C、氘代溶剂（CDCl₃ / DMSO-d₆ / D₂O / CD₃OD）、缩放区间与 ¹H 积分曲线，鼠标悬停十字准星精确读峰。",
                        "空手右键重开最近一次谱图或查看待机低温遥测；潜行 + 空手右键弹出当前样品管。"
                ),
                List.of(
                        "切换为 D₂O 或 CD₃OD 时，-OH / -NH / -COOH / -SH 活泼氢会发生真实氘代交换消失！",
                        "支持混合物测谱并归一化积分，可直接读取反应转化率。"
                )
        ));

        list.add(new ManualEntry(
                "ana_ir", Category.ANALYTICS,
                "FTIR-ATR 红外光谱仪", "官能团特征吸收峰快速鉴定",
                icon(ModItems.IR_SPECTROMETER),
                "4000 ~ 400 cm⁻¹ · 分辨率 4 cm⁻¹",
                "傅里叶变换衰减全反射红外光谱仪，实时绘制透过率 (%T) 洛伦兹谱线并自动标注关键有机官能团特征峰。",
                List.of(
                        "手持任意装有样品的「试剂瓶」或「试管」右键 ATR 金刚石晶体检测台。",
                        "立即弹出红外光谱图，自动识别并标注 O-H / N-H / C-H / C≡N / C=O / 芳环 / NO₂ / C-O / C-X 特征吸收峰。"
                ),
                List.of(
                        "判断醛酮还原为醇（C=O 峰消失、O-H 峰出现）或酯化反应进展非常直观。"
                )
        ));

        list.add(new ManualEntry(
                "ana_gcms", Category.ANALYTICS,
                "GC-MS 气质联用仪", "挥发性组分分离与分子量测定",
                icon(ModItems.GC_MS_ANALYZER),
                "EI 70 eV · TIC 色谱 + 质谱棒图",
                "结合气相毛细管柱分离与电子轰击质谱，同时给出混合物各挥发性有机组分的保留时间、面积百分比、分子离子峰 M⁺ 与特征碎片。",
                List.of(
                        "手持有机混合物「试剂瓶」或「试管」右键自动进样口。",
                        "上半图查看 TIC 总离子流色谱图，点击「上一峰 / 下一峰」切换查看每个组分的 EI 质谱棒图。"
                ),
                List.of(
                        "纯无机盐无法通过气相毛细管柱出峰，属真实物理限制。"
                )
        ));

        list.add(new ManualEntry(
                "ana_tlc_uv", Category.ANALYTICS,
                "TLC 展开缸与紫外分析灯", "比移值 Rf 测定与荧光显色",
                icon(ModItems.TLC_CHAMBER),
                "6 档展开剂 · 254 / 365 nm 双波长",
                "快速监控有机反应进程、排查副产物及为硅胶柱层析摸索最佳展开剂极性梯度。",
                List.of(
                        "在「TLC 薄层色谱展开缸」中切换展开剂极性梯度（共 6 档）。",
                        "手持「硅胶 GF254 TLC 薄层板」或试剂瓶右键缸体完成展开。",
                        "手持已展开的 TLC 板右键「紫外分析灯」，切换 254 nm（绿底暗斑）或 365 nm（暗紫荧光）查看斑点与 Rf 值。"
                ),
                List.of(
                        "优先选让目标产物 Rf 落在 0.25~0.40 的展开剂去跑硅胶层析柱。"
                )
        ));

        list.add(new ManualEntry(
                "ana_basic_meters", Category.ANALYTICS,
                "分析天平 / 熔点仪 / pH计", "常规理化定量表征仪",
                icon(ModItems.ANALYTICAL_BALANCE),
                "0.1 mg · 25~350°C · pH 0.00~14.00",
                "覆盖日常称量、固体纯度检验与溶液酸碱度实时监控的三大台式基础仪表。",
                List.of(
                        "0.1 mg 分析天平：手持试剂瓶/试管/冷却坩埚右键精确称重（严禁称量 ≥60°C 灼热坩埚）。",
                        "毛细管显微熔点仪：手持固体试剂瓶右键测初熔/终熔温度与熔程，纯度越高熔程越窄。",
                        "精密台式 pH 计：旁边放置烧杯/烧瓶可自动实时读出 pH，也可持试剂瓶右键测样。"
                ),
                List.of(
                        "测熔点前先在研钵将固体研成细粉，结果更加准确。"
                )
        ));

        list.add(new ManualEntry(
                "ana_retrosynthesis", Category.ANALYTICS,
                "逆合成分析工作站 (CASP)", "手绘分子与多步路线规划",
                icon(ModItems.RETROSYNTHESIS_WORKSTATION),
                "L1 精确库 + L2 RDKit 正向实测闭环",
                "计算机辅助逆合成工作站支持直接绘制 2D 分子结构或输入中文名/英文名/SMILES，自动反向推导可直达创造栏商业原料的多步合成路线。",
                List.of(
                        "空手右键打开工作站：左侧画板支持元素画笔、单/双/三键、苯环/六/五/三元环外接与并环、30° 拖拽吸附、右键擦除与自动整理构象。",
                        "顶部搜索栏支持中文名联想、英文名检索或直接输入 SMILES；点击「载入」可将结构放入画板继续修改。",
                        "右侧按实验执行顺序（第 1 步 → 第 N 步）展示路线方案、催化剂、温区、无水/产气条件与原料汇总；悬停分子芯片可预览 2D 键线式，点击中间体可一键载入画板。",
                        "最高支持检索 20 步以内的合成路线（顶部可切换 ≤4/6/8/10/15/20 步）；默认开启「已解锁:开」，可将本存档已通过 NMR+FTIR 解锁的分子作为起始原料（紫色标识）规划捷径，同时提供从商业原料出发的路线参考。",
                        "已接入 L1 精确数据库（3778 条内置反应）与 L2 本地 RDKit 通用断键引擎；开启 RDKit 侧车时每一步均经真实正向推演校验。"
                ),
                List.of(
                        "科研模式：即使开启「真实合成」，也可以手动绘制或输入未合成/未解锁的目标分子进行逆合成规划。",
                        "规划路线不会自动解锁图鉴，仍须实际合成提纯并完成 NMR + FTIR 表征；手持未解锁样品右键工作站无法直接导入。"
                )
        ));

        // ==================== 8. 安全设施与手持工具 ====================
        list.add(new ManualEntry(
                "fac_fume_hoods", Category.FACILITIES,
                "大型/超大型通风橱", "5×2×4 与 10×2×4 负压防护舱",
                icon(ModItems.EXTRA_LARGE_FUME_HOOD),
                "5×2×4 单排风 · 10×2×4 双工位双排风",
                "工业级防爆通风橱拥有半砖耐腐蚀操作台面（自动贴合烧瓶高度）、电动 3 档升降钢化防爆玻璃视窗及顶部防爆 LED 照明，是危险反应的强制安全屏障。",
                List.of(
                        "安装后使用「实验室防腐蚀排气管」从顶部后排排风法兰口（5×2×4 居中单口；10×2×4 左右双口）连通至「实验室防爆排风风扇」。",
                        "开启排风风扇即可建立真实负压抽风并看到上升气流粒子与顶部绿灯。",
                        "空手右键通风橱循环升降防爆玻璃（全开 / 半开工作位 / 全关防爆）；潜行右键开关照明。",
                        "手持实验仪器方块右键半砖台面可直接将整套设备摆放在腔内。"
                ),
                List.of(
                        "玻璃处于半开或全关状态时可提供真实爆燃防护；催泪反应放通风橱内将不再触发刺激警告。"
                )
        ));

        list.add(new ManualEntry(
                "fac_gloveboxes", Category.FACILITIES,
                "无水无氧手套箱", "5×2×4 与 10×2×4 惰气工作舱",
                icon(ModItems.LARGE_GLOVEBOX),
                "Ar/N2 净化 <0.1 ppm · 双工位可选",
                "大型工业不锈钢惰性气体手套箱，标准版提供 3×2 工作腔（6 工位），大型双工位版提供 8×2 超宽腔（16 工位 + 4 只丁基手套），整腔自动保护水氧敏感反应。",
                List.of(
                        "用「厚壁高压导气橡胶管」将高纯 Ar 或 N2 钢瓶连接到手套箱并开启钢瓶主阀。",
                        "空手右键手套箱任意部位打开 PLC 控制台，启动净化循环使箱内 H2O / O2 降至 < 0.1 ppm。",
                        "手持仪器方块、试剂瓶或工具直接右键不锈钢台面即可放入或操作腔内烧瓶，不会误弹手套箱 UI。"
                ),
                List.of(
                        "安装支持智能贴墙/贴角微调，空间不足时会在聊天栏精确提示受阻楼层与坐标。"
                )
        ));

        list.add(new ManualEntry(
                "fac_furniture", Category.FACILITIES,
                "铁架台/实验台/水槽/试剂柜", "实验室基础家具与水源",
                icon(ModItems.LAB_BENCH),
                "半砖齐平台面 · 无限冷凝水源",
                "全套实验家具均按统一半砖高度设计，确保烧瓶、烧杯、通风橱与手套箱台面严丝合缝对齐。",
                List.of(
                        "耐腐蚀实验台：半砖高度，自带抽屉存储；所有玻璃仪器自动下沉贴合台面。",
                        "实验室水槽：鹅颈龙头作为无限冷凝水源，直接用胶皮管连接至冷凝管或旋蒸。",
                        "铁架台：3 档高度调节（低位水浴/中位烧瓶/高位酒精灯），可将酒精灯放在正下方。",
                        "玻璃门试剂柜 / 双层试剂架：分类整齐收纳大量试剂瓶、配件与工具。"
                ),
                List.of(
                        "「安全警示标志牌」支持 20 种国标警示图案，「安全信息卡」支持自定义实验室文本。"
                )
        ));

        list.add(new ManualEntry(
                "fac_tools", Category.FACILITIES,
                "九大精密手持工具速查", "移液、测温、测压、夹取与搅拌",
                icon(ModItems.LAB_SYRINGE),
                "移液枪 · 注射器 · 温度计 · 压力表 · 钳/匙/刀/瓶/棒",
                "掌握以下 9 件手持工具可完成几乎全部实验室精细化手工操作：",
                List.of(
                        "微量移液枪：潜行右键空气切换量程 (0.05/0.10/0.25/0.50 mol)，右键烧瓶定量吸/加液。",
                        "气密玻璃注射器：专用于穿刺「橡胶翻口塞」；空针时副手持隔膜试剂瓶右键可无破气直注。",
                        "精密玻璃温度计：右键容器/热源/马弗炉/坩埚，精确读取内温与沸点裕度。",
                        "指针式真空压力表：右键真空泵/油泵/冷阱/Schlenk/烧瓶读取 atm / kPa / Torr。",
                        "不锈钢坩埚钳：安全夹取 ≥120°C 马弗炉灼热坩埚；不锈钢药匙：定量取 0.10 mol 固体，燃着酒精灯灼烧除湿。",
                        "不锈钢刮刀：从升华冷指/茄形瓶/研钵完整刮出固体装瓶；洗瓶：潜行右键空气切水/乙醇/丙酮补液 0.25 mol；玻璃棒：手动搅拌混匀。"
                ),
                List.of(
                        "工具吸取样品后会在物品 Tooltip 实时显示当前暂存物质的量。"
                )
        ));

        ALL_ENTRIES = Collections.unmodifiableList(list);
        Map<Category, List<ManualEntry>> map = new EnumMap<>(Category.class);
        for (Category c : Category.values()) {
            map.put(c, new ArrayList<>());
        }
        for (ManualEntry e : list) {
            map.get(e.category()).add(e);
        }
        for (Category c : Category.values()) {
            map.put(c, Collections.unmodifiableList(map.get(c)));
        }
        BY_CATEGORY = Collections.unmodifiableMap(map);
    }

    public static List<ManualEntry> getAllEntries() {
        ensureInit();
        return ALL_ENTRIES;
    }

    public static List<ManualEntry> getByCategory(Category category) {
        ensureInit();
        return BY_CATEGORY.getOrDefault(category, List.of());
    }

    public static List<ManualEntry> search(String query) {
        ensureInit();
        String q = (query == null) ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return ALL_ENTRIES;
        List<ManualEntry> hits = new ArrayList<>();
        for (ManualEntry e : ALL_ENTRIES) {
            if (e.matches(q)) hits.add(e);
        }
        return hits;
    }
}
