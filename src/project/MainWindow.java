package project;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The application window: toolbar, zoomable canvas, sidebar with tools and the
 * cut-out preview, and a status bar. The tracing itself lives in {@link ImagePanel}.
 */
final class MainWindow extends JFrame {
    private static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");
    private static final String MOD = MAC ? "⌘" : "Ctrl";

    private ImagePanel panel; // null until an image is open
    private File file;

    // Canvas
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final Stage stage = new Stage();
    private final JScrollPane scroll = new JScrollPane(stage);
    private boolean fitOnResize = true; // keep fitting until the user picks a zoom
    private boolean fitShrinkOnly = true; // initial fit never enlarges; the Fit button may

    // Toolbar
    private final JLabel fileLabel = Theme.label("", 12.5f, Font.PLAIN, Theme.MUTED);
    private final Theme.Button saveTop = new Theme.Button("Save cut-out", Theme.Glyph.SAVE, Theme.Kind.PRIMARY);
    private final Theme.Button undoTop = new Theme.Button("", Theme.Glyph.UNDO, Theme.Kind.GHOST);
    private final Theme.Button resetTop = new Theme.Button("", Theme.Glyph.RESET, Theme.Kind.GHOST);
    private final Theme.Button zoomOut = new Theme.Button("", Theme.Glyph.ZOOM_OUT, Theme.Kind.GHOST);
    private final Theme.Button zoomIn = new Theme.Button("", Theme.Glyph.ZOOM_IN, Theme.Kind.GHOST);
    private final Theme.Button fit = new Theme.Button("", Theme.Glyph.FIT, Theme.Kind.GHOST);
    private final JLabel zoomLabel = Theme.label("100%", 12f, Font.PLAIN, Theme.MUTED);

    // Sidebar
    private final JLabel statePill = new JLabel();
    private final JLabel seedCount = Theme.label("", 12f, Font.PLAIN, Theme.MUTED);
    private final JTextArea hint = wrapping(12.5f, Theme.MUTED);
    private final Theme.Button undoSide = new Theme.Button("Undo", Theme.Glyph.UNDO, Theme.Kind.SECONDARY);
    private final Theme.Button resetSide = new Theme.Button("Reset", Theme.Glyph.RESET, Theme.Kind.SECONDARY);
    private final JSlider snap = new JSlider(0, 10, 5);
    private final JLabel snapValue = Theme.label("", 12f, Font.PLAIN, Theme.TEXT);
    private final Theme.Switch autoSeed;
    private final Theme.Switch edges;
    private final Preview preview = new Preview();
    private final JLabel cutoutInfo = Theme.label(" ", 11.5f, Font.PLAIN, Theme.FAINT);
    private final Theme.Button saveSide = new Theme.Button("Save as PNG", Theme.Glyph.SAVE, Theme.Kind.PRIMARY);

    // Status bar
    private final JLabel status = Theme.label("", 12f, Font.PLAIN, Theme.MUTED);
    private final JLabel coords = Theme.label("", 12f, Font.PLAIN, Theme.FAINT);
    private final JLabel busy = Theme.label("", 12f, Font.PLAIN, Theme.WIRE);
    private String flash; // temporary status message (e.g. "Saved to ...")
    private final Timer flashTimer = new Timer(4000, e -> { flash = null; refresh(); });

