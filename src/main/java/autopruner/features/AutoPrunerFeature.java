package autopruner.features;

import arc.Core;
import arc.Events;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.scene.ui.TextButton;
import arc.struct.IntSeq;
import arc.struct.IntSet;
import arc.struct.LongMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Interval;
import arc.util.Time;
import autopruner.AutoPrunerMod;
import mindustry.game.EventType;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.ui.dialogs.SettingsMenuDialog;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.LongPowerNode;
import mindustry.world.blocks.power.PowerDiode;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.storage.CoreBlock;

import static mindustry.Vars.control;
import static mindustry.Vars.mobile;
import static mindustry.Vars.player;
import static mindustry.Vars.state;
import static mindustry.Vars.ui;
import static mindustry.Vars.world;

public class AutoPrunerFeature {

    private static final String keyEnabled = "ap-enabled";
    private static final String keyPruneNodeEnabled = "ap-prune-node-enabled";
    private static final String keyRecentRemoveEnabled = "ap-recent-remove-enabled";
    private static final String keyMinutes = "ap-minutes";
    private static final String keyTimeMode = "ap-time-mode";
    private static final String keyProtectCore = "ap-protect-core";
    private static final String keyToastEnabled = "ap-toast-enabled";

    private static final String modeStartWindow = "start-window";
    private static final String modeRecentWindow = "recent-window";

    private static final float settingsRefreshInterval = 0.25f;

    private static boolean inited;
    private static boolean keybindsRegistered;

    private static KeyBind pruneNodesKey;
    private static KeyBind removeByTimeKey;

    private static boolean enabled;
    private static boolean pruneNodeEnabled;
    private static boolean recentRemoveEnabled;
    private static int minutes;
    private static String timeMode = modeStartWindow;
    private static boolean protectCore;
    private static boolean toastEnabled;

    private static long worldStartMillis;
    private static final LongMap<Long> placedAtByPos = new LongMap<>();

    private static final Interval interval = new Interval(1);

    public static void init() {
        if (inited) return;
        inited = true;

        applyDefaults();
        refreshSettings();

        Events.on(EventType.ClientLoadEvent.class, e -> {
            registerKeybinds();
            refreshSettings();
        });

        Events.on(EventType.WorldLoadEvent.class, e -> {
            placedAtByPos.clear();
            worldStartMillis = Time.millis();
        });

        Events.on(EventType.BlockBuildEndEvent.class, AutoPrunerFeature::trackPlacement);
        Events.run(EventType.Trigger.update, AutoPrunerFeature::update);
    }

    public static void buildSettings(SettingsMenuDialog.SettingsTable table) {
        table.checkPref(keyEnabled, defaultEnabled());
        table.checkPref(keyPruneNodeEnabled, true);
        table.checkPref(keyRecentRemoveEnabled, true);
        table.sliderPref(keyMinutes, 5, 1, 120, 1, value -> value + Core.bundle.get("ap.minutes.short", "m"));

        table.pref(new SettingsMenuDialog.SettingsTable.Setting(keyTimeMode) {
            @Override
            public void add(SettingsMenuDialog.SettingsTable t) {
                TextButton b = t.button("", () -> {
                    toggleTimeMode();
                    refreshSettings();
                }).growX().margin(14f).pad(6f).center().get();
                b.getLabel().setAlignment(Align.center);
                b.getLabelCell().growX().align(Align.center);
                b.update(() -> b.setText(title + ": [accent]" + modeDisplayName(readTimeMode()) + "[]"));
                t.row();
            }
        });

        table.checkPref(keyProtectCore, true);
        table.checkPref(keyToastEnabled, true);

        refreshSettings();
    }

    private static void applyDefaults() {
        Core.settings.defaults(keyEnabled, defaultEnabled());
        Core.settings.defaults(keyPruneNodeEnabled, true);
        Core.settings.defaults(keyRecentRemoveEnabled, true);
        Core.settings.defaults(keyMinutes, 5);
        Core.settings.defaults(keyTimeMode, modeStartWindow);
        Core.settings.defaults(keyProtectCore, true);
        Core.settings.defaults(keyToastEnabled, true);
    }

    private static void registerKeybinds() {
        if (keybindsRegistered) return;
        keybindsRegistered = true;
        pruneNodesKey = KeyBind.add("ap-prune-nodes", KeyCode.unset, "autopruner");
        removeByTimeKey = KeyBind.add("ap-remove-by-time", KeyCode.unset, "autopruner");
    }

