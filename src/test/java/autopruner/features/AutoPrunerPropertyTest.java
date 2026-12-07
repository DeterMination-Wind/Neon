package autopruner.features;

import arc.struct.IntSeq;

import java.util.Random;

/**
 * Property-based tests for AutoPrunerFeature's graph pruning algorithm:
 * - P8: Connectivity preservation for all surviving vertex pairs
 * - P9: Fixed (non-removable) vertex preservation
 * - P10: Articulation-point fixed point (every surviving removable vertex is a cut vertex)
 */
public final class AutoPrunerPropertyTest {
    private AutoPrunerPropertyTest() {}

    public static void runAll(Random rng) {
        int trials = 200;
        for (int t = 0; t < trials; t++) {
            int n = 4 + rng.nextInt(45);
            IntSeq[] adj = new IntSeq[n];
            for (int i = 0; i < n; i++) adj[i] = new IntSeq();
            boolean[] removable = new boolean[n];

            // Mix random Erdos-Renyi, grid-like, and multi-component graphs
            int mode = t % 3;
            double edgeProb = 0.08 + rng.nextDouble() * 0.22;
            for (int i = 0; i < n; i++) {
                removable[i] = rng.nextDouble() < 0.72;
            }
            // Ensure at least 1 fixed vertex in most trials, and allow all-removable in 10%
            if (t % 10 != 0) {
                removable[rng.nextInt(n)] = false;
            }

            if (mode == 0) {
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        if (rng.nextDouble() < edgeProb) {
                            adj[i].add(j);
                            adj[j].add(i);
                        }
                    }
                }
            } else if (mode == 1) {
                int cols = Math.max(2, (int) Math.sqrt(n));
                for (int i = 0; i < n; i++) {
                    if ((i + 1) % cols != 0 && i + 1 < n) {
                        adj[i].add(i + 1);
                        adj[i + 1].add(i);
                    }
                    if (i + cols < n) {
                        adj[i].add(i + cols);
                        adj[i + cols].add(i);
                    }
                }
            } else {
                // Spanning tree + random chords
                for (int i = 1; i < n; i++) {
                    int p = rng.nextInt(i);
                    adj[i].add(p);
                    adj[p].add(i);
                }
                int chords = rng.nextInt(n);
                for (int c = 0; c < chords; c++) {
                    int u = rng.nextInt(n), v = rng.nextInt(n);
                    if (u != v && !adj[u].contains(v)) {
                        adj[u].add(v);
                        adj[v].add(u);
                    }
                }
            }

            verifyGraphProperties(t, n, adj, removable);
        }
        System.out.println("  [PASS] AutoPruner properties P8-P10 (" + trials + " random graphs)");
    }

    public static IntSeq invokePrune(int count, IntSeq[] adj, boolean[] removable) {
        return AutoPrunerFeature.pruneRedundantNodes(count, adj, removable);
    }

    private static void verifyGraphProperties(int trial, int n, IntSeq[] adj, boolean[] removable) {
        int[] compBefore = components(n, adj, new boolean[n]);
        IntSeq pruned = AutoPrunerFeature.pruneRedundantNodes(n, adj, removable);

        boolean[] removed = new boolean[n];
        for (int i = 0; i < pruned.size; i++) {
            int u = pruned.get(i);
            if (u < 0 || u >= n) throw new AssertionError("Trial " + trial + ": out-of-range index " + u);
            if (removed[u]) throw new AssertionError("Trial " + trial + ": duplicate pruned vertex " + u);
            // P9: Fixed vertex safety
            if (!removable[u]) throw new AssertionError("Trial " + trial + ": fixed vertex " + u + " was pruned!");
            removed[u] = true;
        }

        // P8: Connectivity preservation for all surviving vertex pairs
        int[] compAfter = components(n, adj, removed);
        for (int u = 0; u < n; u++) {
            if (removed[u]) continue;
            for (int v = u + 1; v < n; v++) {
                if (removed[v]) continue;
                boolean before = compBefore[u] == compBefore[v];
                boolean after = compAfter[u] == compAfter[v];
                if (before != after) {
                    throw new AssertionError("Trial " + trial + ": connectivity changed for (" + u + "," + v + "): before=" + before + ", after=" + after);
                }
            }
        }

        // P10: Articulation-point fixed point (maximality)
        for (int u = 0; u < n; u++) {
            if (removed[u] || !removable[u]) continue;
            // Check if u is an articulation point in the surviving graph
            int compSize = countReachable(u, -1, adj, removed);
            int firstNbr = -1;
            for (int k = 0; k < adj[u].size; k++) {
                int v = adj[u].get(k);
                if (!removed[v]) {
                    firstNbr = v;
                    break;
                }
            }
            if (firstNbr < 0) {
                throw new AssertionError("Trial " + trial + ": isolated removable vertex " + u + " survived!");
            }
            int withoutU = countReachable(firstNbr, u, adj, removed);
            if (withoutU == compSize - 1) {
                throw new AssertionError("Trial " + trial + ": surviving removable vertex " + u + " is NOT an articulation point!");
            }
        }
    }

    private static int[] components(int n, IntSeq[] adj, boolean[] removed) {
        int[] comp = new int[n];
        int cid = 0;
        int[] q = new int[n];
        for (int i = 0; i < n; i++) {
            if (removed[i] || comp[i] != 0) continue;
            cid++;
            int h = 0, t = 0;
            comp[i] = cid;
            q[t++] = i;
            while (h < t) {
                int u = q[h++];
                for (int k = 0; k < adj[u].size; k++) {
                    int v = adj[u].get(k);
                    if (!removed[v] && comp[v] == 0) {
                        comp[v] = cid;
                        q[t++] = v;
                    }
                }
            }
        }
        return comp;
    }

    private static int countReachable(int start, int excluded, IntSeq[] adj, boolean[] removed) {
        boolean[] vis = new boolean[adj.length];
        int[] q = new int[adj.length];
        int h = 0, t = 0;
        vis[start] = true;
        q[t++] = start;
        while (h < t) {
            int u = q[h++];
            for (int k = 0; k < adj[u].size; k++) {
                int v = adj[u].get(k);
                if (v != excluded && !removed[v] && !vis[v]) {
                    vis[v] = true;
                    q[t++] = v;
                }
            }
        }
        return t;
    }
}
