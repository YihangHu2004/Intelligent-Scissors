import project.GradientCalculator;
import project.ImagePanel;

import javax.imageio.ImageIO;
import javax.swing.Timer;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;

/**
 * Checks ImagePanel's live-wire paths against an independent, textbook Dijkstra.
 *
 * For several seeds and many targets (random jumps, and a mouse-like walk that keeps
 * landing on the edge of what the lazy search has settled) each returned path must
 *   - start at the seed and end at the target,
 *   - move between 8-neighbours only,
 *   - cost exactly the reference shortest distance (ties may pick another path).
 *
 * Usage: java -Djava.awt.headless=true -cp out PathCorrectnessTest [image.png ...]
 * Exits non-zero on the first failure. Without arguments it uses random noise images.
 */
public class PathCorrectnessTest {
    private static final double SQRT2 = Math.sqrt(2);

    public static void main(String[] args) throws Exception {
        Random rnd = new Random(1234);
        int checked = 0;
        if (args.length == 0) {
            for (int k = 0; k < 4; k++) checked += check(noise(rnd, 60 + 37 * k, 45 + 23 * k), rnd);
        } else {
            for (String a : args) checked += check(ImageIO.read(new File(a)), rnd);
        }
        System.out.println("OK: " + checked + " paths match the reference shortest distance");
        System.exit(0);
    }

    private static int check(BufferedImage img, Random rnd) throws Exception {
        int w = img.getWidth(), h = img.getHeight();
        double[][] g = GradientCalculator.computeGradient(img);
        ImagePanel panel = new ImagePanel(img);
        ((Timer) field(panel, "updateTimer")).stop();
        Method seed = ImagePanel.class.getDeclaredMethod("computePathsFromSeed", int.class, int.class);
        Method path = ImagePanel.class.getDeclaredMethod("buildPath", int.class, int.class);
        seed.setAccessible(true);
        path.setAccessible(true);

        int count = 0;
        for (int s = 0; s < 5; s++) {
            int sx = s == 0 ? 0 : rnd.nextInt(w), sy = s == 0 ? 0 : rnd.nextInt(h); // include a corner seed
            double[] ref = reference(g, w, h, sx, sy);
            seed.invoke(panel, sx, sy);
            for (int q = 0; q < 60; q++) {
                int tx, ty;
                if (q % 3 == 1) { tx = sx; ty = sy; }                        // the seed itself
                else if (q % 3 == 2) { tx = clamp(sx + rnd.nextInt(9) - 4, w); ty = clamp(sy + rnd.nextInt(9) - 4, h); } // near
                else { tx = rnd.nextInt(w); ty = rnd.nextInt(h); }          // anywhere
                @SuppressWarnings("unchecked")
                List<Point> p = (List<Point>) path.invoke(panel, tx, ty);
                verify(p, g, sx, sy, tx, ty, ref[ty * w + tx], w, h);
                count++;
            }
            // Mouse-like walk from the seed: each step lands next to the previous target,
            // i.e. right on the edge of what the lazy search has settled so far.
            seed.invoke(panel, sx, sy);
            int cx = sx, cy = sy;
            for (int q = 0; q < 400; q++) {
                cx = clamp(cx + rnd.nextInt(5) - 2, w);
                cy = clamp(cy + rnd.nextInt(5) - 2, h);
                @SuppressWarnings("unchecked")
                List<Point> p = (List<Point>) path.invoke(panel, cx, cy);
                verify(p, g, sx, sy, cx, cy, ref[cy * w + cx], w, h);
                count++;
            }
            // Far corner last: forces the search to finish the whole image.
            @SuppressWarnings("unchecked")
            List<Point> p = (List<Point>) path.invoke(panel, w - 1, h - 1);
            verify(p, g, sx, sy, w - 1, h - 1, ref[(h - 1) * w + (w - 1)], w, h);
            count++;
        }
        return count;
    }

    private static void verify(List<Point> p, double[][] g, int sx, int sy, int tx, int ty, double expected, int w, int h) {
        String where = String.format("seed (%d,%d) -> target (%d,%d) on %dx%d", sx, sy, tx, ty, w, h);
        if (p.isEmpty() || !p.get(0).equals(new Point(sx, sy))) fail("path does not start at the seed: " + where);
        if (!p.get(p.size() - 1).equals(new Point(tx, ty))) fail("path does not end at the target: " + where);
        double cost = 0;
        for (int i = 1; i < p.size(); i++) {
            Point a = p.get(i - 1), b = p.get(i);
            int dx = Math.abs(a.x - b.x), dy = Math.abs(a.y - b.y);
            if (dx > 1 || dy > 1 || dx + dy == 0) fail("non-adjacent step " + a + " -> " + b + ": " + where);
            cost += edge(g, a.x, a.y, b.x, b.y);
        }
        if (Math.abs(cost - expected) > 1e-9 * Math.max(1, expected))
            fail(String.format("path cost %.12f != shortest %.12f: %s", cost, expected, where));
    }

    // Textbook Dijkstra with the same cost model as the application.
    private static double[] reference(double[][] g, int w, int h, int sx, int sy) {
        double[] d = new double[w * h];
        Arrays.fill(d, Double.POSITIVE_INFINITY);
        PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        d[sy * w + sx] = 0;
        pq.add(new double[]{0, sx, sy});
        while (!pq.isEmpty()) {
            double[] e = pq.poll();
            int x = (int) e[1], y = (int) e[2];
            if (e[0] > d[y * w + x]) continue;
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, ny = y + dy;
                    if ((dx | dy) == 0 || nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    double nd = e[0] + edge(g, x, y, nx, ny);
                    if (nd < d[ny * w + nx]) {
                        d[ny * w + nx] = nd;
                        pq.add(new double[]{nd, nx, ny});
                    }
                }
        }
        return d;
    }

    private static double edge(double[][] g, int x, int y, int nx, int ny) {
        double weight = 1.0 / (1.0 + (g[x][y] + g[nx][ny]) * 0.5);
        return (x != nx && y != ny) ? weight * SQRT2 : weight;
    }

    private static BufferedImage noise(Random rnd, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                img.setRGB(x, y, (x * 7 + y * 3) % 256 > 128 ? rnd.nextInt(1 << 24) : 0x202020 + rnd.nextInt(0x101010));
        return img;
    }

    private static int clamp(int v, int n) { return Math.max(0, Math.min(n - 1, v)); }

    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static void fail(String msg) {
        System.err.println("FAIL: " + msg);
        System.exit(1);
    }
}
