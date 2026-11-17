package Model;

public final class EasyBoardLayoutCreator
        extends BoardLayoutCreator {

    @Override
    public BoardLayout createLayout() {
        return new EasyBoardLayout();
    }
}