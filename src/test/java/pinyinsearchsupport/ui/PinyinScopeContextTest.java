package pinyinsearchsupport.ui;

import arc.Core;
import arc.Graphics;
import arc.Application;
import arc.graphics.Color;
import arc.graphics.GL20;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Font.FontData;
import arc.graphics.g2d.TextureRegion;
import arc.mock.MockGraphics;
import arc.mock.MockGL20;
import arc.mock.MockApplication;
import arc.scene.Element;
import arc.scene.Scene;
import arc.scene.event.ChangeListener;
import arc.scene.ui.Dialog;
import arc.scene.ui.Dialog.DialogStyle;
import arc.scene.ui.Label;
import arc.scene.ui.Label.LabelStyle;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.ScrollPane.ScrollPaneStyle;
import arc.scene.ui.TextField;
import arc.scene.ui.TextField.TextFieldStyle;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.struct.Seq;
import arc.struct.StringMap;
import mindustry.Vars;
import mindustry.core.UI;
import mindustry.game.Schematic;
import pinyinsearchsupport.match.MatchEngine;
import pinyinsearchsupport.match.PinyinIndex;
import pinyinsearchsupport.match.PinyinMatchProperties;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.Random;

public final class PinyinScopeContextTest{
    private static final Field keyboardFocus = field(Scene.class, "keyboardFocus");
    private static final Unsafe unsafe = unsafe();

    private PinyinScopeContextTest(){
    }

    public static void main(String[] args) throws Exception{
        run();
        System.out.println("PinyinScopeContextTest passed");
    }

    public static void run() throws Exception{
        Graphics originalGraphics = Core.graphics;
        Application originalApp = Core.app;
        GL20 originalGl = Core.gl;
        GL20 originalGl20 = Core.gl20;
        Scene originalScene = Core.scene;
        UI originalUi = Vars.ui;
        try{
            Core.graphics = new MockGraphics();
            Core.app = new MockApplication();
            Core.gl = Core.gl20 = new MockGL20();
            Vars.ui = null;
            Random random = new Random(0x4e454f4eL);
            for(int trial = 0; trial < 16; trial++){
                testOtherDialogsDoNotInvalidateFocusedEditor(random.nextInt(6));
                testAmbiguousPanelsFallBack(2 + random.nextInt(6));
                testFieldDispatcherReentrancyGuard(3 + random.nextInt(10));
            }
            testSceneRootIsNeverAScope();
            testLocalGlobalUiScope();
            testGlobalUiGroupsAreNeverScopes();
            testSchematicCandidatesRespectNativeFiltering();
            for(int trial = 0; trial < 32; trial++){
                testNativeCardsAndReopening(random);
                testTemporaryTextRestoration(random);
            }
            PinyinMatchProperties.run();
            testMatchEngineBoundariesAndFuzzy();
            testPinyinIndexBoundedCacheAndSurrogates();
            testSearchTextExtractorBoundsAndTooltips();
        }finally{
            Core.graphics = originalGraphics;
            Core.app = originalApp;
            Core.gl = originalGl;
            Core.gl20 = originalGl20;
            Core.scene = originalScene;
            Vars.ui = originalUi;
        }
    }

    private static void testOtherDialogsDoNotInvalidateFocusedEditor(int extraDialogs) throws Exception{
        Fixture fixture = new Fixture();
        Dialog behind = fixture.dialog();
        Dialog editor = fixture.dialog();
        Dialog above = fixture.dialog();

        TextField field = fixture.field();
        Table originalParent = new Table();
        originalParent.add(field);
        Table results = resultsTable();
        editor.cont.add(originalParent).row();
        editor.cont.add(new ScrollPane(results, new ScrollPaneStyle()));

        fixture.scene.root.addChild(behind);
        fixture.scene.root.addChild(editor);
        fixture.scene.root.addChild(above);
        for(int i = 0; i < extraDialogs; i++) fixture.scene.root.addChild(fixture.dialog());
        focus(fixture.scene, field);

        ScopeTree.Context context = ScopeTree.capture(field);
        check(context != null && context.isActive(field), "another top-level Dialog disabled the focused editor");
        check(ScopeTree.locate(field, context) != null, "the editor result pane was not located");

        focus(fixture.scene, above);
        check(!context.isActive(field), "focus moving to another Dialog did not invalidate the context");

        focus(fixture.scene, field);
        Table replacementParent = new Table();
        editor.cont.add(replacementParent);
        field.remove();
        replacementParent.add(field);
        check(!context.isActive(field), "reparenting the search field did not invalidate the context");

        field.remove();
        originalParent.add(field);
        ScopeTree.Context closeContext = ScopeTree.capture(field);
        focus(fixture.scene, field);
        editor.remove();
        check(closeContext != null && !closeContext.isActive(field), "closing the Dialog left its context active");
    }

