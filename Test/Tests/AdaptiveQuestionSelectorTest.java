package Tests;

import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static Model.Difficulty.*;
import static Model.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveQuestionSelectorTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2);
    private static final List<TopicId> TOPICS = List.of(REQUIREMENTS, REVIEWS, UI_DESIGN, DESIGN_PATTERNS);

    private static PlayerSpec player(UUID id, List<TopicId> preferences) {
        return new PlayerSpec(id, "Alex", PlayerColor.RED, PlayerKind.HUMAN, null, preferences, "avatar", "style");
    }

    private static Question q(int id, Difficulty level, TopicId topic) {
        return new Question(id, "Question " + id, List.of("a","b","c","d"), 0, level, topic,
                topic == UNCLASSIFIED ? List.of() : List.of(new SourceRef("test.pdf", 1, "Test")));
    }

    private static AdaptiveQuestionSelector selector() {
        return new AdaptiveQuestionSelector(new Random(35), Map.of());
    }

    @ParameterizedTest @ValueSource(ints = {0, 1, 2, 3})
    void seedAndRankWeightsAreStableForEveryPreferenceCount(int count) {
        var bank = List.of(q(1, EASY, REQUIREMENTS), q(2, EASY, REVIEWS), q(3, EASY, UI_DESIGN),
                q(4, EASY, DESIGN_PATTERNS), q(5, EASY, REQUIREMENTS), q(6, HARD, REQUIREMENTS));
        var player = player(A, TOPICS.subList(0, count));
        var seeds = new Random(35);
        int[] hits = new int[4];
        int draws = 4000;
        for (int i = 0; i < draws; i++) {
            // Sample independent games, since repeated previews are the same draw.
            long seed = seeds.nextLong();
            var first = new AdaptiveQuestionSelector(new Random(seed), Map.of());
            var replay = new AdaptiveQuestionSelector(new Random(seed), Map.of());
            var chosen = first.choose(bank, EASY, player, List.of()).orElseThrow();
            assertEquals(EASY, chosen.getDifficulty());
            assertEquals(chosen.getId(), replay.choose(bank.reversed(), EASY, player, List.of()).orElseThrow().getId());
            hits[TOPICS.indexOf(chosen.getTopic())]++;
        }
        int weights = count * (7 - count) / 2;
        for (int rank = 0; rank < hits.length; rank++) {
            double expected = rank < count ? 0.70 * (3 - rank) / weights
                    : (count == 0 ? 1.0 : 0.30) / (4 - count);
            assertEquals(expected, (double) hits[rank] / draws, 0.035);
        }
    }

    @Test void noRepeatsAcrossCyclesAndLegacyQuestionsAreLast() {
        var bank = List.of(q(1, EASY, REVIEWS), q(2, EASY, UI_DESIGN), q(3, EASY, UNCLASSIFIED),
                q(4, HARD, REVIEWS));
        var player = player(A, List.of(REVIEWS));
        var selector = selector();
        for (int cycle = 0; cycle < 4; cycle++) {
            var ids = new HashSet<Integer>();
            for (int i = 0; i < 3; i++) {
                int id = selector.choose(bank, EASY, player, List.of()).orElseThrow().getId();
                assertTrue(ids.add(id));
                assertEquals(i == 2, id == 3);
                selector.recordPresented(A, id);
                assertEquals(4, selector.choose(bank, HARD, player, List.of()).orElseThrow().getId());
                selector.recordPresented(A, 4);
            }
        }
        assertTrue(selector.choose(bank, MEDIUM, player, List.of()).isEmpty());
    }

    @Test void resetAndHistoryAreScopedToProfileEvenForIdenticalNames() {
        var s = selector();
        var bank = List.of(q(1, HARD, REVIEWS), q(2, HARD, UNCLASSIFIED));
        s.recordPresented(A, 1);
        assertEquals(2, s.choose(bank, HARD, player(A, List.of()), List.of()).orElseThrow().getId());
        assertEquals(1, s.choose(bank, HARD, player(B, List.of()), List.of()).orElseThrow().getId());
        s.recordPresented(B, 1);
        s.reset(A);
        assertEquals(1, s.choose(bank, HARD, player(A, List.of()), List.of()).orElseThrow().getId());
        assertEquals(2, s.choose(bank, HARD, player(B, List.of()), List.of()).orElseThrow().getId());
    }

    @Test void frozenStatsAndSessionAttemptsGuideWeaknessSelection() {
        var initial = new ArrayList<>(List.of(new TopicStats(REVIEWS, 20, 0), new TopicStats(UI_DESIGN, 20, 20)));
        var seeds = new Random(19);
        var bank = List.of(q(1, EASY, REVIEWS), q(2, EASY, UI_DESIGN));
        var learner = player(A, List.of());
        var current = List.of(new TopicStats(REVIEWS, 400, 380), new TopicStats(UI_DESIGN, 400, 20));
        int before = 0, after = 0;
        for (int i = 0; i < 500; i++) {
            var rows = new ArrayList<>(initial);
            var s = new AdaptiveQuestionSelector(new Random(seeds.nextLong()), Map.of(A, rows));
            rows.clear();
            if (s.choose(bank, EASY, learner, List.of()).orElseThrow().getTopic() == REVIEWS) before++;
            if (s.choose(bank, EASY, learner, current).orElseThrow().getTopic() == UI_DESIGN) after++;
        }
        assertTrue(before > 440 && after > 440);
    }

    @Test void sessionAttemptsAreAddedToHistoryExactlyOnceEvenAfterRepeatedUpdates() {
        var bank = List.of(q(1, EASY, REVIEWS), q(2, EASY, UI_DESIGN), q(3, EASY, REQUIREMENTS));
        var learner = player(A, List.of());
        var history = List.of(new TopicStats(REVIEWS, 8, 0), new TopicStats(UI_DESIGN, 3, 2));
        var session = List.of(new TopicStats(REVIEWS, 4, 4), new TopicStats(REQUIREMENTS, 3, 1));
        var combined = List.of(new TopicStats(REVIEWS, 12, 4), new TopicStats(UI_DESIGN, 3, 2),
                new TopicStats(REQUIREMENTS, 3, 1));
        var seeds = new Random(41);
        for (int i = 0; i < 256; i++) {
            long seed = seeds.nextLong();
            var live = new AdaptiveQuestionSelector(new Random(seed), Map.of(A, history));
            var reference = new AdaptiveQuestionSelector(new Random(seed), Map.of(A, combined));
            for (int turn = 0; turn < 4; turn++) {
                var expected = reference.choose(bank, EASY, learner, List.of()).orElseThrow();
                var actual = live.choose(bank, EASY, learner, session).orElseThrow();
                assertEquals(expected.getId(), actual.getId());
                live.recordPresented(A, actual.getId());
                reference.recordPresented(A, expected.getId());
            }
        }
    }

    @Test void discardedServicePreviewsDoNotChangeTheConfirmedSequence() {
        var service = new QuestionService(new QuestionRepository() {
            public List<Question> loadAll() { throw new AssertionError("Live repository read"); }
            public void saveAll(List<Question> data) { fail("Unexpected write"); }
        }, new Random(7));
        var bank = List.of(q(1, EASY, REVIEWS), q(2, EASY, REVIEWS), q(3, EASY, UI_DESIGN),
                q(4, HARD, REVIEWS), q(5, HARD, UI_DESIGN));
        var learner = player(A, List.of(REVIEWS));
        var replay = selector();
        service.setAdaptiveSelector(selector());
        service.setGameQuestions(bank);
        for (int turn = 0; turn < 24; turn++) {
            service.setActiveLearner(player(B, List.of()), List.of());
            service.selectQuestion(HARD);
            service.setActiveLearner(learner, List.of());
            service.selectQuestion(EASY);
            service.selectQuestion(HARD);
            var chosen = service.selectQuestion(EASY).orElseThrow();
            var expected = replay.choose(bank, EASY, learner, List.of()).orElseThrow();
            assertEquals(expected.getId(), chosen.getId());
            service.recordPresented(A, chosen.getId());
            replay.recordPresented(A, expected.getId());
        }
    }

    @Test void journalInputsReproduceConfirmedChoicesAcrossProfilesAndCycles() {
        var red = player(A, List.of(REVIEWS, REQUIREMENTS));
        var blue = new PlayerSpec(B, "Alex", PlayerColor.BLUE, PlayerKind.HUMAN, null,
                List.of(UI_DESIGN), "avatar", "style");
        var spec = new SessionSpec(GameMode.LOCAL, HARD, List.of(red, blue));
        var bank = List.of(q(1, EASY, REVIEWS), q(2, EASY, REQUIREMENTS), q(3, EASY, UI_DESIGN),
                q(4, HARD, REVIEWS), q(5, HARD, UI_DESIGN));
        var journal = new GameJournal(1, new UUID(0, 3), java.time.Instant.EPOCH, 42L, spec, bank,
                Map.of(A, List.of(new TopicStats(REVIEWS, 8, 2))));
        var live = new AdaptiveQuestionSelector(new Random(42L), journal.statsAtStart());
        var replay = new AdaptiveQuestionSelector(new Random(journal.seed()), journal.statsAtStart());
        for (int i = 0; i < 48; i++) {
            var learner = spec.players().get(i % 2);
            var level = i % 3 == 0 ? HARD : EASY;
            live.choose(bank, level == HARD ? EASY : HARD, learner, List.of());
            live.choose(bank, level, learner, List.of());
            var chosen = live.choose(bank, level, learner, List.of()).orElseThrow();
            var restored = replay.choose(journal.frozenBank(), level, learner, List.of()).orElseThrow();
            assertEquals(chosen.getId(), restored.getId());
            live.recordPresented(learner.profileId(), chosen.getId());
            replay.recordPresented(learner.profileId(), restored.getId());
        }
    }

    @Test void onlyConfirmedDisplaysConsumeTheFrozenBankAndFallbackHasANotice() {
        var service = new QuestionService(new QuestionRepository() {
            public List<Question> loadAll() { throw new AssertionError("Live repository read"); }
            public void saveAll(List<Question> data) { fail("Unexpected write"); }
        }, new Random(1));
        service.setAdaptiveSelector(selector());
        service.setActiveLearner(player(A, List.of(REQUIREMENTS)), List.of());
        assertTrue(service.selectQuestion(HARD).isEmpty());
        var bank = new ArrayList<>(List.of(q(1, HARD, REVIEWS), q(2, HARD, UNCLASSIFIED), q(3, EASY, REQUIREMENTS)));
        service.setGameQuestions(bank);
        bank.clear();
        assertEquals(1, service.selectQuestion(HARD).orElseThrow().getId());
        assertTrue(service.selectionNotice().isPresent());
        service.recordPresented(B, 1);
        service.recordPresented(A, 2);
        assertEquals(1, service.selectQuestion(HARD).orElseThrow().getId());
        service.recordPresented(A, 1);
        service.recordPresented(A, 1);
        assertEquals(2, service.selectQuestion(HARD).orElseThrow().getId());
        service.recordPresented(A, 2);
        assertEquals(1, service.selectQuestion(HARD).orElseThrow().getId());
        assertEquals(3, service.selectQuestion(EASY).orElseThrow().getId());
        assertTrue(service.selectionNotice().isEmpty());
        service.clearGameQuestions();
        assertTrue(service.selectionNotice().isEmpty());
    }
}
