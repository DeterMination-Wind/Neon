package logicsugar.assist.ts.ui;

import arc.ApplicationListener;
import arc.Core;
import arc.files.Fi;
import arc.freetype.FreeTypeFontGenerator;
import arc.freetype.FreeTypeFontGenerator.FreeTypeFontParameter;
import arc.graphics.Texture;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.TextureRegion;
import arc.scene.ui.layout.Scl;
import arc.struct.Seq;
import mindustry.ui.Fonts;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dynamic FreeType vector font cache for {@link CodeTextArea} and {@link CodeGutter}.
 * Generates crisp incremental rasterized fonts directly from Mindustry's bundled
 * {@code fonts/font.woff} vector outlines at the requested zoom level (up to 600%),
 * avoiding blurry bitmap upscaling while bounding GPU texture memory via an LRU cache.
 *
 * <p>Handles Android EGL context loss/recovery by listening for {@link ApplicationListener#resume()}
 * as well as validating GL context identity and texture handles on cache hits, disposing stale
 * atlases and lazily re-rasterizing on demand.</p>
 */
public final class TsVectorFontCache{
    private static int generation = 0;
    public static int generation(){ return generation; }
    private static final String VECTOR_FONT_PATH = "fonts/font.woff";
    private static final float BASE_PX = 18f;
    private static final int MIN_PX = 10;
    private static final int MAX_RASTER_PX = 128;
    private static final int MAX_CACHED_SIZES = 6;

    private static FreeTypeFontGenerator generator;
    private static boolean generatorFailed = false;
    private static boolean lifecycleHookInstalled = false;
    private static Object lastGlContext;
    private static final LinkedHashMap<Integer, Font> cache = new LinkedHashMap<>(8, 0.75f, true);

    private TsVectorFontCache(){}

    /**
     * Disposes and clears all cached vector fonts so they are freshly rasterized into valid GL
     * textures on the next {@link #get(float)} call (e.g. after Android EGL context recreation).
     */
    public static void invalidateAll(){
        generation++;
        for(Font old : cache.values()){
            if(old != null && old != Fonts.def){
                try{ old.dispose(); }catch(Throwable ignored){}
            }
        }
        cache.clear();
        generatorFailed = false;
    }

    private static void ensureLifecycleHook(){
        if(lifecycleHookInstalled || Core.app == null) return;
        lifecycleHookInstalled = true;
        try{
            Core.app.addListener(new ApplicationListener(){
                @Override
                public void init(){
                }

                @Override
                public void resize(int width, int height){
                }

                @Override
                public void update(){
                }

                @Override
                public void pause(){
                }

                @Override
                public void resume(){
                    invalidateAll();
                }

                @Override
                public void dispose(){
                    invalidateAll();
                    if(generator != null){
                        try{ generator.dispose(); }catch(Throwable ignored){}
                        generator = null;
                    }
                }

                @Override
                public void exit(){
                }

                @Override
                public void fileDropped(Fi file){
                }
            });
        }catch(Throwable ignored){
        }
    }

    private static boolean hasInvalidTextures(Font font){
        if(font == null) return true;
        try{
            Seq<TextureRegion> regions = font.getRegions();
            if(regions == null || regions.size == 0) return true;
            for(int i = 0; i < regions.size; i++){
                TextureRegion region = regions.get(i);
                Texture tex = region == null ? null : region.texture;
                if(tex == null) return true;
                int handle = tex.getTextureObjectHandle();
                if(handle <= 0) return true;
                if(Core.gl != null && !Core.gl.glIsTexture(handle)) return true;
            }
        }catch(Throwable ignored){
            return true;
        }
        return false;
    }

    /**
     * Returns a crisp vector-rasterized {@link Font} matching {@code zoomScale} (0.60 .. 6.00)
     * and the current UI {@link Scl#scl(float)}. Falls back cleanly to {@link Fonts#def} in
     * headless tests or environments without FreeType.
     */
    public static Font get(float zoomScale){
        if(Core.files == null || Core.graphics == null || generatorFailed){
            return Fonts.def;
        }
        ensureLifecycleHook();

        // Detect GL context swap (e.g., Android EGL surface recreation).
        if(Core.gl != null && lastGlContext != null && lastGlContext != Core.gl){
            invalidateAll();
        }
        if(Core.gl != null){
            lastGlContext = Core.gl;
        }

        float safeZoom = zoomScale > 0.05f ? zoomScale : 1.0f;
        float uiMul = Math.max(0.5f, Scl.scl(1f));
        float desiredPx = BASE_PX * uiMul * safeZoom;

        // Quantize to 2px buckets so wheel zooming reuses cached textures cleanly.
        int rasterPx = Math.max(MIN_PX, Math.min(MAX_RASTER_PX, ((Math.round(desiredPx) + 1) / 2) * 2));
        float residualScale = desiredPx / (float)rasterPx;

        Font font = cache.get(rasterPx);
        if(font != null && hasInvalidTextures(font)){
            invalidateAll();
            font = null;
        }
        if(font == null){
            font = createVectorFont(rasterPx);
            if(font == null){
                return Fonts.def;
            }
            cache.put(rasterPx, font);
            evictIfNeeded(rasterPx);
        }

        // Keep scale exact if desiredPx exceeded MAX_RASTER_PX (e.g. 600% on HiDPI)
        float applyScale = (Math.abs(residualScale - 1f) < 0.03f) ? 1f : residualScale;
        if(Math.abs(font.getData().scaleX - applyScale) > 0.005f || Math.abs(font.getData().scaleY - applyScale) > 0.005f){
            font.getData().setScale(applyScale, applyScale);
        }
        font.getData().markupEnabled = false;
        return font;
    }

    private static Font createVectorFont(int pixelSize){
        try{
            if(generator == null){
                Fi file = Core.files.internal(VECTOR_FONT_PATH);
                if(file == null || !file.exists()){
                    generatorFailed = true;
                    return null;
                }
                generator = new FreeTypeFontGenerator(file);
            }
            FreeTypeFontParameter param = new FreeTypeFontParameter();
            param.size = pixelSize;
            param.incremental = true;
            param.characters = "\u0000 ";
            param.minFilter = Texture.TextureFilter.linear;
            param.magFilter = Texture.TextureFilter.linear;
            param.genMipMaps = false;

            Font font = generator.generateFont(param);
            font.setUseIntegerPositions(false);
            font.getData().markupEnabled = false;
            return font;
        }catch(Throwable t){
            generatorFailed = true;
            return null;
        }
    }

    private static void evictIfNeeded(int keepKey){
        generation++;
        while(cache.size() > MAX_CACHED_SIZES){
            Iterator<Map.Entry<Integer, Font>> it = cache.entrySet().iterator();
            if(!it.hasNext()) break;
            Map.Entry<Integer, Font> eldest = it.next();
            if(eldest.getKey() == keepKey) break;
            Font old = eldest.getValue();
            it.remove();
            if(old != null && old != Fonts.def){
                try{ old.dispose(); }catch(Throwable ignored){}
            }
        }
    }
}
