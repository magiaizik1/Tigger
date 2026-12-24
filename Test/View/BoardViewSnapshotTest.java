package View;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class BoardViewSnapshotTest {
    private static final UUID GAME = new UUID(0, 1);
    private static final BoardPosition DEST = new BoardPosition("route", 1);
    private static final TokenDto RED = new TokenDto(8, PlayerColor.RED, TokenState.CASTLE, null, null, .25, .25);
    private static final TokenDto BLUE = new TokenDto(19, PlayerColor.BLUE, TokenState.CASTLE, null, null, .75, .75);

    @Test void onlyAuthoritativeLegalTokensCanBeClicked() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            AtomicInteger selected = new AtomicInteger(-1);
            board.setTokenSelectionHandler(selected::set);
            board.renderSnapshot(frame(1, Difficulty.EASY, false, Set.of(CommandType.SELECT_TOKEN)));
            paint(board);
            click(board, 295, 295);
            assertEquals(-1, selected.get());
            click(board, 105, 105);
            assertEquals(8, selected.get());
        });
    }

    @Test void keyboardAndPreviewUseTheSameLegalMove() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            AtomicInteger selected = new AtomicInteger(-1);
            board.setTokenSelectionHandler(selected::set);
            board.renderSnapshot(frame(1, Difficulty.MEDIUM, false, Set.of(CommandType.SELECT_TOKEN)));
            board.setMovePreview(19);
            assertFalse(description(board).contains("Preview token"));
            board.getActionMap().get("nextSnapshotToken").actionPerformed(null);
            assertTrue(description(board).contains("Preview token 8"));
            paint(board);
            board.getActionMap().get("chooseSnapshotToken").actionPerformed(null);
            assertEquals(8, selected.get());
        });
    }

    @Test void replayIsReadOnlyAndCanSeekBackwards() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            AtomicInteger selected = new AtomicInteger(-1);
            board.setTokenSelectionHandler(selected::set);
            board.setReadOnly(true);
            board.renderSnapshot(frame(9, Difficulty.HARD, false, Set.of(CommandType.SELECT_TOKEN)));
            board.renderSnapshot(frame(1, Difficulty.HARD, false, Set.of(CommandType.SELECT_TOKEN)));
            paint(board);
            click(board, 105, 105);
            board.getActionMap().get("nextSnapshotToken").actionPerformed(null);
            board.getActionMap().get("chooseSnapshotToken").actionPerformed(null);
            assertEquals(-1, selected.get());
            assertTrue(description(board).contains("Read-only"));
        });
    }

    @Test void pausedFrameClearsPreviewAndDisallowsInput() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            AtomicInteger selected = new AtomicInteger(-1);
            board.setTokenSelectionHandler(selected::set);
            board.renderSnapshot(frame(1, Difficulty.EASY, false, Set.of(CommandType.SELECT_TOKEN)));
            board.setMovePreview(8);
            board.renderSnapshot(frame(2, Difficulty.EASY, true, Set.of(CommandType.SELECT_TOKEN)));
            paint(board);
            click(board, 105, 105);
            assertEquals(-1, selected.get());
            assertFalse(description(board).contains("Preview token"));
            assertTrue(description(board).contains("Paused"));
        });
    }

    @Test void allAccessibilityPalettesAndDifficultiesRenderWithoutClippingGeometry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            for (Difficulty difficulty : Difficulty.values()) {
                board.renderSnapshot(frame(1, difficulty, false, Set.of(CommandType.SELECT_TOKEN)));
                for (AccessProfile.ColorMode mode : AccessProfile.ColorMode.values()) {
                    board.setAccessProfile(new AccessProfile(150, 200, mode, true, false, false,
                            true, true, AccessProfile.TimingMode.FLEXIBLE));
                    assertEquals(new Dimension(1280, 1280), board.getPreferredSize());
                    BufferedImage image = paint(board);
                    assertNotEquals(image.getRGB(0,0), image.getRGB(105,105));
                }
            }
        });
    }

    private static GameSnapshot frame(long version, Difficulty difficulty, boolean paused, Set<CommandType> allowed) {
        return new GameSnapshot(GAME, version, difficulty, List.of(),
                List.of(new CellDto("route", 1, SquareType.NORMAL, null, null, .4,.4,.05,.05)),
                List.of(RED, BLUE), PlayerColor.RED, TurnPhase.WAITING_FOR_SELECTION, null,
                List.of(new MoveDto(8,List.of(DEST),DEST,TokenState.COMMON_PATH)), allowed,
                null, null, null, List.of(), paused, false, 0, null, Instant.EPOCH);
    }

    private static String description(BoardView b) { return b.getAccessibleContext().getAccessibleDescription(); }
    private static BufferedImage paint(BoardView board) {
        board.setSize(400,400);
        BufferedImage image = new BufferedImage(400,400,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try { board.paint(g); } finally { g.dispose(); }
        return image;
    }
    private static void click(BoardView board, int x, int y) {
        board.dispatchEvent(new MouseEvent(board,MouseEvent.MOUSE_CLICKED,0,0,x,y,1,false,MouseEvent.BUTTON1));
    }
}
