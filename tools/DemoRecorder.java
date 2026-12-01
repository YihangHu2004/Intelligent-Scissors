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
 * It drives the real {@link ImagePanel} with synthetic mouse events
 * (move along an outline, click seeds, close the contour) and renders each
 * state to PNG frames, plus a Sobel gradient visualisation and the cut-out.
 *
 * Usage (from repository root, after compiling src/project):
 *   javac -cp out -d out tools/DemoRecorder.java
 *   java -Djava.awt.headless=true -cp out DemoRecorder image.png outline.txt outDir
 *
 * outline.txt holds one "x y" pair per line, ordered around the object.
 */
public class DemoRecorder {
    private static final int SEEDS = 6;
    private static int frame = 0;

    public static void main(String[] args) throws Exception {
        BufferedImage img = ImageIO.read(new File(args[0]));
        List<Point> outline = new ArrayList<>();
        for (String line : Files.readAllLines(new File(args[1]).toPath())) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2) outline.add(new Point((int) Math.round(Double.parseDouble(p[0])), (int) Math.round(Double.parseDouble(p[1]))));
        }
        File out = new File(args[2]);
        File frames = new File(out, "frames");
        frames.mkdirs();

        ImagePanel panel = new ImagePanel(img);
        stopVirtualSeedTimer(panel); // keep the recording deterministic
        panel.setSize(img.getWidth(), img.getHeight());
        panel.setSnapRadius(5);

        int n = outline.size();
        int step = n / SEEDS;
        Point cursor = outline.get(0);
        click(panel, cursor);
        save(panel, cursor, frames, 4);
        for (int s = 0; s < SEEDS; s++) {
            for (int i = s * step + 2; i <= (s + 1) * step; i += 2) {
                Point target = outline.get(i % n);
                // wobble the cursor off the edge so cursor snapping is visible
                double wobble = 6 * Math.sin(i * 0.55);
                cursor = new Point(target.x + (int) Math.round(wobble), target.y + (int) Math.round(wobble * 0.6));
                move(panel, cursor);
                save(panel, cursor, frames, 1);
            }
            Point seed = outline.get(((s + 1) * step) % n);
            click(panel, seed);
            save(panel, seed, frames, s == SEEDS - 1 ? 2 : 4);
        }

        BufferedImage cut = (BufferedImage) field(panel, "lastExtractedRegion");
        if (cut == null) throw new IllegalStateException("contour did not close");
        ImageIO.write(cut, "png", new File(out, "cutout.png"));

        BufferedImage onChecker = checker(img.getWidth(), img.getHeight());
        Graphics2D g = onChecker.createGraphics();
        g.drawImage(cut, (img.getWidth() - cut.getWidth()) / 2, (img.getHeight() - cut.getHeight()) / 2, null);
        g.dispose();
        for (int k = 0; k < 14; k++) ImageIO.write(onChecker, "png", new File(frames, String.format("f%04d.png", frame++)));

        ImageIO.write(gradientImage(img), "png", new File(out, "gradient.png"));
        System.out.println("frames=" + frame);
        System.exit(0);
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
    }

    private static void move(ImagePanel p, Point pt) throws Exception {
        SwingUtilities.invokeAndWait(() -> p.mouseMoved(new MouseEvent(p, MouseEvent.MOUSE_MOVED, 0, 0, pt.x, pt.y, 0, false)));
    }

    private static void save(ImagePanel p, Point cursor, File dir, int repeat) throws Exception {
        BufferedImage f = new BufferedImage(p.getWidth(), p.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = f.createGraphics();
        SwingUtilities.invokeAndWait(() -> p.paint(g));
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(Color.WHITE);
        g.drawOval(cursor.x - 7, cursor.y - 7, 14, 14);
        g.drawLine(cursor.x - 11, cursor.y, cursor.x - 4, cursor.y);
        g.drawLine(cursor.x + 4, cursor.y, cursor.x + 11, cursor.y);
        g.drawLine(cursor.x, cursor.y - 11, cursor.x, cursor.y - 4);
        g.drawLine(cursor.x, cursor.y + 4, cursor.x, cursor.y + 11);
        g.dispose();
        for (int k = 0; k < repeat; k++) ImageIO.write(f, "png", new File(dir, String.format("f%04d.png", frame++)));
    }

    private static BufferedImage checker(int w, int h) {
        BufferedImage c = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                c.setRGB(x, y, ((x / 12 + y / 12) % 2 == 0) ? 0xEEEEEE : 0xCFCFCF);
        return c;
    }

    private static BufferedImage gradientImage(BufferedImage img) {
        double[][] gr = GradientCalculator.computeGradient(img);
        double max = 1e-9;
        for (double[] col : gr) for (double v : col) max = Math.max(max, v);
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < img.getWidth(); x++)
            for (int y = 0; y < img.getHeight(); y++) {
                int v = (int) Math.round(255 * Math.sqrt(gr[x][y] / max));
                out.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        return out;
    }
}
