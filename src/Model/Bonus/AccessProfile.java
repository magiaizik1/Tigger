package Model.Bonus;

/** Immutable, per-user accessibility settings shared by desktop and web. */
public record AccessProfile(int textPercent, int boardPercent, ColorMode colorMode,
                            boolean highContrast, boolean narration, boolean sound,
                            boolean reducedMotion, boolean keyboardHints, TimingMode timingMode) {

    public enum ColorMode { STANDARD, PROTAN, DEUTAN, TRITAN, MONOCHROME }

    public enum TimingMode { STANDARD, FLEXIBLE }

    public AccessProfile {
        if (textPercent != 100 && textPercent != 125 && textPercent != 150
                && textPercent != 175 && textPercent != 200) {
            throw new IllegalArgumentException("Unsupported text size.");
        }
        if (boardPercent != 100 && boardPercent != 125 && boardPercent != 150
                && boardPercent != 200) {
            throw new IllegalArgumentException("Unsupported board size.");
        }
        if (colorMode == null || timingMode == null) {
            throw new IllegalArgumentException("Accessibility modes are required.");
        }
    }

    public static AccessProfile defaults() {
        return new AccessProfile(100, 100, ColorMode.STANDARD, false, false, false,
                false, false, TimingMode.STANDARD);
    }

    public AccessProfile withTextPercent(int value) {
        return new AccessProfile(value, boardPercent, colorMode, highContrast,
                narration, sound, reducedMotion, keyboardHints, timingMode);
    }

    public AccessProfile withBoardPercent(int value) {
        return new AccessProfile(textPercent, value, colorMode, highContrast,
                narration, sound, reducedMotion, keyboardHints, timingMode);
    }
}
