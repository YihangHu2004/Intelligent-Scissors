package project;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicSliderUI;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Consumer;

/**
 * Colours, fonts and the handful of custom-painted widgets the window is built from.
 * Everything is plain Swing, so the app stays dependency-free and looks the same on
 * macOS, Windows and Linux whatever the system look-and-feel is.
 */
final class Theme {
    private Theme() { }

    static final Color CANVAS = new Color(0x0E1013);   // behind the image
    static final Color PANEL = new Color(0x171A1E);    // toolbar, sidebar, status bar
    static final Color CARD = new Color(0x20242A);     // buttons, preview box
    static final Color CARD_HOVER = new Color(0x2A2F36);
    static final Color BORDER = new Color(0x2A2F36);
    static final Color TEXT = new Color(0xE7E9EC);
    static final Color MUTED = new Color(0x9AA2AD);
    static final Color FAINT = new Color(0x656D78);
    static final Color ACCENT = ImagePanel.CONTOUR;    // teal: the locked contour
    static final Color ACCENT_HOVER = new Color(0x5EEAD4);
    static final Color ON_ACCENT = new Color(0x05201D);
    static final Color WIRE = ImagePanel.WIRE;         // orange: the live wire

    private static Font base;

    static Font font(float size, int style) {
        if (base == null) {
            Font f = UIManager.getFont("Label.font");
            base = f != null ? f : new Font(Font.SANS_SERIF, Font.PLAIN, 13);
        }
        return base.deriveFont(style, size);
    }

