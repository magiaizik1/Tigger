package Controller;

import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

import Model.Board;
import Model.BoardGenerator;
import Model.Dice;
import Model.DiceRollResult;
import Model.Game;
import Model.GameSettings;
import Model.LandingResolution;
import Model.LandingResolver;
import Model.LandingStatus;
import Model.Move;
import Model.MoveAvailability;
import Model.MoveResult;
import Model.MovementService;
import Model.PendingEvent;
import Model.PendingEventType;
import Model.PendingEventPhase;
import Model.Difficulty;
import Model.Player;
import Model.PlayerConfig;
import Model.QuestionService;
import Model.Token;
import Model.TurnManager;
import Model.TurnOutcome;
import Model.TurnPhase;
import View.GameView;
import View.QuestionView;

/**
 * Coordinates game setup and user actions without implementing game rules.
 *
 * Iteration 1 public API is retained. Iteration 2 delegates movement,
 * landing events, questions and turn decisions to their Model services.
 *
 * All interactions with Swing views must occur on the EDT.
 */
public final class GameController {

    private final Dice dice;
    private final BoardGenerator boardGenerator;
    private final MoveAvailability moveAvailability;

    // Optional until the Iteration 2 services are integrated in Main.
    private MovementService movementService;
    private LandingResolver landingResolver;
    private QuestionService questionService;
    private QuestionView questionView;
    private Consumer<PendingEvent> pendingEventAction;
    private Runnable stateChangedAction;

    private final HierarchyListener visibilityListener =
            this::handleViewVisibilityChange;

    private Game game;
    private GameView gameView;
    private boolean processingAction;
    private PendingEvent activePendingEvent;
    private QuestionController questionController;
    private boolean eventChainActive;
    private LandingResolution lastProducedResolution;
    private LandingResolution lastAcknowledgedResolution;

    // The selection callback is bound to the game, roll and event that enabled it.
    private Game boundSelectionGame;
    private DiceRollResult boundSelectionRoll;
    private PendingEvent boundSelectionEvent;

    /** The event UI owns feedback and schedules chain continuation. */
    public void setQuestionController(QuestionController controller) {
        requireViewThread();
        if (game != null) {
            throw new IllegalStateException("Attach event controller before starting a game");
        }
        this.questionController = Objects.requireNonNull(controller);
    }

    /**
     * Called as soon as a resolver operation has produced a result, before
     * notices or answer feedback are acknowledged. The same result can arrive
     * from present() and from the event UI; publish it only once.
     */
    public void handleResolutionProduced(LandingResolution resolution) {
        requireViewThread();
        if (!isCurrentResolution(resolution) || resolution == lastProducedResolution) {
            return;
        }
0⋮⋮⋮⋮