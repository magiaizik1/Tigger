package View;

import Model.Difficulty;

import javax.swing.BorderFactory;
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
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Rectangle;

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
            addRule("Boost and UltraBoost", "On Medium and Hard, multiply the regular die by (N − 1) on shared paths. In your home lane, use only the regular die.");
        }

        legendHeading = addHeading("Board legend");
        addLegend("#", new Color(158, 191, 235), "Start", "Entry from the castle. Protected.");
        addLegend("★", BoardView.SAFE_TILE, "Safe square", "Tokens cannot be captured here.");
        addLegend("→", new Color(244, 197, 105), "Arrow", "Own color changes your route.");
        if (difficulty != Difficulty.EASY) {
            addLegend("?", BoardView.questionColor(Difficulty.EASY), "Easy question", "Correct +1, incorrect −1.");
            addLegend("?", BoardView.questionColor(Difficulty.MEDIUM), "Medium question", "Correct +2, incorrect −2.");
            addLegend("?", BoardView.questionColor(Difficulty.HARD), "Hard question", "Correct +3, incorrect −3.");
            addLegend("!", BoardView.SURPRISE_TILE, "Surprise", "Triggers a random effect. Protected.");
        }
        addLegend("◎", new Color(158, 191, 235), "Home lane", "Your own color leads to the finish.");
        addLegend("□", GOLD, "Gold outline", "A double block.");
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

    private void addLegend(String glyph, Color color, String title, String explanation) {
        JLabel mark = label(glyph, 14, Font.BOLD, BACKGROUND);
        mark.setHorizontalAlignment(SwingConstants.CENTER);
        mark.setOpaque(true);
        mark.setBackground(color);
        mark.setPreferredSize(new Dimension(23, 23));
        mark.getAccessibleContext().setAccessibleName(title);
        addRow(mark, 0, 1, new Insets(1, 0, 4, 7));
        addRow(wrapped(title + " — " + explanation), 1, 1, new Insets(0, 0, 5, 4));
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
