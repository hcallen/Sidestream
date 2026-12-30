package app.rewind;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Saved values kept in memory, so a test can run {@link Store} itself: each file by name, as Android keeps them
 * (getAll() is a copy, a value put is there at once), counting how often each file was written.
 */
final class FakePrefs implements SharedPreferences {
    private final Map<String, Object> values = new HashMap<>();
    /** How many times something was saved to this file (each one rewrites the whole file on a TV). */
    int writes;
    /** How many times the whole file was read (getAll: a copy of everything in it). */
    int reads;
    /** Nothing can be saved (the storage is full, say): commit() says so. */
    volatile boolean full;
    /** What the next save fails with, once. */
    volatile Error fails;
    /** Run once, right after that key is next read: for doing something "in between" a read and a save. */
    private String hookKey;
    private Runnable hook;

    void afterNextRead(String key, Runnable then) {
        hookKey = key;
        hook = then;
    }

    private void read(String key) {
        Runnable h;
        synchronized (this) {
            if (hook == null || !key.equals(hookKey)) return;
            h = hook;
            hook = null;
        }
        h.run();
    }

    /**
     * Runs {@code other} on a second thread at the moment {@code first} has read {@code key} and not yet saved: it gets
     * 300 ms to finish in between (it can't when both take the same lock: then it runs after), and has finished on return.
     */
    void inBetween(String key, Runnable first, Runnable other) throws InterruptedException {
        Thread t = new Thread(other);
        afterNextRead(key, () -> {
            t.start();
            try {
                t.join(300);
            } catch (InterruptedException ignored) {
            }
        });
        first.run();
        if (t.getState() == Thread.State.NEW) throw new IllegalStateException(key + " was never read");
        t.join();
    }

    /** A Context whose saved files are these, one per name: all a Store needs. */
    static final class App extends ContextWrapper {
        private final Map<String, FakePrefs> files = new HashMap<>();
        /** Where its files and cache folders are, for code that saves files too (null: it has none). */
        private final java.io.File dir;

        App() {
            this(null);
        }

        App(java.io.File dir) {
            super(null);
            this.dir = dir;
        }

        @Override
        public java.io.File getFilesDir() {
            return folder("files");
        }

        @Override
        public java.io.File getCacheDir() {
            return folder("cache");
        }

        private java.io.File folder(String name) {
            if (dir == null) throw new IllegalStateException("made without folders");
            java.io.File f = new java.io.File(dir, name);
            //noinspection ResultOfMethodCallIgnored
            f.mkdirs();
            return f;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return file(name);
        }

        FakePrefs file(String name) {
            FakePrefs p = files.get(name);
            if (p == null) files.put(name, p = new FakePrefs());
            return p;
        }
    }

    /** A Store over empty files, as on a first run (the once-per-run checks run again for it). */
    static Store store(Context app) {
        Store.invalidateCaches();
        return new Store(app);
    }

    @Override
    public synchronized Map<String, ?> getAll() {
        reads++;
        return new HashMap<>(values);
    }

    @Override
    public String getString(String key, String def) {
        Object v;
        synchronized (this) {
            v = values.get(key);
        }
        read(key); // after the value was taken: what happens now is "in between"
        return v instanceof String ? (String) v : def;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(String key, Set<String> def) {
        Object v;
        synchronized (this) {
            v = values.get(key);
        }
        read(key);
        return v instanceof Set ? (Set<String>) v : def;
    }

    @Override
    public synchronized int getInt(String key, int def) {
        Object v = values.get(key);
        return v instanceof Integer ? (Integer) v : def;
    }

    @Override
    public synchronized long getLong(String key, long def) {
        Object v = values.get(key);
        return v instanceof Long ? (Long) v : def;
    }

    @Override
    public synchronized float getFloat(String key, float def) {
        Object v = values.get(key);
        return v instanceof Float ? (Float) v : def;
    }

    @Override
    public synchronized boolean getBoolean(String key, boolean def) {
        Object v = values.get(key);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    @Override
    public synchronized boolean contains(String key) {
        return values.containsKey(key);
    }

    @Override
    public Editor edit() {
        return new Edit();
    }

    @Override
    public synchronized void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
        listeners.add(l);
    }

    @Override
    public synchronized void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
        listeners.remove(l);
    }

    private final Set<OnSharedPreferenceChangeListener> listeners = new HashSet<>();

    private final class Edit implements Editor {
        private final Map<String, Object> put = new HashMap<>();
        private final Set<String> removed = new HashSet<>();
        private boolean clear;

        private Editor set(String key, Object v) {
            if (v == null) return remove(key);
            removed.remove(key);
            put.put(key, v);
            return this;
        }

        @Override
        public Editor putString(String key, String v) {
            return set(key, v);
        }

        @Override
        public Editor putStringSet(String key, Set<String> v) {
            return set(key, v == null ? null : new HashSet<>(v));
        }

        @Override
        public Editor putInt(String key, int v) {
            return set(key, v);
        }

        @Override
        public Editor putLong(String key, long v) {
            return set(key, v);
        }

        @Override
        public Editor putFloat(String key, float v) {
            return set(key, v);
        }

        @Override
        public Editor putBoolean(String key, boolean v) {
            return set(key, v);
        }

        @Override
        public Editor remove(String key) {
            put.remove(key);
            removed.add(key);
            return this;
        }

        @Override
        public Editor clear() {
            clear = true;
            return this;
        }

        @Override
        public boolean commit() {
            Set<String> changed = new HashSet<>(); // only values that really differ are told about, as Android does
            Set<OnSharedPreferenceChangeListener> told;
            Error failure = fails;
            fails = null;
            if (failure != null) throw failure;
            if (full) return false;
            synchronized (FakePrefs.this) {
                if (clear) values.clear(); // first, as Android does
                for (String k : removed) if (values.remove(k) != null) changed.add(k);
                for (Map.Entry<String, Object> e : put.entrySet()) if (!e.getValue().equals(values.put(e.getKey(), e.getValue()))) changed.add(e.getKey());
                writes++;
                told = new HashSet<>(listeners);
            }
            for (OnSharedPreferenceChangeListener l : told) for (String k : changed) l.onSharedPreferenceChanged(FakePrefs.this, k);
            return true;
        }

        @Override
        public void apply() {
            commit();
        }
    }
}
