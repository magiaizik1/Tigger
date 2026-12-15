package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import Controller.*;
import Model.*;
import View.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;

/**
 * Shared system-test infrastructure, NOT another test suite.
 * Real movement, turn, event, repository, controller and Swing classes are wired
 * together. Only board input and Random values are controlled by the fixture.
 * Tests enter via GameController.handleDiceRoll (the application input boundary),
 * real BoardView mouse events, and real event-view JButton actions.
 * Offscreen Swing cannot test native windows, visual quality or dice animation.
 */
final class SystemTestSupport {
    private SystemTestSupport() { }

    /** Runs one operation on Swing's EDT and preserves the original assertion. */
    static <T> T edt(Callable<T> task) {
        if (SwingUtilities.isEventDispatchThread()) {
            try { return task.call(); } catch (RuntimeException | Error e) { throw e; }
            catch (Exception e) { throw new RuntimeException(e); }
        }
        AtomicReference<T> answer = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try { answer.set(task.call()); } catch (Throwable t) { failure.set(t); }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); throw new AssertionError(e);
        } catch (InvocationTargetException e) { throw new AssertionError(e.getCause()); }
        if (failure.get() instanceof Error e) throw e;
        if (failure.get() instanceof RuntimeException e) throw e;
        if (failure.get() != null) throw new AssertionError(failure.get());
        return answer.get();
    }

    /** Drains deferred invokeLater work without sleeping or blocking the EDT. */
    static void flushEdt() { for (int i = 0; i < 6; i++) edt(() -> null); }

    /** Lists real child controls; no replacement View is used. */
    static <T extends Component> List<T> components(Container root, Class<T> type) {
        List<T> all = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) all.add(type.cast(c));
            if (c instanceof Container child) all.addAll(components(child, type));
        }
        return all;
    }

    static JButton button(Container root, String text) {
        return components(root, JButton.class).stream()
            .filter(b -> text.equals(b.getText())).findFirst()
            .orElseThrow(() -> new AssertionError("Missing button: " + text + "; present=" + components(root, JButton.class).stream().map(JButton::getText).toList()));
    }

    static BoardPosition pos(Difficulty level, int index) {
        return SystemTestBoards.pos(SystemTestBoards.outer(level), index);
    }

    /** Copies a valid board and swaps two non-fixed square payloads before freezing. */
    static Board swap(Board source, BoardPosition a, BoardPosition b) {
        Map<PlayerColor, BoardPath> homes = new EnumMap<>(PlayerColor.class);
        Map<PlayerColor, BoardPosition> starts = new EnumMap<>(PlayerColor.class);
        List<BoardPath> paths = new ArrayList<>();
        for (BoardPath path : source.getCommonPaths()) {
            List<Square> squares = new ArrayList<>();
            for (Square square : path.getSquares()) {
                BoardPosition at = square.getPosition();
                Square payload = source.getSquare(at.equals(a) ? b : at.equals(b) ? a : at);
                Square copy = new Square(path.getId(), square.getIndex(), payload.getType());
                if (payload.getOwnerColor() != null) copy.setOwnerColor(payload.getOwnerColor());
                if (payload.getQuestionDifficulty() != null)
                    copy.setQuestionDifficulty(payload.getQuestionDifficulty());
                squares.add(copy);
            }
            paths.add(new BoardPath(path.getId(), squares, null));
        }
        for (PlayerColor color : PlayerColor.values()) {
            List<Square> squares = new ArrayList<>();
            for (Square square : source.getHomePath(color).getSquares()) {
                Square copy = new Square(square.getPathId(), square.getIndex(), SquareType.HOME);
                copy.setOwnerColor(color); squares.add(copy);
            }
            homes.put(color, new BoardPath(BoardPath.homeId(color), squares, color));
            starts.put(color, source.getStartPosition(color));
        }
        return new Board(source.getDifficulty(), paths, homes, starts);
    }

    /** A question at outer index 44; a surprise at 49; normal effect destinations. */
    static Board eventBoard(Difficulty gameLevel, Difficulty questionLevel) {
        Board board = SystemTestBoards.create(gameLevel);
        // Swap question payloads to preserve required counts at every level.
        Square desired = board.getCommonPaths().stream().flatMap(p -> p.getSquares().stream())
            .filter(s -> s.getType() == SquareType.QUESTION
                && s.getQuestionDifficulty() == questionLevel).findFirst().orElseThrow();
        board = swap(board, desired.getPosition(), pos(gameLevel, 44));
        return swap(board, pos(gameLevel, 7), pos(gameLevel, 49));
    }

    /** Fails if the system asks for an unexpected random input; never silently repeats. */
    static final class ScriptedRandom extends Random {
        private static final long serialVersionUID = 1L;
        private final Deque<Integer> values = new ArrayDeque<>();
        void add(int... next) { for (int n : next) values.addLast(n); }
        @Override public int nextInt(int bound) {
            assertFalse(values.isEmpty(), "Unexpected random request, bound=" + bound);
            int value = values.removeFirst();
            assertTrue(value >= 0 && value < bound, "Random value outside requested bound");
            return value;
        }
        void assertConsumed() { assertTrue(values.isEmpty(), "Expected random values not consumed"); }
    }

    /** Constructs real setup controls and binds their real controller. */
    static GameSetupView setup(Fixture f, int count, AtomicInteger navigation) {
        return edt(() -> {
            GameSetupView setup = new GameSetupView();
            GameSetupController controller = new GameSetupController(setup, f.controller);
            controller.setOnGameStarted(navigation::incrementAndGet);
            for (JComboBox<?> combo : components(setup, JComboBox.class)) {
                Object first = combo.getItemAt(0);
                if (first instanceof Integer) combo.setSelectedItem(count);
                if (first instanceof Difficulty) combo.setSelectedItem(f.level);
            }
            List<JTextField> names = components(setup, JTextField.class);
            for (int i = 0; i < names.size(); i++) names.get(i).setText("Player " + (i + 1));
            return setup;
        });
    }
    static void startButton(GameSetupView setup) {
        edt(() -> {
            components(setup, JButton.class).stream()
                .filter(b -> b.getText().toUpperCase(Locale.ROOT).contains("START"))
                .findFirst().orElseThrow().doClick(0); return null;
        }); flushEdt();
    }
    static boolean hasVisibleError(GameSetupView setup) {
        return edt(() -> components(setup, JLabel.class).stream()
            .anyMatch(l -> l.isVisible() && l.getForeground().getRed() > 150
                && l.getForeground().getGreen() < 170 && l.getText() != null
                && !l.getText().isBlank()));
    }

    /** One fresh integrated system, with a disposable on-disk TSV question bank. */
    static final class Fixture implements AutoCloseable {
        final ScriptedRandom diceRandom = new ScriptedRandom();
        final ScriptedRandom surpriseRandom = new ScriptedRandom();
        final Path directory;
        final Path bank;
        final List<RuntimeException> errors = new ArrayList<>();
        GameController controller;
        QuestionController events;
        LandingResolver landings;
        GameView view;
        JPanel eventHost;
        GameStatePublisher publisher;
        Board suppliedBoard;
        final Difficulty level;
        int opponentRoll = 3;

        Fixture(Difficulty level) { this(level, SystemTestBoards.create(level)); }
        Fixture(Difficulty level, Board board) {
            this.level = level; this.suppliedBoard = board;
            try {
                directory = Files.createTempDirectory("tigger-system-");
                bank = directory.resolve("questions.tsv");
                writeBank(30, EnumSet.allOf(Difficulty.class));
            } catch (Exception e) { throw new AssertionError(e); }
            edt(() -> {
                RouteResolver routes = new RouteResolver();
                BlockService blocks = new BlockService();
                MovementService movement = new MovementService(routes, blocks, new CaptureService());
                QuestionService questions = new QuestionService(new FileQuestionRepository(bank), new Random(4));
                LandingResolver resolver = new LandingResolver(movement, questions,
                    new SurpriseService(surpriseRandom, movement), routes, blocks);
                landings = resolver;
                // Deterministic board is input, not a substitute for movement rules.
                BoardGenerator generator = new BoardGenerator(new Random(42)) {
                    @Override public Board createBoard(Difficulty ignored) { return suppliedBoard == null ? super.createBoard(ignored) : suppliedBoard; }
                };
                controller = new GameController(new Dice(diceRandom), generator, movement);
                controller.configureIteration2(movement, resolver, questions);
                eventHost = new JPanel(); view = new GameView();
                publisher = new GameStatePublisher();
                publisher.addListener(view.getBoardView()); publisher.addListener(view);
                controller.setStateChangedAction(() -> {
                    if (controller.getGame() != null) publisher.publish(controller.getGame());
                });
                events = new QuestionController(resolver, eventHost, () -> opponentRoll,
                    controller::handleResolutionProduced, controller::handleLandingResolution,
                    controller::handleSpecialSelection,
                    e -> { errors.add(e); controller.handleEventError(e); },
                    controller::abandonGame);
                controller.setQuestionController(events); controller.setGameView(view);
                return null;
            });
        }

        /** Writes only fixture-owned data; never changes the user's question bank. */
        void writeBank(int count, Set<Difficulty> levels) {
            List<Difficulty> ordered = Arrays.stream(Difficulty.values()).filter(levels::contains).toList();
            List<String> lines = new ArrayList<>();
            for (int i = 0; i < count; i++)
                lines.add((i + 1) + "\t" + ordered.get(i % ordered.size())
                    + "\t1\tSystem question " + (i + 1) + "\tA\tB\tC\tD");
            try { Files.write(bank, lines, StandardCharsets.UTF_8); }
            catch (Exception e) { throw new AssertionError(e); }
        }

        void start() { start(2); }
        void start(int count) {
            edt(() -> {
                List<PlayerConfig> players = new ArrayList<>();
                PlayerColor[] colors = {PlayerColor.RED, PlayerColor.BLUE, PlayerColor.GREEN, PlayerColor.YELLOW};
                for (int i = 0; i < count; i++) players.add(new PlayerConfig(colors[i].name(), colors[i]));
                controller.startGame(new GameSettings(players, level)); return null;
            });
            flushEdt();
        }
        Game game() { return edt(controller::getGame); }
        Player red() { return game().getPlayers().get(0); }
        Player blue() { return game().getPlayers().get(1); }
        Token redToken() { return red().getTokens().get(0); }
        Token blueToken() { return blue().getTokens().get(0); }
        TurnPhase phase() { return edt(() -> game().getTurnManager().getPhase()); }
        void arrange(Runnable action) {
            edt(() -> { action.run();
                // Input sanity check only: expected destinations remain explicit in tests.
                for (Player player : game().getPlayers()) {
                    for (Token token : player.getTokens()) {
                        if (!token.isInCastle() && !token.isFinished()) {
                            try { new RouteResolver().stepsToFinish(game().getBoard(), token); }
                            catch (IllegalArgumentException | IllegalStateException invalid) {
                                throw new AssertionError("Invalid fixture placement: " + player.getColor()
                                    + " token " + token.getId() + " at " + token.getPosition(), invalid);
                            }
                        }
                    }
                }
                controller.refreshGameView(); publisher.publish(game()); return null; });
        }
        void common(Token token, int index) { arrange(() -> token.enterCommonPath(pos(level, index))); }
        void home(Token token, int index) {
            arrange(() -> token.enterHomePath(new BoardPosition(BoardPath.homeId(token.getOwner().getColor()), index)));
        }
        void queueRoll(int regular, Integer multiplier) {
            edt(() -> { diceRandom.add(regular - 1); if (multiplier != null) diceRandom.add(multiplier - 1); return null; });
        }
        /** Public application boundary; offscreen native dice animation is not exercised. */
        void roll(int regular, Integer multiplier) {
            queueRoll(regular, multiplier);
            edt(() -> { controller.handleDiceRoll(); return null; }); flushEdt();
        }
        void surprise(int randomValue) { edt(() -> { surpriseRandom.add(randomValue); return null; }); }
        void select(Token token) {
            edt(() -> { clickToken(view.getBoardView(), token.getId()); return null; }); flushEdt();
        }
        /** Reads hit geometry only. No state or callback is overwritten through reflection. */
        @SuppressWarnings("unchecked")
        private static void clickToken(BoardView board, int id) {
            try {
                board.setSize(1100, 1100);
                BufferedImage rendered = new BufferedImage(1100, 1100, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = rendered.createGraphics();
                try { board.paint(graphics); } finally { graphics.dispose(); }
                Field field = BoardView.class.getDeclaredField("tokenHitAreas");
                field.setAccessible(true);
                Shape shape = ((Map<Integer, Shape>) field.get(board)).get(id);
                assertNotNull(shape, "Token must have an actual rendered click target: " + id);
                Rectangle bounds = shape.getBounds();
                board.dispatchEvent(new MouseEvent(board, MouseEvent.MOUSE_CLICKED,
                    System.currentTimeMillis(), 0, (int) bounds.getCenterX(),
                    (int) bounds.getCenterY(), 1, false, MouseEvent.BUTTON1));
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        JButton answerButton(String answer) { return edt(() -> button(eventHost, answer)); }
        void click(String text) {
            edt(() -> { JButton b = button(eventHost, text); assertTrue(b.isEnabled()); b.doClick(0); return null; });
            flushEdt();
        }
        /** Acknowledges real notice/feedback buttons, never answers a question automatically. */
        void acknowledge() {
            for (int n = 0; n < 24; n++) {
                flushEdt();
                boolean clicked = edt(() -> {
                    Optional<JButton> next = components(eventHost, JButton.class).stream()
                        .filter(b -> "Continue".equals(b.getText()) && b.isVisible() && b.isEnabled()).findFirst();
                    next.ifPresent(b -> b.doClick(0)); return next.isPresent();
                });
                if (!clicked) { flushEdt(); return; }
            }
            fail("Test did not settle after 24 UI acknowledgements; inspect event chain");
        }
        boolean hasQuestion() { return edt(() -> !components(eventHost, QuestionView.class).isEmpty()); }
        /** Reads the event notice before Continue dismisses it. */
        String eventText() {
            return edt(() -> {
                List<String> text = new ArrayList<>();
                components(eventHost, JLabel.class).stream().filter(Component::isVisible)
                    .map(JLabel::getText).filter(Objects::nonNull).forEach(text::add);
                components(eventHost, JTextArea.class).stream().filter(Component::isVisible)
                    .map(JTextArea::getText).forEach(text::add);
                return String.join("\n", text);
            });
        }
        List<String> labels() {
            return edt(() -> components(view, JLabel.class).stream().map(JLabel::getText).toList());
        }
        String messages() {
            return edt(() -> components(view, JTextArea.class).stream().map(JTextArea::getText).reduce("", (a,b) -> a+"\n"+b));
        }
        void assertPosition(Token token, int index) { assertEquals(pos(level, index), token.getPosition(), () -> "phase=" + phase() + "; UI=" + messages() + "; errors=" + errors + "; buttons=" + edt(() -> components(eventHost, JButton.class).stream().map(JButton::getText).toList())); }
        void assertRedTurn() {
            assertSame(red(), game().getCurrentPlayer());
            assertTrue(labels().contains(red().getName() + "'s turn")
                    && labels().contains("Color: RED"), "View must agree with model's active player");
        }
        void assertBlueTurn() {
            assertSame(blue(), game().getCurrentPlayer(), () -> "phase=" + phase() + "; UI=" + messages() + "; errors=" + errors);
            assertTrue(labels().contains(blue().getName() + "'s turn")
                    && labels().contains("Color: BLUE"), "View must agree with model's active player");
        }
        void assertHealthy() {
            assertTrue(errors.isEmpty(), () -> "Event UI errors: " + errors);
            edt(() -> { diceRandom.assertConsumed(); surpriseRandom.assertConsumed(); return null; });
        }
        @Override public void close() {
            edt(() -> {
                events.reset(); controller.abandonGame(); controller.setGameView(null);
                view.stopDisplayTimer(); publisher.removeListener(view.getBoardView());
                publisher.removeListener(view); return null;
            }); flushEdt();
            try { Files.deleteIfExists(bank); Files.deleteIfExists(directory); }
            catch (Exception e) { throw new AssertionError(e); }
        }
    }
}
