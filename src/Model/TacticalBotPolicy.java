package Model;

import Model.BonusContracts.*;
import java.util.*;

/**
 * Snapshot-only heuristic strategy. The engine remains the sole authority
 * on legal moves. MEDIUM scores immediate benefits; HARD additionally
 * estimates capture exposure over the possible normal opponent dice results.
 */
public final class TacticalBotPolicy implements BotPolicy {
    private static final long BUDGET_NANOS = 250_000_000L;
    private final BotLevel level;

    public TacticalBotPolicy(BotLevel level) {
        this.level = Objects.requireNonNull(level, "Bot level is required");
        if (level == BotLevel.EASY) throw new IllegalArgumentException("Use EasyBotPolicy for EASY");
    }

    @Override
    public Command choose(GameSnapshot snapshot, PlayerColor bot, Random random) {
        Objects.requireNonNull(random, "Strategy random is required");
        List<Command> legal = BotPolicy.legalCommands(snapshot, bot);
        if (legal.isEmpty()) throw new IllegalStateException("No legal action is available for this bot");
        if (legal.size() == 1) return legal.getFirst();
        // The DTO contains neither true answers nor a verified knowledge model.
        // Answer uniformly instead of pretending that a difficulty label is knowledge.
        if (legal.getFirst().type() == CommandType.ANSWER)
            return legal.get(random.nextInt(legal.size()));

        long deadline = System.nanoTime() + BUDGET_NANOS;
        Analysis board = new Analysis(snapshot);
        List<Command> best = new ArrayList<>();
        double bestScore = Double.NEGATIVE_INFINITY;
        for (Command candidate : legal) {
            if (System.nanoTime() - deadline >= 0) break;
            double value = switch (candidate.type()) {
                case SELECT_TOKEN -> snapshot.legalMoves().stream()
                        .filter(move -> move.tokenId() == candidate.value()).findFirst()
                        .map(move -> evaluate(move, board, deadline)).orElse(Double.NEGATIVE_INFINITY);
                case SELECT_OPPONENT -> board.tokens.stream()
                        .filter(token -> token.owner() == candidate.targetColor() && onCommon(token))
                        .mapToDouble(token -> board.progress(token) + 1).max().orElse(0);
                case SELECT_OPPONENT_TOKEN -> board.tokens.stream()
                        .filter(token -> token.tokenId() == candidate.value())
                        .mapToDouble(board::progress).findFirst().orElse(0);
                default -> 0;
            };
            if (value > bestScore + 1e-9) {
                best.clear();
                bestScore = value;
            }
            if (Math.abs(value - bestScore) < 1e-9) best.add(candidate);
        }
        // Never invent an action when a time budget expires.
        List<Command> choices = best.isEmpty() ? legal : best;
        return choices.size() == 1 ? choices.getFirst() : choices.get(random.nextInt(choices.size()));
    }

    /** Scores a proposed move without mutating the snapshot or model. */
    public double score(MoveDto move, GameSnapshot snapshot) {
        Objects.requireNonNull(move, "Move is required");
        Objects.requireNonNull(snapshot, "Snapshot is required");
        return evaluate(move, new Analysis(snapshot), System.nanoTime() + BUDGET_NANOS);
    }

    private double evaluate(MoveDto move, Analysis board, long deadline) {
        TokenDto token = board.tokens.stream().filter(t -> t.tokenId() == move.tokenId())
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown token"));
        if (move.destinationState() == TokenState.FINISHED) return 150 + move.path().size();
        double value = Math.min(35, 1.7 * move.path().size());
        if (token.state() == TokenState.CASTLE && move.destinationState() != TokenState.CASTLE) value += 25;
        if (move.destinationState() == TokenState.HOME_PATH) return value + 35;
        if (move.destinationState() != TokenState.COMMON_PATH) return value - 30;

        BoardPosition destination = move.destination();
        CellDto cell = board.cells.get(destination);
        List<TokenDto> occupants = board.tokens.stream()
                .filter(t -> t.tokenId() != token.tokenId() && destination.equals(position(t))).toList();
        long own = occupants.stream().filter(t -> t.owner() == token.owner()).count();
        List<TokenDto> opponents = occupants.stream().filter(t -> t.owner() != token.owner()).toList();
        boolean protectedCell = isProtected(cell);
        boolean capture = !protectedCell && opponents.size() == 1;
        if (capture) value += 65 + Math.min(20, board.progress(opponents.getFirst()) * .25);
        if (own > 0) value += 18; // forming a double block is useful
        if (protectedCell) value += 15;

        if (!protectedCell && own == 0) {
            // Simulated occupancy after the candidate move, including the captured
            // token's removal. No rules or RNG state in Game are changed.
            Map<BoardPosition, EnumMap<PlayerColor, Integer>> occupied = new HashMap<>();
            for (TokenDto other : board.tokens) {
                if (other.tokenId() == token.tokenId()
                        || (capture && other.tokenId() == opponents.getFirst().tokenId())) continue;
                BoardPosition p = position(other);
                if (p != null) increment(occupied, p, other.owner());
            }
            increment(occupied, destination, token.owner());
            double chance = board.threat(destination, token.owner(), capture ? opponents.getFirst().tokenId() : -1,
                    occupied, level, deadline);
            value -= (level == BotLevel.HARD ? 105 : 55) * chance;
        }
        return value;
    }

    private static void increment(Map<BoardPosition, EnumMap<PlayerColor, Integer>> occupancy,
                                  BoardPosition position, PlayerColor owner) {
        occupancy.computeIfAbsent(position, p -> new EnumMap<>(PlayerColor.class)).merge(owner, 1, Integer::sum);
    }

