package project;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import java.awt.Robot;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import javax.imageio.ImageIO;

/**
 * Core interactive panel for Intelligent Scissors.
 *
 * This component renders the source image, computes live-wire paths using
 * Dijkstra shortest-path search, and handles both manual and automatic seed
 * placement behavior.
 *
 * Threading: all path searches run on one background "live-wire" thread that owns
 * the {@link LiveWire} search state. The Swing thread only queues requests and
 * receives finished paths, so the window never freezes, even when a single mouse
 * move needs a search across a large photo. Cursor requests are coalesced: if the
 * mouse moves on while a search is running, that search pauses (keeping its
 * progress) and the newest position is served instead.
 */
public class ImagePanel extends JPanel implements MouseListener, MouseMotionListener {
    private final BufferedImage originalImage; // Source image.
    private final double[][] gradient; // Edge strength map.
    private final LiveWire wire; // Shortest-path search; touched only by the worker thread.
    private final PathWorker worker = new PathWorker();
    // Everything below is owned by the Swing event thread.
    private int seedEpoch = 0; // Bumped whenever the active seed changes; stale results are dropped.
    private final List<Point> seeds = new ArrayList<>(); // User-confirmed seed points.
    // finalPaths.get(i) runs from seeds.get(i) to seeds.get(i + 1); once closed, the last
    // entry runs from the last seed back to the first. A Pending entry is still being computed.
    private final List<List<Point>> finalPaths = new ArrayList<>();
    private List<Point> currentPath = new ArrayList<>(); // Live path from seed to cursor.
    private Point cursor; // Last cursor position over the image, for refreshing the wire after undo.
    private boolean closed = false; // Whether the contour is closed.
    private int snapRadius = 0; // Cursor snapping neighborhood radius.
    private Robot robot = null; // Optional Robot instance if pointer control is needed.
    private static final int INTERVAL = 200; // Virtual seed update interval (ms).
    private final List<List<Point>> virtualPaths = new ArrayList<>(); // Virtual paths from the active seed.
    private final Timer updateTimer; // Timer that drives virtual path updates.
    private Point virtualSeed; // Current virtual seed for overlap checks.
    private final int overlapThreshold = 40; // Overlap threshold in pixels.
    private final double minDistance = 100.0; // Minimum spacing between virtual paths.
    private BufferedImage lastExtractedRegion; // Most recent extracted region preview.

    private static Point firstPoint(List<Point> points) {
        return points.get(0);
    }

    private static Point lastPoint(List<Point> points) {
        return points.get(points.size() - 1);
    }

