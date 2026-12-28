package Web;

import Controller.BotTurnRunner;
import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Authorizes online actions and delegates gameplay to the shared engine. */
public final class OnlineRoomService implements AutoCloseable {
    public record LobbySpec(Difficulty difficulty, int seatCount, List<PlayerSpec> bots) {
        public LobbySpec {
            Objects.requireNonNull(difficulty);
            bots = List.copyOf(bots);
            if (seatCount < 2 || seatCount > 4 || bots.size() >= seatCount
                    || bots.stream().anyMatch(p -> p.kind() != PlayerKind.BOT)
                    || bots.stream().map(PlayerSpec::color).distinct().count() != bots.size()
                    || bots.stream().map(PlayerSpec::profileId).distinct().count() != bots.size())
                throw new IllegalArgumentException("Invalid lobby.");
        }
    }
    public record JoinReceipt(String code, String token, PlayerColor color, UUID profileId, RoomSnapshot room) {
        @Override public String toString() { return "JoinReceipt[code=" + code + ", color=" + color + ", token=REDACTED]"; }
    }
    public record RoomSnapshot(String code, long roomVersion, boolean started, LobbySpec lobby,
                               List<PlayerSpec> players, Set<PlayerColor> connected, Set<PlayerColor> ready,
                               Set<PlayerColor> pauseVotes, PlayerColor owner, GameSnapshot game,
                               List<GameEvent> recentEvents, String notice, boolean lobbyLocked) {
        public RoomSnapshot {
            Objects.requireNonNull(code); Objects.requireNonNull(lobby); Objects.requireNonNull(owner);
            if (roomVersion < 0 || started != (game != null)) throw new IllegalArgumentException("Invalid room snapshot.");
            players = List.copyOf(players); connected = Set.copyOf(connected); ready = Set.copyOf(ready);
            pauseVotes = Set.copyOf(pauseVotes); recentEvents = List.copyOf(recentEvents);
        }
        /** Existing ordinary-room callers need not supply tournament metadata. */
        public RoomSnapshot(String code, long roomVersion, boolean started, LobbySpec lobby,
                            List<PlayerSpec> players, Set<PlayerColor> connected, Set<PlayerColor> ready,
                            Set<PlayerColor> pauseVotes, PlayerColor owner, GameSnapshot game,
                            List<GameEvent> recentEvents, String notice) {
            this(code, roomVersion, started, lobby, players, connected, ready, pauseVotes, owner,
                    game, recentEvents, notice, false);
        }
    }
    private record MatchBinding(UUID tournamentId, UUID matchId) {}
    // Keep the same adapter instance for attach and detach: the coordinator
    // tracks sessions by identity, not by the engine's game ID alone.
    record EngineSession(GameEngine engine) implements SessionEventCoordinator.Session {
        EngineSession { Objects.requireNonNull(engine); }
        @Override public boolean live() { return engine.live(); }
        @Override public GameJournal journal() { return engine.journal(); }
        @Override public Optional<Question> answeredQuestion(UUID eventId) {
            return engine.answeredQuestion(eventId);
        }
        @Override public Optional<GameResult> finalResult() { return engine.finalResult(); }
        @Override public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        @Override public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }
    private record Running(GameEngine engine, EngineSession session,
                           BotTurnRunner runner, Consumer<Result> listener) {}

    private final RoomRegistry registry;
    private final EngineFactory factory;
    private final RoomAuthenticator auth;
    private final SessionEventCoordinator coordinator;
    private final TournamentService tournaments;
    private final RoomPersistence persistence;
    private final SavedGameRepository checkpoints;
    private final Clock clock;
    private final ScheduledExecutorService botExecutor = Executors.newScheduledThreadPool(2, task -> {
        Thread thread = new Thread(task, "tigger-online-bot"); thread.setDaemon(true); return thread;
    });
    private final Map<OnlineRoom, Running> running = new ConcurrentHashMap<>();
    private final Map<OnlineRoom, MatchBinding> matches = new ConcurrentHashMap<>();
    private final Set<OnlineRoom> reservedOwners = ConcurrentHashMap.newKeySet();
    // The web coordinator is dedicated to this service. Its observer records
    // only registered room instances and never acquires a room/engine lock.
    private record StorageObservation(OnlineRoom room, SessionEventCoordinator.Update update) {}
    private final Map<UUID, StorageObservation> observations = new ConcurrentHashMap<>();
    private final Map<OnlineRoom, SaveStatusDto> saveFailures = new ConcurrentHashMap<>();
    private final Consumer<SessionEventCoordinator.Update> storageListener = this::observeStorage;
    private volatile RoomEventStream stream;
    private volatile boolean closed;

