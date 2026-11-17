package Model;

public final class HardBoardLayoutCreator
        extends BoardLayoutCreator {

    @Override
    public BoardLayout createLayout() {
        return new HardBoardLayout();
    }
}