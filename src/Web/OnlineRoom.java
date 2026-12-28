package Web;

import Model.BonusContracts.*;
import Model.GameEngine;
import Model.PlayerColor;
import Web.OnlineRoomService.LobbySpec;
import Web.OnlineRoomService.RoomSnapshot;

import java.time.Instant;
import java.util.*;

/** One isolated room. Mutations, engine dispatch and snapshots are serialized on this room. */
public final class OnlineRoom {
    private static final int EVENT_LIMIT = 256;
    private final String code;
    private final UUID ownerProfile;
    private LobbySpec lobby;
    private GameEngine engine;
    private final Map<UUID, Seat> seats = new LinkedHashMap<>();
    private final Set<UUID> ready = new HashSet<>();
    private final Set<UUID> pauseVotes = new HashSet<>();
    private final Deque<GameEvent> recentEvents = new ArrayDeque<>();
    private long roomVersion;
    private Instant lastActivity;
    private String notice;
    private boolean reservedOwner;

    synchronized boolean reservedOwner() { return reservedOwner; }
    synchronized void reserveOwner() { reservedOwner = true; }

    record LobbyState(LobbySpec lobby, List<Seat> seats, Set<UUID> ready, long version, Instant activity, boolean reserved) {}
    synchronized LobbyState lobbyState() {
        requireLobby();
        return new LobbyState(lobby, List.copyOf(seats.values()), Set.copyOf(ready), roomVersion, lastActivity, reservedOwner);
    }
    synchronized void restoreLobbyState(LobbyState state) {
        engine = null; lobby = state.lobby(); seats.clear();
        state.seats().forEach(seat -> seats.put(seat.profileId(), seat));
        ready.clear(); ready.addAll(state.ready()); pauseVotes.clear();
        roomVersion = state.version(); lastActivity = state.activity(); reservedOwner = state.reserved();
    }

    static OnlineRoom restoreLobby(String code, UUID owner, LobbySpec spec, List<Seat> humans, long version, Instant activity, boolean reserved) {
        Seat host = humans.stream().filter(s -> owner.equals(s.profileId())).findFirst().orElseThrow();
        OnlineRoom room = new OnlineRoom(code, host.player(), spec, host.tokenHash(), activity);
        for (Seat human : humans) if (!owner.equals(human.profileId())) room.addHuman(human.player(), human.tokenHash(), activity);
        for (Seat human : humans) room.setConnected(human.profileId(), false, activity);
        if (version < 0) throw new IllegalArgumentException("Invalid saved version.");
        room.roomVersion = Math.incrementExact(version);
        room.reservedOwner = reserved;
        return room;
    }

    /** Only a hash of a human seat credential is kept; bots have no credential. */
    public record Seat(UUID profileId, PlayerSpec player, String tokenHash,
                       boolean connected, Instant lastSeen) {
        public Seat {
            Objects.requireNonNull(profileId);
            Objects.requireNonNull(player);
            Objects.requireNonNull(lastSeen);
            if (!profileId.equals(player.profileId())) throw new IllegalArgumentException("Seat identity mismatch.");
            if (player.kind() == PlayerKind.HUMAN) {
                if (tokenHash == null || !tokenHash.matches("[0-9a-f]{64}"))
                    throw new IllegalArgumentException("A human seat requires a credential hash.");
            } else if (tokenHash != null || !connected) {
                throw new IllegalArgumentException("Bots do not have client credentials.");
            }
        }
    }

    OnlineRoom(String code, PlayerSpec owner, LobbySpec lobby, String ownerHash, Instant now) {
        this.code = Objects.requireNonNull(code);
        if (!code.matches("[A-Z0-9]{6,8}")) throw new IllegalArgumentException("Invalid room code.");
        Objects.requireNonNull(owner);
        if (owner.kind() != PlayerKind.HUMAN) throw new IllegalArgumentException("The owner must be human.");
        this.ownerProfile = owner.profileId();
        this.lobby = Objects.requireNonNull(lobby);
        this.lastActivity = Objects.requireNonNull(now);
        addHuman(owner, ownerHash, now);
        replaceBots(lobby, now);
    }