    private static void refreshSettings() {
        enabled = Core.settings.getBool(keyEnabled, defaultEnabled());
        pruneNodeEnabled = Core.settings.getBool(keyPruneNodeEnabled, true);
        recentRemoveEnabled = Core.settings.getBool(keyRecentRemoveEnabled, true);
        minutes = Math.max(1, Math.min(120, Core.settings.getInt(keyMinutes, 5)));
        timeMode = readTimeMode();
        protectCore = Core.settings.getBool(keyProtectCore, true);
        toastEnabled = Core.settings.getBool(keyToastEnabled, true);
    }

    private static void update() {
        if (interval.check(0, settingsRefreshInterval)) refreshSettings();

        if (!enabled || mobile || !isGameReady()) return;
        if (!player.isBuilder()) return;
        if (isInputBlocked()) return;

        if (pruneNodeEnabled && pruneNodesKey != null && pruneNodesKey.value.key != KeyCode.unset && Core.input.keyTap(pruneNodesKey)) {
            runPruneRedundantPowerNodes();
        }

        if (recentRemoveEnabled && removeByTimeKey != null && removeByTimeKey.value.key != KeyCode.unset && Core.input.keyTap(removeByTimeKey)) {
            runRemoveByTimeRule();
        }
    }

    private static boolean isGameReady() {
        return state != null && state.isGame() && world != null && !world.isGenerating() && player != null && control != null && control.input != null;
    }

    private static boolean isInputBlocked() {
        if (ui != null) {
            if (ui.chatfrag != null && ui.chatfrag.shown()) return true;
            if (ui.consolefrag != null && ui.consolefrag.shown()) return true;
        }
        return Core.scene != null && (Core.scene.hasDialog() || Core.scene.hasField() || Core.scene.hasKeyboard());
    }

    private static void runPruneRedundantPowerNodes() {
        if (!isGameReady()) return;

        Seq<Building> targets = collectRedundantPowerNodesSnapshot();
        if (targets.isEmpty()) {
            showToast(Core.bundle.get("ap.toast.prune.none"));
            return;
        }

        int removed = 0;
        int skippedProtected = 0;
        int skippedInvalid = 0;

        for (int i = 0; i < targets.size; i++) {
            Building build = targets.get(i);
            if (build == null || !build.isValid()) {
                skippedInvalid++;
                continue;
            }

            if (!canAutoBreak(build)) {
                if (isProtectedBuilding(build)) {
                    skippedProtected++;
                } else {
                    skippedInvalid++;
                }
                continue;
            }

            control.input.breakBlock(build.tileX(), build.tileY());
            removed++;
        }

        showToast(Core.bundle.format("ap.toast.prune.summary", removed, skippedProtected, skippedInvalid));
    }

