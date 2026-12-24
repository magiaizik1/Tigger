package Web;
import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineRoomServiceTest {
    @Test void lobbyRejectsImpossibleSeatCountAndNonBotEntries() {
        PlayerSpec human=new PlayerSpec(UUID.randomUUID(),"Player",PlayerColor.RED,PlayerKind.HUMAN,null,List.of(),"default","default");
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,1,List.of()));
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,5,List.of()));
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of(human)));
    }
    @Test void lobbyDefensivelyCopiesBotsAndRejectsDuplicateColors() {
        PlayerSpec bot=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.RED,PlayerKind.BOT,BotLevel.EASY,List.of(),"default","default");
        PlayerSpec other=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.RED,PlayerKind.BOT,BotLevel.HARD,List.of(),"default","default");
        var bots=new ArrayList<>(List.of(bot));
        var lobby=new OnlineRoomService.LobbySpec(Difficulty.HARD,3,bots);
        bots.clear();assertEquals(List.of(bot),lobby.bots());
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.HARD,3,List.of(bot,other)));
    }
}
