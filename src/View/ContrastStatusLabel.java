package View;

import javax.swing.JLabel;
import java.awt.Color;
import java.util.Objects;

/** Keeps a dynamic message legible and restores its latest semantic color. */
final class ContrastStatusLabel extends JLabel {
    private Color normalForeground;

    ContrastStatusLabel() {
        super(" ");
        normalForeground = getForeground();
        // The accessibility coordinator applies foreground before background.
        // Reapply the latest semantic color when the background changes so
        // restoring the normal palette cannot resurrect an earlier message color.
        addPropertyChangeListener("background", event -> refreshForeground());
    }

    void setStatusForeground(Color normal) {
        normalForeground = Objects.requireNonNull(normal);
        refreshForeground();
    }

    private void refreshForeground() {
        if (normalForeground != null)
            setForeground(Color.BLACK.equals(getBackground()) ? Color.WHITE : normalForeground);
    }
}
