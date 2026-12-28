package View;

import Model.RollKind;
import Model.AccessProfile;
import Model.BonusContracts.RollDto;
import Model.Difficulty;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.JViewport;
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
import java.awt.Rectangle;
import java.util.Objects;
import java.util.UUID;
import java.util.Set;
import java.util.HashSet;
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
    private static final Color CARD = UiTheme.PAPER;
    private static final Color SURFACE = UiTheme.LIGHT_SURFACE;
    private static final Color BORDER = UiTheme.LIGHT_BORDER;
    private static final Color TEXT = UiTheme.PLUM;
    private static final Color MUTED = UiTheme.DARK_MUTED;
    private static final Color GOLD = UiTheme.GOLD_INK;

    private final JLabel status;
    private final JLabel commonSteps;
    private final JLabel homeSteps;
    private final JPanel faces;
    private final MovementSummary movement;
    private final DiceContent content;
    private final DieDisplay regular;
    private final DieDisplay multiplier;
    private final Timer animation;

    private RollDto shown;
    private final Set<UUID> shownEvents = new HashSet<>();
    private Difficulty difficulty;
    private boolean reducedMotion;
    private long animationStartedNanos;

    public DiceAnimationPanel() {
        super(new BorderLayout(0, 5));
        setBackground(CARD);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1, true),
                BorderFactory.createEmptyBorder(8, 8, 8, 8)));
        setPreferredSize(new Dimension(340, 192));
        setMinimumSize(new Dimension(230, 158));
        getAccessibleContext().setAccessibleName("Dice result");

        status = label("No roll yet", 15, Font.BOLD, GOLD);
        status.setHorizontalAlignment(SwingConstants.CENTER);


        regular = new DieDisplay("Regular die", DieStyle.REGULAR);
        multiplier = new DieDisplay("Boost", DieStyle.BOOST);
        faces = new JPanel(new GridLayout(0, 1, 8, 8));
        faces.setOpaque(false);
        faces.add(regular);


        commonSteps = label("Common path: —", 13, Font.PLAIN, MUTED);
        homeSteps = label("Home path: —", 13, Font.PLAIN, MUTED);
        commonSteps.setHorizontalAlignment(SwingConstants.CENTER);
        homeSteps.setHorizontalAlignment(SwingConstants.CENTER);
        movement = new MovementSummary();
        content = new DiceContent();
        JScrollPane scroll = new JScrollPane(content,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.getAccessibleContext().setAccessibleName("Dice results and movement");
        add(scroll, BorderLayout.CENTER);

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

    /** Set the session difficulty before calling the one-argument snapshot API. */
    public void setDifficulty(Difficulty value) {
        Objects.requireNonNull(value, "Session difficulty");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setDifficulty(value));
            return;
        }
        if (difficulty != value) {
            reset();
            difficulty = value;
        }
    }

    /**
     * The shared DTO is authoritative. Difficulty is supplied separately because
     * Medium and Hard can produce identical normal multiplier values.
     */
    public void showRoll(RollDto roll) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showRoll(roll));
            return;
        }
        if (roll == null) {
            reset();
            return;
        }
        if (difficulty == null) throw new IllegalStateException("Set session difficulty before showing a roll.");
        displayRoll(roll, false, true);
    }

    /** Atomic roll adapter: use the snapshot lastRoll evidence and its dice difficulty. */
    public void showRoll(RollDto roll, Difficulty sessionDifficulty) {
        Objects.requireNonNull(sessionDifficulty, "Session difficulty");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showRoll(roll, sessionDifficulty));
            return;
        }
        setDifficulty(sessionDifficulty);
        showRoll(roll);
    }

    /** Event-aware adapter: retries/replayed snapshots cannot animate a roll twice. */
    public void showRoll(RollDto roll, Difficulty sessionDifficulty, UUID eventId) {
        showEventRoll(roll, sessionDifficulty, eventId, true);
    }

    /** Restore a saved result without replaying its animation. */
    public void showSettledRoll(RollDto roll, Difficulty sessionDifficulty, UUID eventId) {
        showEventRoll(roll, sessionDifficulty, eventId, false);
    }

    private void showEventRoll(RollDto roll, Difficulty sessionDifficulty, UUID eventId, boolean animate) {
        Objects.requireNonNull(roll, "Authoritative roll");
        Objects.requireNonNull(sessionDifficulty, "Session difficulty");
        Objects.requireNonNull(eventId, "Roll event ID");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showEventRoll(roll, sessionDifficulty, eventId, animate));
            return;
        }
        if (shownEvents.contains(eventId)) return;
        if (difficulty != sessionDifficulty) {
            stopAnimation();
            difficulty = sessionDifficulty;
        }
        shownEvents.add(eventId);
        displayRoll(roll, true, animate);
    }

    private void displayRoll(RollDto roll, boolean force, boolean animate) {
        if (!force && roll == shown) return;
        stopAnimation();
        shown = roll;
        regular.display("Regular die", roll.regular(), DieStyle.REGULAR);
        Integer extra = roll.multiplier();
        if (extra == null) {
            hideMultiplier();
        } else {
            boolean ultra = roll.kind() == RollKind.SPECIAL || difficulty == Difficulty.HARD;
            multiplier.display(ultra ? "UltraBoost" : "Boost", extra,
                    ultra ? DieStyle.ULTRA_BOOST : DieStyle.BOOST);
            if (multiplier.getParent() != faces) {
                faces.add(multiplier);
            }
        }
        // The displayed numbers come from the model, never from the animation.
        commonSteps.setText("Common path: " + roll.commonSteps());
        homeSteps.setText("Home path: " + roll.homeSteps());
        updateAccessibleSummary();
        updateStatus();
        revalidate();
        repaint();
        if (animate && !reducedMotion && isVisible() && (!isDisplayable() || isShowing())) {
            animationStartedNanos = System.nanoTime();
            status.setText("Showing roll...");
            setAnimationProgress(0.0);
            animation.start();
        }
    }

    /** Scale both dice, including the multiplier while it is detached. */
    public void setAccessProfile(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setAccessProfile(profile));
            return;
        }
        boolean contrast = profile.highContrast();
        setBackground(contrast ? Color.BLACK : CARD);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(contrast ? Color.WHITE : BORDER, 1, true),
                BorderFactory.createEmptyBorder(8, 8, 8, 8)));
        status.setFont(status.getFont().deriveFont(15f * profile.textPercent()/100));
        status.setForeground(contrast ? Color.WHITE : GOLD);
        for (JLabel label : java.util.List.of(commonSteps, homeSteps)) {
            label.setFont(label.getFont().deriveFont(13f * profile.textPercent()/100));
            label.setForeground(contrast ? Color.WHITE : MUTED);
        }
        for (DieDisplay die : java.util.List.of(regular, multiplier)) {
            die.setBackground(contrast ? Color.BLACK : SURFACE);
            die.caption.setFont(die.caption.getFont().deriveFont(14f * profile.textPercent()/100));
            die.caption.setForeground(contrast ? Color.WHITE : TEXT);
            die.face.highContrast = contrast;
            die.face.repaint();
        }
        // At enlarged text sizes allow enough vertical space for stacked faces.
        setPreferredSize(new Dimension(340, 192 + (profile.textPercent()-100)));
        setReducedMotion(profile.reducedMotion());
        revalidate();
        repaint();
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
        shownEvents.clear();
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
                : shown.kind() == RollKind.SPECIAL ? "Special UltraBoost roll" : "Roll result");
    }

    private void updateAccessibleSummary() {
        if (shown == null) {
            getAccessibleContext().setAccessibleDescription("No roll yet.");
            return;
        }
        String extra = shown.multiplier() == null ? ""
                : ", " + multiplier.caption.getText();
        String prefix = shown.kind() == RollKind.SPECIAL ? "Special roll. " : "";
        getAccessibleContext().setAccessibleDescription(prefix + regular.caption.getText()
                + extra + ". " + commonSteps.getText() + ". " + homeSteps.getText() + ".");
    }

    private final class MovementSummary extends JPanel {
        private static final int GAP = 4;

        MovementSummary() {
            setLayout(null);
            setOpaque(false);
            add(commonSteps);
            add(homeSteps);
        }

        int minimumWidth() {
            return Math.max(commonSteps.getPreferredSize().width, homeSteps.getPreferredSize().width);
        }

        private boolean stacked(int width) {
            return commonSteps.getPreferredSize().width + homeSteps.getPreferredSize().width + GAP > width;
        }

        int heightAt(int width) {
            int a = commonSteps.getPreferredSize().height;
            int b = homeSteps.getPreferredSize().height;
            return stacked(width) ? a + GAP + b : Math.max(a, b);
        }

        @Override public void doLayout() {
            Dimension a = commonSteps.getPreferredSize();
            Dimension b = homeSteps.getPreferredSize();
            if (stacked(getWidth())) {
                commonSteps.setBounds(0, 0, getWidth(), a.height);
                homeSteps.setBounds(0, a.height + GAP, getWidth(), b.height);
            } else {
                int height = heightAt(getWidth());
                commonSteps.setBounds(0, 0, a.width, height);
                homeSteps.setBounds(getWidth() - b.width, 0, b.width, height);
            }
        }
    }

    /** Content expands with actual font metrics. A constrained host scrolls rather than clipping. */
    private final class DiceContent extends JPanel implements Scrollable {
        private static final int GAP = 5;
        private static final int DIE_GAP = 8;

        DiceContent() {
            setLayout(null);
            setOpaque(false);
            add(status);
            add(faces);
            add(movement);
        }

        private int widestDie() {
            return Math.max(regular.minimumReadableWidth(), multiplier.getParent() == faces
                    ? multiplier.minimumReadableWidth() : 0);
        }

        private int minimumReadableWidth() {
            return Math.max(status.getPreferredSize().width,
                    Math.max(widestDie(), movement.minimumWidth()));
        }

        private int columns(int width) {
            return faces.getComponentCount() == 2 && width >= 2 * widestDie() + DIE_GAP ? 2 : 1;
        }

        private int minimumFaceHeight(int width) {
            int rows = (faces.getComponentCount() + columns(width) - 1) / columns(width);
            int height = Math.max(regular.minimumReadableHeight(), multiplier.getParent() == faces
                    ? multiplier.minimumReadableHeight() : 0);
            return rows * height + Math.max(0, rows - 1) * DIE_GAP;
        }

        private int desiredHeight(int width) {
            return status.getPreferredSize().height + minimumFaceHeight(width) + movement.heightAt(width) + 2 * GAP;
        }

        private int viewportWidth() {
            return getParent() instanceof JViewport viewport && viewport.getExtentSize().width > 0
                    ? viewport.getExtentSize().width : 322;
        }

        @Override public Dimension getPreferredSize() {
            int width = Math.max(viewportWidth(), minimumReadableWidth());
            return new Dimension(width, desiredHeight(width));
        }

        @Override public void doLayout() {
            int width = getWidth();
            int titleHeight = status.getPreferredSize().height;
            int footerHeight = movement.heightAt(width);
            int faceHeight = Math.max(minimumFaceHeight(width), getHeight() - titleHeight - footerHeight - 2 * GAP);
            status.setBounds(0, 0, width, titleHeight);
            ((GridLayout) faces.getLayout()).setColumns(columns(width));
            faces.setBounds(0, titleHeight + GAP, width, faceHeight);
            movement.setBounds(0, titleHeight + GAP + faceHeight + GAP, width, footerHeight);
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(322, 174); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(24, (orientation == SwingConstants.VERTICAL ? visible.height : visible.width) - 24);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return viewportWidth() >= minimumReadableWidth(); }
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof JViewport viewport && viewport.getExtentSize().height >= desiredHeight(Math.max(viewportWidth(), minimumReadableWidth()));
        }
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

        int minimumReadableWidth() {
            var insets = getInsets();
            return Math.max(44, caption.getPreferredSize().width) + insets.left + insets.right;
        }

        int minimumReadableHeight() {
            var insets = getInsets();
            return 44 + caption.getPreferredSize().height + 3 + insets.top + insets.bottom;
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
        private boolean highContrast;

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
                    g.setColor(highContrast ? Color.WHITE : MUTED);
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
                g.setColor(highContrast ? Color.WHITE : style.edge);
                g.fill(new RoundRectangle2D.Double(0, 3, size, size, radius, radius));
                g.setPaint(highContrast ? Color.WHITE : new GradientPaint(0, 0, style.light, (float) size,
                        (float) size, style.dark));
                g.fill(face);
                g.setStroke(new BasicStroke(1.2f));
                g.setColor(highContrast ? Color.WHITE : style.edge);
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
