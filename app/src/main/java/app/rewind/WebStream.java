package app.rewind;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A Twitch or YouTube stream, live or past, in the site's own player with TV controls on top:
 * the official embedded player, or Twitch's video page (trimmed to the video and its chat replay)
 * when chat replay is on. The position is read every second and saved, so past streams can be
 * resumed. A page that asks for a click first (Twitch's mature-content notice) gets it on its own.
 */
final class WebStream extends StreamView {
    private static final long POLL_MS = 1000;
    /** A pause this short just plays on at live on Twitch; after a longer one its recording carries on from there. */
    private static final long TWITCH_KEEPS_MS = 5_000;
    /** When a pause gets the recording ready: it runs a little behind live, so not at once. */
    private static final long READY_AFTER_MS = 15_000;
    /** With no playable video by then, show the page so the viewer can see what it wants. */
    private static final long PAGE_HELP_AFTER_MS = 30000;
    /** Live recordings: how close to live counts as caught up. */
    private static final long CAUGHT_UP_MS = 60_000;
    /** A newer copy of a live recording that came less than this much longer is as close to live as it gets. */
    static final long RELOAD_MIN_GAIN_MS = 20_000;

    private static final String EMBED_POLL = "(function(){return JSON.stringify(window.__rw?window.__rw.state(%b):{f:false});})()";

    /**
     * Odysee's embedded player and vaughn.live's page: shows only the page's video, full size, and gives it the
     * same window.__rw controls as the embeds. %b: start muted.
     */
    static final String SITE_POLL = "(function(M,health){var d=document;if(!window.__rw){"
            + "var st=d.createElement('style');st.textContent='html.__rwon,html.__rwon body{background:#000!important;overflow:hidden!important}"
            + "html.__rwon body *{visibility:hidden!important}html.__rwon body video.__rwv{visibility:visible!important;position:fixed!important;left:0!important;"
            + "top:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;"
            + "z-index:2147483640!important;object-fit:contain!important;background:#000!important;transform:none!important;"
            + "margin:0!important;padding:0!important;border:0!important;opacity:1!important}video::-webkit-media-controls{display:none!important}';"
            + "(d.head||d.documentElement).appendChild(st);window.__rwM=M;window.__rwWant=true;"
            + "window.__rw={v:function(){var vs=[].slice.call(d.querySelectorAll('video')),b=null,ba=-1;"
            + "vs.forEach(function(x){var a=(x.videoWidth||1)*(x.videoHeight||1)+(x.src||x.currentSrc?1:0);if(a>ba){ba=a;b=x;}});"
            + "vs.forEach(function(x){if(x!==b)x.classList.remove('__rwv');});"
            // Until there's a video the page shows as it is (a check the site asks for can be answered).
            + "d.documentElement.classList.toggle('__rwon',!!b);if(b){b.classList.add('__rwv');"
            // A scaled or transformed box around the video would shrink "full screen" to that box.
            + "for(var e=b.parentElement;e&&e!==d.documentElement;e=e.parentElement){var s=e.style;"
            + "['transform','filter','perspective','contain','zoom'].forEach(function(k){s.setProperty(k,k==='zoom'?'1':'none','important');});}}return b;},"
            + "state:function(health){var v=this.v();if(!v)return{f:false};if(v.muted!==window.__rwM)v.muted=window.__rwM;"
            + "if(window.__rwWant&&v.paused&&v.readyState>1){var p=v.play();if(p&&p.catch)p.catch(function(){});}"
            + "var du=v.duration;return{health:health?health(v):null,f:true,t:v.currentTime||0,d:isFinite(du)?du:0,p:v.paused,e:v.ended,ad:false,r:v.readyState};},"
            + "seek:function(s){var v=this.v();if(v)v.currentTime=s;},"
            + "play:function(){window.__rwWant=true;var v=this.v();if(v){var p=v.play();if(p&&p.catch)p.catch(function(){});}},"
            + "pause:function(){window.__rwWant=false;var v=this.v();if(v)v.pause();},"
            + "mute:function(b){window.__rwM=b;var v=this.v();if(v)v.muted=b;},quality:function(h){}};}"
            + "return JSON.stringify(window.__rw.state(health));})";
    /** The names the two polled page functions are kept under on their pages (sent once per page: {@link Embed#call}). */
    static final String SITE_FN = "__rwSitePoll", VOD_FN = "__rwVodPoll";

    @Override
    boolean qualityAdjustable() {
        return !sitePlayer() && super.qualityAdjustable();
    }

    /** Odysee live and Vaughn play in their own sites' players. */
    private boolean sitePlayer() {
        Service sv = video != null ? video.service : channel != null ? channel.service : null;
        return sv == Service.ODYSEE || sv == Service.VAUGHN || (sv == Service.YOUTUBE && youTubePage);
    }

    /** The channel turned off YouTube's embedded player for this video: it plays on YouTube's own page instead. */
    private boolean youTubePage;

    static String youTubePageUrl(String id, long ms) {
        return "https://m.youtube.com/watch?v=" + Http.enc(id) + (ms >= 1000 ? "&t=" + ms / 1000 + "s" : "");
    }

    /** Trims twitch.tv/videos/<id> to just the video and Twitch's synchronized VOD chat replay panel. */
    private static final String TWITCH_VOD_CSS =
            "html.__tw_on,html.__tw_on body{background:#000!important;overflow:hidden!important}"
                    + "html.__tw_on body *{visibility:hidden!important}"
                    + "html.__tw_on video.__tw_v{visibility:visible!important;position:fixed!important;left:var(--tw-vl,0)!important;top:var(--tw-vt,0)!important;"
                    + "right:auto!important;bottom:auto!important;width:var(--tw-vw,100vw)!important;height:var(--tw-vh,100vh)!important;max-width:none!important;"
                    + "max-height:none!important;min-width:0!important;min-height:0!important;margin:0!important;padding:0!important;"
                    + "z-index:2147483640!important;object-fit:contain!important;background:#000!important;transform:none!important;"
                    + "opacity:1!important;border:0!important}"
                    + "html.__tw_on video::-webkit-media-controls{display:none!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat{visibility:visible!important;position:fixed!important;"
                    + "left:var(--tw-cl,auto)!important;right:var(--tw-cr,0)!important;top:var(--tw-ct,0)!important;bottom:var(--tw-cb,auto)!important;"
                    + "width:var(--tw-cw,25vw)!important;height:var(--tw-ch,100vh)!important;max-width:none!important;max-height:none!important;"
                    + "min-width:0!important;z-index:2147483645!important;background:var(--tw-cbg,#000)!important;color:#efeff1!important;"
                    + "overflow-y:auto!important;overflow-x:hidden!important;scrollbar-width:none!important;transform:none!important;opacity:var(--tw-co,1)!important;"
                    + "border-radius:0!important;border:0!important;padding:8px 10px!important;box-sizing:border-box!important;"
                    + "font-size:var(--tw-cfs,14px)!important;line-height:1.35!important;text-shadow:var(--tw-csh,none)!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat::-webkit-scrollbar{display:none!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat *{visibility:visible!important;font-size:inherit!important;line-height:inherit!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat :is(div,ul,li){background-color:transparent!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat ul{width:100%!important;max-width:100%!important;margin:0!important;padding:0!important;list-style:none!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat img{vertical-align:middle!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat button,"
                    + "html.__tw_on.__tw_showchat .__tw_chat .__tw_ts,"
                    + "html.__tw_on.__tw_showchat .__tw_chat [data-test-selector='message-timestamp'],"
                    + "html.__tw_on.__tw_showchat .__tw_chat [class*='timestamp'],"
                    + "html.__tw_on.__tw_showchat .__tw_chat [class*='vod-message__header'],"
                    + "html.__tw_on.__tw_showchat .__tw_chat a[href*='?t='],"
                    + "html.__tw_on.__tw_showchat .__tw_chat button[aria-label*='Jump' i],"
                    + "html.__tw_on.__tw_showchat .__tw_chat .video-chat__header,"
                    + "html.__tw_on.__tw_showchat .__tw_chat [data-a-target='video-chat-header'],"
                    + "html.__tw_on.__tw_showchat .__tw_chat .video-chat__input,"
                    + "html.__tw_on.__tw_showchat .__tw_chat [data-test-selector='video-chat-input'],"
                    + "html.__tw_on.__tw_showchat .__tw_chat [data-a-target='right-column__toggle-collapse-btn'],"
                    + "html.__tw_on.__tw_showchat .__tw_chat textarea{display:none!important}"
                    + "html.__tw_on.__tw_showchat .__tw_chat button[data-a-target='chat-badge']{display:inline!important}"
                    + "html.__rw_nobadges .__tw_chat [data-a-target='chat-badge'],html.__rw_nobadges .__tw_chat .chat-badge{display:none!important}";

    /** The page can restore mute or zero volume separately. Use the same correction on a sound change and on a poll. */
    private static final String TWITCH_SOUND_JS = "if(m.muted!==mu)m.muted=mu;if(!mu&&m.volume<0.05)m.volume=1;";
    /** Twitch's notice over a recording it won't play (past streams for subscribers only): its words, not its button. */
    static final String TWITCH_GATE = "[data-a-target=\"player-overlay-content-gate\"] strong";

    /**
     * In the pages' scripts: {@code chatterName}, a name as {@link Store#chatterName} saves it, to look up among the
     * hidden ones; {@code mentioned}, the names a message's words @mention (none in an e-mail or web address), as
     * {@link ChatReply#mentions} finds them in the chats Sidestream draws.
     */
    static final String CHATTER_NAME_JS = "function chatterName(n){return n.split(',').map(function(p){return p.trim();}).join(' ').trim().replace(/^@/,'').trim().toLowerCase();}"
            + "function mentioned(t){var o=[],x,r=/(^|[^\\p{L}\\p{N}_.@\\/])@([\\p{L}\\p{N}_](?:[\\p{L}\\p{N}\\p{M}_.\\-]*[\\p{L}\\p{N}\\p{M}_])?)(?![\\p{L}\\p{N}_@])/gu;"
            + "t=t||'';if(t.indexOf('@')<0)return o;while((x=r.exec(t))){var n=chatterName(x[2]);if(n)o.push(n);}return o;}";

    /**
     * A line of Twitch's replay chat, for the page's filter and for the line reader alike. {@code loginOf}: the login
     * Twitch gives beside a name written in other letters (hiding it hides them too, as in live chat).
     */
    static final String TWITCH_LINE_JS = CHATTER_NAME_JS
            + "function loginOf(li){var e=li.querySelector('.chat-author__display-name[data-a-user],[data-a-target=chat-message-username][data-a-user]'),"
            + "i=li.querySelector('.chat-author__intl-login');return chatterName(e?e.getAttribute('data-a-user')||'':i?i.textContent.replace(/[()]/g,''):'');}";

    static final String TWITCH_VOD_POLL_JS =
            "(function(on,showChat,vl,vw,cl,cr,ct,cb,cw,ch,co,cbg,cfs,csh,badges,scrape,health,count,mu,minSeconds){var w=window,d=document,K=w.__ktv;if(!K){K=w.__ktv={mod:[]};}"
                    + TWITCH_LINE_JS
                    + "var R=d.documentElement;R.classList.add('tw-root--theme-dark');R.classList.remove('tw-root--theme-light');"
                    + "if(!d.getElementById('__tw_css')){var st=d.createElement('style');st.id='__tw_css';st.textContent=" + JSONObject.quote(TWITCH_VOD_CSS) + ";(d.head||R).appendChild(st);}"
                    + "var P=['transform','filter','perspective','contain','clip-path','backdrop-filter','will-change'];"
                    + "var vs=[].slice.call(d.querySelectorAll('video')),m=null,best=-1,i;"
                    + "for(i=0;i<vs.length;i++){var du=isFinite(vs[i].duration)?vs[i].duration:0;if(du>best){best=du;m=vs[i];}}"
                    + "var a=m;for(i=0;i<vs.length;i++){var x=vs[i];if(x!==m&&!x.paused&&!x.ended&&x.readyState>2)a=x;}"
                    + "for(i=0;i<vs.length;i++)vs[i].classList.toggle('__tw_v',vs[i]===a);if(a&&on&&a.controls)a.controls=false;"
                    + "K.main=m;"
                    // A stream that's still going: its recording grows, but the page's seek bars keep the length from when
                    // the page loaded and pause the video there. So they're told each new length.
                    + "if(m&&isFinite(m.duration)&&m.duration!==K.len){var sb=d.querySelectorAll('[data-a-target=\"player-seekbar\"]');"
                    + "for(i=0;i<sb.length;i++){var fk=Object.keys(sb[i]).find(function(x){return x.indexOf('__reactFiber$')===0;}),fb=fk&&sb[i][fk],up=0;"
                    + "for(;fb&&up<60;fb=fb.return,up++){var sn=fb.stateNode;if(sn&&sn.setState&&sn.state&&typeof sn.state.vodLength==='number'){"
                    + "K.len=m.duration;if(sn.state.vodLength<K.len)sn.setState({vodLength:K.len});break;}}}}"
                    + "if(showChat||scrape||count){var exp=d.querySelector('[data-a-target=\"right-column__toggle-collapse-btn\"]');if(exp&&/expand/i.test(exp.getAttribute('aria-label')||''))exp.click();}"
                    + "var c=d.querySelector('.video-chat__message-list-wrapper')||d.querySelector('[class*=\"video-chat__message-list\"]')"
                    + "||d.querySelector('[data-test-selector=\"video-chat-wrapper\"]')||d.querySelector('.video-chat')"
                    + "||d.querySelector('[data-test-selector=\"chat-scrollable-area__message-container\"]');"
                    // The chat replay stops there too: so the page is asked for the messages that came since. (Names of
                    // its own here: one shared with an argument, as "ct" once was, replaces what Sidestream passed in.)
                    + "if(m&&isFinite(m.duration)){if(!K.d0)K.d0=m.duration;var now=Date.now();"
                    + "if(c&&(showChat||scrape||count)&&m.duration>K.d0+1&&now-(K.more||0)>8000){"
                    + "var ck=Object.keys(c).find(function(x){return x.indexOf('__reactFiber$')===0;}),cf=ck&&c[ck],q=null;"
                    + "for(var cu=0;cf&&cu<80;cf=cf.return,cu++){var cs=cf.stateNode;if(cs&&cs.props&&cs.props.onUpdateBegan&&cs.props.offsetRange&&cs.props.cursor){q=cs.props;break;}}"
                    + "if(q&&q.hasFetchedComments){var ce=q.offsetRange.endSec,sec=m.currentTime;if(sec>ce+1||(q.cursor.next===''&&sec>ce-3)){K.more=now;"
                    + "q.onUpdateBegan(Object.assign({},q,{cursor:Object.assign({},q.cursor,{next:'more'}),currentVideoTime:Math.round(Math.max(ce+1,sec-30)),data:{}}),q);}}}}"
                    + "var oldC=d.querySelector('.__tw_chat');if(oldC&&oldC!==c)oldC.classList.remove('__tw_chat');"
                    + "if(c)c.classList.add('__tw_chat');"
                    + "if(c&&c.querySelector('li .chat-author__display-name,li .video-chat__message'))K.hadChat=1;var hasChat=!!(showChat&&c&&K.hadChat);"
                    // Times written beside the lines are hidden: an added piece is looked at itself and inside.
                    + "function hideTs(root){if(!root||!root.querySelectorAll)return;var ts=[].slice.call(root.querySelectorAll('a,button,span,div'));"
                    + "if(root!==c&&root.matches&&root.matches('a,button,span,div'))ts.push(root);for(var k=0;k<ts.length;k++){var el=ts[k];"
                    + "if(!el.classList.contains('__tw_ts')&&el.children.length<=1&&/^\\d+:\\d{2}(:\\d{2})?$/.test((el.textContent||'').trim())){"
                    + "el.classList.add('__tw_ts');if(el.parentElement&&el.parentElement!==c&&el.parentElement.children.length===1)el.parentElement.classList.add('__tw_ts');}}}"
                    // Its chat not shown (any more): nothing to keep up with. Shown again, it's gone over anew.
                    + "if(!hasChat&&c&&c.__twObs){c.__twObs.disconnect();c.__twObs=null;}"
                    // The whole chat is gone over once, as its watcher starts; after that only what's added (not every poll).
                    + "if(hasChat&&!c.__twObs){hideTs(c);if(w.MutationObserver){c.__twObs=new MutationObserver(function(ms){"
                    + "for(var j=0;j<ms.length;j++){var ns=ms[j].addedNodes;for(var q=0;q<ns.length;q++)hideTs(ns[q]);}"
                    // A list Twitch built anew (after a seek) is filtered as it comes: until the next poll its hidden
                    // chatters' lines would show. On the same list this finds nothing to do.
                    + "if(w.__rwFix)w.__rwFix();"
                    + "if(c.scrollHeight>c.clientHeight)c.scrollTop=c.scrollHeight;});c.__twObs.observe(c,{childList:true,subtree:true});}}"
                    + "R.classList.toggle('__rw_nobadges',!badges);R.classList.toggle('__tw_on',on);R.classList.toggle('__tw_showchat',on&&hasChat);"
                    // A video box taller than the picture shows black on some TVs (a tall multi-view tile): it gets the picture's shape.
                    + "var aw=w.innerWidth*(hasChat?parseFloat(vw)/100:1),ah=w.innerHeight,ar=a&&a.videoWidth&&a.videoHeight?a.videoWidth/a.videoHeight:16/9;"
                    + "var bh=aw/ah<ar?aw/ar:ah,sz=aw+'x'+ah+'x'+bh;if(K.sz!==sz){K.sz=sz;K.nudge=4;}"
                    // After the tile changes size the picture can stay black until its box changes: so it changes, by a pixel, a few times.
                    + "if(K.nudge>0){K.nudge--;bh-=K.nudge%2;}"
                    // Set only when one of them changed: a change to the page's root can restyle the whole page.
                    + "var vars={vl:hasChat?vl:'0',vw:hasChat?vw:'100vw',vh:bh+'px',vt:((ah-bh)/2)+'px',cl:cl,cr:cr,ct:ct,cb:cb,cw:cw,ch:ch,co:co,cbg:cbg,cfs:cfs,csh:csh},"
                    + "vj=JSON.stringify(vars);if(K.vars!==vj){K.vars=vj;for(var vk in vars)R.style.setProperty('--tw-'+vk,vars[vk]);}"
                    + "function clearAnc(el){for(var e=el&&el.parentElement;e&&e!==d.body&&e!==R;e=e.parentElement){if(!e.__ktvm){e.__ktvm=1;K.mod.push(e);"
                    + "for(var j=0;j<P.length;j++)e.style.setProperty(P[j],P[j]==='will-change'?'auto':'none','important');}}}"
                    + "if(on){if(a)clearAnc(a);if(hasChat){clearAnc(c);if(c.scrollHeight>c.clientHeight)c.scrollTop=c.scrollHeight;}}"
                    + "if(!on&&K.mod.length){K.mod.forEach(function(e){for(var j=0;j<P.length;j++)e.style.removeProperty(P[j]);e.__ktvm=0;});K.mod=[];}"
                    // Multi-view: chat is shown by Sidestream, so the messages the page adds are read off it (each once).
                    + "var ms=[];if((scrape||count)&&c){var lis=c.querySelectorAll('li');for(var z=0;z<lis.length;z++){var li=lis[z];if(li.__rw)continue;li.__rw=1;"
                    + "var au=li.querySelector('.chat-author__display-name,[data-a-target=\"chat-message-username\"]');if(!au)continue;"
                    + "var bd=[],bi=li.querySelectorAll('img.chat-badge,[data-a-target=\"chat-badge\"] img');for(var y=0;y<bi.length;y++)bd.push([bi[y].alt||'',bi[y].currentSrc||bi[y].src||'']);"
                    // A line the page rewrote (a sub, a cheer: see TWITCH_EMOTES_JS) is read as Twitch wrote it, so it counts as support.
                    + "var ps=[],rw=li.__rwRaw,st=!!rw,tw=d.createTreeWalker(rw||li,5),nd;while((nd=tw.nextNode())){if(!st){if(nd===au)st=true;continue;}if(au.contains(nd))continue;"
                    + "var pe=nd.nodeType===3?nd.parentElement:nd;if(pe&&pe.closest&&pe.closest('.__tw_ts,button,[class*=\"timestamp\"]'))continue;"
                    + "if(nd.nodeType===3){if(nd.nodeValue)ps.push(['t',nd.nodeValue]);}else if(nd.tagName==='IMG')ps.push(['e',nd.alt||'',nd.currentSrc||nd.src||'']);}"
                    + "ms.push({u:(au.textContent||'').trim(),c:getComputedStyle(au).color,b:bd,p:ps,l:loginOf(li)});}if(ms.length>60)ms=ms.slice(-60);}"
                    // Sound is only turned on for the recording itself (a lone pre-roll is left alone); muting always holds.
                    + "var duration=m&&isFinite(m.duration)?m.duration:0;"
                    + "if(mu!==null&&a===m&&(mu||duration>0&&duration>=minSeconds)){" + TWITCH_SOUND_JS + "}"
                    + "var gt=m&&m.readyState>1?null:d.querySelector('" + TWITCH_GATE + "');"
                    // Twitch's list built anew (a seek) is gone over, whatever else was found; after the lines were read, as Twitch wrote them.
                    + "try{if(w.__rwFix)w.__rwFix();}catch(e){}"
                    + "return JSON.stringify({health:health?health(m):null,ms:ms,g:gt?gt.textContent:'',f:!!m,t:m?m.currentTime:0,d:duration,p:m?m.paused:true,"
                    + "e:m?m.ended:false,ad:!!(a&&a!==m),r:m?m.readyState:0,ch:!!c,cm:!!(c&&c.querySelector('li .chat-author__display-name,li .video-chat__message'))});})";

    private Video video;     // a video or recording; null when watching live
    private Channel channel; // live (Twitch, YouTube)
    private boolean twitchVodPage;
    private boolean twitchChatFound;
    /** A message has been in it at some point: still true while the page reloads. */
    private boolean twitchHadChat;
    /** Not loaded yet (told apart from loaded and empty by being this very map): the page hides lines all the same. */
    private static final java.util.Map<String, String> NO_WORDS = new java.util.HashMap<>();
    /** Twitch's chat replay page: emote words (Twitch / 7TV) sent to the page once loaded. */
    private java.util.Map<String, String> twitchEmoteWords = NO_WORDS;
    /** …and the names of its cheers, which the page writes as words. */
    private java.util.Set<String> twitchCheers;
    /** The words the page has now (null: not sent anything since it loaded). */
    private java.util.Map<String, String> sentEmoteWords;
    /** The script, words and settings in it, that Twitch's chat replay page last took (null: none yet). */
    private String takenTwitchJs;
    private boolean emotesRequested;

    /**
     * In Twitch's chat replay: turns the channel's Twitch and 7TV emote words into pictures, marks lines
     * that are only emotes, and hides those when "hide emote-only messages" is on. New lines are handled
     * as they arrive.
     */
    /** The start spot counts once the page plays there (within 15 s of it, with enough loaded to play). */
    static boolean startTrusted(long nowMs, long startMs, int readyState) {
        return startNear(nowMs, startMs) && readyState >= 3;
    }

    private static boolean startNear(long nowMs, long startMs) {
        return Math.abs(nowMs - startMs) < 15000;
    }

    /**
     * The page is somewhere else than the start spot, so it's sent there (again). Not while it loads right there: every
     * jump makes it load from the beginning, and after five of those the stream was said not to go back that far.
     */
    static boolean startMissed(long nowMs, long startMs, int readyState) {
        return startMs > 0 && readyState >= 2 && !startNear(nowMs, startMs);
    }

    /**
     * Where to load the stream again: where it plays, or, until the start spot has landed, still that spot (a page
     * still starting says 0:00, and loading there would lose your place).
     */
    static long resumeSpot(boolean trusted, long posMs, long startMs) {
        return trusted ? posMs : startMs;
    }

    private long resumeSpot() {
        return resumeSpot(positionTrusted, posMs, startMs);
    }

    /** {@code words} is null until they're loaded: lines are hidden from the start, and get their emotes and cheers then. */
    static final String TWITCH_EMOTES_JS =
            "(function(words,hide,bots,botNames,users,nosup,cheers,bitsOne,bitsMany,subRe,subs,noticeRe,replies){var w=window,d=document;" + TWITCH_LINE_JS
                    // The words are looked up in a list with nothing of JavaScript's own in it: "constructor" is a word, not an emote.
                    + "w.__rwE={words:Object.assign(Object.create(null),words||{}),got:words?2:1,hide:hide,bots:bots,names:botNames,users:users||[],nosup:nosup,replies:!!replies,cheers:cheers||[],one:bitsOne,many:bitsMany,"
                    + "subRe:new RegExp(subRe,'i'),subs:subs,noticeRe:new RegExp(noticeRe,'i')};"
                    + "var L=/[\\p{L}\\p{N}]/u;"
                    // A name and its login, learnt from the lines they wrote (a few hundred at most): a line that answers or
                    // mentions either one goes when the other is hidden.
                    + "function hid(n){var U=w.__rwE.users,A=w.__rwAka,o=A&&A.m[n];return U.indexOf(n)>=0||(!!o&&U.indexOf(o)>=0);}"
                    + "function fix(li){if(!li||li.nodeType!==1||li.tagName!=='LI')return;var E=w.__rwE;"
                    // Each line is worked through once, and once more when the words come after it (not one already said as a
                    // sub: its words are Sidestream's by then).
                    + "if((li.__rwe||0)<E.got&&!li.__rwSub){li.__rwe=E.got;var fs=li.querySelectorAll('.text-fragment');"
                    + "for(var i=0;i<fs.length;i++){var f=fs[i],t=f.textContent||'',ps=t.split(/(\\s+)/),hit=false;"
                    + "for(var k=0;k<ps.length;k++)if(E.words[ps[k]]){hit=true;break;}"
                    + "if(!hit)continue;var frag=d.createDocumentFragment();"
                    + "ps.forEach(function(p){var u=E.words[p];if(u){var im=d.createElement('img');im.src=u;im.alt=p;im.className='chat-line__message--emote __rw7';"
                    + "im.style.cssText='height:1.6em;width:auto;vertical-align:middle;margin:0 1px';frag.appendChild(im);}else if(p)frag.appendChild(d.createTextNode(p));});"
                    + "f.textContent='';f.appendChild(frag);}"
                    + "var m=li.querySelector('.video-chat__message');var txt='';"
                    // Cheers are written as words ("Cheer100"): they become the line's Bits, shown like live chat's ("💎 100 Bits").
                    + "if(m&&E.cheers.length){var re=new RegExp('^('+E.cheers.join('|')+')(\\\\d{1,7})$','i'),bits=0,fr=m.querySelectorAll('.text-fragment');"
                    + "for(var i=0;i<fr.length;i++){var ns=[].slice.call(fr[i].childNodes);for(var q=0;q<ns.length;q++){var n=ns[q];if(n.nodeType!==3)continue;"
                    + "var ps=n.nodeValue.split(/(\\s+)/),keep=[],cut=false;for(var k=0;k<ps.length;k++){var x=re.exec(ps[k]);"
                    + "if(x){bits+=+x[2];cut=true;if(ps[k+1]&&/^\\s+$/.test(ps[k+1]))k++;}else keep.push(ps[k]);}if(cut){if(!li.__rwRaw)li.__rwRaw=m.cloneNode(true);n.nodeValue=keep.join('');}}}"
                    + "if(bits>0){var lab=d.createElement('span');lab.className='__rwBits';"
                    + "lab.textContent=bits===1?E.one:E.many.replace('%%s',bits.toLocaleString('en-US'));lab.style.display='block';"
                    + "var c0=m.querySelector('.text-fragment');if(c0)c0.parentNode.insertBefore(lab,c0);else m.appendChild(lab);li.__rwBits=lab;}}"
                    + "if(m){var ts=m.querySelectorAll('.text-fragment,.mention-fragment,a');for(var j=0;j<ts.length;j++){"
                    + "var c=ts[j].cloneNode(true);[].forEach.call(c.querySelectorAll('img'),function(x){x.remove();});txt+=c.textContent||'';}}"
                    // Whom the line answers or mentions (Twitch writes an answer as "@name" before the words), as it was written.
                    + "li.__rwTo=m?mentioned((li.__rwRaw||m).textContent):[];"
                    // A cheer (Bits: a picture from Twitch's /actions/ path) is support, never emote-only.
                    + "var cheer=!!li.__rwBits||(!!m&&[].some.call(m.querySelectorAll('img'),function(x){return /\\/actions\\//.test(x.src||'');}));"
                    + "li.__rwOnly=!!m&&!cheer&&!L.test(txt)&&(!!m.querySelector('img')||txt.trim().length>0);"
                    // A cheer with no words beside it (amounts are only digits) is support on its own: hidden while support is.
                    + "li.__rwSup=cheer&&!/\\p{L}/u.test(txt);"
                    // A sub, resub or gift: Twitch writes it as a line from the person, starting with their own name.
                    + "var who0=((li.querySelector('.chat-author__display-name,[data-a-target=chat-message-username]')||{}).textContent||'').trim().toLowerCase();"
                    + "if(who0&&txt.trim().toLowerCase().indexOf(who0+' ')===0&&E.noticeRe.test(txt.trim().slice(who0.length).trim())){li.__rwSup=li.__rwSub=true;"
                    // Said as live chat says it (Support.pageSub, from the same pattern and labels): the name once, Twitch's sentence gone.
                    + "var rest=txt.trim().slice(who0.length).trim(),x=E.subRe.exec(rest),lab=rest;"
                    + "if(x){var pl=x[1]||'Prime',n=+(x[2]||0);lab=!n?E.subs.sub[pl]:n>1?E.subs.resubN[pl].replace('%%s',n.toLocaleString('en-US')):E.subs.resub[pl];}"
                    // Twitch's own words are kept (__rwRaw) for the line reader, which reads it as support from them. The page puts
                    // no space after the name's ":", so the label starts with a break point (zero width): a long line wraps
                    // between the name and the label, never inside a word.
                    + "if(!li.__rwRaw)li.__rwRaw=m.cloneNode(true);"
                    + "var sf=m.querySelectorAll('.text-fragment,.mention-fragment,a');if(sf.length){sf[0].textContent='\\u200b'+lab;for(var j=1;j<sf.length;j++)sf[j].remove();}}"
                    + "var who=chatterName(who0);li.__rwWho=who;li.__rwLogin=loginOf(li);"
                    + "if(who&&li.__rwLogin&&li.__rwLogin!==who){var A=w.__rwAka;if(!A||A.n>=300)A=w.__rwAka={n:0,m:Object.create(null)};if(!A.m[who]){A.n++;A.m[who]=li.__rwLogin;A.m[li.__rwLogin]=who;}}"
                    + "li.__rwBot=E.names.indexOf(who)>=0||/^![\\p{L}\\p{N}]/u.test(txt.trim());}"
                    + "if(li.__rwBits)li.__rwBits.style.display=E.nosup?'none':'block';" // its own line: what they said starts under it
                    + "li.style.display=E.users.indexOf(li.__rwWho)>=0||(li.__rwLogin&&E.users.indexOf(li.__rwLogin)>=0)||(E.replies&&li.__rwTo&&li.__rwTo.some(hid))||(E.hide&&li.__rwOnly)||(E.bots&&li.__rwBot)||(E.nosup&&li.__rwSup)?'none':'';}"
                    // Twitch rebuilds the list after a seek: __rwFix (run with each poll) finds the new one. Its lines are gone
                    // over once, as it's found (or, {@code all}, when these settings change); lines added later go through
                    // the list's watcher, so a poll on the same list does nothing.
                    + "w.__rwFix=function(all){var ul=d.querySelector('.__tw_chat ul')||d.querySelector('.video-chat__message-list-wrapper ul');if(!ul)return false;"
                    + "var fresh=ul.__rwObs!==ul;if(fresh||all)[].forEach.call(ul.children,fix);"
                    + "if(fresh){ul.__rwObs=ul;new MutationObserver(function(ms){ms.forEach(function(x){[].forEach.call(x.addedNodes,fix);});})"
                    + ".observe(ul,{childList:true});}"
                    // The words are in once __rwE is set: with no list yet, the poll's __rwFix goes over it when it comes.
                    + "return true;};w.__rwFix(true);return true;})(%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)";

    private String hiddenChattersJson(Service service) {
        return new org.json.JSONArray(store.hiddenChatters(service)).toString();
    }

    @Override
    LiveChat liveChatView() {
        return liveChat;
    }

    @Override
    ChatStats chatStatsView() {
        return chatStats;
    }

    @Override
    boolean replayChatHere() {
        return replayChatThere();
    }

    @Override
    boolean ownChatLines() {
        return !pageChat();
    }

    @Override
    boolean ownReplayPanel() {
        return chat != null || twitchVodPage;
    }

    @Override
    ChatSource replayChatSource() {
        return video == null ? null : Provider.of(video.service).chat(video);
    }

    @Override
    void toggleReplayChat() {
        toggleChat(false);
        if (video.service == Service.TWITCH && chatWanted(false)) openVodPage();
    }

    @Override
    void applyLiveChat() {
        if (liveChat != null) liveChat.relayout();
        syncLiveBarMargin();
    }

    @Override
    void applyReplayChat() {
        applyChatLayout();
    }

    @Override
    void rehint() {
        if (overlay != null) overlay.hint(barHint(several()));
        if (liveBar != null) liveBar.setSeveral(several());
    }

    @Override
    void chatTextSizeChanged() {
        if (chat != null) chat.applyTextSize();
        if (feed != null) feed.applyTextSize();
        if (ytFeed != null) ytFeed.applyTextSize();
    }

    @Override
    void refreshChatFilters() {
        if (liveChat != null) liveChat.applyEmoteOnly();
        if (chat != null) chat.applyEmoteOnly();
        if (feed != null) feed.applyEmoteOnly();
        if (ytFeed != null) ytFeed.applyEmoteOnly();
        if (twitchVodPage) sendTwitchEmotes();
        filterYoutubeReplay();
        if (ytChat != null) styleYtChat(); // badges and profile pictures in YouTube's own chat
    }

    /**
     * YouTube renders replay rows itself. Recheck current and newly inserted messages after a seek. Hidden: chatters
     * hidden in Sidestream, and support with nothing said (stickers, gifts, memberships) while support isn't shown.
     */
    private void filterYoutubeReplay() {
        if (ytChat == null || !ytChatOk) return;
        String args = hiddenChattersJson(Service.YOUTUBE) + "," + !store.showSupport() + "," + store.hideHiddenReplies();
        if (args.equals(ytFilter)) return; // its watcher already checks each row as it comes
        ytFilter = args;
        ytChat.evaluateJavascript(YT_FILTER + "(" + args + ")", null);
    }

    /** A YouTube chat row that's support with nothing said: a Super Sticker, gifted memberships, or a Super Chat or membership without words. */
    static final String YT_SUPPORT_ONLY = "function supportOnly(e){var t=e.tagName.toLowerCase();"
            + "if(t.indexOf('sticker')>=0||t.indexOf('gift')>=0)return true;"
            + "if(t.indexOf('membership')<0&&t.indexOf('paid-message')<0)return false;var m=e.querySelector('#message');return !m||!m.textContent.trim();}";

    /** The name on a YouTube chat row: its own text only, as a badge inside it can have words too. */
    static final String YT_AUTHOR = "function authorName(e){var a=e.querySelector('#author-name'),s='';"
            + "if(a)for(var n=a.firstChild;n;n=n.nextSibling)if(n.nodeType==3)s+=n.nodeValue;return s.trim();}";

    /** The button on a YouTube chat row that names who it answers (its {@code title}); null on a row that answers nobody. */
    static final String YT_ANSWERS = "function answerButton(e){var D=e.data||(e.polymerController||{}).data||{},bs=D.beforeContentButtons||[],b=null;"
            + "for(var k=0;k<bs.length;k++){var v=bs[k].buttonViewModel;if(v&&v.iconName=='MESSAGE')b=v;}return b&&b.title?b:null;}";

    /**
     * The replay page's rows, checked as they come: hidden chatters and, while support isn't shown, support with nothing
     * said are hidden ({@code data-rw-hidden}); support with words looks like any other message ({@code data-rw-plain}).
     */
    static final String YT_FILTER = "(function(names,nosup,replies){var w=window,d=document;"
            + "if(w.__rwHiddenObserver)w.__rwHiddenObserver.disconnect();"
            + "if(!names.length&&!nosup){d.querySelectorAll('[data-rw-hidden],[data-rw-plain]').forEach(function(e){e.removeAttribute('data-rw-hidden');e.removeAttribute('data-rw-plain')});return;}"
            + "var selector='yt-live-chat-text-message-renderer,yt-live-chat-paid-message-renderer,yt-live-chat-paid-sticker-renderer,"
            + "yt-live-chat-membership-item-renderer,ytd-sponsorships-live-chat-gift-purchase-announcement-renderer,"
            + "ytd-sponsorships-live-chat-gift-redemption-announcement-renderer';"
            + YT_SUPPORT_ONLY + YT_AUTHOR + YT_ANSWERS + CHATTER_NAME_JS
            // A hidden chatter's row is never a plain one: the plain look sets how it shows, and would show it. A row
            // that answers or @mentions one goes with it ({@code replies}: while those are hidden too).
            + "function about(e){var b=answerButton(e),q=e.querySelector('#message'),o=mentioned(q?q.textContent:'');if(b)o.push(chatterName(b.title));return o;}"
            + "function check(e){var gone=names.indexOf(chatterName(authorName(e)))>=0||(replies&&about(e).some(function(n){return names.indexOf(n)>=0;}));"
            + "if(gone||(nosup&&supportOnly(e)))e.setAttribute('data-rw-hidden','');else e.removeAttribute('data-rw-hidden');"
            + "if(!gone&&nosup&&e.tagName.toLowerCase()!=='yt-live-chat-text-message-renderer'&&!supportOnly(e))e.setAttribute('data-rw-plain','');else e.removeAttribute('data-rw-plain');}"
            + "d.querySelectorAll(selector).forEach(check);"
            // One new row comes as several changes: each row is checked once for all of them.
            + "w.__rwHiddenObserver=new MutationObserver(function(ms){var rows=new Set(),note=function(e){rows.add(e);};ms.forEach(function(m){"
            + "var e=m.target.nodeType===1?m.target:m.target.parentElement;if(e){var row=e.closest(selector);if(row)note(row);}"
            + "m.addedNodes.forEach(function(n){if(n.nodeType!==1)return;if(n.matches(selector))note(n);else n.querySelectorAll(selector).forEach(note);});});rows.forEach(check);});"
            + "w.__rwHiddenObserver.observe(d.body,{childList:true,subtree:true,characterData:true});})";

    /**
     * A Super Chat or member's message while support isn't shown: drawn like any other message (photo, name, words),
     * without its coloured card, amount or membership heading.
     */
    static final String YT_PLAIN_CSS = "[data-rw-plain]{display:block!important;padding:4px 10px!important;font-size:14px!important;line-height:20px!important}"
            + "[data-rw-plain] #card,[data-rw-plain] #header,[data-rw-plain] #content{background:transparent!important;border:0!important;"
            + "box-shadow:none!important;padding:0!important;margin:0!important;min-height:0!important;width:auto!important;color:inherit!important;position:static!important}"
            + "[data-rw-plain] #card{display:block!important;position:relative!important;padding-left:40px!important;min-height:24px!important}"
            + "[data-rw-plain] #author-photo{position:absolute!important;left:0!important;top:0!important;width:24px!important;height:24px!important;margin:0!important}"
            + "[data-rw-plain] #author-photo img{width:24px!important;height:24px!important}"
            + "[data-rw-plain] #header,[data-rw-plain] #header-content,[data-rw-plain] #header-content-primary-column,[data-rw-plain] #header-content-inner-column,"
            + "[data-rw-plain] #single-line,[data-rw-plain] #author-name-chip,[data-rw-plain] #content,[data-rw-plain] #message{display:inline!important;padding:0!important;margin:0!important}"
            + "[data-rw-plain] yt-live-chat-author-chip{display:inline-flex!important;margin-right:8px!important;vertical-align:top}"
            // Names in the colours of ordinary lines: grey, members green, moderators blue.
            + "[data-rw-plain] #author-name{color:#aaa!important;font-size:14px!important;font-weight:500!important;line-height:20px!important}"
            + "[data-rw-plain] #author-name.member{color:#2ba640!important}[data-rw-plain] #author-name.moderator{color:#5e84f1!important}"
            + "[data-rw-plain] #message{color:#fff!important;font-size:14px!important;line-height:20px!important;overflow-wrap:anywhere!important}"
            + "[data-rw-plain] #purchase-amount-column,[data-rw-plain] #purchase-amount,[data-rw-plain] #purchase-amount-chip,[data-rw-plain] #header-primary-text,"
            + "[data-rw-plain] #header-subtext,[data-rw-plain] #leaderboard-badge,[data-rw-plain] #gradient-container,[data-rw-plain] #menu,"
            + "[data-rw-plain] #creator-heart-button,[data-rw-plain] #action-buttons,[data-rw-plain] #footer,[data-rw-plain] #lower-bumper,"
            + "[data-rw-plain] #input-container,[data-rw-plain] #timestamp{display:none!important}";


    /** Sends what to hide, and the emote words once they're loaded, to Twitch's chat replay page. */
    private void sendTwitchEmotes() {
        if (web == null || !twitchVodPage) return;
        String js = String.format(java.util.Locale.ROOT, TWITCH_EMOTES_JS,
                twitchEmoteWords == NO_WORDS ? "null" : new JSONObject(twitchEmoteWords).toString(), store.hideEmoteOnly() ? "true" : "false",
                store.hideBots() ? "true" : "false", LiveChat.botNamesJson(), hiddenChattersJson(Service.TWITCH), store.showSupport() ? "false" : "true",
                new org.json.JSONArray(twitchCheers == null ? java.util.Collections.emptySet() : twitchCheers).toString(),
                JSONObject.quote(Support.keep(Support.bits(1))), JSONObject.quote(Support.keep(Support.BITS_ICON + " " + I18n.t("%s Bits"))),
                JSONObject.quote(Support.PAGE_SUB), new JSONObject(Support.pageSubLabels()).toString(), JSONObject.quote(Support.PAGE_NOTICE),
                store.hideHiddenReplies() ? "true" : "false");
        final java.util.Map<String, String> sent = twitchEmoteWords;
        if (js.equals(takenTwitchJs)) return; // the page has just this: another setting changed
        takenTwitchJs = null; // from here on this one may be in, whatever it answers: the one before must not count as there
        final int generation = loadGeneration;
        web.evaluateJavascript(js, r -> {
            if (!emotesTaken(r, generation, loadGeneration)) return;
            sentEmoteWords = sent;
            takenTwitchJs = js;
        });
    }

    /**
     * The page took the emote words ({@code answer} "true": they're in, with or without a chat list yet), and it's still
     * the page they were sent to: an answer from the page before a reload would make the new one look done.
     */
    static boolean emotesTaken(String answer, int sentTo, int now) {
        return sentTo == now && "true".equals(answer);
    }
    private long startMs;

    private FrameLayout root;
    private final StreamHealth health;
    private ChatStats chatStats;
    private WebView web;
    private FrameLayout cover;
    private TextView coverText;
    private SeekBar overlay;
    /** Past streams: the hype map, clips or Most replayed, and their lists. */
    private SeekMaps maps;
    /** Even volume's gain in the page now (dB; NaN: nothing measured), read while Stream health shows. */
    private float evenDb = Float.NaN;
    /** Polls since the page loaded: an embed that hasn't started gets a nudge. */
    private int embedPolls;
    private LiveScrub scrub;
    /** Watch time for Settings → Stats. */
    private final Stats.Ticker stats = new Stats.Ticker(host.session(), new Stats.Source() {
        @Override
        public Stats.Item item() {
            return Stats.Item.of(video, channel, host.count());
        }

        @Override
        public boolean playing() {
            return found && !paused && !ended && !ad && host.isActive(WebStream.this);
        }

        @Override
        public boolean streaming() {
            return found && !paused && !ended; // ads too
        }

        @Override
        public long dataWeight() {
            // The site's player picks its quality by its size on screen: a bigger tile uses more data.
            return web == null ? 1 : Math.max(1, (long) web.getWidth() * web.getHeight());
        }
    });
    private ChatPanel chat;
    /** YouTube's own chat replay page, kept in step with the video. */
    private WebView ytChat;
    /** Whether YouTube's page turned out to have a chat replay (videos that were never live streams have none). */
    private boolean ytChatOk;
    /** The address of YouTube's chat replay page for this video: null until known, "" when it has none. */
    private String ytChatUrl;
    /** Its page lost its renderer: the stream plays on without it (making another could go the same way). */
    private boolean ytChatLost;
    /** Chat stats began counting the page's lines (once for the stream, however often the page comes and goes). */
    private boolean ytStatsBegun;
    /** What the page was last given (null: nothing yet): its background, its style, and what its rows hide. */
    private Boolean ytClear;
    private String ytStyle, ytFilter;
    /** The page's lines are being read ({@link #ytCount} is due). */
    private boolean ytCounting;
    private LiveChat liveChat;
    private boolean webLoaded;
    /** The player was taken over from the last Twitch stream: change its channel instead of loading a page. */
    private boolean warm;
    private int loadGeneration;
    private boolean waitingForSwitch;
    private long twitchStart;
    private boolean reusedPlayer, retriedPlayer;

    // The embed acknowledging setChannel does not mean it has started playing.
    private final Runnable switchDeadline = () -> {
        if (this.resumed && !this.userPaused && !livePaused) retrySwitch();
    };

    private void retrySwitch() {
        if (!waitingForSwitch || web == null || isFinishing()) return;
        waitingForSwitch = false;
        warm = false;
        retriedPlayer = true;
        openedAt = SystemClock.uptimeMillis();
        load(0); // one fresh page, which never arms another switch deadline
    }
    /** Twitch's player answered at least once (only then is it worth keeping for the next stream). */
    private boolean embedUp;
    private float speed = 1f;
    private boolean catchUp;

    // Player state from the last poll.
    private boolean found, paused = true, ended, ad;
    private int readyState;
    private long posMs, durMs;

    private boolean startApplied;
    private int seekRetries;
    private boolean positionTrusted; // false until the start seek has landed, so 0:00 is never saved over a resume point
    private long pendingSeekMs = -1;
    /** Clicks given to a page that won't start (a "Start watching" notice), and when the last was. */
    private int gateTaps;
    private long gateTapAt;
    private static final long GATE_TAP_AFTER_MS = 12_000;
    /**
     * Plays (true) or pauses the video v on Twitch's own page, with the page's button: its player pauses again a while
     * after the video is played behind its back. At most one press in 1.5 s, as the button takes a moment to change.
     */
    static final String TWITCH_PLAY_JS = "(function(v,on){var b=document.querySelector('[data-a-target=\"player-play-pause-button\"]'),n=Date.now();"
            + "if(n-(window.__rwPress||0)<1500)return;"
            + "if(b&&b.getAttribute('data-a-player-state')===(on?'paused':'playing')){window.__rwPress=n;b.click();}"
            + "else if(v.paused===on){if(on){var p=v.play();if(p&&p.catch)p.catch(function(){});}else v.pause();}})";
    /** Twitch's own page (past streams): its notices' buttons, clicked as soon as they appear. */
    static final String GATE_JS = "(function(){var s=['content-classification-gate-overlay-start-watching-button',"
            + "'player-overlay-mature-accept','consent-banner-accept'];for(var i=0;i<s.length;i++){"
            + "var b=document.querySelector('[data-a-target=\"'+s[i]+'\"]');if(b){b.click();return 1;}}return 0;})()";
    private long openedAt;
    private int playingPolls;
    private boolean userPaused;
    private boolean switchingToLive;
    private int switchRequest;

    private void cancelLiveSwitch() {
        switchingToLive = false;
        switchRequest++;
    }
    private boolean reloading;

    private final EvenVolume.Page volumePage = new EvenVolume.Page();

    /** Aim for the pane's slot nearest one second from now. A late tick won't move subsequent slots. */
    static long pollDelay(long now, int pane, int count) {
        if (count <= 1) return POLL_MS;
        long offset = pane * POLL_MS / MultiView.MAX;
        long until = (offset + POLL_MS - now % POLL_MS) % POLL_MS;
        return until >= POLL_MS / 2 ? until : until + POLL_MS;
    }

    private void schedulePoll() {
        int count = host.count();
        int pane = count > 1 ? Math.max(0, host.paneIndex(this)) : 0;
        main.postDelayed(poll, pollDelay(SystemClock.uptimeMillis(), pane, count));
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!polls(web != null, liveGone, resumed)) return;
            boolean numbers = health.shown() || barShows() || (!twitchVodPage && dropsDue()); // Stream health, the quality on the bar, or a look at dropped frames
            android.webkit.ValueCallback<String> then = pollAnswer();
            String before = volumePage.syncJs(EvenVolume.on);
            if (twitchVodPage) Embed.call(web, before, VOD_FN, TWITCH_VOD_POLL_JS, twitchVodArgs(false), then);
            else if (sitePlayer()) Embed.call(web, before, SITE_FN, SITE_POLL, muted + "," + (numbers ? Embed.VIDEO_HEALTH : "null"), then);
            else web.evaluateJavascript(before + EMBED_POLL.replace("%b", Boolean.toString(numbers)), then);
            if (health.shown() && EvenVolume.on) web.evaluateJavascript(EvenVolume.DB_JS, r -> evenDb = EvenVolume.parseDb(r));
            schedulePoll();
        }
    };

    /** The stream's bar is up (or the one for going back through a live stream), with the picture's quality on it: asked for as long as it is, since a fixed quality has no other look at it. */
    private boolean barShows() {
        StreamBar bar = liveBar != null ? liveBar : overlay;
        return bar != null && bar.getVisibility() == View.VISIBLE || scrub != null && scrub.active();
    }

    /** What to do with a poll's answer: read it, unless the page has been replaced or the screen left since it was asked. */
    private android.webkit.ValueCallback<String> pollAnswer() {
        int generation = loadGeneration;
        return result -> {
            if (generation == loadGeneration && resumed && !oldPageAnswers(SystemClock.uptimeMillis(), oldPageUntil)) onPoll(result);
        };
    }

    /**
     * Until when (uptime ms) the page in the player is the one being replaced; 0 once the new one has taken over. A
     * reload is asked of a player that still holds the stalled page, and that page goes on answering "there is a
     * picture" until the new one arrives: the loading screen came down at once and the bare site showed as it loaded.
     */
    private long oldPageUntil;
    /** How long a new page gets to take over before the answers count again whatever happened to it. */
    static final long NEW_PAGE_MS = 15_000;

    /** Whether an answer still comes from the page that is being replaced. */
    static boolean oldPageAnswers(long now, long until) {
        return now < until;
    }

    /** Opens a new page in the player, in place of the one it holds. */
    private void open(String url) {
        oldPageUntil = SystemClock.uptimeMillis() + NEW_PAGE_MS;
        web.loadUrl(url);
    }

    /** Twitch past streams play on their own page when its chat replay is wanted, to show or to count. */
    private static boolean vodPage(Store store) {
        return store.chatVisible() || store.chatStatsPanel();
    }

    /**
     * Whether the page is asked how it's playing (every second): only with a page, and only between begin()/resume()
     * and pause(). A page that finishes loading while the screen is away starts nothing; resume() starts it again.
     */
    static boolean polls(boolean hasPage, boolean liveGone, boolean resumed) {
        return hasPage && !liveGone && resumed;
    }

    /** Twitch past streams in multi-view: chat lines read off the page, shown in Sidestream's own panel. */
    private ChatPanel feed;

    private boolean feedMode() {
        return twitchVodPage && feed != null && several();
    }

    /** Twitch's own page shows its chat itself, inside the player (in multi-view Sidestream shows it instead). */
    private boolean pageChat() {
        return twitchVodPage && !feedMode();
    }

    /**
     * Where a line the chat page shows now is in the stream: {@code startedAt} plus how far into the video it plays (the
     * page writes no times, but shows each line as playback reaches it). Both pages start their chat over as soon as a
     * jump begins, so its lines are from where it goes ({@code jumpTo}, -1: no jump). 0 when that isn't known: no start
     * time, or {@code known} is false (before the start seek has landed, or while a spot is being chosen).
     */
    static long pageLineAt(long startedAt, long posMs, long jumpTo, boolean known) {
        long at = jumpTo >= 0 ? jumpTo : posMs;
        return startedAt > 0 && known && at >= 0 ? startedAt + at : 0;
    }

    private long pageLineAt(long startedAt) {
        return pageLineAt(startedAt, posMs, jumpTo, positionTrusted && pendingSeekMs < 0);
    }

    /** One message the page added: name, colour, badges and pieces (text and emote pictures). */
    static ChatSource.Message pageMessage(JSONObject j, long at) {
        ChatSource.Message m = new ChatSource.Message();
        m.at = at;
        m.user = j.optString("u");
        // Known by the login too: hidden chatters, and what answers or mentions them, go as on the page itself.
        String login = j.optString("l");
        if (!login.isEmpty() && !login.equalsIgnoreCase(m.user)) Store.alsoKnownAs(Service.TWITCH, m.user, login);
        m.color = cssColor(j.optString("c"));
        org.json.JSONArray b = j.optJSONArray("b");
        if (b != null && b.length() > 0) {
            m.badges = new java.util.ArrayList<>();
            for (int i = 0; i < b.length(); i++) {
                org.json.JSONArray x = b.optJSONArray(i);
                if (x != null && !x.optString(1).isEmpty()) m.badges.add(new Emotes.Part(x.optString(0), x.optString(1)));
                if (x != null) m.roles |= ChatStats.badgeRoles(x.optString(0));
            }
        }
        java.util.List<Emotes.Part> parts = new java.util.ArrayList<>();
        StringBuilder text = new StringBuilder();
        org.json.JSONArray p = j.optJSONArray("p");
        for (int i = 0; p != null && i < p.length(); i++) {
            org.json.JSONArray x = p.optJSONArray(i);
            if (x == null) continue;
            if ("e".equals(x.optString(0)) && !x.optString(2).isEmpty()) {
                if (text.length() > 0) parts.add(new Emotes.Part(text.toString(), null));
                text.setLength(0);
                parts.add(new Emotes.Part(x.optString(1), x.optString(2)));
            } else {
                String t = x.optString(1);
                if (parts.isEmpty() && text.length() == 0) t = t.replaceFirst("^\\s*:\\s*", ""); // the ": " after the name
                text.append(t);
            }
        }
        if (text.length() > 0) parts.add(new Emotes.Part(text.toString(), null));
        StringBuilder all = new StringBuilder();
        for (Emotes.Part x : parts) all.append(x.text);
        m.text = all.toString().trim();
        m.parts = parts;
        return m;
    }

    /** "rgb(r, g, b)" as a colour; grey when it can't be read. */
    private static final java.util.regex.Pattern CSS_RGB = java.util.regex.Pattern.compile("(\\d{1,3})\\D+(\\d{1,3})\\D+(\\d{1,3})");

    private static int cssColor(String css) {
        java.util.regex.Matcher x = CSS_RGB.matcher(css == null ? "" : css);
        if (!x.find()) return 0xFFB0B8BD;
        return 0xFF000000 | (Math.min(255, Integer.parseInt(x.group(1))) << 16) | (Math.min(255, Integer.parseInt(x.group(2))) << 8) | Math.min(255, Integer.parseInt(x.group(3)));
    }

    /** Short videos before a long recording are pre-rolls. Use the same cutoff for sound and playback state. */
    static int twitchVodMinSeconds(Video v) {
        return v != null && v.durationMs > 180_000 ? 65 : 0;
    }

    /** What {@link #TWITCH_VOD_POLL_JS} is called with. {@code pictureOnly}: the page trimmed to its video, without reading or showing its chat. */
    private String twitchVodArgs(boolean pictureOnly) {
        boolean on = true;
        // In multi-view Sidestream shows the chat itself (read off the page), so it can sit anywhere, the chat column too.
        boolean scrape = !pictureOnly && feedMode() && (chatWanted(false) || store.chatStatsPanel());
        boolean show = !pictureOnly && chatWanted(false) && chatHere() && !scrape;
        String pos = store.chatPosition();
        int area = Math.max(0, Math.min(3, store.chatArea()));
        int wPct = box.getWidth() > 0 ? Math.round(ChatLayout.widthIn(box, store) * 100f / box.getWidth()) : Math.round(ChatLayout.WIDTH[area] * 100);
        int hPct = Math.round(ChatLayout.CORNER_HEIGHT * 100);
        boolean side = ChatLayout.isSide(pos);
        boolean push = !ChatLayout.placedOver(store), clear = ChatLayout.seeThrough(store);
        String vl = push && pos.equals("left") ? wPct + "vw" : "0";
        String vw = push ? (100 - wPct) + "vw" : "100vw";
        String cl = pos.endsWith("left") ? "0" : (100 - wPct) + "vw"; // from the left also at the right: the page's own right edge is a little short of the screen's
        String cr = "auto";
        String ct = side || pos.startsWith("top") ? "0" : "auto";
        String cb = !side && pos.startsWith("bottom") ? "0" : "auto";
        String cw = wPct + "vw";
        String ch = side ? "100vh" : hPct + "vh";
        String co = "1";
        String cbg = clear ? "transparent" : "#000";
        String cfs = Math.max(11, Math.min(22, store.chatSize() + 1)) + "px";
        String csh = clear ? "0 1px 3px rgba(0,0,0,0.9)" : "none";
        String args = on + "," + show + ",'" + vl + "','" + vw + "','" + cl + "','" + cr + "','" + ct + "','" + cb
                + "','" + cw + "','" + ch + "','" + co + "','" + cbg + "','" + cfs + "','" + csh + "'," + store.chatBadges() + "," + scrape + "," + (!pictureOnly && (health.shown() || barShows()) ? Embed.VIDEO_HEALTH : "null")
                + "," + (!pictureOnly && !scrape && chatStats != null && chatStats.on() && (show || (store.chatStatsPanel() && chatHere()))) // single view: the page's own chat, read only to count it
                + "," + (pictureOnly ? "null" : String.valueOf(muted || holdingFirst)) + "," + twitchVodMinSeconds(video);
        return args;
    }
    @Override
    void overlayTimedOut() {
        if (liveBar != null) {
            if (!paused) liveBar.setVisibility(View.GONE);
        } else if (!paused && pendingSeekMs < 0) overlay.setVisibility(View.GONE);
    }

    /** YouTube's live player says where it is in the stream; Twitch's doesn't (its place comes from when the stream started). */
    @Override
    long[] playerLiveSpot(boolean startKnown) {
        if (liveRec.service != Service.YOUTUBE || posMs <= 0 || durMs <= 0) return null;
        long length = lengthSoFar(durMs, liveEdge(liveRec.startedAt, System.currentTimeMillis(), durMs), posMs, startKnown);
        return new long[]{posMs, Math.max(posMs, length)};
    }

    @Override
    void moreLiveRows(List<Sheet.Row> rows) {
        if (channel.service == Service.YOUTUBE) rows.add(captionsRow());
    }

    /** The spot being chosen is past what the player has loaded of a stream that is still going. */
    private boolean beyondLoaded() {
        return video != null && video.live && pendingSeekMs > lengthMs() - 5000;
    }

    private final Runnable applySeek = () -> {
        if (pendingSeekMs < 0) return;
        if (video != null && seekGoesLive(pendingSeekMs, seekMax(), video.live)) {
            // All the way forward in a stream that is still going: the live stream itself, not a newer copy to play out first.
            pendingSeekMs = -1;
            switchingToLive = true; // the bar says so until the live stream takes over
            updateOverlay();
            jumpToLive(); // saves the place first
            return;
        }
        if (beyondLoaded()) {
            // Past what the player has loaded of a stream that is still going: load a newer copy.
            long target = pendingSeekMs;
            pendingSeekMs = -1;
            reloadAt(target);
            return;
        }
        seekTo(pendingSeekMs);
        posMs = pendingSeekMs;
        pendingSeekMs = -1;
        positionTrusted = true;
        updateOverlay();
        scheduleHide();
    };

    @SuppressLint("SetJavaScriptEnabled")
    WebStream(Activity a, Host host, FrameLayout box, Store store, Channel c, Video v, long startMs, boolean atLive) {
        super(a, host, box, store);
        store.evenVolume(); // seed the document script, including after a settings restore
        images = new ImageLoader();
        video = v;
        channel = v == null ? c : null;
        this.startMs = startMs;
        if (video != null) {
            durMs = video.durationMs;
            posMs = startMs;
            positionTrusted = startMs == 0;
        }

        root = new FrameLayout(a);
        // Its first layout and every new size: a page taken over from another player is laid out at the bounds it
        // had there, which its own listener (pageLaid) doesn't count as a change.
        root.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) main.post(this::placePanels); // after the web view has its new size
        });
        root.setBackgroundColor(0xFF000000);

        // Twitch live: take over the last Twitch stream's player if it's still kept (it only needs the channel changed).
        WebView kept = video == null && c.service == Service.TWITCH ? TwitchWarm.take(a) : null;
        warm = kept != null;
        WebView ready = video != null && video.service == Service.TWITCH ? TwitchReady.take(a, video) : null;
        prepared = ready != null;
        twitchVodPage = prepared || (video != null && video.service == Service.TWITCH && vodPage(store));
        web = kept != null ? kept : ready != null ? ready : TwitchWarm.make(a);
        show(web, null);

        if (video != null) {
            if (replayChat(video, p -> {
                chat = p;
                root.addView(p, new FrameLayout.LayoutParams(Ui.dp(a, CHAT_W), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
            }, this::applyChatLayout) != null) {
                // the service's own chat replay
            } else if (video.service == Service.YOUTUBE && !video.live) {
                findYtChat();
            } else if (video.service == Service.TWITCH) {
                feed = new ChatPanel(a, null, store);
                feed.chatOf(video, video.channelId);
                feed.setVisibility(View.GONE);
                root.addView(feed, new FrameLayout.LayoutParams(Ui.dp(a, CHAT_W), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
            }
        } else {
            liveChat = newLiveChat(this::syncLiveBarMargin);
            liveChat.attach(root, web);
        }

        // Black cover while the page loads, so the full page doesn't flash before it is trimmed.
        cover = new FrameLayout(a);
        cover.setBackgroundColor(0xFF000000);
        LinearLayout cl = new LinearLayout(a);
        cl.setOrientation(LinearLayout.VERTICAL);
        cl.setGravity(Gravity.CENTER_HORIZONTAL);
        coverSpinner = Ui.spinner(a);
        cl.addView(coverSpinner, new LinearLayout.LayoutParams(Ui.dp(a, NativeStream.SPINNER_DP), Ui.dp(a, NativeStream.SPINNER_DP)));
        coverText = Ui.text(a, NativeStream.startLabel(atLive, startMs), Sp.NAME, Ui.TEXT, false);
        coverText.setGravity(Gravity.CENTER);
        coverText.setPadding(0, Ui.dp(a, 14), 0, 0);
        cl.addView(coverText, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cover.addView(cl, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addPausedSign(root, () -> web, cl);

        if (video != null) {
            overlay = newBar(new SeekBar(a, images, video, barHint(several())));
            overlay.setBookmarks(store.bookmarks(video));
            overlay.setVisibility(View.GONE);
            root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
            maps = new SeekMaps(a, store, video, chat == null ? null : chat.source(), new SeekMaps.Player() {
                @Override
                public long pos() {
                    return posMs;
                }

                @Override
                public void jump(long ms) {
                    seekTo(ms);
                    posMs = ms;
                    positionTrusted = true;
                    userPaused = false;
                    play();
                    updateOverlay();
                }

                @Override
                public SeekBar bar() {
                    return overlay;
                }

                @Override
                public Runnable back(String rowStart) {
                    return backTo(false, rowStart);
                }
            });
            maps.start();
        } else {
            liveBar = newBar(new LiveBar(a, images, store, channel.service, this::leads, () -> host.addStream(this), this::showOverlay));
            scrub = new LiveScrub(a, images, root, store, io, main, this::playInPlace, this::ownPill);
            scrub.behind = this::behindFromPause;
            scrub.opening = this::loading;
            scrub.channelBar = liveBar;
            scrub.showBar = this::showOverlay;
            liveBar.show(channel);
            liveBar.setVisibility(View.GONE);
            root.addView(liveBar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        }

        // Chat over whatever else is on the picture but a past stream's bar; the bars end beside it (ChatLayout.keepBarClear).
        for (View panel : new View[]{liveChat == null ? null : liveChat.panel(), chat, feed, ytChat}) if (panel != null) panel.bringToFront();

        health = new StreamHealth(root, store);
        health.moved = this::barMoved;
        if (liveBar != null) health.bottomBars.add(liveBar);
        if (overlay != null) health.bottomBars.add(overlay);
        if (scrub != null) scrub.bars = health.bottomBars;
        health.who = this::whoLabel;
        health.chatShown = () -> chatOn() || (liveChat != null && liveChat.visible()) || (feed != null && feed.getVisibility() == View.VISIBLE);
        chatStats = new ChatStats(a, store, io, health, this::factsChanged);
        chatStats.onSwitched = () -> {
            if (video != null && video.service == Service.TWITCH && vodPage(store)) openVodPage();
            relayout();
        };
        if (liveChat != null) liveChat.stats = chatStats;
        if (video != null && (chat != null || feed != null)) {
            if (chat != null) chat.stats = chatStats;
            if (feed != null) feed.stats = chatStats;
            chatStats.reset(video.service, true);
            if (chat != null) {
                chatStats.active(true);
                chatStats.past(video, Provider.of(video.service).chat(video));
            } else chatStats.past(video, null); // Twitch's page chat: counted as it plays, saved and carried on like the others
        }
        dimOverlay = Ui.dimOverlay(a, video != null ? video.title : channel.name);
        root.addView(dimOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        box.addView(root, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        applyChatLayout();
    }

    /**
     * The page's place or size changed (the screen's, or a chat beside the video came, went or changed sides): the
     * panels follow where its video is now. It listens to the page itself as well as to the view around it, whose size
     * a chat beside the video doesn't change; and it is taken off a page this player lets go (a Twitch page is kept for
     * the next player, which mustn't hold on to this one).
     */
    private final View.OnLayoutChangeListener pageLaid = (view, l, t, r, b, ol, ot, or, ob) -> {
        if (view == web && (l != ol || t != ot || r != or || b != ob)) main.post(this::placePanels);
    };

    /** Puts a player's WebView on screen, behind everything else: filling it, or placed as {@code lp} says. */
    private void show(WebView w, ViewGroup.LayoutParams lp) {
        volumePage.reset();
        w.setBackgroundColor(0xFF000000);
        w.setWebViewClient(new RewindWebClient(this::playerGone) {
            @android.annotation.TargetApi(android.os.Build.VERSION_CODES.O)
            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (view == web) embedUp = false; // until playerGone (a moment later), not kept for another player as it closes
                return super.onRenderProcessGone(view, detail);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if (view == web) oldPageUntil = 0; // the new page is the one answering now
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != web) return;
                oldPageUntil = 0;
                volumePage.reset();
                if (!polls(web != null, liveGone, resumed)) return; // the screen is away: resume() starts it
                main.removeCallbacks(poll);
                main.post(poll);
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public Bitmap getDefaultVideoPoster() {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); // no grey play icon
            }
        });
        w.setFocusable(false);
        w.addOnLayoutChangeListener(pageLaid);
        root.addView(w, 0, lp != null ? lp : new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** What a player does once its page's renderer went away: */
    static final int GONE_WAITS_FOR_PLAY = 0, GONE_LOADS_NOW = 1, GONE_LOADS_ON_RESUME = 2, GONE_LOADS_PAUSED = 3;

    /**
     * Paused live, the page waits for play, which loads it again (as after {@link #letLiveGo}); else it loads again
     * where it was, as after a stall ({@link #recover}), once the screen is back if it's away; a past video you paused
     * loads there and stays paused ({@code pastPaused}).
     */
    static int afterGone(boolean livePaused, boolean pastPaused, boolean resumed) {
        return livePaused ? GONE_WAITS_FOR_PLAY : !resumed ? GONE_LOADS_ON_RESUME : pastPaused ? GONE_LOADS_PAUSED : GONE_LOADS_NOW;
    }

    /** The page went while the screen was away: it loads again when the screen is back. */
    private boolean recoverOnResume;

    /** The player's page lost its renderer (it crashed, or was closed for memory; it's freed already): a new page takes its place. */
    private void playerGone(WebView dead) {
        if (isFinishing() || dead != web) return; // the screen closed meanwhile: release() lets the page go
        dead.removeOnLayoutChangeListener(pageLaid);
        web = TwitchWarm.make(a);
        show(web, dead.getLayoutParams()); // the same place, chat beside it and all
        if (liveChat != null) liveChat.video(web);
        prepared = false; // a new page: nothing loaded ahead in it, and no player to switch channel in
        warm = false;
        embedUp = false;
        long now = SystemClock.uptimeMillis();
        if (!waitsToLoad) lost = lostInARow(lost, lostAt, now); // else the one before, still waiting for its turn: it had nothing to do with it
        lostAt = now;
        if (lost > MOST_LOST && resumed && !livePaused) { // it would go on for good, with "Loading…" on the screen
            stall.gaveUp();
            stopped();
            return;
        }
        long wait = Math.max(0, loadsFrom - now);
        loadsFrom = now + wait + MultiView.WEB_STAGGER_MS;
        waitsToLoad = wait > 0;
        if (wait == 0) carryOnAfterGone();
        else {
            if (resumed && !livePaused) loadingCover();
            WebView mine = web;
            int load = loadGeneration;
            main.postDelayed(() -> {
                if (released || web != mine) return;
                waitsToLoad = false;
                if (load == loadGeneration) carryOnAfterGone(); // else you went elsewhere in it meanwhile, which loaded it
            }, wait);
        }
    }

    private void carryOnAfterGone() {
        carryOnAfterGone(afterGone(livePaused, video != null && userPaused, resumed));
    }

    /** You load it again after it said it stopped: its reloads and its lost pages are counted from none. */
    private void startAfresh() {
        tryStalledAgain();
        lost = 0;
    }

    /** Pages lost one soon after another before it's left to you, as with reloads that don't help ({@link Stall}). */
    static final int MOST_LOST = 3;
    static final long LOST_APART_MS = 60_000;
    private int lost;
    private long lostAt;
    /** The new page is there, but waits for its turn to load ({@link #loadsFrom}). */
    private boolean waitsToLoad;
    /** When the next lost page may load: several go together when memory is short, and loading together would take it all again. */
    private static long loadsFrom;

    static int lostInARow(int before, long lastAt, long now) {
        return before > 0 && now - lastAt < LOST_APART_MS ? before + 1 : 1;
    }

    /** Carries on in the player's new page, as {@link #afterGone} says. */
    private void carryOnAfterGone(int how) {
        switch (how) {
            case GONE_WAITS_FOR_PLAY:
                liveGone = true;
                web.setVisibility(View.INVISIBLE);
                break;
            case GONE_LOADS_NOW:
                recover();
                break;
            case GONE_LOADS_PAUSED:
                recover();
                userPaused = true; // as when paused while it loads (togglePlay): it loads on to its first picture and stops there
                holdFirstFrame(true);
                syncPaused();
                break;
            default:
                web.onPause();
                recoverOnResume = true;
        }
    }

    // ---------------- the recording, loaded ahead ----------------

    /** This player came from {@link TwitchReady} with its page loaded: the next load() leaves it be. */
    private boolean prepared;
    /** Polls left in which it's told again to play: the site's player can pause itself as the page changes place. */
    private int nudges;

    /** While a live Twitch stream is paused: its recording gets ready to carry on. */
    private final Runnable readyRecording = this::readyRecording;

    private void readyRecording() {
        if (livePaused && resumed && !carryingOn && web != null && liveRec != null && livePausedAt >= 0)
            TwitchReady.prepare(a, this, web, liveRec, carryOnAt(), twitchVodArgs(true));
    }

    private void getReady() {
        main.removeCallbacks(readyRecording);
        if (livePaused && channel != null && channel.service == Service.TWITCH && !store.shortOfMemory())
            main.postDelayed(readyRecording, READY_AFTER_MS);
    }

    /** The paused live player was let go to free memory. */
    private boolean liveGone;

    /** Frees the paused live player's memory: the recording behind it, held at the same moment, shows instead. False when it's gone already. */
    boolean letLiveGo() {
        if (liveGone || !livePaused || web == null) return false;
        liveGone = true;
        web.setVisibility(View.INVISIBLE);
        web.loadUrl("about:blank");
        return true;
    }

    private void dropReady() {
        main.removeCallbacks(readyRecording);
        TwitchReady.leave(this, handedOff);
    }

    @Override
    Channel channel() {
        return channel;
    }

    @Override
    Video video() {
        return video;
    }

    @Override
    void begin() {
        resumed = true;
        recoverOnResume = false; // it loads now anyway
        stats.start();
        if (video != null) store.recordWatched(Ui.channelOf(video));
        else {
            store.recordWatched(channel);
            refreshChannel(0);
        }
        openedAt = SystemClock.uptimeMillis();
        if (video == null && channel.service == Service.TWITCH) {
            twitchStart = openedAt;
            reusedPlayer = warm;
        }
        if (video != null || canLoadLive()) load(startMs);
        main.removeCallbacks(poll);
        schedulePoll();
    }

    @Override
    void setMuted(boolean m) {
        stats.changed();
        muted = m;
        applyMute(m || holdingFirst); // silent while it loads to its first picture (holdFirstFrame)
    }

    private void applyMute(boolean silent) {
        js("var mu=" + silent + ";" + TWITCH_SOUND_JS, "r.mute&&r.mute(" + silent + ");");
    }

    /**
     * The panels (Stream health, Chat stats) start where the video does, below or beside its black bars, as in the
     * app's own player: the page's 16:9 video in the web view. A replay page with its chat beside the video: its top.
     */
    private void placePanels() {
        WebView w = web;
        if (pausedSign != null) pausedSign.shape(chatInPage() ? 0 : WEB_RATIO); // a replay page with its chat beside the video: the page places it
        if (w == null || chatInPage() || w.getWidth() == 0 || w.getHeight() == 0) {
            health.place(several(), 0, 0, 0, 0);
            return;
        }
        int[] box = fit(w.getWidth(), w.getHeight(), WEB_RATIO);
        int left = w.getLeft() + box[0], top = w.getTop() + box[1];
        health.place(several(), left, top, root.getWidth() - left - box[2], root.getHeight() - top - box[3]);
    }

    @Override
    boolean chatInPage() {
        return twitchVodPage && video != null && feed == null;
    }

    @Override
    StreamHealth health() {
        return health;
    }

    @Override
    SeekBar seekBar() {
        return overlay;
    }

    @Override
    float barSpeed() {
        return speed;
    }

    /** As the page last said ({@link Embed#VIDEO_HEALTH}); 0 before that. Asked for while the bar is up. */
    private int pictureHeight;

    @Override
    int pictureHeight() {
        return pictureHeight;
    }

    @Override
    void relayout() {
        placePanels();
        routeChat();
        if (liveChat != null && channel != null && resumed) {
            liveChat.show(channel, chatHere());
            syncLiveBarMargin();
        }
        applyChatLayout();
    }

    @Override
    boolean usesArrow(int keyCode) {
        if (video == null) return liveBar.usesArrow(keyCode)
                || (scrub != null && scrub.active() && sideways(keyCode));
        return sideways(keyCode) && (pendingSeekMs >= 0 || overlay.getVisibility() == View.VISIBLE);
    }

    @Override
    boolean choosing() {
        return pendingSeekMs >= 0 || scrub != null && scrub.active();
    }

    @Override
    void hideOverlays() {
        main.removeCallbacks(hideOverlay);
        if (liveBar != null) liveBar.setVisibility(View.GONE);
        if (overlay != null && pendingSeekMs < 0) overlay.setVisibility(View.GONE);
    }

    /** True between begin()/resume() and pause(). */
    private boolean resumed;
    /** It has played at least once (before that, a slow start keeps its loading screen). */
    private boolean everPlayed;

    @Override
    boolean expectPlaying() {
        return resumed && everPlayed && !userPaused && !ended && !ad && pendingSeekMs < 0
                && (!reloading || SystemClock.uptimeMillis() - openedAt >= 15_000)
                && (video != null || (channel != null && channel.live));
    }

    @Override
    boolean playingNow() {
        // Not while it says it stopped: a frozen page can go on calling itself playing, and would keep the TV awake for good.
        return !saysStopped() && playing(found, paused, userPaused, ended);
    }

    /**
     * Whether a page's player counts as playing, for keeping the TV awake: an ad too, but not once you paused it, even
     * while the page still says it plays (YouTube's live player, paused, keeps loading and reports "buffering").
     */
    static boolean playing(boolean found, boolean pagePaused, boolean userPaused, boolean ended) {
        return found && !pagePaused && !userPaused && !ended;
    }

    @Override
    void recover() {
        if (web == null) return;
        if (video != null) {
            reloadAt(resumeSpot());
            return;
        }
        found = false;
        warm = false; // stuck: a whole new page, not just another channel in the same player
        loadingCover();
        openedAt = SystemClock.uptimeMillis();
        load(0);
    }

    private void loadingCover() {
        cover.setVisibility(View.VISIBLE);
        coverSays(I18n.t("Loading…"));
    }

    /** Sends a real tap to the middle of the player (Twitch's embed sometimes waits for one before it plays). */
    private void tapCenter() {
        if (web == null || web.getWidth() < 4 || web.getHeight() < 4) return;
        tap(web.getWidth() / 2f, web.getHeight() / 2f);
    }

    /**
     * Whether an embed that hasn't started gets a tap at this poll (Twitch's and YouTube's embedded players sometimes
     * wait for one). Never a site's own page (Odysee's, Vaughn's, YouTube's): a tap there lands on whatever it shows.
     */
    static boolean nudgeTap(boolean sitePage, boolean youTube, boolean found, boolean paused, int poll) {
        if (sitePage) return false;
        if (found && paused) return youTube ? poll == 8 || poll == 15 : poll == 2 || poll == 4 || poll == 7 || poll == 11 || poll == 16;
        return !youTube && !found && (poll == 5 || poll == 9 || poll == 14);
    }

    private boolean canLoadLive() {
        if (channel == null) return false;
        if (channel.service == Service.VAUGHN) return !channel.login.isEmpty();
        return channel.service == Service.YOUTUBE || channel.service == Service.ODYSEE ? !channel.liveVideoId.isEmpty()
                : !channel.login.isEmpty() && !channel.login.matches("\\d+");
    }


    /**
     * Twitch's full VOD page (chat replay) has its own player: picks the closest quality at or below the
     * chosen height from that player's settings menu (highest for 0). On a slow device the menu can come later than
     * it's looked for, so the page tries again (ten times at most, 2 s apart) until an option was picked. It keeps
     * what was asked for itself: asked for the same again, it leaves the menu alone, and a fresh page starts anew.
     */
    static final String TWITCH_QUALITY_JS =
            "(function(h){var d=document,w=window,q=function(s){return d.querySelector(s);},Q=w.__rwQ||(w.__rwQ={});"
                    + "if(Q.want===h&&Q.done)return;Q.want=h;Q.done=false;Q.left=10;if(Q.busy)return;Q.busy=true;"
                    + "function next(){if(!Q.done&&--Q.left>0)setTimeout(go,2000);else Q.busy=false;}"
                    + "function go(){var b=q('[data-a-target=\"player-settings-button\"]');if(!b){next();return;}b.click();"
                    + "setTimeout(function(){var it=q('[data-a-target=\"player-settings-menu-item-quality\"]');if(!it){b.click();next();return;}it.click();"
                    + "setTimeout(function(){var h=Q.want,os=[].slice.call(d.querySelectorAll('input[name=\"player-settings-submenu-quality-option\"]')),best=null,bh=-1,lo=null,lh=1e9;"
                    + "os.forEach(function(o){var l=d.querySelector('label[for=\"'+o.id+'\"]'),t=(l?l.textContent:'')||'',m=t.match(/(\\d{3,4})p/),oh=m?+m[1]:0;"
                    + "if(oh&&!/auto/i.test(t)){if((!h||oh<=h)&&oh>bh){bh=oh;best=o;}if(oh<lh){lh=oh;lo=o;}}});"
                    + "if(!best)best=lo;if(best){best.click();Q.done=true;}setTimeout(function(){var bb=q('[data-a-target=\"player-settings-button\"]');"
                    + "if(q('[data-a-target=\"player-settings-menu\"]')&&bb)bb.click();next();},250);},350);},350);}go();})(%d)";

    @Override
    void applyQuality() {
        if (web == null) return;
        if (twitchVodPage) web.evaluateJavascript(String.format(java.util.Locale.ROOT, TWITCH_QUALITY_JS, quality()), null);
        else js("", "r.quality&&r.quality(" + quality() + ");");
    }

    /** A past stream's page on Twitch, from a spot. */
    static String vodUrl(Video v, long ms) {
        long s = Math.max(0, ms / 1000);
        android.webkit.CookieManager.getInstance().setCookie("https://www.twitch.tv", "twilight.theme=1; path=/; domain=.twitch.tv");
        return "https://www.twitch.tv/videos/" + Http.enc(v.id.replaceFirst("^v", ""))
                + (s > 0 ? "?t=" + (s / 3600) + "h" + (s / 60 % 60) + "m" + (s % 60) + "s" : "");
    }

    private void load(long ms) {
        int generation = ++loadGeneration;
        main.removeCallbacks(switchDeadline);
        waitingForSwitch = false;
        embedUp = false;
        webLoaded = true;
        embedPolls = 0;
        seekRetries = 0;
        sentEmoteWords = null; // a fresh page has none
        takenTwitchJs = null;
        if (twitchVodPage) {
            if (prepared) {
                WebView w = web;
                w.post(() -> {
                    if (web == w) TwitchReady.go(w, muted);
                });
                nudges = 15;
                main.removeCallbacks(poll);
                main.post(poll);
            } else open(vodUrl(video, ms));
            prepared = false;
            return;
        }
        if (sitePlayer()) {
            if (youTubePage) {
                // A live stream's page starts at live; the start seek then moves it (a start in its link
                // would put the page on another timeline from the one Sidestream counts in).
                open(youTubePageUrl(video != null ? video.id : channel.liveVideoId, video != null && !video.live ? ms : 0));
                return;
            }
            open(video == null && channel.service == Service.VAUGHN ? VaughnProvider.SITE + "/" + Http.enc(VaughnProvider.clean(channel.login))
                    : OdyseeProvider.embedUrl(video != null ? video.id : channel.liveVideoId));
            return;
        }
        String html;
        int maxQ = quality();
        if (warm && video == null && channel.service == Service.TWITCH) {
            waitingForSwitch = true;
            main.postDelayed(switchDeadline, 10_000);
            String call = "r.channel(" + org.json.JSONObject.quote(J.first(channel.login, channel.name))
                    + "," + muted + "," + maxQ + ");";
            web.evaluateJavascript("(function(){var r=window.__rw;if(!r||!r.channel)return false;" + call + "return true;})()", ok -> {
                if (generation == loadGeneration && !"true".equals(ok)) retrySwitch();
            });
            return;
        }
        if (video == null) {
            html = channel.service == Service.TWITCH ? Embed.twitch(J.first(channel.login, channel.name), null, 0, muted, maxQ)
                    : Embed.youtube(channel.liveVideoId, 0, true, muted, maxQ);
        } else {
            html = video.service == Service.TWITCH ? Embed.twitch(video.channelLogin, video.id, ms, muted, maxQ)
                    : Embed.youtube(video.id, ms, video.live, muted, maxQ);
        }
        oldPageUntil = SystemClock.uptimeMillis() + NEW_PAGE_MS;
        web.loadDataWithBaseURL(Embed.BASE, html, "text/html", "utf-8", null);
    }

    /** Live: fill in title, viewers etc. if the channel was opened from a short listing. */
    private void refreshChannel(int attempt) {
        final Channel c = channel;
        lookupFailed = false;
        io.execute(() -> {
            try {
                Channel fresh = Replays.channelForStart(c);
                if (fresh.liveVideoId.isEmpty()) fresh.liveVideoId = c.liveVideoId;
                if (c.live && !fresh.live && !fresh.liveVideoId.isEmpty()) fresh.live = true;
                if (fresh.login.isEmpty()) fresh.login = c.login;
                Video rec = null;
                try {
                    rec = Replays.liveRecording(fresh);
                } catch (Exception ignored) {
                }
                final Video r = rec;
                main.post(() -> {
                    if (isFinishing()) return;
                    String oldYtId = channel == null ? "" : channel.liveVideoId;
                    String oldTwLogin = channel == null ? "" : channel.login;
                    channel = fresh;
                    if (r != null) liveRec = r;
                    boolean idResolved = fresh.service == Service.YOUTUBE || fresh.service == Service.ODYSEE
                            ? !fresh.liveVideoId.isEmpty() && (!webLoaded || !fresh.liveVideoId.equals(oldYtId))
                            : !fresh.login.isEmpty() && !fresh.login.matches("\\d+") && (!webLoaded || !fresh.login.equalsIgnoreCase(oldTwLogin));
                    if (idResolved && web != null) load(0);
                    store.recordWatched(fresh);
                    if (liveChat != null) {
                        liveChat.show(fresh, chatHere());
                        syncLiveBarMargin();
                    }
                    boolean shown = liveBar.getVisibility() == View.VISIBLE;
                    liveBar.show(fresh);
                    if (shown) timeLiveBar(); // it is known only now whether the channel is live
                });
            } catch (Exception e) {
                // Asked again, as the built-in player does: a line-up's YouTube channel has nothing to load until this answers.
                main.post(() -> {
                    if (isFinishing() || channel != c) return;
                    long wait = NativeStream.loadRetryDelay(attempt);
                    lookupFailed = wait < 0;
                    if (lookupFailed) return;
                    main.postDelayed(() -> {
                        if (!isFinishing() && channel == c) refreshChannel(attempt + 1);
                    }, wait);
                });
            }
        });
    }

    /** The channel couldn't be looked up, however often it was tried. */
    private boolean lookupFailed;

    /** Whether OK looks the channel up again: nothing could be loaded without it, and the loading screen says so. While the bar's buttons are up, OK presses those. */
    static boolean okLooksAgain(boolean lookupFailed, boolean webLoaded, boolean saysStuck, boolean buttonsUp) {
        return lookupFailed && !webLoaded && saysStuck && !buttonsUp;
    }

    // ---------------- chat ----------------

    /** Its chat replay is wanted and runs here: shown in its own place, or (chats merged) in the merged chat. */
    private boolean replayRuns() {
        return ((chat != null && chat.available()) || (ytChat != null && ytChatOk) || (twitchVodPage && twitchChatFound)) && chatWanted(false) && chatHere();
    }

    /** Its chat replay shows in its own place (not merged into the chat for all streams). */
    private boolean chatOn() {
        return replayRuns() && !merging();
    }

    /**
     * YouTube past streams: whether the video has a chat replay, from its page as read for the seek bar's pictures and
     * maps (so the Chat row shows without the chat's own page). That page is made only when its chat is wanted.
     */
    private void findYtChat() {
        final String id = video.id;
        io.execute(() -> {
            String url;
            try {
                url = YouTubeWeb.chatReplay(id);
            } catch (Exception e) {
                url = null;
            }
            final String u = url == null ? "" : url;
            main.post(() -> {
                if (isFinishing()) return;
                ytChatUrl = u;
                if (!u.isEmpty()) relayout(); // its Chat row, and its page if its chat is wanted
            });
        });
    }

    /**
     * Whether YouTube's chat replay page is needed: the video has one ({@code url}, null or "" when not known or none),
     * and its chat is wanted or Chat stats counts it. Else it isn't made, or goes (a second web page, fed every second).
     */
    static boolean ytChatPage(String url, boolean wanted, boolean counted) {
        return url != null && !url.isEmpty() && (wanted || counted);
    }

    /** Makes or frees YouTube's chat replay page as its chat and Chat stats need it. */
    private void syncYtChat() {
        boolean need = !isFinishing() && !ytChatLost && ytChatPage(ytChatUrl, chatWanted(false), statsCount());
        if (need && ytChat == null) setupYtChat(ytChatUrl);
        else if (!need && ytChat != null) {
            WebView page = ytChat;
            forgetYtChat();
            WebContext.destroy(page);
        }
    }

    private void setupYtChat(String url) {
        ytChat = WebContext.page(new WebView(new WebContext(a)));
        ytChat.setBackgroundColor(android.graphics.Color.BLACK);
        ytClear = false;
        ytStyle = ytFilter = null;
        ytChat.setWebViewClient(new RewindWebClient(this::ytChatGone));
        ytChat.setFocusable(false);
        ytChat.setVisibility(View.GONE);
        // Where it would have been put as the stream opened: over the bars (ChatLayout.keepBarClear), under the rest.
        root.addView(ytChat, root.indexOfChild(overlay) + 1, new FrameLayout.LayoutParams(Ui.dp(a, CHAT_W), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
        if (!resumed) ytChat.onPause(); // made while the screen is away: it starts with the others in resume()
        ytChat.loadUrl(url);
        ytLooks = 0;
        main.postDelayed(ytLook, 1000);
    }

    /** The chat replay page lost its renderer (it's freed already): the stream plays on without it. */
    private void ytChatGone(WebView dead) {
        if (dead != ytChat) return;
        ytChatLost = true;
        forgetYtChat();
    }

    /** The chat replay page is no more: what it fed and the room it took go too. */
    private void forgetYtChat() {
        ytChat = null;
        ytChatOk = false;
        main.removeCallbacks(ytLook);
        main.removeCallbacks(ytCount);
        ytCounting = false;
        feedYtChat(); // its hidden feed into the merged chat goes too
        ChatLayout.noChatBeside(web); // its room beside the video goes back to the video
        barClearOfChat(false);
    }

    /** Looks at the chat replay page since it was made or the screen came back, while its chat hasn't come. */
    private int ytLooks;
    private final Runnable ytLook = this::lookForYtChat;
    private static final int YT_QUICK_LOOKS = 20;

    /**
     * How long until the chat replay page is looked at again: a second at first, then (a slow page) every 10 s, till the
     * last loading has had its minute too. 0 after that: a video that was never live has no chat to wait for.
     */
    static long ytLookDelay(int looks) {
        return looks < YT_QUICK_LOOKS ? 1000 : looks < YT_QUICK_LOOKS + 18 ? 10_000 : 0;
    }

    /** Whether the page is loaded again at this look: it may never have arrived. Three times at most, a minute apart. */
    static boolean ytLoadsAgain(int looks) {
        return looks == YT_QUICK_LOOKS || looks == YT_QUICK_LOOKS + 6 || looks == YT_QUICK_LOOKS + 12;
    }

    /** Shows the chat replay (and offers its options) once the page has one; looks on for a few minutes while the page and the screen are there. */
    private void lookForYtChat() {
        if (ytChat == null || ytChatOk || !resumed) return;
        final WebView page = ytChat;
        page.evaluateJavascript("(function(){return document.querySelector('yt-live-chat-item-list-renderer')?'1':'0';})()", r -> {
            if (ytChat != page || ytChatOk) return;
            if (r != null && r.contains("1")) {
                ytChatOk = true;
                applyChatLayout();
                // Chat stats: the replay page's lines, read as they appear (counted from where they were, if it came again).
                if (chatStats != null) {
                    if (!ytStatsBegun) chatStats.reset(Service.YOUTUBE, true);
                    chatStats.active(true);
                    if (!ytStatsBegun) chatStats.past(video, null);
                    ytStatsBegun = true;
                }
                readYtChat();
            } else if (resumed) {
                if (ytLoadsAgain(++ytLooks)) page.loadUrl(ytChatUrl);
                main.removeCallbacks(ytLook);
                long wait = ytLookDelay(ytLooks);
                if (wait > 0) main.postDelayed(ytLook, wait);
            }
        });
    }

    /**
     * YouTube past streams with chats merged: the replay page's lines (read like live chat) go to the merged chat,
     * through a panel of its own that never shows.
     */
    private ChatPanel ytFeed;

    private boolean ytFeeding() {
        return ytChat != null && ytChatOk && merging() && chatWanted(false);
    }

    private void feedYtChat() {
        if (!ytFeeding()) {
            if (ytFeed != null) { // not merging (or its chat off): the hidden feed and its thread go
                ytFeed.leaveMerged();
                ytFeed.release();
                root.removeView(ytFeed);
                ytFeed = null;
            }
            return;
        }
        if (ytFeed == null) {
            ytFeed = new ChatPanel(a, null, store);
            ytFeed.chatOf(video, video.channelId);
            ytFeed.setVisibility(View.GONE);
            root.addView(ytFeed, new FrameLayout.LayoutParams(Ui.dp(a, CHAT_W), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
            routeChat();
            readYtChat(); // the merged chat starts now: its first lines at once (not on every layout after that)
        }
    }

    /** Something takes the page's lines: the merged chat, or Chat stats. */
    private boolean ytRead() {
        return ytFeeding() || (chatStats != null && chatStats.on());
    }

    /** Reads the page's lines from now (at once), while something takes them. */
    private void readYtChat() {
        main.removeCallbacks(ytCount);
        ytCounting = resumed && ytChat != null && ytChatOk;
        if (ytCounting) main.post(ytCount);
    }

    /**
     * The YouTube replay page's new lines, counted for Chat stats (every 2 s) and, with chats merged, shown in the
     * merged chat (every half second, so they come as they're said).
     */
    /** The merged chat has the page's latest lines (false: the next read takes only the last few, not all at once). */
    private volatile boolean ytJoined;
    private boolean ytWasFeeding;

    private static final long YT_FEED_MS = 500;

    private final Runnable ytCount = new Runnable() {
        @Override
        public void run() {
            ytCounting = false;
            if (!resumed || ytChat == null || !ytChatOk || isFinishing()) return;
            final boolean feeding = ytFeeding() && ytFeed != null;
            if (feeding && !ytWasFeeding) ytJoined = false; // merging (or its chat) just turned on: join where it is
            ytWasFeeding = feeding;
            final ChatStats cs = chatStats != null && chatStats.on() ? chatStats : null;
            if (!feeding && cs == null) return; // nothing takes them: applyChatLayout starts it again when something does
            ytCounting = true;
            main.postDelayed(this, feeding ? YT_FEED_MS : 2000);
            final ChatPanel to = feeding ? ytFeed : null;
            ytChat.evaluateJavascript(LiveChat.ytRead(!ytJoined, to != null), r -> {
                if (isFinishing() || !resumed || r == null || r.equals("null")) return;
                final long lineAt = pageLineAt(1); // from the start of the video: when it began is often known only to the day
                io.execute(() -> {
                    try {
                        JSONObject o = new JSONObject(String.valueOf(new org.json.JSONTokener(r).nextValue()));
                        org.json.JSONArray arr = o.optJSONArray("o");
                        java.util.List<ChatSource.Message> lines = new java.util.ArrayList<>();
                        for (int i = 0; arr != null && i < arr.length(); i++) {
                            JSONObject m = arr.optJSONObject(i);
                            if (m == null) continue;
                            if (cs != null) cs.youTube(m, lineAt);
                            if (to == null) continue;
                            ChatSource.Message line = LiveChat.youTubeMessage(m);
                            if (line != null) lines.add(line);
                        }
                        if (to == null || lines.isEmpty()) return;
                        // Joining a replay page already playing: only its last few lines, as when joining live chat.
                        if (!ytJoined && lines.size() > LiveChat.JOIN_LINES) lines = new java.util.ArrayList<>(lines.subList(lines.size() - LiveChat.JOIN_LINES, lines.size()));
                        ytJoined = true;
                        final java.util.List<ChatSource.Message> said = lines;
                        main.post(() -> to.push(said, YT_FEED_MS));
                    } catch (Exception ignored) {
                    }
                });
            });
        }
    };

    /** Fits YouTube's chat page to the panel: no cut-off lines, no menus a remote can't use, and the chat background behind it. */
    private void styleYtChat() {
        if (ytChat == null) return;
        boolean clear = ChatLayout.seeThrough(store);
        if (ytClear == null || ytClear != clear) {
            ytClear = clear;
            ytChat.setBackgroundColor(clear ? android.graphics.Color.TRANSPARENT : android.graphics.Color.BLACK);
        }
        if (!ytChatOk) return; // nothing to style yet: once its chat is found it's laid out (and styled) again
        String css = "[data-rw-hidden]{display:none!important}" + YT_PLAIN_CSS + "html,body,yt-live-chat-app,yt-live-chat-renderer{min-width:0!important;width:100%!important}"
                + "yt-live-chat-header-renderer,yt-live-chat-ticker-renderer,#ticker,#action-panel,#input-panel,#panel-pages,#reaction-control-panel-overlay{display:none!important}"
                + "yt-live-chat-text-message-renderer{padding:4px 10px!important}"
                + "#message,#author-name,yt-live-chat-text-message-renderer{overflow-wrap:anywhere!important}"
                + (store.chatBadges() ? "" : "#chat-badges,#chip-badges{display:none!important}")
                + (store.chatAvatars() ? "" : "#author-photo{display:none!important}[data-rw-plain] #card{padding-left:0!important}")
                + "html,body,yt-live-chat-app,yt-live-chat-renderer,yt-live-chat-item-list-renderer,#chat-messages,#contents,#item-list,#item-scroller,#items"
                + ",yt-live-chat-text-message-renderer{background:transparent!important;border:0!important}"
                + "::-webkit-scrollbar{display:none!important}" // a strip down the side, and a line along the top, of a panel at the screen's edge
                + (clear ? "yt-live-chat-text-message-renderer,[data-rw-plain]{text-shadow:0 1px 3px #000!important}#message{color:#fff!important}" : "");
        if (!css.equals(ytStyle)) { // laid out again with the same look (a highlight move, a resize): the page is left alone
            ytStyle = css;
            ytChat.evaluateJavascript("(function(){var s=document.getElementById('__rw');if(!s){s=document.createElement('style');s.id='__rw';"
                    + "document.documentElement.appendChild(s);}s.textContent=" + JSONObject.quote(css) + ";})()", null);
        }
        filterYoutubeReplay();
    }

    /** Whether this past stream has chat to show. Twitch's player without chat can't tell, so there it's offered. */
    private boolean replayChatThere() {
        return (chat != null && chat.available()) || (ytChatUrl != null && !ytChatUrl.isEmpty() && !ytChatLost)
                || (video != null && video.service == Service.TWITCH && (!twitchVodPage || twitchHadChat));
    }

    private void syncLiveBarMargin() {
        boolean on = liveChat != null && liveChat.visible();
        ChatLayout.keepBarClear(liveBar, box, store, on);
        signClearOfChat(on && ChatLayout.overVideo(store));
    }

    private void applyChatLayout() {
        if (twitchVodPage) {
            // Its answer is read like any poll's: the page marks the chat lines it hands over as read, so dropping it lost them.
            if (web != null) Embed.call(web, "", VOD_FN, TWITCH_VOD_POLL_JS, twitchVodArgs(false), pollAnswer());
            if (feed != null) {
                boolean on = feedMode() && chatOn();
                feed.setVisibility(on ? View.VISIBLE : View.GONE);
                feed.setClear(ChatLayout.seeThrough(store));
                ChatLayout.place(feed, web, on, ChatLayout.overVideo(store), store);
            }
            barClearOfChat(chatOn());
            return;
        }
        if (ytChatUrl != null) syncYtChat();
        if (ytChat != null) feedYtChat();
        if (ytChat != null && ytChatOk && ytRead() && !ytCounting) readYtChat(); // Chat stats switched on
        View cv = chat != null ? chat : ytChat;
        if (cv == null) return;
        boolean on = chatOn();
        cv.setVisibility(on ? View.VISIBLE : View.GONE);
        if (chat != null) chat.setClear(ChatLayout.seeThrough(store));
        else styleYtChat();
        ChatLayout.place(cv, web, on, ChatLayout.overVideo(store), store);
        barClearOfChat(on);
    }

    /** The title and bar stay clear of the chat ({@code on}: it shows), also when the chat sits over the video. */
    private void barClearOfChat(boolean on) {
        ChatLayout.keepBarClear(overlay, box, store, on);
        // Twitch's own page fills the player and puts its chat inside it, beside the video or over it: covered either way.
        signClearOfChat(on && (pageChat() || ChatLayout.overVideo(store)));
    }

    // ---------------- overlay ----------------

    private void updateOverlay() {
        if (overlay == null) return;
        // At the end of a copy of a stream still going it is carrying on (a newer copy, or the live stream): not "Finished".
        boolean behind = !ad && !caughtUp() && !(switchingToLive && video.live) && pendingSeekMs < 0 && saysBehind(video.live, !paused, ended, userPaused);
        String state = ad ? I18n.upper("Ad") : caughtUp() || (switchingToLive && video.live) ? I18n.upper("Caught up with live")
                : behind ? SeekBar.behind(liveEdgeMs() - posMs)
                : saysFinished(ended, video.live) ? I18n.upper("Finished")
                : pendingSeekMs >= 0 ? SeekBar.seeking(posMs, pendingSeekMs)
                : paused && found && readyState > 0 && !userPaused && readyState < 3 ? I18n.upper("Loading…") // after a seek the page waits for the video, not you
                : ""; // paused: the big sign says so (PausedSign)
        overlay.update(posMs, pendingSeekMs, SeekBar.total(lengthMs(), liveEdgeMs(), video.live), state, behind,
                video.live ? Ui.clock(liveEdgeMs()) : durMs > 0 ? Ui.clock(durMs) : "");
    }

    @Override
    void showOverlay() {
        if (audioOnlyShows()) return; // no bar comes up now (raise): nothing to time or to draw
        if (liveBar != null) {
            raise(liveBar);
            liveBar.focusFirst();
            timeLiveBar();
            return;
        }
        overlay.hint(barHint(several()));
        raise(overlay);
        updateOverlay();
        scheduleHide();
    }

    /**
     * The live bar's time starts over. An offline channel's stays: it has the buttons (as in {@link NativeStream#showOverlay}).
     * One that plays is live whatever is known of it yet: a line-up's channels are looked up only once they're open.
     */
    private void timeLiveBar() {
        main.removeCallbacks(hideOverlay);
        if (barTimed(channel)) main.postDelayed(hideOverlay, LIVE_OVERLAY_MS);
    }

    /**
     * Playing on after the screen was away: a bar still up gets its time again. That ran out unseen, while the stream
     * counted as paused and kept its bar, and nothing else would put it away (review, 2026-12-31).
     */
    private void playsOnAfterAway() {
        paused = false;
        if (liveBar == null) {
            if (overlay.getVisibility() == View.VISIBLE) scheduleHide();
        } else if (liveBar.getVisibility() == View.VISIBLE) timeLiveBar();
    }

    // ---------------- polling & saving ----------------

    private void onPoll(String result) {
        if (isFinishing() || result == null || "null".equals(result)) return;
        JSONObject o;
        try {
            Object v = new JSONTokener(result).nextValue(); // a JSON string holding our JSON
            o = new JSONObject(String.valueOf(v));
        } catch (Exception e) {
            return;
        }
        if (o.optBoolean("noembed") && !youTubePage) {
            youTubePage = true;
            load(video != null ? resumeSpot() : 0);
            return;
        }
        double d = o.optDouble("d", 0);
        double t = o.optDouble("t", 0);
        // The same Twitch channel does not always emit ONLINE again. Give the paused
        // player the same playback gesture as a cold embed, without waiting five polls.
        if (waitingForSwitch && o.optBoolean("resume") && !userPaused && !livePaused) {
            if (++embedPolls == 1 || embedPolls == 5) tapCenter();
        }
        if (twitchStart != 0 && o.optBoolean("played")) {
            Diagnostics.twitchPlayed(SystemClock.uptimeMillis() - twitchStart, reusedPlayer, retriedPlayer);
            twitchStart = 0;
        }
        if (o.optBoolean("f")) embedUp = true;
        boolean isStream;
        if (video == null) isStream = o.optBoolean("f");
        // Twitch's full VOD page can play short pre-roll ads before the stream; only the stream itself counts.
        else if (twitchVodPage) isStream = o.optBoolean("f") && d > 0 && d >= twitchVodMinSeconds(video);
        else isStream = o.optBoolean("f") && d > 0;
        if (twitchVodPage) {
            boolean chFound = o.optBoolean("ch", false);
            if (chFound) {
                if (!emotesRequested) {
                    emotesRequested = true;
                    final Video v = video;
                    io.execute(() -> {
                        java.util.Map<String, String> w = Emotes.words(Service.TWITCH, v.channelId);
                        java.util.Set<String> ch = Emotes.cheerNames(v.channelId);
                        main.post(() -> {
                            if (video != v) return;
                            twitchCheers = ch;
                            twitchEmoteWords = w;
                        });
                    });
                }
                // Sent as the chat is found, and once more when the words are loaded: hiding doesn't wait for them.
                if (twitchEmoteWords != sentEmoteWords) sendTwitchEmotes();
            }
            // The page has a (blank) chat box even for streams without chat: it counts once a message has been in it.
            org.json.JSONArray lines = o.optJSONArray("ms");
            final long lineAt = video == null ? 0 : pageLineAt(video.startedAt);
            if (feed != null && feedMode() && lines != null && lines.length() > 0) {
                java.util.List<ChatSource.Message> got = new java.util.ArrayList<>();
                for (int i = 0; i < lines.length(); i++) {
                    JSONObject j = lines.optJSONObject(i);
                    if (j != null && !j.optString("u").isEmpty()) got.add(pageMessage(j, lineAt));
                }
                feed.push(got, POLL_MS);
                chatStats.active(true);
            } else if (!feedMode()) {
                // The page shows its own chat replay: its lines are only counted, for Chat stats.
                if (lines != null && lines.length() > 0 && chatStats.on()) {
                    for (int i = 0; i < lines.length(); i++) {
                        JSONObject j = lines.optJSONObject(i);
                        if (j == null || j.optString("u").isEmpty()) continue;
                        Support.countPageLine(chatStats, pageMessage(j, lineAt), twitchCheers);
                    }
                    chatStats.active(true);
                }
            }
            boolean there = chFound && (twitchChatFound || o.optBoolean("cm"));
            if (there) twitchHadChat = true;
            if (there != twitchChatFound) {
                twitchChatFound = there;
                applyChatLayout();
            }
        }
        if (twitchVodPage && video != null) noteGate(o.optString("g"));
        found = isStream;
        ad = o.optBoolean("ad") || (twitchVodPage && o.optBoolean("f") && d > 0 && !isStream);
        readyState = isStream ? o.optInt("r") : 0;
        boolean wasEnded = ended;
        ended = isStream && endCounts(o.optBoolean("e"), jumpTo, Math.round(t * 1000));
        if (ended && !wasEnded && video != null && !video.live && leads()) {
            if (SleepTimer.onVideoEnded(a)) return;
            if (store.autoNext()) Next.offer(this, video, () -> (ended || !found) && pendingSeekMs < 0 && jumpTo < 0, store, io, main); // a page may drop its ended player
        }
        boolean wasPaused = paused;
        if (isStream) paused = o.optBoolean("p", true);
        if (holdingFirst) {
            if (!twitchVodPage || !found || ad) applyMute(true); // on the recording itself the poll already did this
            if (firstFrameIn(found, readyState, o.optBoolean("played", true), ad)) { // paused while it loaded: its first picture is in
                holdFirstFrame(false);
                pausePage();
                paused = true;
            }
        } else if (holdPause(userPaused, found, paused, readyState, ad, ended)) { // paused, and the page started again by itself
            pausePage();
            paused = true;
        }
        syncPaused();
        stats.changed();
        if (health.shown()) {
            StreamHealth.State state = ended ? StreamHealth.State.ENDED
                    : !found || ad ? StreamHealth.State.LOADING
                    : userPaused || (paused && readyState >= 3) ? StreamHealth.State.PAUSED
                    : readyState < 3 ? StreamHealth.State.BUFFERING : StreamHealth.State.PLAYING;
            health.evenVolume = !EvenVolume.on ? null : EvenVolume.webSupported() ? EvenVolume.label(evenDb) : "—"; // off: no row
            health.web(state, found && !ad ? o.optJSONObject("health") : null, video == null);
        }
        JSONObject numbers = found && !ad ? o.optJSONObject("health") : null;
        int tall = numbers == null ? 0 : StreamHealth.height(numbers.optString("videoResolution", ""));
        if (tall > 0 && tall != pictureHeight) {
            pictureHeight = tall;
            pictureChanged();
        }
        if (numbers != null && numbers.has("skippedFrames") && !twitchVodPage) // that page's dropped frames change nothing
            noteDrops(numbers.optLong("skippedFrames", -1), !paused && readyState >= 2 && speed == 1f, tall);
        if (isStream && found && !paused && !ad && readyState >= 2) {
            if (waitingForSwitch) {
                waitingForSwitch = false;
                main.removeCallbacks(switchDeadline);
            }
            everPlayed = true;
            noteProgress(Math.round(t * 1000));
        } else if (!expectPlaying() || (found && !isStream)) resetProgress(); // an ad break on Twitch's page isn't a stall
        if (nudges > 0) {
            nudges--;
            if (found && !userPaused && !ad) js(TWITCH_PLAY_JS + "(m,true);", "");
        }
        // An embed that hasn't started by itself (muted beside other streams, or waiting for a tap): nudge it.
        if (!waitingForSwitch && !twitchVodPage && embedPolls < 35 && !userPaused) {
            embedPolls++;
            if (found && !paused && readyState >= 2) embedPolls = 35;
            else {
                if (found && paused) js("", "r.mute&&r.mute(" + muted + ");r.play();");
                if (nudgeTap(sitePlayer(), service() == Service.YOUTUBE, found, found && paused, embedPolls)) tapCenter();
            }
        }

        // YouTube's pages don't say when a stream started (to Sidestream); its player, playing at live, is that far in.
        // (Its reported length can run ahead of live, so the live position is what seeking lines up with.)
        if (video == null && found && !ad && t > 60 && channel != null && channel.live && channel.service == Service.YOUTUBE
                && (channel.liveStartedAt <= 0 || (scrub != null && scrub.startFromPage)) && !o.optBoolean("p", true) && o.optInt("r") >= 3) {
            channel.liveStartedAt = System.currentTimeMillis() - (long) (t * 1000);
            if (scrub != null) scrub.startFromPage = false;
            factsChanged();
        }
        if (jumpTo >= 0 && jumpGivenUp(SystemClock.uptimeMillis() - jumpAt)) jumpLanded(); // also in an ad, or with the player gone
        if (video != null && found && !ad && d > 0) {
            durMs = (long) (d * 1000);
            if (maps != null) maps.duration(durMs);
            long now = (long) (t * 1000);
            if (!startApplied && readyState >= 1) {
                startApplied = true;
                reloading = false;
                // A fresh copy of a live recording ends within a minute or so of live. If it falls well
                // short, the stream is over and this is now an ordinary past stream (except 24/7 YouTube DVR).
                boolean yt247 = video.service == Service.YOUTUBE && durMs > 11 * 3600_000L;
                if (video.live && !yt247 && video.startedAt > 0 && liveEdgeMs() - durMs > 5 * 60_000) video.live = false;
                if (twitchVodPage) js(TWITCH_PLAY_JS + "(m," + (!userPaused || holdingFirst) + ");", ""); // the poll already set the sound
                if (speed != 1f) setSpeed(speed);
                if (twitchVodPage || quality() > 0) applyQuality();
                if (video.live && durMs > 0 && startMs > durMs - 10_000) {
                    startMs = Math.max(0, durMs - 10_000);
                }
                if (startMs > 0 && Math.abs(now - startMs) > 5000) {
                    seekTo(startMs);
                }
            }
            if (!positionTrusted && startApplied) {
                // Only once it plays there: a page still loading can move itself on (YouTube's own page jumps to live).
                if (startTrusted(now, startMs, readyState)) positionTrusted = true;
                else if (startMissed(now, startMs, readyState) && seekRetries < 5) {
                    seekRetries++;
                    seekTo(startMs);
                } else if (seekRetries >= 5 && startMissed(now, startMs, readyState) && now >= Store.MIN_RESUME_MS) {
                    positionTrusted = true; // the spot didn't take: carry on (and save) from where it is
                    if (video.live) Ui.notice(a, I18n.t("This stream can't be rewound that far, so it plays from where it can."));
                }
            }
            if (pageTimeCounts(pendingSeekMs, jumpTo, readyState)) {
                posMs = now;
                if (maps != null && positionTrusted && !paused && !ended && readyState >= 2) maps.playedTo(now); // Skip muted portions
            }
            if (jumpTo >= 0) {
                long waited = SystemClock.uptimeMillis() - jumpAt;
                if (jumpNear(jumpTo, now) && (paused || !o.optBoolean("p", true)) && readyState >= 3) jumpLanded();
                else if (jumpPillDue(waited)) {
                    ownPill().begin("jump", I18n.f("Jumping to %s…", Ui.clock(jumpTo)));
                }
            }
            if (positionTrusted && autosaveDue(posMs)) save();
            if (chat != null && positionTrusted && (replayRuns() || statsCount())) chat.update(video.startedAt + posMs);
            if (ytChat != null && positionTrusted && (replayRuns() || statsCount() || ytRead())) ytChat.evaluateJavascript("window.postMessage({'yt-player-video-progress':" + (posMs / 1000.0)
                    + ",'yt-player-video-id':" + org.json.JSONObject.quote(video.id) + "},'*')", null);
            if (catchUp && video.live) checkCatchUp();
        }

        boolean playing = found && !paused && readyState >= 2;
        playingPolls = playing ? playingPolls + 1 : 0;

        // A stream that said it stopped keeps saying so until it plays on (a frozen page still holds a picture).
        if (found && readyState >= 2 && cover.getVisibility() == View.VISIBLE && !saysStopped()) {
            cover.setVisibility(View.GONE);
            showOverlay();
        }
        if (!saysStopped() && gateDue(waitingForSwitch, playing, loading(), userPaused && !holdingFirst)) passGate(); // loading to its first picture: helped along
        if (video == null) {
            // The bar's timer leaves it up while paused; a slow autoplay starts later, so time it again from then.
            if (wasPaused && !paused && liveBar != null && liveBar.getVisibility() == View.VISIBLE) timeLiveBar();
            if (found && !ad) {
                if (d > 0) durMs = (long) (d * 1000);
                if (t > 0) posMs = (long) (t * 1000);
                if (playing && livePlayStartMs == 0) livePlayStartMs = SystemClock.uptimeMillis();
                if (liveRec != null && livePlayStartMs > 0 && SystemClock.uptimeMillis() - lastSave > SAVE_EVERY_MS) saveLive();
            }
            return;
        }

        // A stream that is still live: the player holds the recording up to when it was opened.
        // At the end of that, load a newer copy and carry on, until caught up with live.
        if (video.live && found && startApplied && !reloading && !userPaused && pendingSeekMs < 0
                && posMs >= durMs - 3000 && (ended || paused || readyState < 3)) {
            if (!copyEndGoesLive(liveEdgeMs() - posMs, durMs, reloadedFromMs)) reloadAt(posMs);
            else if (!switchingToLive) {
                // Caught up: carry on with the live stream itself.
                switchingToLive = true;
                int request = ++switchRequest;
                // A copy that has ended has nothing more to play: live at once. One only paused or waiting at its end may yet carry on, so that is given a moment.
                long wait = ended ? 0 : 2500;
                save();
                Ui.notice(a, I18n.t("Caught up with live. Switching to the live stream…"));
                main.postDelayed(() -> {
                    if (request != switchRequest) return;
                    switchingToLive = false;
                    if (resumed && !userPaused && pendingSeekMs < 0 && video != null && video.live
                            && posMs >= durMs - 3000 && copyEndGoesLive(liveEdgeMs() - posMs, durMs, reloadedFromMs)) jumpToLive();
                }, wait);
            }
        }
        if (ended && !wasEnded && !video.live) {
            save();
            showOverlay();
        }
        if (paused != wasPaused && cover.getVisibility() != View.VISIBLE) {
            if (paused) {
                raise(overlay);
                main.removeCallbacks(hideOverlay);
            } else {
                scheduleHide();
            }
        }
        if (overlay.getVisibility() == View.VISIBLE) updateOverlay();
    }

    @Override
    void save() {
        save(posMs);
    }

    /** Saves {@code at} as where you are (in a stream still going it can be past the length loaded so far). */
    private void save(long at) {
        if (video == null) {
            saveLive();
            return;
        }
        if (!positionTrusted || durMs <= 0) return;
        lastSave = SystemClock.uptimeMillis();
        video.durationMs = lengthMs();
        store.save(video, ended && !video.live ? durMs : at, Math.max(video.durationMs, at));
    }

    // ---------------- commands ----------------

    /** Twitch's lightweight embed has no speed control; Twitch's full VOD page (chat replay) does. */
    private boolean speedable() {
        return video != null && (video.service != Service.TWITCH || twitchVodPage);
    }

    private void setSpeed(float s) {
        speed = s;
        js("m.playbackRate=" + s + ";", "r.rate&&r.rate(" + s + ");");
    }

    private void js(String kickBody, String embedCall) {
        if (web == null) return;
        if (twitchVodPage) web.evaluateJavascript("(function(){var m=window.__ktv&&window.__ktv.main;if(!m)return;" + kickBody + "})()", null);
        else web.evaluateJavascript("(function(){var r=window.__rw;if(!r)return;" + embedCall + "})()", null);
    }

    /** Turns YouTube's closed captions on or off right away, and remembers it (Settings → Playback). */
    private Sheet.Row captionsRow() {
        return new Sheet.Row("🔤  Closed captions", store.captions() ? "On" : "Off", () -> {
            store.setCaptions(!store.captions());
            js("", "if(r.cc)r.cc(" + store.captions() + ");");
        }, true);
    }

    private void play() {
        js("window.__rwPress=0;" + TWITCH_PLAY_JS + "(m,true);", "r.play();"); // your press always counts
    }

    private void pauseVideo() {
        js("m.pause();", "r.pause();");
    }

    /** Where a jump is going, while it loads (see JUMP_PILL_AFTER_MS). */
    private long jumpTo = -1, jumpAt;

    /**
     * Where the next seek step counts from: the spot still being chosen, else a jump still loading (the page goes on
     * saying its old time until it lands, so steps pressed meanwhile were lost), else where it plays.
     */
    static long stepFrom(long pendingMs, long jumpToMs, long posMs) {
        return pendingMs >= 0 ? pendingMs : jumpToMs >= 0 ? jumpToMs : posMs;
    }

    /** Whether the page's own time is where it is: not while a spot is being chosen or a jump is still loading, nor with no video in it yet (another quality on its way: it says 0:00). */
    static boolean pageTimeCounts(long pendingMs, long jumpToMs, int readyState) {
        return pendingMs < 0 && jumpToMs < 0 && readyState > 0;
    }

    /**
     * Whether a page that says it ended has: not while a jump away from the end is still loading (played again, the page
     * goes on saying so for a moment, which would offer the next stream over the replay).
     */
    static boolean endCounts(boolean pageSays, long jumpToMs, long nowMs) {
        return pageSays && (jumpToMs < 0 || jumpNear(jumpToMs, nowMs));
    }

    /** A jump that has taken this long isn't waited for any more: "Jumping to…" goes. */
    static boolean jumpGivenUp(long waitedMs) {
        return waitedMs > 20_000;
    }

    /** The page's time is where the jump was going. */
    private static boolean jumpNear(long jumpToMs, long nowMs) {
        return Math.abs(nowMs - jumpToMs) < 5000;
    }

    private void jumpLanded() {
        jumpTo = -1;
        endOwn("jump");
    }

    private void seekTo(long ms) {
        if (maps != null) maps.jumped(ms);
        if (positionTrusted) { // a jump (not the start)
            jumpTo = ms;
            jumpAt = SystemClock.uptimeMillis();
        }
        cancelLiveSwitch();
        if (chatStats != null) chatStats.jumped();
        if (feed != null) feed.clearLines(); // the page starts its chat over from there
        if (ytFeed != null) { // YouTube's page too: lines from before the seek go, and it joins again where it is
            ytFeed.clearLines();
            ytJoined = false;
        }
        double s = ms / 1000.0;
        js("m.currentTime=" + s + ";" + (paused ? "" : TWITCH_PLAY_JS + "(m,true);"), "r.seek(" + s + ");");
    }

    /** Moves a Twitch past stream from the plain player to its page, which has the chat replay. */
    private void openVodPage() {
        if (twitchVodPage || web == null) return;
        twitchVodPage = true;
        twitchChatFound = false;
        startMs = resumeSpot();
        jumpLanded(); // a jump still on its way is part of where the page starts
        startApplied = false;
        positionTrusted = false;
        found = false;
        cover.setVisibility(View.VISIBLE);
        coverSays(I18n.t("Loading…"));
        openedAt = SystemClock.uptimeMillis();
        load(startMs);
    }

    /** How far the live stream has got, measured from when it started. */
    @Override
    long liveEdgeMs() {
        return liveEdge(video.startedAt, System.currentTimeMillis(), durMs);
    }

    /** How long the video is, for the bar and the place that is kept. */
    private long lengthMs() {
        return lengthSoFar(durMs, liveEdgeMs(), posMs, video.live && video.service == Service.YOUTUBE && video.startedAt > 0);
    }

    /**
     * YouTube's player can say a stream still going is an hour longer than it has got ({@code padded}): then it is as
     * long as the clock says ({@code edge}), or as far as it already plays on a TV whose clock runs behind.
     */
    static long lengthSoFar(long dur, long edge, long pos, boolean padded) {
        return padded ? Math.min(dur, Math.max(edge, pos)) : dur;
    }

    private boolean caughtUp() {
        return video.live && ((liveEdgeMs() - posMs <= CAUGHT_UP_MS && posMs >= durMs - 3000)
                || (liveReachedAt > 0 && posMs >= liveReachedAt - 5000));
    }

    /** Catch-up is done this close to live. */
    private static final long CATCH_UP_DONE_MS = 10_000;
    /** Where catch-up reached live (stream ms), so the menu knows you're there; 0 = not yet. */
    private long liveReachedAt;
    /** A stretch of catch-up playing: when it began (uptime) and where (stream ms). */
    private long cuWall, cuPos;
    private final java.util.ArrayDeque<Long> cuStalls = new java.util.ArrayDeque<>();

    /**
     * Keeps the faster speed until you're really at live: within a few seconds of it, or once the player
     * can't move faster than real time any more (it has run out of stream ahead, which is where live is).
     */
    private void checkCatchUp() {
        long wall = SystemClock.uptimeMillis();
        if (reloading || pendingSeekMs >= 0 || !positionTrusted || (video.service != Service.YOUTUBE && posMs >= durMs - 3000)) {
            cuWall = 0; // a newer copy of the recording takes over at its end (and switches to live when close)
            return;
        }
        if (liveEdgeMs() - posMs < CATCH_UP_DONE_MS) {
            reachedLive();
            return;
        }
        if (paused) {
            cuWall = 0;
            return;
        }
        if (readyState < 3) { // waiting for more of the stream
            cuWall = 0;
            cuStalls.addLast(wall);
            while (!cuStalls.isEmpty() && wall - cuStalls.peekFirst() > 20_000) cuStalls.removeFirst();
            if (cuStalls.size() >= 6) reachedLive(); // keeps running dry: nothing more ahead
            return;
        }
        if (cuWall == 0) {
            cuWall = wall;
            cuPos = posMs;
        } else if (wall - cuWall >= 6000) {
            double rate = (posMs - cuPos) / (double) (wall - cuWall);
            if (rate < 1 + (speed - 1) / 3) reachedLive();
            cuWall = wall;
            cuPos = posMs;
        }
    }

    private void reachedLive() {
        catchUp = false;
        cuWall = 0;
        cuStalls.clear();
        setSpeed(1f);
        liveReachedAt = posMs;
        // Where live is, in the player's own terms (YouTube's pages don't give Sidestream a start time).
        if (video.startedAt <= 0) video.startedAt = System.currentTimeMillis() - posMs;
        Ui.notice(a, I18n.t("Caught up with live"));
    }

    /** Reopens the player at a position, which also fetches the latest recording of a live stream. */
    /**
     * At the end of the loaded copy of a stream still going ({@code behindMs} from live, the copy {@code durMs} long):
     * whether to carry on with the live stream rather than load a newer copy. Within a minute of live, as ever; also when
     * the last newer copy (loaded when the one before was {@code reloadedFromMs} long; -1: none loaded yet) came hardly
     * any longer: the recording keeps that far behind live, so loading it again would only play its last seconds over
     * and over.
     */
    static boolean copyEndGoesLive(long behindMs, long durMs, long reloadedFromMs) {
        return behindMs <= CAUGHT_UP_MS || (reloadedFromMs >= 0 && durMs <= reloadedFromMs + RELOAD_MIN_GAIN_MS);
    }

    /** How long the copy was when a newer one was last loaded (-1: none yet). */
    private long reloadedFromMs = -1;

    private void reloadAt(long ms) {
        if (web == null) return;
        reloadedFromMs = durMs;
        jumpLanded(); // the new copy starts where it should: an unfinished jump in the old one no longer counts
        ms = Math.max(0, Math.min(ms, video.live ? liveEdgeMs() - 30_000 : durMs - 1000));
        if (positionTrusted) store.save(video, ms, Math.max(lengthMs(), ms));
        if (chatStats != null) chatStats.jumped();
        reloading = true;
        startMs = ms;
        posMs = ms;
        startApplied = false;
        positionTrusted = false;
        pendingSeekMs = -1;
        userPaused = false;
        holdFirstFrame(false);
        syncPaused();
        found = false;
        overlay.setVisibility(View.GONE);
        cover.setVisibility(View.VISIBLE);
        coverSays(I18n.f("Loading the stream at %s…", Ui.clock(ms)));
        openedAt = SystemClock.uptimeMillis();
        load(ms);
    }

    @Override
    void toggleLive() {
        if (retried()) return; // as in togglePlay: a pause under the words would hold the page it loads next on its first picture
        if (livePaused) playLive();
        else pauseLive();
    }

    private void pauseLive() {
        if (livePaused || channel == null || !channel.live) {
            showOverlay();
            return;
        }
        long began = channel.liveStartedAt > 0 ? channel.liveStartedAt : liveRec != null ? liveRec.startedAt : 0;
        livePausedWall = System.currentTimeMillis();
        // Worked out from the clock, so also while it loads (or loads again): playing carries on from this spot.
        livePausedAt = began > 0 ? Math.max(0, livePausedWall - began - 15_000 - liveLagMs) : -1;
        livePaused = true;
        if (loading()) holdFirstFrame(true); // it loads on to its first picture, then stops there
        else {
            pauseVideo();
            paused = true;
        }
        userPaused = true;
        saveLive();
        showOverlay();
        syncPaused();
        getReady();
    }

    /** Carries on from the pause. YouTube's player does so itself; Twitch's goes to live, so its recording takes over. */
    private void playLive() {
        if (!livePaused || carryingOn) return;
        long gone = System.currentTimeMillis() - livePausedWall;
        if (channel.service == Service.TWITCH && gone > TWITCH_KEEPS_MS && livePausedAt >= 0) {
            TwitchReady.handOver(this);
            carryOnFromPause(channel, liveRec, this::playAtLive);
            return;
        }
        liveLagMs = channel.service == Service.YOUTUBE ? behindFromPause() : 0;
        endPause();
        play();
    }

    private void endPause() {
        dropReady();
        livePaused = false;
        userPaused = false;
        paused = false;
        holdFirstFrame(false);
        loadWaitFromNow();
        if (waitingForSwitch) { // its deadline passed while paused (it doesn't retry then): it gets another
            main.removeCallbacks(switchDeadline);
            main.postDelayed(switchDeadline, 10_000);
        }
        showOverlay();
        syncPaused();
        if (!liveGone) return;
        liveGone = false; // back to live: its player loads again
        web.setVisibility(View.VISIBLE);
        recover();
    }

    @Override
    void playAtLive() {
        liveLagMs = 0;
        endPause();
        Ui.liveAgain(a);
        if (channel.service == Service.YOUTUBE) recover(); // a fresh player starts at live
        else play();
    }

    /** The page is still loading (its black cover is up). */
    private boolean loading() {
        return cover != null && cover.getVisibility() == View.VISIBLE;
    }

    /** The big paused sign: up while you paused it (also while it loads), not once it ended or the loading screen says it's stuck. */
    private void syncPaused() {
        boolean stuck = loading() && helpShown;
        showPaused(signShown(userPaused, ended, ad, stuck), playsAgain(userPaused, ended, ad || stuck));
    }

    /** Whether the paused sign shows: paused by you, not ended, no ad playing, and not over the words saying the stream isn't starting. */
    static boolean signShown(boolean userPaused, boolean ended, boolean ad, boolean stuck) {
        return userPaused && !ended && !ad && !stuck;
    }

    /** The loading screen says the stream isn't starting (passGate); cleared whenever it says it's loading again. */
    private boolean helpShown;

    /** The loading screen says it's loading (again). */
    private void coverSays(String text) {
        coverText.setText(text);
        if (coverSpinner.getVisibility() != View.VISIBLE) coverSpinner.setVisibility(View.VISIBLE); // loading again after it said it stopped
        helpShown = false;
        if (stoppedShown) {
            stoppedShown = false;
            // Loaded again some other way than OK (a seek, another quality): that load gets its three reloads too.
            if (stall.stopped()) startAfresh();
        }
    }

    /** The loading screen holds the words of {@link #stopped}; any loading since (a reload, a seek) took them away. */
    private boolean stoppedShown;

    /** It says it has stopped, and hasn't played on since: the words stay, and OK tries again. */
    private boolean saysStopped() {
        return stoppedShown && stall.stopped();
    }

    /** The loading screen's turning circle: gone while it says the stream has stopped. */
    private ProgressBar coverSpinner;

    /**
     * Every reload was used up and it still doesn't play (owner, 2026-12-23: the site's own spinner turned for good with
     * no word from Sidestream): the loading screen comes back over the page and says so, as the built-in player does.
     * It stays until the stream plays on by itself ({@link Stall#stopped}), loads again, or OK tries again.
     */
    @Override
    void stopped() {
        if (cover == null || web == null) return;
        cover.setVisibility(View.VISIBLE);
        coverSpinner.setVisibility(View.GONE);
        coverText.setText(stoppedSays(siteReason()));
        stoppedShown = true;
        helpShown = true; // the paused sign keeps off the words
        syncPaused();
    }

    /** OK on a stream that said it stopped loads it again, where it was, with three new tries; one that never loaded, its channel not found, is looked up again. */
    @Override
    boolean retryOnOk() {
        if (video == null && okLooksAgain(lookupFailed, webLoaded, loading() && helpShown, liveBar.buttonsUp())) {
            coverSays(I18n.t("Loading…"));
            openedAt = SystemClock.uptimeMillis();
            refreshChannel(0);
            return true;
        }
        if (!saysStopped()) return false;
        startAfresh();
        userPaused = false;
        recover();
        return true;
    }

    /**
     * Whether the page plays though you paused it, and is paused again: a pause pressed while it loaded (the site's
     * player starts itself once it's there). Only with a picture playing (readyState 3+): YouTube's live player, paused,
     * keeps loading and says it isn't paused.
     */
    static boolean holdPause(boolean userPaused, boolean found, boolean pagePaused, int readyState, boolean ad, boolean ended) {
        return userPaused && found && !pagePaused && readyState >= 3 && !ad && !ended;
    }

    /**
     * Whether the loading screen helps the page along (Twitch's gate taps, then "This stream isn't starting"): only while
     * it's meant to start. Paused by you while it loads, it's waiting for you, not stuck.
     */
    static boolean gateDue(boolean waitingForSwitch, boolean playing, boolean loading, boolean userPaused) {
        return !waitingForSwitch && !playing && loading && !userPaused;
    }

    /**
     * Paused while it loads: it loads on, silent, until its first picture shows, and stops there (rather than staying
     * black); false: that's over (its sound as it was).
     */
    private boolean holdingFirst;

    private void holdFirstFrame(boolean on) {
        if (holdingFirst == on) return;
        holdingFirst = on;
        if (on) applyMute(true);
        else setMuted(muted);
    }

    /** Pauses the page's video; on Twitch's past-stream page with its own button (the page undoes changes behind its back). */
    private void pausePage() {
        js(TWITCH_PLAY_JS + "(m,false);", "r.pause();");
    }

    /** The first picture of a page paused while it loaded is in: a frame to show (Twitch's embed: it has played), no ad. */
    static boolean firstFrameIn(boolean found, int readyState, boolean played, boolean ad) {
        return found && readyState >= 2 && played && !ad;
    }

    /** Played again, or back on screen, while it still loads: the wait before it's called stuck counts from now, not from before. */
    private void loadWaitFromNow() {
        if (loading() && openedAt > 0) openedAt = SystemClock.uptimeMillis();
    }

    /** Paused as the keys see it: while loading, what you chose; after that, what the page says. */
    static boolean pausedForKeys(boolean loading, boolean userPaused, boolean pagePaused) {
        return loading ? userPaused : pagePaused;
    }

    private void togglePlay() {
        if (retried()) return; // it said it stopped: OK, or a play or pause key, tries again (nothing to pause)
        if (video == null) {
            toggleLive();
            return;
        }
        if (loading()) { // nothing to pause yet: it loads on to its first picture and stops there (see onPoll)
            userPaused = !userPaused;
            holdFirstFrame(userPaused);
            if (userPaused) cancelLiveSwitch();
            else {
                loadWaitFromNow();
                play();
            }
            stats.changed();
            syncPaused();
            return;
        }
        if (ended && video != null) {
            seekTo(0);
            posMs = 0;
            userPaused = false;
            play();
            ended = false;
            syncPaused();
            return;
        }
        if (paused) play();
        else pauseVideo();
        paused = !paused;
        userPaused = paused;
        stats.changed();
        syncPaused();
        if (userPaused) cancelLiveSwitch();
        if (paused) {
            save();
            raise(overlay);
            main.removeCallbacks(hideOverlay);
            updateOverlay();
        } else {
            showOverlay();
        }
    }

    /** As far forward as the bar goes: half a minute short of live in a stream still going, else a little short of the end. */
    private long seekMax() {
        return video.live ? Math.max(lengthMs() - 1000, liveEdgeMs() - 30_000) : durMs - 1000;
    }

    private void nudge(long deltaMs) {
        if (!found || durMs <= 0) return;
        long base = stepFrom(pendingSeekMs, jumpTo, resumeSpot());
        long max = seekMax();
        pendingSeekMs = Math.max(0, Math.min(max, base + deltaMs));
        if (maps != null) pendingSeekMs = Math.min(max, maps.seekOver(base, pendingSeekMs)); // Skip muted portions: over them
        raise(overlay);
        main.removeCallbacks(hideOverlay);
        updateOverlay();
        main.removeCallbacks(applySeek);
        main.postDelayed(applySeek, SEEK_APPLY_MS);
    }

    @Override
    void showOptions() {
        menuLive = false;
        if (released) return;
        centerLongPressed = false; // the release of this press goes to the panel
        main.removeCallbacks(hideOverlay);
        openMenu(video.title.isEmpty() ? I18n.t("Past stream") : video.title, rows -> {
            if (speedable()) rows.add(new Sheet.Row("⏩  Speed", speed == 1f ? "Normal" : speedLabel(speed), () -> Ui.choiceSheet(a, "Speed", speedNames(), speedIndex(speed), i -> {
                catchUp = false;
                setSpeed(SPEEDS[i]);
            }, backTo(false, "⏩")), false).opens());
            if (qualityAdjustable()) rows.add(qualityRow());
            if (video.service == Service.YOUTUBE) rows.add(captionsRow());
            rows.add(audioOnlyRow(this::audioOnlyOn));
            if (!several() && video.live) rows.add(new Sheet.Row("🔴  Jump to live", "The stream is still live. Go to where it is now", this::jumpToLive, false));
            if (video.live && speedable() && !caughtUp()) rows.add(new Sheet.Row("🏃  Catch up to live", I18n.f(catchUp ? "On · %s until you reach live" : "Plays at %s until you reach live", speedLabel(store.catchUpSpeed())), () -> {
                catchUp = !catchUp;
                cuWall = 0;
                cuStalls.clear();
                liveReachedAt = 0;
                setSpeed(catchUp ? store.catchUpSpeed() : 1f);
            }, true));
            rows.add(new Sheet.Row("⏮  Start from the beginning", null, () -> {
                seekTo(0);
                posMs = 0;
                positionTrusted = true;
                save();
                userPaused = false;
                play(); // starts playing, as on every player
            }, false));
            if (maps != null) maps.rows(rows);
            List<Long> bms = store.bookmarks(video);
            rows.add(new Sheet.Row(bms.isEmpty() ? "📑  Bookmarks" : "📑  Bookmarks (" + bms.size() + ")", "Manage bookmarks", () -> Ui.bookmarksSheet(a, video, store, () -> posMs, ms -> {
                seekTo(ms);
                posMs = ms;
                positionTrusted = true;
                updateOverlay();
            }, () -> overlay.setBookmarks(store.bookmarks(video)), this::backToOptions), false).opens());
            if (replayChatThere()) rows.add(chatMenu.row(false));
            rows.add(Ui.channelRow(a, video.channelName, () -> Ui.channelOf(video)));
            rows.add(phoneRow(posMs));
            rows.add(health.row(a, backTo(false, "📊")));
            if (!several()) rows.add(sleepRow(a, backTo(false, "🌙")));
            rows.add(new Sheet.Row("✓  Mark as watched and close", null, () -> {
                store.markWatched(video);
                positionTrusted = false; // keep the watched mark
                finish();
            }, false));
        }, this::scheduleHide);
    }

    // ---------------- a page that waits for a click ----------------

    /**
     * Twitch shows some channels behind a "Start watching" notice. On its own page the button is clicked by name;
     * the live player sits in Twitch's frame, out of reach of scripts, so it gets a tap where that button is.
     * Twice at most, a little apart; after that the loading screen says how to move on.
     */
    private void passGate() {
        long waited = waited(openedAt, SystemClock.uptimeMillis());
        if (waited < 0) return; // not begun yet: multi-view starts its web players a little apart
        if (gateTapAt < openedAt) gateTaps = 0; // loaded again since
        if (twitchVodPage) {
            web.evaluateJavascript(GATE_JS, null);
        } else if (!ad && readyState < 2 && waited > GATE_TAP_AFTER_MS && gateTaps < 2 && SystemClock.uptimeMillis() - gateTapAt > 6000
                && (video != null ? video.service : channel.service) == Service.TWITCH) {
            gateTaps++;
            gateTapAt = SystemClock.uptimeMillis();
            tap(web.getWidth() / 2f, web.getHeight() * (gateTaps == 1 ? 0.62f : 0.5f));
        }
        if (waited > helpAfterMs(several())) sayStuck();
    }

    /** The site's own reason for not playing, with its name in front ("Twitch: This video is only available to subscribers."); empty when it gave none. */
    private String siteReason() {
        return video != null && video.unplayable != null && !video.unplayable.isEmpty() ? video.service.label + ": " + video.unplayable : "";
    }

    /** The loading screen says how to move on, with the site's own reason where it gave one (YouTube: "This live stream recording is not available"). */
    private void sayStuck() {
        if (coverText == null) return;
        String why = siteReason();
        // Asked at every look while it loads: set once.
        Ui.setText(coverText, why.isEmpty() ? I18n.t("This stream isn't starting. Hold OK for options") : I18n.sentences(why, I18n.t("Hold OK for options")));
        helpShown = true;
    }

    /**
     * Twitch's page says why the recording won't play (found 2026-12-23: a channel whose past streams are for
     * subscribers only, where the loading screen only said "This stream isn't starting"). The loading screen says it at
     * once, in Twitch's words. On this page the reason only comes from that notice ({@link #TWITCH_GATE}): gone with it.
     */
    private void noteGate(String said) {
        video.unplayable = gateReason(said);
        if (!video.unplayable.isEmpty() && !helpShown && loading()) sayStuck();
    }

    /** What Twitch's notice says, without its call to subscribe: its first sentence, on one line. */
    static String gateReason(String said) {
        String s = said == null ? "" : said.trim().replaceAll("\\s+", " ");
        int end = s.indexOf(". ");
        if (end > 0) s = s.substring(0, end + 1);
        return s.length() > 120 ? s.substring(0, 119).trim() + "…" : s;
    }

    /**
     * When the loading screen says how to move on. Streams started together share the TV (a Fire Stick takes 30 to 50 s
     * to start four Twitch players), so in multi-view each gets longer before it's called stuck.
     */
    static long helpAfterMs(boolean several) {
        return several ? 2 * PAGE_HELP_AFTER_MS : PAGE_HELP_AFTER_MS;
    }

    /** How long it has been loading, from when it began; -1 before it has begun (nothing to wait for yet). */
    static long waited(long openedAt, long now) {
        return openedAt <= 0 ? -1 : now - openedAt;
    }

    private void tap(float x, float y) {
        long t = SystemClock.uptimeMillis();
        for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
            android.view.MotionEvent e = android.view.MotionEvent.obtain(t, action == android.view.MotionEvent.ACTION_DOWN ? t : t + 60, action, x, y, 0);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            web.dispatchTouchEvent(e);
            e.recycle();
        }
    }

    // ---------------- keys ----------------

    @Override
    boolean key(KeyEvent e) {
        if (dimKey(e)) return true;
        // ◀ on a live stream rewinds through it (while the channel bar is up, ◀ moves between its buttons).
        if (video == null && scrub != null && (scrub.active() || !liveBar.buttonsUp()) && scrub.key(e, channel)) return true;
        if (video == null) return liveKey(e);
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (down) {
                    if (okHeld(e)) showOptions();
                } else {
                    if (!centerLongPressed) togglePlay(); // also while it loads: a pause then holds once it plays
                    centerLongPressed = false;
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (down && e.getRepeatCount() == 0) {
                    boolean now = pausedForKeys(loading(), userPaused, paused);
                    if (k == KeyEvent.KEYCODE_MEDIA_PLAY && !now) return true;
                    if (k == KeyEvent.KEYCODE_MEDIA_PAUSE && now) return true;
                    togglePlay();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT: {
                if (down) {
                    long step = seekStep(e.getRepeatCount(), store.seekStepSec() * 1000L);
                    nudge(k == KeyEvent.KEYCODE_DPAD_LEFT ? -step : step);
                }
                return true;
            }
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (down) nudge(k == KeyEvent.KEYCODE_MEDIA_REWIND ? -60_000 : 60_000);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) showOverlay();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (down && e.getRepeatCount() == 0) showOptions();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (down && e.getRepeatCount() == 0) {
                    if (pendingSeekMs >= 0) {
                        main.removeCallbacks(applySeek);
                        pendingSeekMs = -1;
                        updateOverlay();
                        scheduleHide();
                    } else if (overlay.getVisibility() == View.VISIBLE && !paused) {
                        overlay.setVisibility(View.GONE);
                    } else {
                        host.back(this);
                    }
                }
                return true;
        }
        return false;
    }

    @Override
    long playedMs() {
        return posMs;
    }

    @Override
    long resumeMs() {
        return leftBeyond >= 0 ? leftBeyond : resumeSpot();
    }

    /** A spot chosen past what was loaded, as the screen went away (-1: none): it was only saved, so that is where to load it again. */
    private long leftBeyond = -1;

    // ---------------- lifecycle ----------------

    @Override
    void pause() {
        health.suspend();
        chatStats.pause();
        if (!resumed) return;
        resumed = false;
        cancelLiveSwitch();
        stats.stop();
        if (web == null) return;
        long at = stepFrom(pendingSeekMs, -1, posMs); // a spot still being chosen is where you are
        if (pendingSeekMs >= 0) {
            main.removeCallbacks(applySeek);
            if (beyondLoaded()) { // a newer copy isn't loaded now: only saved
                pendingSeekMs = -1;
                leftBeyond = at;
            } else applySeek.run();
        }
        save(at);
        playOnResume = video != null && !paused && !userPaused && !ended;
        pausedAt = SystemClock.uptimeMillis();
        pauseVideo();
        paused = true;
        main.removeCallbacks(poll);
        main.removeCallbacks(switchDeadline);
        main.removeCallbacks(ytLook);
        main.removeCallbacks(ytCount);
        ytCounting = false;
        dropReady();
        web.onPause();
        if (ytChat != null) ytChat.onPause();
        if (liveChat != null) liveChat.pause(true);
    }

    @Override
    void resume() {
        if (resumed) return;
        resumed = true;
        if (leftBeyond >= 0) { // the copy there is doesn't reach the spot: a newer one is loaded there, as when its page went
            posMs = leftBeyond;
            positionTrusted = true;
            recoverOnResume = true;
        }
        leftBeyond = -1;
        stats.start();
        reportNow();
        chatStats.resume();
        if (web == null) return;
        web.onResume();
        loadWaitFromNow(); // the time away isn't time it took to start
        if (waitingForSwitch) main.postDelayed(switchDeadline, 10_000);
        if (ytChat != null) {
            ytChat.onResume();
            ytLooks = 0;
            lookForYtChat();
            readYtChat();
        }
        if (liveChat != null) liveChat.pause(false);
        main.removeCallbacks(poll);
        schedulePoll();
        if (recoverOnResume) { // its page went while away: a past video plays on, or waits for you, as below
            recoverOnResume = false;
            carryOnAfterGone(afterGone(livePaused, video != null && !resumesPlaying(), true));
            playOnResume = false;
            return;
        }
        if (video == null) {
            if (livePaused) {
                showOverlay(); // still paused, where you left it
                getReady();
                return;
            }
            play();
            playsOnAfterAway();
        } else if (startApplied) {
            if (resumesPlaying()) {
                play(); // it was playing when the screen went away (a QR code, the phone page): it carries on
                playsOnAfterAway();
            } else {
                userPaused = !ended; // away too long to play on: it waits for you, as a pause of yours does
                raise(overlay);
                updateOverlay();
                syncPaused();
            }
            playOnResume = false;
        }
    }

    @Override
    java.util.List<ChatLines> chatPanels() {
        java.util.List<ChatLines> out = new java.util.ArrayList<>(2);
        if (liveChat != null && liveChat.panel() != null) out.add(liveChat.panel());
        if (chat != null) out.add(chat);
        if (feed != null) out.add(feed);
        if (ytFeed != null) out.add(ytFeed);
        return out;
    }

    @Override
    void release() {
        if (released) return;
        leaveMergedChat();
        pause();
        released = true;
        endWaits();
        dropReady();
        if (maps != null) maps.release();
        if (scrub != null) scrub.release();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (images != null) images.shutdown();
        main.removeCallbacks(ytCount);
        chatStats.stop();
        health.release();
        if (chat != null) chat.release();
        if (feed != null) feed.release();
        if (ytFeed != null) ytFeed.release();
        WebContext.destroy(ytChat);
        ytChat = null;
        if (liveChat != null) liveChat.release();
        if (web != null) {
            web.removeOnLayoutChangeListener(pageLaid);
            boolean kept = video == null && !liveGone && !twitchVodPage && channel != null && channel.service == Service.TWITCH && embedUp && everPlayed && !waitingForSwitch && !ended
                    && TwitchWarm.keep(web, store.shortOfMemory());
            if (!kept) WebContext.destroy(web);
            web = null;
        }
        box.removeView(root);
    }
}