    MainWindow() {
        super("Intelligent Scissors");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        getContentPane().setBackground(Theme.PANEL);
        setLayout(new BorderLayout());

        autoSeed = new Theme.Switch("Auto-seeding", "Freeze stable stretches of the wire", true,
                on -> { if (panel != null) panel.setAutoSeeding(on); });
        edges = new Theme.Switch("Edge map", "Show what the wire is following", false,
                on -> { if (panel != null) panel.setShowEdges(on); });

        add(buildToolbar(), BorderLayout.NORTH);
        add(buildCanvas(), BorderLayout.CENTER);
        add(buildSidebar(), BorderLayout.EAST);
        add(buildStatusBar(), BorderLayout.SOUTH);
        installKeys();
        if (MAC) setJMenuBar(buildMenuBar());

        // Drop an image anywhere on the window to open it.
        setTransferHandler(new TransferHandler() {
            @Override public boolean canImport(TransferSupport s) {
                return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }
            @Override public boolean importData(TransferSupport s) {
                try {
                    @SuppressWarnings("unchecked")
                    List<File> files = (List<File>) s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.isEmpty()) return false;
                    open(files.get(0));
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        });

        // A busy indicator for the background search; polling is cheap and avoids
        // threading callbacks through the worker.
        new Timer(120, e -> {
            boolean b = panel != null && panel.isSearching();
            String t = b ? "● Searching…" : "";
            if (!t.equals(busy.getText())) busy.setText(t);
        }).start();
        flashTimer.setRepeats(false);

        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1440, (int) (screen.width * 0.85)), Math.min(920, (int) (screen.height * 0.85)));
        setMinimumSize(new Dimension(900, 600));
        setLocationRelativeTo(null);
        refresh();
    }

    // ================================================================= layout

    private JComponent buildToolbar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Theme.PANEL);
        bar.setBorder(BorderFactory.createCompoundBorder(Theme.line(0, 0, 1, 0), new EmptyBorder(8, 14, 8, 10)));

        JPanel left = row(10);
        JLabel logo = new JLabel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                Theme.smooth(g2);
                g2.setColor(new Color(0x12352F));
                g2.fill(new RoundRectangle2D.Double(0, 0, 26, 26, 8, 8));
                Theme.glyph(g2, Theme.Glyph.LOGO, 5, 5, Theme.ACCENT);
                g2.dispose();
            }
        };
        logo.setPreferredSize(new Dimension(26, 26));
        left.add(logo);
        left.add(Theme.label("Intelligent Scissors", 14f, Font.BOLD, Theme.TEXT));
        left.add(fileLabel);
        bar.add(left, BorderLayout.WEST);

        JPanel right = row(4);
        Theme.Button open = new Theme.Button("Open", Theme.Glyph.OPEN, Theme.Kind.SECONDARY);
        open.setToolTipText("Open an image (" + MOD + "O)");
        open.addActionListener(e -> chooseAndOpen());
        undoTop.setToolTipText("Undo last seed (" + MOD + "Z, Backspace, right click)");
        undoTop.addActionListener(e -> undo());
        resetTop.setToolTipText("Clear the contour (Esc)");
        resetTop.addActionListener(e -> reset());
        zoomOut.setToolTipText("Zoom out (" + MOD + "−)");
        zoomOut.addActionListener(e -> zoomBy(1 / 1.25, null));
        zoomIn.setToolTipText("Zoom in (" + MOD + "+)");
        zoomIn.addActionListener(e -> zoomBy(1.25, null));
        fit.setToolTipText("Fit to window (" + MOD + "0); actual size is " + MOD + "1");
        fit.addActionListener(e -> fitToWindow());
        saveTop.setToolTipText("Save the cut-out as a transparent PNG (" + MOD + "S)");
        saveTop.addActionListener(e -> save());
        zoomLabel.setPreferredSize(new Dimension(44, 20));
        zoomLabel.setHorizontalAlignment(SwingConstants.CENTER);

        right.add(undoTop);
        right.add(resetTop);
        right.add(separator());
        right.add(zoomOut);
        right.add(zoomLabel);
        right.add(zoomIn);
        right.add(fit);
        right.add(separator());
        right.add(open);
        right.add(saveTop);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    private JComponent buildCanvas() {
        Theme.styleScrollPane(scroll);
        scroll.getViewport().setBackground(Theme.CANVAS);
        center.setBackground(Theme.CANVAS);
        center.add(buildEmptyState(), "empty");
        center.add(scroll, "image");

        // Cmd/Ctrl + wheel zooms around the cursor; a plain wheel scrolls as usual.
        MouseWheelListener[] defaults = scroll.getMouseWheelListeners();
        for (MouseWheelListener l : defaults) scroll.removeMouseWheelListener(l);
        scroll.addMouseWheelListener(e -> {
            if (panel != null && (e.isControlDown() || e.isMetaDown())) {
                Point at = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), scroll.getViewport());
                zoomBy(Math.pow(1.0015, -e.getPreciseWheelRotation() * 40), at);
            } else {
                for (MouseWheelListener l : defaults) l.mouseWheelMoved(e);
            }
        });
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                if (fitOnResize && panel != null) fitToWindow(fitShrinkOnly);
            }
        });
        return center;
    }

    private JComponent buildEmptyState() {
        JPanel outer = new JPanel(new GridBagLayout());
        outer.setBackground(Theme.CANVAS);

        JPanel card = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                Theme.smooth(g2);
                g2.setColor(Theme.PANEL);
                g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 18, 18));
                g2.setColor(Theme.BORDER);
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{6, 6}, 0));
                g2.draw(new RoundRectangle2D.Double(1, 1, getWidth() - 2, getHeight() - 2, 18, 18));
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(36, 48, 36, 48));

        JLabel big = new JLabel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.translate((getWidth() - 48) / 2, 0);
                g2.scale(3, 3);
                Theme.glyph(g2, Theme.Glyph.LOGO, 0, 0, Theme.ACCENT);
                g2.dispose();
            }
        };
        big.setPreferredSize(new Dimension(48, 52));
        big.setMaximumSize(new Dimension(48, 52));
        card.add(centered(big));
        card.add(Box.createVerticalStrut(14));
        card.add(centered(Theme.label("Open an image to start tracing", 18f, Font.BOLD, Theme.TEXT)));
        card.add(Box.createVerticalStrut(6));
        card.add(centered(Theme.label("Drop a PNG or JPEG anywhere on this window, or", 13f, Font.PLAIN, Theme.MUTED)));
        card.add(Box.createVerticalStrut(16));
        Theme.Button open = new Theme.Button("Open image…", Theme.Glyph.OPEN, Theme.Kind.PRIMARY);
        open.addActionListener(e -> chooseAndOpen());
        open.setMaximumSize(open.getPreferredSize());
        card.add(centered(open));

        List<File> samples = findSamples();
        if (!samples.isEmpty()) {
            card.add(Box.createVerticalStrut(28));
            card.add(centered(Theme.label("OR TRY A SAMPLE", 10.5f, Font.BOLD, Theme.FAINT)));
            card.add(Box.createVerticalStrut(10));
            JPanel thumbs = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
            thumbs.setOpaque(false);
            for (File f : samples) thumbs.add(new SampleThumb(f));
            thumbs.setMaximumSize(thumbs.getPreferredSize());
            card.add(centered(thumbs));
        }
        outer.add(card);
        return outer;
    }

    private JComponent buildSidebar() {
        JPanel side = new SidebarPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBackground(Theme.PANEL);
        side.setBorder(BorderFactory.createCompoundBorder(Theme.line(0, 1, 0, 0), new EmptyBorder(16, 18, 16, 18)));

        // Contour
        side.add(Theme.heading("Contour"));
        JPanel stateRow = new JPanel(new BorderLayout());
        stateRow.setOpaque(false);
        statePill.setFont(Theme.font(12f, Font.BOLD));
        stateRow.add(statePill, BorderLayout.WEST);
        stateRow.add(seedCount, BorderLayout.EAST);
        side.add(left(stateRow));
        side.add(Box.createVerticalStrut(10));
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(hint);
        side.add(Box.createVerticalStrut(12));
        JPanel actions = new JPanel(new GridLayout(1, 2, 8, 0));
        actions.setOpaque(false);
        undoSide.addActionListener(e -> undo());
        resetSide.addActionListener(e -> reset());
        actions.add(undoSide);
        actions.add(resetSide);
        side.add(left(actions));
        side.add(divider());

        // Tools
        side.add(Theme.heading("Tools"));
        JPanel snapHead = new JPanel(new BorderLayout());
        snapHead.setOpaque(false);
        snapHead.add(Theme.label("Cursor snap", 13f, Font.PLAIN, Theme.TEXT), BorderLayout.WEST);
        snapHead.add(snapValue, BorderLayout.EAST);
        side.add(left(snapHead));
        side.add(Box.createVerticalStrut(2));
        side.add(left(Theme.label("Pull the cursor onto a strong edge nearby", 11.5f, Font.PLAIN, Theme.FAINT)));
        Theme.styleSlider(snap);
        snap.addChangeListener(e -> {
            if (panel != null) panel.setSnapRadius(snap.getValue());
            refresh();
        });
        side.add(left(snap));
        side.add(Box.createVerticalStrut(10));
        side.add(autoSeed);
        side.add(Box.createVerticalStrut(12));
        side.add(edges);
        side.add(divider());

        // Cut-out
        side.add(Theme.heading("Cut-out"));
        side.add(left(preview));
        side.add(Box.createVerticalStrut(8));
        side.add(left(cutoutInfo));
        side.add(Box.createVerticalStrut(10));
        saveSide.addActionListener(e -> save());
        side.add(left(saveSide));
        side.add(divider());

        // Shortcuts
        side.add(Theme.heading("Shortcuts"));
        side.add(shortcut("Undo last seed", MOD, "Z"));
        side.add(shortcut("Clear contour", "Esc"));
        side.add(shortcut("Zoom", MOD, "scroll"));
        side.add(shortcut("Toggle edge map", "E"));
        side.add(Box.createVerticalGlue());

        JScrollPane sp = new JScrollPane(side, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        Theme.styleScrollPane(sp);
        sp.getViewport().setBackground(Theme.PANEL);
        sp.setPreferredSize(new Dimension(286, 100));
        return sp;
    }

    private JComponent buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout(16, 0));
        bar.setBackground(Theme.PANEL);
        bar.setBorder(BorderFactory.createCompoundBorder(Theme.line(1, 0, 0, 0), new EmptyBorder(5, 14, 5, 14)));
        bar.add(status, BorderLayout.CENTER);
        JPanel right = row(18);
        right.add(busy);
        right.add(coords);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    @SuppressWarnings("deprecation") // getMenuShortcutKeyMaskEx needs Java 10+; we support 8
    private JMenuBar buildMenuBar() {
        int m = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask();
        JMenuBar mb = new JMenuBar();
        JMenu fileMenu = new JMenu("File");
        fileMenu.add(item("Open…", KeyStroke.getKeyStroke(KeyEvent.VK_O, m), this::chooseAndOpen));
        fileMenu.add(item("Save Cut-out…", KeyStroke.getKeyStroke(KeyEvent.VK_S, m), this::save));
        JMenu edit = new JMenu("Edit");
        edit.add(item("Undo Seed", KeyStroke.getKeyStroke(KeyEvent.VK_Z, m), this::undo));
        edit.add(item("Clear Contour", null, this::reset));
        JMenu view = new JMenu("View");
        view.add(item("Zoom In", KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, m), () -> zoomBy(1.25, null)));
        view.add(item("Zoom Out", KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, m), () -> zoomBy(1 / 1.25, null)));
        view.add(item("Fit to Window", KeyStroke.getKeyStroke(KeyEvent.VK_0, m), this::fitToWindow));
        view.add(item("Actual Size", KeyStroke.getKeyStroke(KeyEvent.VK_1, m), () -> setZoom(1, null)));
        view.addSeparator();
        view.add(item("Toggle Edge Map", null, this::toggleEdges));
        mb.add(fileMenu);
        mb.add(edit);
        mb.add(view);
        return mb;
    }

    private static JMenuItem item(String text, KeyStroke key, Runnable r) {
        JMenuItem it = new JMenuItem(text);
        if (key != null) it.setAccelerator(key);
        it.addActionListener(e -> r.run());
        return it;
    }

    private void installKeys() {
        JRootPane root = getRootPane();
        InputMap im = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = root.getActionMap();
        bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "undo", this::undo);
        bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "undo", this::undo);
        bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "reset", this::reset);
        bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_E, 0), "edges", this::toggleEdges);
        if (!MAC) { // on macOS the menu bar owns these, so they must not fire twice
            int m = InputEvent.CTRL_DOWN_MASK;
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_Z, m), "undo", this::undo);
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_O, m), "open", this::chooseAndOpen);
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_S, m), "save", this::save);
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, m), "zoomIn", () -> zoomBy(1.25, null));
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_PLUS, m), "zoomIn", () -> zoomBy(1.25, null));
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, m), "zoomOut", () -> zoomBy(1 / 1.25, null));
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_0, m), "fit", this::fitToWindow);
            bind(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_1, m), "actual", () -> setZoom(1, null));
        }
    }

    private static void bind(InputMap im, ActionMap am, KeyStroke k, String name, Runnable r) {
        im.put(k, name);
        am.put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { r.run(); }
        });
    }

    // ================================================================= actions

    void chooseAndOpen() {
        JFileChooser fc = new JFileChooser(file != null ? file.getParentFile() : new File("."));
        fc.setDialogTitle("Open Image");
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Images (PNG, JPEG, GIF, BMP)", "png", "jpg", "jpeg", "gif", "bmp"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) open(fc.getSelectedFile());
    }

    void open(File f) {
        BufferedImage img;
        try {
            img = ImageIO.read(f);
        } catch (Exception e) {
            img = null;
        }
        if (img == null) {
            JOptionPane.showMessageDialog(this, "Couldn't read “" + f.getName() + "” as an image.",
                    "Open Image", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (panel != null) panel.dispose();
        file = f;
        panel = new ImagePanel(img);
        panel.setSnapRadius(snap.getValue());
        panel.setAutoSeeding(autoSeed.isOn());
        panel.setShowEdges(edges.isOn());
        panel.setOnChange(this::refresh);
        stage.setImagePanel(panel);
        cards.show(center, "image");
        setTitle("Intelligent Scissors — " + f.getName());
        fileLabel.setText(f.getName() + "  ·  " + img.getWidth() + " × " + img.getHeight());
        fitOnResize = true;
        validate();
        fitToWindow(true);
        refresh();
    }

    /** The open image's panel, or null. For tools/AppScreenshot. */
    ImagePanel imagePanel() {
        return panel;
    }

    private void undo() {
        if (panel != null) panel.undo();
    }

    private void reset() {
        if (panel != null) panel.reset();
    }

    private void toggleEdges() {
        edges.setOn(!edges.isOn(), true);
    }

    private void save() {
        if (panel == null || panel.getCutout() == null) return;
        JFileChooser fc = new JFileChooser(file.getParentFile());
        fc.setDialogTitle("Save Cut-out");
        String base = file.getName().replaceFirst("\\.[^.]+$", "");
        fc.setSelectedFile(new File(file.getParentFile(), base + "-cutout.png"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File out = fc.getSelectedFile();
        if (!out.getName().toLowerCase(Locale.ROOT).endsWith(".png")) {
            out = new File(out.getParentFile(), out.getName() + ".png");
        }
        try {
            ImageIO.write(panel.getCutout(), "png", out);
            flash("Saved " + out.getName() + " to " + out.getParent());
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Couldn't save the image: " + e.getMessage(),
                    "Save Cut-out", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void flash(String msg) {
        flash = msg;
        flashTimer.restart();
        refresh();
    }

    // ================================================================= zoom

    void fitToWindow() {
        fitToWindow(false);
    }

    private void fitToWindow(boolean onlyShrink) {
        if (panel == null) return;
        Dimension view = scroll.getViewport().getExtentSize();
        if (view.width <= 2 * Stage.PAD || view.height <= 2 * Stage.PAD) return; // not laid out yet
        BufferedImage img = panel.getImage();
        double s = Math.min((view.width - 2.0 * Stage.PAD) / img.getWidth(),
                            (view.height - 2.0 * Stage.PAD) / img.getHeight());
        if (onlyShrink) s = Math.min(1, s);
        setZoom(s, null);
        fitOnResize = true;
        fitShrinkOnly = onlyShrink;
    }

    private void zoomBy(double factor, Point anchor) {
        if (panel != null) setZoom(panel.getScale() * factor, anchor);
    }

    // Zoom so the image point under `anchor` (viewport coordinates) stays put.
    private void setZoom(double s, Point anchor) {
        if (panel == null) return;
        s = Math.max(0.05, Math.min(16, s));
        fitOnResize = false;
        JViewport vp = scroll.getViewport();
        if (anchor == null) anchor = new Point(vp.getExtentSize().width / 2, vp.getExtentSize().height / 2);
        Point view = vp.getViewPosition();
        double old = panel.getScale();
        double ix = (view.x + anchor.x - panel.getX()) / old;
        double iy = (view.y + anchor.y - panel.getY()) / old;
        panel.setScale(s);
        scroll.validate();
        Dimension ext = vp.getExtentSize(), size = stage.getSize();
        int nx = (int) Math.round(ix * s + panel.getX() - anchor.x);
        int ny = (int) Math.round(iy * s + panel.getY() - anchor.y);
        nx = Math.max(0, Math.min(nx, size.width - ext.width));
        ny = Math.max(0, Math.min(ny, size.height - ext.height));
        vp.setViewPosition(new Point(nx, ny));
        refresh();
    }

    // ================================================================= state -> widgets

    private void refresh() {
        boolean has = panel != null;
        int n = has ? panel.getSeedCount() : 0;
        boolean closed = has && panel.isClosed();
        BufferedImage cut = has ? panel.getCutout() : null;

        undoTop.setEnabled(n > 0);
        undoSide.setEnabled(n > 0);
        resetTop.setEnabled(n > 0);
        resetSide.setEnabled(n > 0);
        saveTop.setEnabled(cut != null);
        saveSide.setEnabled(cut != null);
        zoomIn.setEnabled(has);
        zoomOut.setEnabled(has);
        fit.setEnabled(has);
        zoomLabel.setText(has ? Math.round(panel.getScale() * 100) + "%" : "—");

        String state;
        Color c;
        if (!has) { state = "No image"; c = Theme.FAINT; }
        else if (closed) { state = cut != null ? "Closed" : "Closing…"; c = Theme.ACCENT; }
        else if (n > 0) { state = "Tracing"; c = Theme.WIRE; }
        else { state = "Ready"; c = Theme.MUTED; }
        statePill.setText("●  " + state);
        statePill.setForeground(c);
        seedCount.setText(n == 0 ? "" : n + (n == 1 ? " seed" : " seeds"));

        String h;
        if (!has) h = "Open an image to begin.";
        else if (closed) h = "Done. Save the cut-out, undo to reopen the contour, or press Esc to start over.";
        else if (n == 0) h = "Click on the edge of the object you want to cut out.";
        else if (n == 1) h = "Move along the edge; the orange wire follows it. Click to lock a segment.";
        else h = "Keep clicking along the edge. Click the first seed to close the contour.";
        hint.setText(h);

        int r = snap.getValue();
        snapValue.setText(r == 0 ? "Off" : r + " px");

        preview.setImage(cut);
        cutoutInfo.setText(cut != null ? cut.getWidth() + " × " + cut.getHeight() + " px, transparent PNG"
                : "Close the contour to see the cut-out here.");

        status.setText(flash != null ? flash : (has ? h : "Drop an image here or press " + MOD + "O"));
        status.setForeground(flash != null ? Theme.ACCENT : Theme.MUTED);
        Point p = has ? panel.getCursorPoint() : null;
        coords.setText(p == null ? "" : String.format(Locale.ROOT, "x %d   y %d   edge %d%%",
                p.x, p.y, Math.round(panel.edgeStrength(p.x, p.y) * 100)));
    }

    // ================================================================= helpers

    private static JPanel row(int gap) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, 0));
        p.setOpaque(false);
        return p;
    }

    private static JTextArea wrapping(float size, Color color) {
        JTextArea t = new JTextArea();
        t.setEditable(false);
        t.setFocusable(false);
        t.setLineWrap(true);
        t.setWrapStyleWord(true);
        t.setOpaque(false);
        t.setBorder(null);
        t.setFont(Theme.font(size, Font.PLAIN));
        t.setForeground(color);
        t.setRows(2);
        return t;
    }

    private static JComponent separator() {
        JComponent s = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(Theme.BORDER);
                g.fillRect(getWidth() / 2, 5, 1, getHeight() - 10);
            }
        };
        s.setPreferredSize(new Dimension(13, 30));
        return s;
    }

    private static JComponent divider() {
        JPanel d = new JPanel(new BorderLayout());
        d.setOpaque(false);
        d.setBorder(new EmptyBorder(13, 0, 13, 0));
        JComponent line = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(Theme.BORDER);
                g.fillRect(0, 0, getWidth(), 1);
            }
        };
        line.setPreferredSize(new Dimension(10, 1));
        d.add(line);
        d.setAlignmentX(Component.LEFT_ALIGNMENT);
        d.setMaximumSize(new Dimension(Short.MAX_VALUE, 27));
        return d;
    }

    private static <T extends JComponent> T left(T c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (!(c instanceof JLabel)) { // labels keep their natural size, which changes with the text
            Dimension pref = c.getPreferredSize();
            c.setMaximumSize(new Dimension(Short.MAX_VALUE, pref.height));
        }
        return c;
    }

    private static JComponent centered(JComponent c) {
        c.setAlignmentX(Component.CENTER_ALIGNMENT);
        if (c instanceof JLabel) ((JLabel) c).setHorizontalAlignment(SwingConstants.CENTER);
        return c;
    }

    private static JComponent shortcut(String what, String... caps) {
        JPanel r = new JPanel(new BorderLayout());
        r.setOpaque(false);
        r.setBorder(new EmptyBorder(3, 0, 3, 0));
        r.add(Theme.label(what, 12.5f, Font.PLAIN, Theme.MUTED), BorderLayout.WEST);
        r.add(Theme.keys(caps), BorderLayout.EAST);
        return left(r);
    }

    // Sample photos shipped in docs/samples, looked up from the working directory
    // and from wherever the classes were loaded (out/ or the jar).
    private static List<File> findSamples() {
        List<File> dirs = new ArrayList<>();
        dirs.add(new File("docs/samples"));
        try {
            File loc = new File(MainWindow.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            dirs.add(new File(loc.getParentFile(), "docs/samples"));
        } catch (Exception ignored) {
            // no code source (unusual); the working directory is enough
        }
        for (File d : dirs) {
            File[] fs = d.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g)"));
            if (fs != null && fs.length > 0) {
                java.util.Arrays.sort(fs);
                List<File> out = new ArrayList<>();
                for (int i = 0; i < Math.min(3, fs.length); i++) out.add(fs[i]);
                return out;
            }
        }
        return new ArrayList<>();
    }

    // ================================================================= components

    /** Sidebar content that always takes the scroll pane's width (never scrolls sideways). */
    private static final class SidebarPanel extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return r.height; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof JViewport && getParent().getHeight() > getPreferredSize().height;
        }
    }

    /** Holds the image panel, centred with a margin and a soft shadow. */
    private static final class Stage extends JPanel {
        static final int PAD = 28;
        private ImagePanel panel;

        Stage() {
            super(new GridBagLayout());
            setBackground(Theme.CANVAS);
            setBorder(new EmptyBorder(PAD, PAD, PAD, PAD));
        }

        void setImagePanel(ImagePanel p) {
            removeAll();
            panel = p;
            add(p);
            revalidate();
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (panel == null) return;
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.smooth(g2);
            Rectangle r = panel.getBounds();
            for (int i = 6; i >= 1; i--) {
                g2.setColor(new Color(0, 0, 0, 14));
                g2.fill(new RoundRectangle2D.Double(r.x - i, r.y - i + 3, r.width + 2 * i, r.height + 2 * i, 2 * i, 2 * i));
            }
            Theme.checker(g2, r.x, r.y, r.width, r.height, 10); // shows through transparent PNGs
            g2.dispose();
        }
    }

    /** The cut-out on a checkerboard, scaled to fit. */
    private static final class Preview extends JComponent {
        private BufferedImage img;

        void setImage(BufferedImage i) {
            if (i != img) {
                img = i;
                repaint();
            }
        }

        @Override public Dimension getPreferredSize() { return new Dimension(250, 140); }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.smooth(g2);
            int w = getWidth(), h = getHeight();
            RoundRectangle2D box = new RoundRectangle2D.Double(0, 0, w, h, 12, 12);
            g2.setColor(Theme.CANVAS);
            g2.fill(box);
            if (img != null) {
                g2.clip(box);
                Theme.checker(g2, 0, 0, w, h, 8);
                double s = Math.min((w - 20.0) / img.getWidth(), (h - 20.0) / img.getHeight());
                s = Math.min(s, 2);
                int iw = (int) Math.round(img.getWidth() * s), ih = (int) Math.round(img.getHeight() * s);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.drawImage(img, (w - iw) / 2, (h - ih) / 2, iw, ih, null);
                g2.setClip(null);
            } else {
                g2.setColor(Theme.BORDER);
                g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{5, 5}, 0));
                g2.draw(new RoundRectangle2D.Double(0.6, 0.6, w - 1.2, h - 1.2, 12, 12));
                Theme.glyph(g2, Theme.Glyph.LOGO, w / 2 - 8, h / 2 - 8, Theme.FAINT);
            }
            g2.dispose();
        }
    }

    /** A clickable sample photo on the empty screen. */
    private final class SampleThumb extends JComponent {
        private final File f;
        private BufferedImage thumb;
        private boolean hover;

        SampleThumb(File f) {
            this.f = f;
            setPreferredSize(new Dimension(132, 112));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(f.getName());
            try {
                BufferedImage src = ImageIO.read(f);
                if (src != null) {
                    double s = Math.max(132.0 / src.getWidth(), 88.0 / src.getHeight());
                    int w = (int) Math.ceil(src.getWidth() * s), h = (int) Math.ceil(src.getHeight() * s);
                    thumb = new BufferedImage(132, 88, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = thumb.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(src, (132 - w) / 2, (88 - h) / 2, w, h, null);
                    g.dispose();
                }
            } catch (Exception ignored) {
                // a broken sample just shows an empty tile
            }
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                @Override public void mouseClicked(MouseEvent e) { open(SampleThumb.this.f); }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.smooth(g2);
            RoundRectangle2D box = new RoundRectangle2D.Double(0, 0, 132, 88, 10, 10);
            g2.setColor(Theme.CARD);
            g2.fill(box);
            if (thumb != null) {
                Shape old = g2.getClip();
                g2.clip(box);
                g2.drawImage(thumb, 0, 0, null);
                g2.setClip(old);
            }
            g2.setColor(hover ? Theme.ACCENT : Theme.BORDER);
            g2.setStroke(new BasicStroke(hover ? 2f : 1f));
            g2.draw(new RoundRectangle2D.Double(0.5, 0.5, 131, 87, 10, 10));
            g2.setFont(Theme.font(12f, Font.PLAIN));
            g2.setColor(hover ? Theme.TEXT : Theme.MUTED);
            String name = f.getName().replaceFirst("\\.[^.]+$", "");
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(name, (132 - fm.stringWidth(name)) / 2, 106);
            g2.dispose();
        }
    }
}
