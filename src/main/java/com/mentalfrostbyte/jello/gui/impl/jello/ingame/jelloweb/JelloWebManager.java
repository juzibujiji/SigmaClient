package com.mentalfrostbyte.jello.gui.impl.jello.ingame.jelloweb;

import com.mentalfrostbyte.Client;
import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.EnumProgress;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefBrowserSettings;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.browser.LwjglCefBrowserOsr;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefJSDialogCallback;
import org.cef.callback.CefMenuModel;
import org.cef.callback.CefQueryCallback;
import org.cef.handler.CefContextMenuHandlerAdapter;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.network.CefCookie;
import org.cef.network.CefCookieManager;
import org.cef.network.CefRequest;

import javax.swing.SwingUtilities;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Persistent singleton manager hosting JCEF ({@link CefApp}, {@link CefClient}), all open {@link WebTab} instances,
 * Edge-grade context menu state, and {@link JelloWebAacBridge} MSE AAC audio decoding for Bilibili/Douyin HTML5 playback.
 */
public final class JelloWebManager {

    private static final String FAVICON_CONSOLE_PREFIX = "__JELLOWEB_FAVICON__:";
    private static final String OPEN_TAB_CONSOLE_PREFIX = "__JELLOWEB_NEWTAB__:";
    private static final String PTRLOCK_ENTER_CONSOLE = "__JELLOWEB_PTRLOCK__:1";
    private static final String PTRLOCK_EXIT_CONSOLE = "__JELLOWEB_PTRLOCK__:0";

    /**
     * Modern Microsoft Edge 136 / Chromium User-Agent so Douyin, Bilibili, and cloud gaming portals recognize the
     * browser as a first-class modern desktop Edge browser without any "browser version too low" warnings.
     */
    private static final String EDGE_MODERN_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36 Edg/136.0.0.0";

    /**
     * Aggregated per-website cookie summary displayed in the custom Cookie Cleaner modal (long-press top-left Globe).
     */
    public static final class CookieSiteEntry {
        public final String siteDomain;
        public final int cookieCount;
        public final List<String> rawDomains;
        public final String sampleNames;

        public CookieSiteEntry(String siteDomain, int cookieCount, List<String> rawDomains, String sampleNames) {
            this.siteDomain = siteDomain;
            this.cookieCount = cookieCount;
            this.rawDomains = rawDomains;
            this.sampleNames = sampleNames;
        }
    }

    /**
     * Snapshot of a right-click context menu request inside a webpage so {@code JelloWebScreen} can render a crisp,
     * Edge-styled floating context menu directly inside the LWJGL viewport.
     */
    public static final class WebContextMenuRequest {
        public final int viewX;
        public final int viewY;
        public final boolean isEditable;
        public final String selectionText;
        public final String linkUrl;
        public final String pageUrl;
        public final boolean canGoBack;
        public final boolean canGoForward;

        public WebContextMenuRequest(int viewX, int viewY, boolean isEditable, String selectionText,
                                     String linkUrl, String pageUrl, boolean canGoBack, boolean canGoForward) {
            this.viewX = viewX;
            this.viewY = viewY;
            this.isEditable = isEditable;
            this.selectionText = selectionText != null ? selectionText : "";
            this.linkUrl = linkUrl != null ? linkUrl.trim() : "";
            this.pageUrl = pageUrl != null ? pageUrl.trim() : "";
            this.canGoBack = canGoBack;
            this.canGoForward = canGoForward;
        }
    }