    private static void testAmbiguousPanelsFallBack(int paneCount) throws Exception{
        Fixture fixture = new Fixture();
        Dialog editor = fixture.dialog();
        TextField field = fixture.field();
        Table fieldParent = new Table();
        fieldParent.add(field);

        Table resultBranch = new Table();
        for(int i = 0; i < paneCount; i++){
            resultBranch.add(new ScrollPane(resultsTable(), new ScrollPaneStyle()));
        }
        editor.cont.add(fieldParent);
        editor.cont.add(resultBranch);
        fixture.scene.root.addChild(editor);
        focus(fixture.scene, field);

        ScopeTree.Context context = ScopeTree.capture(field);
        check(context != null && context.isActive(field), "ambiguous fixture context was inactive");
        check(ScopeTree.locate(field, context) == null, "ambiguous result panes did not fall back to vanilla");
    }

    private static void testSceneRootIsNeverAScope() throws Exception{
        Fixture fixture = new Fixture();
        TextField field = fixture.field();
        fixture.scene.root.addChild(field);
        fixture.scene.root.addChild(new ScrollPane(resultsTable(), new ScrollPaneStyle()));
        focus(fixture.scene, field);
        check(ScopeTree.capture(field) == null, "the scene root was accepted as a search scope");
    }

    private static void testLocalGlobalUiScope() throws Exception{
        Fixture fixture = new Fixture();
        UI ui = installUi(fixture);

        Table unrelatedResults = resultsTable();
        Table unrelatedPanel = new Table();
        unrelatedPanel.add(new ScrollPane(unrelatedResults, new ScrollPaneStyle()));
        ui.hudGroup.addChild(unrelatedPanel);

        TextField field = fixture.field();
        Table searchRow = new Table();
        searchRow.add(field);
        Label water = fixture.label("水");
        Label copper = fixture.label("铜");
        Table results = new Table();
        results.add(water);
        results.add(copper);
        Table localPanel = new Table();
        localPanel.add(searchRow).row();
        localPanel.add(new ScrollPane(results, new ScrollPaneStyle()));
        ui.hudGroup.addChild(localPanel);
        focus(fixture.scene, field);

        ScopeTree.Context hudContext = ScopeTree.capture(field);
        check(hudContext != null && hudContext.isActive(field), "a local HUD search scope was rejected");
        check(hudContext.root == localPanel, "the HUD boundary was selected instead of the local panel");
        ScopeTree hudScope = ScopeTree.locate(field, hudContext);
        check(hudScope != null, "the local HUD result pane was not located");
        check(hudScope.primaryTable() == results, "an unrelated HUD sibling pane was selected");
        check(hudScope.primaryTable() != unrelatedResults, "the HUD scope crossed its local panel boundary");
        hudScope.postFilter("shui", new MatchEngine.MatchOptions(true, true, true));
        check(results.getCells().size == 1 && results.getCells().first().get() == water,
            "the local HUD scope did not apply pinyin filtering");

        localPanel.remove();
        ui.menuGroup.addChild(localPanel);
        check(!hudContext.isActive(field), "moving a local scope across global UI boundaries kept the old context active");

        focus(fixture.scene, field);
        ScopeTree.Context menuContext = ScopeTree.capture(field);
        check(menuContext != null && menuContext.isActive(field), "a local menu search scope was rejected");
        check(ScopeTree.locate(field, menuContext) != null, "the local menu result pane was not located");
    }

    private static void testGlobalUiGroupsAreNeverScopes() throws Exception{
        Fixture fixture = new Fixture();
        UI ui = installUi(fixture);
        TextField field = fixture.field();
        ScrollPane pane = new ScrollPane(resultsTable(), new ScrollPaneStyle());

        ui.hudGroup.addChild(field);
        ui.hudGroup.addChild(pane);
        focus(fixture.scene, field);
        check(ScopeTree.capture(field) == null, "hudGroup was accepted as a search scope");

        field.remove();
        pane.remove();
        ui.menuGroup.addChild(field);
        ui.menuGroup.addChild(pane);
        focus(fixture.scene, field);
        check(ScopeTree.capture(field) == null, "menuGroup was accepted as a search scope");
    }

