package mindustry.logic;

import arc.struct.Seq;
import logicsugar.assist.data.ArrayBulkModule;
import logicsugar.assist.data.DataCallStatement;
import logicsugar.assist.data.DataModules;
import logicsugar.assist.expr.ArrayRegistry;
import logicsugar.assist.expr.ExprCompiler;
import logicsugar.assist.expr.ExprStatement;

import java.util.List;
import java.util.Random;
import java.util.Set;

public final class CompilerPropertyTest{
    public static void main(String[] args){
        ArrayBulkModule arrays = new ArrayBulkModule();
        DataModules.register(arrays);
        for(var operation : arrays.paletteCalls()){
            DataCallStatement card = new DataCallStatement(operation);
            if(card.category() != SugarStatements.arrayAlgo){
                throw new AssertionError("Array operation in wrong palette column " + operation.name);
            }
        }
        Random random = new Random(0x51a7c0deL);
        for(int i = 0; i < 256; i++){
            argumentBoundaries(random);
            highlightTextIsUnchanged(random);
            spanCapacity(random);
            returnTemps(random);
        }
    }

    private static void argumentBoundaries(Random random){
        String[] fragments = {"(", ")", ",", "\\\"", "\\\\", "a", "中文", " "};
        StringBuilder literal = new StringBuilder("\"a(");
        for(int i = 0; i < 12; i++) literal.append(fragments[random.nextInt(fragments.length)]);
        literal.append('"');
        String nested = "f(" + random.nextInt(99) + ", g(" + literal + ", x))";
        List<String> slots = List.of("buf", literal.toString(), nested);
        String args = String.join(", ", slots);
        if(!SugarFunctions.balancedArgs(args) || !SugarFunctions.splitArgs(args).equals(slots)
            || !SugarFunctions.splitArgsLenient(args).equals(slots)){
            throw new AssertionError("Lost argument boundary in " + args);
        }

        DataCallStatement card = new DataCallStatement();
        card.operation = random.nextBoolean() ? "array_replace" : "replace";
        card.arguments = args;
        if(!slots.equals(card.argumentSlots())) throw new AssertionError("Reopened " + args);
        card.selectOperation(DataModules.paletteCall("array_replace"));
        if(!args.equals(card.arguments) || !card.operation.equals("array_replace")){
            throw new AssertionError("Reselecting the same operation reset " + args);
        }

        // Clipboard copies must preserve even a comma typed inside an unfinished slot.
        String partial = "f(" + random.nextInt(99) + ",";
        card.setArgument(1, partial);
        DataCallStatement copy = (DataCallStatement)card.copy();
        card.setArgument(1, "");
        if(!copy.argumentSlots().equals(List.of("buf", partial, nested)) || !card.arguments.equals("buf, , " + nested)){
            throw new AssertionError("Lost slot position when copying " + partial);
        }
        card.setArgument(2, "");
        if(!card.arguments.equals("buf")) throw new AssertionError("Trailing empty slot in " + card.arguments);

        // Enter an unfinished argument one character at a time and reopen after each edit.
        card.arguments = "buf, 0, 5";
        String edit = random.nextBoolean() ? "f(x" + random.nextInt(999) + ")" : "\"a(" + random.nextInt(999) + "\"";
        for(int i = 1; i <= edit.length(); i++){
            String prefix = edit.substring(0, i);
            card.setArgument(1, prefix);
            DataCallStatement reopened = new DataCallStatement();
            reopened.operation = card.operation;
            reopened.arguments = card.arguments;
            List<String> expected = List.of("buf", prefix, "5");
            if(!expected.equals(card.argumentSlots()) || !expected.equals(reopened.argumentSlots())){
                throw new AssertionError("Lost input " + prefix + " in " + card.arguments);
            }
        }
    }

    private static void highlightTextIsUnchanged(Random random){
        String index = Integer.toString(random.nextInt(512));
        String expression = "list[" + index + "] + row[" + index + "][x]  ";
        // Exercise partial input too, including a lone '['.
        for(String text : List.of(expression, expression.substring(0, random.nextInt(expression.length() + 1)))){
            String markup = ExprStatement.highlight(text);
            StringBuilder visible = new StringBuilder();
            for(int i = 0; i < markup.length(); i++){
                char c = markup.charAt(i);
                if(c != '['){
                    visible.append(c);
                }else if(markup.startsWith("[[", i)){
                    visible.append('[');
                    i++;
                }else{
                    i = markup.indexOf(']', i);
                    if(i < 0) throw new AssertionError("Unclosed markup in " + markup);
                }
            }
            if(!text.contentEquals(visible)) throw new AssertionError(text + " displayed as " + visible);
        }
    }

    private static void spanCapacity(Random random){
        int id = random.nextInt(5000) + 1;
        String[] wide = {"bank", "BANK", "World", "world"};
        String left = wide[random.nextInt(wide.length)] + id;
        String right = wide[random.nextInt(wide.length)] + (id + 1);
        SugarStatements.SpanStatement span = new SugarStatements.SpanStatement();
        span.name = "buffer";
        span.expr = left + " + " + right;
        ArrayRegistry registry = ArrayRegistry.compileRegistry(Seq.with(span), Set.of());
        ArrayRegistry.SpanInfo info = registry.span(span.name);
        if(info == null || info.logicalCapacity != 1024 || !info.matchesShape(List.of(left, right), 512)){
            throw new AssertionError("Inferred span " + span.expr);
        }

        span.expr = left + " + cell" + id;
        try{
            ArrayRegistry.compileRegistry(Seq.with(span), Set.of());
            throw new AssertionError("Accepted mixed capacity span " + span.expr);
        }catch(IllegalArgumentException expected){
            // Different capacities cannot share the same address divisor.
        }
    }

    private static void returnTemps(Random random){
        String name = "fn_" + random.nextInt(10000);
        SugarStatements.ReturnStatement ret = new SugarStatements.ReturnStatement();
        ret.expr = "(a + " + random.nextInt(50) + ") * (b - c)";
        for(SugarCompiler.FuncMode mode : SugarCompiler.FuncMode.values()){
            StringBuilder out = new StringBuilder();
            SugarFunctions.lower(Seq.with(ret), "body_", new SugarFunctions.FunctionSet(null), mode, out,
                new SugarFunctions.CallIds(), name, SugarCompiler.SwitchStrategy.auto, SugarCompiler.AssertEmit.emit);
            String text = out.toString();
            String prefix = "__ls_rt_" + name + "_";
            if(!text.contains(prefix) || !text.contains("__ls_func_" + name + "_result")){
                throw new AssertionError("Missing scoped return operands for " + name + " in " + text);
            }
            for(String token : text.split("\\s+")){
                if(ExprCompiler.isTemp(token)) throw new AssertionError("Caller temporary leaked into " + text);
            }
        }
    }
}
