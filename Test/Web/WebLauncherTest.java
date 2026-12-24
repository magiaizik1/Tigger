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
            launcher.stop();
            assertThrows(IllegalStateException.class, () -> launcher.start(new InetSocketAddress("127.0.0.1", 0)));
        }
    }
    @Test void invalidPortIsRejected(){
        assertThrows(IllegalArgumentException.class,()->new WebLauncher(-1));
        assertThrows(IllegalArgumentException.class,()->new WebLauncher(65536));
    }
    @Test void rejectsPublicAndWildcardBindAddresses() {
        try(WebLauncher launcher=new WebLauncher(0)){
            assertThrows(IllegalArgumentException.class,()->launcher.start(new InetSocketAddress("0.0.0.0",0)));
            assertThrows(IllegalArgumentException.class,()->launcher.start(new InetSocketAddress("8.8.8.8",0)));
        }
    }
    @Test void occupiedPortDoesNotLeaveInjectedServerRunning() throws Exception {
        try(ServerSocket occupied=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            OnlineServerTest.Fixture fixture=new OnlineServerTest.Fixture(directory);
            WebLauncher launcher=new WebLauncher(fixture.server)){
            assertThrows(IllegalStateException.class,()->launcher.start(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(),occupied.getLocalPort())));
            assertFalse(fixture.server.isRunning());
            launcher.stop();
        }
    }
}
