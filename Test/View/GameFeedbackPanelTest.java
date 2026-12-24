package View;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GameFeedbackPanelTest {
    private static final UUID GAME = new UUID(0, 10);
    private static final List<PlayerColor> COLORS = List.of(PlayerColor.RED, PlayerColor.BLUE, PlayerColor.GREEN, PlayerColor.YELLOW);
    @Test void rankingsForTwoThroughFourKeepDuplicateNamesDistinct() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int count = 2; count <= 4; count++) {
                GameFeedbackPanel p = new GameFeedbackPanel();
                p.render(snapshot(GAME, 1, count, TurnPhase.GAME_FINISHED, false, false), List.of());
                List<String> labels = labels(p);
                assertTrue(labels.stream().anyMatch(s -> s.contains("Winner: Alex (RED)")));
                for (int i = 0; i < count; i++) assertTrue(labels.contains((i + 1) + ". Alex (" + COLORS.get(i) + ")"));
                assertTrue(labels.stream().anyMatch(s -> s.contains("01:01:01")));
            }
        });
    }

    @Test void replayWaitsForStorageSuccessAndFailureIsShown() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            AtomicInteger calls = new AtomicInteger();
            p.setReplayAction(calls::incrementAndGet);
            p.render(snapshot(GAME, 1, 2, TurnPhase.GAME_FINISHED, false, false), List.of());
            assertFalse(button(p, "Replay").isEnabled());
            p.showSavePending(GAME);
            assertFalse(button(p, "Replay").isEnabled());
            p.showSaveError(GAME, "disk unavailable");
            assertTrue(labels(p).contains("Game not saved: disk unavailable"));
            assertFalse(button(p, "Replay").isEnabled());
            p.showSaveSuccess(GAME);
            button(p, "Replay").doClick(0);
            assertEquals(1, calls.get());
        });
    }

    @Test void oldGameSaveCallbackCannotChangeNewSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            p.setReplayAction(() -> {});
            p.render(snapshot(GAME, 1, 2, TurnPhase.GAME_FINISHED, false, false), List.of());
            p.render(snapshot(new UUID(0, 11), 0, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            p.showSaveSuccess(GAME);
            assertFalse(labels(p).contains("Game saved."));
            assertFalse(button(p, "Replay").isEnabled());
        });
    }

    @Test void pauseAndAnswerFeedbackAreReadableWithoutAnimation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            p.setAccessProfile(new AccessProfile(200,100,AccessProfile.ColorMode.MONOCHROME,true,false,false,true,true,
                    AccessProfile.TimingMode.FLEXIBLE));
            p.render(snapshot(GAME, 1, 2, TurnPhase.WAITING_FOR_EVENT, true, false), List.of());
            assertTrue(labels(p).contains("Game paused"));
            GameEvent answer = new GameEvent(new UUID(0, 12), EventKind.ANSWERED, PlayerColor.RED, null, 3,
                    "Correct", new AnswerDto(3,0,0,true,1));
            p.render(snapshot(GAME, 2, 2, TurnPhase.WAITING_FOR_EVENT, false, false), List.of(answer));
            assertTrue(labels(p).contains("Correct answer! Well done!"));
        });
    }

    @Test void actionsAreReboundWithoutMultipleCallbacks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            AtomicInteger old = new AtomicInteger(), next = new AtomicInteger();
            p.setReportAction(old::incrementAndGet);
            p.setReportAction(next::incrementAndGet);
            p.render(snapshot(GAME, 1, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            button(p, "Learning report").doClick(0);
            assertEquals(0, old.get()); assertEquals(1, next.get());
        });
    }

    private static GameSnapshot snapshot(UUID game, long version, int count, TurnPhase phase, boolean paused, boolean abandoned) {
        List<PlayerDto> players = new ArrayList<>();
        for (int i = 0; i < count; i++)
            players.add(new PlayerDto(new UUID(0, i+1), "Alex", COLORS.get(i), PlayerKind.HUMAN,"a","s",0));
        return new GameSnapshot(game, version, Difficulty.HARD, players,List.of(),List.of(),PlayerColor.RED,phase,
                null,List.of(),Set.of(),null,null,null,phase == TurnPhase.GAME_FINISHED ? COLORS.subList(0,count) : List.of(),
                paused,abandoned,3661000,null,Instant.EPOCH);
    }
    private static List<Component> all(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component c : root.getComponents()) { result.add(c); if (c instanceof Container n) result.addAll(all(n)); }
        return result;
    }
    private static List<String> labels(Container p) { return all(p).stream().filter(JLabel.class::isInstance)
            .map(JLabel.class::cast).map(JLabel::getText).toList(); }
    private static JButton button(Container p, String title) { return all(p).stream().filter(JButton.class::isInstance)
            .map(JButton.class::cast).filter(b -> title.equals(b.getText())).findFirst().orElseThrow(); }
}
