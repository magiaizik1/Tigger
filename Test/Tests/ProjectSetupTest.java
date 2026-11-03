package Tests;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import org.junit.jupiter.api.Test;
import app.Main;

class ProjectSetupTest {

    @Test
    void mainRunsWithoutException() {
        assertDoesNotThrow(() -> Main.main(new String[0]));
    }
}