    /** Restore an authenticated, already-started room without issuing new credentials. */
    static OnlineRoom restore(String code, UUID owner, LobbySpec lobby, GameEngine engine,
                              Map<UUID, String> hashes, Set<UUID> readyProfiles, Set<UUID> votes,
                              long savedVersion, Instant activity) {
        Objects.requireNonNull(engine);
        SessionSpec spec = engine.spec();
        PlayerSpec host = spec.players().stream()
                .filter(p -> p.profileId().equals(owner) && p.kind() == PlayerKind.HUMAN)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Invalid saved owner."));
        Set<UUID> humans = new HashSet<>();
        for (PlayerSpec player : spec.players()) if (player.kind() == PlayerKind.HUMAN) humans.add(player.profileId());
        Set<PlayerSpec> bots = new HashSet<>(spec.players().stream().filter(p -> p.kind() == PlayerKind.BOT).toList());
        if (spec.mode() != GameMode.ONLINE || spec.difficulty() != lobby.difficulty()
                || spec.players().size() != lobby.seatCount() || !bots.equals(new HashSet<>(lobby.bots()))
                || !humans.equals(hashes.keySet()) || !humans.containsAll(readyProfiles)
                || !humans.containsAll(votes) || new HashSet<>(hashes.values()).size() != hashes.size()
                || savedVersion < 0) throw new IllegalArgumentException("Invalid saved room.");
        OnlineRoom room = new OnlineRoom(code, host, lobby, hashes.get(owner), activity);
        room.seats.clear();
        for (PlayerSpec player : spec.players()) {
            boolean bot = player.kind() == PlayerKind.BOT;
            room.seats.put(player.profileId(), new Seat(player.profileId(), player,
                    hashes.get(player.profileId()), bot, activity));
        }
        room.ready.addAll(readyProfiles);
        room.pauseVotes.addAll(votes);
        room.engine = engine;
        room.roomVersion = Math.incrementExact(savedVersion);
        return room;
    }

    public String code() { return code; }
    public UUID ownerProfile() { return ownerProfile; }
    public synchronized boolean isMember(UUID id) { return seats.containsKey(id); }
    public boolean isOwner(UUID id) { return ownerProfile.equals(id); }
    public synchronized boolean started() { return engine != null; }
    public synchronized long roomVersion() { return roomVersion; }
    public synchronized Instant lastActivity() { return lastActivity; }
    synchronized LobbySpec lobby() { return lobby; }
    synchronized GameEngine engine() { return engine; }
    synchronized List<Seat> seats() { return List.copyOf(seats.values()); }
    synchronized Set<UUID> readyProfiles() { return Set.copyOf(ready); }
    synchronized Set<UUID> pauseProfiles() { return Set.copyOf(pauseVotes); }

    synchronized void addHuman(PlayerSpec player, String tokenHash, Instant now) {
        requireLobby();
        Objects.requireNonNull(player);
        Objects.requireNonNull(now);
        if (player.kind() != PlayerKind.HUMAN) throw new IllegalArgumentException("Only humans can join.");
        if (seats.size() >= lobby.seatCount()) throw new IllegalStateException("Room is full.");
        if (seats.containsKey(player.profileId()) || seats.values().stream().anyMatch(s -> s.player().color() == player.color()))
            throw new IllegalArgumentException("This profile or color already has a seat.");
        if (seats.values().stream().anyMatch(s -> s.tokenHash() != null && s.tokenHash().equals(tokenHash)))
            throw new IllegalArgumentException("Seat credential already exists.");
        Seat seat = new Seat(player.profileId(), player, tokenHash, true, now);
        seats.put(player.profileId(), seat);
        changed(now);
    }

