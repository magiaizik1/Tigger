package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import java.util.List;

import Model.*;
import View.GameSetupView;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

/** Maggie: Covers movement, arrows, blocking, capture, and EASY startup under FR-49. */
@Tag("system")
@Tag("iteration2")
class MovementRulesSystemTest {
    /** ST-I2-06: The same roll gives three home steps or six common steps. The unselected token stays put. */
    @ParameterizedTest @CsvSource({"MEDIUM,true", "MEDIUM,false", "HARD,true", "HARD,false"})
    void homeAndCommonTokensUseDifferentStepCounts(Difficulty level, boolean chooseHome) {
        try (Fixture f = new Fixture(level)) {
            f.start(); Token home = f.redToken(); Token common = f.red().getTokens().get(1);
            f.home(home, 1); f.common(common, 41); f.roll(3, 3);
            f.select(chooseHome ? home : common);
            assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), chooseHome ? 4 : 1), home.getPosition());
            f.assertPosition(common, chooseHome ? 41 : 47); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-10: Check rolls of two, three, and four when the finish is three steps away. */
    @ParameterizedTest @ValueSource(ints = {2, 3, 4})
    void finishRequiresAnExactRoll(int regular) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.home(f.redToken(), 2); f.roll(regular, null);
            if (regular <= 3) f.select(f.redToken());
            if (regular == 3) { assertTrue(f.redToken().isFinished()); assertNull(f.redToken().getPosition()); }
            else assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), regular == 2 ? 4 : 2), f.redToken().getPosition());
            f.assertBlueTurn();
            if (regular == 3) {
                // On RED's next turn other castle tokens can exit, but this finished token cannot move.
                f.roll(1, null); f.roll(6, null);
                edt(() -> { f.controller.handleTokenSelection(f.redToken().getId()); return null; });
                assertTrue(f.redToken().isFinished()); assertNull(f.redToken().getPosition());
                assertTrue(f.red().getTokens().subList(1, 4).stream().allMatch(Token::isInCastle));
                assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase()); f.assertRedTurn();
            }
            f.assertHealthy();
        }
    }

    /** ST-I2-11: Landing on RED's arrow controls the first step of the following move. */
    @Test
    void ownArrowRedirectsTheFollowingStepIntoHome() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 37); f.roll(1, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 38);
            f.roll(1, null); // Blue has only castle tokens, so RED is next.
            f.roll(1, null); f.select(f.redToken());
            assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), 0), f.redToken().getPosition());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** FR-26: An arrow matching the token color redirects movement to the destination for that difficulty. */
    @ParameterizedTest
    // In HARD, three steps cross the outer arrow and advance once on the middle ring.
    @CsvSource({"MEDIUM,56,2,2,COMMON_52,0", "HARD,64,3,2,COMMON_64,59"})
    void passingThroughOwnArrowFollowsTheDifficultySpecificRoute(
            Difficulty level, int source, int regular, Integer multiplier, String targetPath, int targetIndex) {
        Board board = SystemTestBoards.create(level);
        BoardPosition expected = new BoardPosition(targetPath, targetIndex);
        SquareType destinationType = board.getSquare(expected).getType();
        if (destinationType == SquareType.QUESTION || destinationType == SquareType.SURPRISE) {
            // Keep this route scenario free of a separate landing event; preserve feature counts.
            board = swap(board, expected, pos(level, 49));
        }
        try (Fixture f = new Fixture(level, board)) {
            f.start(); f.common(f.redToken(), source); f.roll(regular, multiplier); f.select(f.redToken());
            assertEquals(new BoardPosition(targetPath, targetIndex), f.redToken().getPosition());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-11: The blue arrow at index 25 does not redirect a red token. */
    @Test
    void passingThroughAnotherColorsArrowKeepsTheCommonPath() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 24); f.roll(2, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 26); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-13: A legal landing on SAFE or START does not capture a token. */
    @ParameterizedTest @ValueSource(ints = {3, 27})
    void protectedDestinationPreservesTheOpponent(int destination) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), destination - 1); f.common(f.blueToken(), destination);
            f.roll(1, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), destination); f.assertPosition(f.blueToken(), destination);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-14: Moving one token out of a pair removes the block and lets the opponent pass. */
    @Test
    void movingOneOfTwoStackedTokensRemovesTheBlock() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); Token second = f.red().getTokens().get(1);
            f.common(f.redToken(), 44); f.common(second, 44); f.common(f.blueToken(), 42);
            f.roll(1, null); f.select(second); f.assertPosition(second, 45);
            f.roll(2, null); f.select(f.blueToken());
            f.assertPosition(f.blueToken(), 44); assertTrue(f.redToken().isInCastle()); f.assertHealthy();
        }
    }

    /** ST-I2-14: Reducing a stack of three to two preserves the block and stops the opponent before it. */
    @Test
    void movingOneOfThreeStackedTokensPreservesTheBlock() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 44); f.common(f.red().getTokens().get(1), 44);
            Token third = f.red().getTokens().get(2); f.common(third, 44); f.common(f.blueToken(), 42);
            f.roll(1, null); f.select(third);
            f.roll(4, null); f.select(f.blueToken()); f.assertPosition(f.blueToken(), 43);
            f.assertPosition(f.redToken(), 44); f.assertHealthy();
        }
    }

    /** ST-I2-15: A full legal move takes precedence over a move that stops before a block. */
    @Test
    void blockedTokenIsRejectedWhenAnotherFullMoveExists() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); Token alternative = f.red().getTokens().get(1);
            f.common(f.redToken(), 41); f.common(alternative, 46);
            f.common(f.blueToken(), 44); f.common(f.blue().getTokens().get(1), 44);
            f.roll(3, null); f.select(f.redToken()); f.assertPosition(f.redToken(), 41); f.assertRedTurn();
            f.select(alternative); f.assertPosition(alternative, 49); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    @ParameterizedTest
    @CsvSource(value = {
        "WRONG_PLAYER|Select a token belonging to the current player.",
        "SIX_REQUIRED|A regular six is required to leave the castle.",
        "TOKEN_FINISHED|This token has already finished.",
        "BLOCKED|This move is blocked by an opponent's Double Block.",
        "EXCEEDS_FINISH|An exact roll is required to reach the finish."
    }, delimiter = '|')
    void invalidTokenSelectionDisplaysSpecificFailureReasonWithoutMutation(
            MoveFailureReason reason, String expectedMessage) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start();
            Token primary = f.redToken();
            Token alternative = f.red().getTokens().get(1);
            f.common(alternative, 46);
            Token rejected = switch (reason) {
                case WRONG_PLAYER -> {
                    f.common(f.blueToken(), 30);
                    yield f.blueToken();
                }
                case TOKEN_FINISHED -> {
                    f.arrange(primary::finish);
                    yield primary;
                }
                case BLOCKED -> {
                    f.common(primary, 41);
                    f.common(f.blueToken(), 44);
                    f.common(f.blue().getTokens().get(1), 44);
                    yield primary;
                }
                case EXCEEDS_FINISH -> {
                    f.home(primary, 4);
                    yield primary;
                }
                case SIX_REQUIRED -> primary;
                default -> throw new AssertionError("Unexpected test case " + reason);
            };

            f.roll(3, null);
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());
            DiceRollResult roll = f.game().getCurrentRoll();
            List<Token> tokens = f.game().getPlayers().stream()
                    .flatMap(player -> player.getTokens().stream()).toList();
            List<BoardPosition> positions = tokens.stream().map(Token::getPosition).toList();
            List<TokenState> states = tokens.stream().map(Token::getState).toList();

            // Exercise the controller boundary, including tokens hidden or disabled by the view.
            edt(() -> {
                f.controller.handleTokenSelection(rejected.getId());
                return null;
            });
            flushEdt();

            assertTrue(f.messages().contains(expectedMessage), f.messages());
            assertSame(roll, f.game().getCurrentRoll());
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());
            assertEquals(positions, tokens.stream().map(Token::getPosition).toList());
            assertEquals(states, tokens.stream().map(Token::getState).toList());
            f.assertRedTurn();
            f.assertHealthy();
        }
    }

    /** ST-I2-16: With no full move available, stop before the block. An adjacent block prevents displacement. */
    @ParameterizedTest @ValueSource(ints = {42, 44})
    void blockedMoveStopsBeforeBlockWhenNoFullAlternativeExists(int blockIndex) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41);
            f.common(f.blueToken(), blockIndex); f.common(f.blue().getTokens().get(1), blockIndex);
            f.roll(5, null);
            if (f.phase() == TurnPhase.WAITING_FOR_SELECTION) f.select(f.redToken());
            f.assertPosition(f.redToken(), blockIndex - 1); f.assertBlueTurn(); f.assertHealthy();
        }
    }


    /** ST-I2-29: EASY can start with a missing question file because it has no question squares. */
    @Test
    void easyGameCanStartWithoutAQuestionBank() throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY, null)) {
            Files.delete(f.bank); AtomicInteger navigation = new AtomicInteger();
            GameSetupView setup = setup(f, 2, navigation); startButton(setup);
            assertNotNull(f.game()); assertEquals(1, navigation.get()); f.assertHealthy();
        }
    }

    /** FR-21: A player’s own block does not prevent another token of that player from making a legal move. */
    @Test
    void ownColorBlockDoesNotPreventAFullLegalMove() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41);
            f.common(f.red().getTokens().get(1), 44);
            f.common(f.red().getTokens().get(2), 44);
            f.roll(5, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 46);
            f.assertPosition(f.red().getTokens().get(1), 44);
            f.assertPosition(f.red().getTokens().get(2), 44);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

}
