package Web;

import Model.BonusContracts.PlayerKind;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Issues opaque bearer credentials; only SHA-256 hashes are stored by rooms. */
public final class RoomAuthenticator {
    private static final int TOKEN_BYTES = 32;
    private static final int TOKEN_LENGTH = 43;
    private static final int MAX_KEYS = 4096;
    private static final int ATTEMPTS = 8;
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SecureRandom random;
    private final Clock clock;
    private final Map<String, Attempts> failures = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, Attempts> joins = new LinkedHashMap<>(16, .75f, true);

    public RoomAuthenticator(SecureRandom random, Clock clock) {
        this.random = Objects.requireNonNull(random);
        this.clock = Objects.requireNonNull(clock);
    }

    public String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    public String hash(String token) {
        if (!wellFormed(token)) throw new IllegalArgumentException("Invalid credential format.");
        return HexFormat.of().formatHex(digest(token));
    }

    /**
     * Resolves identity solely through the seat credential, including disconnected
     * humans who reconnect. No color or profile ID from a request is trusted.
     */
    public UUID requireRoomMember(OnlineRoom room, String token) {
        Objects.requireNonNull(room);
        Map<UUID,String> humans = new LinkedHashMap<>();
        for (OnlineRoom.Seat seat : room.seats())
            if (seat.player().kind() == PlayerKind.HUMAN) humans.put(seat.profileId(), seat.tokenHash());
        return requireRoomMember(room.code(), humans, token);
    }

    UUID requireRoomMember(String code, Map<UUID,String> humanHashes, String token) {
        boolean valid = wellFormed(token);
        byte[] candidate = valid ? digest(token) : new byte[TOKEN_BYTES];
        UUID match = null;
        int matches = 0;
        // Compare every human seat, even after a match, so the comparison does
        // not terminate at a particular seat or credential prefix.
        for (var seat : humanHashes.entrySet()) {
            byte[] expected = HexFormat.of().parseHex(seat.getValue());
            boolean equal = MessageDigest.isEqual(expected, candidate);
            if (valid && equal) {
                match = seat.getKey();
                matches++;
            }
        }
        if (matches == 1) return match;

        // Rate-limit failures without locking legitimate members out of their
        // room: the HTTP layer can map RateLimitException to 429.
        count(failures, code);
        throw new SecurityException("Invalid room credential.");
    }

    /**
     * Called before attempting a join. The caller supplies the server-observed
     * client identity (not an arbitrary client-provided header).
     */
    public void checkJoinAttempt(String clientKey) {
        if (clientKey == null || clientKey.isBlank() || clientKey.length() > 256)
            throw new IllegalArgumentException("Invalid client identity.");
        count(joins, clientKey);
    }

    private synchronized void count(Map<String, Attempts> buckets, String key) {
        Instant now = clock.instant();
        Attempts previous = buckets.get(key);
        if (previous == null || now.isBefore(previous.start())
                || !now.isBefore(previous.start().plus(WINDOW))) {
            buckets.put(key, new Attempts(now, 1));
        } else {
            if (previous.count() >= ATTEMPTS) throw new RateLimitException();
            buckets.put(key, new Attempts(previous.start(), previous.count() + 1));
        }
        if (buckets.size() > MAX_KEYS) buckets.remove(buckets.keySet().iterator().next());
    }

    private static boolean wellFormed(String token) {
        if (token == null || token.length() != TOKEN_LENGTH) return false;
        try {
            byte[] decoded = DECODER.decode(token);
            return decoded.length == TOKEN_BYTES && ENCODER.encodeToString(decoded).equals(token);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable.", impossible);
        }
    }

    private record Attempts(Instant start, int count) {}

    public static final class RateLimitException extends SecurityException {
        private static final long serialVersionUID = 1L;
        private RateLimitException() { super("Too many attempts. Try again later."); }
    }
}
