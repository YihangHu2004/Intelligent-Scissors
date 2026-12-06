package project;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders the real application window, mid-session, into a PNG for the README.
 * Needs a display (not headless), but no screen-recording permission: the window
 * paints itself into an image.
 *
 *   javac -encoding UTF-8 -d out src/project/*.java tools/AppScreenshot.java
 *   java -cp out project.AppScreenshot docs/samples/coffee.png tools/seeds/coffee.txt docs/assets/app.png
 */
public class AppScreenshot {
    public static void main(String[] args) throws Exception {
        List<Point> seeds = new ArrayList<>();
        for (String line : Files.readAllLines(new File(args[1]).toPath())) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2 && !p[0].startsWith("#"))
                seeds.add(new Point(Integer.parseInt(p[0]), Integer.parseInt(p[1])));
        }
        System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua");
        System.setProperty("apple.laf.useScreenMenuBar", "true"); // as in the app: no menu inside the window
        MainWindow[] w = new MainWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            w[0] = new MainWindow();
            w[0].setSize(1320, 820);
            w[0].setLocation(40, 40);
            w[0].setVisible(true);
            w[0].open(new File(args[0]));
        });
        Thread.sleep(600); // let the window settle
        SwingUtilities.invokeAndWait(() -> w[0].fitToWindow());
        Thread.sleep(300);
        ImagePanel p = w[0].imagePanel();
        SwingUtilities.invokeAndWait(() -> {
            try {
                ((Timer) field(p, "updateTimer")).stop(); // deterministic: no auto-seeding
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        double s = p.getScale();
        for (int i = 0; i <= seeds.size(); i++) {
            Point pt = seeds.get(i % seeds.size());
            int x = (int) Math.round((pt.x + 0.5) * s), y = (int) Math.round((pt.y + 0.5) * s);
            SwingUtilities.invokeAndWait(() -> {
                p.mouseMoved(new MouseEvent(p, MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false));
                p.mousePressed(new MouseEvent(p, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1));
            });
            p.awaitIdle();
        }
        Thread.sleep(300);
        BufferedImage img = new BufferedImage(w[0].getContentPane().getWidth() * 2,
                w[0].getRootPane().getHeight() * 2, BufferedImage.TYPE_INT_RGB);
        SwingUtilities.invokeAndWait(() -> {
            Graphics2D g = img.createGraphics();
            g.scale(2, 2); // retina-sharp
            w[0].getRootPane().paint(g);
            g.dispose();
        });
        ImageIO.write(img, "png", new File(args[2]));
        System.out.println("wrote " + args[2] + " " + img.getWidth() + "x" + img.getHeight() + " seeds=" + p.getSeedCount()
                + " closed=" + p.isClosed() + " cutout=" + (p.getCutout() != null));
        System.exit(0);
    }

    private static Object field(Object o, String name) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }
}
