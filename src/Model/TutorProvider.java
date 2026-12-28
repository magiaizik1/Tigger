package Model;

import java.util.List;
import java.util.Objects;
import Model.LearningContracts.TutorReply;
import Model.LearningContracts.TutorRequest;

/** Generates a reply for an already answered question. History belongs to one learner and event. */
@FunctionalInterface
public interface TutorProvider {
    record Turn(String message, TutorReply reply) {
        public Turn {
            Objects.requireNonNull(message);
            Objects.requireNonNull(reply);
        }
    }

    TutorReply answer(Question answeredQuestion, TutorRequest request, List<Turn> history);
}
