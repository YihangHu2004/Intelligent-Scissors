import project.GradientCalculator;
import project.ImagePanel;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Headless demo recorder used to produce the README assets.
 *
 * It drives the real {@link ImagePanel} with synthetic mouse events the way a
 * person would: click a seed on the object's edge, sweep the cursor roughly
 * toward the next seed (cursor snapping pulls it onto the edge), click, repeat,
 * and finally click the first seed again to close the contour.
 *
 * Usage (from repository root):
 *   mkdir -p out && javac -encoding UTF-8 -d out src/project/*.java tools/DemoRecorder.java
 *   java -Djava.awt.headless=true -cp out DemoRecorder image.png seeds.txt outDir
 *
 * seeds.txt holds one "x y" pair per line, ordered around the object.
 * outDir receives frames/fNNNN.png, contour.png, cutout.png and gradient.png.
 */
public class DemoRecorder {
    private static final double STEP_PX = 7.0;   // cursor travel per animation frame
    private static final int SEED_SNAP = 2;      // a careful user clicks right on the edge
    private static int frame = 0;

    public static void main(String[] args) throws Exception {
        BufferedImage img = ImageIO.read(new File(args[0]));
        List<Point> seeds = new ArrayList<>();
        for (String line : Files.readAllLines(new File(args[1]).toPath())) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2 && !p[0].startsWith("#"))
                seeds.add(new Point((int) Math.round(Double.parseDouble(p[0])), (int) Math.round(Double.parseDouble(p[1]))));
        }
        File out = new File(args[2]);
        File frames = new File(out, "frames");
        frames.mkdirs();

        double[][] grad = GradientCalculator.computeGradient(img);
        for (int i = 0; i < seeds.size(); i++) seeds.set(i, snap(seeds.get(i), grad, SEED_SNAP));

        ImagePanel panel = new ImagePanel(img);
        stopVirtualSeedTimer(panel); // keep the recording deterministic
        panel.setSize(img.getWidth(), img.getHeight());
        panel.setSnapRadius(5);

        click(panel, seeds.get(0));
        save(panel, seeds.get(0), frames, 4);
        int n = seeds.size();
        for (int s = 1; s <= n; s++) {
            Point a = seeds.get(s - 1), b = seeds.get(s % n);
            int steps = Math.max(2, (int) Math.ceil(a.distance(b) / STEP_PX));
            for (int k = 1; k < steps; k++) {
                double t = (double) k / steps;
                // a hand never moves in a straight line: drift off the edge a little
                double wobble = 4 * Math.sin((frame + k) * 0.7);
                Point c = new Point((int) Math.round(a.x + (b.x - a.x) * t + wobble),
                                    (int) Math.round(a.y + (b.y - a.y) * t - wobble));
                move(panel, clamp(c, img));
                save(panel, c, frames, 1);
            }
            move(panel, b);
            click(panel, b); // the last click lands on the first seed and closes the contour
            save(panel, b, frames, s == n ? 1 : 3);
        }

        BufferedImage cut = (BufferedImage) field(panel, "lastExtractedRegion");
        if (cut == null) throw new IllegalStateException("contour did not close");
        ImageIO.write(cut, "png", new File(out, "cutout.png"));
        ImageIO.write(render(panel, null), "png", new File(out, "contour.png"));

        // Hold on the result: the cut-out on a transparency checkerboard, in place.
        Rectangle box = contourBounds(panel);
        BufferedImage onChecker = checker(img.getWidth(), img.getHeight());
        Graphics2D g = onChecker.createGraphics();
        g.drawImage(cut, Math.max(0, box.x), Math.max(0, box.y), null);
        g.dispose();
        for (int k = 0; k < 18; k++) ImageIO.write(onChecker, "png", new File(frames, String.format("f%04d.png", frame++)));

        ImageIO.write(gradientImage(grad, img.getWidth(), img.getHeight()), "png", new File(out, "gradient.png"));
        System.out.println("frames=" + frame + " seeds=" + n + " cutout=" + cut.getWidth() + "x" + cut.getHeight());
        System.exit(0);
    }

    private static Point snap(Point p, double[][] grad, int r) {
        Point best = p;
        for (int dy = -r; dy <= r; dy++)
            for (int dx = -r; dx <= r; dx++) {
                int x = p.x + dx, y = p.y + dy;
                if (x < 1 || y < 1 || x >= grad.length - 1 || y >= grad[0].length - 1) continue;
                if (grad[x][y] > grad[best.x][best.y]) best = new Point(x, y);
            }
        return best;
    }

    private static Point clamp(Point p, BufferedImage img) {
        return new Point(Math.max(0, Math.min(img.getWidth() - 1, p.x)), Math.max(0, Math.min(img.getHeight() - 1, p.y)));
    }

    @SuppressWarnings("unchecked")
    private static Rectangle contourBounds(ImagePanel panel) throws Exception {
        Rectangle r = null;
        for (List<Point> seg : (List<List<Point>>) field(panel, "finalPaths"))
            for (Point p : seg) {
                if (r == null) r = new Rectangle(p);
                else r.add(p);
            }
        return r;
    }

    private static void stopVirtualSeedTimer(ImagePanel panel) throws Exception {
        ((Timer) field(panel, "updateTimer")).stop();
    }

    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static void click(ImagePanel p, Point pt) throws Exception {
        SwingUtilities.invokeAndWait(() -> p.mousePressed(new MouseEvent(p, MouseEvent.MOUSE_PRESSED, 0, 0, pt.x, pt.y, 1, false, MouseEvent.BUTTON1)));
        p.awaitIdle(); // searches run on a background thread; wait for the result before rendering
    }

    private static void move(ImagePanel p, Point pt) throws Exception {
        SwingUtilities.invokeAndWait(() -> p.mouseMoved(new MouseEvent(p, MouseEvent.MOUSE_MOVED, 0, 0, pt.x, pt.y, 0, false)));
        p.awaitIdle(); // searches run on a background thread; wait for the result before rendering
    }

    private static void save(ImagePanel p, Point cursor, File dir, int repeat) throws Exception {
        BufferedImage f = render(p, cursor);
        for (int k = 0; k < repeat; k++) ImageIO.write(f, "png", new File(dir, String.format("f%04d.png", frame++)));
    }

    private static BufferedImage render(ImagePanel p, Point cursor) throws Exception {
        BufferedImage f = new BufferedImage(p.getWidth(), p.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = f.createGraphics();
        SwingUtilities.invokeAndWait(() -> p.paint(g));
        if (cursor != null) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            for (int pass = 0; pass < 2; pass++) { // dark halo, then white crosshair
                g.setStroke(new BasicStroke(pass == 0 ? 3.5f : 1.5f));
                g.setColor(pass == 0 ? new Color(0, 0, 0, 140) : Color.WHITE);
                g.drawOval(cursor.x - 7, cursor.y - 7, 14, 14);
                g.drawLine(cursor.x - 11, cursor.y, cursor.x - 4, cursor.y);
                g.drawLine(cursor.x + 4, cursor.y, cursor.x + 11, cursor.y);
                g.drawLine(cursor.x, cursor.y - 11, cursor.x, cursor.y - 4);
                g.drawLine(cursor.x, cursor.y + 4, cursor.x, cursor.y + 11);
            }
        }
        g.dispose();
        return f;
    }

    private static BufferedImage checker(int w, int h) {
        BufferedImage c = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                c.setRGB(x, y, ((x / 12 + y / 12) % 2 == 0) ? 0xEEEEEE : 0xCFCFCF);
        return c;
    }

    private static BufferedImage gradientImage(double[][] gr, int w, int h) {
        double max = 1e-9;
        for (double[] col : gr) for (double v : col) max = Math.max(max, v);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < w; x++)
            for (int y = 0; y < h; y++) {
                int v = (int) Math.round(255 * Math.sqrt(gr[x][y] / max));
                out.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        return out;
    }
}
