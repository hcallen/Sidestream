package app.rewind;

import android.app.Activity;
import android.os.Handler;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;

/** When a past stream ends: offers the channel's next stream and starts it after a few seconds. */
final class Next {
    private static final long AFTER_MS = 10_000;

    /** {@code over}: the stream is still at its end (played again or moved back meanwhile, it isn't offered another). */
    static boolean eligible(boolean finished, boolean active, boolean focused, boolean over) {
        return !finished && active && focused && over;
    }

    private Next() {
    }

    static void offer(StreamView source, Video done, BooleanSupplier over, Store store, ExecutorService io, Handler main) {
        Activity a = source.a;
        final BooleanSupplier due = () -> eligible(source.isFinishing(), source.leads(), a.hasWindowFocus(), over.getAsBoolean());
        io.execute(() -> {
            Video chanNext = null;
            try {
                List<Video> list = Provider.of(done.service).videos(Ui.channelOf(done));
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).id.equals(done.id)) {
                        // Newest first: the next stream is the one before it in the list.
                        for (int j = i - 1; j >= 0; j--) if (!list.get(j).live) {
                            chanNext = list.get(j);
                            break;
                        }
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
            Video wlNext = null;
            for (Video w : store.watchLater()) {
                if (!w.key().equalsIgnoreCase(done.key()) && (chanNext == null || !w.key().equalsIgnoreCase(chanNext.key()))) {
                    wlNext = w;
                    break;
                }
            }
            final Video primary = chanNext != null ? chanNext : wlNext;
            final Video secondary = chanNext != null ? wlNext : null;
            final boolean primaryFromWl = chanNext == null;
            if (primary == null) return;
            main.post(() -> {
                if (!due.getAsBoolean() || Sheet.isOpen(a)) return;
                final boolean[] cancelled = {false};
                java.util.function.Consumer<Video> open = v -> {
                    if (!eligible(source.isFinishing(), source.leads(), a.hasWindowFocus(), true)) return; // chosen: it opens
                    cancelled[0] = true;
                    Sheet.close(a);
                    Store.Progress p = store.get(v);
                    Ui.startVideo(a, v, p != null && p.resumable() ? p.positionMs : 0);
                };
                Runnable autoPlay = () -> {
                    if (cancelled[0] || !due.getAsBoolean()) return;
                    open.accept(primary);
                };
                String heading = primaryFromWl ? "Up next in Watch later" : I18n.f("Up next from %s", primary.channelName);
                Sheet.show(a, heading, rows -> {
                    rows.add(new Sheet.Row("▶  " + primary.title,
                            I18n.sentences(primaryFromWl ? primary.channelName : "", I18n.t("Starts in 10 seconds")),
                            () -> open.accept(primary), false).named());
                    if (secondary != null) {
                        rows.add(new Sheet.Row(I18n.f("🕒  Watch later: %s", secondary.title), secondary.channelName,
                                () -> open.accept(secondary), false).namedValue());
                    }
                    rows.add(new Sheet.Row("✕  Don't play it", null, () -> cancelled[0] = true, false));
                }).onClose(() -> cancelled[0] = true);
                main.postDelayed(autoPlay, AFTER_MS);
            });
        });
    }
}
