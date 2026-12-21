/*
 * Spowotify - an open music player framework.
 * Copyright (C) 2026 Spowotify contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spowotify and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spowotify is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 */

package com.music.spotui.lyrics;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import com.music.spotui.data.preferences.DownloadCacheKt;
import com.music.spotui.di.SpotifyWebPlayer;
import java.lang.ref.WeakReference;
import java.util.*;
import org.json.JSONObject;

/**
 * Closes the web player page while native playback does not need it and opens it again on demand.
 * Its check runs every 2 s while music plays or a page is open or asked for, and stops otherwise.
 */
public final class SpicyIdle {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static WeakReference<Activity> host=new WeakReference<Activity>(null);
    private static boolean started,waking;
    /** Whether {@link #TICK} is scheduled or running. Main thread only. */
    private static boolean ticking;
    private static boolean closed=true;
    private static final java.util.concurrent.atomic.AtomicInteger requests=new java.util.concurrent.atomic.AtomicInteger();
    private static final ArrayDeque<JSONObject> queue=new ArrayDeque<JSONObject>();
    private static long queueDeadline;
    private static long idleSince,wakeAt,availabilityAt;
    private static String availabilityKey="";
    private static boolean nextOnline;
    private static SpotifyWebPlayer player(){return SpotifyWebPlayer.INSTANCE;}
    public static void attach(){if(started)return;started=true;ticking=true;MAIN.postDelayed(TICK,2500);}
    public static void foreground(boolean visible){MAIN.removeCallbacks(TICK);if(started){ticking=true;MAIN.postDelayed(TICK,visible?1000:500);}}
    /**
     * Runs the check again after the play state or the track changed. The check stops itself
     * while nothing plays and no web player page is open or asked for (see {@link #keepChecking}),
     * so the playback service calls this from its play state and track collectors, and when the
     * player starts or is replaced.
     */
    public static void playbackChanged(){if(Looper.myLooper()!=Looper.getMainLooper()){MAIN.post(new Runnable(){public void run(){playbackChanged();}});return;}resume();}
    private static void resume(){if(!started||ticking)return;ticking=true;MAIN.post(TICK);}
    /**
     * Whether the check runs again in 2 s: while music plays (natively or in the web player), while
     * a web player page is open (it is closed here once idle), and while the page is asked for or
     * has a command pending (it is opened here). Otherwise there is nothing to do until
     * {@link #playbackChanged}, {@link #wake} or a visibility change runs it again.
     */
    static boolean keepChecking(boolean playing,boolean pageOpen,boolean demand){return playing||pageOpen||demand;}
    /**
     * Whether the listener asked for playback that has not reached the player yet: the play state
     * is set, or the song player is still resolving the stream. A start counts as playing, so the
     * check keeps running while the stream is resolved off the main thread. Replaced in tests.
     */
    static java.util.function.BooleanSupplier startRequested=new java.util.function.BooleanSupplier(){public boolean getAsBoolean(){
        try{
            com.music.spotui.di.SongPlayer songs=com.music.spotui.di.SongPlayer.INSTANCE;
            if(songs.getAwaitingStart())return true;
            com.music.spotui.di.CurrentSongState state=songs.currentState();
            return state!=null&&Boolean.TRUE.equals(state.getPlayingState().getValue());
        }catch(Throwable error){return false;}
    }};
    private static boolean needed()throws Exception{
        boolean playing=com.music.spotui.stream.PlaybackDownloadAuth.nativeIntent()||startRequested.getAsBoolean()||player().getOwnsPlayback()||player().getBrowserReportedPlaying();
        boolean pageOpen=!closed||waking||SpotifyWebPlayer.geckoSession!=null;
        boolean demand=requests.get()>0||!queue.isEmpty()||player().getPlaybackRequested()||player().getBrowserVisible()||SpotifyWebPlayer.browserShownForLogin||player().getResumeSeekPending()||player().getShuffleTransitionPending()||!idleCommand();
        return keepChecking(playing,pageOpen,demand);
    }
    public static boolean canWake(){Activity activity=host.get();return closed&&activity!=null&&!activity.isDestroyed();}
    public static boolean deferAttach(Activity activity){if((!closed&&!ResourceBrowser.deferSurface())||waking)return false;host=new WeakReference<Activity>(activity);player().setHostActivity(activity);return true;}
    public static void beginRequest(){requests.incrementAndGet();wake();}
    public static void endRequest(){requests.updateAndGet(new java.util.function.IntUnaryOperator(){public int applyAsInt(int value){return Math.max(0,value-1);}});}
    public static boolean queue(JSONObject command){if(Looper.myLooper()!=Looper.getMainLooper()||(!canWake()&&closed)||queue.size()>=64)return false;queue.add(command);beginRequest();queueDeadline=SystemClock.uptimeMillis()+20000;MAIN.removeCallbacks(QUEUE);MAIN.post(QUEUE);return true;}
    private static final Runnable QUEUE=new Runnable(){public void run(){try{Object port=SpotifyWebPlayer.bridgePort;if(port!=null&&player().getPageReady()){while(!queue.isEmpty()){JSONObject command=queue.remove();try{port.getClass().getMethod("postMessage",JSONObject.class).invoke(port,command);}finally{endRequest();}}return;}}catch(Throwable error){Log.w("SpicyMemory","Queued browser action failed: "+error.getClass().getSimpleName());}if(SystemClock.uptimeMillis()>=queueDeadline){while(!queue.isEmpty()){queue.remove();endRequest();}Log.w("SpicyMemory","Queued browser action timed out");return;}MAIN.postDelayed(this,250);}};
    public static void wakeForCommand(Object command){if(!(command instanceof JSONObject))return;String type=((JSONObject)command).optString("type");if(type.isEmpty()||type.equals("pause")||type.equals("mute")||type.equals("release")||type.equals("setCrossfadeDuration"))return;wake();}
    public static void wake(){if(Looper.myLooper()!=Looper.getMainLooper()){MAIN.post(new Runnable(){public void run(){wake();}});return;}resume();idleSince=0;wakeAt=SystemClock.uptimeMillis();if(!closed||waking)return;Activity activity=host.get();if(activity==null||activity.isDestroyed())return;waking=true;closed=false;try{player().clearBrowserParked();player().attach(activity);Log.i("SpicyMemory","Firefox content recreated before online playback or browser demand");}catch(Throwable error){closed=true;Log.w("SpicyMemory","Firefox content reopen failed",error);}finally{waking=false;}}
    private static boolean idleCommand()throws Exception{Object command=player().getPendingRouteCommand();if(command==null)return true;if(!(command instanceof JSONObject))return false;String type=((JSONObject)command).optString("type");return type.equals("release")||type.equals("pause")||type.equals("mute")||type.equals("setCrossfadeDuration");}
    private static boolean nativeTrack(){String source=SpicyData.currentSource();return "Downloaded".equals(source)||"Direct".equals(source)||"Spotify".equals(source);}
    private static boolean eligible()throws Exception{return requests.get()==0&&nativeTrack()&&!player().getBrowserVisible()&&!SpotifyWebPlayer.browserShownForLogin&&!player().getOwnsPlayback()&&!player().getPlaybackRequested()&&!player().getBrowserReportedPlaying()&&!player().getResumeSeekPending()&&!player().getShuffleTransitionPending()&&idleCommand();}
    private static String nextId()throws Exception{
        Object prepared=player().getPreparedTransitionKey();String selected=SpicyData.id(prepared==null?"":String.valueOf(prepared).replaceFirst("^track:",""));if(!selected.isEmpty())return selected;
        Object queue=SpicyData.call(SpicyData.call(SpicyData.state(),"getQueue"),"getValue"),index=SpicyData.call(SpicyData.call(SpicyData.state(),"getSongIndex"),"getValue");
        if(!(queue instanceof List)||!(index instanceof Number)||((List<?>)queue).isEmpty())return "";
        List<?> songs=(List<?>)queue;int position=((Number)index).intValue()+1;if(position>=songs.size())position=0;return position>=0?SpicyData.songId(songs.get(position)):"";
    }
    private static boolean streamHolds(String id){return com.music.spotui.stream.ProviderBridge.current().streamHolds(id);}
    private static boolean prepareSoon()throws Exception{
        if(!Boolean.TRUE.equals(SpicyData.call(SpicyData.player(),"isPlaying")))return false;long duration=SpicyData.position("getDuration"),position=SpicyData.position("getCurrentPosition");if(duration<=0||duration-position>45000)return false;
        Context playbackContext=host.get();if(playbackContext==null)playbackContext=player().getHostActivity();
        if(playbackContext!=null&&playbackContext.getSharedPreferences("spotify_protected",0).getBoolean("enabled",true))return false;
        String next=nextId();boolean shuffle=Boolean.TRUE.equals(SpicyData.call(SpicyData.call(SpicyData.state(),"getShuffleMutableState"),"getValue"));
        if(next.isEmpty())return shuffle;
        String key=SpicyData.currentId()+":"+next;long now=SystemClock.uptimeMillis();
        if(!key.equals(availabilityKey)||now-availabilityAt>5000){availabilityKey=key;availabilityAt=now;Context context=host.get();if(context==null){Activity activity=player().getHostActivity();if(activity!=null){host=new WeakReference<Activity>(activity);context=activity;}}Object song=null;Object queue=SpicyData.call(SpicyData.call(SpicyData.state(),"getQueue"),"getValue");if(queue instanceof List)for(Object item:(List<?>)queue)if(next.equals(SpicyData.songId(item))){song=item;break;}String local=song==null?next:SpicyData.string(song,"getId");boolean saved=context!=null&&((song instanceof com.music.spotui.data.entity.SongsModel&&DownloadCacheKt.isDownloaded(context,(com.music.spotui.data.entity.SongsModel)song))||DownloadCacheKt.isDownloaded(context,local));nextOnline=context==null||(!saved&&!DownloadCacheKt.hasSpotifyCachedTrack(context,local)&&!streamHolds(local));}
        return nextOnline;
    }
    private static void sleep()throws Exception{
        Object session=SpotifyWebPlayer.geckoSession;Activity activity=player().getHostActivity();if(session==null||activity==null)return;host=new WeakReference<Activity>(activity);
        player().parkDocument("Downloaded playback releases Firefox content");
        Object port=SpotifyWebPlayer.bridgePort;player().releaseBridgeStateForIdle(idleCommand());player().setHostActivity(activity);SpotifyWebPlayer.geckoSession=null;closed=true;
        if(port!=null)try{port.getClass().getMethod("disconnect").invoke(port);}catch(Throwable ignored){}
        session.getClass().getMethod("close").invoke(session);
        Log.i("SpicyMemory","Native playback closed unused browser page and surface; browser demand can reopen it");
    }
    private static final Runnable TICK=new Runnable(){public void run(){try{com.music.spotui.stream.PlaybackDownloadAuth.active();BackgroundMemory.track(SpicyData.currentId());ResourceBrowser.tick();if(!nativeTrack()){idleSince=0;if(closed&&(player().getPlaybackRequested()||player().getBrowserVisible()||SpotifyWebPlayer.browserShownForLogin))wake();}else if("Downloaded".equals(SpicyData.currentSource())&&prepareSoon()){if(closed){String next=nextId();wake();if(!next.isEmpty())player().prepareNext("track",next,false);}idleSince=0;}else if(!eligible()){idleSince=0;}else if(!closed){long now=SystemClock.uptimeMillis();if(idleSince==0)idleSince=now;if(now-idleSince>=6000&&now-wakeAt>=12000)sleep();}}catch(Throwable error){idleSince=0;Log.w("SpicyMemory","Firefox idle check unavailable: "+error.getClass().getSimpleName());}boolean again;try{again=needed();}catch(Throwable error){again=true;}if(again)MAIN.postDelayed(this,2000);else ticking=false;}};
}
