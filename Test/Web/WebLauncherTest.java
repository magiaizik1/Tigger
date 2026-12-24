package Web;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.net.*;
import static org.junit.jupiter.api.Assertions.*;

class WebLauncherTest {
    @TempDir Path directory;
    @Test void launcherStartsAndStopsInjectedServerOnEphemeralPort() throws Exception {
        try(OnlineServerTest.Fixture fixture=new OnlineServerTest.Fixture(directory);
            WebLauncher launcher=new WebLauncher(fixture.server)){
            URI uri=launcher.start(new InetSocketAddress("127.0.0.1",0));
            assertTrue(uri.getPort()>0);
            assertEquals(uri,fixture.server.baseUri());
            assertTrue(fixture.server.isRunning());
            launcher.stop();
            assertFalse(fixture.server.isRunning());
        }
    }
    @Test void invalidPortIsRejected(){
        assertThrows(IllegalArgumentException.class,()->new WebLauncher(-1));
        assertThrows(IllegalArgumentException.class,()->new WebLauncher(65536));
    }
}
