package foreignservertranslator;

import arc.Core;
import arc.Events;
import arc.func.Cons;
import arc.struct.ObjectMap;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.game.MapObjectives.MapObjective;
import mindustry.game.MapObjectives.ObjectiveMarker;
import mindustry.game.MapObjectives.ShapeTextMarker;
import mindustry.game.MapObjectives.TextMarker;

public final class MarkerTranslator{
    private static final long[] retryBackoffMillis = {5_000L, 15_000L, 60_000L};
    private static final int maxRetryAttempts = retryBackoffMillis.length;
    private static final ObjectMap<String, Object> inFlightRequests = new ObjectMap<>();
    private static final ObjectMap<String, RetryState> retryStates = new ObjectMap<>();
    private static final ObjectMap<ObjectiveMarker, String> originalTexts = new ObjectMap<>();
    private static boolean installed;

    private MarkerTranslator(){
    }

    public static void init(){
    }

    public static void install(){
        if(installed) return;
        installed = true;

        Events.run(EventType.Trigger.draw, () -> {
            if(!TranslatorFeature.hasMarkedForeignServer()) return;
            try{
                for(ObjectiveMarker marker : Vars.state.markers){
                    updateMarker(marker);
                }
            }catch(Throwable ignored){
                // markers may be removed during iteration
            }

            if(Vars.state.rules.objectives != null){
                try{
                    for(MapObjective objective : Vars.state.rules.objectives){
                        for(ObjectiveMarker marker : objective.markers){
                            updateMarker(marker);
                        }
                    }
                }catch(Throwable ignored){
                    // objectives may be modified during iteration
                }
            }
        });

        Events.on(EventType.WorldLoadEvent.class, e -> {
            originalTexts.clear();
            retryStates.clear();
        });
        Events.on(EventType.ResetEvent.class, e -> {
            originalTexts.clear();
            retryStates.clear();
        });
    }

    public static boolean shouldTranslate(String text){
        if(!TranslatorFeature.shouldTranslateWorldText(text)) return false;
        String trimmed = TranslatorFeature.stripIncomingHint(text).trim();
        return !trimmed.isEmpty() && trimmed.length() >= 2;
    }

    public static void translateMarker(String text, String targetLanguage, Cons<String> success, Cons<Throwable> failure){
        String server = currentServerKey();
        String sourceText = TranslatorFeature.stripIncomingHint(text);
        String sourceLanguage = TranslatorFeature.worldTextSourceLanguage(text);
        String target = targetLanguage == null || targetLanguage.trim().isEmpty() ? "en" : targetLanguage.trim();
        String cacheSource = sourceLanguage.isEmpty() ? "auto" : sourceLanguage;

        String cached = TranslatorCache.getTranslation(server, cacheSource, target, sourceText);
        if(cached != null && !cached.isEmpty()){
            success.get(cached);
            return;
        }

        String requestKey = server + "|" + cacheSource + "|" + target + "|" + sourceText;
        if(inFlightRequests.containsKey(requestKey) || !canAttempt(requestKey)) return;

        inFlightRequests.put(requestKey, Boolean.TRUE);
        MarkerTranslationService.translate(sourceText, target, translated -> {
            inFlightRequests.remove(requestKey);
            retryStates.remove(requestKey);
            TranslatorCache.putTranslation(server, cacheSource, target, sourceText, translated);
            success.get(translated);
        }, error -> {
            inFlightRequests.remove(requestKey);
            recordFailure(requestKey);
            Log.warn("ForeignServerTranslator marker translation failed: @", error.getMessage());
            failure.get(error);
        });
    }

    private static boolean canAttempt(String requestKey){
        RetryState state = retryStates.get(requestKey);
        if(state == null) return true;
        if(state.failures > maxRetryAttempts) return false;
        return Time.millis() >= state.nextAllowedAtMillis;
    }

    private static void recordFailure(String requestKey){
        RetryState state = retryStates.get(requestKey);
        if(state == null){
            state = new RetryState();
            retryStates.put(requestKey, state);
        }
        state.failures++;
        if(state.failures > maxRetryAttempts){
            state.nextAllowedAtMillis = Long.MAX_VALUE;
        }else{
            state.nextAllowedAtMillis = Time.millis() + retryBackoffMillis[state.failures - 1];
        }
    }

    private static void updateMarker(ObjectiveMarker marker){
        if(marker instanceof TextMarker){
            updateTextMarker((TextMarker)marker);
        }else if(marker instanceof ShapeTextMarker){
            updateShapeTextMarker((ShapeTextMarker)marker);
        }
    }

    private static void updateTextMarker(TextMarker marker){
        updateMarkerText(marker, marker.text, marker::setText);
    }

    private static void updateShapeTextMarker(ShapeTextMarker marker){
        updateMarkerText(marker, marker.text, marker::setText);
    }

    private static void updateMarkerText(ObjectiveMarker marker, String currentText, MarkerTextSetter setter){
        String original = originalTexts.get(marker);
        if(original == null){
            original = currentText;
            originalTexts.put(marker, currentText);
        }else if(currentText != null && !currentText.equals(original) && !currentText.equals(TranslatorCache.getTranslation(currentServerKey(), "auto", currentTargetLanguage(), original))){
            original = currentText;
            originalTexts.put(marker, currentText);
        }

        if(!shouldTranslate(original)) return;

        String target = currentTargetLanguage();
        String sourceText = TranslatorFeature.stripIncomingHint(original);
        String sourceLanguage = TranslatorFeature.worldTextSourceLanguage(original);
        String cacheSource = sourceLanguage.isEmpty() ? "auto" : sourceLanguage;
        String cached = TranslatorCache.getTranslation(currentServerKey(), cacheSource, target, sourceText);
        if(cached != null && !cached.isEmpty()){
            if(!cached.equals(currentText)) setter.set(cached, false);
            return;
        }

        translateMarker(original, target, translated -> setter.set(translated, false), error -> {});
    }

    private static String currentServerKey(){
        String key = TranslatorFeature.selectedServerKey();
        return key == null ? "" : key;
    }

    private static String currentTargetLanguage(){
        String target = Core.settings.getString(TranslatorFeature.incomingLanguageKey, "zh-Hans").trim();
        return target.isEmpty() ? "zh-Hans" : target;
    }

    private interface MarkerTextSetter{
        void set(String text, boolean fetch);
    }

    private static final class RetryState{
        int failures;
        long nextAllowedAtMillis;
    }
}
