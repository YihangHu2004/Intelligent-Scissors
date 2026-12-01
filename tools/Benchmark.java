import project.GradientCalculator;
import project.ImagePanel;

import javax.imageio.ImageIO;
import javax.swing.Timer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Random;

/**
 * Times what a user feels, on one photo resized to several sizes:
 *   gradient  - Sobel pass when an image is opened (once)
 *   click     - placing a seed
 *   wire100   - click, then the first live wire to a cursor 100 px away
 *   wire250   - same, cursor 250 px away
 *   full      - click, then paths to every pixel (worst case: the whole image searched)
 *   move      - a mouse move once the area under the cursor has been searched
 * and the memory retained per image.
 *
 * It only calls computePathsFromSeed/buildPath, so the same file also measures
 * older versions of ImagePanel for before/after comparisons.
 *
 * Usage (from repository root, after compiling src/project and this file into out/):
 *   java -Xmx6g -Djava.awt.headless=true -cp out Benchmark photo.png results.csv
 */
public class Benchmark {
    private static final double[] MEGAPIXELS = {0.1, 0.25, 0.5, 1, 2, 4};

    public static void main(String[] args) throws Exception {
        BufferedImage src = ImageIO.read(new File(args[0]));
        double aspect = (double) src.getWidth() / src.getHeight();
        Method seed = ImagePanel.class.getDeclaredMethod("computePathsFromSeed", int.class, int.class);
        Method path = ImagePanel.class.getDeclaredMethod("buildPath", int.class, int.class);
        seed.setAccessible(true);
        path.setAccessible(true);

        try (PrintWriter out = new PrintWriter(args[1], "UTF-8")) {
            out.println("megapixels,width,height,gradient_ms,click_ms,wire100_ms,wire250_ms,full_ms,move_ms,retained_mb");
            for (double mp : MEGAPIXELS) {
                int h = (int) Math.round(Math.sqrt(mp * 1e6 / aspect));
                int w = (int) Math.round(h * aspect);
                BufferedImage img = resize(src, w, h);

                double gradMs = median(5, () -> GradientCalculator.computeGradient(img));

                long before = usedAfterGc();
                ImagePanel panel = new ImagePanel(img);
                ((Timer) field(panel, "updateTimer")).stop();
                int sx = w / 2, sy = h / 2;
                seed.invoke(panel, sx, sy);
                path.invoke(panel, 0, 0);
                path.invoke(panel, w - 1, h - 1);
                long retained = usedAfterGc() - before;

                int runs = mp >= 2 ? 3 : 7;
                double clickMs = median(runs, () -> seed.invoke(panel, sx, sy));
                // Cursor r px from the seed in 8 directions; median over directions and runs.
                double wire100 = wire(panel, seed, path, sx, sy, 100, w, h, runs);
                double wire250 = wire(panel, seed, path, sx, sy, 250, w, h, runs);
                double fullMs = median(runs, () -> {
                    seed.invoke(panel, sx, sy);
                    path.invoke(panel, 0, 0); path.invoke(panel, w - 1, 0);
                    path.invoke(panel, 0, h - 1); path.invoke(panel, w - 1, h - 1);
                });

                Random rnd = new Random(42);
                int[] tx = new int[300], ty = new int[300];
                for (int i = 0; i < tx.length; i++) { tx[i] = rnd.nextInt(w); ty[i] = rnd.nextInt(h); }
                for (int i = 0; i < tx.length; i++) path.invoke(panel, tx[i], ty[i]); // warm-up, whole image searched
                double[] moves = new double[tx.length];
                for (int i = 0; i < tx.length; i++) {
                    long t0 = System.nanoTime();
                    path.invoke(panel, tx[i], ty[i]);
                    moves[i] = (System.nanoTime() - t0) / 1e6;
                }
                Arrays.sort(moves);

                String row = String.format(java.util.Locale.ROOT, "%.2f,%d,%d,%.1f,%.3f,%.2f,%.2f,%.1f,%.3f,%.0f",
                        w * (double) h / 1e6, w, h, gradMs, clickMs, wire100, wire250, fullMs, moves[moves.length / 2], retained / 1048576.0);
                out.println(row);
                out.flush();
                System.out.println(row);
            }
        }
        System.exit(0);
    }

    interface Task { void run() throws Exception; }

    private static double wire(ImagePanel panel, Method seed, Method path, int sx, int sy, int r,
                               int w, int h, int runs) throws Exception {
        double[] all = new double[8];
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            int tx = Math.max(0, Math.min(w - 1, sx + (int) Math.round(r * Math.cos(a))));
            int ty = Math.max(0, Math.min(h - 1, sy + (int) Math.round(r * Math.sin(a))));
            all[k] = median(runs, () -> { seed.invoke(panel, sx, sy); path.invoke(panel, tx, ty); });
        }
        Arrays.sort(all);
        return (all[3] + all[4]) / 2;
    }

    private static double median(int runs, Task t) throws Exception {
        t.run(); t.run(); // JIT warm-up
        double[] ms = new double[runs];
        for (int i = 0; i < runs; i++) {
            long t0 = System.nanoTime();
            t.run();
            ms[i] = (System.nanoTime() - t0) / 1e6;
        }
        Arrays.sort(ms);
        return ms[runs / 2];
    }

    private static long usedAfterGc() throws InterruptedException {
        Runtime rt = Runtime.getRuntime();
        for (int i = 0; i < 3; i++) { System.gc(); Thread.sleep(50); }
        return rt.totalMemory() - rt.freeMemory();
    }

    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static BufferedImage resize(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }
}