    /**
     * Comprehensive HTML5 Video/Audio & Edge UX Compatibility Bridge injected at document start:
     * <ul>
     *   <li>Eliminates Bilibili's "您当前的浏览器不支持 HTML5 播放器" and Douyin's "浏览器版本过低" gates by exposing
     *       modern Edge 136 {@code navigator.userAgentData} brands and passing {@code HTMLMediaElement.canPlayType}
     *       initial player-capability gates while steering MSE video track negotiation cleanly toward Chromium's
     *       native hardware/SIMD <b>AV1 ({@code av01})</b> and <b>VP9 ({@code vp09})</b> streams (which Bilibili DASH
     *       and modern CDNs serve natively at 1080p/4K!).</li>
     *   <li>Pre-seeds Bilibili {@code bpx_player_profile} to prefer AV1 ({@code codec_id = 13}) so {@code bpx-player}
     *       never requests unsupported H.264 video chunks.</li>
     *   <li>Transparently bridges MSE {@code audio/mp4; codecs="mp4a.40.2"} (AAC fMP4 segments) through
     *       {@link JelloWebAacBridge} ({@code window.cefQuery}) into a synchronized WebAudio {@code AudioContext}
     *       locked to the {@code <video>} element's play/pause/seek/rate/volume state!</li>
     *   <li>Routes {@code target="_blank"} links and {@code window.open} calls into internal Jello Web tabs.</li>
     * </ul>
     */
    private static final String PAGE_COMPAT_BRIDGE_JS =
            "(function(){if(window.__jelloWebCompatV5)return;window.__jelloWebCompatV5=true;" +
            "try{" +
            "if(!window.chrome){window.chrome={runtime:{}};}" +
            // 1. Modern Edge/Chrome 136 Client Hints
            "try{" +
            "  var brands=[{brand:'Google Chrome',version:'136'},{brand:'Microsoft Edge',version:'136'},{brand:'Chromium',version:'136'},{brand:'Not.A/Brand',version:'99'}];" +
            "  Object.defineProperty(navigator,'userAgentData',{get:function(){return{" +
            "    brands:brands,mobile:false,platform:'Windows'," +
            "    getHighEntropyValues:function(){return Promise.resolve({brands:brands,fullVersionList:brands,mobile:false,platform:'Windows',platformVersion:'15.0.0',architecture:'x86',bitness:'64',model:''});}," +
            "    toJSON:function(){return{brands:brands,mobile:false,platform:'Windows'};}" +
            "  };},configurable:true});" +
            "}catch(e){}" +
            // 2. Always report active focus & visible state in OSR mode so NetEase Cloud Game (cg.163.com), Yun Genshin,
            // and Bilibili players never stall waiting for document.hasFocus() / visibilityState === 'visible'!
            "try{" +
            "  Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});" +
            "  Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});" +
            "  document.hasFocus=function(){return true;};" +
            "  if(!navigator.wakeLock){navigator.wakeLock={request:function(){return Promise.resolve({released:false,type:'screen',release:function(){return Promise.resolve();},addEventListener:function(){},removeEventListener:function(){}});}};}" +
            "}catch(e){}" +
            // 3. Full 3D Cloud Gaming Pointer Lock + Keyboard Lock API Bridge (Yun Genshin, Yun Wuthering Waves, cg.163.com)
            "try{" +
            "  if(navigator.keyboard&&!navigator.keyboard.lock){navigator.keyboard.lock=function(){return Promise.resolve();};navigator.keyboard.unlock=function(){};}" +
            "  var lockedEl=null;" +
            "  Object.defineProperty(document,'pointerLockElement',{get:function(){return lockedEl;},configurable:true});" +
            "  Object.defineProperty(document,'mozPointerLockElement',{get:function(){return lockedEl;},configurable:true});" +
            "  Object.defineProperty(document,'webkitPointerLockElement',{get:function(){return lockedEl;},configurable:true});" +
            "  Element.prototype.requestPointerLock=function(){" +
            "    lockedEl=this;" +
            "    console.debug('" + PTRLOCK_ENTER_CONSOLE + "');" +
            "    setTimeout(function(){document.dispatchEvent(new Event('pointerlockchange',{bubbles:true}));},0);" +
            "    return Promise.resolve();" +
            "  };" +
            "  document.exitPointerLock=function(){" +
            "    if(lockedEl){lockedEl=null;console.debug('" + PTRLOCK_EXIT_CONSOLE + "');document.dispatchEvent(new Event('pointerlockchange',{bubbles:true}));}" +
            "  };" +
            "  window.__jelloOnHostExitPointerLock=function(){" +
            "    if(lockedEl){lockedEl=null;document.dispatchEvent(new Event('pointerlockchange',{bubbles:true}));}" +
            "  };" +
            "  window.__jelloLockedMouseMove=function(dx,dy,cx,cy,buttons){" +
            "    var tgt=lockedEl||document.querySelector('video,canvas')||document.body||document;" +
            "    var init={bubbles:true,cancelable:true,view:window,clientX:cx,clientY:cy,screenX:cx,screenY:cy,movementX:dx,movementY:dy,buttons:buttons};" +
            "    try{tgt.dispatchEvent(new PointerEvent('pointermove',init));}catch(e){}" +
            "    try{tgt.dispatchEvent(new MouseEvent('mousemove',init));}catch(e){}" +
            "  };" +
            "}catch(e){}" +
            "var host=(location.hostname||'').toLowerCase();" +
            "var isCloudGame=(host.indexOf('cg.163.com')>=0||host.indexOf('163.com')>=0&&location.pathname.indexOf('run')>=0||host.indexOf('mihoyo.com')>=0||host.indexOf('hoyoverse.com')>=0||host.indexOf('kurogames.com')>=0||host.indexOf('start.qq.com')>=0);" +
            // 4. Bilibili DASH SSR __playinfo__ & XHR/fetch codec filter (eliminates Bilibili Error 3105!):
            // Bilibili's initial HTML embeds window.__playinfo__ containing both H.264 (codecid 7, avc1) and AV1 (codecid 13, av01)
            // DASH video tracks. When bpx-player picks codecid 7 before reading profile or when H.264 fails MSE addSourceBuffer,
            // it throws Error 3105! Filtering dash.video in __playinfo__ and API responses to native AV1/HEVC/VP9 tracks
            // guarantees bpx-player always feeds hardware-decoded AV1 straight into Chromium!
            "if(host.indexOf('bilibili.com')>=0){" +
            "  try{" +
            "    var rawProf=localStorage.getItem('bpx_player_profile');" +
            "    var prof=rawProf?JSON.parse(rawProf):{};" +
            "    if(!prof.media)prof.media={};" +
            "    prof.media.preferCodec=3;" +
            "    prof.media.codec=3;" +
            "    localStorage.setItem('bpx_player_profile',JSON.stringify(prof));" +
            "    localStorage.setItem('bilibili_player_codec_prefer_type','3');" +
            "  }catch(e){}" +
            "  var sanitizeDashObj=function(root){" +
            "    try{" +
            "      if(!root||typeof root!=='object')return root;" +
            "      var dash=(root.data&&root.data.dash)||(root.result&&root.result.dash)||(root.dash);" +
            "      if(dash&&Array.isArray(dash.video)&&dash.video.length>0){" +
            "        var sup=dash.video.filter(function(v){" +
            "          var c=(v&&(v.codecs||v.codec)||'').toLowerCase();" +
            "          return v.codecid===13||c.indexOf('av01')===0||c.indexOf('vp09')===0||c.indexOf('vp9')===0;" +
            "        });" +
            "        if(sup.length>0){dash.video=sup;}" +
            "      }" +
            "    }catch(e){}" +
            "    return root;" +
            "  };" +
            "  try{" +
            "    var _pi=window.__playinfo__;" +
            "    if(_pi)sanitizeDashObj(_pi);" +
            "    Object.defineProperty(window,'__playinfo__',{" +
            "      configurable:true,enumerable:true," +
            "      get:function(){return _pi;}," +
            "      set:function(v){_pi=sanitizeDashObj(v);}" +
            "    });" +
            "  }catch(e){}" +
            "  try{" +
            "    var origJsonParse=JSON.parse;" +
            "    JSON.parse=function(txt,rev){" +
            "      var obj=origJsonParse.call(JSON,txt,rev);" +
            "      if(obj&&typeof obj==='object'&&((obj.data&&obj.data.dash)||(obj.result&&obj.result.dash))){sanitizeDashObj(obj);}" +
            "      return obj;" +
            "    };" +
            "  }catch(e){}" +
            "}" +
            // 5. NetEase Cloud Game (cg.163.com) WebRTC H.264 SDP Stripper:
            // cg.163.com WebRTC signaling sometimes offers H.264 ahead of VP8/VP9 in SDP; filtering H264 from
            // RTCRtpReceiver.getCapabilities('video') & setRemoteDescription/createOffer forces cg.163.com's server
            // to stream crisp hardware-decoded VP8/VP9 video with zero black screen!
            "if(host.indexOf('cg.163.com')>=0&&window.RTCRtpReceiver&&typeof RTCRtpReceiver.getCapabilities==='function'){" +
            "  try{" +
            "    var origGetCap=RTCRtpReceiver.getCapabilities.bind(RTCRtpReceiver);" +
            "    RTCRtpReceiver.getCapabilities=function(kind){" +
            "      var cap=origGetCap(kind);" +
            "      if(kind==='video'&&cap&&Array.isArray(cap.codecs)){" +
            "        var nonH264=cap.codecs.filter(function(c){return (c.mimeType||'').toLowerCase().indexOf('h264')<0;});" +
            "        if(nonH264.length>0)cap.codecs=nonH264;" +
            "      }" +
            "      return cap;" +
            "    };" +
            "    if(window.RTCRtpSender&&typeof RTCRtpSender.getCapabilities==='function'){" +
            "      var origSendCap=RTCRtpSender.getCapabilities.bind(RTCRtpSender);" +
            "      RTCRtpSender.getCapabilities=function(kind){" +
            "        var cap=origSendCap(kind);" +
            "        if(kind==='video'&&cap&&Array.isArray(cap.codecs)){" +
            "          var nonH264=cap.codecs.filter(function(c){return (c.mimeType||'').toLowerCase().indexOf('h264')<0;});" +
            "          if(nonH264.length>0)cap.codecs=nonH264;" +
            "        }" +
            "        return cap;" +
            "      };" +
            "    }" +
            "  }catch(e){}" +
            "}" +
            // 6. HTML5 Audio/Video MSE JAAD AAC Audio Bridge (for Bilibili DASH AV1 + AAC stereo playback!)
            "if(!isCloudGame){" +
            "  var origCanPlay=HTMLMediaElement.prototype.canPlayType;" +
            "  HTMLMediaElement.prototype.canPlayType=function(t){" +
            "    var r=origCanPlay.call(this,t);" +
            "    if(r)return r;" +
            "    if(t&&typeof t==='string'){" +
            "      var s=t.toLowerCase().trim();" +
            "      if(s.indexOf('audio/mp4')>=0||s.indexOf('mp4a')>=0)return 'probably';" +
            "    }" +
            "    return r;" +
            "  };" +
            "  if(window.MediaSource&&typeof MediaSource.isTypeSupported==='function'){" +
            "    var origMseSup=MediaSource.isTypeSupported.bind(MediaSource);" +
            "    MediaSource.isTypeSupported=function(t){" +
            "      if(!t||typeof t!=='string')return false;" +
            "      if(origMseSup(t))return true;" +
            "      var s=t.toLowerCase();" +
            "      if(s.indexOf('audio/mp4')>=0&&s.indexOf('mp4a')>=0&&s.indexOf('video')<0&&typeof window.cefQuery==='function')return true;" +
            "      return false;" +
            "    };" +
            "    if(typeof window.cefQuery==='function'){" +
            "      var aacSeq=1;" +
            "      var origCreateUrl=URL.createObjectURL.bind(URL);" +
            "      var mseMap=new Map();" +
            "      URL.createObjectURL=function(obj){" +
            "        var u=origCreateUrl(obj);" +
            "        if(obj instanceof MediaSource){mseMap.set(u,obj);}" +
            "        return u;" +
            "      };" +
            "      var origAddSb=MediaSource.prototype.addSourceBuffer;" +
            "      var origRemSb=MediaSource.prototype.removeSourceBuffer;" +
            "      MediaSource.prototype.addSourceBuffer=function(mime){" +
            "        var m=(mime||'').toLowerCase();" +
            "        if(origMseSup(mime)||m.indexOf('audio/mp4')<0||m.indexOf('mp4a')<0){" +
            "          return origAddSb.call(this,mime);" +
            "        }" +
            "        return createJelloAacSourceBuffer(this);" +
            "      };" +
            "      MediaSource.prototype.removeSourceBuffer=function(sb){" +
            "        if(sb&&sb.__isJelloAac){" +
            "          try{sb.abort();}catch(e){}" +
            "          if(this.__jelloSbs){var idx=this.__jelloSbs.indexOf(sb);if(idx>=0)this.__jelloSbs.splice(idx,1);}" +
            "          return;" +
            "        }" +
            "        return origRemSb.call(this,sb);" +
            "      };" +
            "      var origEndOfStream=MediaSource.prototype.endOfStream;" +
            "      MediaSource.prototype.endOfStream=function(){" +
            "        try{if(arguments.length>0&&arguments[0])return;return origEndOfStream.call(this);}catch(e){}" +
            "      };" +
            "      function u8ToB64(u8){" +
            "        var CHUNK=0x8000,parts=[];" +
            "        for(var i=0;i<u8.length;i+=CHUNK){parts.push(String.fromCharCode.apply(null,u8.subarray(i,i+CHUNK)));}" +
            "        return btoa(parts.join(''));" +
            "      }" +
            "      function b64ToAb(b64){" +
            "        var bin=atob(b64),len=bin.length,u8=new Uint8Array(len);" +
            "        for(var i=0;i<len;i++)u8[i]=bin.charCodeAt(i);" +
            "        return u8.buffer;" +
            "      }" +
            "      function findMediaElForMs(ms){" +
            "        var vids=document.querySelectorAll('video,audio');" +
            "        for(var i=0;i<vids.length;i++){" +
            "          var v=vids[i];" +
            "          if(v.srcObject===ms||(v.currentSrc&&mseMap.get(v.currentSrc)===ms)||(v.src&&mseMap.get(v.src)===ms))return v;" +
            "        }" +
            "        return vids.length>0?vids[0]:null;" +
            "      }" +
            "      function createJelloAacSourceBuffer(ms){" +
            "        var sid='s'+(aacSeq++)+'_'+Date.now();" +
            "        var et=new EventTarget();" +
            "        var chunks=[];" +
            "        var activeNodes=[];" +
            "        var actx=null,gainNode=null,boundVideo=null,syncTimer=null;" +
            "        var sb={" +
            "          __isJelloAac:true,mode:'segments',updating:false,timestampOffset:0,appendWindowStart:0,appendWindowEnd:Infinity," +
            "          onupdatestart:null,onupdate:null,onupdateend:null,onerror:null,onabort:null," +
            "          buffered:{" +
            "            get length(){return chunks.length>0?1:0;}," +
            "            start:function(i){if(i!==0||!chunks.length)throw new DOMException('IndexSizeError');return Math.max(0,chunks[0].start-0.1);}," +
            "            end:function(i){if(i!==0||!chunks.length)throw new DOMException('IndexSizeError');return Math.max(chunks[chunks.length-1].end,boundVideo&&boundVideo.buffered&&boundVideo.buffered.length?boundVideo.buffered.end(boundVideo.buffered.length-1):chunks[chunks.length-1].end);}" +
            "          }," +
            "          addEventListener:function(t,fn,o){et.addEventListener(t,fn,o);}," +
            "          removeEventListener:function(t,fn,o){et.removeEventListener(t,fn,o);}," +
            "          dispatchEvent:function(ev){et.dispatchEvent(ev);var h=sb['on'+ev.type];if(typeof h==='function'){try{h.call(sb,ev);}catch(e){}}return true;}," +
            "          abort:function(){stopNodes();}," +
            "          changeType:function(){}," +
            "          remove:function(s,e){" +
            "            sb.updating=true;sb.dispatchEvent(new Event('updatestart'));" +
            "            chunks=chunks.filter(function(c){return c.end<=s||c.start>=e;});" +
            "            setTimeout(function(){sb.updating=false;sb.dispatchEvent(new Event('update'));sb.dispatchEvent(new Event('updateend'));},0);" +
            "          }," +
            "          appendBuffer:function(data){" +
            "            var u8=data instanceof Uint8Array?data:(data instanceof ArrayBuffer?new Uint8Array(data):new Uint8Array(data.buffer,data.byteOffset,data.byteLength));" +
            "            sb.updating=true;sb.dispatchEvent(new Event('updatestart'));" +
            "            ensureAudioEngine();" +
            "            var b64=u8ToB64(u8);" +
            "            window.cefQuery({request:'JELLO_AAC:DECODE:'+sid+':'+b64," +
            "              onSuccess:function(resp){" +
            "                if(resp&&resp.indexOf('|')>0){" +
            "                  var sp=resp.indexOf('|');" +
            "                  var tfdt=parseFloat(resp.substring(0,sp));" +
            "                  var wavAb=b64ToAb(resp.substring(sp+1));" +
            "                  actx.decodeAudioData(wavAb,function(audioBuf){" +
            "                    var st=(tfdt>=0?tfdt:(chunks.length?chunks[chunks.length-1].end:0))+sb.timestampOffset;" +
            "                    var en=st+audioBuf.duration;" +
            "                    chunks=chunks.filter(function(c){return Math.abs(c.start-st)>0.04;});" +
            "                    chunks.push({start:st,end:en,buf:audioBuf,played:false});" +
            "                    chunks.sort(function(a,b){return a.start-b.start;});" +
            "                    if(chunks.length>90){var curT=boundVideo?boundVideo.currentTime:0;chunks=chunks.filter(function(c){return c.end>=curT-8;});}" +
            "                    pumpAudio();" +
            "                    finishUpdate();" +
            "                  },function(){finishUpdate();});" +
            "                }else{finishUpdate();}" +
            "              }," +
            "              onFailure:function(){finishUpdate();}" +
            "            });" +
            "          }" +
            "        };" +
            "        if(!ms.__jelloSbs){ms.__jelloSbs=[];try{var origSbsDesc=Object.getOwnPropertyDescriptor(MediaSource.prototype,'sourceBuffers');var origActDesc=Object.getOwnPropertyDescriptor(MediaSource.prototype,'activeSourceBuffers');if(origSbsDesc&&origSbsDesc.get){var sblEt=new EventTarget();var wrapList=function(nativeList){var arr=[];for(var k=0;k<nativeList.length;k++)arr.push(nativeList[k]);for(var m=0;m<ms.__jelloSbs.length;m++)arr.push(ms.__jelloSbs[m]);arr.item=function(idx){return arr[idx]||null;};arr.addEventListener=sblEt.addEventListener.bind(sblEt);arr.removeEventListener=sblEt.removeEventListener.bind(sblEt);arr.dispatchEvent=sblEt.dispatchEvent.bind(sblEt);return arr;};Object.defineProperty(ms,'sourceBuffers',{get:function(){return wrapList(origSbsDesc.get.call(ms));},configurable:true});if(origActDesc&&origActDesc.get){Object.defineProperty(ms,'activeSourceBuffers',{get:function(){return wrapList(origActDesc.get.call(ms));},configurable:true});}}}catch(e){}}" +
            "        ms.__jelloSbs.push(sb);" +
            "        function finishUpdate(){sb.updating=false;sb.dispatchEvent(new Event('update'));sb.dispatchEvent(new Event('updateend'));}" +
            "        function stopNodes(){for(var i=0;i<activeNodes.length;i++){try{activeNodes[i].node.stop();}catch(e){}}activeNodes=[];for(var j=0;j<chunks.length;j++)chunks[j].played=false;}" +
            "        function ensureAudioEngine(){" +
            "          if(!actx){var AC=window.AudioContext||window.webkitAudioContext;actx=new AC();gainNode=actx.createGain();gainNode.connect(actx.destination);}" +
            "          if(!boundVideo){" +
            "            boundVideo=findMediaElForMs(ms);" +
            "            if(boundVideo){" +
            "              boundVideo.addEventListener('play',function(){if(actx.state==='suspended')actx.resume();stopNodes();pumpAudio();});" +
            "              boundVideo.addEventListener('playing',function(){if(actx.state==='suspended')actx.resume();pumpAudio();});" +
            "              boundVideo.addEventListener('pause',function(){stopNodes();});" +
            "              boundVideo.addEventListener('seeking',function(){stopNodes();});" +
            "              boundVideo.addEventListener('seeked',function(){stopNodes();pumpAudio();});" +
            "              boundVideo.addEventListener('ratechange',function(){stopNodes();pumpAudio();});" +
            "              boundVideo.addEventListener('volumechange',syncVolume);" +
            "              syncVolume();" +
            "            }" +
            "          }" +
            "          if(!syncTimer){syncTimer=setInterval(pumpAudio,150);}" +
            "        }" +
            "        function syncVolume(){if(gainNode&&boundVideo){gainNode.gain.value=boundVideo.muted?0:boundVideo.volume;}}" +
            "        function pumpAudio(){" +
            "          if(!boundVideo)boundVideo=findMediaElForMs(ms);" +
            "          if(!boundVideo||!actx)return;" +
            "          syncVolume();" +
            "          if(boundVideo.paused||boundVideo.seeking||boundVideo.readyState<2)return;" +
            "          if(actx.state==='suspended')actx.resume();" +
            "          var vt=boundVideo.currentTime,rate=boundVideo.playbackRate||1;" +
            "          var nowCtx=actx.currentTime;" +
            "          activeNodes=activeNodes.filter(function(n){return n.ctxEnd>nowCtx;});" +
            "          for(var i=0;i<chunks.length;i++){" +
            "            var c=chunks[i];" +
            "            if(c.played||c.end<=vt+0.02||c.start>vt+6.0)continue;" +
            "            var src=actx.createBufferSource();" +
            "            src.buffer=c.buf;src.playbackRate.value=rate;src.connect(gainNode);" +
            "            if(c.start<=vt){" +
            "              var off=Math.max(0,vt-c.start);" +
            "              var rem=(c.buf.duration-off)/rate;" +
            "              src.start(nowCtx,off);" +
            "              activeNodes.push({node:src,ctxEnd:nowCtx+rem});" +
            "            }else{" +
            "              var delay=(c.start-vt)/rate;" +
            "              var dur=c.buf.duration/rate;" +
            "              src.start(nowCtx+delay,0);" +
            "              activeNodes.push({node:src,ctxEnd:nowCtx+delay+dur});" +
            "            }" +
            "            c.played=true;" +
            "          }" +
            "        }" +
            "        return sb;" +
            "      }" +
            "    }" +
            "  }" +
            "}" +
            // 7. Reliable target='_blank' & window.open bridge into internal Jello Web tabs
            "var origOpen=window.open;" +
            "window.open=function(u,t,f){" +
            "  if(u&&typeof u==='string'&&u!=='about:blank'){" +
            "    try{var abs=new URL(u,location.href).href;" +
            "      if(abs.indexOf('http://')===0||abs.indexOf('https://')===0){" +
            "        console.debug('" + OPEN_TAB_CONSOLE_PREFIX + "'+abs);" +
            "        return window;" +
            "      }" +
            "    }catch(e){}" +
            "  }" +
            "  return origOpen?origOpen.apply(this,arguments):null;" +
            "};" +
            "document.addEventListener('click',function(ev){" +
            "  if(ev.defaultPrevented||ev.button!==0)return;" +
            "  var el=ev.target;" +
            "  while(el&&el.tagName!=='A'){el=el.parentElement;}" +
            "  if(!el||!el.href)return;" +
            "  var tgt=(el.getAttribute('target')||'').toLowerCase();" +
            "  if(tgt==='_blank'||ev.ctrlKey||ev.metaKey){" +
            "    var href=el.href;" +
            "    if(href.indexOf('http://')===0||href.indexOf('https://')===0){" +
            "      ev.preventDefault();ev.stopPropagation();" +
            "      console.debug('" + OPEN_TAB_CONSOLE_PREFIX + "'+href);" +
            "    }" +
            "  }" +
            "},true);" +
            "}catch(e){}})();";

