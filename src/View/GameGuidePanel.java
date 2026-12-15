package View;

import Model.Difficulty;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;

/** A read-only reference shared by the start screen and the active match. */
final class GameGuidePanel extends JPanel {

    static final Color BACKGROUND = new Color(17, 23, 39);
    static final Color CARD = new Color(28, 37, 58);
    static final Color SURFACE = new Color(37, 48, 71);
    static final Color BORDER = new Color(65, 82, 112);
    static final Color GOLD = new Color(255, 205, 119);
    static final Color TEXT = new Color(247, 246, 248);
    static final Color MUTED = new Color(187, 200, 222);

    private final GuideBody body = new GuideBody();
    private final JScrollPane scroll = new JScrollPane(body,
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    private Difficulty difficulty;
    private JLabel legendHeading;
    private int nextRow;

    GameGuidePanel() {
        super(new BorderLayout(0, 8));
        setBackground(CARD);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER),
                BorderFactory.createEmptyBorder(10, 12, 8, 12)));
        JPanel header = new JPanel(new BorderLayout(5, 0));
        header.setOpaque(false);
        header.add(label("Game rules", 19, Font.BOLD, GOLD), BorderLayout.WEST);
        JButton legend = new JButton("Board legend");
        legend.setOpaque(true);
        legend.setBackground(SURFACE);
        legend.setForeground(TEXT);
        legend.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER), BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        legend.addActionListener(e -> scroll.getVerticalScrollBar().setValue(legendHeading.getY()));
        header.add(legend, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(CARD);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        scroll.getAccessibleContext().setAccessibleName("Game rules and board legend");
        add(scroll, BorderLayout.CENTER);
        refreshGuide();
    }

    void setDifficulty(Difficulty difficulty) {
        if (this.difficulty != difficulty) {
            this.difficulty = difficulty;
            refreshGuide();
        }
    }

    private void refreshGuide() {
        body.removeAll();
        nextRow = 0;
        addRule("Take your turn", "Roll and choose one legal token. A regular 6 can release a token from its castle and grants another roll. A third consecutive 6 cancels that roll.");
        addRule("Reach home", "Follow arrows of your own color and roll the exact steps to the finish. Rank is set by who gets all four tokens home first. The last remaining player takes the final place.");
        addRule("Capture and block", "An unprotected square with one opposing token sends that token to its castle. Two or more matching tokens form a block that opponents cannot cross.");
        if (difficulty != Difficulty.EASY) {
            addRule("Boost and UltraBoost", "On Medium and Hard, N is the multiplier die value. Multiply the regular die by (N − 1) on shared paths. In your home lane, use only the regular die.");
        }

        legendHeading = addHeading("Board legend");
        Difficulty preview = difficulty == null ? Difficulty.HARD : difficulty;
        if (difficulty == null) {
            addRow(wrapped("Markers shown for Hard. Easy has no question or surprise squares."),
                    0, 2, new Insets(0, 0, 7, 4));
        }
        addLegend(tile(preview, SquareType.START, PlayerColor.RED, null),
                "Start", "Entry from the castle. Protected.");
        addLegend(tile(preview, SquareType.SAFE, null, null),
                "Safe square", "Tokens cannot be captured here.");
        JPanel arrows = new JPanel(new FlowLayout(FlowLayout.LEADING, 2, 0));
        arrows.setOpaque(false);
        for (PlayerColor color : PlayerColor.values()) {
            JLabel arrow = tile(preview, SquareType.ARROW, color, null);
            arrow.getAccessibleContext().setAccessibleName(color.name() + " arrow");
            arrows.add(arrow);
        }
        addLegend(arrows, "Arrows", "Follow your own color when your route changes.");
        if (difficulty != Difficulty.EASY) {
            addLegend(tile(preview, SquareType.QUESTION, null, Difficulty.EASY),
                    "Easy question", "Correct +1, incorrect −1.");
            addLegend(tile(preview, SquareType.QUESTION, null, Difficulty.MEDIUM),
                    "Medium question", "Correct +2, incorrect −2.");
            addLegend(tile(preview, SquareType.QUESTION, null, Difficulty.HARD),
                    "Hard question", "Correct +3, incorrect −3.");
            addLegend(tile(preview, SquareType.SURPRISE, null, null),
                    "Surprise", "Triggers a random effect. Protected.");
        }
        addLegend(tile(preview, SquareType.HOME, PlayerColor.RED, null),
                "Home lane", "Your own color leads to the finish.");
        JLabel block = label("□", 22, Font.BOLD, GOLD);
        block.setHorizontalAlignment(SwingConstants.CENTER);
        block.setPreferredSize(new Dimension(24, 24));
        addLegend(block, "Gold outline", "A double block.");
        revalidate();
        repaint();
        scroll.getVerticalScrollBar().setValue(0);
    }

    private void addRule(String heading, String text) {
        addHeading(heading);
        addRow(wrapped(text), 0, 2, new Insets(0, 0, 8, 4));
    }

    private JLabel addHeading(String heading) {
        JLabel title = label(heading, 13, Font.BOLD, TEXT);
        addRow(title, 0, 2, new Insets(3, 0, 3, 4));
        return title;
    }

    private void addLegend(JComponent mark, String title, String explanation) {
        mark.getAccessibleContext().setAccessibleName(title);
        addRow(mark, 0, 1, new Insets(1, 0, 4, 7));
        addRow(wrapped(title + " — " + explanation), 1, 1, new Insets(0, 0, 5, 4));
    }

    private static JLabel tile(Difficulty difficulty, SquareType type,
                               PlayerColor owner, Difficulty questionLevel) {
        Square square = new Square("legend", 0, type);
        square.setOwnerColor(owner);
        square.setQuestionDifficulty(questionLevel);
        return new JLabel("", new TileIcon(square, difficulty), SwingConstants.CENTER);
    }

    private record TileIcon(Square square, Difficulty difficulty) implements Icon {
        private static final int SIZE = 24;

        @Override public int getIconWidth() { return SIZE; }
        @Override public int getIconHeight() { return SIZE; }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setFont(component.getFont().deriveFont(Font.BOLD, 10f));
                BoardView.paintSquare(g, square, new Point2D.Double(x + SIZE / 2.0, y + SIZE / 2.0),
                        SIZE - 2, difficulty);
            } finally {
                g.dispose();
            }
        }
    }

    private void addRow(java.awt.Component component, int column, int span, Insets insets) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = column;
        c.gridwidth = span;
        c.gridy = nextRow;
        if (column == 1 || span == 2) nextRow++;
        c.weightx = column == 1 || span == 2 ? 1 : 0;
        c.fill = span == 2 || column == 1 ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = insets;
        body.add(component, c);
    }

    static JLabel label(String text, int size, int style, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(UIManager.getFont("Label.font").deriveFont(style, (float) size));
        label.setForeground(color);
        return label;
    }

    private static JTextArea wrapped(String text) {
        JTextArea area = new JTextArea(text, 0, 12);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(UIManager.getFont("Label.font").deriveFont(13f));
        area.setForeground(MUTED);
        return area;
    }

    private static final class GuideBody extends JPanel implements Scrollable {
        GuideBody() {
            super(new GridBagLayout());
            setOpaque(false);
        }

        @Override public Dimension getPreferredScrollableViewportSize() {
            return new Dimension(275, 340);
        }

        @Override public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) {
            return 18;
        }

        @Override public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) {
            return Math.max(18, r.height - 24);
        }

        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