    /** Publish waiting-room changes atomically before acknowledging them. */
    private void lobbyChange(OnlineRoom room, Runnable change) {
        if (!registry.durable()) { change.run(); return; }
        var before = room.lobbyState();
        try { change.run(); registry.saveLobby(room); }
        catch (RuntimeException failure) { room.restoreLobbyState(before); throw failure; }
    }

    public OnlineRoomService(RoomRegistry registry, EngineFactory factory, RoomAuthenticator auth,
                             SessionEventCoordinator coordinator, TournamentService tournaments,
                             RoomPersistence persistence) {
        this(registry, factory, auth, coordinator, tournaments, persistence, null, Clock.systemUTC());
    }

    /** The checkpoint repository must be the one owned by the shared coordinator. */
    public OnlineRoomService(RoomRegistry registry, EngineFactory factory, RoomAuthenticator auth,
                             SessionEventCoordinator coordinator, TournamentService tournaments,
                             RoomPersistence persistence, SavedGameRepository checkpoints) {
        this(registry, factory, auth, coordinator, tournaments, persistence,
                Objects.requireNonNull(checkpoints), Clock.systemUTC());
    }

    OnlineRoomService(RoomRegistry registry, EngineFactory factory, RoomAuthenticator auth,
                      SessionEventCoordinator coordinator, TournamentService tournaments,
                      RoomPersistence persistence, Clock clock) {
        this(registry, factory, auth, coordinator, tournaments, persistence, null, clock);
    }