    static void smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    static JLabel label(String text, float size, int style, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font(size, style));
        l.setForeground(color);
        return l;
    }

    /** Small upper-case section heading. */
    static JLabel heading(String text) {
        JLabel l = label(text.toUpperCase(java.util.Locale.ROOT), 10.5f, Font.BOLD, FAINT);
        l.setBorder(new EmptyBorder(0, 0, 8, 0));
        return l;
    }

    static Border line(int top, int left, int bottom, int right) {
        return BorderFactory.createMatteBorder(top, left, bottom, right, BORDER);
    }

    /** Transparency checkerboard. */
    static void checker(Graphics2D g, int x, int y, int w, int h, int cell) {
        Shape old = g.getClip();
        g.clipRect(x, y, w, h);
        g.setColor(new Color(0x2B2F35));
        g.fillRect(x, y, w, h);
        g.setColor(new Color(0x353A41));
        for (int yy = 0; yy * cell < h; yy++)
            for (int xx = (yy & 1); xx * cell < w; xx += 2)
                g.fillRect(x + xx * cell, y + yy * cell, cell, cell);
        g.setClip(old);
    }

    // ---------------------------------------------------------------- icons

    enum Glyph { OPEN, SAVE, UNDO, RESET, ZOOM_IN, ZOOM_OUT, FIT, LOGO }

    /** 16x16 line icons drawn with Java2D, so there are no image assets to ship. */
    static void glyph(Graphics2D g, Glyph glyph, int x, int y, Color c) {
        Graphics2D g2 = (Graphics2D) g.create();
        smooth(g2);
        g2.translate(x, y);
        g2.setColor(c);
        g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Double();
        switch (glyph) {
            case OPEN: // folder
                p.moveTo(1.5, 4); p.lineTo(6, 4); p.lineTo(7.5, 5.5); p.lineTo(14.5, 5.5);
                p.lineTo(14.5, 13); p.lineTo(1.5, 13); p.closePath();
                break;
            case SAVE: // arrow into tray
                p.moveTo(8, 2); p.lineTo(8, 10);
                p.moveTo(4.5, 6.8); p.lineTo(8, 10.3); p.lineTo(11.5, 6.8);
                p.moveTo(2, 11); p.lineTo(2, 14); p.lineTo(14, 14); p.lineTo(14, 11);
                break;
            case UNDO: // curved arrow
                p.moveTo(5, 3); p.lineTo(2, 6); p.lineTo(5, 9);
                p.moveTo(2, 6); p.lineTo(10, 6);
                p.curveTo(15, 6, 15, 13.5, 10, 13.5); p.lineTo(6, 13.5);
                break;
            case RESET: // cross
                p.moveTo(4, 4); p.lineTo(12, 12); p.moveTo(12, 4); p.lineTo(4, 12);
                break;
            case ZOOM_IN:
            case ZOOM_OUT:
                g2.draw(new Ellipse2D.Double(2, 2, 9, 9));
                p.moveTo(10, 10); p.lineTo(14, 14);
                p.moveTo(4.5, 6.5); p.lineTo(8.5, 6.5);
                if (glyph == Glyph.ZOOM_IN) { p.moveTo(6.5, 4.5); p.lineTo(6.5, 8.5); }
                break;
            case FIT: // four corners
                p.moveTo(2, 6); p.lineTo(2, 2); p.lineTo(6, 2);
                p.moveTo(10, 2); p.lineTo(14, 2); p.lineTo(14, 6);
                p.moveTo(14, 10); p.lineTo(14, 14); p.lineTo(10, 14);
                p.moveTo(6, 14); p.lineTo(2, 14); p.lineTo(2, 10);
                break;
            case LOGO: // a contour hugging a blob, with seed dots
                g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                p.moveTo(3, 9); p.curveTo(2, 4, 7, 1.5, 10.5, 3);
                p.curveTo(14.5, 4.5, 15, 10, 11.5, 12.5); p.curveTo(8, 15, 4, 13.5, 3, 9);
                g2.draw(p);
                g2.setColor(Color.WHITE);
                g2.fill(new Ellipse2D.Double(1.2, 7.2, 3.6, 3.6));
                g2.fill(new Ellipse2D.Double(8.7, 1.2, 3.6, 3.6));
                g2.setColor(WIRE);
                g2.fill(new Ellipse2D.Double(9.7, 10.7, 3.6, 3.6));
                g2.dispose();
                return;
        }
        g2.draw(p);
        g2.dispose();
    }

    // ---------------------------------------------------------------- buttons

    enum Kind { PRIMARY, SECONDARY, GHOST }

    /** Flat rounded button with an optional glyph. Never takes focus, so shortcuts keep working. */
    static final class Button extends JButton {
        private final Kind kind;
        private final Glyph glyph;
        private boolean hover;

        Button(String text, Glyph glyph, Kind kind) {
            super(text);
            this.kind = kind;
            this.glyph = glyph;
            setFont(font(12.5f, Font.PLAIN));
            setFocusable(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            String t = getText();
            boolean hasText = t != null && !t.isEmpty();
            int w = (hasText ? fm.stringWidth(t) : 0) + (glyph != null ? 16 : 0)
                    + (glyph != null && hasText ? 7 : 0) + (hasText ? 24 : 14);
            return new Dimension(w, 30);
        }

        @Override
        public Dimension getMaximumSize() {
            if (isMaximumSizeSet()) return super.getMaximumSize();
            return new Dimension(Short.MAX_VALUE, getPreferredSize().height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            smooth(g2);
            boolean on = isEnabled();
            boolean down = getModel().isArmed() && getModel().isPressed();
            Color bg = null, fg;
            switch (kind) {
                case PRIMARY:
                    bg = !on ? CARD : (hover || down ? ACCENT_HOVER : ACCENT);
                    fg = on ? ON_ACCENT : FAINT;
                    break;
                case SECONDARY:
                    bg = on && (hover || down) ? CARD_HOVER : CARD;
                    fg = on ? TEXT : FAINT;
                    break;
                default:
                    if (on && (hover || down)) bg = CARD;
                    fg = on ? (hover ? TEXT : MUTED) : FAINT;
            }
            int w = getWidth(), h = getHeight();
            if (bg != null) {
                g2.setColor(bg);
                g2.fill(new RoundRectangle2D.Double(0, 0, w, h, 9, 9));
            }
            String t = getText();
            boolean hasText = t != null && !t.isEmpty();
            FontMetrics fm = g2.getFontMetrics(getFont());
            int content = (hasText ? fm.stringWidth(t) : 0) + (glyph != null ? 16 : 0)
                    + (glyph != null && hasText ? 7 : 0);
            int x = (w - content) / 2;
            if (glyph != null) {
                glyph(g2, glyph, x, (h - 16) / 2, fg);
                x += 23;
            }
            if (hasText) {
                g2.setFont(getFont());
                g2.setColor(fg);
                g2.drawString(t, x, (h - fm.getHeight()) / 2 + fm.getAscent());
            }
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- switch row

    /** A labelled on/off switch with a caption underneath; the whole row is clickable. */
    static final class Switch extends JComponent {
        private final String title, caption;
        private boolean on;
        private final Consumer<Boolean> onToggle;

        Switch(String title, String caption, boolean on, Consumer<Boolean> onToggle) {
            this.title = title;
            this.caption = caption;
            this.on = on;
            this.onToggle = onToggle;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setAlignmentX(LEFT_ALIGNMENT);
            addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) { setOn(!Switch.this.on, true); }
            });
        }

        boolean isOn() { return on; }

        void setOn(boolean v, boolean notify) {
            if (v == on) return;
            on = v;
            repaint();
            if (notify) onToggle.accept(v);
        }

        @Override public Dimension getPreferredSize() { return new Dimension(232, 40); }
        @Override public Dimension getMaximumSize() { return new Dimension(Short.MAX_VALUE, 40); }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            smooth(g2);
            int w = getWidth();
            g2.setFont(font(13f, Font.PLAIN));
            g2.setColor(TEXT);
            g2.drawString(title, 0, 15);
            g2.setFont(font(11.5f, Font.PLAIN));
            g2.setColor(FAINT);
            g2.drawString(caption, 0, 33);
            int tw = 32, th = 18, tx = w - tw, ty = 2;
            g2.setColor(on ? ACCENT : CARD_HOVER);
            g2.fill(new RoundRectangle2D.Double(tx, ty, tw, th, th, th));
            int knob = th - 4;
            g2.setColor(on ? Color.WHITE : MUTED);
            g2.fill(new Ellipse2D.Double(on ? tx + tw - knob - 2 : tx + 2, ty + 2, knob, knob));
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- slider

    static void styleSlider(JSlider s) {
        s.setOpaque(false);
        s.setFocusable(false);
        s.setUI(new BasicSliderUI(s) {
            @Override protected Dimension getThumbSize() { return new Dimension(16, 16); }
            @Override public void paintFocus(Graphics g) { }
            @Override public void paintTrack(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                smooth(g2);
                int cy = trackRect.y + trackRect.height / 2;
                g2.setColor(CARD_HOVER);
                g2.fill(new RoundRectangle2D.Double(trackRect.x, cy - 2, trackRect.width, 4, 4, 4));
                int tx = thumbRect.x + thumbRect.width / 2;
                g2.setColor(ACCENT);
                g2.fill(new RoundRectangle2D.Double(trackRect.x, cy - 2, tx - trackRect.x, 4, 4, 4));
                g2.dispose();
            }
            @Override public void paintThumb(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                smooth(g2);
                Rectangle r = thumbRect;
                g2.setColor(Color.WHITE);
                g2.fill(new Ellipse2D.Double(r.x + 1, r.y + 1, 14, 14));
                g2.setColor(ACCENT);
                g2.setStroke(new BasicStroke(2f));
                g2.draw(new Ellipse2D.Double(r.x + 2, r.y + 2, 12, 12));
                g2.dispose();
            }
        });
    }

    // ---------------------------------------------------------------- scroll bars

    static void styleScrollPane(JScrollPane sp) {
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setViewportBorder(null);
        sp.getVerticalScrollBar().setUI(new ThinScrollBar());
        sp.getHorizontalScrollBar().setUI(new ThinScrollBar());
        sp.getVerticalScrollBar().setPreferredSize(new Dimension(10, 10));
        sp.getHorizontalScrollBar().setPreferredSize(new Dimension(10, 10));
        sp.getVerticalScrollBar().setUnitIncrement(24);
        sp.getHorizontalScrollBar().setUnitIncrement(24);
        JPanel corner = new JPanel();
        corner.setBackground(CANVAS);
        sp.setCorner(ScrollPaneConstants.LOWER_RIGHT_CORNER, corner);
    }

    private static final class ThinScrollBar extends BasicScrollBarUI {
        @Override protected void configureScrollBarColors() {
            trackColor = CANVAS;
            thumbColor = new Color(0x3A4048);
        }
        @Override protected JButton createDecreaseButton(int o) { return zero(); }
        @Override protected JButton createIncreaseButton(int o) { return zero(); }
        private static JButton zero() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            return b;
        }
        @Override protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            g.setColor(CANVAS);
            g.fillRect(r.x, r.y, r.width, r.height);
        }
        @Override protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty()) return;
            Graphics2D g2 = (Graphics2D) g.create();
            smooth(g2);
            g2.setColor(isDragging ? new Color(0x55606B) : thumbColor);
            g2.fill(new RoundRectangle2D.Double(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 6, 6));
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- key caps

    /** A shortcut written as key caps, e.g. keys("⌘", "Z"). */
    static JComponent keys(String... caps) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 0));
        row.setOpaque(false);
        for (String c : caps) {
            JLabel k = new JLabel(c) {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    smooth(g2);
                    g2.setColor(CARD);
                    g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 6, 6));
                    g2.setColor(BORDER);
                    g2.draw(new RoundRectangle2D.Double(0.5, 0.5, getWidth() - 1, getHeight() - 1, 6, 6));
                    g2.dispose();
                    super.paintComponent(g);
                }
            };
            k.setFont(font(11f, Font.PLAIN));
            k.setForeground(MUTED);
            k.setHorizontalAlignment(SwingConstants.CENTER);
            k.setBorder(new EmptyBorder(2, 6, 2, 6));
            row.add(k);
        }
        return row;
    }
}
