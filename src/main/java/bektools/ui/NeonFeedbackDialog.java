package bektools.ui;

import arc.Core;
import arc.func.Cons;
import arc.graphics.Color;
import arc.scene.ui.Dialog;
import arc.scene.ui.Label;
import arc.scene.ui.TextArea;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import mindustry.Vars;
import mindustry.gen.Icon;

/**
 * Neon's in-app feedback entry: writes one free-form message and submits it as a dedicated
 * PostHog event through the usage reporter.
 *
 * <p>The message is the only user-authored payload. Game/mod version, player name, locale,
 * platform, and the bundled-module snapshot are attached automatically, matching Neon's anonymous
 * usage event; save files and processor programs are never read or uploaded.</p>
 */
public class NeonFeedbackDialog extends Dialog{
    private static final int maxLength = 2000;

    /** Delivers the trimmed message and reports the HTTP result on the application thread. */
    public interface Sender{
        void send(String message, Cons<Boolean> callback);
    }

    private final Sender sender;
    private final TextArea area;
    private final Label status;
    private final TextButton sendButton;

    public NeonFeedbackDialog(Sender sender){
        super("@bektools.feedback.title");
        this.sender = sender;
        float width = Math.min(520f, Core.graphics.getWidth() / 1.2f / Scl.scl(1f));

        cont.add("@bektools.feedback.hint").width(width).wrap().pad(12f);
        cont.row();

        area = new TextArea("");
        area.setMessageText(Core.bundle.get("bektools.feedback.placeholder", ""));
        area.setMaxLength(maxLength);
        area.setPrefRows(6);
        cont.add(area).width(width).height(150f).pad(6f);
        cont.row();

        status = cont.add("").width(width).wrap().pad(4f).get();
        status.setAlignment(Align.center);
        cont.row();

        cont.add("@bektools.feedback.privacy").width(width).wrap().color(Color.lightGray).pad(4f);
        cont.row();

        buttons.defaults().size(Math.min(200f, Core.graphics.getWidth() / 2.4f / Scl.scl(1f)), 50f).pad(4f);
        sendButton = buttons.button("@bektools.feedback.send", Icon.chat, this::submit).get();
        buttons.button("@cancel", Icon.left, this::hide);

        shown(() -> {
            if(Core.scene != null){
                Core.scene.setKeyboardFocus(area);
            }
        });
    }

    private void submit(){
        String message = area.getText() == null ? "" : area.getText().trim();
        if(message.isEmpty()){
            status.setText("@bektools.feedback.empty");
            return;
        }

        if(sender == null){
            status.setText("@bektools.feedback.failed");
            return;
        }

        sendButton.setDisabled(true);
        status.setText("@bektools.feedback.sending");
        sender.send(message, success -> {
            if(Boolean.TRUE.equals(success)){
                hide();
                if(Vars.ui != null){
                    Vars.ui.showInfoFade("@bektools.feedback.sent");
                }
            }else{
                sendButton.setDisabled(false);
                status.setText("@bektools.feedback.failed");
            }
        });
    }
}
