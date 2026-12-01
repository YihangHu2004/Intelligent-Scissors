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
import javax.imageio.ImageIO;

/**
 * Core interactive panel for Intelligent Scissors.
 *
 * This component renders the source image, computes live-wire paths using
 * Dijkstra shortest-path search, and handles both manual and automatic seed
 * placement behavior.
 */
public class ImagePanel extends JPanel implements MouseListener, MouseMotionListener {
    private final BufferedImage originalImage; // Source image.
    private final double[][] gradient; // Edge strength map.
    private final int width, height; // Image size; pixel (x, y) has index y * width + x.
    // Shortest-path state for the active seed. Arrays are allocated once and reused:
    // a pixel's entries are only valid when stamp[i] == generation, so starting a new
    // seed is O(1) instead of clearing every array.
    private final double[] dist; // Best known distance from the active seed.
    private final int[] parent; // Predecessor index, for path backtracking.
    private final int[] stamp; // Generation in which dist/parent were last written.
    private final boolean[] settled; // Final distance known (valid when stamp matches).
    private int generation = 0;
    private int seedIndex = -1;
    private final MinHeap frontier = new MinHeap(); // Dijkstra frontier, kept between calls.
    private final List<Point> seeds = new ArrayList<>(); // User-confirmed seed points.
    private final List<List<Point>> finalPaths = new ArrayList<>(); // Confirmed contour segments.
    private List<Point> currentPath = new ArrayList<>(); // Live path from seed to cursor.
    private boolean closed = false; // Whether the contour is closed.
    private int snapRadius = 0; // Cursor snapping neighborhood radius.
    private Robot robot = null; // Optional Robot instance if pointer control is needed.
    private static final int INTERVAL = 200; // Virtual seed update interval (ms).
    private final List<List<Point>> virtualPaths = new ArrayList<>(); // Historical virtual paths.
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

    public ImagePanel(BufferedImage img) {
        this.originalImage = img;
        this.width = img.getWidth();
        this.height = img.getHeight();
        int n = width * height;
        this.dist = new double[n];
        this.parent = new int[n];
        this.stamp = new int[n];
        this.settled = new boolean[n];
        setPreferredSize(new Dimension(img.getWidth(), img.getHeight()));
        addMouseListener(this);
        addMouseMotionListener(this);

        // Precompute edge strength map.
        this.gradient = GradientCalculator.computeGradient(originalImage);

        // Attempt to create a Robot instance; absence is non-fatal.
        try {
            robot = new Robot();
        } catch (Exception e) {
            robot = null;
        }

        // Periodically evaluate virtual path overlap and auto-seeding.
        updateTimer = new Timer(INTERVAL,  e-> updateVirtualPath());
        updateTimer.start(); // Start periodic updates.
    }

    // Set cursor snap radius (0 disables snapping).
    public void setSnapRadius(int radius) {
        this.snapRadius = radius;
    }

    // Start a new shortest-path tree at (sx, sy).
    //
    // The search is lazy: nothing is expanded here. buildPath() settles pixels in
    // Dijkstra order only until the requested target is final, and the frontier is
    // kept, so later requests continue where the last one stopped. A click is O(1),
    // and a mouse move only pays for the pixels closer to the seed than the cursor
    // that have not been settled yet. Paths are identical in cost to a full
    // Dijkstra pass, because Dijkstra settles pixels in order of distance.
    private void computePathsFromSeed(int sx, int sy) {
        generation++;
        if (generation == Integer.MAX_VALUE) { // practically never; keeps stamps unambiguous
            Arrays.fill(stamp, 0);
            generation = 1;
        }
        frontier.clear();
        seedIndex = sy * width + sx;
        stamp[seedIndex] = generation;
        dist[seedIndex] = 0.0;
        parent[seedIndex] = -1;
        settled[seedIndex] = false;
        frontier.push(seedIndex, 0.0);
    }

    // Expand the frontier until pixel `target` has its final distance.
    private void settleUpTo(int target) {
        if (stamp[target] == generation && settled[target]) return;
        final double diagCost = Math.sqrt(2);
        while (!frontier.isEmpty()) {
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
                    double nd = d + ((dx != 0 && dy != 0) ? weight * diagCost : weight);
                    if (fresh || nd < dist[j]) {
                        stamp[j] = generation;
                        settled[j] = false;
                        dist[j] = nd;
                        parent[j] = i;
                        frontier.push(j, nd);
                    }
                }
            }
            if (i == target) return;
        }
    }

    // Reconstruct the shortest path from the active seed to (tx, ty).
    private List<Point> buildPath(int tx, int ty) {
        int target = ty * width + tx;
        settleUpTo(target);
        LinkedList<Point> path = new LinkedList<>();
        for (int i = target; i != -1; i = parent[i]) {
            path.addFirst(new Point(i % width, i / width)); // Prepend to preserve forward order.
        }
        return path;
    }

    // Add a new seed point (manual click or virtual insertion).
    private void addSeed(Point newSeed) {
        // Build a finalized segment from previous seed to new seed.
        if (!seeds.isEmpty()) {
            Point lastSeed = lastPoint(seeds);
            List<Point> seg = buildPath(newSeed.x, newSeed.y);
            // Ensure segment starts at the previous seed.
            if (!seg.isEmpty() && firstPoint(seg).equals(lastSeed)) {
                finalPaths.add(seg);
            } else {
                // Fallback: prepend previous seed if reconstruction start differs.
                seg.add(0, lastSeed);
                finalPaths.add(seg);
            }
        }
        // Commit seed and refresh shortest-path tree.
        seeds.add(newSeed);
        computePathsFromSeed(newSeed.x, newSeed.y);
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
            computePathsFromSeed(x, y);
        } else {
            Point firstSeed = firstPoint(seeds);
            // Close contour if click is near the first seed.
            if (firstSeed.distance(x, y) < 5.0 && seeds.size() > 1) {
                // Finalize closing segment.
                Point lastSeed = lastPoint(seeds);
                Point target = new Point(firstSeed.x, firstSeed.y);
                List<Point> closingSeg = buildPath(target.x, target.y);
                if (!closingSeg.isEmpty() && firstPoint(closingSeg).equals(lastSeed)) {
                    finalPaths.add(closingSeg);
                }
                closed = true;
                repaint();
                extractRegion();
                return;
            }
            // Otherwise add a new manual seed.
            Point newSeed = new Point(x, y);
            addSeed(newSeed);
        }
        repaint();
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        if (seeds.isEmpty() || closed) return;
        int mx = e.getX(), my = e.getY();
        mx = Math.max(0, Math.min(mx, originalImage.getWidth() - 1));
        my = Math.max(0, Math.min(my, originalImage.getHeight() - 1));
        int snapX = mx, snapY = my;

        // Cursor snapping to the strongest edge response in local neighborhood.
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

        // Update live-wire path to the current cursor target.
        currentPath = buildPath(snapX, snapY);
        repaint();
    }

    // Periodic virtual path update for automatic seed insertion.
    private void updateVirtualPath() {
        if (currentPath != null && !currentPath.isEmpty() && !closed) {
            // Use live path endpoint as candidate virtual seed.
            virtualSeed = lastPoint(currentPath);
            List<Point> newVirtualPath = buildPath(virtualSeed.x, virtualSeed.y);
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
