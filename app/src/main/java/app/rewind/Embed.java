package app.rewind;

import org.json.JSONObject;

/**
 * Small pages that hold Twitch's and YouTube's official embedded players, served from
 * https://localhost/. Each defines window.__rw with state(), seek(s), play(), pause().
 */
final class Embed {
    static final String BASE = "https://localhost/";

    private static final String HEAD = "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p,#p iframe{position:fixed;left:0;top:0;width:100vw;height:100vh;border:0}</style>"
            + "</head><body><div id=\"p\"></div>";

    /**
     * Hides what Twitch's player shows that can't be used with a remote. In the player's own frame: everything but the
     * video (its buttons and their backings, links, offline cards, the ad's banner, countdown and "Learn More"), as
     * Sidestream draws its own loading, ended and error states; hidden with visibility, so Sidestream's scripts still press
     * Twitch's buttons. On twitch.tv's own pages (already trimmed to the video and chat): the ad's banner, countdown
     * and button. Each box found by what it holds (:has) is its own rule. Twitch's pages only; the ad itself plays.
     */
    static final String TWITCH_AD_OVERLAY = "(function(){var h=location.hostname;if(h!=='player.twitch.tv'&&h!=='www.twitch.tv')return;"
            + addStyle("h==='player.twitch.tv'"
            + "?'body *{visibility:hidden!important}body video{visibility:visible!important}'"
            + ":'button[aria-label=\"Learn more about this ad\"],button[aria-label=\"Install this app\"],"
            + "[data-a-target=\"video-ad-label\"],[data-a-target=\"video-ad-countdown\"],[data-a-target=\"ad-countdown-progress-bar\"]{display:none!important}'"
            + "+':has(> [data-a-target=\"video-ad-label\"]){display:none!important}:has(> [data-a-target=\"video-ad-countdown\"]){display:none!important}'") + "})();";

    /** Gives a page (from its very start) a style sheet; {@code css}: an expression for its text. */
    private static String addStyle(String css) {
        return "var s=document.createElement('style');s.textContent=" + css + ";document.documentElement.appendChild(s);";
    }

    // Pass the helper only for visible monitors. Never let an unavailable metric break player polling.
    static final String VIDEO_HEALTH = "function(v){var h={};try{if(!v)return h;"
            + "h.videoResolution=v.videoWidth+'x'+v.videoHeight;h.speed=v.playbackRate;"
            + "for(var i=0;i<v.buffered.length;i++)if(v.buffered.start(i)<=v.currentTime&&v.buffered.end(i)>=v.currentTime){"
            + "h.bufferSize=v.buffered.end(i)-v.currentTime;break;}"
            + "if(v.getVideoPlaybackQuality){var q=v.getVideoPlaybackQuality(),n=q.totalVideoFrames-q.droppedVideoFrames,t=Date.now(),o=v.__rwF;"
            // Frame rate: frames shown since the last look (0.5 to 5 s ago, while playing)
            + "if(o&&!v.paused&&t-o[1]>=500&&t-o[1]<=5000&&n>=o[0])h.fps=(n-o[0])*1000/(t-o[1]);v.__rwF=[n,t];h.skippedFrames=q.droppedVideoFrames;}"
            + "else h.skippedFrames=v.webkitDroppedFrameCount;}catch(e){}return h;}";
    /**
     * What YouTube's player draws over the picture, mostly while paused, and Sidestream doesn't want there (owner,
     * 2026-12-23: its "More videos" and logo). {@code #player-control-overlay} holds all of it in the player the TVs
     * get (seen on a Fire TV, 2026-12-23): the title and channel picture along the top, the pause or play symbol in the
     * middle (Sidestream shows its own), Share, "More videos" and the YouTube logo along the bottom, the row of other
     * videos under them and the shade behind. The rest are the same things in YouTube's older player. Its errors stay.
     */
    static final String YOUTUBE_HIDDEN = "#player-control-overlay,.ytp-overlays-container,.ytp-chrome-top,.ytp-pause-overlay-container,"
            + ".ytp-pause-overlay,.ytp-more-videos-view,.ytp-watermark,.ytp-youtube-button,.ytp-impression-link,.ytp-bezel";

