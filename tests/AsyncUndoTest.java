import project.ImagePanel;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

/**
 * Checks the background search and undo through the panel's real mouse handlers:
 *
 *  1. responsiveness: a far cursor jump on a 4 MP image returns to the Swing thread
 *     at once, while the search itself takes much longer in the background;
 *  2. live wire: paths delivered asynchronously are the true shortest paths;
 *  3. undo / reset semantics, including reopening a closed contour;
 *  4. a random mix of moves, clicks, closes, undos and resets with no waiting in
 *     between, after which seeds, segments and the live wire must still line up.
 *
 *    java -Djava.awt.headless=true -cp out AsyncUndoTest
 */
public class AsyncUndoTest {
    public static void main(String[] args) throws Exception {
        responsiveness();
        liveWireAndUndo();
        fuzz();
        System.out.println("OK: async live wire and undo");
        System.exit(0);
    }

    static void responsiveness() throws Exception {
        int w = 2000, h = 2000;
        ImagePanel p = panel(noise(w, h, 7));
        click(p, 5, 5);
        long t0 = System.nanoTime();
        move(p, w - 6, h - 6); // needs nearly the whole image searched
        double handlerMs = (System.nanoTime() - t0) / 1e6;
        p.awaitIdle();
        double searchMs = (System.nanoTime() - t0) / 1e6;
        List<Point> live = currentPath(p);
        check(!live.isEmpty() && live.get(live.size() - 1).equals(new Point(w - 6, h - 6)), "far live wire delivered");
        System.out.printf("  4 MP far jump: Swing thread busy %.1f ms, search finished after %.0f ms%n", handlerMs, searchMs);
        check(handlerMs < 50, "mouse handler returned in " + handlerMs + " ms");
        check(searchMs > 5 * handlerMs, "the search really ran in the background");
    }

    static void liveWireAndUndo() throws Exception {
        BufferedImage img = noise(300, 220, 1);
        ImagePanel p = panel(img), ref = panel(img);
        Random rnd = new Random(3);
        Point a = new Point(20, 30), b = new Point(150, 60), c = new Point(250, 180);
        click(p, a.x, a.y);
        for (int k = 0; k < 50; k++) { // live wire == reference shortest path
            int x = rnd.nextInt(300), y = rnd.nextInt(220);
            move(p, x, y);
            p.awaitIdle();
            check(cost(img, currentPath(p)) == cost(img, refPath(ref, a, x, y)), "live wire is a shortest path");
        }
        click(p, b.x, b.y);
        click(p, c.x, c.y);
        move(p, 100, 200);
        p.awaitIdle();
        check(seeds(p).size() == 3 && segments(p).size() == 2, "three seeds, two segments");

        undo(p); // drops c; the live wire now starts at b and is refreshed without a mouse move
        p.awaitIdle();
        check(seeds(p).size() == 2 && segments(p).size() == 1, "undo removed a seed and its segment");
        check(!currentPath(p).isEmpty() && currentPath(p).get(0).equals(b), "live wire restarts at the previous seed");
        check(cost(img, currentPath(p)) == cost(img, refPath(ref, b, 100, 200)), "refreshed live wire is a shortest path");

        click(p, c.x, c.y);
        click(p, a.x + 1, a.y + 1); // within 5 px of the first seed: closes the contour
        p.awaitIdle();
        check(closed(p) && segments(p).size() == 3, "closed contour has three segments");
        undo(p); // reopens
        p.awaitIdle();
        check(!closed(p) && seeds(p).size() == 3 && segments(p).size() == 2, "undo reopens a closed contour");

        reset(p);
        p.awaitIdle();
        check(seeds(p).isEmpty() && segments(p).isEmpty() && currentPath(p).isEmpty(), "reset clears everything");
        undo(p); // no-op on an empty contour
        check(seeds(p).isEmpty(), "undo on empty does nothing");
    }

