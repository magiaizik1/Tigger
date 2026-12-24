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
        var first = selector();
        var replay = selector();
        int[] hits = new int[4];
        int draws = 4000;
        for (int i = 0; i < draws; i++) {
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

    @Test void frozenStatsAndCurrentTotalsGuideWeaknessSelection() {
        var initial = new ArrayList<>(List.of(new TopicStats(REVIEWS, 20, 0), new TopicStats(UI_DESIGN, 20, 20)));
        var s = new AdaptiveQuestionSelector(new Random(19), Map.of(A, initial));
        initial.clear();
        var bank = List.of(q(1, EASY, REVIEWS), q(2, EASY, UI_DESIGN));
        var learner = player(A, List.of());
        var current = List.of(new TopicStats(REVIEWS, 400, 380), new TopicStats(UI_DESIGN, 400, 20));
        int before = 0, after = 0;
        for (int i = 0; i < 500; i++) {
            if (s.choose(bank, EASY, learner, List.of()).orElseThrow().getTopic() == REVIEWS) before++;
            if (s.choose(bank, EASY, learner, current).orElseThrow().getTopic() == UI_DESIGN) after++;
        }
        assertTrue(before > 440 && after > 440);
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