    private OnlineRoomService(RoomRegistry registry, EngineFactory factory, RoomAuthenticator auth,
                              SessionEventCoordinator coordinator, TournamentService tournaments,
                              RoomPersistence persistence, SavedGameRepository checkpoints, Clock clock) {
        this.registry = Objects.requireNonNull(registry); this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth); this.coordinator = Objects.requireNonNull(coordinator);
        this.tournaments = Objects.requireNonNull(tournaments); this.persistence = Objects.requireNonNull(persistence);
        this.clock = Objects.requireNonNull(clock);
        this.checkpoints = checkpoints;
        if (checkpoints != null) persistence.useCheckpoints(checkpoints);
        coordinator.addStatusListener(storageListener);
        botExecutor.scheduleWithFixedDelay(this::checkPresence, 10, 10, TimeUnit.SECONDS);
    }

    public synchronized void setEventStream(RoomEventStream stream) {
        if (closed) throw new IllegalStateException("Room service closed.");
        if (this.stream != null) throw new IllegalStateException("Stream already configured.");
        this.stream = Objects.requireNonNull(stream);
    }

    public synchronized JoinReceipt createRoom(LobbySpec lobby, PlayerSpec owner) {
        if (closed) throw new IllegalStateException("Room service closed.");
        String token = auth.newToken();
        RoomSnapshot[] initial = new RoomSnapshot[1];
        OnlineRoom room = registry.create(owner, lobby, auth.hash(token),
                candidate -> initial[0] = candidate.snapshotFor(owner.profileId()));
        return new JoinReceipt(room.code(), token, owner.color(), owner.profileId(), initial[0]);
    }

    public JoinReceipt join(String code, PlayerSpec player) {
        OnlineRoom room = room(code);
        synchronized (room) {
            present(room);
            MatchBinding binding = matches.get(room);
            if (binding != null) {
                if (!tournaments.authorizeMatch(binding.tournamentId(), binding.matchId(), player.profileId()))
                    throw new SecurityException("Match membership required.");
                UUID joiningId = player.profileId();
                player = tournaments.matchSpec(binding.tournamentId(), binding.matchId(), GameMode.ONLINE)
                        .players().stream().filter(p -> p.profileId().equals(joiningId)).findFirst()
                        .orElseThrow(() -> new SecurityException("Match membership required."));
            }
            String token = auth.newToken();
            if (binding != null && room.isOwner(player.profileId()) && reservedOwners.contains(room)) {
                PlayerSpec joining = player;
                lobbyChange(room, () -> room.claimReservedOwner(joining, auth.hash(token), now()));
                reservedOwners.remove(room);
            } else {
                PlayerSpec joining = player;
                lobbyChange(room, () -> room.addHuman(joining, auth.hash(token), now()));
            }
            changed(room);
            return new JoinReceipt(room.code(), token, player.color(), player.profileId(), snapshotFor(room, player.profileId()));
        }
    }

    public RoomSnapshot get(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            return snapshotFor(room, id);
        }
    }

    public UUID profileId(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) { return member(room, token); }
    }

    public RoomSnapshot setReady(String code, String token, boolean ready) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            lobbyChange(room, () -> room.setReady(id, ready, now())); changed(room);
            return snapshotFor(room, id);
        }
    }

    public RoomSnapshot updateLobby(String code, String token, LobbySpec lobby) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            if (matches.containsKey(room)) throw new IllegalStateException("Tournament lobby is fixed.");
            lobbyChange(room, () -> room.updateLobby(id, lobby, now())); changed(room);
            return snapshotFor(room, id);
        }
    }

    public RoomSnapshot start(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            SessionSpec spec = room.sessionSpecForStart(id);
            GameEngine engine = factory.create(spec);
            MatchBinding binding = matches.get(room);
            if (registry.durable()) {
                var before = room.lobbyState();
                room.start(id, engine, now());
                try {
                    persistence.save(room);
                    if (binding != null) tournaments.bindGame(binding.tournamentId(), binding.matchId(), engine.snapshot().gameId());
                } catch (RuntimeException failure) {
                    room.restoreLobbyState(before);
                    // A failed tournament binding must not leave a started room on disk.
                    try { persistence.delete(room.code()); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                    throw failure;
                }
                // The started manifest takes precedence even if deleting the old lobby fails.
                try { registry.deleteLobby(room.code()); } catch (RuntimeException cleanup) {
                    System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Old waiting-room file retained.");
                }
            } else {
                if (binding != null) tournaments.bindGame(binding.tournamentId(), binding.matchId(), engine.snapshot().gameId());
                room.start(id, engine, now());
            }
            attach(room);
            changed(room);
            return snapshotFor(room, id);
        }
    }

    public Result dispatch(String code, String token, Command command) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameEngine engine = engine(room);
            PlayerColor color = seat(room, id).player().color();
            Objects.requireNonNull(command);
            if (!seat(room, id).connected() || command.actor() != color
                    || EnumSet.of(CommandType.PAUSE, CommandType.RESUME, CommandType.ABANDON).contains(command.type()))
                return new Result(false, "UNAUTHORIZED", "Command is not permitted for this seat.", engine.snapshot(), List.of());
            return engine.dispatch(command);
        }
    }

    public RoomSnapshot votePause(String code, String token, boolean pause) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameEngine engine = engine(room);
            if (terminal(engine.snapshot())) return snapshotFor(room, id);
            boolean previous = room.pauseProfiles().contains(id);
            room.setPauseVote(id, pause, now());
            try {
                if (pause && room.allHumansVotedPause() && !engine.snapshot().paused()) system(engine, CommandType.PAUSE);
                if (!pause && room.allHumansVotedResume() && engine.snapshot().paused()) system(engine, CommandType.RESUME);
            } catch (RuntimeException failure) {
                room.setPauseVote(id, previous, now());
                changed(room);
                throw failure;
            }
            changed(room);
            return snapshotFor(room, id);
        }
    }

    public RoomSnapshot reconnect(String code, String token) {
        // A live room may expire between lookup and acquiring its monitor.
        // Retry lookup/recovery, which authenticates the original credential.
        for (int attempt = 0; attempt < 3; attempt++) {
            OnlineRoom room;
            synchronized (this) {
                if (closed) throw new IllegalStateException("Room service closed.");
                room = registry.recover(code, token, auth, restored -> {
                    if (!restored.started()) restoreLobbyMatchBinding(restored);
                });
            }
            synchronized (room) {
                if (!registry.contains(room)) continue;
                UUID id = member(room, token);
                if (room.started()) room.setConnected(id, true, now());
                else {
                    restoreLobbyMatchBinding(room);
                    lobbyChange(room, () -> room.setConnected(id, true, now()));
                }
                if (room.started()) {
                    restoreMatchBinding(room);
                    attach(room);
                    GameEngine engine = engine(room);
                    if (!terminal(engine.snapshot()) && engine.snapshot().paused() && room.allHumansVotedResume())
                        system(engine, CommandType.RESUME);
                }
                changed(room);
                return snapshotFor(room, id);
            }
        }
        throw new IllegalStateException("Room changed during reconnection; retry.");
    }

    /** Started match bindings survive archival in the tournament repository. */
    private synchronized void restoreMatchBinding(OnlineRoom room) {
        if (closed) throw new IllegalStateException("Room service closed.");
        if (matches.containsKey(room)) return;
        UUID gameId = engine(room).snapshot().gameId();
        for (var tournament : tournaments.list()) {
            for (var match : tournament.matches()) {
                if (room.code().equals(match.roomCode()) && registry.durable() && match.gameId() == null && !match.finished()
                        && tournaments.matchSpec(tournament.tournamentId(), match.matchId(), GameMode.ONLINE).equals(engine(room).spec())) {
                    // Recovery after a crash between initial room save and tournament binding.
                    tournaments.bindGame(tournament.tournamentId(), match.matchId(), gameId);
                    matches.put(room, new MatchBinding(tournament.tournamentId(), match.matchId()));
                    return;
                }
                if (room.code().equals(match.roomCode()) && gameId.equals(match.gameId())) {
                    matches.put(room, new MatchBinding(tournament.tournamentId(), match.matchId()));
                    return;
                }
            }
        }
    }

    public void leave(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            if (!room.started()) {
                if (room.isOwner(id)) {
                    // Delete the durable waiting-room manifest and remove the live
                    // room before releasing its tournament reservation. If deletion
                    // fails, both the live restriction and DB binding must remain.
                    registry.remove(room.code());
                    releaseClosedLobbyBinding(room);
                }
                else lobbyChange(room, () -> room.leaveLobby(id, now()));
            } else {
                GameEngine engine = engine(room);
                // Commit the disconnect only once the engine has accepted the pause.
                // A rejected pause leaves the connected seat intact for a safe retry.
                if (!terminal(engine.snapshot()) && !engine.snapshot().paused())
                    system(engine, CommandType.PAUSE);
                room.setConnected(id, false, now());
            }
            changed(room);
        }
    }

    public RoomSnapshot save(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameSnapshot requested = engine(room).snapshot();
            trackStorage(room, requested.gameId());
            saveFailures.remove(room);
            long savedVersion;
            try {
                savedVersion = persistence.save(room);
            } catch (RuntimeException failure) {
                recordSaveFailure(room, requested);
                throw failure;
            }
            GameSnapshot state = engine(room).snapshot();
            if (state.version() != savedVersion)
                throw new IllegalStateException("The game advanced during save; retry the current version.");
            if (state.phase() == TurnPhase.GAME_FINISHED && !state.abandoned()) {
                try {
                    GameJournal journal = persistence.committedJournal(room.code(), state.gameId(), savedVersion);
                    if (!completionConfirmed(journal)) {
                        // Import the committed journal without advancing its effect watermark.
                        checkpoints.save(journal);
                        coordinator.retryPending(state.gameId());
                        coordinator.recoverPending();
                    }
                } catch (RuntimeException failure) {
                    recordSaveFailure(room, state);
                    throw failure;
                }
            }
            RoomSnapshot current = snapshotFor(room, id);
            if (current.game().version() != savedVersion)
                throw new IllegalStateException("The game advanced during save; retry the current version.");
            if (!current.game().saveStatus().confirmedFor(state.gameId(), savedVersion))
                throw new IllegalStateException("Game completion is not yet confirmed; retry save.");
            return current;
        }
    }

    private void recordSaveFailure(OnlineRoom room, GameSnapshot state) {
        saveFailures.put(room, new SaveStatusDto(state.gameId(), state.version(), SaveState.ERROR));
        changed(room);
    }

    private void trackStorage(OnlineRoom room, UUID gameId) {
        observations.compute(gameId, (id, previous) -> previous != null && previous.room() == room
                ? previous : new StorageObservation(room, null));
    }

    private void observeStorage(SessionEventCoordinator.Update update) {
        if (closed) return;
        StorageObservation observed = observations.computeIfPresent(update.gameId(), (id, previous) -> {
            if (previous.update() != null && previous.update().version() > update.version()) return previous;
            return new StorageObservation(previous.room(), update);
        });
        if (observed != null) changed(observed.room());
    }

    /** Completion is evidence from durable storage, not from phase or a queued callback. */
    private SaveStatusDto saveStatus(OnlineRoom room, GameSnapshot game) {
        SaveState state = SaveState.PENDING;
        SaveStatusDto failure = saveFailures.get(room);
        if (failure != null && !failure.matches(game.gameId(), game.version())) {
            saveFailures.remove(room, failure);
            failure = null;
        }
        try {
            var committed = persistence.findCommittedJournal(room.code(), game.gameId(), game.version());
            if (committed.isPresent()) {
                GameJournal saved = committed.get();
                GameJournal live = engine(room).journal().copyThrough(Math.toIntExact(game.version()));
                if (!RoomPersistence.sameHistory(saved, live))
                    return new SaveStatusDto(game.gameId(), game.version(), SaveState.ERROR);
                if (checkpoints != null) {
                    var durable = checkpoints.load(game.gameId());
                    if (durable.isPresent() && !RoomPersistence.isHistoryPrefix(durable.get(), saved))
                        return new SaveStatusDto(game.gameId(), game.version(), SaveState.ERROR);
                }
                if (game.phase() != TurnPhase.GAME_FINISHED || game.abandoned()
                        || completionConfirmed(saved)) {
                    return new SaveStatusDto(game.gameId(), game.version(), SaveState.SUCCESS);
                }
            }
            var observed = observations.get(game.gameId());
            if (failure != null || observed != null && observed.room() == room
                    && observed.update() != null && observed.update().version() <= game.version()
                    && observed.update().status() == SessionEventCoordinator.Status.FAILED) {
                state = SaveState.ERROR;
            }
        } catch (RuntimeException storageFailure) {
            state = SaveState.ERROR;
        }
        return new SaveStatusDto(game.gameId(), game.version(), state);
    }

    private RoomSnapshot snapshotFor(OnlineRoom room, UUID id) {
        RoomSnapshot raw = room.snapshotFor(id, matches.containsKey(room));
        if (raw.game() == null) return raw;
        GameSnapshot game = raw.game();
        trackStorage(room, game.gameId());
        SaveStatusDto status = saveStatus(room, game);
        // Room notice doubles as a versioned publication of a storage transition.
        // A same-game-version transition must wake version-based long polling.
        String notice = switch (status.state()) {
            case PENDING -> "Current game version is not yet confirmed saved.";
            case ERROR -> "Save not confirmed. Retry save.";
            case SUCCESS -> "Current game version saved.";
        };
        long before = room.roomVersion();
        room.setNotice(notice, now());
        if (room.roomVersion() != before) changed(room);
        return new RoomSnapshot(raw.code(), room.roomVersion(), raw.started(), raw.lobby(), raw.players(),
                raw.connected(), raw.ready(), raw.pauseVotes(), raw.owner(),
                game.withSaveStatus(status), raw.recentEvents(), notice, raw.lobbyLocked());
    }

    /** A bounded replay response; index 0 is the initial frame. */
    public record ReplayPage(UUID gameId, long version, int index, int frameCount,
                             List<GameSnapshot> frames) {
        public ReplayPage {
            Objects.requireNonNull(gameId);
            frames = List.copyOf(frames);
            if (version < 0 || frameCount < 1 || version != frameCount - 1L
                    || index < 0 || index >= frameCount || frames.size() != 1
                    || !gameId.equals(frames.getFirst().gameId()) || frames.getFirst().version() != index)
                throw new IllegalArgumentException("Invalid replay page.");
        }
    }

    public ReplayPage replay(String code, String token, int index, ReplayService replays) {
        OnlineRoom room = room(code);
        GameJournal journal;
        GameSnapshot finalState;
        synchronized (room) {
            present(room);
            // Unlike member(), a read-only replay does not refresh presence.
            auth.requireRoomMember(room, token);
            finalState = engine(room).snapshot();
            if (finalState.phase() != TurnPhase.GAME_FINISHED || finalState.abandoned())
                throw new IllegalStateException("Only completed games can be replayed.");
            if (index < 0 || index > finalState.version())
                throw new IllegalArgumentException("Invalid replay position.");
            journal = persistence.committedJournal(room.code(), finalState.gameId(), finalState.version());
            if (!journal.isFinished() || !RoomPersistence.sameHistory(journal,
                    engine(room).journal().copyThrough(Math.toIntExact(finalState.version())))
                    || !completionConfirmed(journal))
                throw new IllegalStateException("Confirmed completed save required.");
        }
        // Reconstruction outside the room monitor never dispatches to the live engine.
        GameSnapshot frame = replays.frame(journal, index);
        return new ReplayPage(finalState.gameId(), finalState.version(), index,
                Math.addExact(journal.entries().size(), 1), List.of(frame));
    }

    private boolean completionConfirmed(GameJournal journal) {
        // Older callers can still save active rooms, but must never assume
        // final effects succeeded without the coordinator's durable evidence.
        if (checkpoints == null)
            throw new IllegalStateException("Completion checkpoint repository is not configured.");
        return checkpoints.load(journal.gameId()).filter(checkpoint ->
                checkpoint.isFinished() && RoomPersistence.sameHistory(checkpoint, journal)
                        && checkpoint.effectsConfirmedThrough() == journal.entries().size()).isPresent();
    }

    public Optional<Question> answeredQuestion(String code, String token, UUID eventId) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameEngine engine = engine(room);
            PlayerColor color = seat(room, id).player().color();
            return engine.event(eventId).filter(event -> event.kind() == EventKind.ANSWERED
                    && event.actor() == color && event.answer() != null)
                    .flatMap(event -> engine.answeredQuestion(eventId));
        }
    }

    public synchronized JoinReceipt createMatchRoom(UUID tournamentId, UUID matchId, UUID host) {
        if (closed) throw new IllegalStateException("Room service closed.");
        var tournament = tournaments.get(tournamentId);
        if (!Objects.equals(tournament.hostProfileId(), host))
            throw new SecurityException("Tournament host required.");
        SessionSpec spec = tournaments.matchSpec(tournamentId, matchId, GameMode.ONLINE);
        PlayerSpec owner = spec.players().stream().filter(p -> p.profileId().equals(host)).findFirst()
                .orElseGet(() -> spec.players().getFirst());
        boolean hostPlays = owner.profileId().equals(host);
        String token = auth.newToken();
        RoomSnapshot[] initial = new RoomSnapshot[1];
        OnlineRoom room = registry.create(owner, new LobbySpec(spec.difficulty(), 2, List.of()),
                auth.hash(token), candidate -> {
                    if (!hostPlays) { candidate.setConnected(owner.profileId(), false, now()); candidate.reserveOwner(); }
                    initial[0] = candidate.snapshotFor(owner.profileId(), true);
                }, candidate -> {
                    tournaments.bindOnlineRoom(tournamentId, matchId, candidate.code());
                    matches.put(candidate, new MatchBinding(tournamentId, matchId));
                    if (!hostPlays) reservedOwners.add(candidate);
                });
        // Only a participating host receives a seat bearer.
        return new JoinReceipt(room.code(), hostPlays ? token : null,
                hostPlays ? owner.color() : null, host, initial[0]);
    }

    public synchronized void restoreSavedRooms() {
        if (closed) throw new IllegalStateException("Room service closed.");
        // Import committed terminal manifests before scheduling recovery.
        // Capacity-limited restoration and live engine attachment are not
        // prerequisites for finishing the effects of a completed game.
        if (checkpoints != null) persistence.recoverTerminalCheckpoints(checkpoints);
        registry.restoreSavedRooms();
        for (OnlineRoom room : registry.roomsSnapshot()) {
            if (room.started()) {
                // Publish the same tournament metadata on GET/poll before the first reconnect.
                restoreMatchBinding(room);
                trackStorage(room, engine(room).snapshot().gameId());
            } else if (registry.durable()) {
                restoreLobbyMatchBinding(room);
            }
        }
        releaseMissingTournamentLobbies();
        coordinator.recoverPending();
    }

    private void restoreLobbyMatchBinding(OnlineRoom room) {
        if (!registry.durable() || matches.containsKey(room)) return;
        for (var tournament : tournaments.list()) for (var match : tournament.matches()) {
            if (room.code().equals(match.roomCode()) && match.gameId() == null && !match.finished()) {
                matches.put(room, new MatchBinding(tournament.tournamentId(), match.matchId()));
                if (room.reservedOwner()) reservedOwners.add(room);
                return;
            }
        }
    }

    /**
     * Called under the room monitor only after removal from the registry.
     * If the tournament transaction fails, retain its in-memory binding so the
     * presence sweep can retry; after a restart the durable tournament row
     * is reconciled by releaseMissingTournamentLobbies. Never reopen the room.
     */
    private void releaseClosedLobbyBinding(OnlineRoom room) {
        if (registry.contains(room) || room.started()) return;
        MatchBinding binding = matches.get(room);
        if (binding != null) {
            try {
                tournaments.unbindOnlineRoom(binding.tournamentId(), binding.matchId(), room.code());
            } catch (RuntimeException failure) {
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                        "Closed tournament room reservation release deferred; will retry.");
                return;
            }
        }
        matches.remove(room);
        reservedOwners.remove(room);
    }

    private void releaseMissingTournamentLobbies() {
        for (var tournament : tournaments.list()) {
            if (tournament.mode() != GameMode.ONLINE
                    || tournament.status() != ExtraContracts.TournamentStatus.IN_PROGRESS) continue;
            var match = tournaments.nextMatch(tournament.tournamentId()).orElse(null);
            if (match == null || match.finished() || match.gameId() != null || match.roomCode() == null) continue;
            String code = match.roomCode();
            // A capacity-limited restore can leave a valid room on disk. Read failures
            // must propagate, never count as proof that a reservation can be removed.
            if (registry.find(code).isPresent() || persistence.hasSavedCode(code) || registry.hasSavedLobby(code)) continue;
            tournaments.unbindOnlineRoom(tournament.tournamentId(), match.matchId(), code);
        }
    }

    public void checkJoinAttempt(String clientKey) { auth.checkJoinAttempt(clientKey); }
    private void checkPresence() {
        if (closed) return;
        try {
            Instant now = now();
            for (OnlineRoom room : registry.roomsSnapshot()) {
                synchronized (room) {
                    if (closed || !registry.contains(room)) continue;
                    List<OnlineRoom.Seat> expired = room.seats().stream()
                            .filter(seat -> seat.player().kind() == PlayerKind.HUMAN && seat.connected()
                                    && seat.lastSeen().isBefore(now.minusSeconds(60))).toList();
                    if (!expired.isEmpty()) {
                        try {
                            if (room.started() && !terminal(room.engine().snapshot()) && !room.engine().snapshot().paused())
                                system(room.engine(), CommandType.PAUSE);
                            if (room.started()) expired.forEach(seat -> room.setConnected(seat.profileId(), false, now));
                            else lobbyChange(room, () -> expired.forEach(seat -> room.setConnected(seat.profileId(), false, now)));
                            changed(room);
                        } catch (RuntimeException failure) {
                            // Do not consume the timeout if a competing command prevented pausing.
                            // The next presence check retries this room independently.
                            System.getLogger(OnlineRoomService.class.getName()).log(System.Logger.Level.WARNING,
                                    "Room disconnect deferred until pause succeeds.");
                        }
                    }
                }
            }
            registry.expireEmptyRooms(java.time.Duration.ofMinutes(15));
            for (OnlineRoom room : List.copyOf(matches.keySet())) {
                synchronized (room) {
                    if (!registry.contains(room)) {
                        // Serialize with explicit leave so the same reservation
                        // cannot be released twice by concurrent cleanup paths.
                        if (!room.started()) releaseClosedLobbyBinding(room);
                        else { matches.remove(room); reservedOwners.remove(room); }
                    }
                }
            }
            observations.entrySet().removeIf(entry -> !registry.contains(entry.getValue().room()));
            saveFailures.keySet().removeIf(room -> !registry.contains(room));
            for (OnlineRoom room : List.copyOf(running.keySet())) {
                if (!registry.contains(room)) detach(room);
            }
        } catch (RuntimeException failure) {
            System.getLogger(OnlineRoomService.class.getName()).log(System.Logger.Level.WARNING,
                    "Room presence check could not complete.");
        }
    }

    private synchronized void attach(OnlineRoom room) {
        if (closed) throw new IllegalStateException("Room service closed.");
        GameEngine engine = engine(room);
        present(room);
        // The registry may recover the same saved game before the presence
        // sweep removes its old runner. Detach that exact instance first.
        for (OnlineRoom prior : List.copyOf(running.keySet())) {
            if (prior != room && prior.code().equals(room.code())) detach(prior);
        }
        trackStorage(room, engine.snapshot().gameId());
        if (terminal(engine.snapshot()) || running.containsKey(room)) return;
        EngineSession session = new EngineSession(engine);
        BotTurnRunner runner = new BotTurnRunner(botExecutor, Map.of(BotLevel.EASY, new EasyBotPolicy(),
                BotLevel.MEDIUM, new TacticalBotPolicy(BotLevel.MEDIUM),
                BotLevel.HARD, new TacticalBotPolicy(BotLevel.HARD)), new Random());
        Consumer<Result> listener = result -> {
            synchronized (room) {
                if (closed || !registry.contains(room) || !running.containsKey(room)) return;
                room.acceptEngineResult(result, now());
                changed(room);
                if (terminal(result.snapshot())) detach(room);
                else runner.onResult(result);
            }
        };
        running.put(room, new Running(engine, session, runner, listener));
        try {
            coordinator.attach(session);
            engine.addListener(listener);
            runner.start(engine);
        } catch (RuntimeException failure) {
            try { detach(room); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private synchronized void detach(OnlineRoom room) {
        Running value = running.remove(room);
        if (value == null) return;
        try { value.runner().stop(); }
        finally {
            try { value.engine().removeListener(value.listener()); }
            finally { coordinator.detach(value.session()); }
        }
    }

    private static void system(GameEngine engine, CommandType action) {
        GameSnapshot snapshot = engine.snapshot();
        Result result = engine.dispatch(new Command(UUID.randomUUID(), snapshot.version(), null, action, null, null));
        if (!result.accepted()) throw new IllegalStateException("Could not change the pause state.");
    }

    private OnlineRoom room(String code) {
        if (closed) throw new IllegalStateException("Room service closed.");
        return registry.find(code).orElseThrow(() -> new NoSuchElementException("Room not found.")); }
    private void present(OnlineRoom room) {
        if (closed) throw new IllegalStateException("Room service closed.");
        if (!registry.contains(room)) throw new NoSuchElementException("Room not found.");
    }
    private UUID member(OnlineRoom room, String token) {
        present(room);
        UUID id = auth.requireRoomMember(room, token);
        if (seat(room,id).connected()) room.setConnected(id,true,now());
        return id;
    }
    private static GameEngine engine(OnlineRoom room) {
        GameEngine engine = room.engine();
        if (engine == null) throw new IllegalStateException("Game has not started.");
        return engine;
    }
    private static OnlineRoom.Seat seat(OnlineRoom room, UUID profileId) {
        return room.seats().stream().filter(s -> s.profileId().equals(profileId)).findFirst().orElseThrow(SecurityException::new);
    }
    private static boolean terminal(GameSnapshot game) { return game.abandoned() || game.phase() == TurnPhase.GAME_FINISHED; }
    private void changed(OnlineRoom room) { RoomEventStream value = stream; if (value != null) value.notifyChange(room.code()); }
    private Instant now() { return clock.instant(); }

    @Override public void close() {
        List<OnlineRoom> rooms;
        synchronized (this) {
            if (closed) return;
            closed = true;
            rooms = List.copyOf(running.keySet());
        }
        RuntimeException failure = null;
        try {
            for (OnlineRoom room : rooms) {
                try { detach(room); }
                catch (RuntimeException cleanup) {
                    if (failure == null) failure = cleanup;
                    else failure.addSuppressed(cleanup);
                }
            }
            if (registry.durable()) {
                // Flush current room manifests after the runners have stopped.
                for (OnlineRoom room : registry.roomsSnapshot()) {
                    synchronized (room) {
                        try {
                            if (room.started() && !room.engine().snapshot().abandoned()) persistence.save(room);
                            else if (!room.started()) registry.saveLobby(room);
                        } catch (RuntimeException cleanup) {
                            if (failure == null) failure = cleanup; else failure.addSuppressed(cleanup);
                        }
                    }
                }
            }
        } finally {
            coordinator.removeStatusListener(storageListener);
            observations.clear();
            saveFailures.clear();
            matches.clear();
            reservedOwners.clear();
            botExecutor.shutdownNow();
        }
        if (failure != null) throw failure;
    }
}
