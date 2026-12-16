package View;

import Model.PlayerColor;
import Model.Square;
import java.awt.*;
import java.awt.geom.*;

/** HARD-only symbols, drawn using the existing board palette and font. */
final class HardSquareRenderer {
    private final Color paper, ink, gold, border;

    HardSquareRenderer(Color paper, Color ink, Color gold, Color border) {
        this.paper = paper;
        this.ink = ink;
        this.gold = gold;
        this.border = border;
    }

    boolean paint(Graphics2D source, Square square, Point2D center,
                  double size, Color owner, String arrow) {
        switch (square.getType()) {
            case START, SAFE, ARROW, SURPRISE, HOME -> { }
            default -> { return false; }
        }
        Graphics2D g = (Graphics2D) source.create();
        try {
            double x = center.getX(), y = center.getY();
            Shape cell = new Rectangle2D.Double(x - size / 2, y - size / 2, size, size);
            g.setColor(switch (square.getType()) {
                case HOME -> mix(owner, paper, 0.55);
                case START -> owner;
                case SURPRISE -> new Color(209, 178, 242);
                default -> paper;
            });
            g.fill(cell);
            g.setColor(border);
            g.setStroke(BoardView.CELL_BORDER_STROKE);
            g.draw(cell);
            switch (square.getType()) {
                case START -> {
                    g.setColor(square.getOwnerColor() == PlayerColor.YELLOW ? ink : Color.WHITE);
                    centered(g, "#", center);
                }
                case ARROW -> drawArrow(g, x, y, size, owner, arrow);
                case SAFE -> drawStar(g, x, y, size);
                case SURPRISE -> drawGift(g, x, y, size);
                default -> { }
            }
            return true;
        } finally {
            g.dispose();
        }
    }

    private static Color mix(Color a, Color b, double ratio) {
        return new Color((int) (a.getRed() * ratio + b.getRed() * (1 - ratio)),
                (int) (a.getGreen() * ratio + b.getGreen() * (1 - ratio)),
                (int) (a.getBlue() * ratio + b.getBlue() * (1 - ratio)));
    }

    private void drawArrow(Graphics2D g, double x, double y, double size, Color owner, String arrow) {
        g.translate(x, y);
        g.rotate(switch (arrow) {
            case "↓" -> Math.PI / 2;
            case "←" -> Math.PI;
            case "↑" -> -Math.PI / 2;
            default -> 0;
        });
        double r = size * 0.31, h = size * 0.13;
        Path2D shape = new Path2D.Double();
        shape.moveTo(-r, -h);
        shape.lineTo(0, -h);
        shape.lineTo(0, -r);
        shape.lineTo(r, 0);
        shape.lineTo(0, r);
        shape.lineTo(0, h);
        shape.lineTo(-r, h);
        shape.closePath();
        g.setColor(owner);
        g.fill(shape);
        g.setColor(ink);
        g.setStroke(new BasicStroke(Math.max(0.8f, (float) size * 0.035f)));
        g.draw(shape);
    }

    private void drawStar(Graphics2D g, double x, double y, double size) {
        Path2D star = new Path2D.Double();
        for (int i = 0; i < 10; i++) {
            double angle = -Math.PI / 2 + i * Math.PI / 5;
            double radius = size * (i % 2 == 0 ? 0.32 : 0.14);
            double sx = x + Math.cos(angle) * radius, sy = y + Math.sin(angle) * radius;
            if (i == 0) star.moveTo(sx, sy); else star.lineTo(sx, sy);
        }
        star.closePath();
        g.setColor(gold);
        g.fill(star);
        g.setColor(ink);
        g.setStroke(new BasicStroke(Math.max(0.8f, (float) size * 0.035f)));
        g.draw(star);
    }

    private void drawGift(Graphics2D g, double x, double y, double size) {
        Shape body = new Rectangle2D.Double(x - size * 0.24, y - size * 0.06,
                size * 0.48, size * 0.32);
        Shape lid = new Rectangle2D.Double(x - size * 0.29, y - size * 0.16,
                size * 0.58, size * 0.12);
        g.setColor(ink);
        g.fill(body);
        g.fill(lid);
        g.setColor(gold);
        g.fill(new Rectangle2D.Double(x - size * 0.035, y - size * 0.16,
                size * 0.07, size * 0.42));
        g.setStroke(new BasicStroke(Math.max(1f, (float) size * 0.045f)));
        g.draw(new Ellipse2D.Double(x - size * 0.18, y - size * 0.30,
                size * 0.18, size * 0.14));
        g.draw(new Ellipse2D.Double(x, y - size * 0.30,
                size * 0.18, size * 0.14));
    }

    private static void centered(Graphics2D g, String value, Point2D p) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(value, (float) (p.getX() - fm.stringWidth(value) / 2.0),
                (float) (p.getY() + (fm.getAscent() - fm.getDescent()) / 2.0));
    }
}