    private static void testSchematicCandidatesRespectNativeFiltering(){
        Schematic included = schematic("目标蓝图");
        Schematic filteredOut = schematic("目标蓝图");
        Table nativeResults = new Table();
        Table card = new Table();
        card.add(new SchematicImage(included));
        nativeResults.add(card);

        Seq<Schematic> candidates = SchematicsAdapter.visibleCandidates(nativeResults);
        check(candidates.size == 1 && candidates.first() == included,
            "schematic candidates did not come from native result cards");
        check(candidates.first() != filteredOut,
            "a schematic removed by native filtering was restored");
        check(MatchEngine.accepts(candidates.first().name(), "mubiao", new MatchEngine.MatchOptions(true, true, true)),
            "the retained schematic did not match its pinyin query");
    }

    private static void testNativeCardsAndReopening(Random random) throws Exception{
        Fixture fixture = new Fixture();
        Dialog dialog = fixture.dialog();
        TextField field = fixture.field();
        Table results = new Table();
        dialog.cont.add(field).row();
        dialog.cont.add(new ScrollPane(results, new ScrollPaneStyle()));
        fixture.scene.root.addChild(dialog);
        focus(fixture.scene, field);

        Seq<Schematic> shown = new Seq<>();
        for(int n = 1 + random.nextInt(16); n > 0; n--){
            Schematic schematic = schematic("同名蓝图");
            if(n == 1 || random.nextBoolean()){
                shown.add(schematic);
                results.add(new SchematicImage(schematic));
            }
        }
        Seq<Schematic> candidates = SchematicsAdapter.visibleCandidates(results);
        check(candidates.size == shown.size, "native candidate count");
        for(int i = 0; i < shown.size; i++){
            check(candidates.get(i) == shown.get(i), "native candidate order at " + i);
        }

        ScopeTree.Context context = ScopeTree.capture(field);
        ScopeTree scope = ScopeTree.locate(field, context);
        check(scope != null, "snapshot fixture scope");
        FieldDispatcher.ResultSnapshot snapshot = new FieldDispatcher.ResultSnapshot(context, scope);
        check(snapshot.matches(context, scope), "unchanged native cards invalidated");
        int changed = random.nextInt(shown.size);
        var cell = (arc.scene.ui.layout.Cell<?>)results.getCells().get(changed);
        cell.setElement(new SchematicImage(shown.get(changed)));
        check(!snapshot.matches(context, scope), "replacement at " + changed + " missed");

        String digits = "0".repeat(random.nextInt(4)) + random.nextInt(10000);
        for(int open = 0; open < 2; open++){
            dialog.remove();
            check(!context.isActive(field), "closed dialog left scope active");
            fixture.scene.root.addChild(dialog);
            focus(fixture.scene, field);
            context = ScopeTree.capture(field);
            check(context != null && context.isActive(field), "inactive on reopen " + open);
            check(FieldDispatcher.shouldDispatchSearch(digits, true), "numeric schematic " + digits);
            check(!FieldDispatcher.shouldDispatchSearch("", true), "empty schematic");
            check(!FieldDispatcher.shouldDispatchSearch(digits, false), "non-schematic " + digits);
        }
    }

    private static void testTemporaryTextRestoration(Random random){
        TextField field = new Fixture().field();
        String text = "query-" + random.nextInt();
        int start = random.nextInt(text.length());
        int end = start + 1 + random.nextInt(text.length() - start);
        field.setText(text);
        field.setSelection(start, end);
        boolean fail = random.nextBoolean();
        RuntimeException sentinel = new RuntimeException();
        try{
            boolean swapped = FieldTextProxy.withSwappedText(field, "", () -> {
                check(field.getText().isEmpty(), "temporary text not installed");
                if(fail) throw sentinel;
            });
            check(swapped && !fail, "unexpected proxy return");
        }catch(RuntimeException e){
            if(e != sentinel) throw e;
        }
        check(field.getText().equals(text) && field.getCursorPosition() == end
            && field.getSelection().equals(text.substring(start, end)), "proxy restoration for " + text);
    }