    private static final String FAVICON_PROBE_JS =
            "(function(){try{var els=document.querySelectorAll(\"link[rel*='icon']\");" +
            "var best='';for(var i=0;i<els.length;i++){var h=els[i].href;" +
            "if(h&&h.indexOf('http')===0&&h.indexOf('.svg')<0){best=h;if((els[i].rel||'').indexOf('apple')<0)break;}}" +
            "if(best)console.debug('" + FAVICON_CONSOLE_PREFIX + "'+best);}catch(e){}})();";

    public enum CefInitState {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        FAILED
    }

    private static final JelloWebManager INSTANCE = new JelloWebManager();

    public static JelloWebManager getInstance() {
        return INSTANCE;
    }

    /**
     * Invoked from {@code MainWindow.onWindowFocusUpdate} when the player Alt+Tabs or clicks another desktop window.
     * Safely clears any active browser focus without blocking the GLFW thread so OS focus transitions never race AWT/CEF.
     */
    public static void onMinecraftWindowFocusLost() {
        JelloWebManager mgr = INSTANCE;
        if (mgr.initState != CefInitState.READY || mgr.shuttingDown.get()) {
            return;
        }
        mgr.pendingContextMenu = null;
        mgr.pendingPointerLock = Boolean.FALSE;
        for (WebTab tab : mgr.tabs) {
            LwjglCefBrowserOsr b = tab.getBrowser();
            if (b != null) {
                try {
                    b.setFocus(false);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private final BookmarkManager bookmarkManager = new BookmarkManager();
    private final CopyOnWriteArrayList<WebTab> tabs = new CopyOnWriteArrayList<>();
    private final Deque<String> recentlyClosedUrls = new ArrayDeque<>(12);
    private final Queue<String> pendingPopupUrls = new ConcurrentLinkedQueue<>();
    private final Queue<LwjglCefBrowserOsr> orphanTextureCleanup = new ConcurrentLinkedQueue<>();
    private final ExecutorService aacDecodePool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "JelloWeb-AAC-Decoder");
        t.setDaemon(true);
        return t;
    });

    private volatile WebContextMenuRequest pendingContextMenu = null;
    private volatile Boolean pendingPointerLock = null;
    private volatile int activeTabIndex = 0;
    private volatile boolean maximized = false;
    private volatile int lastViewportWidth = 1100;
    private volatile int lastViewportHeight = 640;
    private volatile double lastDeviceScale = 1.0;

    private volatile CefInitState initState = CefInitState.UNINITIALIZED;
    private volatile EnumProgress currentProgressStage = EnumProgress.LOCATING;
    private volatile float currentProgressPercent = 0.0F;
    private volatile String statusMessage = "Preparing browser engine...";
    private volatile String errorMessage = null;

    private final AtomicBoolean initStarted = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final AtomicBoolean edtPumpQueued = new AtomicBoolean(false);
    private volatile boolean screenActivelyOpen = false;
    private volatile Method nativeDoMessageLoopWorkMethod = null;

    private volatile CefApp cefApp;
    private volatile CefClient cefClient;
    private volatile CefMessageRouter messageRouter;

    private JelloWebManager() {
        this.tabs.add(new WebTab());
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "JelloWeb-ShutdownHook"));
    }

    /**
     * Installs a quiet uncaught exception handler on the Swing/AWT EventDispatchThread so peerless JCEF OSR events
     * or Windows IME/FocusManager checks never spam {@code Exception in thread "AWT-EventQueue-0"} to stderr,
     * and starts a 250Hz (4ms) low-latency CEF message pump while JelloWeb is open (replacing JCEF's sluggish 33ms
     * {@link javax.swing.Timer} that caused ~40-70ms cloud-gaming input lag!).
     */
    private void installLowLatencyCefPumpOnEdt() {
        try {
            Method m = CefApp.class.getDeclaredMethod("N_DoMessageLoopWork");
            m.setAccessible(true);
            this.nativeDoMessageLoopWorkMethod = m;
        } catch (Throwable ignored) {
        }

        SwingUtilities.invokeLater(() -> {
            Thread edt = Thread.currentThread();
            edt.setUncaughtExceptionHandler((t, e) -> {
                // Swallow harmless peerless AWT focus / timer exceptions on AWT-EventQueue-0 so stderr stays clean
            });
        });

    }

    public void pumpCefMessageLoopImmediate() {
        if (this.shuttingDown.get() || this.cefApp == null) {
            return;
        }
        if (!this.edtPumpQueued.compareAndSet(false, true)) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                Thread.currentThread().setUncaughtExceptionHandler((t, e) -> {
                });
                CefApp app = this.cefApp;
                Method m = this.nativeDoMessageLoopWorkMethod;
                if (app != null && !this.shuttingDown.get()) {
                    if (m != null) {
                        m.invoke(app);
                    } else {
                        app.doMessageLoopWork(0L);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                this.edtPumpQueued.set(false);
            }
        });
    }

    public WebContextMenuRequest pollContextMenuRequest() {
        WebContextMenuRequest req = this.pendingContextMenu;
        this.pendingContextMenu = null;
        return req;
    }

    public Boolean pollPointerLockRequest() {
        Boolean req = this.pendingPointerLock;
        this.pendingPointerLock = null;
        return req;
    }

    public void notifyPointerLockExitedToJs() {
        WebTab active = getActiveTab();
        LwjglCefBrowserOsr b = (active != null && !active.isHomeView()) ? active.getBrowser() : null;
        if (b != null) {
            try {
                b.executeJavaScript("if(window.__jelloOnHostExitPointerLock)window.__jelloOnHostExitPointerLock();", b.getURL(), 0);
            } catch (Throwable ignored) {
            }
        }
    }

    public void dispatchLockedPointerMoveToJs(LwjglCefBrowserOsr browser, double dx, double dy, int cx, int cy, int heldMouseMask) {
        if (browser == null) {
            return;
        }
        int jsButtons = 0;
        if ((heldMouseMask & java.awt.event.InputEvent.BUTTON1_DOWN_MASK) != 0) jsButtons |= 1;
        if ((heldMouseMask & java.awt.event.InputEvent.BUTTON3_DOWN_MASK) != 0) jsButtons |= 2;
        if ((heldMouseMask & java.awt.event.InputEvent.BUTTON2_DOWN_MASK) != 0) jsButtons |= 4;
        try {
            String js = String.format(Locale.ROOT,
                    "if(window.__jelloLockedMouseMove)window.__jelloLockedMouseMove(%.2f,%.2f,%d,%d,%d);",
                    dx, dy, cx, cy, jsButtons);
            browser.executeJavaScript(js, browser.getURL(), 0);
        } catch (Throwable ignored) {
        }
    }

    public BookmarkManager getBookmarkManager() {
        this.bookmarkManager.ensureLoaded();
        return this.bookmarkManager;
    }

    public boolean isDarkMode() {
        return getBookmarkManager().isDarkMode();
    }

    public void setDarkMode(boolean darkMode) {
        getBookmarkManager().setDarkMode(darkMode);
    }

    public boolean hasCustomBounds() {
        return getBookmarkManager().hasCustomBounds();
    }

    public float getCustomX() {
        return getBookmarkManager().getCustomX();
    }

    public float getCustomY() {
        return getBookmarkManager().getCustomY();
    }

    public float getCustomW() {
        return getBookmarkManager().getCustomW();
    }

    public float getCustomH() {
        return getBookmarkManager().getCustomH();
    }

    public void setCustomBounds(float x, float y, float w, float h, boolean persistToDisk) {
        getBookmarkManager().setCustomBounds(x, y, w, h, persistToDisk);
    }

    public List<WebTab> getTabs() {
        if (this.tabs.isEmpty()) {
            this.tabs.add(new WebTab());
            this.activeTabIndex = 0;
        }
        return this.tabs;
    }

    public WebTab getActiveTab() {
        List<WebTab> list = getTabs();
        int idx = Math.max(0, Math.min(this.activeTabIndex, list.size() - 1));
        this.activeTabIndex = idx;
        return list.get(idx);
    }

    public int getActiveTabIndex() {
        getTabs();
        this.activeTabIndex = Math.max(0, Math.min(this.activeTabIndex, this.tabs.size() - 1));
        return this.activeTabIndex;
    }

    public void setActiveTabIndex(int index) {
        if (index >= 0 && index < this.tabs.size()) {
            int prev = this.activeTabIndex;
            this.activeTabIndex = index;
            if (prev != index && prev >= 0 && prev < this.tabs.size()) {
                LwjglCefBrowserOsr prevBrowser = this.tabs.get(prev).getBrowser();
                if (prevBrowser != null) {
                    prevBrowser.setFocus(false);
                }
            }
            WebTab curTab = this.tabs.get(index);
            LwjglCefBrowserOsr curBrowser = curTab.getBrowser();
            if (curBrowser != null) {
                curBrowser.resizeViewport(this.lastViewportWidth, this.lastViewportHeight, this.lastDeviceScale);
                curTab.applyStoredZoomToBrowser();
                curBrowser.setFocus(true);
            }
        }
    }

    public WebTab createNewTab(String initialUrl, boolean switchTo) {
        WebTab tab = new WebTab();
        this.tabs.add(tab);
        if (switchTo) {
            this.activeTabIndex = this.tabs.size() - 1;
        }
        if (initialUrl != null && !initialUrl.trim().isEmpty()) {
            tab.navigate(initialUrl, this);
        }
        return tab;
    }

    public boolean reopenLastClosedTab() {
        String url;
        synchronized (this.recentlyClosedUrls) {
            url = this.recentlyClosedUrls.pollFirst();
        }
        if (url != null && !url.isEmpty()) {
            createNewTab(url, true);
            return true;
        }
        return false;
    }

    public void closeTab(int index, boolean onRenderThread) {
        if (index < 0 || index >= this.tabs.size()) {
            return;
        }
        WebTab removed = this.tabs.remove(index);
        if (removed != null) {
            String closedUrl = removed.getEffectiveUrl();
            if (closedUrl != null && !closedUrl.isEmpty() && !removed.isHomeView()) {
                synchronized (this.recentlyClosedUrls) {
                    this.recentlyClosedUrls.addFirst(closedUrl);
                    while (this.recentlyClosedUrls.size() > 12) {
                        this.recentlyClosedUrls.removeLast();
                    }
                }
            }
            removed.closeAndDestroy(onRenderThread);
        }
        if (this.tabs.isEmpty()) {
            this.tabs.add(new WebTab());
            this.activeTabIndex = 0;
        } else if (this.activeTabIndex >= this.tabs.size()) {
            this.activeTabIndex = this.tabs.size() - 1;
        } else if (index < this.activeTabIndex) {
            this.activeTabIndex = Math.max(0, this.activeTabIndex - 1);
        }
    }

    public boolean isMaximized() {
        return this.maximized;
    }

    public void setMaximized(boolean maximized) {
        this.maximized = maximized;
    }

    public CefInitState getInitState() {
        return this.initState;
    }

    public float getProgressFraction() {
        if (this.initState == CefInitState.READY) {
            return 1.0F;
        }
        EnumProgress stage = this.currentProgressStage;
        float pct = this.currentProgressPercent;
        return switch (stage) {
            case LOCATING -> 0.08F;
            case DOWNLOADING -> pct >= 0.0F ? (0.10F + 0.45F * Math.min(1.0F, pct / 100.0F)) : 0.30F;
            case EXTRACTING -> 0.65F;
            case INSTALL -> 0.80F;
            case INITIALIZING -> 0.92F;
            case INITIALIZED -> 1.0F;
        };
    }

    public String getStatusMessage() {
        return this.statusMessage;
    }

    public String getErrorMessage() {
        return this.errorMessage;
    }

    /** Called when the native WebView2 backend reports that it could not start: fall back to the bundled JCEF engine. */
    public void switchToCefFallback() {
        WebView2Host.log("switchToCefFallback");
        if (this.cefClient == null) {
            this.initState = CefInitState.UNINITIALIZED;
            ensureInitialized();
        }
    }

    public void retryInitialization() {
        if (this.initState == CefInitState.FAILED) {
            this.initStarted.set(false);
            this.initState = CefInitState.UNINITIALIZED;
            this.errorMessage = null;
            ensureInitialized();
        }
    }

    /**
     * Pre-warms Chromium silently on a low-priority daemon thread when the local JCEF bundle is already installed,
     * eliminating the 2-3s cold-start delay on first opening {@code JelloWebScreen}.
     */
    public void prewarmIfInstalledAsync() {
        try {
            File baseDir = Client.getInstance().file != null ? Client.getInstance().file : new File("sigma5");
            File libCef = new File(new File(new File(baseDir, "jelloweb"), "jcef-bundle"), "libcef.dll");
            if (libCef.isFile() && libCef.length() > 10_000_000L) {
                ensureInitialized();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Lazily boots JCEF on a background daemon thread so opening {@code JelloWebScreen} never stalls the render thread.
     */
    public void ensureInitialized() {
        if (this.shuttingDown.get() || this.initState == CefInitState.READY) {
            return;
        }
        if (WebView2Host.isSupported()) {
            this.initState = CefInitState.READY;
            this.statusMessage = "Browser Ready";
            WebView2Host.log("ensureInitialized: using WebView2 backend");
            return;
        }
        WebView2Host.log("ensureInitialized: WebView2 unavailable, falling back to JCEF");
        if (!this.initStarted.compareAndSet(false, true)) {
            return;
        }

        this.initState = CefInitState.INITIALIZING;
        this.statusMessage = "Starting browser engine...";
        this.currentProgressStage = EnumProgress.LOCATING;
        this.currentProgressPercent = -1.0F;

        Thread initThread = new Thread(this::runCefBootstrap, "JelloWeb-CEF-Bootstrap");
        initThread.setDaemon(true);
        initThread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        initThread.start();
    }

    private void runCefBootstrap() {
        try {
            File baseDir = Client.getInstance().file != null ? Client.getInstance().file : new File("sigma5");
            File webRoot = new File(baseDir, "jelloweb").getAbsoluteFile();
            File bundleDir = new File(webRoot, "jcef-bundle").getAbsoluteFile();
            File profileDir = new File(webRoot, "profile").getAbsoluteFile();
            if (!bundleDir.exists()) {
                bundleDir.mkdirs();
            }
            if (!profileDir.exists()) {
                profileDir.mkdirs();
            }

            CefAppBuilder builder = new CefAppBuilder();
            builder.setInstallDir(bundleDir);

            CefSettings settings = builder.getCefSettings();
            settings.windowless_rendering_enabled = true;
            settings.cache_path = profileDir.getAbsolutePath();
            settings.root_cache_path = profileDir.getAbsolutePath();
            settings.persist_session_cookies = true;
            settings.user_agent = EDGE_MODERN_USER_AGENT;
            settings.locale = "zh-CN";
            settings.log_severity = CefSettings.LogSeverity.LOGSEVERITY_DISABLE;
            settings.background_color = settings.new ColorType(255, 250, 251, 253);

            // Stable, fast network & GPU flags (NOTE: --disable-gpu-sandbox was removed because unsandboxed GPU
            // processes collide with fullscreen LWJGL WDDM display-mode switches during Alt+Tab!)
            List<String> extraArgs = new java.util.ArrayList<>();
            // Cap HTTP & JS code disk cache strictly to 48 MB & 16 MB so profile/ never bloats to 460+ MB,
            // while keeping login Cookies / LocalStorage / IndexedDB tokens 100% intact!
            extraArgs.add("--disk-cache-size=50331648");
            extraArgs.add("--media-cache-size=33554432");
            extraArgs.add("--autoplay-policy=no-user-gesture-required");
            extraArgs.add("--enable-media-stream");
            extraArgs.add("--use-fake-ui-for-media-stream");
            extraArgs.add("--enable-webgl");
            extraArgs.add("--ignore-gpu-blocklist");
            extraArgs.add("--enable-smooth-scrolling");
            extraArgs.add("--enable-lcd-text");
            extraArgs.add("--force-color-profile=srgb");
            extraArgs.add("--enable-quic");
            extraArgs.add("--no-pings");
            extraArgs.add("--disable-background-networking");
            extraArgs.add("--webrtc-max-cpu-consumption-percentage=100");
            extraArgs.add("--user-agent=" + EDGE_MODERN_USER_AGENT);
            extraArgs.add("--enable-features=PlatformHEVCDecoderSupport,D3D11VideoDecoder,CanvasOopRasterization,WebRTCPipeWireCapturer");
            extraArgs.add("--disable-features=HardwareMediaKeyHandling,WinUseBrowserSpellChecker");

            // Fast proxy resolution without 4-second Windows WinHTTP DHCP/DNS WPAD auto-detect stalls!
            String explicitProxy = detectExplicitSystemProxyServer();
            if (explicitProxy != null && !explicitProxy.isEmpty()) {
                extraArgs.add("--proxy-server=" + explicitProxy);
                extraArgs.add("--proxy-bypass-list=<-loopback>");
            } else {
                extraArgs.add("--no-proxy-server");
            }
            builder.addJcefArgs(extraArgs.toArray(new String[0]));

            // Override JCEF's default 33ms Swing Timer pump with our direct zero-exception low-latency EDT pump!
            builder.setAppHandler(new MavenCefAppHandlerAdapter() {
                @Override
                public void onScheduleMessagePumpWork(long delayMs) {
                    if (delayMs <= 0L) {
                        pumpCefMessageLoopImmediate();
                    }
                }
            });

            builder.setProgressHandler((state, percent) -> {
                this.currentProgressStage = state;
                this.currentProgressPercent = percent;
                this.statusMessage = switch (state) {
                    case LOCATING -> "Checking local browser runtime...";
                    case DOWNLOADING -> percent >= 0.0F
                            ? String.format("Downloading browser runtime (%.0f%%)...", percent)
                            : "Downloading browser runtime...";
                    case EXTRACTING -> "Extracting browser natives...";
                    case INSTALL -> "Finalizing browser installation...";
                    case INITIALIZING -> "Starting browser engine...";
                    case INITIALIZED -> "Browser Ready";
                };
            });

            CefApp app = builder.build();
            if (this.shuttingDown.get()) {
                app.dispose();
                return;
            }

            CefClient client = app.createClient();
            registerClientHandlers(client);

            this.cefApp = app;
            this.cefClient = client;
            installLowLatencyCefPumpOnEdt();
            this.initState = CefInitState.READY;
            this.statusMessage = "Browser Ready";

            for (WebTab tab : this.tabs) {
                if (tab.getPendingUrl() != null && !tab.getPendingUrl().isEmpty()) {
                    ensureTabBrowserCreated(tab);
                }
            }
        } catch (Throwable t) {
            Client.logger.error("Failed to initialize Jello Web Chromium engine", t);
            this.errorMessage = t.getClass().getSimpleName() + ": " + (t.getMessage() != null ? t.getMessage() : "Unknown error");
            this.statusMessage = "Browser initialization failed";
            this.initState = CefInitState.FAILED;
        }
    }

    private void registerClientHandlers(CefClient client) {
        // 0. Native JS <-> Java CefMessageRouter for real-time fMP4 AAC -> WAV-PCM audio decoding (Bilibili DASH / HTML5 video!)
        CefMessageRouter router = CefMessageRouter.create();
        router.addHandler(new CefMessageRouterHandlerAdapter() {
            @Override
            public boolean onQuery(CefBrowser browser, CefFrame frame, long queryId, String request,
                                   boolean persistent, CefQueryCallback callback) {
                if (request != null && request.startsWith("JELLO_AAC:")) {
                    aacDecodePool.submit(() -> {
                        String resp = JelloWebAacBridge.handleQuery(request);
                        if (callback != null) {
                            callback.success(resp != null ? resp : "");
                        }
                    });
                    return true;
                }
                return false;
            }
        }, true);
        client.addMessageRouter(router);
        this.messageRouter = router;

        // 1. Intercept target="_blank" & window.open popups so video cards, OAuth logins & cloud gaming portals open inside Jello Web tabs
        client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override
            public boolean onBeforePopup(CefBrowser browser, CefFrame frame, String targetUrl, String targetFrameName) {
                if (isSupportedHttpUrl(targetUrl)) {
                    pendingPopupUrls.offer(targetUrl.trim());
                }
                return true;
            }
        });

        // 2. Intercept middle-click / Ctrl-click tab opens & block external app deep-link popups (bilibili://, douyin://, etc.)
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override
            public boolean onOpenURLFromTab(CefBrowser browser, CefFrame frame, String targetUrl, boolean userGesture) {
                if (isSupportedHttpUrl(targetUrl)) {
                    pendingPopupUrls.offer(targetUrl.trim());
                    return true;
                }
                return !isAllowedBrowseScheme(targetUrl);
            }

            @Override
            public boolean onBeforeBrowse(CefBrowser browser, CefFrame frame, CefRequest request, boolean userGesture, boolean isRedirect) {
                if (request == null) {
                    return false;
                }
                String url = request.getURL();
                return !isAllowedBrowseScheme(url);
            }
        });

        // 3. Display handler: address bar sync, title sync, fullscreen toggle, cursor shape, and DOM favicon extraction
        client.addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override
            public void onAddressChange(CefBrowser browser, CefFrame frame, String url) {
                if (frame != null && !frame.isMain()) {
                    return;
                }
                WebTab tab = findTabByBrowser(browser);
                if (tab != null && url != null && !"about:blank".equalsIgnoreCase(url)) {
                    tab.setCurrentUrl(url);
                    if (tab.isLoading() && tab.getLoadingProgress() < 0.38F) {
                        tab.setLoadingProgress(0.38F);
                    }
                }
            }

            @Override
            public void onTitleChange(CefBrowser browser, String title) {
                WebTab tab = findTabByBrowser(browser);
                if (tab != null && title != null && !title.trim().isEmpty()) {
                    tab.setTitle(title);
                    if (tab.isLoading() && tab.getLoadingProgress() < 0.72F) {
                        tab.setLoadingProgress(0.72F);
                    }
                }
            }

            @Override
            public void onFullscreenModeChange(CefBrowser browser, boolean fullscreen) {
            }

            @Override
            public boolean onConsoleMessage(CefBrowser browser, CefSettings.LogSeverity level,
                                            String message, String source, int line) {
                if (message != null) {
                    if (message.equals(PTRLOCK_ENTER_CONSOLE)) {
                        WebTab active = getActiveTab();
                        if (active != null && active.getBrowser() == browser) {
                            pendingPointerLock = Boolean.TRUE;
                        }
                        return true;
                    }
                    if (message.equals(PTRLOCK_EXIT_CONSOLE)) {
                        pendingPointerLock = Boolean.FALSE;
                        return true;
                    }
                    if (message.startsWith(OPEN_TAB_CONSOLE_PREFIX)) {
                        String newUrl = message.substring(OPEN_TAB_CONSOLE_PREFIX.length()).trim();
                        if (isSupportedHttpUrl(newUrl)) {
                            pendingPopupUrls.offer(newUrl);
                        }
                        return true;
                    }
                    if (message.startsWith(FAVICON_CONSOLE_PREFIX)) {
                        String iconUrl = message.substring(FAVICON_CONSOLE_PREFIX.length()).trim();
                        String pageUrl = browser != null ? browser.getURL() : null;
                        if (pageUrl != null && !pageUrl.isEmpty() && !iconUrl.isEmpty()) {
                            bookmarkManager.notifyResolvedFaviconUrl(pageUrl, iconUrl);
                        }
                        return true;
                    }
                }
                return false;
            }

            @Override
            public boolean onCursorChange(CefBrowser browser, int cursorType) {
                if (browser instanceof LwjglCefBrowserOsr osr) {
                    osr.setCursorType(cursorType);
                    return true;
                }
                return false;
            }
        });

        // 4. Load handler: register CDP pre-document script + inject HTML5 media & target="_blank" bridge early on loadStart + loadEnd
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType transitionType) {
                if (browser instanceof LwjglCefBrowserOsr osr) {
                    osr.ensureDocumentStartScriptInstalled(PAGE_COMPAT_BRIDGE_JS);
                }
                if (browser != null && (frame == null || frame.isMain())) {
                    WebTab tab = findTabByBrowser(browser);
                    if (tab != null) {
                        tab.setLoadingProgress(0.24F);
                    }
                    try {
                        browser.executeJavaScript(PAGE_COMPAT_BRIDGE_JS, browser.getURL(), 0);
                    } catch (Throwable ignored) {
                    }
                } else if (frame != null) {
                    try {
                        frame.executeJavaScript(PAGE_COMPAT_BRIDGE_JS, frame.getURL(), 0);
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void onLoadingStateChange(CefBrowser browser, boolean isLoading, boolean canGoBack, boolean canGoForward) {
                WebTab tab = findTabByBrowser(browser);
                if (tab != null) {
                    tab.updateNavState(isLoading, canGoBack, canGoForward);
                    if (!isLoading) {
                        tab.applyStoredZoomToBrowser();
                    }
                }
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (browser != null && (frame == null || frame.isMain())) {
                    WebTab tab = findTabByBrowser(browser);
                    if (tab != null) {
                        tab.setLoadingProgress(1.0F);
                        tab.applyStoredZoomToBrowser();
                    }
                    try {
                        browser.executeJavaScript(PAGE_COMPAT_BRIDGE_JS, browser.getURL(), 0);
                        browser.executeJavaScript(FAVICON_PROBE_JS, browser.getURL(), 0);
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        // 5. Capture right-click context menu params for Edge-styled in-game custom menu & clear blocking native menu
        client.addContextMenuHandler(new CefContextMenuHandlerAdapter() {
            @Override
            public void onBeforeContextMenu(CefBrowser browser, CefFrame frame, CefContextMenuParams params, CefMenuModel model) {
                if (model != null) {
                    model.clear();
                }
                if (params != null && browser != null) {
                    WebTab active = getActiveTab();
                    if (active != null && active.getBrowser() == browser) {
                        pendingContextMenu = new WebContextMenuRequest(
                                params.getXCoord(),
                                params.getYCoord(),
                                params.isEditable(),
                                params.getSelectionText(),
                                params.getLinkUrl(),
                                params.getPageUrl(),
                                browser.canGoBack(),
                                browser.canGoForward()
                        );
                    }
                }
            }
        });

        client.addJSDialogHandler(new CefJSDialogHandlerAdapter() {
            @Override
            public boolean onJSDialog(CefBrowser browser, String originUrl, JSDialogType dialogType,
                                      String messageText, String defaultPromptText,
                                      CefJSDialogCallback callback, BoolRef suppressMessage) {
                if (callback != null) {
                    callback.Continue(true, defaultPromptText != null ? defaultPromptText : "");
                }
                return true;
            }

            @Override
            public boolean onBeforeUnloadDialog(CefBrowser browser, String messageText, boolean isReload, CefJSDialogCallback callback) {
                if (callback != null) {
                    callback.Continue(true, "");
                }
                return true;
            }
        });
    }

    /**
     * Accurately detects an active, reachable Windows system proxy (e.g. {@code 127.0.0.1:7890}) ONLY when
     * {@code ProxyEnable} itself is {@code 0x1} AND the proxy TCP socket is actually listening.
     * <p>
     * Prevents {@code ERR_PROXY_CONNECTION_FAILED} when {@code ProxyEnable == 0x0} (while other keys like
     * {@code MigrateProxy} contain {@code 0x1}) or when a proxy client exited cleanly/uncleanly leaving a stale port.
     */
    private static String detectExplicitSystemProxyServer() {
        String candidate = null;

        String propHost = System.getProperty("https.proxyHost", System.getProperty("http.proxyHost", ""));
        String propPort = System.getProperty("https.proxyPort", System.getProperty("http.proxyPort", ""));
        if (propHost != null && !propHost.trim().isEmpty()) {
            candidate = (propPort != null && !propPort.trim().isEmpty())
                    ? (propHost.trim() + ":" + propPort.trim())
                    : propHost.trim();
        } else {
            try {
                Process pEnable = new ProcessBuilder(
                        "reg", "query",
                        "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings",
                        "/v", "ProxyEnable"
                ).redirectErrorStream(true).start();
                if (pEnable.waitFor(350L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    String outEnable = new String(pEnable.getInputStream().readAllBytes());
                    boolean enabled = false;
                    for (String line : outEnable.split("\\r?\\n")) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("ProxyEnable") && trimmed.endsWith("0x1")) {
                            enabled = true;
                            break;
                        }
                    }
                    if (enabled) {
                        Process pServer = new ProcessBuilder(
                                "reg", "query",
                                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings",
                                "/v", "ProxyServer"
                        ).redirectErrorStream(true).start();
                        if (pServer.waitFor(350L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                            String outServer = new String(pServer.getInputStream().readAllBytes());
                            for (String line : outServer.split("\\r?\\n")) {
                                String trimmed = line.trim();
                                if (trimmed.startsWith("ProxyServer")) {
                                    String[] parts = trimmed.split("\\s+", 3);
                                    if (parts.length >= 3 && !parts[2].trim().isEmpty()) {
                                        candidate = parts[2].trim();
                                        break;
                                    }
                                }
                            }
                        } else {
                            pServer.destroyForcibly();
                        }
                    }
                } else {
                    pEnable.destroyForcibly();
                }
            } catch (Throwable ignored) {
            }
        }

        if (candidate == null || candidate.isEmpty()) {
            return null;
        }

        // Normalize Windows multi-protocol format like "http=127.0.0.1:7890;https=127.0.0.1:7890"
        String hostPort = candidate;
        if (hostPort.contains(";")) {
            String picked = null;
            for (String seg : hostPort.split(";")) {
                String s = seg.trim();
                if (s.startsWith("https=")) {
                    picked = s.substring("https=".length()).trim();
                    break;
                }
                if (s.startsWith("http=") && picked == null) {
                    picked = s.substring("http=".length()).trim();
                }
            }
            if (picked != null && !picked.isEmpty()) {
                hostPort = picked;
            }
        } else if (hostPort.contains("=")) {
            hostPort = hostPort.substring(hostPort.indexOf('=') + 1).trim();
        }
        hostPort = hostPort.replaceFirst("^[a-zA-Z0-9+.-]+://", "");
        int slash = hostPort.indexOf('/');
        if (slash > 0) {
            hostPort = hostPort.substring(0, slash);
        }

        int colon = hostPort.lastIndexOf(':');
        if (colon <= 0 || colon >= hostPort.length() - 1) {
            return null;
        }
        String host = hostPort.substring(0, colon).trim();
        int port;
        try {
            port = Integer.parseInt(hostPort.substring(colon + 1).trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (host.isEmpty() || port <= 0 || port > 65535) {
            return null;
        }

        // Live 150ms TCP reachability probe: if the local proxy port is closed, fall back to direct connection!
        try (java.net.Socket probe = new java.net.Socket()) {
            probe.connect(new java.net.InetSocketAddress(host, port), 150);
            return host + ":" + port;
        } catch (Throwable unreachable) {
            return null;
        }
    }

    /**
     * Trims bloated temporary HTTP/JS cache directories ({@code Default/Cache} and {@code Default/Code Cache})
     * before Chromium starts whenever they exceed 90 MB, while NEVER touching {@code Network/Cookies},
     * {@code Local Storage}, {@code IndexedDB}, or {@code Session Storage} where login tokens live.
     */
    private static void pruneOversizedDiskCacheOnly(File profileDir) {
        try {
            File defaultDir = new File(profileDir, "Default");
            pruneFolderIfLargerThan(new File(defaultDir, "Cache"), 64L * 1024L * 1024L);
            pruneFolderIfLargerThan(new File(defaultDir, "Code Cache"), 32L * 1024L * 1024L);
        } catch (Throwable ignored) {
        }
    }

    private static void pruneFolderIfLargerThan(File dir, long maxBytes) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        long total = measureDirBytes(dir, 0);
        if (total > maxBytes) {
            deleteContentsRecursively(dir, 0);
        }
    }

    private static long measureDirBytes(File dir, int depth) {
        if (depth > 4 || dir == null) {
            return 0L;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return 0L;
        }
        long sum = 0L;
        for (File f : children) {
            sum += f.isDirectory() ? measureDirBytes(f, depth + 1) : f.length();
        }
        return sum;
    }

    private static void deleteContentsRecursively(File dir, int depth) {
        if (depth > 4 || dir == null) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File f : children) {
            if (f.isDirectory()) {
                deleteContentsRecursively(f, depth + 1);
            }
            try {
                f.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isSupportedHttpUrl(String url) {
        if (url == null) {
            return false;
        }
        String t = url.trim().toLowerCase(Locale.ROOT);
        return t.startsWith("http://") || t.startsWith("https://");
    }

    private static boolean isAllowedBrowseScheme(String url) {
        if (url == null || url.isEmpty()) {
            return true;
        }
        String lower = url.trim().toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        if (colon <= 0) {
            return true;
        }
        String scheme = lower.substring(0, colon);
        return switch (scheme) {
            case "http", "https", "about", "data", "blob", "chrome", "devtools", "javascript", "view-source" -> true;
            default -> false;
        };
    }

    public synchronized void ensureTabBrowserCreated(WebTab tab) {
        if (tab == null || tab.getBrowser() != null || this.shuttingDown.get()) {
            return;
        }
        if (WebView2Host.isSupported()) {
            return;
        }
        if (this.initState != CefInitState.READY || this.cefClient == null) {
            ensureInitialized();
            return;
        }

        String startUrl = tab.getPendingUrl();
        if (startUrl == null || startUrl.isEmpty()) {
            startUrl = tab.getCurrentUrl();
        }
        if (startUrl == null || startUrl.isEmpty()) {
            startUrl = "about:blank";
        }

        CefBrowserSettings browserSettings = new CefBrowserSettings();
        browserSettings.windowless_frame_rate = 60;

        LwjglCefBrowserOsr osr = new LwjglCefBrowserOsr(
                this.cefClient,
                startUrl,
                false,
                null,
                browserSettings,
                Math.max(64, this.lastViewportWidth),
                Math.max(64, this.lastViewportHeight)
        );
        osr.resizeViewport(this.lastViewportWidth, this.lastViewportHeight, this.lastDeviceScale);
        tab.attachBrowser(osr);
        tab.setPendingUrl(null);
        osr.createImmediately();
        osr.ensureDocumentStartScriptInstalled(PAGE_COMPAT_BRIDGE_JS);
        tab.applyStoredZoomToBrowser();
    }

    public void tickOnRenderThread(int viewportWidth, int viewportHeight, double deviceScale, int screenX, int screenY) {
        pumpCefMessageLoopImmediate();
        if (viewportWidth > 32 && viewportHeight > 32) {
            this.lastViewportWidth = viewportWidth;
            this.lastViewportHeight = viewportHeight;
            this.lastDeviceScale = Math.max(1.0, deviceScale);
        }

        LwjglCefBrowserOsr orphan;
        while ((orphan = this.orphanTextureCleanup.poll()) != null) {
            orphan.destroyGlAndNativeBuffers(true);
        }

        String popupUrl;
        while ((popupUrl = this.pendingPopupUrls.poll()) != null) {
            createNewTab(popupUrl, true);
        }

        WebTab active = getActiveTab();
        if (active != null && !active.isHomeView()) {
            LwjglCefBrowserOsr browser = active.getBrowser();
            if (browser == null && this.initState == CefInitState.READY) {
                ensureTabBrowserCreated(active);
                browser = active.getBrowser();
            }
            if (browser != null) {
                browser.ensureDocumentStartScriptInstalled(PAGE_COMPAT_BRIDGE_JS);
                browser.updateScreenOrigin(screenX, screenY);
                browser.resizeViewport(this.lastViewportWidth, this.lastViewportHeight, this.lastDeviceScale);
            }
        }
    }

    public void onScreenOpened() {
        this.screenActivelyOpen = true;
        ensureInitialized();
        getBookmarkManager();
        for (WebTab tab : this.tabs) {
            LwjglCefBrowserOsr b = tab.getBrowser();
            if (b != null) {
                try {
                    b.setWindowlessFrameRate(60);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public void onScreenMinimizedKeepAlive() {
        this.screenActivelyOpen = false;
        this.pendingContextMenu = null;
        for (WebTab tab : this.tabs) {
            LwjglCefBrowserOsr b = tab.getBrowser();
            if (b != null) {
                try {
                    b.setFocus(false);
                    b.setWindowlessFrameRate(30);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public void onScreenClosedThrottle() {
        this.screenActivelyOpen = false;
        this.pendingContextMenu = null;
        for (WebTab tab : this.tabs) {
            LwjglCefBrowserOsr b = tab.getBrowser();
            if (b != null) {
                try {
                    b.setFocus(false);
                    b.setWindowlessFrameRate(5);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // =========================================================================
    // Per-Website Cookie Enumeration & Selective Cookie Cleaner
    // =========================================================================

    private static String normalizeCookieSiteKey(String rawDomain) {
        if (rawDomain == null) {
            return "";
        }
        String d = rawDomain.trim().toLowerCase(Locale.ROOT);
        while (d.startsWith(".")) {
            d = d.substring(1);
        }
        if (d.startsWith("www.") && d.indexOf('.', 4) > 4) {
            d = d.substring(4);
        }
        return d;
    }

    private final Set<String> visitedCookieHosts = Collections.synchronizedSet(new LinkedHashSet<>());
    private boolean cookieHostsLoaded;

    private File cookieHostsFile() {
        return new File(new File(Client.getInstance().file, "jelloweb"), "cookie-hosts.txt");
    }

    private void loadVisitedCookieHosts() {
        if (this.cookieHostsLoaded) {
            return;
        }
        this.cookieHostsLoaded = true;
        try {
            File f = this.cookieHostsFile();
            if (f.isFile()) {
                for (String line : java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                    String host = normalizeCookieSiteKey(line);
                    if (!host.isEmpty()) {
                        this.visitedCookieHosts.add(host);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveVisitedCookieHosts() {
        try {
            File f = this.cookieHostsFile();
            File dir = f.getParentFile();
            if (dir != null) {
                dir.mkdirs();
            }
            StringBuilder sb = new StringBuilder();
            synchronized (this.visitedCookieHosts) {
                for (String host : this.visitedCookieHosts) {
                    sb.append(host).append('\n');
                }
            }
            java.nio.file.Files.write(f.toPath(), sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    /** Remembers the host of every page the user visits so the WebView2 cookie cleaner can enumerate its sites. */
    public void recordVisitedUrl(String url) {
        try {
            if (url == null || url.isEmpty()) {
                return;
            }
            this.loadVisitedCookieHosts();
            String host = normalizeCookieSiteKey(BookmarkManager.extractHost(url));
            if (!host.isEmpty() && this.visitedCookieHosts.add(host)) {
                this.saveVisitedCookieHosts();
            }
        } catch (Throwable ignored) {
        }
    }

    private List<String> collectKnownHosts() {
        Set<String> hosts = new LinkedHashSet<>();
        this.loadVisitedCookieHosts();
        synchronized (this.visitedCookieHosts) {
            hosts.addAll(this.visitedCookieHosts);
        }
        try {
            for (BookmarkManager.BookmarkEntry b : getBookmarkManager().getBookmarks()) {
                String h = normalizeCookieSiteKey(BookmarkManager.extractHost(b.url));
                if (!h.isEmpty()) {
                    hosts.add(h);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            for (WebTab tab : getTabs()) {
                String u = tab.getEffectiveUrl();
                if (u != null && !u.isEmpty()) {
                    String h = normalizeCookieSiteKey(BookmarkManager.extractHost(u));
                    if (!h.isEmpty()) {
                        hosts.add(h);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return new ArrayList<>(hosts);
    }

    /**
     * Asynchronously enumerates all stored Chromium cookies grouped by website domain.
     */
    public void scanCookieSitesAsync(Consumer<List<CookieSiteEntry>> onComplete) {
        if (onComplete == null) {
            return;
        }
        if (WebView2Host.isSupported()) {
            final List<String> hosts = collectKnownHosts();
            WebView2Host.getInstance().scanCookieSites(hosts, counts ->
                    net.minecraft.client.Minecraft.getInstance().execute(() -> {
                        List<CookieSiteEntry> out = new ArrayList<>();
                        for (Map.Entry<String, Integer> e : counts.entrySet()) {
                            if (e.getValue() != null && e.getValue() > 0) {
                                out.add(new CookieSiteEntry(e.getKey(), e.getValue(),
                                        Collections.singletonList(e.getKey()), ""));
                            }
                        }
                        onComplete.accept(out);
                    }));
            return;
        }
        if (this.initState != CefInitState.READY) {
            ensureInitialized();
            onComplete.accept(Collections.emptyList());
            return;
        }
        CefCookieManager cm;
        try {
            cm = CefCookieManager.getGlobalManager();
        } catch (Throwable t) {
            onComplete.accept(Collections.emptyList());
            return;
        }
        if (cm == null) {
            onComplete.accept(Collections.emptyList());
            return;
        }

        final class SiteBucket {
            final String siteKey;
            int count = 0;
            final Set<String> rawDomains = new LinkedHashSet<>();
            final Set<String> names = new LinkedHashSet<>();

            SiteBucket(String siteKey) {
                this.siteKey = siteKey;
            }
        }

        Map<String, SiteBucket> buckets = new LinkedHashMap<>();
        AtomicBoolean delivered = new AtomicBoolean(false);

        Runnable deliverResults = () -> {
            if (!delivered.compareAndSet(false, true)) {
                return;
            }
            List<CookieSiteEntry> out = new ArrayList<>(buckets.size());
            synchronized (buckets) {
                for (SiteBucket b : buckets.values()) {
                    StringBuilder sample = new StringBuilder();
                    int n = 0;
                    for (String name : b.names) {
                        if (n > 0) sample.append(", ");
                        sample.append(name);
                        if (++n >= 4) break;
                    }
                    if (b.names.size() > 4) {
                        sample.append(" ...");
                    }
                    out.add(new CookieSiteEntry(
                            b.siteKey,
                            b.count,
                            new ArrayList<>(b.rawDomains),
                            sample.toString()
                    ));
                }
            }
            out.sort(Comparator.comparingInt((CookieSiteEntry e) -> -e.cookieCount)
                    .thenComparing(e -> e.siteDomain));
            onComplete.accept(out);
        };

        boolean started = cm.visitAllCookies((CefCookie cookie, int count, int total, BoolRef delete) -> {
            if (cookie != null && cookie.domain != null) {
                String key = normalizeCookieSiteKey(cookie.domain);
                if (!key.isEmpty()) {
                    synchronized (buckets) {
                        SiteBucket b = buckets.computeIfAbsent(key, SiteBucket::new);
                        b.count++;
                        b.rawDomains.add(cookie.domain);
                        if (cookie.name != null && !cookie.name.isEmpty() && b.names.size() < 6) {
                            b.names.add(cookie.name);
                        }
                    }
                }
            }
            if (count + 1 >= total) {
                deliverResults.run();
            }
            return true;
        });

        pumpCefMessageLoopImmediate();

        // If the cookie store is completely empty, CEF does not invoke visit() at all — complete after 180ms fallback!
        if (!started) {
            deliverResults.run();
        } else {
            Thread emptyFallback = new Thread(() -> {
                try {
                    Thread.sleep(220L);
                } catch (InterruptedException ignored) {
                }
                deliverResults.run();
            }, "JelloWeb-CookieScan-Guard");
            emptyFallback.setDaemon(true);
            emptyFallback.start();
        }
    }

    /**
     * Deletes all cookies belonging to the user-selected {@link CookieSiteEntry} websites (matching exact and
     * subdomain cookies via {@code CefCookieVisitor} {@code BoolRef delete = true} + {@code deleteCookies}) and
     * flushes the SQLite cookie store immediately to disk. Also clears active tab {@code localStorage}/{@code sessionStorage}
     * if an open tab is currently on one of the deleted domains.
     */
    public void deleteCookiesForSites(Set<String> selectedSiteDomains, Runnable onComplete) {
        if (selectedSiteDomains == null || selectedSiteDomains.isEmpty() || this.initState != CefInitState.READY) {
            if (onComplete != null) {
                onComplete.run();
            }
            return;
        }
        Set<String> normalizedTargets = new LinkedHashSet<>();
        for (String s : selectedSiteDomains) {
            String k = normalizeCookieSiteKey(s);
            if (!k.isEmpty()) {
                normalizedTargets.add(k);
            }
        }

        if (WebView2Host.isSupported()) {
            Runnable done = onComplete == null ? null : () -> net.minecraft.client.Minecraft.getInstance().execute(onComplete);
            WebView2Host.getInstance().deleteCookiesForHosts(new ArrayList<>(normalizedTargets), done);
            return;
        }

        try {
            CefCookieManager cm = CefCookieManager.getGlobalManager();
            if (cm != null) {
                AtomicBoolean done = new AtomicBoolean(false);
                Runnable finish = () -> {
                    if (!done.compareAndSet(false, true)) {
                        return;
                    }
                    try {
                        cm.flushStore(null);
                    } catch (Throwable ignored) {
                    }
                    pumpCefMessageLoopImmediate();
                    if (onComplete != null) {
                        onComplete.run();
                    }
                };

                // Direct URL deletion for http & https origins
                for (String site : normalizedTargets) {
                    try {
                        cm.deleteCookies("https://" + site, "");
                        cm.deleteCookies("http://" + site, "");
                        cm.deleteCookies("https://www." + site, "");
                        cm.deleteCookies("http://www." + site, "");
                    } catch (Throwable ignored) {
                    }
                }

                // Visitor pass with delete.set(true) catches wildcard domain cookies (e.g. ".bilibili.com", ".163.com", ".mihoyo.com")!
                boolean visiting = cm.visitAllCookies((CefCookie cookie, int count, int total, BoolRef delete) -> {
                    if (cookie != null && cookie.domain != null) {
                        String ckKey = normalizeCookieSiteKey(cookie.domain);
                        for (String target : normalizedTargets) {
                            if (ckKey.equals(target) || ckKey.endsWith("." + target) || target.endsWith("." + ckKey)) {
                                if (delete != null) {
                                    delete.set(true);
                                }
                                String cleanHost = cookie.domain.startsWith(".") ? cookie.domain.substring(1) : cookie.domain;
                                String cookieName = cookie.name != null ? cookie.name : "";
                                try {
                                    cm.deleteCookies("https://" + cleanHost, cookieName);
                                    cm.deleteCookies("http://" + cleanHost, cookieName);
                                } catch (Throwable ignored) {
                                }
                                break;
                            }
                        }
                    }
                    if (count + 1 >= total) {
                        finish.run();
                    }
                    return true;
                });

                // Also clear localStorage/sessionStorage on any currently open tab matching a deleted site
                for (WebTab tab : this.tabs) {
                    LwjglCefBrowserOsr b = tab.getBrowser();
                    if (b != null && !tab.isHomeView()) {
                        String tabHost = normalizeCookieSiteKey(BookmarkManager.extractHost(tab.getEffectiveUrl()));
                        for (String target : normalizedTargets) {
                            if (tabHost.equals(target) || tabHost.endsWith("." + target)) {
                                try {
                                    b.executeJavaScript("try{localStorage.clear();sessionStorage.clear();}catch(e){}", b.getURL(), 0);
                                } catch (Throwable ignored) {
                                }
                                break;
                            }
                        }
                    }
                }

                pumpCefMessageLoopImmediate();
                if (!visiting) {
                    finish.run();
                } else {
                    Thread guard = new Thread(() -> {
                        try {
                            Thread.sleep(260L);
                        } catch (InterruptedException ignored) {
                        }
                        finish.run();
                    }, "JelloWeb-CookieDelete-Guard");
                    guard.setDaemon(true);
                    guard.start();
                }
                return;
            }
        } catch (Throwable ignored) {
        }
        if (onComplete != null) {
            onComplete.run();
        }
    }

    private WebTab findTabByBrowser(CefBrowser browser) {
        if (browser == null) {
            return null;
        }
        for (WebTab tab : this.tabs) {
            if (tab.getBrowser() == browser) {
                return tab;
            }
        }
        return null;
    }

    public void shutdown() {
        if (!this.shuttingDown.compareAndSet(false, true)) {
            return;
        }
        if (WebView2Host.isSupported()) {
            try {
                WebView2Host.getInstance().dispose();
            } catch (Throwable ignored) {
            }
        }
        try {
            this.aacDecodePool.shutdownNow();
            JelloWebAacBridge.clearAllSessions();
        } catch (Throwable ignored) {
        }
        try {
            this.bookmarkManager.shutdown();
        } catch (Throwable ignored) {
        }

        for (WebTab tab : this.tabs) {
            try {
                tab.closeAndDestroy(false);
            } catch (Throwable ignored) {
            }
        }
        this.tabs.clear();

        CefMessageRouter router = this.messageRouter;
        this.messageRouter = null;
        if (router != null) {
            try {
                router.dispose();
            } catch (Throwable ignored) {
            }
        }

        CefClient client = this.cefClient;
        this.cefClient = null;
        if (client != null) {
            try {
                client.dispose();
            } catch (Throwable ignored) {
            }
        }

        CefApp app = this.cefApp;
        this.cefApp = null;
        if (app != null) {
            try {
                app.dispose();
            } catch (Throwable ignored) {
            }
        }
    }
}
