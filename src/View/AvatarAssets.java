package View;

import javax.imageio.ImageIO;
import javax.swing.Icon;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Both clients use the same bundled originals. Resolve resources before painting. */
final class AvatarAssets {
    private AvatarAssets() {}
    private static final Set<String> IDS = Set.of("default","tiger","fox","owl","panda","rabbit","koala","cat");
    private static final Map<String, BufferedImage> CACHE = new ConcurrentHashMap<>();

    static BufferedImage original(String id) {
        String key = id != null && IDS.contains(id) ? id : "default";
        BufferedImage fallback = CACHE.computeIfAbsent("default", AvatarAssets::read);
        return CACHE.computeIfAbsent(key, name -> Objects.requireNonNullElse(read(name), fallback));
    }

    private static BufferedImage read(String id) {
        try (var stream = AvatarAssets.class.getResourceAsStream("/Web/static/avatars/" + id + ".png")) {
            if (stream != null) {
                BufferedImage image = ImageIO.read(stream);
                if (image != null) return image;
            }
        } catch (IOException ignored) {
            // A damaged illustration must not prevent play or profile editing.
        }
        if (!id.equals("default")) return null;
        BufferedImage mark = new BufferedImage(192,192,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = mark.createGraphics();
        try {
            g.setColor(UiTheme.GOLD);
            g.fillOval(60,16,72,72);
            g.fillRoundRect(24,100,144,80,72,72);
        } finally { g.dispose(); }
        return mark;
    }

    static Icon icon(String id, int size, boolean contrast) {
        return new Avatar(original(id), size, contrast);
    }

    private record Avatar(BufferedImage image, int size, boolean contrast) implements Icon {
        public int getIconWidth() { return size; }
        public int getIconHeight() { return size; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(image,x,y,size,size,null);
                if (contrast) {
                    g.setColor(Color.WHITE);
                    g.setStroke(new BasicStroke(2));
                    g.drawRect(x+1,y+1,size-3,size-3);
                }
            } finally { g.dispose(); }
        }
    }
}
