package project;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;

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
    private static final int INTERVAL = 200; // Virtual seed update interval (ms).
    private final List<List<Point>> virtualPaths = new ArrayList<>(); // Virtual paths from the active seed.
    private final Timer updateTimer; // Timer that drives virtual path updates.
    private Point virtualSeed; // Current virtual seed for overlap checks.
    private final int overlapThreshold = 40; // Overlap threshold in pixels.
    private final double minDistance = 100.0; // Minimum spacing between virtual paths.
    private BufferedImage lastExtractedRegion; // Cut-out of the closed contour, or null.
    private Path2D region; // Closed contour as a polygon (image coordinates), or null.
    // View state.
    private double scale = 1.0; // Screen pixels per image pixel.
    private boolean autoSeeding = true; // Freeze stable stretches of the live wire into seeds.
    private boolean showEdges = false; // Paint the Sobel edge map instead of the photo.
    private BufferedImage edgeImage; // Built on first use.
    private double maxGradient = -1; // For normalising edge strength.
    private boolean cursorInside = false;
    private boolean nearFirstSeed = false; // Cursor is close enough to the first seed to close.
    private Runnable onChange; // Notified on the Swing thread whenever visible state changes.
    private volatile boolean disposed = false;

    // Colours of the overlay.
    static final Color CONTOUR = new Color(0x2DD4BF);
    static final Color WIRE = new Color(0xFF8A3D);
    private static final Color HALO = new Color(0, 0, 0, 150);
    private static final Color OUTSIDE = new Color(8, 10, 12, 165);

    private static Point firstPoint(List<Point> points) {
        return points.get(0);
    }

    private static Point lastPoint(List<Point> points) {
        return points.get(points.size() - 1);
    }

    public ImagePanel(BufferedImage img) {
        this.originalImage = img;
        setPreferredSize(new Dimension(img.getWidth(), img.getHeight()));
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        addMouseListener(this);
        addMouseMotionListener(this);

        // Precompute edge strength map.
        this.gradient = GradientCalculator.computeGradient(originalImage);
        this.wire = new LiveWire(gradient, img.getWidth(), img.getHeight());
        worker.start();

        // Periodically evaluate virtual path overlap and auto-seeding.
        updateTimer = new Timer(INTERVAL,  e-> updateVirtualPath());
        updateTimer.start(); // Start periodic updates.
    }

    // Set cursor snap radius (0 disables snapping).
    public void setSnapRadius(int radius) {
        this.snapRadius = radius;
    }

    // ---- View and state API for the window ----

    /** Zoom: screen pixels per image pixel. */
    public void setScale(double s) {
        scale = s;
        setPreferredSize(new Dimension((int) Math.ceil(originalImage.getWidth() * s),
                                       (int) Math.ceil(originalImage.getHeight() * s)));
        revalidate();
        repaint();
    }

    public double getScale() { return scale; }

    public BufferedImage getImage() { return originalImage; }

    public void setAutoSeeding(boolean on) {
        autoSeeding = on;
        virtualPaths.clear();
    }

    public void setShowEdges(boolean on) {
        showEdges = on;
        repaint();
    }

    public boolean isShowEdges() { return showEdges; }

    public void setOnChange(Runnable r) { onChange = r; }

    public int getSeedCount() { return seeds.size(); }

    public boolean isClosed() { return closed; }

    /** The cut-out of the closed contour (transparent outside), or null while open. */
    public BufferedImage getCutout() { return lastExtractedRegion; }

    /** Last cursor position over the image in image pixels, or null when outside. */
    public Point getCursorPoint() { return cursorInside ? cursor : null; }

    /** Edge strength at (x, y), scaled to 0..1 by the strongest edge in the image. */
    public double edgeStrength(int x, int y) {
        if (maxGradient < 0) {
            double m = 1e-9;
            for (double[] col : gradient) for (double v : col) m = Math.max(m, v);
            maxGradient = m;
        }
        return gradient[x][y] / maxGradient;
    }

    /** True while the background thread is still working on a search. */
    public boolean isSearching() { return worker.isBusy(); }

    /** Stop the background thread and timer; the panel must not be used afterwards. */
    public void dispose() {
        disposed = true;
        updateTimer.stop();
        worker.interrupt();
    }

    private void fireChange() {
        if (onChange != null) onChange.run();
    }

    private int closeRadius() {
        return (int) Math.ceil(Math.max(5.0, 9.0 / scale)); // ~9 screen px, never below 5 image px
    }

    /** Remove the last seed (or reopen a closed contour). Bound to Cmd/Ctrl+Z and Backspace. */
    public void undo() {
        if (seeds.isEmpty()) return;
        if (closed) {
            closed = false;
            lastExtractedRegion = null;
            region = null;
            finalPaths.remove(finalPaths.size() - 1);
        } else {
            seeds.remove(seeds.size() - 1);
            if (!finalPaths.isEmpty()) finalPaths.remove(finalPaths.size() - 1);
        }
        if (seeds.isEmpty()) {
            dropActiveSeed();
        } else {
            startSeed(lastPoint(seeds));
            if (cursor != null && cursorInside) requestLiveWire(cursor.x, cursor.y);
        }
        repaint();
        fireChange();
    }

    /** Clear every seed and segment. Bound to Escape. */
    public void reset() {
        seeds.clear();
        finalPaths.clear();
        closed = false;
        lastExtractedRegion = null;
        region = null;
        dropActiveSeed();
        repaint();
        fireChange();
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
                    fireChange();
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

    // Mouse listener and motion handling. Event coordinates are screen pixels; divide by the zoom.
    private int imageX(MouseEvent e) {
        return Math.max(0, Math.min((int) Math.floor(e.getX() / scale), originalImage.getWidth() - 1));
    }

    private int imageY(MouseEvent e) {
        return Math.max(0, Math.min((int) Math.floor(e.getY() / scale), originalImage.getHeight() - 1));
    }

    @Override
    public void mousePressed(MouseEvent e) {
        if (SwingUtilities.isRightMouseButton(e)) {
            undo(); // right click takes back the last seed
            return;
        }

        if (closed) return;
        int x = imageX(e), y = imageY(e);

        if (seeds.isEmpty()) {
            // Place the first seed.
            Point seed = new Point(x, y);
            seeds.add(seed);
            startSeed(seed);
        } else {
            Point firstSeed = firstPoint(seeds);
            // Close contour if click is near the first seed.
            if (firstSeed.distance(x, y) < closeRadius() && seeds.size() > 1) {
                closed = true;
                nearFirstSeed = false;
                currentPath = new ArrayList<>();
                queueSegment(lastPoint(seeds), firstSeed, () -> {
                    if (closed) extractRegion();
                });
                repaint();
                fireChange();
                return;
            }
            // Otherwise add a new manual seed.
            addSeed(new Point(x, y));
        }
        repaint();
        fireChange();
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        int mx = imageX(e), my = imageY(e);
        cursor = new Point(mx, my);
        cursorInside = true;
        boolean near = !closed && seeds.size() > 1 && firstPoint(seeds).distance(mx, my) < closeRadius();
        if (near != nearFirstSeed) {
            nearFirstSeed = near;
            repaint();
        }
        fireChange();
        if (seeds.isEmpty() || closed) return;
        requestLiveWire(mx, my); // The result arrives on the Swing thread and repaints.
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        mouseMoved(e); // keep the wire following while a button is held
    }

    @Override
    public void mouseExited(MouseEvent e) {
        cursorInside = false;
        nearFirstSeed = false;
        currentPath = new ArrayList<>(); // results still on their way are dropped, see PathWorker
        virtualPaths.clear();
        repaint();
        fireChange();
    }

    // Periodic virtual path update for automatic seed insertion.
    private void updateVirtualPath() {
        if (autoSeeding && currentPath != null && !currentPath.isEmpty() && !closed) {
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
                            repaint();
                            fireChange();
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
        Graphics2D g2 = (Graphics2D) g.create();
        g2.scale(scale, scale);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale >= 2
                ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR  // see the pixels when zoomed in
                : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2.drawImage(showEdges ? edgeImage() : originalImage, 0, 0, null);

        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        float px = (float) (1.0 / scale); // one screen pixel, in image units

        // Dim everything outside a closed contour, so the selection reads at a glance.
        if (region != null) {
            Path2D mask = new Path2D.Double(Path2D.WIND_EVEN_ODD);
            mask.append(new Rectangle2D.Double(0, 0, originalImage.getWidth(), originalImage.getHeight()), false);
            mask.append(region, false);
            g2.setColor(OUTSIDE);
            g2.fill(mask);
        }

        // Locked segments: dark halo under a bright line, readable on any background.
        Path2D locked = new Path2D.Double();
        for (List<Point> seg : finalPaths) appendPath(locked, seg);
        stroke(g2, locked, CONTOUR, 2.25f * px, px);

        // Live wire from the active seed to the cursor.
        if (!currentPath.isEmpty()) {
            Path2D live = new Path2D.Double();
            appendPath(live, currentPath);
            stroke(g2, live, WIRE, 1.75f * px, px);
        }

        // Seed markers: white dots; the active seed is orange, the first seed grows a ring
        // when a click would close the contour.
        for (int i = 0; i < seeds.size(); i++) {
            Point s = seeds.get(i);
            boolean active = !closed && i == seeds.size() - 1;
            dot(g2, s, 4.5 * px, active ? WIRE : Color.WHITE, px);
        }
        if (nearFirstSeed && !seeds.isEmpty()) {
            Point f = firstPoint(seeds);
            double r = 10 * px;
            Ellipse2D ring = new Ellipse2D.Double(f.x + 0.5 - r, f.y + 0.5 - r, 2 * r, 2 * r);
            g2.setColor(new Color(CONTOUR.getRed(), CONTOUR.getGreen(), CONTOUR.getBlue(), 60));
            g2.fill(ring);
            g2.setStroke(new BasicStroke(2 * px));
            g2.setColor(CONTOUR);
            g2.draw(ring);
        }
        g2.dispose();
    }

    private static void appendPath(Path2D path, List<Point> pts) {
        if (pts.size() < 2) return;
        Point start = firstPoint(pts);
        path.moveTo(start.x + 0.5, start.y + 0.5);
        for (Point p : pts) path.lineTo(p.x + 0.5, p.y + 0.5);
    }

    private static void stroke(Graphics2D g2, Path2D path, Color color, float width, float px) {
        g2.setColor(HALO);
        g2.setStroke(new BasicStroke(width + 2 * px, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(path);
        g2.setColor(color);
        g2.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(path);
    }

    private static void dot(Graphics2D g2, Point p, double r, Color fill, float px) {
        Ellipse2D d = new Ellipse2D.Double(p.x + 0.5 - r, p.y + 0.5 - r, 2 * r, 2 * r);
        g2.setColor(fill);
        g2.fill(d);
        g2.setColor(HALO);
        g2.setStroke(new BasicStroke(1.25f * px));
        g2.draw(d);
    }

    // Grayscale edge map, brightened with a square root so faint edges stay visible.
    private BufferedImage edgeImage() {
        if (edgeImage == null) {
            int w = originalImage.getWidth(), h = originalImage.getHeight();
            edgeImage = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < w; x++)
                for (int y = 0; y < h; y++) {
                    int v = (int) Math.round(255 * Math.sqrt(edgeStrength(x, y)));
                    edgeImage.setRGB(x, y, (v << 16) | (v << 8) | v);
                }
        }
        return edgeImage;
    }

    // Build the cut-out of the closed contour; the window shows and saves it.
    private void extractRegion() {
        if (finalPaths.isEmpty()) return;
        // Build polygon from finalized contour segments.
        Path2D poly = new Path2D.Double();
        boolean first = true;
        for (List<Point> seg : finalPaths) {
            for (Point p : seg) {
                if (first) {
                    poly.moveTo(p.x, p.y);
                    first = false;
                } else {
                    poly.lineTo(p.x, p.y);
                }
            }
        }
        poly.closePath();

        // Compute bounded extraction area.
        Rectangle bounds = poly.getBounds();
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
                if (poly.contains(px, py)) {
                    extracted.setRGB(xx, yy, originalImage.getRGB(px, py) | 0xFF000000);
                } else {
                    extracted.setRGB(xx, yy, 0x00000000); // Transparent pixel.
                }
            }
        }
        lastExtractedRegion = extracted;
        // The mask is drawn through pixel centres, like the contour.
        Path2D shown = new Path2D.Double(poly);
        shown.transform(java.awt.geom.AffineTransform.getTranslateInstance(0.5, 0.5));
        region = shown;
    }

    // Unused listener callbacks.
    public void mouseReleased(MouseEvent e) {}
    public void mouseClicked(MouseEvent e) {}
    public void mouseEntered(MouseEvent e) {}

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

        boolean isBusy() {
            synchronized (lock) {
                return !idle;
            }
        }

        void awaitIdle() throws InterruptedException {
            synchronized (lock) {
                while (!idle) lock.wait();
            }
        }

        @Override
        public void run() {
            while (!disposed) {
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
                    List<Point> path = wire.pathOrNull(r.x, r.y, () -> live != r || !jobs.isEmpty() || disposed);
                    // Pre-empted. Every queued job changes the seed or closes the contour, so r is
                    // stale either way; the progress made still speeds up the next request.
                    if (path == null) continue;
                    SwingUtilities.invokeLater(() -> {
                        if (r.epoch == seedEpoch && !closed && cursorInside) {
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
