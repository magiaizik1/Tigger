package Model.Bonus;

/** Stable course topic names shared by SQLite, TSV files and the network protocol. */
public enum TopicId {
    REQUIREMENTS,
    LIFECYCLE_AGILE,
    REVIEWS,
    MODELING_ARCHITECTURE,
    DESIGN_PATTERNS,
    UI_DESIGN,
    WHITE_BLACK_TESTING,
    TESTING_LIFECYCLE,
    SOFTWARE_EVOLUTION,

    /** Reserved for questions read from a legacy bank without topic metadata. */
    UNCLASSIFIED
}
