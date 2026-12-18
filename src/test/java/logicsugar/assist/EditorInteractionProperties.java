package logicsugar.assist;

import arc.Core;
import arc.graphics.g2d.TextureAtlas;
import arc.mock.MockGraphics;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.Button;
import arc.scene.ui.ImageButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import logicsugar.assist.ts.ui.MobileImeBridge.EnterDecision;
import mindustry.gen.Icon;
import mindustry.logic.SugarCanvas;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Headless Arc fixtures for the block editor. Called last in a dedicated JVM. */
public final class EditorInteractionProperties{
    public static void run(TextField field) throws ReflectiveOperationException{
        Core.graphics = new MockGraphics();
        Core.atlas = new TextureAtlas(){
            @Override public AtlasRegion find(String name){ return new AtlasRegion(); }
        };
        checkPacking();
        checkAddButton();
        checkIconBounds();
        checkEditable(field);
        checkDragThresholds();
        checkEnter();
    }

    private static void checkPacking(){
        for(float scale : new float[]{1f, 1.5f, 2f, 2.5f, 4f}){
            // A button costs 160 units. Insert the optional 196-unit label at any index.
            for(int label = -1; label < 7; label++){
                float[] cells = new float[7];
                Arrays.fill(cells, 160f);
                if(label >= 0) cells[label] = 196f;
                float[] widths = BottomBarLayout.scaledWidths(scale, cells);
                for(int available = 0; available <= 4800; available += 2){
                    int next = 0;
                    for(int count : BottomBarLayout.packRows(available, widths)){
                        check(count > 0 && next + count <= 7, "invalid row size");
                        float used = 0f;
                        for(int i = 0; i < count; i++) used += cells[next++] * scale;
                        check(count == 1 || used <= available, "overlap at " + available);
                        check(next == 7 || used + cells[next] * scale > available, "premature line break");
                    }
                    check(next == 7, "missing action");
                }
            }
        }
    }

    private static void checkAddButton(){
        for(int position = 0; position < 5; position++){
            Table row = new Table();
            Button add = new Button(new Button.ButtonStyle());
            for(int i = 0; i < 5; i++){
                Button button = i == position ? add : new Button(new Button.ButtonStyle());
                if(button != add) button.name = "action-" + i;
                row.addChild(button);
            }
            Button other = new Button(new Button.ButtonStyle());
            row.addChild(other);
            check(BottomBarLayout.claimAddButton(row) == null, "ambiguous Add");
            other.name = "library";
            check(BottomBarLayout.claimAddButton(row) == add && "add".equals(add.name), "Add at " + position);
        }
    }

    private static void checkIconBounds() throws ReflectiveOperationException{
        Method fix = SugarCanvas.SugarStatementElem.class.getDeclaredMethod("fixIconButtons", Group.class);
        fix.setAccessible(true);
        Icon.add = new TextureRegionDrawable();
        Icon.copy = new TextureRegionDrawable();
        Icon.cancel = new TextureRegionDrawable();
        Icon.fileText = new TextureRegionDrawable();
        Icon.pencil = new TextureRegionDrawable();
        for(float scale : new float[]{1f, 1.5f, 2f, 2.5f, 4f}){
            Scl.setProduct(scale);
            for(var icon : new TextureRegionDrawable[]{Icon.add, Icon.copy, Icon.cancel, Icon.fileText, Icon.pencil}){
                ImageButton button = new ImageButton(icon, new ImageButton.ImageButtonStyle());
                Table outer = new Table(), inner = new Table();
                outer.addChild(inner);
                inner.addChild(button);
                fix.invoke(null, outer);
                var cell = button.getImageCell();
                float edge = scale * 24f;
                check(cell.minWidth() == edge && cell.maxWidth() == edge &&
                    cell.minHeight() == edge && cell.maxHeight() == edge, "icon hit area at " + scale);
            }
        }
    }

    private static void checkEditable(TextField field) throws ReflectiveOperationException{
        // B12.4 swallowed TextField presses. Exercise the actual drag exclusion predicate.
        Method editable = BoxSelect.class.getDeclaredMethod("isClickOnEditable", Element.class);
        editable.setAccessible(true);
        Element child = field;
        for(int depth = 1; depth <= 6; depth++){
            Group parent = new Group(){};
            parent.addChild(child);
            child = parent;
            check((boolean)editable.invoke(null, field), "editable at depth " + depth);
            check(!(boolean)editable.invoke(null, parent), "plain group at depth " + depth);
        }
    }

    private static void checkDragThresholds(){
        for(int delta = -40; delta <= 40; delta++){
            for(long elapsed : new long[]{0, 429_999_999, 430_000_000}){
                boolean desktop = BoxSelectDragPolicy.singleDragReady(elapsed, delta, 0, false, 8f);
                boolean mobile = BoxSelectDragPolicy.singleDragReady(elapsed, 0, delta, true, 32f);
                check(desktop == (Math.abs(delta) >= 8), "desktop drag " + delta);
                int threshold = elapsed < 430_000_000 ? 32 : 8;
                check(mobile == (Math.abs(delta) >= threshold), "mobile drag " + delta + " at " + elapsed);
            }
        }
    }

    private static void checkEnter(){
        for(int action = 0; action <= 7; action++){
            EnterDecision soft = EnterDecision.of(action, null, null, 0);
            check(soft.consume == (action >= 2) && soft.fire == soft.consume, "IME action " + action);
            for(int key : new int[]{66, 160, 19, 20, 67}){
                boolean enter = key == 66 || key == 160;
                for(int repeats = 0; repeats <= 8; repeats++){
                    int fired = 0;
                    for(int repeat = 0; repeat <= repeats; repeat++){
                        EnterDecision down = EnterDecision.of(action, key, 0, repeat);
                        check(down.consume == enter, "key down " + key);
                        if(down.fire) fired++;
                    }
                    EnterDecision up = EnterDecision.of(0, key, 1, 0);
                    check(up.consume == enter && !up.fire, "key up " + key);
                    check(fired == (enter ? 1 : 0), "repeat count " + repeats);
                }
            }
        }
    }

    private static void check(boolean condition, String message){
        if(!condition) throw new AssertionError(message);
    }
}
