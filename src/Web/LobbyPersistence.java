package Web;

import Model.Difficulty;
import Model.PlayerColor;
import Model.BonusContracts.*;
import Model.TopicId;
import Web.OnlineRoomService.LobbySpec;
import Model.StorageException;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Atomic private waiting-room manifests. Bearers are never stored in plaintext. */
final class LobbyPersistence {
    private final Path dir;
    private static final int FORMAT = 0x54474c31;
    LobbyPersistence(Path dir) { this.dir = dir.toAbsolutePath().normalize(); }
    private Path file(String code) {
        if (!code.matches("[A-Z0-9]{6,8}")) throw new IllegalArgumentException("Invalid room code.");
        return dir.resolve(code + ".lobby");
    }
    synchronized boolean exists(String code) {
        try { Files.readAttributes(file(code), java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); return true; }
        catch (NoSuchFileException missing) { return false; }
        catch (IOException e) { throw new StorageException("Cannot check waiting room.", e); }
    }
    void save(OnlineRoom room) {
        synchronized (room) {
            var state = room.lobbyState();
            synchronized (this) {
                Path temp = null;
                try {
                    Files.createDirectories(dir);
                    temp = Files.createTempFile(dir, ".lobby-", ".tmp");
                    try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                        out.writeInt(FORMAT); out.writeUTF(room.code()); out.writeUTF(room.ownerProfile().toString());
                        out.writeLong(state.version()); out.writeUTF(state.activity().toString()); out.writeBoolean(state.reserved());
                        out.writeUTF(state.lobby().difficulty().name()); out.writeInt(state.lobby().seatCount());
                        out.writeInt(state.seats().size());
                        for (var seat : state.seats()) {
                            var p = seat.player();
                            out.writeUTF(p.profileId().toString()); out.writeUTF(p.name()); out.writeUTF(p.color().name());
                            out.writeUTF(p.kind().name()); out.writeUTF(p.botLevel() == null ? "" : p.botLevel().name());
                            out.writeUTF(p.avatarId()); out.writeUTF(p.tokenStyle()); out.writeInt(p.preferredTopics().size());
                            for (var topic : p.preferredTopics()) out.writeUTF(topic.name());
                            out.writeUTF(seat.tokenHash() == null ? "" : seat.tokenHash());
                        }
                    }
                    try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) { channel.force(true); }
                    Files.move(temp, file(room.code()), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException e) { throw new StorageException("Could not save waiting room.", e); }
                finally { if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException ignored) {} }
            }
        }
    }
    synchronized void delete(String code) {
        try { Files.deleteIfExists(file(code)); }
        catch (IOException e) { throw new StorageException("Could not delete waiting room.", e); }
    }
    synchronized Optional<OnlineRoom> load(String code) {
        try { return Optional.of(read(file(code))); }
        catch (NoSuchFileException missing) { return Optional.empty(); }
        catch (IOException | RuntimeException invalid) { throw new StorageException("Could not restore waiting room.", invalid); }
    }
    synchronized List<OnlineRoom> loadAll() {
        List<OnlineRoom> rooms = new ArrayList<>();
        try {
            Files.createDirectories(dir);
            try (var files = Files.newDirectoryStream(dir, "*.lobby")) {
                for (Path path : files) {
                    try { rooms.add(read(path)); }
                    catch (IOException | RuntimeException invalid) {
                        System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Skipped invalid waiting room manifest.");
                    }
                }
            }
        } catch (IOException e) { throw new StorageException("Could not load waiting rooms.", e); }
        return rooms;
    }
    private OnlineRoom read(Path path) throws IOException {
        var attrs = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile() || attrs.size() > 65536) throw new IOException("Invalid waiting room.");
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readInt() != FORMAT) throw new IOException("Invalid format.");
            String code = in.readUTF();
            if (!file(code).equals(path)) throw new IOException("Room code mismatch.");
            UUID owner = UUID.fromString(in.readUTF());
            long version = in.readLong(); Instant activity = Instant.parse(in.readUTF()); boolean reserved = in.readBoolean();
            Difficulty difficulty = Difficulty.valueOf(in.readUTF()); int capacity = in.readInt(), count = in.readInt();
            if (count < 1 || count > 4) throw new IOException("Invalid seats.");
            List<PlayerSpec> bots = new ArrayList<>();
            List<OnlineRoom.Seat> humans = new ArrayList<>();
            Set<UUID> ids = new HashSet<>();
            Set<PlayerColor> colors = EnumSet.noneOf(PlayerColor.class);
            Set<String> hashes = new HashSet<>();
            for (int i=0; i<count; i++) {
                UUID id=UUID.fromString(in.readUTF()); String name=in.readUTF(); PlayerColor color=PlayerColor.valueOf(in.readUTF());
                PlayerKind kind=PlayerKind.valueOf(in.readUTF()); String level=in.readUTF();
                String avatar=in.readUTF(), style=in.readUTF(); int topics=in.readInt();
                if (topics < 0 || topics > 3 || !ids.add(id) || !colors.add(color)) throw new IOException("Invalid seat.");
                List<TopicId> preferred=new ArrayList<>();
                for(int j=0;j<topics;j++) preferred.add(TopicId.valueOf(in.readUTF()));
                PlayerSpec player=new PlayerSpec(id,name,color,kind,level.isEmpty()?null:BotLevel.valueOf(level),preferred,avatar,style);
                String hash=in.readUTF();
                if (kind==PlayerKind.BOT) {
                    if(!hash.isEmpty()) throw new IOException("Invalid bot credential.");
                    bots.add(player);
                } else {
                    if (!hashes.add(hash)) throw new IOException("Duplicate credential hash.");
                    humans.add(new OnlineRoom.Seat(id,player,hash,false,activity));
                }
            }
            if(in.read()!=-1) throw new IOException("Trailing data.");
            return OnlineRoom.restoreLobby(code, owner, new LobbySpec(difficulty,capacity,bots),humans,version,activity,reserved);
        }
    }
}
