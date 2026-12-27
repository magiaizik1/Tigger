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

    @Test void questionAndSpecialTileColorsMatchClassicBoard() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            List<CellDto> cells = List.of(
                    new CellDto("route",0,SquareType.QUESTION,null,Difficulty.EASY,.38,.2,.08,.08),
                    new CellDto("route",1,SquareType.QUESTION,null,Difficulty.MEDIUM,.38,.3,.08,.08),
                    new CellDto("route",2,SquareType.QUESTION,null,Difficulty.HARD,.38,.4,.08,.08),
                    new CellDto("route",3,SquareType.SAFE,null,null,.38,.5,.08,.08),
                    new CellDto("route",4,SquareType.SURPRISE,null,null,.38,.6,.08,.08));
            board.renderSnapshot(customFrame(List.of(), cells, List.of(), List.of()));
            BufferedImage image = paint(board);
            Color[] expected = {new Color(117,217,142),new Color(255,226,113),new Color(223,86,86),
                    new Color(183,224,188),new Color(209,178,242)};
            for (int i=0;i<expected.length;i++) {
                assertEquals(expected[i].getRGB(), image.getRGB(159, (int)(10+380*(.2+i*.1))+4));
            }
        });
    }

    @Test void profilesRenderStylesAndUseSafeFallbacks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            PlayerDto defaultPlayer = new PlayerDto(GAME,"Alice",PlayerColor.RED,PlayerKind.HUMAN,"default","default",0);
            PlayerDto styledPlayer = new PlayerDto(GAME,"Alice",PlayerColor.RED,PlayerKind.HUMAN,"fox","stripe",0);
            board.renderSnapshot(customFrame(List.of(defaultPlayer),List.of(),List.of(RED),List.of()));
            BufferedImage plain = paint(board);
            board.renderSnapshot(customFrame(List.of(styledPlayer),List.of(),List.of(RED),List.of()));
            BufferedImage styled = paint(board);
            boolean changed = false;
            for(int x=97;x<=113;x++) for(int y=97;y<=113;y++)
                changed |= plain.getRGB(x,y)!=styled.getRGB(x,y);
            assertTrue(changed,"Token style must change its appearance");
            assertTrue(description(board).contains("avatar fox, token style stripe"));
            PlayerDto unknown = new PlayerDto(GAME,"Alice",PlayerColor.RED,PlayerKind.HUMAN,"unknown","unknown",0);
            board.renderSnapshot(customFrame(List.of(unknown),List.of(),List.of(RED),List.of()));
            assertTrue(description(board).contains("avatar default, token style default"));
        });
    }

    @Test void finishedTokenCannotBeSelectedEvenIfListedInLegalMoves() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BoardView board = new BoardView();
            AtomicInteger selected = new AtomicInteger(-1);
            board.setTokenSelectionHandler(selected::set);
            TokenDto finished = new TokenDto(8,PlayerColor.RED,TokenState.FINISHED,null,null,.25,.25);
            board.renderSnapshot(customFrame(List.of(),List.of(),List.of(finished),
                    List.of(new MoveDto(8,List.of(DEST),DEST,TokenState.COMMON_PATH))));
            paint(board);
            click(board,105,105);
            board.getActionMap().get("nextSnapshotToken").actionPerformed(null);
            board.getActionMap().get("chooseSnapshotToken").actionPerformed(null);
            assertEquals(-1,selected.get());
            assertFalse(description(board).contains("Legal token IDs"));
        });
    }

    private static GameSnapshot customFrame(List<PlayerDto> players,List<CellDto> cells,
                                             List<TokenDto> tokens,List<MoveDto> moves) {
        return new GameSnapshot(GAME,1,Difficulty.EASY,players,cells,tokens,PlayerColor.RED,
                TurnPhase.WAITING_FOR_SELECTION,null,moves,Set.of(CommandType.SELECT_TOKEN),
                null,null,null,List.of(),false,false,0,null,Instant.EPOCH);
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
