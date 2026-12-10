package Tests;

import Model.*;
import java.util.*;
import java.time.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.swing.SwingUtilities;
import java.awt.Container;
import java.awt.Component;
import javax.swing.JButton;

final class OfriTestSupport {
    private OfriTestSupport() {}
    static final String TEST_PASSWORD = "test-only-password";
    static AdminAuthService auth() throws Exception {
        byte[] salt = new byte[16];
        Arrays.fill(salt, (byte) 17);
        int iterations = 600_000;
        PBEKeySpec spec = new PBEKeySpec(TEST_PASSWORD.toCharArray(), salt, iterations, 256);
        try {
            return new AdminAuthService(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded(), salt, iterations);
        } finally { spec.clearPassword(); }
    }
    static Question question(int id) {
        return new Question(id, "Question " + id, List.of("A","B","C","D"), 1, Difficulty.EASY);
    }
    static GameResult result() {
        return new GameResult(UUID.randomUUID(), Difficulty.MEDIUM,
                Instant.parse("2026-12-07T10:00:00Z"), List.of("Alice","Bob"), Duration.ofSeconds(75));
    }
    static final class MemoryRepository implements QuestionRepository {
        volatile List<Question> data = List.of(question(1), question(2));
        volatile int reads, writes;
        volatile boolean failSave;
        @Override public List<Question> loadAll() { reads++; return data; }
        @Override public void saveAll(List<Question> questions) {
            if (failSave) throw new StorageException("test storage failure");
            data = List.copyOf(questions); writes++;
        }
    }
    static <T> T edt(Callable<T> action) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) return action.call();
        FutureTask<T> task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
    static void edt(Runnable action) throws Exception { edt(() -> { action.run(); return null; }); }
    static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        while (!edt(condition::getAsBoolean)) {
            if (System.nanoTime() >= end) throw new AssertionError("Timed out waiting for Swing worker");
            Thread.sleep(10);
        }
    }
    static <T extends Component> T find(Container root, Class<T> type,
                                        java.util.function.Predicate<T> match) {
        for (Component c : root.getComponents()) {
            if (type.isInstance(c) && match.test(type.cast(c))) return type.cast(c);
            if (c instanceof Container nested) {
                T result = find(nested, type, match);
                if (result != null) return result;
            }
        }
        return null;
    }
    static JButton button(Container root, String text) {
        JButton button = find(root, JButton.class, b -> text.equals(b.getText()));
        if (button == null) throw new AssertionError("Missing button: " + text);
        return button;
    }
}