    /** Claim the initially reserved owner seat through an authenticated match participant.
     * Only the service may call this one-time operation, before a room starts. */
    synchronized void claimReservedOwner(PlayerSpec player, String tokenHash, Instant now) {
        requireLobby();
        Seat reserved = human(ownerProfile);
        if (!ownerProfile.equals(player.profileId()) || reserved.connected()
                || player.color() != reserved.player().color())
            throw new SecurityException("Reserved match owner required.");
        if (seats.values().stream().anyMatch(seat -> tokenHash.equals(seat.tokenHash())))
            throw new IllegalArgumentException("Seat credential already exists.");
        Seat claimed = new Seat(player.profileId(), player, tokenHash, true, now);
        seats.put(ownerProfile, claimed);
        reservedOwner = false;
        ready.remove(ownerProfile);
        changed(now);
    }

    synchronized void updateLobby(UUID actor, LobbySpec updated, Instant now) {
        requireOwner(actor);
        requireLobby();
        Objects.requireNonNull(updated);
        Objects.requireNonNull(now);
        // Validate the entire candidate before changing a seat or the lobby.
        List<Seat> humans = humanSeats();
        validateBots(updated, humans);
        replaceBots(updated, now);
        lobby = updated;
        ready.clear();
        changed(now);
    }

    private void replaceBots(LobbySpec candidate, Instant now) {
        List<Seat> humans = humanSeats();
        validateBots(candidate, humans);
        seats.values().removeIf(s -> s.player().kind() == PlayerKind.BOT);
        for (PlayerSpec bot : candidate.bots()) {
            seats.put(bot.profileId(), new Seat(bot.profileId(), bot, null, true, now));
        }
    }

    private static void validateBots(LobbySpec candidate, List<Seat> humans) {
        if (candidate.seatCount() < 2 || candidate.seatCount() > 4
                || humans.size() + candidate.bots().size() > candidate.seatCount())
            throw new IllegalArgumentException("Invalid number of seats.");
        Set<UUID> ids = new HashSet<>();
        Set<PlayerColor> colors = EnumSet.noneOf(PlayerColor.class);
        for (Seat human : humans) {
            ids.add(human.profileId());
            colors.add(human.player().color());
        }
        for (PlayerSpec bot : candidate.bots()) {
            if (bot.kind() != PlayerKind.BOT || !ids.add(bot.profileId()) || !colors.add(bot.color()))
                throw new IllegalArgumentException("Each bot needs a unique profile and color.");
        }
    }

    synchronized void setReady(UUID actor, boolean value, Instant now) {
        requireLobby();
        Seat seat = human(actor);
        if (!seat.connected()) throw new IllegalStateException("Seat is disconnected.");
        boolean modified = value ? ready.add(actor) : ready.remove(actor);
        if (modified) changed(now);
    }

    synchronized SessionSpec sessionSpecForStart(UUID actor) {
        requireOwner(actor);
        requireLobby();
        if (seats.size() != lobby.seatCount() || humanSeats().stream()
                .anyMatch(s -> !s.connected() || !ready.contains(s.profileId())))
            throw new IllegalStateException("All seats must be filled and humans ready.");
        return new SessionSpec(GameMode.ONLINE, lobby.difficulty(),
                seats.values().stream().map(Seat::player).toList());
    }

    /** Invoke within the room monitor after factory creation and before accepting commands. */
    synchronized void start(UUID actor, GameEngine created, Instant now) {
        SessionSpec expected = sessionSpecForStart(actor);
        Objects.requireNonNull(created);
        Objects.requireNonNull(now);
        if (!expected.equals(created.spec())) throw new IllegalArgumentException("Engine does not match the room.");
        engine = created;
        pauseVotes.clear();
        changed(now);
    }

    synchronized void setConnected(UUID actor, boolean connected, Instant now) {
        Seat seat = human(actor);
        Objects.requireNonNull(now);
        seats.put(actor, new Seat(actor, seat.player(), seat.tokenHash(), connected, now));
        if (!connected && engine == null) ready.remove(actor);
        if (seat.connected() != connected) changed(now);
        else lastActivity = now;
    }

