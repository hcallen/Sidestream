package app.rewind;

import android.content.Context;
import android.webkit.WebView;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;

import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * Even volume (Settings ▶ Playback): loud and quiet streams play at about the same volume. The level is measured
 * over a few seconds and a gain moves slowly towards a target (quick to turn down, slow to turn up, held through
 * silence), and a limiter keeps peaks from clipping. Sidestream's own player runs it as an audio processor; the sites'
 * players (in WebViews, often in another site's frame) run the same steps in Web Audio, from a script added to
 * every frame of the page (its timer runs only while the setting is on).
 */
final class EvenVolume {
    /** The setting, read on the audio thread: kept here so it isn't read from preferences there. */
    static volatile boolean on;

    /** Target loudness (mean square of the bass-trimmed signal, dBFS; about −17 LUFS), most it turns up and down, in dB. */
    private static final float TARGET_DB = -22f, MAX_UP_DB = 12f, MAX_DOWN_DB = -15f;
    /** Quieter than this (or 20 dB under the running level) is a pause: it isn't measured. */
    private static final double GATE = 1e-5;

    private EvenVolume() {
    }

    /** "+4.5 dB", "−3.0 dB"; "—" before anything is measured. */
    static String label(float db) {
        if (Float.isNaN(db)) return "—";
        float r = Math.round(db * 10) / 10f;
        return (r > 0 ? "+" : r < 0 ? "−" : "") + String.format(Locale.ROOT, "%.1f dB", Math.abs(r));
    }

    /** Sidestream's own player, with the processor in its audio path. */
    @OptIn(markerClass = UnstableApi.class)
    static final class Renderers extends DefaultRenderersFactory {
        final Processor processor = new Processor();

        Renderers(Context c) {
            super(c);
        }

        @Override
        protected AudioSink buildAudioSink(Context c, boolean floatOutput, boolean playbackParams) {
            return new DefaultAudioSink.Builder(c).setEnableFloatOutput(floatOutput).setEnableAudioTrackPlaybackParams(playbackParams)
                    .setAudioProcessors(new AudioProcessor[]{processor}).build();
        }
    }

    /** 16-bit audio (what the player's decoders give); anything else passes by untouched. */
    @OptIn(markerClass = UnstableApi.class)
    static final class Processor extends BaseAudioProcessor {
        private int channels, block;
        private float hpA, envRelease, downRate, upRate;
        private float[] hpIn, hpOut;
        private double blockSum, level = -1;
        private int blockFrames, measured, quietBlocks;
        private float gainDb, gain = 1f, step, env;
        /** The gain now, in dB, for Stream health; NaN before anything is measured. */
        volatile float shownDb = Float.NaN;

        @Override
        protected AudioFormat onConfigure(AudioFormat f) {
            if (f.encoding != C.ENCODING_PCM_16BIT || f.channelCount <= 0 || f.sampleRate <= 0) return AudioFormat.NOT_SET;
            return f;
        }

        @Override
        protected void onFlush() {
            AudioFormat f = inputAudioFormat;
            if (f == AudioFormat.NOT_SET || f.channelCount <= 0) return;
            channels = f.channelCount;
            float rate = f.sampleRate;
            block = Math.max(1, Math.round(rate / 20)); // 50 ms
            float rc = 1f / (2f * (float) Math.PI * 150f);
            hpA = rc / (rc + 1f / rate);
            envRelease = (float) Math.exp(-1.0 / (0.15 * rate));
            downRate = (float) (1 - Math.exp(-0.05 / 0.5));
            upRate = (float) (1 - Math.exp(-0.05 / 3.0));
            hpIn = new float[channels];
            hpOut = new float[channels];
            blockFrames = quietBlocks = 0;
            blockSum = 0;
        }

        @Override
        public void queueInput(ByteBuffer in) {
            int pos = in.position(), limit = in.limit();
            int frames = (limit - pos) / (2 * channels);
            ByteBuffer out = replaceOutputBuffer(frames * 2 * channels);
            if (!on && Math.abs(gain - 1f) < 1e-3f) { // off and settled: as it came
                if (measured != 0 || env != 0 || step != 0 || blockFrames != 0) clearMeter();
                ByteBuffer whole = in.duplicate();
                whole.limit(pos + frames * 2 * channels);
                out.put(whole);
                in.position(pos + frames * 2 * channels);
                out.flip();
                return;
            }
            for (int f = 0; f < frames; f++) {
                int at = pos + f * 2 * channels;
                float peak = 0, sq = 0;
                for (int ch = 0; ch < channels; ch++) {
                    float x = in.getShort(at + ch * 2) / 32768f;
                    float y = hpA * (hpOut[ch] + x - hpIn[ch]);
                    hpIn[ch] = x;
                    hpOut[ch] = y;
                    sq += y;
                    peak = Math.max(peak, Math.abs(x));
                }
                sq /= channels; // downmixed, like Web Audio's analyser
                blockSum += sq * sq;
                if (++blockFrames >= block) endBlock();
                gain += step;
                float p = peak * gain;
                env = p > env ? p : env * envRelease;
                float g = env > 0.89f ? gain * 0.89f / env : gain; // limiter at −1 dBFS
                for (int ch = 0; ch < channels; ch++) {
                    float y = in.getShort(at + ch * 2) * g;
                    out.putShort((short) Math.max(-32768, Math.min(32767, Math.round(y))));
                }
            }
            in.position(pos + frames * 2 * channels);
            out.flip();
        }

        private void endBlock() {
            double ms = blockSum / blockFrames;
            blockSum = 0;
            blockFrames = 0;
            // Reject brief gaps, but reacquire a sustained quieter programme after two seconds.
            quietBlocks = on && ms > GATE && ms <= level * 0.01 ? quietBlocks + 1 : 0;
            if (quietBlocks >= 40) level = -1;
            if (on && ms > GATE && (level < 0 || ms > level * 0.01)) {
                measured++;
                level = level < 0 ? ms : level + (ms - level) * Math.max(1 - Math.exp(-0.05 / 1.5), 1.0 / measured);
                float want = (float) Math.max(MAX_DOWN_DB, Math.min(MAX_UP_DB, TARGET_DB - 10 * Math.log10(level)));
                gainDb += (want - gainDb) * (measured < 60 ? 0.15f : want < gainDb ? downRate : upRate);
            }
            float target = on ? (float) Math.pow(10, gainDb / 20) : 1f;
            step = (target - gain) / block;
            shownDb = on && measured > 0 ? gainDb : Float.NaN;
        }

        @Override
        protected void onReset() {
            clearMeter();
        }

        private void clearMeter() {
            quietBlocks = 0;
            level = -1;
            measured = 0;
            gainDb = 0;
            gain = 1f;
            step = 0;
            env = 0;
            blockSum = 0;
            blockFrames = 0;
            shownDb = Float.NaN;
            if (hpIn != null) {
                java.util.Arrays.fill(hpIn, 0);
                java.util.Arrays.fill(hpOut, 0);
            }
        }
    }

    // ---------------- the sites' players ----------------

    /**
     * Added to every frame of a player's page before the site's own scripts. An unmuted, playing video fed by the
     * site's player (a blob: stream, or one fed from a worker as on Twitch, so Web Audio may read it) is routed
     * through a gain and a limiter. The page's top frame passes the setting down to its frames
     * ({@code __rwEven.sync}); the frame playing reports its gain back up, read with {@code __rwEven.db()}. Until
     * the audio output runs, nothing is routed (the video keeps its own sound).
     */
    // On Twitch keep the media element's own audio clock. Moving playback into an
    // AudioContext produces bursts of late video frames on TVs with large audio buffers.
    // Meter a local audio copy only. The element can attenuate but cannot amplify above 1.
    private static final String SCRIPT = """
            (function(){var W=window;if(W.__rwEven)return;
            var ON=%s,T=%s,UP=%s,DOWN=%s,GATE=%s,ctx=null,items=[],db=null,dbAt=0,n=0,timer=0;
            function kids(o){var f=document.getElementsByTagName('iframe');for(var i=0;i<f.length;i++){try{f[i].contentWindow.postMessage({__rwEven:o},'*');}catch(e){}}}
            function wire(it){if(it.track){if(!ON)release(it);return;}try{it.src.disconnect();}catch(e){}it.src.connect(it.hp);it.src.connect(ON?it.g:ctx.destination);}
            // Frames are told only when the setting changes; a frame that loads later asks for it (below).
            function sync(o){o=!!o;if(o!==ON){ON=o;items.slice().forEach(wire);kids(o);}run();}
            function up(v){if(W.parent!==W){try{W.parent.postMessage({__rwEvenDb:v},'*');}catch(e){}}else{db=v;dbAt=Date.now();}}
            W.addEventListener('message',function(e){var d=e.data;if(!d||typeof d!=='object')return;
            if('__rwEven' in d){if(W.parent!==W&&e.source===W.parent)sync(d.__rwEven);}
            else if('__rwEvenAsk' in d){if(e.source&&e.source!==W){try{e.source.postMessage({__rwEven:ON},'*');}catch(x){}}}
            else if('__rwEvenDb' in d&&e.source!==W&&typeof d.__rwEvenDb==='number')up(d.__rwEvenDb);});
            if(W.parent!==W){try{W.parent.postMessage({__rwEvenAsk:1},'*');}catch(e){}}
            function release(it){
              it.src.disconnect();it.track.stop();it.hp.disconnect();
              if(it.v.volume===it.applied)it.v.volume=it.base;
              it.v.__rwEven=undefined;items.splice(items.indexOf(it),1);db=null;
            }
            function meter(v,it){
              var copy=v.captureStream();
              // A change of source adds tracks to the copy (YouTube on each quality change) and ends the old one: while
              // measuring, the new sound track takes over; after release, or for pictures, what's added is stopped.
              copy.onaddtrack=function(e){var t=e.track;if(t===it.track)return;
                if(t.kind!=='audio'||items.indexOf(it)<0){t.stop();return;}
                var s;try{s=ctx.createMediaStreamSource(new MediaStream([t]));}catch(x){t.stop();return;}
                try{it.src.disconnect();}catch(x){}it.track.stop();it.track=t;it.src=s;s.connect(it.hp);};
              copy.getVideoTracks().forEach(function(t){t.stop();});
              var audio=copy.getAudioTracks();if(!audio.length)return false;
              for(var i=1;i<audio.length;i++)audio[i].stop();
              it.track=audio[0];it.base=v.volume;
              try{it.src=ctx.createMediaStreamSource(new MediaStream([it.track]));}
              catch(e){it.track.stop();return false;}
              return true;
            }
            // Where Web Audio plays in big chunks (Google TV Streamer: 8192 samples, 0.17 s, whatever latency is asked for),
            // a video whose sound goes through it drops about 1 frame in 9: its clock jumps a chunk at a time. There, as on
            // Twitch, a copy of the sound is measured and the player's own volume set, and the sound plays as it is.
            function copyOnly(){return /(^|\\.)twitch\\.tv$/.test(location.hostname)||ctx.baseLatency>0.05;}
            function route(v){if(!ctx){var C=W.AudioContext||W.webkitAudioContext;if(!C){v.__rwEven=null;return;}ctx=new C();}
            if(ctx.state!=='running'){ctx.resume();return;}
            var it={v:v,lvl:-1,gdb:0,k:0};try{
              if(copyOnly()){
                if(!v.captureStream){v.__rwEven=null;return;}
                if(!v.volume||!meter(v,it))return;
              }else it.src=ctx.createMediaElementSource(v);}catch(e){v.__rwEven=null;return;}
            it.hp=ctx.createBiquadFilter();it.hp.type='highpass';it.hp.frequency.value=150;
            it.an=ctx.createAnalyser();it.an.fftSize=4096;it.buf=new Float32Array(4096);it.hp.connect(it.an);
            if(it.track){it.src.connect(it.hp);v.__rwEven=it;items.push(it);return;}
            it.g=ctx.createGain();var l=ctx.createDynamicsCompressor();l.threshold.value=-1.5;l.knee.value=0;l.ratio.value=20;
            l.attack.value=0.002;l.release.value=0.15;it.g.connect(l);l.connect(ctx.destination);
            v.__rwEven=it;items.push(it);wire(it);}
            function live(v){return !v.muted&&!v.paused&&v.isConnected;}
            function fed(v){return /^blob:/.test(v.currentSrc||'')||!!(W.MediaSourceHandle&&v.srcObject instanceof W.MediaSourceHandle);}
            function tick(it){if(!ON||!live(it.v))return;it.an.getFloatTimeDomainData(it.buf);var b=it.buf,s=0;
            for(var i=0;i<b.length;i++)s+=b[i]*b[i];s/=b.length;
            // A copy taken as playback starts can stay pure zero (YouTube on the Google TV): after 3 s of that while the
            // video plays with sound, a fresh copy is taken (then every 10 s, in case the video really is silent).
            if(it.track){if(s>0)it.dead=0;else if((it.dead=(it.dead||0)+1)>=(it.v.__rwDead?100:30)){it.v.__rwDead=1;release(it);return;}}
            it.quiet=s>GATE&&s<=it.lvl*0.01?(it.quiet||0)+1:0;
            if(it.quiet>=20)it.lvl=-1;
            if(s>GATE&&(it.lvl<0||s>it.lvl*0.01)){it.k++;it.lvl=it.lvl<0?s:it.lvl+(s-it.lvl)*Math.max(0.064,1/it.k);
            // Leave 8 dB of headroom for quieter streams on the native volume path.
            var target=it.track?T-8:T,limit=it.track?0:UP;
            var want=Math.max(DOWN,Math.min(limit,target-10*Math.log10(it.lvl)));it.gdb+=(want-it.gdb)*(it.k<30?0.3:want<it.gdb?0.18:0.033);}
            if(it.track){
              if(!it.k||!it.v.volume)return;
              var gain=Math.pow(10,it.gdb/20),vol=it.base*gain;
              if(Math.abs(it.v.volume-vol)>0.005){it.v.volume=vol;it.applied=it.v.volume;}
              return;
            }
            it.g.gain.setTargetAtTime(Math.pow(10,it.gdb/20),ctx.currentTime,0.05);}
            function run(){if(ON&&!timer)timer=setInterval(step,100);else if(!ON&&timer){clearInterval(timer);timer=0;}}
            function step(){n++;
            if(ON&&n%%5===0){
            items.slice().forEach(function(it){if(it.track&&(!live(it.v)||it.track.readyState==='ended'))release(it);});
            var vs=document.getElementsByTagName('video');for(var i=0;i<vs.length;i++){var v=vs[i];
            if(v.__rwEven===undefined&&live(v)&&fed(v))route(v);}}
            var best=null,all=items.slice();for(var j=0;j<all.length;j++){tick(all[j]);if(items.indexOf(all[j])>=0&&live(all[j].v)&&all[j].k>0)best=all[j];}
            if(ON&&best&&n%%10===0)up(Math.round(best.gdb*10)/10);}
            run();W.__rwEven={sync:sync,db:function(){return ON&&Date.now()-dbAt<3000?db:null;}};})();""";

    /** Whether the sites' players can have it: the WebView must let a script into every frame. */
    static boolean webSupported() {
        try {
            return androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT);
        } catch (Throwable t) {
            return false;
        }
    }

    static String script(boolean enabled) {
        return String.format(Locale.ROOT, SCRIPT, enabled, TARGET_DB, MAX_UP_DB, MAX_DOWN_DB, GATE);
    }

    /** Adds the script to a player's WebView (its pages from now on), starting on or off as the setting is now. */
    static void add(WebView w) {
        Embed.everyFrame(w, script(on));
    }

    /** New frames ask their parent for the setting. Only a new top page or a change needs a push. */
    static final class Page {
        private Boolean sent;

        void reset() { sent = null; }

        String syncJs(boolean enabled) {
            if (sent != null && sent == enabled) return "";
            sent = enabled;
            return "window.__rwEven&&window.__rwEven.sync(" + enabled + ");";
        }
    }

    /** Evaluates to the page's gain in dB, or null. */
    static final String DB_JS = "window.__rwEven?window.__rwEven.db():null";

    /** A {@link #DB_JS} result as dB; NaN for none. */
    static float parseDb(String result) {
        try {
            return result == null || "null".equals(result) ? Float.NaN : Float.parseFloat(result);
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }
}
