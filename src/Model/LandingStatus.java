package Model;

/**
 * Tells the caller how to proceed after processing a landing.
 */
public enum LandingStatus {
    NO_EVENT,
    WAITING_FOR_INPUT,
    CONTINUE_CHAIN,
    CHAIN_COMPLETED
}