    synchronized void leaveLobby(UUID actor, Instant now) {
        requireLobby();
        human(actor);
        if (isOwner(actor)) throw new IllegalStateException("The room owner must close the lobby.");
        seats.remove(actor);
        ready.remove(actor);
        pauseVotes.remove(actor);
        changed(now);
    }

    synchronized void setPauseVote(UUID actor, boolean value, Instant now) {
        if (!started()) throw new IllegalStateException("Game has not started.");
        if (!human(actor).connected()) throw new IllegalStateException("Seat is disconnected.");
        boolean modified = value ? pauseVotes.add(actor) : pauseVotes.remove(actor);
        if (modified) changed(now);
    }

    synchronized boolean allHumansVotedPause() {
        return humanSeats().stream().allMatch(s -> pauseVotes.contains(s.profileId()));
    }

    synchronized boolean allHumansVotedResume() {
        return pauseVotes.isEmpty() && humanSeats().stream().allMatch(Seat::connected);
    }

    // Engine listeners call this on committed results only; duplicate command replies
    // and rejected commands do not create another room event.
    synchronized void acceptEngineResult(Result result, Instant now) {
        Objects.requireNonNull(result);
        Objects.requireNonNull(now);
        if (!result.accepted()) return;
        Set<UUID> known = new HashSet<>();
        recentEvents.forEach(e -> known.add(e.eventId()));
        boolean modified = false;
        for (GameEvent event : result.events()) {
            if (!known.add(event.eventId())) continue;
            recentEvents.addLast(event);
            modified = true;
            if (recentEvents.size() > EVENT_LIMIT) recentEvents.removeFirst();
        }
        if (modified) changed(now);
    }

    synchronized void setNotice(String value, Instant now) {
        if (!Objects.equals(notice, value)) {
            notice = value;
            changed(now);
        }
    }

    public synchronized RoomSnapshot snapshotFor(UUID profileId) {
        return snapshotFor(profileId, false);
    }

    synchronized RoomSnapshot snapshotFor(UUID profileId, boolean lobbyLocked) {
        human(profileId);
        List<PlayerSpec> players = seats.values().stream().map(Seat::player).toList();
        Set<PlayerColor> connected = EnumSet.noneOf(PlayerColor.class);
        Set<PlayerColor> readyColors = EnumSet.noneOf(PlayerColor.class);
        Set<PlayerColor> voteColors = EnumSet.noneOf(PlayerColor.class);
        for (Seat seat : seats.values()) {
            PlayerColor color = seat.player().color();
            if (seat.player().kind() == PlayerKind.HUMAN) {
                if (seat.connected()) connected.add(color);
                if (ready.contains(seat.profileId())) readyColors.add(color);
            }
            if (pauseVotes.contains(seat.profileId())) voteColors.add(color);
        }
        return new RoomSnapshot(code, roomVersion, started(), lobby, List.copyOf(players),
                Set.copyOf(connected), Set.copyOf(readyColors), Set.copyOf(voteColors),
                seats.get(ownerProfile).player().color(), engine == null ? null : engine.snapshot(),
                List.copyOf(recentEvents), notice, lobbyLocked);
    }

    private List<Seat> humanSeats() {
        return seats.values().stream().filter(s -> s.player().kind() == PlayerKind.HUMAN).toList();
    }

    private Seat human(UUID id) {
        Seat seat = seats.get(id);
        if (seat == null || seat.player().kind() != PlayerKind.HUMAN)
            throw new SecurityException("Room membership required.");
        return seat;
    }

    private void requireOwner(UUID id) {
        if (!isOwner(id)) throw new SecurityException("Room owner required.");
    }

    private void requireLobby() {
        if (started()) throw new IllegalStateException("Game already started.");
    }

    private void changed(Instant now) {
        lastActivity = Objects.requireNonNull(now);
        roomVersion = Math.incrementExact(roomVersion);
    }
}
