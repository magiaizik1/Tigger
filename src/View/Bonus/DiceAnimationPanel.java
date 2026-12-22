package View.Bonus;

import Model.DiceRollResult;
import Model.Difficulty;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.HierarchyEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Displays an authoritative dice result without rolling dice or deciding moves.
 * The current game model supplies the result; the short settling animation is
 * presentation only. Construct this Swing component on the event dispatch thread.
 */
public final class DiceAnimationPanel extends JPanel {
    private static final int ANIMATION_MILLIS = 420;
    private static final int FRAME_MILLIS = 16;
    private static final Color CARD = new Color(28, 37, 58);
    private static final Color SURFACE = new Color(37, 48, 71);
    private static final Color BORDER = new Color(65, 82, 112);
    private static final Color TEXT = new Color(247, 246, 248);
    private static final Color MUTED = new Color(187, 200, 222);
    private static final Color GOLD = new Color(255, 205, 119);

    private final JLabel status;
    private final JLabel commonSteps;
    private final JLabel homeSteps;
    private final JPanel faces;
    private final DieDisplay regular;
    private final DieDisplay multiplier;
    private final Timer animation;

    private DiceRollResult shown;
    private boolean reducedMotion;
    private long animationStartedNanos;

    public DiceAnimationPanel() {
        super(new BorderLayout(0, 5));
        setBackground(CARD);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER),
                BorderFactory.createEmptyBorder(8, 8, 8, 8)));
        setPreferredSize(new Dimension(340, 192));
        setMinimumSize(new Dimension(230, 158));
        getAccessibleContext().setAccessibleName("Dice result");

        status = label("No roll yet", 15, Font.BOLD, GOLD);
        status.setHorizontalAlignment(SwingConstants.CENTER);
        add(status, BorderLayout.NORTH);

        regular = new DieDisplay("Regular die", DieStyle.REGULAR);
        multiplier = new DieDisplay("Boost", DieStyle.BOOST);
        faces = new JPanel(new GridLayout(1, 0, 8, 0));
        faces.setOpaque(false);
        faces.add(regular);
        add(faces, BorderLayout.CENTER);

        commonSteps = label("Common path: —", 13, Font.PLAIN, MUTED);
        homeSteps = label("Home path: —", 13, Font.PLAIN, MUTED);
        commonSteps.setHorizontalAlignment(SwingConstants.CENTER);
        homeSteps.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel movement = new JPanel(new BorderLayout(4, 0));
        movement.setOpaque(false);
        movement.add(commonSteps, BorderLayout.WEST);
        movement.add(homeSteps, BorderLayout.EAST);
        add(movement, BorderLayout.SOUTH);

        animation = new Timer(FRAME_MILLIS, event -> advanceAnimation());
        animation.setCoalesce(true);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0
                    && !isShowing()) {
                stopAnimation();
            }
        });
        reset();
    }

    /**
     * Shows the result produced by the current game engine/model. A null result
     * clears the panel. The same result instance is not animated again simply
     * because the surrounding game view was refreshed.
     */
    public void showRoll(DiceRollResult roll) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showRoll(roll));
            return;
        }
        if (roll == null) {
            reset();
            return;
        }
        if (roll == shown) {
            return;
        }
        stopAnimation();
        shown = roll;
        regular.display("Regular die", roll.getRegularValue(), DieStyle.REGULAR);
        Integer extra = roll.getMultiplierValue();
        if (extra == null) {
            hideMultiplier();
        } else {
            boolean ultra = roll.isSpecialRoll() || roll.getDifficulty() == Difficulty.HARD;
            multiplier.display(ultra ? "UltraBoost" : "Boost", extra,
                    ultra ? DieStyle.ULTRA_BOOST : DieStyle.BOOST);
            if (multiplier.getParent() != faces) {
                faces.add(multiplier);
            }
        }
        // The displayed numbers come from the model, never from the animation.
        commonSteps.setText("Common path: " + roll.getCommonPathSteps());
        homeSteps.setText("Home path: " + roll.getHomePathSteps());
        updateAccessibleSummary();
        updateStatus();
        revalidate();
        repaint();
        if (!reducedMotion && isVisible() && (!isDisplayable() || isShowing())) {
            animationStartedNanos = System.nanoTime();
            status.setText("Showing roll...");
            setAnimationProgress(0.0);
            animation.start();
        }
    }

    /** Allows the accessibility coordinator to bypass movement immediately. */
    public void setReducedMotion(boolean value) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setReducedMotion(value));
            return;
        }
        reducedMotion = value;
        if (value) {
            stopAnimation();
        }
    }

    /** Clears the result and invalidates any pending animation frame. */
    public void reset() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::reset);
            return;
        }
        stopAnimation();
        shown = null;
        regular.display("Regular die", null, DieStyle.REGULAR);
        hideMultiplier();
        commonSteps.setText("Common path: —");
        homeSteps.setText("Home path: —");
        updateStatus();
        updateAccessibleSummary();
        revalidate();
        repaint();
    }

    @Override
    public void removeNotify() {
        // A screen transition must not leave a Swing timer running.
        stopAnimation();
        super.removeNotify();
    }

    private void hideMultiplier() {
        faces.remove(multiplier);
        multiplier.display("Boost", null, DieStyle.BOOST);
    }

    private void advanceAnimation() {
        if (!animation.isRunning()) {
            return;
        }
        double millis = (System.nanoTime() - animationStartedNanos) / 1_000_000.0;
        double progress = Math.min(1.0, Math.max(0.0, millis / ANIMATION_MILLIS));
        if (progress >= 1.0 || reducedMotion) {
            stopAnimation();
        } else {
            setAnimationProgress(progress);
        }
    }

    private void setAnimationProgress(double progress) {
        // A damped settling motion: the actual pips never change, no RNG is used,
        // and there is no blinking or flashing. At rest both dice are upright.
        double remaining = 1.0 - progress;
        double angle = Math.sin(progress * Math.PI * 4.0) * remaining * 0.19;
        double lift = Math.abs(Math.sin(progress * Math.PI * 2.0)) * remaining * 5.0;
        regular.setMotion(angle, lift);
        multiplier.setMotion(-angle, lift);
    }

    private void stopAnimation() {
        animation.stop();
        regular.setMotion(0.0, 0.0);
        multiplier.setMotion(0.0, 0.0);
        updateStatus();
    }

    private void updateStatus() {
        status.setText(shown == null ? "No roll yet"
                : shown.isSpecialRoll() ? "Special UltraBoost roll" : "Roll result");
    }

    private void updateAccessibleSummary() {
        if (shown == null) {
            getAccessibleContext().setAccessibleDescription("No roll yet.");
            return;
        }
        String extra = shown.getMultiplierValue() == null ? ""
                : ", " + multiplier.caption.getText();
        String prefix = shown.isSpecialRoll() ? "Special roll. " : "";
        getAccessibleContext().setAccessibleDescription(prefix + regular.caption.getText()
                + extra + ". " + commonSteps.getText() + ". " + homeSteps.getText() + ".");
    }

    private static JLabel label(String text, int size, int fontStyle, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(fontStyle, (float) size));
        label.setForeground(color);
        return label;
    }

    private enum DieStyle {
        REGULAR(new Color(255, 255, 250), new Color(217, 226, 239), new Color(86, 103, 129)),
        BOOST(new Color(255, 225, 150), new Color(241, 173, 75), new Color(139, 91, 37)),
        ULTRA_BOOST(new Color(238, 225, 255), new Color(179, 151, 235), new Color(92, 65, 146));

        final Color light;
        final Color dark;
        final Color edge;

        DieStyle(Color light, Color dark, Color edge) {
            this.light = light;
            this.dark = dark;
            this.edge = edge;
        }
    }

    /** Each die has a visible text value as well as a resizable graphical face. */
    private static final class DieDisplay extends JPanel {
        private final JLabel caption;
        private final DieFace face;

        DieDisplay(String name, DieStyle style) {
            super(new BorderLayout(0, 3));
            setOpaque(true);
            setBackground(SURFACE);
            setBorder(BorderFactory.createEmptyBorder(3, 4, 4, 4));
            caption = label(name + ": —", 14, Font.BOLD, TEXT);
            caption.setHorizontalAlignment(SwingConstants.CENTER);
            face = new DieFace(style);
            add(face, BorderLayout.CENTER);
            add(caption, BorderLayout.SOUTH);
            display(name, null, style);
        }

        void display(String name, Integer value, DieStyle style) {
            caption.setText(name + ": " + (value == null ? "—" : value));
            String description = name + ": " + (value == null ? "not rolled" : value);
            getAccessibleContext().setAccessibleName(description);
            face.getAccessibleContext().setAccessibleName(name + " face");
            face.getAccessibleContext().setAccessibleDescription(description);
            face.display(value, style);
        }

        void setMotion(double angle, double lift) {
            face.setMotion(angle, lift);
        }
    }

    /** Vector-painted face: no external image, font symbol or generated roll. */
    private static final class DieFace extends JPanel {
        private static final Color PIP = new Color(19, 27, 42);
        // Positions: upper left/right, middle left/center/right, lower left/right.
        private static final double[][] POSITIONS = {
                {.27, .27}, {.73, .27}, {.27, .50}, {.50, .50},
                {.73, .50}, {.27, .73}, {.73, .73}
        };
        private static final int[][] PIPS = {
                {}, {3}, {0, 6}, {0, 3, 6}, {0, 1, 5, 6},
                {0, 1, 3, 5, 6}, {0, 1, 2, 4, 5, 6}
        };

        private Integer value;
        private DieStyle style;
        private double angle;
        private double lift;

        DieFace(DieStyle style) {
            this.style = style;
            setOpaque(false);
            setMinimumSize(new Dimension(44, 44));
            setPreferredSize(new Dimension(90, 90));
        }

        void display(Integer value, DieStyle style) {
            this.value = value;
            this.style = style;
            repaint();
        }

        void setMotion(double angle, double lift) {
            this.angle = angle;
            this.lift = lift;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            double size = Math.min(86.0, Math.min(getWidth(), getHeight()) * 0.78);
            if (size < 12.0) {
                return;
            }
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double cx = getWidth() / 2.0;
                double cy = getHeight() / 2.0 - 2.0 - lift;
                g.translate(cx, cy);
                g.rotate(angle);
                g.translate(-size / 2.0, -size / 2.0);
                double radius = size * .22;
                RoundRectangle2D face = new RoundRectangle2D.Double(0, 0, size, size, radius, radius);
                if (value == null) {
                    g.setColor(MUTED);
                    g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND, 10, new float[]{4, 4}, 0));
                    g.draw(face);
                    g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.draw(new java.awt.geom.Line2D.Double(size * .38, size / 2, size * .62, size / 2));
                    return;
                }
                // A small base and highlight give the die depth without a
                // flickering texture or perspective that could obscure pips.
                g.setColor(new Color(0, 0, 0, 65));
                g.fill(new RoundRectangle2D.Double(1, 5, size, size, radius, radius));
                g.setColor(style.edge);
                g.fill(new RoundRectangle2D.Double(0, 3, size, size, radius, radius));
                g.setPaint(new GradientPaint(0, 0, style.light, (float) size,
                        (float) size, style.dark));
                g.fill(face);
                g.setStroke(new BasicStroke(1.2f));
                g.setColor(style.edge);
                g.draw(face);
                double diameter = size * .15;
                for (int position : PIPS[value]) {
                    double x = POSITIONS[position][0] * size - diameter / 2;
                    double y = POSITIONS[position][1] * size - diameter / 2;
                    g.setColor(PIP);
                    g.fill(new Ellipse2D.Double(x, y, diameter, diameter));
                }
            } finally {
                g.dispose();
            }
        }
    }
}
