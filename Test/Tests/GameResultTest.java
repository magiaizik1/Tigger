
package Tests;

import Model.GameResult;
import Model.Difficulty;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the GameResult model.
 * Developer: Adi Yedid
 */
class GameResultTest {

    private UUID id;
    private Difficulty difficulty;
    private Instant start;
    private Duration duration;
    private List<String> names;

    @BeforeEach
    void setUp() {
        id = UUID.fromString(
            "00000000-0000-0000-0000-000000000001"
        );
        difficulty = Difficulty.MEDIUM;
        start = Instant.parse("2026-12-07T10:00:00Z");
        duration = Duration.ofSeconds(75);
        names = new ArrayList<>(List.of("A", "B"));
    }

    /**
     * Creates a result using the default test fixture.
     */
    private GameResult make(List<String> ranking, Duration d) {
        return new GameResult(
            id, difficulty, start, ranking, d
        );
    }

    // UT-A-01
    @Test
    void gettersReturnSuppliedValues() {
        GameResult result = make(names, duration);

        assertEquals(id, result.getGameId());
        assertEquals(difficulty, result.getDifficulty());
        assertEquals(start, result.getStartedAt());
        assertEquals(names, result.getRankedPlayerNames());
        assertEquals(duration, result.getDuration());
    }

    // UT-A-02
    @Test
    void fourNamesPreserveOrder() {
        List<String> ranking = List.of("D", "B", "A", "C");

        GameResult result = make(ranking, duration);

        assertEquals(ranking, result.getRankedPlayerNames());
    }

    // UT-A-03
    @Test
    void threeNamesAccepted() {
        List<String> ranking = List.of("B", "A", "C");

        GameResult result = make(ranking, duration);

        assertEquals(3, result.getRankedPlayerNames().size());
        assertEquals(ranking, result.getRankedPlayerNames());
    }

    // UT-A-04
    @Test
    void tooFewNamesRejected() {
        assertThrows(
            IllegalArgumentException.class,
            () -> make(List.of("A"), duration)
        );
    }

    // UT-A-05
    @Test
    void tooManyNamesRejected() {
        assertThrows(
            IllegalArgumentException.class,
            () -> make(
                List.of("A", "B", "C", "D", "E"),
                duration
            )
        );
    }

    // UT-A-06
    @Test
    void blankOrNullNameRejected() {
        assertThrows(
            IllegalArgumentException.class,
            () -> make(List.of("A", " "), duration)
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> make(List.of("A", ""), duration)
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> make(Arrays.asList("A", null), duration)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u00A0", "\u2003", " \u00A0\u2003 "})
    void unicodeWhitespaceOnlyNameRejected(String blankName) {
        assertThrows(IllegalArgumentException.class, () -> make(List.of("A", blankName), duration));
    }

    // UT-A-07
    @Test
    void nullRequiredFieldsRejected() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new GameResult(
                null, difficulty, start, names, duration
            )
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> new GameResult(
                id, null, start, names, duration
            )
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> new GameResult(
                id, difficulty, null, names, duration
            )
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> new GameResult(
                id, difficulty, start, null, duration
            )
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> new GameResult(
                id, difficulty, start, names, null
            )
        );
    }

    // UT-A-08
    @Test
    void negativeDurationRejected() {
        assertThrows(
            IllegalArgumentException.class,
            () -> make(names, Duration.ofSeconds(-1))
        );
    }

    // UT-A-09
    @Test
    void constructorDefensiveCopy() {
        GameResult result = make(names, duration);

        names.set(0, "X");

        assertEquals(
            "A", result.getRankedPlayerNames().get(0)
        );
        assertEquals(
            List.of("A", "B"),
            result.getRankedPlayerNames()
        );
    }

    // UT-A-10
    @Test
    void returnedRankingUnmodifiable() {
        GameResult result = make(names, duration);

        assertThrows(
            UnsupportedOperationException.class,
            () -> result.getRankedPlayerNames().clear()
        );

        assertEquals(
            List.of("A", "B"),
            result.getRankedPlayerNames()
        );
    }

    // UT-A-11
    @Test
    void zeroDurationAccepted() {
        GameResult result = make(names, Duration.ZERO);

        assertEquals(Duration.ZERO, result.getDuration());
    }

    // UT-A-12
    @Test
    void equalResultsHaveEqualHashCodes() {
        GameResult first = make(names, duration);
        GameResult second = make(
            new ArrayList<>(names), duration
        );

        assertNotSame(first, second);
        assertEquals(first, second);
        assertEquals(second, first);
        assertEquals(first.hashCode(), second.hashCode());
    }

    // UT-A-13
    @Test
    void duplicateNamesAllowed() {
        List<String> ranking = List.of("A", "A");

        GameResult result = make(ranking, duration);

        assertEquals(ranking, result.getRankedPlayerNames());
        assertEquals(2, result.getRankedPlayerNames().size());
    }

 // UT-A-29
 @Test
 void differentGameIdsAreNotEqual() {
     GameResult first = make(names, duration);

     GameResult second = new GameResult(
         UUID.fromString("00000000-0000-0000-0000-000000000002"),
         difficulty,
         start,
         names,
         duration
     );

     assertNotEquals(first, second);
 }

 // UT-A-30
 @Test
 void differentDifficultiesAreNotEqual() {
     GameResult first = make(names, duration);

     GameResult second = new GameResult(
         id,
         Difficulty.HARD,
         start,
         names,
         duration
     );

     assertNotEquals(first, second);
 }

 // UT-A-31
 @Test
 void differentStartTimesAreNotEqual() {
     GameResult first = make(names, duration);

     GameResult second = new GameResult(
         id,
         difficulty,
         start.plusSeconds(1),
         names,
         duration
     );

     assertNotEquals(first, second);
 }

 // UT-A-32
 @Test
 void differentRankingsAreNotEqual() {
     GameResult first = make(names, duration);

     GameResult second = make(
         List.of("B", "A"), duration
     );

     assertNotEquals(first, second);
 }

 // UT-A-33
 @Test
 void differentDurationsAreNotEqual() {
     GameResult first = make(names, duration);

     GameResult second = make(
         names, duration.plusSeconds(1)
     );

     assertNotEquals(first, second);
 }

    @ParameterizedTest
    @ValueSource(strings = {"\u200B", "\u200E", "\uFEFF", "\uFE0F", "\u034F", "\u2800"})
    void invisibleRankedNameCannotCreateResult(String name) {
        assertThrows(IllegalArgumentException.class, () -> make(List.of("A", name), duration));
    }

    @Test
    void validHebrewDirectionMarkersRemainLiteralInRanking() {
        String name = "\u200Eדָנָה";
        assertEquals(List.of(name, "A"), make(List.of(name, "A"), duration).getRankedPlayerNames());
    }

}