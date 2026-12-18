package logicsugar.assist.autocomplete;

import arc.Core;
import arc.mock.MockApplication;
import arc.mock.MockSettings;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.ui.TextField;
import logicsugar.assist.EditorInteractionProperties;
import mindustry.Vars;
import mindustry.logic.LStatements.SetStatement;

import java.util.List;

/** Bounded exhaustive regressions for LogicSugar 6.4.7, run in a dedicated JavaExec process. */
public final class BlockEditorPropertyTest{
    public static void main(String[] args) throws ReflectiveOperationException{
        for(String left : List.of("my", "_x", "速2")){
            for(String right : List.of("var", "甲2", "_", "1", "x-y", "-z", "")){
                checkCompletion(left + "-" + right);
            }
            CaretContext subtract = CaretContext.analyze(left + "-rhs", left.length() + 4, true);
            check(subtract.prefix.equals("rhs") && subtract.replaceStart == left.length() + 1, left);
        }

        // Both implicit and explicit @ searches should offer the built-in exactly once.
        for(String prefix : List.of("uni", "@uni")){
            CaretContext ctx = CaretContext.analyze(prefix, prefix.length(), false);
            long matches = CompletionEngine.complete(ctx, null, 0, false, false).stream()
                .filter(item -> item.insertText.equals("@unit")).count();
            check(matches == 1, prefix);
        }

        Core.app = new MockApplication(){
            @Override public boolean isMobile(){ return true; }
        };
        Core.settings = new MockSettings();
        for(int depth = 0; depth <= 3; depth++){
            // Each bit chooses whether layout ran before the first tap after rebuilding a block.
            for(int layouts = 0; layouts < 16; layouts++) checkRebuilds(depth, layouts);
        }
        EditorInteractionProperties.run(new HeadlessField());
    }

    private static void checkCompletion(String name){
        SetStatement set = new SetStatement();
        set.to = name;
        ProgramSymbolIndex index = new ProgramSymbolIndex();
        index.rebuild(List.of(set), null);
        check(index.variables.contains(name), name);
        for(int end = name.indexOf('-') + 1; end <= name.length(); end++){
            String prefix = name.substring(0, end);
            String input = "  " + prefix + " tail";
            int caret = 2 + end;
            for(boolean forced : new boolean[]{false, true}){
                CaretContext ctx = CaretContext.analyze(input, caret, false, forced);
                check(ctx.mode == CaretContext.Mode.SYMBOL && ctx.prefix.equals(prefix), prefix);
                CompletionItem candidate = CompletionEngine.complete(ctx, index, 0, false, false).stream()
                    .filter(item -> item.kind == CompletionItem.Kind.VAR && item.label.equals(name))
                    .findFirst().orElseThrow(() -> new AssertionError(prefix + " -> " + name));
                CompletionItem.ApplyResult result = candidate.apply(input, caret);
                check(result.text.equals("  " + name + " tail") && result.caret == 2 + name.length(), prefix);
            }
        }
    }

    private static void checkRebuilds(int depth, int layouts){
        Group container = new Group(){};
        Vars.mobile = false;
        MobileBlockFieldDialog.installOnContainer(null, null, container);
        Vars.mobile = true;
        Core.settings.put(MobileBlockFieldDialog.settingEnabled, false);
        MobileBlockFieldDialog.installOnContainer(null, null, container);
        check(container.getCaptureListeners().isEmpty(), "desktop or disabled");
        Core.settings.put(MobileBlockFieldDialog.settingEnabled, true);
        MobileBlockFieldDialog.installOnContainer(null, null, container);
        for(int step = 0; step < 4; step++){
            container.clearChildren();
            Group parent = container;
            for(int i = 0; i < depth; i++){
                Group child = new Group(){};
                parent.addChild(child);
                parent = child;
            }
            HeadlessField field = new HeadlessField();
            parent.addChild(field);
            String name = step == 0 ? "logicsugar.mobileFieldHook" : "field-" + step;
            field.name = name;
            String where = "depth=" + depth + ", layouts=" + layouts + ", step=" + step;
            check(field.hasVanillaDialog() && !MobileBlockFieldDialog.isFieldHooked(field), where);
            if((layouts & (1 << step)) != 0){
                MobileBlockFieldDialog.installOnContainer(null, null, container);
                check(MobileBlockFieldDialog.isFieldHooked(field), where);
            }
            // Stop after the capture phase. A real Scene is required to register touch focus.
            field.addCaptureListener(event -> { event.stop(); return false; });
            for(int tap = 0; tap < 2; tap++){
                if(tap == 1){
                    // An owner may rename the same field or restore Arc's listener between taps.
                    name = "renamed";
                    field.name = name;
                    field.addInputDialog();
                }
                InputEvent down = new InputEvent();
                down.type = InputEvent.InputEventType.touchDown;
                field.fire(down);
                check(name.equals(field.name) && MobileBlockFieldDialog.isFieldHooked(field), where);
                check(!field.hasVanillaDialog() && field.getListeners().size == 1, where);
                check(container.getCaptureListeners().size == 1, where);
            }
        }
    }

    /** Keep Arc's actual dialog listener and event dispatch, omitting font and renderer setup. */
    private static final class HeadlessField extends TextField{
        HeadlessField(){ super("", null); }
        @Override public void setStyle(TextFieldStyle style){}
        @Override public void setText(String text){}
        @Override public float getPrefHeight(){ return 0f; }
        @Override protected void initialize(){ addInputDialog(); }
        boolean hasVanillaDialog(){ return hasInputDialog; }
    }

    private static void check(boolean condition, String input){
        if(!condition) throw new AssertionError(input);
    }
}
