package pinyinsearchsupport.ui;

import arc.Core;
import arc.func.Boolf;
import arc.func.Cons;
import arc.func.Prov;
import arc.scene.Element;
import arc.scene.Scene;
import arc.scene.event.ChangeListener;
import arc.scene.event.EventListener;
import arc.scene.ui.TextField;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.mod.Mods;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * Identifies search fields and UI elements owned by external {@code hidden: true}
 * utility/helper mods so PinyinSearchSupport does not hijack their custom search
 * inputs or dropdown panes.
 */
final class HiddenModFilter{
    private static final int MAX_ANCESTOR_DEPTH = 48;
    private static final int MAX_LOADER_DEPTH = 8;
    private static final int MAX_CALLBACK_DEPTH = 2;

    private HiddenModFilter(){}

    static ObjectSet<ClassLoader> collectHiddenModLoaders(){
        ObjectSet<ClassLoader> hiddenLoaders = new ObjectSet<ClassLoader>();
        if(Vars.mods == null) return hiddenLoaders;

        Seq<Mods.LoadedMod> mods;
        try{
            mods = Vars.mods.list();
        }catch(Throwable ignored){
            return hiddenLoaders;
        }
        if(mods == null || mods.isEmpty()) return hiddenLoaders;

        ObjectSet<ClassLoader> trusted = collectTrustedLoaders();
        for(int i = 0; i < mods.size; i++){
            Mods.LoadedMod mod = mods.get(i);
            if(mod == null || mod.meta == null || !mod.meta.hidden) continue;

            addIfForeign(mod.loader, trusted, hiddenLoaders);
            if(mod.main != null){
                addIfForeign(mod.main.getClass().getClassLoader(), trusted, hiddenLoaders);
            }
        }
        return hiddenLoaders;
    }

    static boolean isHiddenModField(TextField field){
        return isHiddenModField(field, null, collectHiddenModLoaders());
    }

    static boolean isHiddenModField(TextField field, Seq<ChangeListener> extraListeners,
                                    ObjectSet<ClassLoader> hiddenLoaders){
        if(field == null || hiddenLoaders == null || hiddenLoaders.isEmpty()) return false;

        if(isHiddenModElement(field, null, hiddenLoaders)) return true;

        Seq<EventListener> listeners = field.getListeners();
        if(listeners != null){
            for(int i = 0; i < listeners.size; i++){
                EventListener listener = listeners.get(i);
                if(listener instanceof ChangeListener && callbackFromHiddenMod(listener, hiddenLoaders, 0)){
                    return true;
                }
            }
        }

        if(extraListeners != null){
            for(int i = 0; i < extraListeners.size; i++){
                ChangeListener listener = extraListeners.get(i);
                if(listener != null && callbackFromHiddenMod(listener, hiddenLoaders, 0)){
                    return true;
                }
            }
        }

        return false;
    }

    static boolean isHiddenModElement(Element element, Element stopAt){
        return isHiddenModElement(element, stopAt, collectHiddenModLoaders());
    }

    static boolean isHiddenModElement(Element element, Element stopAt, ObjectSet<ClassLoader> hiddenLoaders){
        if(element == null || hiddenLoaders == null || hiddenLoaders.isEmpty()) return false;

        Element cursor = element;
        int depth = 0;
        while(cursor != null && depth++ < MAX_ANCESTOR_DEPTH){
            if(cursor == stopAt) break;
            if(Core.scene != null && cursor == Core.scene.root) break;
            if(Vars.ui != null && (cursor == Vars.ui.hudGroup || cursor == Vars.ui.menuGroup)) break;
            if(isFromHiddenMod(cursor.getClass(), hiddenLoaders)) return true;
            cursor = cursor.parent;
        }
        return false;
    }

    private static ObjectSet<ClassLoader> collectTrustedLoaders(){
        ObjectSet<ClassLoader> trusted = new ObjectSet<ClassLoader>();
        addLoaderChain(HiddenModFilter.class.getClassLoader(), trusted);
        addLoaderChain(Vars.class.getClassLoader(), trusted);
        addLoaderChain(Element.class.getClassLoader(), trusted);
        try{
            addLoaderChain(ClassLoader.getSystemClassLoader(), trusted);
        }catch(Throwable ignored){}
        return trusted;
    }

    private static void addLoaderChain(ClassLoader loader, ObjectSet<ClassLoader> out){
        ClassLoader cursor = loader;
        int depth = 0;
        while(cursor != null && depth++ < MAX_LOADER_DEPTH){
            out.add(cursor);
            try{
                cursor = cursor.getParent();
            }catch(Throwable ignored){
                break;
            }
        }
    }

    private static void addIfForeign(ClassLoader loader, ObjectSet<ClassLoader> trusted,
                                     ObjectSet<ClassLoader> hiddenLoaders){
        if(loader != null && !trusted.contains(loader)){
            hiddenLoaders.add(loader);
        }
    }

    private static boolean isFromHiddenMod(Class<?> cls, ObjectSet<ClassLoader> hiddenLoaders){
        if(cls == null || hiddenLoaders == null || hiddenLoaders.isEmpty()) return false;
        ClassLoader loader;
        try{
            loader = cls.getClassLoader();
        }catch(Throwable ignored){
            return false;
        }
        int depth = 0;
        while(loader != null && depth++ < MAX_LOADER_DEPTH){
            if(hiddenLoaders.contains(loader)) return true;
            try{
                loader = loader.getParent();
            }catch(Throwable ignored){
                break;
            }
        }
        return false;
    }

    private static boolean callbackFromHiddenMod(Object obj, ObjectSet<ClassLoader> hiddenLoaders, int depth){
        if(obj == null || depth > MAX_CALLBACK_DEPTH) return false;

        Class<?> cls = obj.getClass();
        if(isFromHiddenMod(cls, hiddenLoaders)) return true;
        if(depth >= MAX_CALLBACK_DEPTH) return false;

        if(!(obj instanceof EventListener || obj instanceof Runnable
            || obj instanceof Cons || obj instanceof Boolf || obj instanceof Prov)){
            return false;
        }

        Class<?> current = cls;
        while(current != null && current != Object.class){
            String name = current.getName();
            if(name.startsWith("java.") || name.startsWith("javax.")
                || name.startsWith("jdk.") || name.startsWith("sun.")){
                break;
            }
            Field[] fields;
            try{
                fields = current.getDeclaredFields();
            }catch(Throwable ignored){
                break;
            }
            for(int i = 0; i < fields.length; i++){
                Field f = fields[i];
                if(Modifier.isStatic(f.getModifiers())) continue;
                Class<?> fieldType = f.getType();
                if(fieldType.isPrimitive() || fieldType == String.class || fieldType == Class.class) continue;
                if(Element.class.isAssignableFrom(fieldType) || Scene.class.isAssignableFrom(fieldType)) continue;

                Object value;
                try{
                    f.setAccessible(true);
                    value = f.get(obj);
                }catch(Throwable ignored){
                    continue;
                }
                if(value == null || value == obj || value instanceof Element || value instanceof Scene) continue;
                if(callbackFromHiddenMod(value, hiddenLoaders, depth + 1)) return true;
            }
            current = current.getSuperclass();
        }
        return false;
    }
}
