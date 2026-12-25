package View;

import Model.AccessProfile;
import Model.BonusContracts.GameMode;
import Model.Difficulty;
import Model.ExtraContracts.Profile;
import Model.ExtraContracts.TournamentMatch;
import Model.ExtraContracts.TournamentSnapshot;
import Model.ExtraContracts.TournamentStatus;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TournamentPanelTest {
    private static final UUID TOURNAMENT = UUID.randomUUID();

    private static List<Profile> profiles(int size) {
        List<Profile> result = new ArrayList<>();
        for (int i = 0; i < size; i++)
            result.add(new Profile(UUID.randomUUID(), "Player " + (i + 1), "avatar-1", "classic", List.of()));
        return List.copyOf(result);
    }

    @Test void eightPlayerOpeningRoundDispatchesOnlyOneMatchUntilRefresh() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new TournamentPanel();
            var players = profiles(8);
            var matches = new ArrayList<TournamentMatch>();
            for (int i = 0; i < 4; i++) {
                matches.add(match(players.get(i), players.get(7 - i), null, null));
            }
            var requests = new ArrayList<UUID>();
            panel.setPlayMatchAction(requests::add);
            panel.render(state(players, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS,
                    matches, List.of()));
            click(panel, "tournamentPlay");
            click(panel, "tournamentPlay");
            assertEquals(List.of(matches.getFirst().matchId()), requests);
            var first = matches.getFirst();
            matches.set(0, new TournamentMatch(first.matchId(), first.profileIds(),
                    UUID.randomUUID(), null, first.profileIds().reversed(), true));
            panel.render(state(players, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS,
                    matches, List.of()));
            assertTrue(raw(panel, "matchOutcome" + first.matchId()).contains("Winner: Player 8"));
            click(panel, "tournamentPlay");
            assertEquals(List.of(first.matchId(), matches.get(1).matchId()), requests);
        });
    }

    @Test void creationRequiresFourToEightSelectedProfilesAndPreservesSeedOrder() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var available = profiles(9);
            AtomicReference<List<Profile>> selected = new AtomicReference<>();
            AtomicReference<Difficulty> level = new AtomicReference<>();
            panel.setAvailableProfiles(available);
            panel.setCreateAction((p, d) -> { selected.set(p); level.set(d); });
            JList<?> list = find(panel, "tournamentProfiles", JList.class);
            assertFalse(button(panel, "tournamentCreate").isEnabled());
            list.setSelectionInterval(0, 2);
            assertFalse(button(panel, "tournamentCreate").isEnabled());
            list.setSelectionInterval(0, 8);
            assertFalse(button(panel, "tournamentCreate").isEnabled());
            for (int n = 4; n <= 8; n++) {
                list.setSelectionInterval(0, n - 1);
                assertTrue(button(panel, "tournamentCreate").isEnabled());
                assertTrue(raw(panel, "tournamentSelection").startsWith(n + " selected"));
            }
            list.setSelectedIndices(new int[]{0, 2, 4, 6});
            find(panel, "tournamentDifficulty", JComboBox.class).setSelectedItem(Difficulty.HARD);
            click(panel, "tournamentCreate");
            assertEquals(List.of(available.get(0), available.get(2), available.get(4), available.get(6)), selected.get());
            assertEquals(Difficulty.HARD, level.get());
            assertFalse(button(panel, "tournamentCreate").isEnabled());
        });
    }

    @Test void duplicateIdsAreRejectedEvenForDifferentNames() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(1).getFirst();
            assertThrows(IllegalArgumentException.class, () -> panel.setAvailableProfiles(
                    List.of(p, new Profile(p.profileId(), "Other", "avatar", "classic", List.of()))));
        });
    }

    @Test void byeAndReadyMatchAreRenderedAndOnlyCurrentMatchCanBePlayed() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(5);
            TournamentMatch bye1 = bye(p.get(0)), bye2 = bye(p.get(1)), bye3 = bye(p.get(2));
            TournamentMatch quarter = match(p.get(3), p.get(4), null, null);
            var semi = match(p.get(1), p.get(2), null, null);
            AtomicReference<UUID> played = new AtomicReference<>();
            panel.setPlayMatchAction(played::set);
            panel.render(state(p, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS,
                    List.of(bye1, quarter, bye2, bye3, semi), List.of()));
            assertEquals("Bye", raw(panel, "matchStatus" + bye1.matchId()));
            assertTrue(raw(panel, "matchOutcome" + bye1.matchId()).contains("Advances: Player 1"));
            assertEquals("Next match", raw(panel, "matchStatus" + quarter.matchId()));
            assertEquals("Waiting match", raw(panel, "matchStatus" + semi.matchId()));
            assertEquals("Quarterfinals", raw(panel, "tournamentRound1"));
            assertEquals("Semifinals", raw(panel, "tournamentRound2"));
            assertEquals("Final", raw(panel, "tournamentRound3"));
            click(panel, "tournamentPlay");
            assertEquals(quarter.matchId(), played.get());
            assertFalse(button(panel, "tournamentPlay").isEnabled());
        });
    }

    @Test void boundLocalMatchRequestsResumeAndUpdatedSnapshotAdvancesTheView() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(4);
            UUID g = UUID.randomUUID();
            TournamentMatch first = match(p.get(0), p.get(3), g, null);
            TournamentMatch second = match(p.get(1), p.get(2), null, null);
            AtomicReference<UUID> chosen = new AtomicReference<>();
            panel.setPlayMatchAction(chosen::set);
            panel.render(state(p, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS, List.of(first, second), List.of()));
            assertEquals("Resume match", button(panel, "tournamentPlay").getAccessibleContext().getAccessibleName());
            click(panel, "tournamentPlay");
            assertEquals(first.matchId(), chosen.get());
            var finished = new TournamentMatch(first.matchId(), first.profileIds(), g, null, first.profileIds(), true);
            panel.render(state(p, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS, List.of(finished, second), List.of()));
            assertTrue(raw(panel, "matchOutcome" + first.matchId()).contains("Winner: Player 1"));
            assertEquals("Play next match", button(panel, "tournamentPlay").getAccessibleContext().getAccessibleName());
            click(panel, "tournamentPlay");
            assertEquals(second.matchId(), chosen.get());
        });
    }

    @Test void championAndFinalRankingComeOnlyFromFinishedSnapshot() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(4);
            TournamentMatch a = finished(p.get(0), p.get(3));
            TournamentMatch b = finished(p.get(1), p.get(2));
            TournamentMatch finale = finished(p.get(1), p.get(0));
            panel.setPlayMatchAction(id -> fail("Completed tournament must not play"));
            panel.render(state(p, GameMode.LOCAL, null, TournamentStatus.FINISHED,
                    List.of(a, b, finale), List.of(p.get(1).profileId(), p.get(0).profileId(),
                            p.get(2).profileId(), p.get(3).profileId())));
            assertEquals("Champion: Player 2 (seed 2)", raw(panel, "tournamentChampion"));
            String ranking = raw(panel, "tournamentRanking");
            assertTrue(ranking.contains("1. Player 2"));
            assertTrue(ranking.contains("4. Player 4"));
            assertNull(findOrNull(panel, "tournamentPlay", JButton.class));
            assertEquals("Final", raw(panel, "tournamentRound2"));
        });
    }

    @Test void resumeAndSaveForwardTournamentIdWithoutChangingTheBracket() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(4);
            var t = state(p, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS,
                    List.of(match(p.get(0), p.get(3), null, null)), List.of());
            AtomicReference<UUID> resumed = new AtomicReference<>();
            AtomicReference<UUID> saved = new AtomicReference<>();
            panel.setSavedTournaments(List.of(t));
            panel.setResumeAction(resumed::set);
            panel.setSaveAction(saved::set);
            click(panel, "tournamentResume");
            assertEquals(t.tournamentId(), resumed.get());
            panel.render(t);
            click(panel, "tournamentSave");
            assertEquals(t.tournamentId(), saved.get());
            assertEquals("Next match", raw(panel, "matchStatus" + t.matches().getFirst().matchId()));
            click(panel, "tournamentSetup");
            assertTrue(button(panel, "tournamentResume").isEnabled());
        });
    }

    @Test void onlineHostStartsAndCreatesRoomWhileOnlyMatchParticipantsCanOpenIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(4);
            UUID host = p.getFirst().profileId();
            AtomicReference<UUID> started = new AtomicReference<>();
            AtomicReference<UUID> createdRoom = new AtomicReference<>();
            AtomicReference<String> opened = new AtomicReference<>();
            panel.setStartOnlineAction(started::set);
            panel.setPlayMatchAction(createdRoom::set);
            panel.setRoomAction(opened::set);
            panel.setViewerProfileId(host);
            panel.render(state(p, GameMode.ONLINE, host, TournamentStatus.CREATED, List.of(), List.of()));
            panel.setInviteCode(TOURNAMENT, "invite-demo");
            assertEquals("Tournament invite: invite-demo", raw(panel, "tournamentInvitation"));
            click(panel, "tournamentStartOnline");
            assertEquals(TOURNAMENT, started.get());
            TournamentMatch m = match(p.get(1), p.get(2), null, null);
            panel.render(state(p, GameMode.ONLINE, host, TournamentStatus.IN_PROGRESS, List.of(m), List.of()));
            assertEquals("Create match room", button(panel, "tournamentPlay").getAccessibleContext().getAccessibleName());
            click(panel, "tournamentPlay");
            assertEquals(m.matchId(), createdRoom.get());
            var withRoom = new TournamentMatch(m.matchId(), m.profileIds(), null, "ROOM01", List.of(), false);
            panel.render(state(p, GameMode.ONLINE, host, TournamentStatus.IN_PROGRESS, List.of(withRoom), List.of()));
            panel.setRoomLink("ROOM01", "http://localhost:8080/game/ROOM01");
            assertTrue(raw(panel, "tournamentRoom").contains("ROOM01"));
            assertTrue(raw(panel, "tournamentRoom").contains("http://localhost:8080/game/ROOM01"));
            assertFalse(button(panel, "tournamentOpenRoom").isEnabled()); // host is not one of these two players
            panel.setViewerProfileId(p.get(1).profileId());
            assertEquals("", raw(panel, "tournamentInvitation"));
            assertTrue(button(panel, "tournamentOpenRoom").isEnabled());
            click(panel, "tournamentOpenRoom");
            assertEquals("ROOM01", opened.get());
            panel.setViewerProfileId(p.get(3).profileId());
            assertFalse(button(panel, "tournamentOpenRoom").isEnabled());
        });
    }

    @Test void failedActionCanBeRetriedWithoutInventingProgress() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(4);
            TournamentMatch m = match(p.get(0), p.get(3), null, null);
            AtomicInteger calls = new AtomicInteger();
            panel.setPlayMatchAction(id -> { calls.incrementAndGet(); throw new IllegalStateException(); });
            panel.render(state(p, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS, List.of(m), List.of()));
            click(panel, "tournamentPlay");
            assertTrue(raw(panel, "tournamentFeedback").contains("Please try again"));
            assertTrue(button(panel, "tournamentPlay").isEnabled());
            click(panel, "tournamentPlay");
            assertEquals(2, calls.get());
            assertEquals("Next match", raw(panel, "matchStatus" + m.matchId()));
        });
    }

    @Test void bracketReflowsForSmallWindowsAndHighContrastText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TournamentPanel panel = new TournamentPanel();
            var p = profiles(8);
            List<TournamentMatch> matches = List.of(match(p.get(0), p.get(7), null, null),
                    match(p.get(3), p.get(4), null, null), match(p.get(1), p.get(6), null, null),
                    match(p.get(2), p.get(5), null, null));
            panel.render(state(p, GameMode.LOCAL, null, TournamentStatus.IN_PROGRESS, matches, List.of()));
            panel.setAccessProfile(new AccessProfile(200, 100, AccessProfile.ColorMode.STANDARD,
                    true, false, false, true, true, AccessProfile.TimingMode.FLEXIBLE));
            assertEquals(Color.BLACK, panel.getBackground());
            for (Dimension size : List.of(new Dimension(420, 520), new Dimension(1024, 720))) {
                panel.setSize(size);
                layoutTree(panel);
                layoutTree(panel);
                JPanel bracket = find(panel, "tournamentBracket", JPanel.class);
                assertTrue(bracket.getWidth() <= size.width);
                JLabel heading = find(panel, "tournamentTitle", JLabel.class);
                assertEquals(40, heading.getFont().getSize());
                assertTrue(heading.getPreferredSize().width <= heading.getWidth());
                BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = image.createGraphics();
                try { panel.paint(g); } finally { g.dispose(); }
                assertNotEquals(0, image.getRGB(5, 5));
            }
        });
    }

    private static TournamentSnapshot state(List<Profile> p, GameMode mode, UUID host,
                                            TournamentStatus status, List<TournamentMatch> matches,
                                            List<UUID> ranking) {
        return new TournamentSnapshot(TOURNAMENT, status, Difficulty.MEDIUM, mode, host, p, matches, ranking);
    }

    private static TournamentMatch match(Profile a, Profile b, UUID game, String room) {
        return new TournamentMatch(UUID.randomUUID(), List.of(a.profileId(), b.profileId()), game, room, List.of(), false);
    }
    private static TournamentMatch bye(Profile p) {
        return new TournamentMatch(UUID.randomUUID(), List.of(p.profileId()), null, null, List.of(p.profileId()), true);
    }
    private static TournamentMatch finished(Profile winner, Profile loser) {
        List<UUID> ids = List.of(winner.profileId(), loser.profileId());
        return new TournamentMatch(UUID.randomUUID(), ids, UUID.randomUUID(), null, ids, true);
    }

    private static String raw(TournamentPanel panel, String name) {
        Object value = find(panel, name, JLabel.class).getClientProperty("rawText");
        return value == null ? "" : value.toString();
    }
    private static JButton button(TournamentPanel panel, String name) { return find(panel, name, JButton.class); }
    private static void click(TournamentPanel panel, String name) { button(panel, name).doClick(0); }
    private static void layoutTree(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents())
            if (child instanceof Container c) layoutTree(c);
    }
    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        T result = findOrNull(root, name, type);
        assertNotNull(result, "Missing " + name);
        return result;
    }
    private static <T extends Component> T findOrNull(Container root, String name, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (name.equals(child.getName()) && type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) {
                T match = findOrNull(container, name, type);
                if (match != null) return match;
            }
        }
        return null;
    }
}
