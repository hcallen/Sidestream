package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Sign in to Twitch with a code entered on a phone or computer. */
public class CodeLogin extends Activity {
    static final String EXTRA_SERVICE = "service";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Service service;
    private OAuth auth;
    private OAuth.DeviceCode code;
    private TextView url, codeView, status;
    private android.widget.ImageView qr;
    private volatile boolean done;
    private final Runnable pollRun = this::poll;
    private boolean stopped; // off screen (Home pressed, another app): no asking Twitch every few seconds then
    private boolean asking; // a question to Twitch on its way: one at a time

    static void open(Context c, Service s) {
        c.startActivity(new Intent(c, CodeLogin.class).putExtra(EXTRA_SERVICE, s.name()));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        service = Service.of(getIntent().getStringExtra(EXTRA_SERVICE));
        auth = ((TwitchProvider) Provider.of(Service.TWITCH)).auth();

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(Ui.dp(this, 48), Ui.dp(this, 24), Ui.dp(this, 48), Ui.dp(this, 24));
        TextView title = Ui.title(this, I18n.f("Sign in to %s", service.label));
        col.addView(title);
        TextView step = Ui.text(this, "On your phone or computer, go to", Sp.NAME, Ui.MUTED, false);
        step.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 4));
        col.addView(step);
        url = Ui.text(this, "…", Sp.HEAD, Ui.TEXT, true);
        col.addView(url);
        TextView step2 = Ui.text(this, "and enter this code", Sp.NAME, Ui.MUTED, false);
        step2.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 4));
        col.addView(step2);
        codeView = Ui.text(this, "", 44, service.color, true);
        codeView.setLetterSpacing(0.12f);
        col.addView(codeView);
        qr = new android.widget.ImageView(this);
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 140));
        qp.topMargin = Ui.dp(this, 18);
        col.addView(qr, qp);
        TextView scan = Ui.text(this, "or scan this with your phone", Sp.TEXT, Ui.MUTED, false);
        scan.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(scan);
        status = Ui.text(this, "", Sp.TEXT, Ui.MUTED, false); // getting the code is the pill's
        status.setPadding(0, Ui.dp(this, 20), 0, 0);
        col.addView(status);
        setContentView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        start();
    }

    private void start() {
        ProgressPill pill = ProgressPill.of(this);
        pill.begin("code", I18n.t("Getting a code…"));
        io.execute(() -> {
            try {
                OAuth.DeviceCode c = auth.start();
                main.post(() -> {
                    pill.end("code");
                    if (done || isFinishing() || isDestroyed()) return;
                    code = c;
                    url.setText(c.verifyUrl.replaceFirst("^https?://(www\\.)?", "").replaceFirst("\\?.*$", ""));
                    codeView.setText(c.userCode);
                    String link = J.first(c.verifyUrlComplete, c.verifyUrl);
                    if (!link.isEmpty()) qr.setImageBitmap(PhoneLink.qr(link, Ui.dp(this, 140)));
                    status.setText(I18n.t("Waiting for you to enter the code…"));
                    main.postDelayed(pollRun, c.intervalSec * 1000L);
                });
            } catch (Http.HttpError e) {
                main.post(() -> {
                    pill.end("code");
                    status.setText(I18n.f("Couldn't start sign-in: %s", OAuth.friendlyError(e)));
                });
            } catch (Exception e) {
                main.post(() -> {
                    pill.end("code");
                    status.setText(I18n.f("Couldn't start sign-in: %s", e.getMessage()));
                });
            }
        });
    }

    private void poll() {
        if (done || stopped || asking || isFinishing() || code == null) return; // back on screen, onStart asks again
        if (System.currentTimeMillis() > code.expiresAt) {
            status.setText(I18n.t("The code expired."));
            start();
            return;
        }
        asking = true;
        io.execute(() -> {
            try {
                if (!auth.poll(code)) {
                    main.post(() -> {
                        asking = false;
                        if (!stopped) main.postDelayed(pollRun, code.intervalSec * 1000L);
                    });
                    return;
                }
                done = true;
                try {
                    ((TwitchProvider) Provider.of(Service.TWITCH)).loadUser();
                } catch (Exception ignored) {
                }
                final String msg = "Signed in to Twitch. To follow the same channels here, go to Settings ▶ Twitch ▶ Import my follows.";
                main.post(() -> {
                    if (isFinishing() || isDestroyed() || auth.generation() != code.generation) return;
                    Ui.notice(this, I18n.t(msg));
                    if (!isFinishing() && !isDestroyed()) finish();
                });
            } catch (Exception e) {
                main.post(() -> {
                    asking = false;
                    status.setText(I18n.f("%s Press Back and try again.", e.getMessage()));
                });
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (stopped) {
            stopped = false;
            main.removeCallbacks(pollRun);
            main.post(pollRun); // at once: the code may have been entered meanwhile (one already asking: skipped)
        }
    }

    @Override
    protected void onStop() {
        stopped = true;
        main.removeCallbacks(pollRun);
        super.onStop();
    }

    @Override
    public void finish() {
        if (code != null) code.cancel();
        super.finish();
    }

    @Override
    protected void onDestroy() {
        if (code != null) code.cancel();
        done = true;
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }
}
