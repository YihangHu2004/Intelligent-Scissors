package project;

import java.awt.Point;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Lazy single-source Dijkstra over the 8-connected pixel graph.
 *
 * reset() starts a new shortest-path tree at a seed in O(1). path() settles pixels
 * in order of distance only until the requested target is final, and keeps the
 * frontier, so later requests continue where the last one stopped. Paths are
 * exactly as short as a full Dijkstra pass would give.
 *
 * Not thread-safe: ImagePanel confines every call to its live-wire worker thread.
 */
final class LiveWire {
    private static final double DIAG = Math.sqrt(2);
    private static final int CANCEL_CHECK_EVERY = 4096; // settled pixels between cancel checks

    private final double[][] gradient; // Edge strength, gradient[x][y].
    private final int width, height; // Pixel (x, y) has index y * width + x.
    // Arrays are allocated once and reused: a pixel's entries are only valid when
    // stamp[i] == generation, so starting a new seed doesn't clear millions of entries.
    private final double[] dist; // Best known distance from the seed.
    private final int[] parent; // Predecessor index, for path backtracking.
    private final int[] stamp; // Generation in which dist/parent were last written.
    private final boolean[] settled; // Final distance known (valid when stamp matches).
    private int generation = 0;
    private final MinHeap frontier = new MinHeap();

    LiveWire(double[][] gradient, int width, int height) {
        this.gradient = gradient;
        this.width = width;
        this.height = height;
        int n = width * height;
        this.dist = new double[n];
        this.parent = new int[n];
        this.stamp = new int[n];
        this.settled = new boolean[n];
    }

    /** Start a new shortest-path tree at (sx, sy). O(1). */
    void reset(int sx, int sy) {
        generation++;
        if (generation == Integer.MAX_VALUE) { // practically never; keeps stamps unambiguous
            Arrays.fill(stamp, 0);
            generation = 1;
        }
        frontier.clear();
        int seed = sy * width + sx;
        stamp[seed] = generation;
        dist[seed] = 0.0;
        parent[seed] = -1;
        settled[seed] = false;
        frontier.push(seed, 0.0);
    }

    /** Shortest path from the seed to (tx, ty), seed first. */
    List<Point> path(int tx, int ty) {
        return pathOrNull(tx, ty, () -> false);
    }

    /**
     * Like path(), but gives up and returns null as soon as `cancel` says so. It is
     * polled every few thousand settled pixels. The work done so far is kept, so
     * asking again later is never slower than not having cancelled.
     */
    List<Point> pathOrNull(int tx, int ty, BooleanSupplier cancel) {
        int target = ty * width + tx;
        if (!settleUpTo(target, cancel)) return null;
        LinkedList<Point> path = new LinkedList<>();
        for (int i = target; i != -1; i = parent[i]) {
            path.addFirst(new Point(i % width, i / width));
        }
        return path;
    }

    // Expand the frontier until pixel `target` has its final distance. False if cancelled first.
    private boolean settleUpTo(int target, BooleanSupplier cancel) {
        if (stamp[target] == generation && settled[target]) return true;
        int budget = CANCEL_CHECK_EVERY;
        while (!frontier.isEmpty()) {
            if (--budget == 0) {
                if (cancel.getAsBoolean()) return false;
                budget = CANCEL_CHECK_EVERY;
            }
            double d = frontier.peekKey();
            int i = frontier.pop();
            if (settled[i] || d > dist[i]) continue; // stale heap entry (same generation by construction)
            settled[i] = true;

            int x = i % width, y = i / width;
            double gradP = gradient[x][y];
            for (int dy = -1; dy <= 1; dy++) {
                int ny = y + dy;
                if (ny < 0 || ny >= height) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int nx = x + dx;
                    if (nx < 0 || nx >= width) continue;
                    int j = ny * width + nx;
                    boolean fresh = stamp[j] != generation;
                    if (!fresh && settled[j]) continue;

                    // Edge cost: cheap across strong gradients, sqrt(2) longer on diagonals.
                    double weight = 1.0 / (1.0 + (gradP + gradient[nx][ny]) * 0.5);
                    double nd = d + ((dx != 0 && dy != 0) ? weight * DIAG : weight);
                    if (fresh || nd < dist[j]) {
                        stamp[j] = generation;
                        settled[j] = false;
                        dist[j] = nd;
                        parent[j] = i;
                        frontier.push(j, nd);
                    }
                }
            }
            if (i == target) return true;
        }
        return true; // frontier exhausted: every reachable pixel is settled
    }

    // Binary min-heap of (pixel index, distance) in primitive arrays: no object per
    // entry, unlike PriorityQueue<Node>. Duplicates are allowed; stale ones are skipped.
    private static final class MinHeap {
        private int[] node = new int[1024];
        private double[] key = new double[1024];
        private int size = 0;

        void clear() { size = 0; }
        boolean isEmpty() { return size == 0; }
        double peekKey() { return key[0]; }

        void push(int n, double k) {
            if (size == node.length) {
                node = Arrays.copyOf(node, size * 2);
                key = Arrays.copyOf(key, size * 2);
            }
            int i = size++;
            while (i > 0) { // sift up
                int p = (i - 1) >>> 1;
                if (key[p] <= k) break;
                node[i] = node[p];
                key[i] = key[p];
                i = p;
            }
            node[i] = n;
            key[i] = k;
        }

        int pop() {
            int top = node[0];
            int n = node[--size];
            double k = key[size];
            int i = 0;
            int half = size >>> 1;
            while (i < half) { // sift down
                int c = 2 * i + 1;
                if (c + 1 < size && key[c + 1] < key[c]) c++;
                if (k <= key[c]) break;
                node[i] = node[c];
                key[i] = key[c];
                i = c;
            }
            node[i] = n;
            key[i] = k;
            return top;
        }
    }
}
