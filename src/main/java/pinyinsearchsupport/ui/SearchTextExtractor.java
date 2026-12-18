package pinyinsearchsupport.ui;

import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.EventListener;
import arc.scene.ui.Label;
import arc.scene.ui.Tooltip;
import arc.struct.Seq;

import java.util.IdentityHashMap;

public final class SearchTextExtractor{
    private static final int MAX_DEPTH = 16;
    private static final int MAX_NODES = 128;
    private static final int MAX_TEXT_LENGTH = 512;

    private SearchTextExtractor(){}

    public static String extract(Element element){
        if(element == null) return null;
        try{
            StringBuilder sb = new StringBuilder(64);
            IdentityHashMap<Element, Boolean> visited = new IdentityHashMap<Element, Boolean>(16);
            collect(element, 0, visited, sb);
            return sb.length() > 0 ? sb.toString() : null;
        }catch(Throwable ignored){
            return null;
        }
    }

    private static void collect(Element element, int depth, IdentityHashMap<Element, Boolean> visited,
                                StringBuilder sb){
        if(element == null || depth > MAX_DEPTH || sb.length() >= MAX_TEXT_LENGTH) return;
        if(visited.size() >= MAX_NODES) return;
        if(visited.put(element, Boolean.TRUE) != null) return;

        if(element instanceof Label){
            appendText(sb, ((Label)element).getText());
        }else if(element instanceof Group){
            Seq<Element> children = ((Group)element).getChildren();
            if(children != null){
                for(int i = 0; i < children.size; i++){
                    if(sb.length() >= MAX_TEXT_LENGTH || visited.size() >= MAX_NODES) break;
                    collect(children.get(i), depth + 1, visited, sb);
                }
            }
        }

        collectTooltips(element, depth + 1, visited, sb);
    }

    private static void collectTooltips(Element element, int depth, IdentityHashMap<Element, Boolean> visited,
                                        StringBuilder sb){
        if(depth > MAX_DEPTH || sb.length() >= MAX_TEXT_LENGTH || visited.size() >= MAX_NODES) return;
        Seq<EventListener> listeners = element.getListeners();
        if(listeners == null || listeners.isEmpty()) return;

        for(int i = 0; i < listeners.size; i++){
            if(sb.length() >= MAX_TEXT_LENGTH || visited.size() >= MAX_NODES) break;
            EventListener l = listeners.get(i);
            if(l instanceof Tooltip){
                Element cont = ((Tooltip)l).getContainer();
                if(cont != null){
                    collect(cont, depth, visited, sb);
                }
            }
        }
    }

    private static void appendText(StringBuilder sb, CharSequence text){
        if(text == null || text.length() == 0 || sb.length() >= MAX_TEXT_LENGTH) return;
        int remaining = MAX_TEXT_LENGTH - sb.length();
        if(sb.length() > 0) remaining--;
        if(remaining <= 0) return;
        int copyLen = Math.min(text.length(), remaining);
        // A UTF-16 budget may end between the halves of a supplementary code point.
        if(copyLen < text.length() && Character.isSurrogatePair(text.charAt(copyLen - 1), text.charAt(copyLen))){
            copyLen--;
        }
        if(copyLen == 0) return;
        if(sb.length() > 0) sb.append(' ');
        sb.append(text, 0, copyLen);
    }
}
