package radialbuildmenu;

import bektools.update.ReleaseUpdateCheck;
import bektools.update.StandaloneUpdateCheck.Timestamp;

final class GithubUpdateCheck{
    private static final ReleaseUpdateCheck check = new ReleaseUpdateCheck(
        "Radial-Build-Menu-hud-", "radial-build-menu", "rbm-updatecheck", Timestamp.ATTEMPT
    );

    private GithubUpdateCheck(){
    }

    static void applyDefaults(){
        check.applyDefaults();
    }

    static String enabledKey(){
        return check.enabledKey();
    }

    static String showDialogKey(){
        return check.showDialogKey();
    }

    static void checkOnce(){
        check.checkOnce();
    }
}