    @SuppressWarnings("deprecation") // getMenuShortcutKeyMask: the non-deprecated variant needs Java 10+
    public ImagePanel(BufferedImage img) {
        this.originalImage = img;
        setPreferredSize(new Dimension(img.getWidth(), img.getHeight()));
        addMouseListener(this);
        addMouseMotionListener(this);

        // Precompute edge strength map.
        this.gradient = GradientCalculator.computeGradient(originalImage);
        this.wire = new LiveWire(gradient, img.getWidth(), img.getHeight());
        worker.start();

        // Attempt to create a Robot instance; absence is non-fatal.
        try {
            robot = new Robot();
        } catch (Exception e) {
            robot = null;
        }

        // Undo and reset, active whenever the window has focus.
        InputMap keys = getInputMap(WHEN_IN_FOCUSED_WINDOW);
        int menu = InputEvent.CTRL_MASK;
        try {
            menu = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask(); // Cmd on macOS, Ctrl elsewhere
        } catch (HeadlessException ignored) {
            // Tests and recording tools run headless; keep Ctrl.
        }
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu), "undo");
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "undo");
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "reset");
        getActionMap().put("undo", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { undo(); }
        });
        getActionMap().put("reset", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { reset(); }
        });

        // Periodically evaluate virtual path overlap and auto-seeding.
        updateTimer = new Timer(INTERVAL,  e-> updateVirtualPath());
        updateTimer.start(); // Start periodic updates.
    }

    // Set cursor snap radius (0 disables snapping).
    public void setSnapRadius(int radius) {
        this.snapRadius = radius;
    }

    /** Remove the last seed (or reopen a closed contour). Bound to Cmd/Ctrl+Z and Backspace. */
    public void undo() {
        if (seeds.isEmpty()) return;
        if (closed) {
            closed = false;
            finalPaths.remove(finalPaths.size() - 1);
        } else {
            seeds.remove(seeds.size() - 1);
            if (!finalPaths.isEmpty()) finalPaths.remove(finalPaths.size() - 1);
        }
        if (seeds.isEmpty()) {
            dropActiveSeed();
        } else {
            startSeed(lastPoint(seeds));
            if (cursor != null) requestLiveWire(cursor.x, cursor.y);
        }
        repaint();
    }

    /** Clear every seed and segment. Bound to Escape. */
    public void reset() {
        seeds.clear();
        finalPaths.clear();
        closed = false;
        dropActiveSeed();
        repaint();
    }

    /**
     * Block until every queued search has finished and its result has reached the
     * Swing thread. For tests and recording tools; never call it on the Swing thread.
     */
    public void awaitIdle() throws Exception {
        worker.awaitIdle();
        SwingUtilities.invokeAndWait(() -> { });
    }

    // Synchronous hooks for tests/PathCorrectnessTest and tools/Benchmark (via reflection).
    // They drive the search on the calling thread, so use them only while no mouse input
    // is being processed.
    private void computePathsFromSeed(int sx, int sy) {
        wire.reset(sx, sy);
    }

    private List<Point> buildPath(int tx, int ty) {
        return wire.path(tx, ty);
    }

    // Make `seed` the source of the live wire (search restarts lazily, O(1)).
    private void startSeed(Point seed) {
        int epoch = ++seedEpoch;
        currentPath = new ArrayList<>();
        virtualPaths.clear();
        worker.submit(() -> worker.activate(seed, epoch));
    }

    private void dropActiveSeed() {
        seedEpoch++;
        currentPath = new ArrayList<>();
        virtualPaths.clear();
    }

    // Queue the segment from the active seed (`from`) to `to` as finalPaths entry `index`,
    // shown as Pending until the worker delivers it. `then` runs once it is in place.
    private void queueSegment(Point from, Point to, Runnable then) {
        Pending placeholder = new Pending();
        int index = finalPaths.size();
        finalPaths.add(placeholder);
        worker.submit(() -> {
            List<Point> seg = wire.path(to.x, to.y);
            if (seg.isEmpty() || !firstPoint(seg).equals(from)) {
                seg.add(0, from); // Fallback: make sure the segment starts at its seed.
            }
            SwingUtilities.invokeLater(() -> {
                // Undo may have removed (or replaced) this entry in the meantime.
                if (index < finalPaths.size() && finalPaths.get(index) == placeholder) {
                    finalPaths.set(index, seg);
                    if (then != null) then.run();
                    repaint();
                }
            });
        });
    }

    // Add a new seed point (manual click or virtual insertion).
    private void addSeed(Point newSeed) {
        if (!seeds.isEmpty()) {
            queueSegment(lastPoint(seeds), newSeed, null);
        }
        seeds.add(newSeed);
        startSeed(newSeed);
    }

    // Ask the worker for the live wire to the cursor, snapped to the strongest nearby edge.
    private void requestLiveWire(int mx, int my) {
        int snapX = mx, snapY = my;
        if (snapRadius > 0) {
            double bestGrad = gradient[mx][my];
            for (int dy = -snapRadius; dy <= snapRadius; dy++) {
                for (int dx = -snapRadius; dx <= snapRadius; dx++) {
                    int nx = mx + dx, ny = my + dy;
                    if (nx < 0 || ny < 0 || nx >= originalImage.getWidth() || ny >= originalImage.getHeight()) continue;
                    if (gradient[nx][ny] > bestGrad) {
                        bestGrad = gradient[nx][ny];
                        snapX = nx;
                        snapY = ny;
                    }
                }
            }
        }
        worker.requestLive(new LiveRequest(snapX, snapY, seedEpoch));
    }

    // Mouse listener and motion handling.
    @Override
    public void mousePressed(MouseEvent e) {
        if (SwingUtilities.isRightMouseButton(e)) {
            requestStopAndOptionalSave();
            return;
        }

        if (closed) return;
        int x = e.getX(), y = e.getY();
        // Clamp to image bounds.
        x = Math.max(0, Math.min(x, originalImage.getWidth() - 1));
        y = Math.max(0, Math.min(y, originalImage.getHeight() - 1));

        if (seeds.isEmpty()) {
            // Place the first seed.
            Point seed = new Point(x, y);
            seeds.add(seed);
            startSeed(seed);
        } else {
            Point firstSeed = firstPoint(seeds);
            // Close contour if click is near the first seed.
            if (firstSeed.distance(x, y) < 5.0 && seeds.size() > 1) {
                closed = true;
                currentPath = new ArrayList<>();
                queueSegment(lastPoint(seeds), firstSeed, () -> {
                    if (closed) extractRegion();
                });
                repaint();
                return;
            }
            // Otherwise add a new manual seed.
            addSeed(new Point(x, y));
        }
        repaint();
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        int mx = Math.max(0, Math.min(e.getX(), originalImage.getWidth() - 1));
        int my = Math.max(0, Math.min(e.getY(), originalImage.getHeight() - 1));
        cursor = new Point(mx, my);
        if (seeds.isEmpty() || closed) return;
        requestLiveWire(mx, my); // The result arrives on the Swing thread and repaints.
    }

    // Periodic virtual path update for automatic seed insertion.
    private void updateVirtualPath() {
        if (currentPath != null && !currentPath.isEmpty() && !closed) {
            // The live path is the shortest path from the active seed to its endpoint,
            // so it serves directly as the candidate virtual path.
            virtualSeed = lastPoint(currentPath);
            List<Point> newVirtualPath = new ArrayList<>(currentPath);
            virtualPaths.add(newVirtualPath);

            // Compare against existing virtual paths.
            for (List<Point> existingPath : virtualPaths) {
                // Skip paths that are too close to avoid over-seeding.
                double distance = virtualSeed.distance(lastPoint(existingPath));

                if (distance > minDistance) {
                    int overlapCount = getOverlapCount(existingPath, newVirtualPath);
                    if (overlapCount >= overlapThreshold) {
                        // Promote overlap endpoint to a confirmed seed.
                        Point newSeed = newVirtualPath.get(Math.min(newVirtualPath.size() - 1, overlapCount - 1));
                        if (!seeds.contains(newSeed)) {
                            addSeed(newSeed);
                        }
                        break; // Stop after first qualifying overlap.
                    }
                }
            }
        }
    }

    // Count common prefix overlap between two paths.
    private int getOverlapCount(List<Point> path1, List<Point> path2) {
        int count = 0;
        int minSize = Math.min(path1.size(), path2.size());
        for (int i = 0; i < minSize; i++) {
            if (path1.get(i).equals(path2.get(i))) {
                count++;
            } else {
                break; // Stop at first mismatch.
            }
        }
        return count;
    }

    // Render source image, finalized contour, live path, and seed markers.
    @Override
    public void paintComponent(Graphics g) {
        super.paintComponent(g);
        // Draw source image.
        g.drawImage(originalImage, 0, 0, null);

        Graphics2D g2 = (Graphics2D) g;
        // Draw finalized contour segments.
        g2.setColor(Color.CYAN);
        g2.setStroke(new BasicStroke(2));
        for (List<Point> seg : finalPaths) {
            if (seg.size() < 2) continue;
            Path2D path = new Path2D.Double();
            Point start = firstPoint(seg);
            path.moveTo(start.x + 0.5, start.y + 0.5);
            for (Point p : seg) {
                path.lineTo(p.x + 0.5, p.y + 0.5);
            }
            g2.draw(path);
        }
        // Draw live-wire segment.
        if (!currentPath.isEmpty()) {
            g2.setColor(Color.RED);
            g2.setStroke(new BasicStroke(1));
            Path2D path = new Path2D.Double();
            Point start = firstPoint(currentPath);
            path.moveTo(start.x + 0.5, start.y + 0.5);
            for (Point p : currentPath) {
                path.lineTo(p.x + 0.5, p.y + 0.5);
            }
            g2.draw(path);
        }
        // Draw confirmed seed markers.
        g2.setColor(Color.YELLOW);
        for (Point seed : seeds) {
            g2.fillRect(seed.x - 3, seed.y - 3, 7, 7);
        }
    }

    // Extract selected region and display it in a separate window.
    private void extractRegion() {
        if (finalPaths.isEmpty()) return;
        // Build polygon from finalized contour segments.
        Path2D region = new Path2D.Double();
        boolean first = true;
        for (List<Point> seg : finalPaths) {
            for (Point p : seg) {
                if (first) {
                    region.moveTo(p.x, p.y);
                    first = false;
                } else {
                    region.lineTo(p.x, p.y);
                }
            }
        }
        region.closePath();

        // Compute bounded extraction area.
        Rectangle bounds = region.getBounds();
        int minX = Math.max(0, bounds.x);
        int minY = Math.max(0, bounds.y);
        int maxX = Math.min(originalImage.getWidth() - 1, bounds.x + bounds.width);
        int maxY = Math.min(originalImage.getHeight() - 1, bounds.y + bounds.height);
        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        if (w <= 0 || h <= 0) return;

        // Create output image with transparent background.
        BufferedImage extracted = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int yy = 0; yy < h; yy++) {
            for (int xx = 0; xx < w; xx++) {
                int px = minX + xx, py = minY + yy;
                if (region.contains(px, py)) {
                    extracted.setRGB(xx, yy, originalImage.getRGB(px, py) | 0xFF000000);
                } else {
                    extracted.setRGB(xx, yy, 0x00000000); // Transparent pixel.
                }
            }
        }
        lastExtractedRegion = extracted;

        // Display extracted region in a new dialog window.
        SwingUtilities.invokeLater(() -> {
            JFrame f = new JFrame("Extracted Region");
            f.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            f.setLayout(new BorderLayout());
            JLabel label = new JLabel(new ImageIcon(extracted));
            f.add(label, BorderLayout.CENTER);
            f.pack();
            f.setLocationRelativeTo(this);
            f.setVisible(true);

            int saveChoice = JOptionPane.showConfirmDialog(
                    f,
                    "Save the extracted result as a PNG file?",
                    "Save Extracted Region",
                    JOptionPane.YES_NO_OPTION
            );

            if (saveChoice == JOptionPane.YES_OPTION) {
                saveExtractedRegion(extracted, f);
            }
        });
    }

    private void requestStopAndOptionalSave() {
        int choice = JOptionPane.showConfirmDialog(
                this,
                "Stop the application now?\nChoose Yes to save extracted result before exit.",
                "Stop Application",
                JOptionPane.YES_NO_CANCEL_OPTION
        );

        if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) {
            return;
        }

        if (choice == JOptionPane.YES_OPTION) {
            if (lastExtractedRegion == null) {
                int proceed = JOptionPane.showConfirmDialog(
                        this,
                        "No extracted result is currently available. Exit without saving?",
                        "No Result Available",
                        JOptionPane.YES_NO_OPTION
                );
                if (proceed != JOptionPane.YES_OPTION) {
                    return;
                }
            } else {
                boolean saved = saveExtractedRegion(lastExtractedRegion, this);
                if (!saved) {
                    return;
                }
            }
        }

        System.exit(0);
    }

    private boolean saveExtractedRegion(BufferedImage extracted, Component parent) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save Extracted Region");
        chooser.setSelectedFile(new File("extracted_region.png"));
        int result = chooser.showSaveDialog(parent);

        if (result != JFileChooser.APPROVE_OPTION) {
            return false;
        }

        File outFile = chooser.getSelectedFile();
        String name = outFile.getName().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".png")) {
            outFile = new File(outFile.getParentFile(), outFile.getName() + ".png");
        }

        try {
            ImageIO.write(extracted, "png", outFile);
            JOptionPane.showMessageDialog(parent, "Saved to: " + outFile.getAbsolutePath());
            return true;
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                    parent,
                    "Failed to save image: " + ex.getMessage(),
                    "Save Error",
                    JOptionPane.ERROR_MESSAGE
            );
            return false;
        }
    }

    // Unused listener callbacks.
    public void mouseReleased(MouseEvent e) {}
    public void mouseClicked(MouseEvent e) {}
    public void mouseEntered(MouseEvent e) {}
    public void mouseExited(MouseEvent e) {}
    public void mouseDragged(MouseEvent e) {}

    // Marks a finalPaths entry whose path the worker has not delivered yet.
    private static final class Pending extends ArrayList<Point> { }

    // A cursor target for the live wire, tagged with the seed it belongs to.
    private static final class LiveRequest {
        final int x, y, epoch;
        LiveRequest(int x, int y, int epoch) { this.x = x; this.y = y; this.epoch = epoch; }
    }

    // The one thread that runs searches. Queued jobs (seed changes, segments) run in
    // order and are never skipped; the live-wire request is "latest wins".
    private final class PathWorker extends Thread {
        private final LinkedBlockingDeque<Runnable> jobs = new LinkedBlockingDeque<>();
        private final Object lock = new Object();
        private volatile LiveRequest live; // Newest cursor request.
        private LiveRequest answered; // Last request served or skipped (worker thread only).
        private int activeEpoch = -1; // Seed the search state belongs to (worker thread only).
        private boolean idle = false; // Guarded by lock.

        PathWorker() {
            super("live-wire");
            setDaemon(true);
        }

        void submit(Runnable job) {
            synchronized (lock) {
                jobs.add(job);
                idle = false;
                lock.notifyAll();
            }
        }

        void requestLive(LiveRequest r) {
            synchronized (lock) {
                live = r;
                idle = false;
                lock.notifyAll();
            }
        }

        void activate(Point seed, int epoch) {
            wire.reset(seed.x, seed.y);
            activeEpoch = epoch;
        }

        void awaitIdle() throws InterruptedException {
            synchronized (lock) {
                while (!idle) lock.wait();
            }
        }

        @Override
        public void run() {
            while (true) {
                Runnable job = jobs.poll();
                if (job != null) {
                    job.run();
                    continue;
                }
                LiveRequest r = live;
                if (r != null && r != answered) {
                    answered = r;
                    if (r.epoch != activeEpoch) continue; // seed changed since; a newer request will come
                    // Pause as soon as anything newer is waiting; progress is kept for the retry.
                    List<Point> path = wire.pathOrNull(r.x, r.y, () -> live != r || !jobs.isEmpty());
                    // Pre-empted. Every queued job changes the seed or closes the contour, so r is
                    // stale either way; the progress made still speeds up the next request.
                    if (path == null) continue;
                    SwingUtilities.invokeLater(() -> {
                        if (r.epoch == seedEpoch && !closed) {
                            currentPath = path;
                            repaint();
                        }
                    });
                    continue;
                }
                synchronized (lock) {
                    if (jobs.isEmpty() && live == answered) {
                        idle = true;
                        lock.notifyAll();
                        while (jobs.isEmpty() && live == answered) {
                            try {
                                lock.wait();
                            } catch (InterruptedException e) {
                                return;
                            }
                        }
                    }
                }
            }
        }
    }
}