    static void fuzz() throws Exception {
        BufferedImage img = noise(400, 300, 2);
        ImagePanel p = panel(img);
        Random rnd = new Random(11);
        for (int round = 0; round < 20; round++) {
            for (int op = 0; op < 60; op++) { // no waiting: requests pile up on the worker
                int r = rnd.nextInt(100);
                List<Point> s = seeds(p);
                if (r < 55) move(p, rnd.nextInt(400), rnd.nextInt(300));
                else if (r < 80) click(p, rnd.nextInt(400), rnd.nextInt(300));
                else if (r < 84 && s.size() > 1) click(p, s.get(0).x, s.get(0).y);
                else if (r < 98) undo(p);
                else reset(p);
            }
            p.awaitIdle();
            List<Point> s = seeds(p);
            List<List<Point>> seg = segments(p);
            boolean isClosed = closed(p);
            check(seg.size() == (s.isEmpty() ? 0 : isClosed ? s.size() : s.size() - 1), "segment count matches seeds");
            for (int i = 0; i < seg.size(); i++) {
                List<Point> g = seg.get(i);
                check(!g.getClass().getSimpleName().equals("Pending"), "every segment delivered");
                check(g.get(0).equals(s.get(i)), "segment " + i + " starts at its seed");
                check(g.get(g.size() - 1).equals(s.get((i + 1) % s.size())), "segment " + i + " ends at the next seed");
            }
            List<Point> live = currentPath(p);
            if (!live.isEmpty()) check(!isClosed && !s.isEmpty() && live.get(0).equals(s.get(s.size() - 1)), "live wire starts at the last seed");
        }
    }

    // ---- helpers -------------------------------------------------------------------

    static ImagePanel panel(BufferedImage img) throws Exception {
        ImagePanel[] out = new ImagePanel[1];
        SwingUtilities.invokeAndWait(() -> out[0] = new ImagePanel(img));
        ((Timer) field(out[0], "updateTimer")).stop(); // boundary freezing would add seeds at random
        return out[0];
    }

    static List<Point> refPath(ImagePanel ref, Point seed, int x, int y) throws Exception {
        Method s = ImagePanel.class.getDeclaredMethod("computePathsFromSeed", int.class, int.class);
        Method b = ImagePanel.class.getDeclaredMethod("buildPath", int.class, int.class);
        s.setAccessible(true);
        b.setAccessible(true);
        s.invoke(ref, seed.x, seed.y);
        @SuppressWarnings("unchecked") List<Point> path = (List<Point>) b.invoke(ref, x, y);
        return path;
    }

    // Path cost with the panel's edge weights, recomputed from the gradient field.
    static double cost(BufferedImage img, List<Point> path) throws Exception {
        double[][] g = project.GradientCalculator.computeGradient(img);
        double c = 0;
        for (int i = 1; i < path.size(); i++) {
            Point p = path.get(i - 1), q = path.get(i);
            double wgt = 1.0 / (1.0 + (g[p.x][p.y] + g[q.x][q.y]) * 0.5);
            c += (p.x != q.x && p.y != q.y) ? wgt * Math.sqrt(2) : wgt;
        }
        return Math.round(c * 1e9) / 1e9;
    }

    static void click(ImagePanel p, int x, int y) throws Exception {
        SwingUtilities.invokeAndWait(() -> p.mousePressed(
                new MouseEvent(p, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1)));
    }

    static void move(ImagePanel p, int x, int y) throws Exception {
        SwingUtilities.invokeAndWait(() -> p.mouseMoved(
                new MouseEvent(p, MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false)));
    }

    static void undo(ImagePanel p) throws Exception { SwingUtilities.invokeAndWait(p::undo); }
    static void reset(ImagePanel p) throws Exception { SwingUtilities.invokeAndWait(p::reset); }

    @SuppressWarnings("unchecked") static List<Point> seeds(ImagePanel p) throws Exception { return onEdt(p, "seeds"); }
    @SuppressWarnings("unchecked") static List<List<Point>> segments(ImagePanel p) throws Exception { return onEdt(p, "finalPaths"); }
    @SuppressWarnings("unchecked") static List<Point> currentPath(ImagePanel p) throws Exception { return onEdt(p, "currentPath"); }
    static boolean closed(ImagePanel p) throws Exception { return onEdt(p, "closed"); }

    @SuppressWarnings("unchecked")
    static <T> T onEdt(ImagePanel p, String name) throws Exception { // read Swing-owned state on the Swing thread
        Object[] out = new Object[1];
        Exception[] err = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                Object v = field(p, name);
                out[0] = v instanceof List ? new java.util.ArrayList<>((List<?>) v) : v;
            } catch (Exception e) {
                err[0] = e;
            }
        });
        if (err[0] != null) throw err[0];
        return (T) out[0];
    }

    static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    static BufferedImage noise(int w, int h, long seed) {
        Random r = new Random(seed);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int v = r.nextInt(256);
                img.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        return img;
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            System.err.println("FAIL: " + what);
            System.exit(1);
        }
    }
}