    /**
     * Runs in YouTube's frames. YouTube's player asks whether each format plays, with its size and frame rate: the Fire
     * TV's WebView says no to any frame rate over 30 (its decoder plays 1080p60 smoothly), so YouTube dropped 720p60 and
     * 1080p60 and live streams stayed at 480p. A no that's only down to a frame rate (up to 60) is asked again without it.
     * It also answers the embed page's {rwHealth} message with the video's Stream health (resolution, buffer, dropped
     * frames), which the page can't read across frames. And no focus ring: YouTube's player keeps a hidden "Show player
     * controls" button in its corner, which can take the focus and left a small blue square over the picture.
     */
    static final String YOUTUBE_FRAME = "(function(){var h=location.hostname;if(!/(^|\\.)youtube(-nocookie)?\\.com$/.test(h))return;"
            + "var M=window.MediaSource;if(M&&M.isTypeSupported&&!M.isTypeSupported.__rw){var o=M.isTypeSupported.bind(M);"
            + "var f=function(t){if(o(t))return true;var s=String(t),r=/;\\s*framerate=([\\d.]+)/i.exec(s);"
            + "if(!r||+r[1]>60)return false;return o(s.replace(/;\\s*framerate=[^;]*/ig,''));};f.__rw=1;M.isTypeSupported=f;}"
            + "if(window.parent===window)return;var H=" + VIDEO_HEALTH + ";"
            // Quality: YouTube's embed API ignores setPlaybackQuality, its player in here takes a range. Wq: the most
            // asked for (0: best there is). A change makes the player load anew, so it's asked for before the first
            // picture where it can be, and then watched until pictures come: a second at a time, up to 12 s of loading
            // or 6 s of sound without a picture (a live stream with a second loaded ahead did that: the player says it
            // plays), or 6 s of a stall later on; the time counts from the last picture. Sound alone: a step lower
            // (at: what it's pinned to), as only another format makes it load again. Any other way of being stuck, or
            // stuck there too: YouTube's own choice. Nothing counts while paused or out of sight.
            + "var Wq=-1,at=null,low=false,gave=false,wt=0,left=0,full=0,good=0,seen=0,HT={hd2160:2160,hd1440:1440,hd1080:1080,hd720:720,large:480,medium:360,small:240,tiny:144};"
            + "function mp(){return document.getElementById('movie_player');}"
            + "function shown(v){var q=v&&v.getVideoPlaybackQuality&&v.getVideoPlaybackQuality();return q?q.totalVideoFrames:0;}"
            + "function own(silent){var p=mp(),k=null;left=0;if(p&&p.setPlaybackQualityRange){var L=p.getAvailableQualityLevels(),i=L.indexOf(at);"
            + "if(silent&&!low&&i>=0&&HT[L[i+1]])k=L[i+1];if(k){low=true;at=k;p.setPlaybackQualityRange(k,k);watch(12);return;}p.setPlaybackQualityRange('auto','auto');}gave=true;}"
            + "function look(){wt=0;var v=document.querySelector('video');if(v&&v.paused||document.hidden)return;var n=shown(v),up=n>seen,on=!!v&&v.readyState>2;seen=n;"
            + "good=up&&on?good+1:0;if(good>1){left=0;return;}if(up)left=full;else{left-=on?2:1;if(left<=0){own(on);return;}}wt=setTimeout(look,1000);}"
            + "function watch(s){if(left<=0){left=full=s;good=0;}if(!wt){seen=shown(document.querySelector('video'));wt=setTimeout(look,1000);}}"
            + "function pin(){var p=mp();if(Wq<0||gave||low||!p||!p.getAvailableQualityLevels||!p.setPlaybackQualityRange)return;"
            + "var L=p.getAvailableQualityLevels(),k=null;for(var i=0;i<L.length;i++){var x=HT[L[i]];if(x&&(!Wq||x<=Wq)){k=L[i];break;}}"
            + "if(k){at=k;if(p.getPlaybackQuality()!==k){p.setPlaybackQualityRange(k,k);watch(12);}}}"
            + "document.addEventListener('loadedmetadata',pin,true);"
            + "document.addEventListener('playing',function(){pin();if(left>0)watch(left);},true);"
            + "document.addEventListener('waiting',function(){if(Wq>=0&&!gave)watch(6);},true);"
            + "window.addEventListener('message',function(e){if(e.source!==window.parent||!e.data)return;"
            // The embed page says it again each time playback starts: only a new choice undoes giving up on a stall.
            + "if(typeof e.data.rwQuality==='number'){if(e.data.rwQuality!==Wq){Wq=e.data.rwQuality;gave=low=false;left=0;clearTimeout(wt);wt=0;}pin();return;}if(e.data.rwHealth!==1)return;"
            + "var v=document.querySelector('video');e.source.postMessage({rwYt:H(v)},'*');});"
            + addStyle("':focus-visible{outline:none!important;box-shadow:none!important}" + YOUTUBE_HIDDEN + "{display:none!important}'") + "})();";

