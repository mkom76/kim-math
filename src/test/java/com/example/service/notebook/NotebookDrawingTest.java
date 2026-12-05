package com.example.service.notebook;

import com.example.service.notebook.NotebookTypes.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class NotebookDrawingTest {
    private Solution solution(Drawing drawing) {
        return new Solution("이동",List.of("10→4"),"12","이동도",List.of(drawing));
    }
    @Test void rejectsUnsupportedOrOutOfFrameGeometryRatherThanDroppingIt() {
        for(var shape:List.of(new DrawingShape("svg",24,24,80,80),new DrawingShape("arrow",-1,24,80,80),
                new DrawingShape("arrow",24,24,Double.NaN,80),new DrawingShape("ellipse",80,80,24,24),
                new DrawingShape("arrow",24,24,24,24))) {
            assertThatThrownBy(()->NotebookDrawing.validate(solution(new Drawing(1,180,List.of(shape),
                    List.of(new DrawingLabel("10",24,100)))))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void rejectsMissingLabelsControlsInvalidStepAndExcessiveFrames() {
        var shape=new DrawingShape("arrow",24,24,80,80);
        for(var drawing:List.of(new Drawing(0,180,List.of(shape),List.of(new DrawingLabel("10",24,100))),
                new Drawing(1,180,List.of(shape),List.of()),
                new Drawing(1,180,List.of(shape),List.of(new DrawingLabel("10\n4",24,100))),
                new Drawing(1,180,List.of(shape),List.of(new DrawingLabel("10",24,180))))) {
            assertThatThrownBy(()->NotebookDrawing.validate(solution(drawing))).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
