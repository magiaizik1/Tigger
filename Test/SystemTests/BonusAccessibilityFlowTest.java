package SystemTests;

import Controller.AccessibilityCoordinator;
import Controller.SoundService;
import Controller.SpeechService;
import Model.*;
import Model.BonusContracts.*;
import View.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Real profile, preference, engine, learning and Swing presentation components.
 * Native voice output and screen-reader interaction require manual verification. */
class BonusAccessibilityFlowTest {
    @TempDir Path directory;

    @Test void settingsSurviveRestartAndScreenNavigationWithoutChangingGame() throws Exception {
        var wall = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var profiles = new PlayerProfileRepository(directory.resolve("profiles"),wall);
        var alice = profiles.create("Alice","fox","ring");
        var bob = profiles.create("Bob","owl","stripe");
        var preferenceFile = directory.resolve("access.properties");
        var prefs = new AccessibilityPreferences(preferenceFile);
        var enlarged = new AccessProfile(150,200,AccessProfile.ColorMode.MONOCHROME,true,
                false,false,true,true,AccessProfile.TimingMode.FLEXIBLE);
        prefs.save(enlarged);
        var reopened = new AccessibilityPreferences(preferenceFile);
        assertEquals(enlarged,reopened.load());
        assertEquals(alice,new PlayerProfileRepository(directory.resolve("profiles"),wall)
                .find(alice.profileId()).orElseThrow());

        var analytics = new LearningAnalyticsService(directory.resolve("learning.db"));
        var nanos = new AtomicLong();
        var factory = new EngineFactory(new FileQuestionRepository(),wall,nanos::get,analytics);
        var engine = factory.create(new SessionSpec(GameMode.LOCAL,Difficulty.EASY,List.of(
                new PlayerSpec(alice.profileId(),alice.name(),PlayerColor.RED,PlayerKind.HUMAN,null,List.of(),
                        alice.avatarId(),alice.tokenStyle()),
                new PlayerSpec(bob.profileId(),bob.name(),PlayerColor.BLUE,PlayerKind.HUMAN,null,List.of(),
                        bob.avatarId(),bob.tokenStyle()))),42);
        nanos.set(5_000_000_000L);
        var before = engine.snapshot();
        try (var speech=new SpeechService(); var sound=new SoundService()) {
            var coordinator=new AccessibilityCoordinator(reopened,speech,sound);
            SwingUtilities.invokeAndWait(()->{
                var profileView=new ProfilePanel(profiles.allowedAvatars(),profiles.allowedTokenStyles());
                profileView.setProfiles(profiles.listLocal());
                profileView.render(alice,List.of());
                var setup=new GameSetupView();
                setup.setProfileOptions(profiles.listLocal());
                var game=new GameView();
                var report=new LearningReportPanel();
                report.render(analytics.report(alice.profileId()));
                var admin=new QuestionAdminView();
                var settings=new AccessibilityPanel(reopened);
                var cards=new JPanel(new CardLayout());
                cards.add(profileView,"PROFILE");cards.add(setup,"SETUP");cards.add(game,"GAME");
                cards.add(report,"REPORT");cards.add(admin,"ADMIN");cards.add(settings,"SETTINGS");
                var layout=(CardLayout)cards.getLayout();
                for(String screen:List.of("PROFILE","SETUP","SETTINGS")) {
                    layout.show(cards,screen);coordinator.onScreenChanged(screen);
                    coordinator.applyTo(cards,enlarged);
                    assertEquals(enlarged,coordinator.current());
                }
                assertEquals(enlarged,settings.getProfile());
                layout.show(cards,"GAME");coordinator.onGameScreenEntered(before.gameId());
                game.renderSnapshot(before,List.of());coordinator.applyTo(cards,enlarged);
                coordinator.onGameSnapshot(before,List.of());
                assertEquals(1280,game.getBoardView().getPreferredSize().width);
                assertTrue(game.getBoardView().getAccessibleContext().getAccessibleDescription().contains("Alice"));
                assertTrue(game.getBoardView().getAccessibleContext().getAccessibleDescription().contains("token style ring"));
                for(var mode:AccessProfile.ColorMode.values()) {
                    var selected=new AccessProfile(150,200,mode,true,false,false,true,true,AccessProfile.TimingMode.FLEXIBLE);
                    coordinator.applyTo(cards,selected);
                    assertEquals(selected,coordinator.current());
                    assertEquals(1280,game.getBoardView().getPreferredSize().width);
                }
                for(String screen:List.of("REPORT","ADMIN","PROFILE")) {
                    layout.show(cards,screen);coordinator.onScreenChanged(screen);
                    coordinator.onGameSnapshot(before,List.of());
                    coordinator.cancelNarration();
                }
                coordinator.applyTo(cards,AccessProfile.defaults());
                assertEquals(640,game.getBoardView().getPreferredSize().width);
                game.endGameDisplay();
            });
        }
        assertEquals(before,engine.snapshot(),"Presentation and accessibility must not mutate the engine");
        assertEquals(0,analytics.report(alice.profileId()).attempts());
        assertEquals(enlarged,new AccessibilityPreferences(preferenceFile).load());
    }
}
