package Tests;

import Model.Bonus.AccessProfile;
import Model.Bonus.AccessProfile.ColorMode;
import Model.Bonus.AccessProfile.TimingMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class AccessProfileTest {

    @Test
    void defaultsPreserveStandardPresentation() {
        assertEquals(new AccessProfile(100, 100, ColorMode.STANDARD,
                false, false, false, false, false, TimingMode.STANDARD),
                AccessProfile.defaults());
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 125, 150, 175, 200})
    void acceptsSupportedTextSizes(int percent) {
        assertEquals(percent, AccessProfile.defaults().withTextPercent(percent).textPercent());
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 125, 150, 200})
    void acceptsSupportedBoardSizes(int percent) {
        assertEquals(percent, AccessProfile.defaults().withBoardPercent(percent).boardPercent());
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 99, 101, 124, 149, 174, 199, 201, Integer.MAX_VALUE})
    void rejectsUnsupportedTextSizes(int percent) {
        assertThrows(IllegalArgumentException.class,
                () -> AccessProfile.defaults().withTextPercent(percent));
        assertThrows(IllegalArgumentException.class, () -> new AccessProfile(
                percent, 100, ColorMode.STANDARD, false, false, false,
                false, false, TimingMode.STANDARD));
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 99, 101, 124, 149, 175, 199, 201, Integer.MAX_VALUE})
    void rejectsUnsupportedBoardSizes(int percent) {
        assertThrows(IllegalArgumentException.class,
                () -> AccessProfile.defaults().withBoardPercent(percent));
        assertThrows(IllegalArgumentException.class, () -> new AccessProfile(
                100, percent, ColorMode.STANDARD, false, false, false,
                false, false, TimingMode.STANDARD));
    }

    @Test
    void rejectsMissingModes() {
        assertThrows(IllegalArgumentException.class, () -> new AccessProfile(
                100, 100, null, false, false, false, false, false, TimingMode.STANDARD));
        assertThrows(IllegalArgumentException.class, () -> new AccessProfile(
                100, 100, ColorMode.STANDARD, false, false, false, false, false, null));
    }

    @Test
    void accessibilityOptionsRemainIndependent() {
        for (ColorMode color : ColorMode.values()) {
            for (TimingMode timing : TimingMode.values()) {
                for (int mask = 0; mask < 32; mask++) {
                    boolean contrast = (mask & 1) != 0;
                    boolean narration = (mask & 2) != 0;
                    boolean sound = (mask & 4) != 0;
                    boolean motion = (mask & 8) != 0;
                    boolean hints = (mask & 16) != 0;
                    AccessProfile profile = new AccessProfile(125, 150, color,
                            contrast, narration, sound, motion, hints, timing);
                    assertAll(
                            () -> assertEquals(color, profile.colorMode()),
                            () -> assertEquals(timing, profile.timingMode()),
                            () -> assertEquals(contrast, profile.highContrast()),
                            () -> assertEquals(narration, profile.narration()),
                            () -> assertEquals(sound, profile.sound()),
                            () -> assertEquals(motion, profile.reducedMotion()),
                            () -> assertEquals(hints, profile.keyboardHints()));
                }
            }
        }
    }

    @Test
    void scalingReturnsNewProfilesWithoutChangingOtherPreferences() {
        AccessProfile original = new AccessProfile(125, 150, ColorMode.DEUTAN,
                true, true, false, true, false, TimingMode.FLEXIBLE);
        AccessProfile text = original.withTextPercent(200);
        AccessProfile board = original.withBoardPercent(200);
        assertEquals(new AccessProfile(200, 150, ColorMode.DEUTAN,
                true, true, false, true, false, TimingMode.FLEXIBLE), text);
        assertEquals(new AccessProfile(125, 200, ColorMode.DEUTAN,
                true, true, false, true, false, TimingMode.FLEXIBLE), board);
        assertEquals(new AccessProfile(125, 150, ColorMode.DEUTAN,
                true, true, false, true, false, TimingMode.FLEXIBLE), original);
        assertNotSame(original, text);
        assertNotSame(original, board);
    }
}
