package Model;

import java.text.Normalizer;
import java.util.Locale;

/** Validates literal user text without rewriting the text stored or displayed. */
public final class TextValidation {
    private TextValidation() {}

    /** A name or answer must contain at least one visible base character. */
    public static boolean hasVisibleContent(String value) {
        return value != null && value.codePoints().anyMatch(TextValidation::isVisibleBase);
    }

    private static boolean isVisibleBase(int cp) {
        if (isWhitespace(cp) || isIgnorable(cp)) return false;
        return switch (Character.getType(cp)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK,
                 Character.ENCLOSING_MARK, Character.SURROGATE -> false;
            default -> true;
        };
    }

    private static boolean isWhitespace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    private static boolean isIgnorable(int cp) {
        return Character.isISOControl(cp)
                || Character.getType(cp) == Character.FORMAT
                || cp == 0x034F || cp == 0x2800
                || cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0
                || (cp >= 0xFE00 && cp <= 0xFE0F)
                || (cp >= 0xE0100 && cp <= 0xE01EF);
    }

    /**
     * A comparison key for detecting visually equivalent choices. Never store
     * this key instead of the user text: Hebrew direction markers, spacing and
     * accents must remain intact in valid displayed text.
     */
    public static String comparisonKey(String value) {
        if (value == null) throw new IllegalArgumentException("Text is required.");
        StringBuilder key = new StringBuilder();
        boolean pendingSpace = false;
        for (int cp : value.codePoints().toArray()) {
            if (isWhitespace(cp)) {
                pendingSpace = key.length() > 0;
            } else if (!isIgnorable(cp)) {
                if (pendingSpace) key.append(' ');
                key.appendCodePoint(cp);
                pendingSpace = false;
            }
        }
        return Normalizer.normalize(key.toString(), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT);
    }
}