    private static boolean onCommon(TokenDto t) { return t.state() == TokenState.COMMON_PATH; }
    private static BoardPosition position(TokenDto t) {
        return t.pathId() == null ? null : new BoardPosition(t.pathId(), t.index());
    }
    private static boolean isProtected(CellDto cell) {
        return cell != null && switch (cell.type()) {
            case START, SAFE, SURPRISE, HOME -> true;
            default -> false;
        };
    }

    private static final class Analysis {
        private final Map<BoardPosition, CellDto> cells = new HashMap<>();
        private final Map<String, Integer> lengths = new HashMap<>();
        private final EnumMap<PlayerColor, Map<String, BoardPosition>> arrows = new EnumMap<>(PlayerColor.class);
        private final List<TokenDto> tokens;
        private final Difficulty difficulty;

        private Analysis(GameSnapshot state) {
            tokens = state.tokens();
            difficulty = state.difficulty();
            for (CellDto cell : state.cells()) {
                BoardPosition p = new BoardPosition(cell.pathId(), cell.index());
                cells.put(p, cell);
                lengths.merge(cell.pathId(), cell.index() + 1, Math::max);
                if (cell.type() == SquareType.ARROW && cell.owner() != null) {
                    arrows.computeIfAbsent(cell.owner(), c -> new HashMap<>()).put(cell.pathId(), p);
                }
            }
        }

        private double progress(TokenDto token) {
            if (token.state() == TokenState.FINISHED) return 200;
            if (token.state() == TokenState.HOME_PATH) return 130 + token.index();
            if (!onCommon(token)) return 0;
            // Progress within a ring is measured from the owner's start/entry,
            // not from the arbitrary shared path index zero.
            String path = token.pathId();
            int length = lengths.getOrDefault(path, 0);
            int start = cells.values().stream().filter(cell -> cell.pathId().equals(path)
                    && cell.type() == SquareType.START && cell.owner() == token.owner())
                    .mapToInt(CellDto::index).findFirst().orElseGet(() -> {
                        BoardPosition arrow = arrows.getOrDefault(token.owner(), Map.of()).get(path);
                        return arrow == null || length == 0 ? 0 : (arrow.squareIndex() + 1) % length;
                    });
            int progress = length == 0 ? token.index() : Math.floorMod(token.index() - start, length);
            int ring = path.equals(BoardPath.COMMON_52) ? 80 : path.equals(BoardPath.COMMON_64) ? 40 : 0;
            return ring + progress;
        }

        private double threat(BoardPosition target, PlayerColor owner, int captured,
                              Map<BoardPosition, EnumMap<PlayerColor, Integer>> occupied,
                              BotLevel policy, long deadline) {
            int multipliers = policy == BotLevel.MEDIUM || difficulty == Difficulty.EASY ? 1
                    : difficulty == Difficulty.MEDIUM ? 3 : 6;
            double safeProbability = 1;
            for (PlayerColor enemy : PlayerColor.values()) {
                if (enemy == owner) continue;
                List<TokenDto> enemyTokens = tokens.stream().filter(t -> t.owner() == enemy
                        && onCommon(t) && t.tokenId() != captured).toList();
                if (enemyTokens.isEmpty()) continue;
                int hits = 0;
                for (int face = 1; face <= 6; face++) {
                    for (int mult = 1; mult <= multipliers; mult++) {
                        if (System.nanoTime() - deadline >= 0) return 1 - safeProbability;
                        int distance = multipliers == 1 ? face : face * (mult - 1);
                        if (distance > 0 && enemyTokens.stream()
                                .anyMatch(t -> reaches(t, target, distance, occupied))) hits++;
                    }
                }
                safeProbability *= 1.0 - hits / (6.0 * multipliers);
            }
            return 1 - safeProbability;
        }

        private boolean reaches(TokenDto enemy, BoardPosition target, int distance,
                                Map<BoardPosition, EnumMap<PlayerColor, Integer>> occupied) {
            BoardPosition p = position(enemy);
            for (int n = 0; n < distance; n++) {
                p = next(p, enemy.owner());
                if (p == null || p.pathId().startsWith("HOME_")) return false;
                Map<PlayerColor, Integer> counts = occupied.get(p);
                if (counts != null && counts.entrySet().stream()
                        .anyMatch(e -> e.getKey() != enemy.owner() && e.getValue() >= 2)) return false;
            }
            return target.equals(p);
        }

        // Read-only route projection for risk estimation; legality of chosen
        // commands still comes exclusively from the engine's legal moves.
        private BoardPosition next(BoardPosition p, PlayerColor color) {
            CellDto cell = cells.get(p);
            Integer length = lengths.get(p.pathId());
            if (cell == null || length == null) return null;
            if (cell.type() == SquareType.ARROW && cell.owner() == color) {
                String inner = switch (p.pathId()) {
                    case BoardPath.COMMON_72 -> BoardPath.COMMON_64;
                    case BoardPath.COMMON_64 -> BoardPath.COMMON_52;
                    default -> null;
                };
                if (inner == null) return null; // entering home cannot capture a common token
                BoardPosition arrow = arrows.getOrDefault(color, Map.of()).get(inner);
                Integer innerLength = lengths.get(inner);
                return arrow == null || innerLength == null ? null
                        : new BoardPosition(inner, (arrow.squareIndex() + 1) % innerLength);
            }
            BoardPosition next = new BoardPosition(p.pathId(), (p.squareIndex() + 1) % length);
            return cells.containsKey(next) ? next : null;
        }
    }
}