    /**
     * 冗余电力节点判定：把电力网络当作无向图，只要删掉某个电力节点不会让所在连通分量分裂，就判为冗余；反复剥离到不动点。
     *
     * 顶点来自世界瓦片扫描（`world.tiles.eachTile` + 中心格），不依赖 Groups.build：Mindustry 自己的编辑器代码里就注明过 "Groups.build can be empty"，用瓦片才是权威来源。边 = Building.getPowerConnections（游戏建 PowerGraph 用的同一套关系：相邻通电建筑 + power.links 连线），再并上显式 power.links 兜底。
     *
     * 可拆的只有 PowerNode / BeamNode / LongPowerNode（含子类），并且必须能通过 validBreak（本队与 derelict 中立建筑可拆，敌对建筑不可拆）。电池、发电机、用电器、电力二极管、电力束塔等一律作为固定顶点保留。
     *
     * 结构性保证：
     * 1. 剩余节点的诱导子图与拆除前保持同样的连通关系，任何一段电网都不会被拆散；
     * 2. 最终保留的每个可拆节点都是当前网络的割点，单独再拆就会断开电网。
     */
    private static Seq<Building> collectRedundantPowerNodesSnapshot() {
        Seq<Building> out = new Seq<>();

        Seq<Building> builds = new Seq<>();
        LongMap<Integer> indices = new LongMap<>();
        IntSet diodeProtected = new IntSet();

        world.tiles.eachTile(tile -> {
            if (tile == null || !tile.isCenter() || tile.build == null) return;
            Building build = tile.build;
            if (!build.isValid()) return;
            if (build.block instanceof PowerDiode) {
                protectPowerDiodeAndNeighbors(build, diodeProtected);
            }
            if (build.power == null) return;
            if (indices.containsKey(build.pos())) return;
            indices.put(build.pos(), builds.size);
            builds.add(build);
        });

        int count = builds.size;
        if (count == 0) return out;

        IntSeq[] adjacency = new IntSeq[count];
        for (int i = 0; i < count; i++) adjacency[i] = new IntSeq();

        Seq<Building> connections = new Seq<>();

        for (int i = 0; i < count; i++) {
            Building build = builds.get(i);

            // 1) 游戏自己的电网关系：相邻通电建筑 + 连线，含二极管方向与绝缘判定
            build.getPowerConnections(connections);
            for (int c = 0; c < connections.size; c++) {
                connectEdge(i, connections.get(c), indices, adjacency);
            }

            // 2) 显式连线兜底：对方即使因为队伍 / 模块原因没进顶点集，也不能丢边
            IntSeq links = build.power.links;
            if (links != null) {
                for (int l = 0; l < links.size; l++) {
                    connectEdge(i, world.build(links.get(l)), indices, adjacency);
                }
            }
        }

        boolean[] removable = new boolean[count];
        boolean anyCandidate = false;

        for (int i = 0; i < count; i++) {
            Building build = builds.get(i);
            if (!diodeProtected.contains(build.pos()) && isPrunablePowerNode(build)) {
                removable[i] = true;
                anyCandidate = true;
            }
        }
        if (!anyCandidate) return out;

        IntSeq prunedIndices = pruneRedundantNodes(count, adjacency, removable);
        for (int i = 0; i < prunedIndices.size; i++) {
            out.add(builds.get(prunedIndices.get(i)));
        }

        return out;
    }