    private static void testMatchEngineBoundariesAndFuzzy(){
        MatchEngine.MatchOptions allOn = new MatchEngine.MatchOptions(true, true, true);
        MatchEngine.MatchOptions strict = new MatchEngine.MatchOptions(false, false, false);

        // Null and empty boundary inputs must never throw.
        check(MatchEngine.accepts("铜", null, null), "null query should accept");
        check(MatchEngine.accepts("铜", "", allOn), "empty query should accept");
        check(!MatchEngine.accepts(null, "tong", allOn), "null rawText should reject non-empty query");
        check(!MatchEngine.accepts("", "tong", allOn), "empty rawText should reject non-empty query");
        check(MatchEngine.accepts("铜", "   ---   ", allOn), "separator-only query should accept");

        // Fuzzy retroflex (zh/z, ch/c, sh/s) and trailing g (ang/an) matching.
        check(MatchEngine.accepts("重工厂", "zonggongchang", allOn), "fuzzy z->zh failed");
        check(MatchEngine.accepts("重工厂", "zhonggonchan", allOn), "fuzzy trailing g omission failed");
        check(MatchEngine.accepts("水泵", "suibeng", allOn), "fuzzy s->sh failed");
        check(!MatchEngine.accepts("水泵", "suibeng", strict), "strict mode unexpectedly accepted fuzzy match");

        // Surrogate pairs / emoji and unpaired surrogates must be handled safely.
        check(MatchEngine.accepts("\uD83D\uDD25水泵\uD83D\uDCA7", "shuibeng", allOn), "emoji-wrapped CJK failed");
        check(MatchEngine.accepts("\uD800水泵\uDC00", "sb", allOn), "unpaired surrogate failed");

        // Adversarial long heteronym text + non-matching query must complete rapidly without stack overflow.
        StringBuilder heavy = new StringBuilder();
        for(int i = 0; i < 120; i++){
            heavy.append("行长重调乐着");
        }
        long startNs = System.nanoTime();
        boolean matched = MatchEngine.accepts(heavy.toString(), "aaaaaaaaaaaaaaaaaaaaaz", allOn);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        check(!matched, "adversarial non-matching query unexpectedly matched");
        check(elapsedMs < 500L, "adversarial walkMatch took too long: " + elapsedMs + "ms");
    }

    private static void testPinyinIndexBoundedCacheAndSurrogates(){
        check(PinyinIndex.of(null) == PinyinIndex.Profile.EMPTY, "null raw did not return EMPTY");
        check(PinyinIndex.of("") == PinyinIndex.Profile.EMPTY, "empty raw did not return EMPTY");
        check(PinyinIndex.of("[red]") == PinyinIndex.Profile.EMPTY, "color-tag-only raw did not return EMPTY");

        StringBuilder huge = new StringBuilder();
        for(int i = 0; i < 2000; i++) huge.append('水');
        PinyinIndex.Profile p = PinyinIndex.of(huge.toString());
        check(p.tokens.length <= 512, "ultra-long input was not capped in PinyinIndex");
    }

    private static void testSearchTextExtractorBoundsAndTooltips(){
        Fixture fixture = new Fixture();
        check(SearchTextExtractor.extract(null) == null, "null element extraction should return null");

        Table root = new Table();
        Table current = root;
        for(int i = 0; i < 24; i++){
            Table next = new Table();
            current.add(next);
            current = next;
        }
        current.add(fixture.label("深层节点"));
        // Deep nesting beyond MAX_DEPTH must not stack overflow.
        check(SearchTextExtractor.extract(root) == null, "extraction exceeded depth limit");

        for(int n = 508; n <= 514; n++){
            String text = "a".repeat(n) + "💧";
            String expected = n <= 510 ? text : "a".repeat(Math.min(n, 512));
            check(expected.equals(SearchTextExtractor.extract(fixture.label(text))), "split surrogate at " + n);
        }

        // A full last code point must fit after the separator as well.
        for(int n = 508; n <= 512; n++){
            Table pair = new Table();
            pair.add(fixture.label("a".repeat(n)));
            pair.add(fixture.label("💧"));
            String expected = "a".repeat(n) + (n <= 509 ? " 💧" : "");
            check(expected.equals(SearchTextExtractor.extract(pair)), "split second label at " + n);
        }

        Table buttonLike = new Table();
        buttonLike.add(fixture.label("铜墙"));
        Tooltip tip = new Tooltip(t -> t.add(fixture.label("防御建筑")));
        buttonLike.addListener(tip);
        String extracted = SearchTextExtractor.extract(buttonLike);
        check(extracted != null && extracted.contains("铜墙") && extracted.contains("防御建筑"),
            "SearchTextExtractor missed label or tooltip text");
    }

