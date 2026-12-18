package bektools;

import arc.Core;
import arc.Events;
import arc.graphics.Texture;
import arc.graphics.g2d.TextureAtlas;
import arc.graphics.g2d.TextureAtlas.AtlasRegion;
import mindustry.Vars;
import mindustry.core.GameState;
import mindustry.core.GameState.State;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.ResetEvent;
import mindustry.game.EventType.StateChangeEvent;
import mindustry.mod.DataImagePacker;
import mindustry.mod.DataManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Random;

public final class DataImagePackerCompatTest{
    private static final Field managerPacker = field(DataManager.class, "packer");
    private static final Field patchAtlas = field(DataImagePacker.class, "patchAtlas");

    private DataImagePackerCompatTest(){
    }

    public static void main(String[] args) throws Exception{
        TextureAtlas originalAtlas = Core.atlas;
        GameState originalState = Vars.state;
        try{
            testTransferAndSafeUnload();
            testLifecycleHooks();
            testMultipleClassLoaders();
        }finally{
            Events.clear();
            Core.atlas = originalAtlas;
            Vars.state = originalState;
        }
        System.out.println("DataImagePackerCompatTest passed");
    }

    private static void testTransferAndSafeUnload() throws Exception{
        Random random = new Random(0xA71A5L);
        for(int trial = 0; trial < 128; trial++){
            Core.atlas = new TextureAtlas();
            DataManager manager = new DataManager();
            DataImagePacker original = packer(manager);
            TextureAtlas patch = new TextureAtlas();
            MockTexture other = new MockTexture();
            AtlasRegion unrelated = Core.atlas.addRegion("base", other, 0, 0, 1, 1);
            int count = trial % 33;
            MockTexture[] owned = new MockTexture[count];
            AtlasRegion[] expected = new AtlasRegion[count];
            for(int i = 0; i < count; i++){
                // Several names can refer to one texture. A newer mapping can reuse its name.
                owned[i] = i > 0 && random.nextBoolean() ? owned[random.nextInt(i)] : new MockTexture();
                patch.addRegion("patch-" + i, owned[i], 0, 0, 1, 1);
            }
            Core.atlas.getTextures().addAll(patch.getTextures());
            Core.atlas.getRegionMap().putAll(patch.getRegionMap());
            for(int i = 0; i < count; i++){
                String name = "patch-" + i;
                switch(random.nextInt(4)){
                    case 0 -> Core.atlas.getRegionMap().remove(name);
                    case 1, 2 -> {
                        MockTexture texture = random.nextBoolean() ? owned[i] : other;
                        expected[i] = new AtlasRegion(texture, 0, 0, 1, 1);
                        expected[i].name = name;
                        Core.atlas.getRegionMap().put(name, expected[i]);
                    }
                }
            }
            patchAtlas.set(original, patch);
            String context = " (trial " + trial + ")";
            check(DataImagePackerCompat.install(manager), "install" + context);
            DataImagePacker safe = packer(manager);
            check(safe != original && patchAtlas.get(original) == null, "old packer retained ownership" + context);
            check(patchAtlas.get(safe) == patch, "patch was not transferred" + context);
            for(int repeat = 0; repeat < 3; repeat++){
                safe.unload();
                check(patchAtlas.get(safe) == null, "safe packer retained disposed patch" + context);
                check(Core.atlas.getRegionMap().get("base") == unrelated, "unrelated region removed" + context);
                check(other.disposeCount == 0 && Core.atlas.getTextures().contains(other), "unrelated texture" + context);
                for(int i = 0; i < count; i++){
                    check(!Core.atlas.getTextures().contains(owned[i]), "owned texture retained" + context);
                    check(owned[i].disposeCount == 1, "expected one dispose" + context);
                    check(Core.atlas.getRegionMap().get("patch-" + i) == expected[i], "region " + i + context);
                }
            }
        }
    }

    private static void testLifecycleHooks() throws Exception{
        Events.clear();
        Vars.state = new GameState();
        DataImagePackerCompat.installHooks();
        check(DataImagePackerCompat.isInstalled(Vars.state.data), "initial GameState was not protected");

        DataImagePacker initialSafe = packer(Vars.state.data);
        DataImagePackerCompat.installHooks();
        check(packer(Vars.state.data) == initialSafe, "repeat installation replaced an existing safe packer");

        managerPacker.set(Vars.state.data, new DataImagePacker());
        Events.fire(new ClientLoadEvent());
        check(DataImagePackerCompat.isInstalled(Vars.state.data), "ClientLoadEvent did not repair the packer");

        managerPacker.set(Vars.state.data, new DataImagePacker());
        Events.fire(new ResetEvent());
        check(DataImagePackerCompat.isInstalled(Vars.state.data), "ResetEvent did not protect the old GameState");

        Vars.state = new GameState();
        check(!DataImagePackerCompat.isInstalled(Vars.state.data), "a fresh GameState unexpectedly reused the safe packer");
        Events.fire(new StateChangeEvent(State.playing, State.menu));
        check(DataImagePackerCompat.isInstalled(Vars.state.data), "StateChangeEvent did not protect the new GameState");
    }

    private static void testMultipleClassLoaders() throws Exception{
        DataManager manager = new DataManager();
        check(DataImagePackerCompat.install(manager), "primary class loader did not install the safe packer");
        DataImagePacker primarySafe = packer(manager);

        URL classes = DataImagePackerCompat.class.getProtectionDomain().getCodeSource().getLocation();
        try(CompatClassLoader loader = new CompatClassLoader(classes, DataImagePackerCompatTest.class.getClassLoader())){
            Class<?> compat = Class.forName("bektools.DataImagePackerCompat", true, loader);
            Method install = compat.getDeclaredMethod("install", DataManager.class);
            install.setAccessible(true);

            check(Boolean.TRUE.equals(install.invoke(null, manager)), "second class loader rejected the existing safe packer");
            check(packer(manager) == primarySafe, "second class loader replaced an existing safe packer");

            managerPacker.set(manager, new DataImagePacker());
            check(Boolean.TRUE.equals(install.invoke(null, manager)), "second class loader could not install its safe packer");
            DataImagePacker secondarySafe = packer(manager);
            check(secondarySafe != primarySafe, "second class loader did not install a new packer when required");
            check(DataImagePackerCompat.install(manager), "primary class loader rejected the second safe packer");
            check(packer(manager) == secondarySafe, "primary class loader replaced the second safe packer");
        }
    }

    private static DataImagePacker packer(DataManager manager) throws IllegalAccessException{
        return (DataImagePacker)managerPacker.get(manager);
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

    private static final class MockTexture extends Texture{
        int disposeCount;

        MockTexture(){
            super();
        }

        @Override
        public void dispose(){
            disposeCount++;
        }
    }

    private static final class CompatClassLoader extends URLClassLoader{
        CompatClassLoader(URL classes, ClassLoader parent){
            super(new URL[]{classes}, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException{
            if(name.equals("bektools.DataImagePackerCompat") || name.startsWith("bektools.DataImagePackerCompat$")){
                synchronized(getClassLoadingLock(name)){
                    Class<?> loaded = findLoadedClass(name);
                    if(loaded == null) loaded = findClass(name);
                    if(resolve) resolveClass(loaded);
                    return loaded;
                }
            }
            return super.loadClass(name, resolve);
        }
    }
}
