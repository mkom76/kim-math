package com.example.service.notebook;

import com.example.service.notebook.NotebookTypes.*;
import java.util.Set;

/** Bounded declarative geometry only: no SVG/HTML, executable commands or remote resources. */
final class NotebookDrawing {
    private NotebookDrawing() {}
    static void validate(Solution solution) {
        var drawings = solution.drawings();
        if (drawings == null) return; // Older clients and simple text-only solutions.
        if (drawings.size() > 3) throw new IllegalArgumentException("Too many drawings");
        for (var drawing : drawings) {
            if (drawing == null || drawing.afterStep() < 1 || drawing.afterStep() > solution.steps().size()
                    || drawing.height() < 120 || drawing.height() > 600
                    || drawing.shapes() == null || drawing.shapes().isEmpty() || drawing.shapes().size() > 40
                    || drawing.labels() == null || drawing.labels().isEmpty() || drawing.labels().size() > 40)
                throw new IllegalArgumentException("Invalid drawing");
            for (var shape : drawing.shapes()) {
                if (shape == null || !Set.of("ellipse", "line", "arrow").contains(shape.kind()))
                    throw new IllegalArgumentException("Unsupported drawing shape");
                point(shape.x1(), shape.y1(), drawing.height());
                point(shape.x2(), shape.y2(), drawing.height());
                if (shape.x1() == shape.x2() && shape.y1() == shape.y2()
                        || shape.kind().equals("ellipse") && (shape.x2() - shape.x1() < 32 || shape.y2() - shape.y1() < 32))
                    throw new IllegalArgumentException("Empty drawing shape");
            }
            for (var label : drawing.labels()) {
                if (label == null || label.text() == null || label.text().isBlank() || label.text().length() > 120
                        || label.text().codePoints().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("Invalid drawing label");
                point(label.x(), label.y(), drawing.height());
            }
        }
    }
    private static void point(double x, double y, int height) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || x < 24 || x > 840 || y < 24 || y > height - 24)
            throw new IllegalArgumentException("Drawing coordinate outside frame");
    }
}
