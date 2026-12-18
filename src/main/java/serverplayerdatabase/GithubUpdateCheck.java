package serverplayerdatabase;

import bektools.update.LatestUpdateCheck;
import bektools.update.StandaloneUpdateCheck.Timestamp;

final class GithubUpdateCheck{
    private static final LatestUpdateCheck check = new LatestUpdateCheck(
        "ServerPlayerDataBase", "server-player-database", "spdb-updatecheck", Timestamp.ATTEMPT, "mod.json"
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