    /** Adds a script to a player's WebView, run first in every frame of every page it loads (where the WebView can). */
    static void everyFrame(android.webkit.WebView w, String js) {
        try {
            if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return;
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, js, java.util.Collections.singleton("*"));
        } catch (RuntimeException ignored) { // the page plays as it is
        }
    }

    // ---------------- page functions sent once ----------------

    /** What a call answers on a page that doesn't have the function (yet: a new page, or one that loaded again). */
    static final String NOT_INSTALLED = "__rwNotInstalled";

    /** Calls the page function {@code name} with {@code args}: a few dozen characters, however long the function is. */
    static String installedCall(String name, String args) {
        return "(window." + name + "?window." + name + "(" + args + "):'" + NOT_INSTALLED + "')";
    }

    /** Gives the page the function (a function expression) under {@code name}. */
    static String install(String name, String function) {
        return "window." + name + "=" + function + ";";
    }

    static boolean notInstalled(String result) {
        return result != null && result.contains(NOT_INSTALLED);
    }

    /**
     * Runs a page function that's polled (every second, for some): its text goes to the page once, and again only after
     * the page has changed, instead of with every call. {@code before} runs ahead of each call; {@code then} gets the
     * function's answer (may be null).
     */
    static void call(android.webkit.WebView w, String before, String name, String function, String args, android.webkit.ValueCallback<String> then) {
        String call = installedCall(name, args);
        w.evaluateJavascript(before + call, r -> {
            if (notInstalled(r)) w.evaluateJavascript(install(name, function) + call, then);
            else if (then != null) then.onReceiveValue(r);
        });
    }

    /** A Twitch video (id digits) from startMs, or a channel live when video is null; {@code maxQuality}: a height, 0 = best. */
    static String twitch(String channelLogin, String video, long startMs, boolean muted, int maxQuality) {
        long s = startMs / 1000;
        StringBuilder o = new StringBuilder("{width:'100%',height:'100%',parent:['localhost'],autoplay:true,controls:false,muted:" + muted);
        if (video != null) {
            o.append(",video:").append(JSONObject.quote("v" + video.replaceFirst("^v", "")));
            o.append(",time:'").append(s / 3600).append('h').append(s / 60 % 60).append('m').append(s % 60).append("s'");
        } else {
            o.append(",channel:").append(JSONObject.quote(channelLogin));
        }
        o.append('}');
        return HEAD + "<script src=\"https://player.twitch.tv/js/embed/v1.js\"></script><script>"
                + "var P=null,ready=false,ended=false,switching=false,reopening=false,played=false,target=" + JSONObject.quote(channelLogin) + ",M=" + muted + ",Q=" + Math.max(0, maxQuality) + ",wantPlay=true,t0=Date.now();"
                + "function applyMute(){try{if(!P)return;P.setMuted(M);P.setVolume(M?0:1);}catch(e){}}"
                // Source is usually group "chunked", with the resolution only in its display name.
                + "var lastPick='',pickAt=0;"
                + "function setQ(){try{if(!P||!ready||switching)return;"
                + "var qs=P.getQualities()||[],best='',bh=0,low='',lh=Infinity,source='';"
                + "qs.forEach(function(q){var g=q.group||q.name||'';if(!g||/^(auto|audio_only)$/i.test(g))return;"
                + "if(g==='chunked')source=g;var m=/(\\d{2,4})p/i.exec(g+' '+(q.name||''));if(!m)return;var h=+m[1];"
                + "if(h<lh){lh=h;low=g;}if((!Q||h<=Q)&&h>bh){bh=h;best=g;}});"
                + "var pick=(!Q&&source)||best||low||source;if(!pick||P.getQuality()===pick)return;"
                + "var now=Date.now();if(lastPick===pick&&now-pickAt<5000)return;"
                + "lastPick=pick;pickAt=now;P.setQuality(pick);}catch(e){}}"
                + "function start(){P=new Twitch.Player('p'," + o + ");"
                + "P.addEventListener(Twitch.Player.READY,function(){if(switching)return;ready=true;applyMute();setQ();if(wantPlay)try{P.play();}catch(e){}});"
                + "P.addEventListener(Twitch.Player.ONLINE,function(){applyMute();setQ();if(wantPlay)try{P.play();}catch(e){}});"
                + "P.addEventListener(Twitch.Player.ENDED,function(){ended=true;});"
                + "P.addEventListener(Twitch.Player.PLAYING,function(){if(switching&&P.getChannel){var ch=P.getChannel();if(typeof ch==='string'&&ch&&ch.toLowerCase()!==target.toLowerCase())return;}"
                + "switching=false;ready=true;ended=false;if(!wantPlay){P.pause();return;}played=true;applyMute();setTimeout(applyMute,600);setQ();setTimeout(setQ,1200);});"
                + "setInterval(function(){try{if(!ready)return;"
                + "if(M&&(!P.getMuted()||P.getVolume()>0))applyMute();"
                + "setQ();"
                + "if(wantPlay&&!ended&&P.isPaused()&&Date.now()-t0<45000){applyMute();P.play();}}catch(e){}},1800);}"
                + "window.__rw={state:function(health){"
                // play() can be ignored while a retained WebView is being reattached.
                + "if(!ready)return{f:false,resume:reopening&&wantPlay&&switching};var d=P.getDuration()||0;"
                + "var h=null;if(health)try{h=P.getPlaybackStats();}catch(e){}"
                + "return{health:h,f:true,played:played,t:P.getCurrentTime()||0,d:isFinite(d)?d:0,p:P.isPaused(),e:ended||(P.getEnded&&P.getEnded()),ad:false,r:4};},"
                // Ended no longer: Twitch says it plays again only once the jump has loaded.
                + "seek:function(s){if(ready){ended=false;P.seek(s);}},play:function(){wantPlay=true;if(ready||switching){applyMute();P.play();}},pause:function(){wantPlay=false;if(ready||switching)P.pause();},"
                + "mute:function(b){M=b;if(ready)applyMute();},"
                // Another channel in this player (it was kept from the last stream): "not ready" until it plays.
                + "channel:function(c,b,h){M=b;Q=h;lastPick='';reopening=target===c&&!ended;target=c;played=false;switching=true;ready=false;ended=false;wantPlay=true;t0=Date.now();"
                + "if(reopening){applyMute();P.play();}else P.setChannel(c);},"
                + "quality:function(h){lastPick='';Q=h;if(ready)setQ();}};"
                // Twitch's player won't start in a frame under 400x300 (a small pane, 2x density): lay the page out that big, scaled down to fit
                + "function fit(){var w=innerWidth,h=innerHeight;if(!w||!h)return false;if(w<400||h<300)document.querySelector('meta[name=viewport]').setAttribute('content','width='+Math.max(400,Math.ceil(300*w/h)));return true;}"
                + "function go(){if(!fit()){setTimeout(go,100);return;}setTimeout(start,100);}"
                // and again whenever the pane shrinks later (a stream added, Focus, a kept player moved into a small pane)
                + "window.addEventListener('resize',fit);"
                + "if(window.Twitch)go();else window.addEventListener('load',go);"
                + "</script></body></html>";
    }

    /** A YouTube video (also a live one) from startMs. */
    /** The Closed captions setting (Settings → Playback). */
    private static boolean captionsOn() {
        try {
            return Provider.app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("captions", false);
        } catch (Exception e) {
            return false;
        }
    }

    static String youtube(String videoId, long startMs, boolean live, boolean muted, int maxQuality) {
        boolean cc = captionsOn();
        String vars = "{autoplay:1,controls:0,rel:0,playsinline:1,iv_load_policy:3,cc_load_policy:" + (cc ? "1,cc_lang_pref:"
                + JSONObject.quote(java.util.Locale.getDefault().getLanguage()) : "0") + ",disablekb:1,fs:0,modestbranding:1,origin:'https://localhost'"
                + (startMs > 0 ? ",start:" + (startMs / 1000) : "") + "}";
        return HEAD + "<script>"
                + "var P=null,ready=false,E=0,CC=" + cc + ",M=" + muted + ",Q=" + Math.max(0, maxQuality) + ",YH=null;"
                // Stream health from inside YouTube's frame (YOUTUBE_FRAME answers), a poll behind
                + "addEventListener('message',function(e){if(e.data&&e.data.rwYt&&P&&P.getIframe&&e.source===P.getIframe().contentWindow)YH=e.data.rwYt;});"
                + "function snd(){try{if(M){P.mute();P.setVolume(0);}else{P.unMute();P.setVolume(100);}}catch(e){}}"
                // Captions follow the setting: YouTube would otherwise turn them on from the video's or the TV's own settings.
                + "function nocc(){try{if(CC){P.loadModule('captions');}else{P.unloadModule('captions');P.unloadModule('cc');}}catch(e){}}"
                // The most asked for (0: best there is), to YOUTUBE_FRAME in YouTube's frame, which sets it.
                + "function setQ(h){try{var fr=ready&&P.getIframe();if(fr&&fr.contentWindow)fr.contentWindow.postMessage({rwQuality:h},'*');}catch(e){}}"
                + "function onYouTubeIframeAPIReady(){P=new YT.Player('p',{width:'100%',height:'100%',videoId:" + JSONObject.quote(videoId)
                + ",playerVars:" + vars + ",events:{onReady:function(){ready=true;snd();nocc();setQ(Q);P.playVideo();},"
                + "onError:function(e){E=e.data;},onStateChange:function(e){if(e.data===1||e.data===3)snd();if(e.data===1){nocc();setQ(Q);}}}});"
                + "setInterval(function(){try{if(ready&&M&&P.isMuted&&!P.isMuted())snd();}catch(e){}},1000);}"
                // 101, 150 and 153: the channel doesn't let the video play outside YouTube's own pages.
                + "window.__rw={state:function(health){if(E===101||E===150||E===153)return{f:false,noembed:true};"
                + "if(!ready||!P.getPlayerState)return{f:false};var s=P.getPlayerState();"
                + "var h=null;if(health)try{var fr=P.getIframe();if(fr&&fr.contentWindow)fr.contentWindow.postMessage({rwHealth:1},'*');"
                + "h=YH||{};h.speed=P.getPlaybackRate();}catch(e){}"
                + "return{health:h,f:true,t:P.getCurrentTime()||0,d:P.getDuration()||0,p:s!==1&&s!==3,e:s===0,ad:false,r:s===1?4:(s===3?2:(s===-1||s===5?1:3))};},"
                + "seek:function(s){if(ready)P.seekTo(s,true);},play:function(){if(ready){snd();P.playVideo();}},pause:function(){if(ready)P.pauseVideo();},"
                + "mute:function(b){M=b;if(ready)snd();},"
                + "rate:function(x){if(ready&&P.setPlaybackRate)P.setPlaybackRate(x);},"
                + "quality:function(h){Q=h;setQ(h);},cc:function(b){CC=b;if(ready)nocc();}};"
                + "</script><script src=\"https://www.youtube.com/iframe_api\"></script></body></html>";
    }
}