    private static void testFieldDispatcherReentrancyGuard(int maxCalls) throws Exception{
        Fixture fixture = new Fixture();
        Dialog dialog = fixture.dialog();
        TextField field = fixture.field();
        field.name = "search";

        Table searchRow = new Table();
        searchRow.add(field);
        Table results = new Table();
        results.add(fixture.label("水"));
        results.add(fixture.label("铜"));
        dialog.cont.add(searchRow).row();
        dialog.cont.add(new ScrollPane(results, new ScrollPaneStyle()));
        fixture.scene.root.addChild(dialog);
        focus(fixture.scene, field);

        final int[] vanillaCalls = {0};
        field.addListener(new ChangeListener(){
            @Override
            public void changed(ChangeEvent event, Element actor){
                vanillaCalls[0]++;
                // Simulate a vanilla listener reentrantly firing a text mutation / change event.
                if(vanillaCalls[0] < maxCalls){
                    field.fire(new ChangeEvent());
                }
            }
        });

        FieldDispatcher dispatcher = new FieldDispatcher();
        check(dispatcher.attach(field), "FieldDispatcher failed to attach to search field");

        field.setProgrammaticChangeEvents(true);
        Application prevApp = Core.app;
        try{
            // Core.app == null forces synchronous dispatch so reentrancy is exercised immediately.
            Core.app = null;
            field.setText("shui");
        }finally{
            Core.app = prevApp;
        }
        check(vanillaCalls[0] >= 1 && vanillaCalls[0] <= 2,
            "reentrant listener caused unexpected invocation count: " + vanillaCalls[0]);
    }

    private static Schematic schematic(String name){
        StringMap tags = new StringMap();
        tags.put("name", name);
        return new Schematic(new Seq<Schematic.Stile>(), tags, 1, 1);
    }

    private static UI installUi(Fixture fixture){
        UI ui;
        try{
            ui = (UI)unsafe.allocateInstance(UI.class);
        }catch(InstantiationException failure){
            throw new AssertionError(failure);
        }
        ui.menuGroup = new WidgetGroup();
        ui.hudGroup = new WidgetGroup();
        fixture.scene.root.addChild(ui.menuGroup);
        fixture.scene.root.addChild(ui.hudGroup);
        Vars.ui = ui;
        return ui;
    }

    private static Unsafe unsafe(){
        try{
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe)field.get(null);
        }catch(ReflectiveOperationException failure){
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static Table resultsTable(){
        Table results = new Table();
        results.add(new Element());
        return results;
    }

    private static void focus(Scene scene, Element element) throws IllegalAccessException{
        keyboardFocus.set(scene, element);
    }

    private static Field field(Class<?> owner, String name){
        try{
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }catch(ReflectiveOperationException failure){
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static void check(boolean condition, String message){
        if(!condition) throw new AssertionError(message);
    }

    private static final class Fixture{
        final Scene scene;
        final Font font;
        final DialogStyle dialogStyle;
        final TextFieldStyle fieldStyle;

        Fixture(){
            scene = new Scene();
            Core.scene = scene;

            FontData data = new FontData();
            data.lineHeight = 1f;
            data.down = -1f;
            data.spaceXadvance = 1f;
            font = new Font(data, new TextureRegion(), true);

            dialogStyle = new DialogStyle();
            dialogStyle.titleFont = font;
            dialogStyle.titleFontColor = Color.white;

            fieldStyle = new TextFieldStyle();
            fieldStyle.font = font;
            fieldStyle.fontColor = Color.white;
        }

        Dialog dialog(){
            return new Dialog("", dialogStyle);
        }

        TextField field(){
            TextField field = new TextField("", fieldStyle);
            // The fixture font carries no glyphs; without this, setText() drops every character.
            field.setOnlyFontChars(false);
            return field;
        }

        Label label(String text){
            LabelStyle style = new LabelStyle();
            style.font = font;
            style.fontColor = Color.white;
            return new Label(text, style);
        }
    }

    private static final class SchematicImage extends Element{
        private final Schematic schematic;

        SchematicImage(Schematic schematic){
            this.schematic = schematic;
        }
    }
}
