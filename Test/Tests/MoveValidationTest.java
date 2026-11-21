package Tests;

import Model.MoveFailureReason;
import Model.MoveValidation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MoveValidationTest {

    @Test
    void successHasNoFailureReason() {
        MoveValidation validation = MoveValidation.success();

        assertTrue(validation.isValid());
        assertNull(validation.getFailureReason());
    }

    @Test
    void failureRetainsItsReason() {
        for (MoveFailureReason reason : MoveFailureReason.values()) {
            MoveValidation validation =
                    MoveValidation.failure(reason);

            assertFalse(validation.isValid());
            assertEquals(reason, validation.getFailureReason());
        }
    }

    @Test
    void rejectsNullFailureReason() {
        assertThrows(
                NullPointerException.class,
                () -> MoveValidation.failure(null));
    }

    @Test
    void creatingAnotherValidationDoesNotChangeEarlierResults() {
        MoveValidation success = MoveValidation.success();

        MoveValidation blocked =
                MoveValidation.failure(MoveFailureReason.BLOCKED);

        MoveValidation finished =
                MoveValidation.failure(
                        MoveFailureReason.TOKEN_FINISHED);

        assertTrue(success.isValid());
        assertNull(success.getFailureReason());

        assertFalse(blocked.isValid());
        assertEquals(
                MoveFailureReason.BLOCKED,
                blocked.getFailureReason());

        assertFalse(finished.isValid());
        assertEquals(
                MoveFailureReason.TOKEN_FINISHED,
                finished.getFailureReason());
    }
}