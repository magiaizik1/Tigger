package View;

import java.awt.Color;

/** Shared base values. Per-player accessibility settings take precedence. */
final class UiTheme {
    private UiTheme() {}
    static final Color BACKGROUND = new Color(0x111727);
    static final Color CARD = new Color(0x1C253A);
    static final Color SURFACE = new Color(0x253047);
    static final Color BORDER = new Color(0x415270);
    static final Color FIELD_BORDER = new Color(0x8193B0);
    static final Color GOLD = new Color(0xFFCD77);
    static final Color TEXT = new Color(0xF7F6F8);
    static final Color MUTED = new Color(0xBBC8DE);
    static final Color INPUT = new Color(0x131D30);
    static final Color SUCCESS = new Color(0xB4F3CB);
    static final Color ERROR = new Color(0xFFB4B8);
    static final Color SETUP_ERROR = new Color(0xFFA5A5);
    static final Color DISABLED = new Color(0x9CA9BC);
    static final int BODY = 14, HEADING = 24, SUBHEADING = 18, BUTTON = 15, ACTION_HEIGHT = 44;
}
