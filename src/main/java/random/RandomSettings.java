package random;

import arc.Core;
import mindustry.ui.dialogs.SettingsMenuDialog;

/** Settings for the client-only Random presentation layer. */
public final class RandomSettings{
    public static final String TEXT = "random-text";
    public static final String TEXTURE = "random-texture";
    public static final String CLIENT_SEED = "random-client-seed";
    public static final String BUNDLED_MENU_BUTTON = "random-bundled-menu-button";

    private RandomSettings(){
    }

    public static void registerDefaults(){
        if(Core.settings == null) return;
        Core.settings.defaults(TEXT, false, TEXTURE, false, CLIENT_SEED, "", BUNDLED_MENU_BUTTON, false);
    }

    public static void build(SettingsMenuDialog.SettingsTable table){
        table.checkPref(TEXT, false);
        table.checkPref(TEXTURE, false);
    }

    public static boolean textEnabled(){
        return Core.settings != null && Core.settings.getBool(TEXT, false);
    }

    public static boolean textureEnabled(){
        return Core.settings != null && Core.settings.getBool(TEXTURE, false);
    }

    public static boolean bundledMenuButtonEnabled(){
        return Core.settings != null && Core.settings.getBool(BUNDLED_MENU_BUTTON, false);
    }
}