    /**
     * 两阶段割点剥离算法（Tarjan 批量过滤 + 早停局部邻域连通校验）：
     * 阶段 1：O(V+E) 生成树叶子剥离（优先以固定节点为根建 BFS 生成树，队列剥离全部度 <= 1 的可拆叶子）。
     * 阶段 2：每轮仅执行一次 O(V+E) 迭代版 Tarjan 割点检测，跳过全部已知割点；对每个非割点可拆候选节点，
     *        从其首个活邻居做早停 BFS（一旦触达其余所有活邻居即刻终止，平面电网中平均仅访问 4~10 个节点），
     *        确认不破坏连通性后批量剥离并触发 O(1) 均摊的活度 <= 1 级联剥离。
     * 严格保证：固定节点永不被删、剩余节点连通关系与原图完全等价、终止时每个残余可拆节点均为割点。
     */
    static IntSeq pruneRedundantNodes(int count, IntSeq[] adjacency, boolean[] removable) {
        IntSeq pruned = new IntSeq();
        if (count <= 0) return pruned;

        boolean[] removed = new boolean[count];
        int[] queue = new int[count];
        int[] parent = new int[count];
        int[] treeDeg = new int[count];
        boolean[] visited = new boolean[count];

        // Phase 1: O(V+E) spanning-tree leaf peeling (roots at fixed nodes first)
        for (int pass = 0; pass < 2; pass++) {
            for (int root = 0; root < count; root++) {
                if (visited[root] || removed[root]) continue;
                if (pass == 0 && removable[root]) continue;

                int head = 0, tail = 0;
                visited[root] = true;
                parent[root] = -1;
                treeDeg[root] = 0;
                queue[tail++] = root;

                while (head < tail) {
                    int u = queue[head++];
                    IntSeq nbrs = adjacency[u];
                    for (int k = 0; k < nbrs.size; k++) {
                        int v = nbrs.get(k);
                        if (visited[v] || removed[v]) continue;
                        visited[v] = true;
                        parent[v] = u;
                        treeDeg[v] = 1;
                        treeDeg[u]++;
                        queue[tail++] = v;
                    }
                }

                IntSeq leaves = new IntSeq();
                for (int idx = 0; idx < tail; idx++) {
                    int u = queue[idx];
                    if (removable[u] && treeDeg[u] <= 1) leaves.add(u);
                }
                for (int leafHead = 0; leafHead < leaves.size; leafHead++) {
                    int u = leaves.get(leafHead);
                    if (removed[u] || !removable[u] || treeDeg[u] > 1) continue;
                    removed[u] = true;
                    pruned.add(u);
                    int p = parent[u];
                    if (p >= 0 && !removed[p]) {
                        treeDeg[p]--;
                        if (removable[p] && treeDeg[p] <= 1) leaves.add(p);
                    }
                }
            }
        }

        int[] liveDeg = new int[count];
        int survivingRemovable = 0;
        for (int u = 0; u < count; u++) {
            if (removed[u]) continue;
            if (removable[u]) survivingRemovable++;
            IntSeq nbrs = adjacency[u];
            int deg = 0;
            for (int k = 0; k < nbrs.size; k++) {
                if (!removed[nbrs.get(k)]) deg++;
            }
            liveDeg[u] = deg;
        }
        if (survivingRemovable == 0) return pruned;

        // Phase 2: Batched Tarjan + Early-Exit Local Neighbor Reachability + Degree-1 Cascade
        int[] disc = new int[count];
        int[] low = new int[count];
        int[] dfsParent = new int[count];
        int[] childCount = new int[count];
        int[] iterIdx = new int[count];
        int[] stack = new int[count];
        int[] articStamp = new int[count];
        int[] visitStamp = new int[count];
        int[] targetStamp = new int[count];
        int[] peelQueue = new int[count];
        int stamp = 0;
        int localStamp = 0;
        int tgtStamp = 0;

        while (true) {
            stamp++;
            int timer = 0;

            for (int start = 0; start < count; start++) {
                if (removed[start] || visitStamp[start] == stamp) continue;

                int sp = 0;
                stack[sp++] = start;
                visitStamp[start] = stamp;
                disc[start] = low[start] = ++timer;
                dfsParent[start] = -1;
                childCount[start] = 0;
                iterIdx[start] = 0;

                while (sp > 0) {
                    int u = stack[sp - 1];
                    IntSeq nbrs = adjacency[u];
                    int k = iterIdx[u];
                    if (k < nbrs.size) {
                        iterIdx[u] = k + 1;
                        int v = nbrs.get(k);
                        if (removed[v]) continue;
                        if (visitStamp[v] != stamp) {
                            visitStamp[v] = stamp;
                            dfsParent[v] = u;
                            childCount[u]++;
                            disc[v] = low[v] = ++timer;
                            childCount[v] = 0;
                            iterIdx[v] = 0;
                            stack[sp++] = v;
                        } else if (v != dfsParent[u]) {
                            if (disc[v] < low[u]) low[u] = disc[v];
                        }
                    } else {
                        sp--;
                        int p = dfsParent[u];
                        if (p == -1) {
                            if (childCount[u] > 1) articStamp[u] = stamp;
                        } else {
                            if (low[u] < low[p]) low[p] = low[u];
                            if (dfsParent[p] != -1 && low[u] >= disc[p]) {
                                articStamp[p] = stamp;
                            }
                        }
                    }
                }
            }

            boolean removedAny = false;
            // Batch-remove non-articulation removable vertices verified by early-exit local BFS
            for (int u = 0; u < count; u++) {
                if (removed[u] || !removable[u] || articStamp[u] == stamp) continue;

                // Degree <= 1 is trivially removable without BFS
                boolean safe;
                if (liveDeg[u] <= 1) {
                    safe = true;
                } else {
                    // Early-exit BFS from first live neighbor excluding u until all other live neighbors are seen
                    int firstNbr = -1;
                    int targetsLeft = 0;
                    tgtStamp++;
                    IntSeq nbrs = adjacency[u];
                    for (int k = 0; k < nbrs.size; k++) {
                        int v = nbrs.get(k);
                        if (removed[v]) continue;
                        if (firstNbr < 0) {
                            firstNbr = v;
                        } else if (targetStamp[v] != tgtStamp) {
                            targetStamp[v] = tgtStamp;
                            targetsLeft++;
                        }
                    }
                    if (targetsLeft == 0) {
                        safe = true;
                    } else {
                        localStamp++;
                        // Reuse disc[] as local BFS visit stamp since Tarjan finished for this round
                        int qh = 0, qt = 0;
                        queue[qt++] = firstNbr;
                        disc[firstNbr] = -localStamp;
                        while (qh < qt && targetsLeft > 0) {
                            int cur = queue[qh++];
                            IntSeq cn = adjacency[cur];
                            for (int k = 0; k < cn.size; k++) {
                                int nxt = cn.get(k);
                                if (nxt == u || removed[nxt] || disc[nxt] == -localStamp) continue;
                                disc[nxt] = -localStamp;
                                if (targetStamp[nxt] == tgtStamp) {
                                    targetsLeft--;
                                    if (targetsLeft == 0) break;
                                }
                                queue[qt++] = nxt;
                            }
                        }
                        safe = (targetsLeft == 0);
                    }
                }

                if (!safe) continue;

                removedAny = true;
                int pqHead = 0, pqTail = 0;
                removed[u] = true;
                pruned.add(u);
                peelQueue[pqTail++] = u;

                while (pqHead < pqTail) {
                    int cur = peelQueue[pqHead++];
                    IntSeq cn = adjacency[cur];
                    for (int k = 0; k < cn.size; k++) {
                        int v = cn.get(k);
                        if (removed[v]) continue;
                        liveDeg[v]--;
                        if (removable[v] && liveDeg[v] <= 1) {
                            removed[v] = true;
                            pruned.add(v);
                            peelQueue[pqTail++] = v;
                        }
                    }
                }
            }

            if (!removedAny) break;
        }

        return pruned;
    }

