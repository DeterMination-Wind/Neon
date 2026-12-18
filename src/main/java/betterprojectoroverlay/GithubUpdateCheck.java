package betterprojectoroverlay;

import bektools.update.LatestUpdateCheck;
import bektools.update.StandaloneUpdateCheck.Timestamp;

public final class GithubUpdateCheck{
    private static final LatestUpdateCheck check = new LatestUpdateCheck(
        "BetterProjectorOverlay", "betterprojectoroverlay", "bpo-updatecheck", Timestamp.ATTEMPT, "mod.json"
    );

    private GithubUpdateCheck(){
    }

    public static void applyDefaults(){
        check.applyDefaults();
    }

    public static String enabledKey(){
        return check.enabledKey();
    }

    public static String showDialogKey(){
        return check.showDialogKey();
    }

    public static void checkOnce(){
        check.checkOnce();
    }
}