    /** 把 from 与 other 之间的边加进无向邻接表，返回新增边数（0 或 1）。 */
    private static int connectEdge(int from, Building other, LongMap<Integer> indices, IntSeq[] adjacency) {
        if (other == null) return 0;
        Integer to = indices.get(other.pos());
        if (to == null || to == from) return 0;
        if (adjacency[from].contains(to)) return 0;
        addNeighbor(adjacency[from], to);
        addNeighbor(adjacency[to], from);
        return 1;
    }

    private static void addNeighbor(IntSeq neighbors, int index) {
        if (!neighbors.contains(index)) neighbors.add(index);
    }

    /**
     * 判断这个建筑是否允许作为拆除目标：必须是输电节点——PowerNode / BeamNode（含子类），且不是发电建筑。
     *
     * 发电豁免很重要：沙盒的 PowerSource（电力源）就是 PowerNode 的子类，只按类型判断会把它当冗余节点删掉。
     * 豁免条件用「只发电、不耗电」（outputsPower && !consumesPower），这样 E 星的 beam-node / beam-tower
     * 虽然带储能（outputsPower 与 consumesPower 都是 true）仍然会被当成可削节点。
     */
    /**
     * 将电力二极管本体及其前后/相邻供电节点纳入保护集合，防止单向备电隔离网被剪断。
     */
    private static void protectPowerDiodeAndNeighbors(Building diode, IntSet protectedPositions) {
        if (diode == null || !diode.isValid()) return;
        protectedPositions.add(diode.pos());
        Building front = diode.front();
        if (front != null && front.isValid() && front.power != null) {
            protectedPositions.add(front.pos());
        }
        Building back = diode.back();
        if (back != null && back.isValid() && back.power != null) {
            protectedPositions.add(back.pos());
        }
        if (diode.proximity != null) {
            for (int i = 0; i < diode.proximity.size; i++) {
                Building adj = diode.proximity.get(i);
                if (adj != null && adj.isValid() && adj.power != null) {
                    protectedPositions.add(adj.pos());
                }
            }
        }
    }

    /**
     * 仅允许拆除纯粹的输电节点类型（PowerNode / LongPowerNode / BeamNode 精确类），
     * 排除大型内容 Mod 带特殊功能的自定义子类、含物品/液体存储或发电能力的节点。
     */
    private static boolean isPrunablePowerNode(Building build) {
        if (build == null || !build.isValid() || build.block == null) return false;
        Class<?> blockClass = build.block.getClass();
        Class<?> effectiveClass = blockClass.isAnonymousClass() ? blockClass.getSuperclass() : blockClass;
        if (effectiveClass != PowerNode.class && effectiveClass != LongPowerNode.class && effectiveClass != BeamNode.class) {
            return false;
        }
        if (build.block.hasItems || build.block.hasLiquids) return false;
        if (build.block.outputsPower && !build.block.consumesPower) return false;
        if (build.getPowerProduction() > 0f) return false;
        if (isProtectedBuilding(build)) return false;
        if (control == null || control.input == null) return false;
        return control.input.validBreak(build.tileX(), build.tileY());
    }


    private static void runRemoveByTimeRule() {
        if (!isGameReady()) return;

        long now = Time.millis();
        Seq<Building> targets = collectTargetsByTimeMode(now);

        if (targets.isEmpty()) {
            showToast(Core.bundle.get("ap.toast.time.none"));
            return;
        }

        int removed = 0;
        int skippedProtected = 0;
        int skippedInvalid = 0;

        for (int i = 0; i < targets.size; i++) {
            Building build = targets.get(i);
            if (build == null || !build.isValid()) {
                skippedInvalid++;
                continue;
            }

            if (!canAutoBreak(build)) {
                if (isProtectedBuilding(build)) {
                    skippedProtected++;
                } else {
                    skippedInvalid++;
                }
                continue;
            }

            control.input.breakBlock(build.tileX(), build.tileY());
            removed++;
        }

        showToast(Core.bundle.format("ap.toast.time.summary", removed, skippedProtected, skippedInvalid, modeDisplayName(timeMode)));
    }

    private static Seq<Building> collectTargetsByTimeMode(long nowMillis) {
        Seq<Building> out = new Seq<>();
        IntSet added = new IntSet();

        Groups.build.each(build -> {
            if (build == null || !build.isValid() || build.team != player.team()) return;

            Long placedAt = placedAtByPos.get(build.pos());
            if (placedAt == null) return;
            if (!matchesTimeWindow(placedAt, nowMillis)) return;

            if (added.add(build.pos())) {
                out.add(build);
            }
        });

        return out;
    }

    private static void trackPlacement(EventType.BlockBuildEndEvent event) {
        if (event == null || event.tile == null) return;

        int tilePos = event.tile.pos();
        if (event.breaking) {
            placedAtByPos.remove(tilePos);
            return;
        }

        if (!isGameReady()) return;
        if (event.team != player.team()) return;

        long now = Time.millis();
        Building build = event.tile.build;
        if (build != null && build.isValid()) {
            placedAtByPos.put(build.pos(), now);
            if (build.pos() != tilePos) {
                placedAtByPos.remove(tilePos);
            }
        } else {
            placedAtByPos.put(tilePos, now);
        }
    }

    private static boolean canAutoBreak(Building build) {
        if (build == null || !build.isValid()) return false;
        if (control == null || control.input == null) return false;
        if (build.tile == null) return false;
        if (isProtectedBuilding(build)) return false;
        // validBreak 已经包含队伍判定：本队建筑与 derelict 中立建筑都可通过
        return control.input.validBreak(build.tileX(), build.tileY());
    }

    private static boolean isProtectedBuilding(Building build) {
        if (!protectCore || build == null || build.tile == null || build.block == null) return false;
        if (build.block instanceof CoreBlock || build.block instanceof PowerDiode) return true;
        if (build.block.privileged) return true;
        return !build.tile.breakable() || !build.block.canBreak(build.tile);
    }

    private static boolean matchesTimeWindow(long placedAtMillis, long nowMillis) {
        long window = Math.max(1L, minutes) * 60_000L;
        if (modeStartWindow.equals(timeMode)) {
            if (worldStartMillis <= 0L) return false;
            long end = worldStartMillis + window;
            return placedAtMillis >= worldStartMillis && placedAtMillis <= end;
        }
        return placedAtMillis >= nowMillis - window;
    }

    private static String readTimeMode() {
        String mode = Core.settings.getString(keyTimeMode, modeStartWindow);
        if (!modeStartWindow.equals(mode) && !modeRecentWindow.equals(mode)) {
            mode = modeStartWindow;
            Core.settings.put(keyTimeMode, mode);
        }
        return mode;
    }

    private static void toggleTimeMode() {
        String next = modeStartWindow.equals(readTimeMode()) ? modeRecentWindow : modeStartWindow;
        Core.settings.put(keyTimeMode, next);
    }

    private static String modeDisplayName(String mode) {
        if (modeRecentWindow.equals(mode)) return Core.bundle.get("ap.mode.recent-window");
        return Core.bundle.get("ap.mode.start-window");
    }

    private static boolean defaultEnabled() {
        return !AutoPrunerMod.bekBundled;
    }

    private static void showToast(String text) {
        if (!toastEnabled || ui == null || text == null || text.isEmpty()) return;
        ui.showInfoFade(text);
    }
}
