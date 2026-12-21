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

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Log;
import com.music.spotui.LookupLog;
import com.music.spotui.data.api.LyricsApi;
import com.music.spotui.data.entity.LyricLine;
import com.music.spotui.data.entity.Lyrics;
import com.music.spotui.di.SongPlayer;
import com.music.spotui.stream.LyricsProviders;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Framework component for spicy data. */
public final class SpicyData {
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(2,2,15,TimeUnit.SECONDS,new ArrayBlockingQueue<Runnable>(24));
    static {WORK.allowCoreThreadTimeOut(true);}
    /**
     * The one lookup running for each lyrics cache key, with the callbacks waiting for it. A key
     * never has two lookups running at once: a request that must not join the running one waits
     * for the lookup queued after it ({@link Lookup#next}). Guarded by itself.
     */
    private static final Map<String, Lookup> PENDING = new HashMap<String, Lookup>();
    private static final Map<String, Long> MISSES = new HashMap<String, Long>();
    /** When Try again was last used, on the {@link #stamp} clock; lyrics looked up before it are looked up again. */
    private static volatile long forceAfter;
    /** The last value of {@link #stamp}. Guarded by {@code SpicyData.class}. */
    private static long lastStamp;
    /** Whether the file left by an earlier build (extension lyrics misses) has been removed. */
    private static volatile boolean oldMissesRemoved;
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    /**
     * Lyrics kept in memory: the playing song and the few around it. A parsed lyric file takes
     * several times its text size in memory, and measuring each entry meant writing it out as text
     * again, so the cache counts entries instead; older entries are read back from the files
     * written below when they are asked for again.
     */
    private static final android.util.LruCache<String,JSONObject> MEMORY=new android.util.LruCache<String,JSONObject>(4);
    private static final Map<Class<?>,Map<String,java.lang.reflect.Method>> METHODS=new HashMap<Class<?>,Map<String,java.lang.reflect.Method>>();
    private static java.lang.reflect.Field playerField,stateField,requestField,sourceField;
    private static java.lang.reflect.Field verifiedClockField;
    private static java.lang.reflect.Method verifiedSnapshotMethod;
    public static void trim(){MEMORY.evictAll();}

    /** Receives lyrics, source status, and cache information. */
    public interface Callback {
        void done(JSONObject data, String status, boolean cached);
        /**
         * Like {@link #done(JSONObject, String, boolean)}, with {@code incomplete} true when a
         * lyrics extension was left out of the lookup that produced this answer (see
         * {@link #pluginStep}), so a lyrics view in front can look once more.
         */
        default void done(JSONObject data, String status, boolean cached, boolean incomplete) { done(data, status, cached); }
        /**
         * Saved lyrics shown while a lookup is still running. The lookup's own answer follows
         * through {@code done} when the lyrics changed, and always when these were incomplete.
         */
        default void preview(JSONObject data, boolean incomplete) { done(data, "", true, incomplete); }
    }

    /** Whether stored lyrics were found while a lyrics extension was left out (marked {@code pluginPending}). */
    static boolean incomplete(JSONObject data){return data!=null&&data.optBoolean("pluginPending");}

    /** A clock in milliseconds that never returns the same value twice, so Try again and the start of a lookup are always ordered. */
    static synchronized long stamp(){lastStamp=Math.max(System.currentTimeMillis(),lastStamp+1);return lastStamp;}

    public static Object call(Object target, String name) {
        if (target == null) return null;
        java.lang.reflect.Method method;
        try {
            synchronized (METHODS) {
                Map<String, java.lang.reflect.Method> methods = METHODS.get(target.getClass());
                if (methods == null) { methods = new HashMap<String, java.lang.reflect.Method>(); METHODS.put(target.getClass(), methods); }
                method = methods.get(name);
                if (method == null) { method = target.getClass().getMethod(name); method.setAccessible(true); methods.put(name, method); }
            }
        } catch (NoSuchMethodException missing) {
            LookupLog.missingMethod(target.getClass(), name, 0);
            return null;
        } catch (Throwable error) {
            return null;
        }
        try { return method.invoke(target); } catch (Throwable error) { return null; }
    }
    public static String string(Object target, String name) {
        Object value = call(target, name);
        return value == null ? "" : String.valueOf(value);
    }
    public static Object player() {
        try {
            if (playerField == null) playerField = Class.forName("com.music.spotui.di.SongPlayer").getField("INSTANCE");
            return playerField.get(null);
        } catch (ClassNotFoundException error) {
            LookupLog.missingClass("com.music.spotui.di.SongPlayer");
            return null;
        } catch (NoSuchFieldException error) {
            LookupLog.missing("field com.music.spotui.di.SongPlayer#INSTANCE");
            return null;
        } catch (Throwable error) { return null; }
    }
    public static Object state() {
        try {
            if (stateField == null) { stateField = Class.forName("com.music.spotui.di.SongPlayer").getDeclaredField("boundState"); stateField.setAccessible(true); }
            return stateField.get(null);
        } catch (ClassNotFoundException error) {
            LookupLog.missingClass("com.music.spotui.di.SongPlayer");
            return null;
        } catch (NoSuchFieldException error) {
            LookupLog.missing("field com.music.spotui.di.SongPlayer#boundState");
            return null;
        } catch (Throwable error) { return null; }
    }
    public static String stateValue(String method) { return string(call(state(), method), "getValue"); }
    public static long position(String method) {
        Object value = call(player(), method);
        return value instanceof Number ? Math.max(0L, ((Number)value).longValue()) : 0L;
    }
    public static long playbackPosition(){
        if(Boolean.TRUE.equals(call(player(),"webPlaybackActive")))try{
            long precise=SpicyStreamClock.position();if(precise>=0)return precise;
            if(verifiedClockField==null){verifiedClockField=Class.forName("com.music.spotui.di.SpotifyWebPlayer").getDeclaredField("verifiedProgressClock");verifiedClockField.setAccessible(true);}
            Object clock=verifiedClockField.get(null);if(clock!=null){if(verifiedSnapshotMethod==null)verifiedSnapshotMethod=clock.getClass().getMethod("snapshot",long.class);Object snapshot=verifiedSnapshotMethod.invoke(clock,android.os.SystemClock.elapsedRealtime());Object value=call(snapshot,"getPositionMs");if(value instanceof Number)return Math.max(0L,((Number)value).longValue());}
        }catch(ClassNotFoundException missing){LookupLog.missingClass("com.music.spotui.di.SpotifyWebPlayer");}
        catch(NoSuchFieldException missing){LookupLog.missing("field com.music.spotui.di.SpotifyWebPlayer#verifiedProgressClock");}
        catch(NoSuchMethodException missing){LookupLog.missing("method "+missing.getMessage());}
        catch(Throwable ignored){}
        return position("getCurrentPosition");
    }
    public static String id(String value) {
        return SpicyCatalog.trackId(value);
    }
    public static String currentId() {
        try {
            if(requestField==null){requestField=Class.forName("com.music.spotui.di.SongPlayer").getDeclaredField("currentRequest");requestField.setAccessible(true);}String result=id(String.valueOf(requestField.get(null)));
            if (!result.isEmpty()) return result;
        } catch (ClassNotFoundException missing) { LookupLog.missingClass("com.music.spotui.di.SongPlayer"); }
        catch (NoSuchFieldException missing) { LookupLog.missing("field com.music.spotui.di.SongPlayer#currentRequest"); }
        catch (Throwable ignored) {}
        Object queue = call(call(state(), "getQueue"), "getValue");
        Object index = call(call(state(), "getSongIndex"), "getValue");
        if (queue instanceof List && index instanceof Number) {
            int i = ((Number)index).intValue();
            if (i >= 0 && i < ((List)queue).size()) return songId(((List)queue).get(i));
        }
        return "";
    }
    public static String currentSource(){
        try{
            if(sourceField==null){sourceField=Class.forName("com.music.spotui.di.SongPlayer").getDeclaredField("currentSource");sourceField.setAccessible(true);}Object value=sourceField.get(null);return value==null?"":String.valueOf(value);
        }catch(ClassNotFoundException missing){LookupLog.missingClass("com.music.spotui.di.SongPlayer");return "";}
        catch(NoSuchFieldException missing){LookupLog.missing("field com.music.spotui.di.SongPlayer#currentSource");return "";}
        catch(Throwable ignored){return "";}
    }
    private static Object selectedSong(){Object queue=call(call(state(),"getQueue"),"getValue"),index=call(call(state(),"getSongIndex"),"getValue");if(queue instanceof List&&index instanceof Number){int position=((Number)index).intValue();if(position>=0&&position<((List)queue).size())return ((List)queue).get(position);}return null;}
    private static String metadata(String value){return value==null?"":value.trim().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);}
    public static boolean displayedReady(String title,String artist){Object song=selectedSong();if(song!=null)return metadata(title).equals(metadata(string(song,"getTitle")))&&metadata(artist).equals(metadata(string(song,"getSinger")));try{if(requestField==null)currentId();String request=String.valueOf(requestField.get(null));int separator=request.indexOf('|');return separator<0||metadata(request.substring(separator+1)).equals(metadata(title+" "+artist));}catch(Throwable ignored){return true;}}
    public static String displayedId(String title,String artist){if(!displayedReady(title,artist))return "";Object song=selectedSong();return song==null?currentId():songId(song);}
    public static long displayedDuration(String title,String artist){if(!displayedReady(title,artist))return 0;Object song=selectedSong();if(song!=null)try{return Math.max(0,Long.parseLong(string(song,"getDurationMs")));}catch(Throwable ignored){}return 0;}
    public static String songId(Object song) {
        for (String field : new String[]{"getSpotifyTrackId", "getId", "getUrl"}) {
            String result = id(string(song, field));
            if (!result.isEmpty()) return result;
        }
        return "";
    }
    public static void prefetch(Object context, Object song) {
        if (!(context instanceof Context) || song == null) return;
        long duration = 0;
        try { duration = Long.parseLong(string(song, "getDurationMs")); } catch (Throwable ignored) {}
        request((Context)context, songId(song), string(song,"getTitle"), string(song,"getSinger"), string(song,"getAlbum"), duration, string(song,"getUrl"), null);
    }
    /**
     * Looks up the lyrics of a song being saved and waits up to 35 s for them, so they can be
     * written into the file. Saving is something the listener asked for, so this lookup may start
     * a lyrics extension's process even while the app is hidden. It waits for the lookup's own
     * answer, or for a saved copy that no extension was left out of.
     */
    public static void awaitDownload(Object context, Object song) {
        if (!(context instanceof Context) || song == null || Looper.myLooper() == Looper.getMainLooper()) { prefetch(context,song); return; }
        final CountDownLatch complete=new CountDownLatch(1);
        request((Context)context,songId(song),string(song,"getTitle"),string(song,"getSinger"),string(song,"getAlbum"),0,string(song,"getUrl"),true,new Callback(){
            public void done(JSONObject data,String status,boolean cached){complete.countDown();}
            public void preview(JSONObject data,boolean incomplete){if(!incomplete)complete.countDown();}
        });
        try { complete.await(35,TimeUnit.SECONDS); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    private static String key(String id, String title, String artist, String album, long duration) {
        if (!id.isEmpty()) return id;
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest((title + "|" + artist + "|" + album + "|" + duration / 1000).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder("meta-");
            for (byte b : bytes) out.append(String.format(Locale.ROOT,"%02x", b));
            return out.toString();
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }
    /**
     * One lookup of a lyrics cache key and the callbacks that wait for it. {@link #answered} holds
     * the callbacks that already hold this lookup's starting lyrics as a complete saved copy, so
     * an unchanged end does not answer them twice. Every other callback, including one that saw
     * only an incomplete copy, is answered at the end.
     */
    static final class Lookup{
        final Request request;
        final List<Callback> waiters=new ArrayList<Callback>();
        final Set<Callback> answered=Collections.newSetFromMap(new IdentityHashMap<Callback,Boolean>());
        /** When the lookup started, on the {@link #stamp} clock; {@link Long#MAX_VALUE} while it waits to start. Guarded by {@link #PENDING}. */
        long startedAt=Long.MAX_VALUE;
        /** Whether a request for a saved file waits for this lookup, so extensions may be started (read at the extension step). Guarded by {@link #PENDING}. */
        boolean saving;
        /** Whether the extension step has begun without permission to start extensions. Guarded by {@link #PENDING}. */
        boolean withoutStarting;
        /** The lookup that runs after this one, for requests this one cannot answer. Guarded by {@link #PENDING}. */
        Lookup next;
        Lookup(Request request){this.request=request;}
        /** Adds a waiting callback. Holds {@link #PENDING}. */
        void add(Callback callback,boolean saving){if(saving)this.saving=true;if(callback!=null)waiters.add(callback);}
        /** The callbacks to answer when the lookup ends: all of them when the lyrics changed, else those not answered yet. */
        List<Callback> toAnswer(boolean changed){synchronized(PENDING){List<Callback> out=new ArrayList<Callback>();for(Callback listener:waiters)if(changed||!answered.contains(listener))out.add(listener);return out;}}
    }
    /** What one request asked for. A lookup queued after another of the same key uses the request that queued it. */
    static final class Request{
        final Context context;final String spotifyId,title,artist,album,songUrl,key;final long duration,lookupDuration;
        Request(Context context,String spotifyId,String title,String artist,String album,long duration,long lookupDuration,String songUrl,String key){this.context=context;this.spotifyId=spotifyId;this.title=title;this.artist=artist;this.album=album;this.duration=duration;this.lookupDuration=lookupDuration;this.songUrl=songUrl;this.key=key;}
    }
    /**
     * Adds [callback] to the lookup of [request]'s key and returns a new lookup the caller must
     * start, or null when the callback waits for one that is running or queued. A request joins
     * the running lookup unless that lookup started before Try again, or its extension step began
     * without starting extensions while this request may start them (a saved file, or the app in
     * front); then it waits for the lookup queued after it, which starts when the running one
     * ends. So one key never has two lookups running at once. {@code previewed} is true when the
     * callback was given the current lyrics as a complete saved copy; that counts as an answer
     * only from the running lookup, which started from those lyrics. A queued lookup starts from
     * whatever the running one leaves, which the callback has not seen.
     */
    static Lookup join(Request request,Callback callback,boolean previewed,boolean saving){
        boolean front=sources.front();
        synchronized(PENDING){
            Lookup running=PENDING.get(request.key);
            if(running==null){Lookup lookup=new Lookup(request);lookup.add(callback,saving);if(previewed&&callback!=null)lookup.answered.add(callback);PENDING.put(request.key,lookup);return lookup;}
            Lookup target=running;
            while(target.startedAt<forceAfter||target.withoutStarting&&(saving||front)){if(target.next==null)target.next=new Lookup(request);target=target.next;}
            target.add(callback,saving);
            if(previewed&&callback!=null&&target==running)running.answered.add(callback);
            return null;
        }
    }
    /**
     * Ends [lookup]: removes it, puts the lookup queued after it in its place, and returns the
     * callbacks to answer (see {@link Lookup#toAnswer}). The caller starts {@link Lookup#next}.
     */
    static List<Callback> finish(Lookup lookup,boolean changed){
        synchronized(PENDING){
            if(PENDING.get(lookup.request.key)==lookup){if(lookup.next!=null)PENDING.put(lookup.request.key,lookup.next);else PENDING.remove(lookup.request.key);}
            return lookup.toAnswer(changed);
        }
    }
    public static void request(Context raw, final String track, final String title, final String artist, final String album, final long duration, Callback callback) {
        request(raw,track,title,artist,album,duration,selectedUrl(track,title,artist),callback);
    }
    /**
     * The address of the selected song when it is the requested one, else an empty string; read
     * when the request is made, so a lookup that starts later does not take another song's file.
     */
    private static String selectedUrl(String track,String title,String artist){
        try{
            Object song=selectedSong();if(song==null)return "";
            String id=id(track==null?"":track);
            boolean same=!id.isEmpty()?id.equals(songId(song)):metadata(title).equals(metadata(string(song,"getTitle")))&&metadata(artist).equals(metadata(string(song,"getSinger")));
            return same?string(song,"getUrl"):"";
        }catch(Throwable ignored){return "";}
    }
    /**
     * Whether stored lyrics should be looked up again now because a lookup left a lyrics extension
     * out: true when the app is in front, or for a saved file ({@code saving}), so the lookup can
     * ask every extension. While the app is hidden the marker stays and does not make a lookup due.
     */
    private static boolean extensionsLeftOut(JSONObject data,boolean saving){return incomplete(data)&&(saving||sources.front());}
    private static void request(Context raw, final String track, final String title, final String artist, final String album, final long duration, final String songUrl, Callback callback) {
        request(raw,track,title,artist,album,duration,songUrl,false,callback);
    }
    private static void request(Context raw, final String track, final String title, final String artist, final String album, final long duration, final String songUrl, final boolean saving, Callback callback) {
        final Context context=raw.getApplicationContext();
        final String spotifyId = id(track);
        // A song without a catalog id is keyed by its metadata. When it is the selected song, its
        // album and length are used whoever asks, so the lyrics view, the widget (which knows no
        // album) and the lock screen share one key and one lookup.
        String keyAlbum=album==null?"":album;long keyDuration=duration;
        if(spotifyId.isEmpty()){
            Object song=sources.selectedSong();
            if(song!=null&&metadata(title).equals(metadata(string(song,"getTitle")))&&metadata(artist).equals(metadata(string(song,"getSinger")))){
                keyAlbum=string(song,"getAlbum");
                try{long length=Long.parseLong(string(song,"getDurationMs"));if(length>0)keyDuration=length;}catch(Throwable ignored){}
            }
        }
        final String key=key(spotifyId,title,artist,keyAlbum,keyDuration);
        // The catalog length can be missing; the player's length of the same track is then the
        // only way to tell the versions of a song apart in name-based lookups.
        final long lookupDuration=keyDuration>0?keyDuration:liveDuration(spotifyId);
        if(title.trim().isEmpty()){deliver(callback,null,"Choose a track to see its lyrics",false,false);return;}
        JSONObject memory=remembered(key);
        if(memory!=null&&!SpicyCatalog.needsLookup(memory,System.currentTimeMillis(),forceAfter)&&!extensionsLeftOut(memory,saving)){deliver(callback,memory,"",true,incomplete(memory));return;}
        if(memory!=null)preview(callback,memory);
        Lookup lookup=join(new Request(context,spotifyId,title,artist,keyAlbum,keyDuration,lookupDuration,songUrl,key),callback,memory!=null&&!incomplete(memory),saving);
        if(lookup!=null)start(lookup);
    }
    /** The lyrics of [key] kept in memory, unless they have expired. */
    static JSONObject remembered(String key){JSONObject data=MEMORY.get(key);return SpicyCatalog.expired(data,System.currentTimeMillis())?null:data;}
    /** Starts [lookup] on the lookup workers; when they are full, every one of its callbacks is told to try again. */
    private static void start(final Lookup lookup){
        synchronized(PENDING){lookup.startedAt=stamp();}
        try{WORK.execute(new Runnable(){public void run(){SpicyData.run(lookup);}});}
        catch(RejectedExecutionException busy){
            List<Callback> listeners=finish(lookup,true);
            for(Callback listener:listeners)deliver(listener,null,"Lyrics are busy. Tap Retry in a moment.",false,false);
            Lookup next;synchronized(PENDING){next=lookup.next;}
            if(next!=null)start(next);
        }
    }
    /**
     * One lookup: the saved file and local lyrics first (shown at once), then the sources in
     * order while the lyrics found so far can be improved. Every waiting callback is answered at
     * the end, and the lookup queued after this one is started.
     */
    private static void run(final Lookup lookup){
        final Request request=lookup.request;final Context context=request.context;final String key=request.key,spotifyId=request.spotifyId,title=request.title,artist=request.artist,album=request.album;final long lookupDuration=request.lookupDuration;
        final JSONObject memory=remembered(key);
        JSONObject data=memory;boolean cached=data!=null,updated=false,omitted=false;
        String status="";
        JSONObject before=null;
        // Lyrics the listener imported for this track win over every source; they are read here,
        // on the lookup worker, not on the thread that asked.
        JSONObject imported=null;
        try{if(!spotifyId.isEmpty())imported=sources.imported(context,spotifyId);}catch(Throwable error){Log.w("SpicyLyrics","Imported lyrics skipped: "+error.getClass().getSimpleName());}
        if(imported!=null){
            List<Callback> listeners=finish(lookup,true);
            for(Callback listener:listeners)deliver(listener,imported,"",true,false);
            Lookup next;synchronized(PENDING){next=lookup.next;}
            if(next!=null)start(next);
            return;
        }
        try{
            removeOldMisses(context);
            File directory=new File(context.getFilesDir(),"spicy-lyrics");if(!directory.exists()&&!directory.mkdirs())throw new IOException("Storage unavailable");
            AtomicFile file=new AtomicFile(new File(directory,key+".json"));
            if(data==null)try{
                JSONObject saved=new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8));
                JSONObject original=saved.optJSONObject("original");if(original!=null){JSONObject body=original.optJSONObject("Body");if(body!=null&&saved.optJSONObject("attribution")==null)saved.put("attribution",body.has("TTMLUploadMetadata")?body.opt("TTMLUploadMetadata"):body.opt("UploadAttribution"));saved.remove("original");}
                if(SpicyCatalog.expired(saved,System.currentTimeMillis()))file.delete();
                else if(saved.optInt("schema")>=1&&saved.optInt("schema")<=2&&key.equals(saved.optString("key"))&&SpicyCatalog.quality(saved)>0){String savedTrack=saved.optString("trackId");if(savedTrack.isEmpty()||savedTrack.equals(spotifyId)){data=saved;cached=true;}}
            }catch(Throwable ignored){}
            // The lyrics this lookup started from, so local lyrics chosen below count as an improvement.
            before=data;
            JSONObject local=SpicyCatalog.local(context,spotifyId);
            if(local==null){
                String lrcText=com.music.spotui.local.LocalLibraryStore.readSiblingLrc(request.songUrl);
                if(lrcText!=null&&!lrcText.trim().isEmpty()){
                    local=TtmlLyrics.parseLrc(lrcText,"Local LRC");
                }
            }
            if(local!=null&&(SpicyCatalog.quality(local)>SpicyCatalog.quality(data)||SpicyCatalog.quality(local)==SpicyCatalog.quality(data)&&data.optInt("providerVersion")<SpicyCatalog.LOOKUP_VERSION)){data=local;cached=true;updated=true;Log.i("SpicyLyrics","Imported desktop sync "+key+" mode="+data.optString("mode"));}
            if(data!=null&&data!=memory){
                // The saved copy is shown at once. Only a complete copy counts as an answer; a
                // callback that saw an incomplete one still gets the lookup's own answer.
                JSONObject preview=new JSONObject(data.toString());MEMORY.put(key,preview);boolean complete=!incomplete(preview);
                List<Callback> listeners;synchronized(PENDING){listeners=new ArrayList<Callback>();for(Callback listener:lookup.waiters)if(!lookup.answered.contains(listener)){listeners.add(listener);if(complete)lookup.answered.add(listener);}}
                for(Callback listener:listeners)preview(listener,preview);
            }
            boolean online=sources.online(context);
            long now=stamp();
            // Lyrics found while an extension was left out are looked up once more in front, or
            // for a saved file; the marker itself decides how good lyrics must be to skip them.
            boolean marked=incomplete(data);
            boolean saving;synchronized(PENDING){saving=lookup.saving;}
            boolean due=SpicyCatalog.needsLookup(data,now,forceAfter)||extensionsLeftOut(data,saving);
            boolean reached=false;
            if(due&&online){
                // A miss recorded by a lookup that started before Try again does not hold this one back.
                Long miss;synchronized(MISSES){miss=MISSES.get(key);}
                if(miss==null||now-miss>60000L||miss<forceAfter){
                    String clientKey = spotifyId.isEmpty() ? "" : sources.clientKey(context);
                    long catalogRetryAt = 0;
                    JSONObject candidate;
                    if (!clientKey.isEmpty()) {
                        long retryAt = SpicyCatalog.retryAt();
                        if (now < retryAt) {
                            catalogRetryAt = retryAt;
                        } else {
                            try {
                                candidate = sources.catalog(spotifyId, clientKey);
                                if (candidate != null && SpicyCatalog.quality(candidate) >= SpicyCatalog.quality(data)) {
                                    data = candidate;
                                    cached = false;
                                    updated = true;
                                }
                            } catch (Exception error) {
                                catalogRetryAt = System.currentTimeMillis() + SpicyCatalog.RETRY_DELAY_MS;
                                status = error instanceof SpicyCatalog.HttpError ? error.getMessage()
                                        : "Spicy Lyrics lookup failed: " + error.getClass().getSimpleName();
                                Log.w("SpicyLyrics", status);
                            }
                        }
                    }
                    if(!spotifyId.isEmpty()&&SpicyCatalog.quality(data)<300){
                        try{
                            candidate=sources.providers(spotifyId,title,artist,album,lookupDuration);
                            if(LyricsProviders.better(candidate,data)){data=candidate;cached=false;updated=true;}
                        }catch(Exception error){Log.w("SpicyLyrics","Public lyrics lookup failed: "+error.getClass().getSimpleName());}
                    }
                    // The extensions are asked when the lyrics found so far have no line timing,
                    // or, for lyrics found while one was left out, no word timing.
                    PluginStep extensions=pluginStep(key,spotifyId,title,artist,album,lookupDuration,data,marked?300:200,lookup);
                    reached=true;
                    if(extensions.updated){data=extensions.data;cached=false;updated=true;}
                    omitted=extensions.omitted;
                    if(!spotifyId.isEmpty()&&SpicyCatalog.quality(data)<300&&(SpicyCatalog.quality(data)<200||!LyricsProviders.exact(data))){
                        try{
                            candidate=sources.spotify(context,spotifyId);
                            if(LyricsProviders.better(candidate,data)){data=candidate;cached=false;updated=true;}
                        }catch(Exception error){Log.w("SpicyLyrics","Spotify lookup failed: "+error.getClass().getSimpleName());}
                    }
                    if(SpicyCatalog.quality(data)<200){
                        try{candidate=sources.lrclib(title,artist,album,lookupDuration);}
                        catch(Exception error){candidate=null;Log.w("SpicyLyrics","LRCLIB lookup failed: "+error.getClass().getSimpleName());}
                        if(candidate!=null&&(data==null||LyricsProviders.better(candidate,data))){data=candidate;cached=false;updated=true;}
                    }
                    if (data != null) {
                        long lookupAfter = catalogRetryAt == 0 ? SpicyCatalog.lookupAfter(data, now) : catalogRetryAt;
                        data.put("providerVersion", SpicyCatalog.LOOKUP_VERSION)
                                .put("lookupAt", now).put("lookupAfter", lookupAfter);
                    }
                    // A lookup that left an extension out does not hold the track back afterwards.
                    // The miss carries the lookup's start, the time Try again is compared with in join().
                    else if(!omitted){long started;synchronized(PENDING){started=lookup.startedAt;}synchronized(MISSES){if(MISSES.size()>=128)MISSES.clear();MISSES.put(key,started);}}
                }
            }else if(data==null&&!online)status="These lyrics haven’t been saved yet. Connect once to download them.";
            // Only a lookup that reached the extension step changes the marker: it is kept while an
            // extension is left out and removed once word timing won or every extension was asked.
            if(reached&&data!=null){if(omitted){if(!marked)updated=true;data.put("pluginPending",true);}else if(data.remove("pluginPending")!=null)updated=true;}
            if(data!=null&&online&&!spotifyId.isEmpty()&&timingDue(data,now)){
                JSONObject checked=checkTiming(context,spotifyId,data,now);
                if(checked!=null){data=checked;updated=true;}
            }
            if(data!=null&&online){
                JSONObject read=com.music.spotui.stream.PluginLyricsBridge.romanize(data,spotifyId,title,artist,album,lookupDuration);
                if(read!=null){data=read;updated=true;}
            }
            if(data!=null&&SpicyCatalog.quality(data)>0){
                data.put("schema",2).put("key",key).put("trackId",spotifyId).put("title",title).put("artist",artist).put("album",album);if(updated||!data.has("savedAt"))data.put("savedAt",now);
                FileOutputStream output=null;try{output=file.startWrite();output.write(data.toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(output);}catch(Throwable error){if(output!=null)file.failWrite(output);data.put("unsaved",true);status="Lyrics loaded · couldn’t save offline";}
                data=new JSONObject(data.toString());MEMORY.put(key,data);Log.i("SpicyLyrics","Ready "+key+" "+summary(data));
                if(LyricsProviders.better(data,before))sources.surfaces(context,spotifyId,title,artist);
            }else data=null;
        }catch(Throwable error){status="Couldn’t load lyrics. Tap Retry.";Log.w("SpicyLyrics","Load failed: "+error.getClass().getSimpleName());}
        // An answer without lyrics is incomplete when this lookup left an extension out.
        boolean partial=data!=null?incomplete(data):omitted;
        // Every waiting callback gets an answer: those that saw a saved copy only when it changed.
        List<Callback> listeners=finish(lookup,updated||data==null||!status.isEmpty()||partial);
        if(data==null&&status.isEmpty())status="Lyrics weren’t found in the available sources. You can try again.";
        for(Callback listener:listeners)deliver(listener,data,status,cached,partial);
        Lookup next;synchronized(PENDING){next=lookup.next;}
        if(next!=null)start(next);
    }
    /** The outcome of the lyrics extension step of a lookup. */
    private static final class PluginStep{JSONObject data;boolean updated,omitted;}
    /**
     * Asks the enabled lyrics providers when the lyrics found so far are below {@code limit} on
     * the {@link SpicyCatalog#quality} scale. While the app is not in front an extension is asked
     * only if its process is already running: the widget and the lock screen ask for lyrics after
     * every track change, and starting an extension's process for them costs about 15 to 20 MB for
     * a minute. A lookup for a saved file ({@link Lookup#saving}) may start them. The app's state
     * is read here, when the extensions are about to be asked. An extension left out this way
     * makes the answer incomplete (see {@link #incomplete}).
     */
    private static PluginStep pluginStep(String key,String spotifyId,String title,String artist,String album,long duration,JSONObject data,int limit,Lookup lookup){
        PluginStep step=new PluginStep();step.data=data;
        if(SpicyCatalog.quality(data)>=limit||!sources.hasExtensions())return step;
        List<String> omitted=Collections.synchronizedList(new ArrayList<String>());
        try{
            // Decided under the lock, so a request that may start extensions either reaches this
            // lookup before the decision or waits for the next one (see join()).
            boolean start;synchronized(PENDING){start=sources.front()||lookup.saving;lookup.withoutStarting=!start;}
            JSONObject found=sources.extensions(spotifyId,title,artist,album,duration,start,omitted);
            if(LyricsProviders.better(found,data)){step.data=found;step.updated=true;}
        }catch(Exception error){Log.w("SpicyLyrics","Plugin lyrics lookup failed: "+error.getClass().getSimpleName());}
        step.omitted=!omitted.isEmpty();
        if(step.omitted)Log.i("SpicyLyrics","Lyrics extensions left out of a background lookup "+key);
        return step;
    }
    /**
     * Tells the home screen widget and the lock screen lyrics that better lyrics were stored, so
     * they ask again through their own current-track request when the track is still playing.
     */
    private static void notifySurfaces(final Context context,final String spotifyId,final String title,final String artist){
        MAIN.post(new Runnable(){public void run(){
            try{
                boolean current=!spotifyId.isEmpty()?spotifyId.equals(currentId()):displayedReady(title,artist);
                if(!current)return;
                com.music.spotui.ui.widget.SpowotifyWidgets.INSTANCE.lyricsStored(context);
                com.music.spotui.lockscreen.LockGlowPublisher.INSTANCE.lyricsStored();
            }catch(Throwable error){Log.w("SpicyLyrics","Lyrics surfaces not told: "+error.getClass().getSimpleName());}
        }});
    }
    /**
     * The lyrics sources and the app state a lookup uses. Each method calls the real source;
     * unit tests replace {@link #sources} to answer, wait or fail on their own terms.
     */
    static class Sources{
        boolean online(Context context){ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);NetworkCapabilities caps=cm==null?null:cm.getNetworkCapabilities(cm.getActiveNetwork());return caps!=null&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);}
        /** Whether the app is in front with the screen on. */
        boolean front(){return SpicyPerformance.analyze();}
        Object selectedSong(){return SpicyData.selectedSong();}
        JSONObject imported(Context context,String spotifyId){return LyricsImport.parsed(context,spotifyId);}
        String clientKey(Context context){return SpicyCatalog.clientKey(context);}
        JSONObject catalog(String spotifyId,String clientKey) throws Exception{return fetchSpicy(spotifyId,clientKey);}
        JSONObject providers(String spotifyId,String title,String artist,String album,long duration) throws Exception{return LyricsProviders.fetch(spotifyId,title,artist,album,duration);}
        boolean hasExtensions(){return com.music.spotui.stream.PluginLyricsBridge.hasEnabledLyricsProvider();}
        JSONObject extensions(String spotifyId,String title,String artist,String album,long duration,boolean start,List<String> omitted) throws Exception{return com.music.spotui.stream.PluginLyricsBridge.fetchLyricsJson(spotifyId,title,artist,album,duration,start,omitted);}
        JSONObject spotify(Context context,String spotifyId) throws Exception{return SpicyData.spotify(context,spotifyId);}
        /** LRCLIB by name and length, then its search when that has no line timing. */
        JSONObject lrclib(String title,String artist,String album,long duration) throws Exception{
            JSONObject candidate;
            try{candidate=SpicyData.lrclib(title,artist,album,duration);}
            catch(Exception error){candidate=null;Log.w("SpicyLyrics","LRCLIB lookup failed: "+error.getClass().getSimpleName());}
            if(SpicyCatalog.quality(candidate)<200){
                try{
                    JSONObject searched=LyricsProviders.lrclibSearch(title,artist,duration);
                    if(LyricsProviders.better(searched,candidate))candidate=searched;
                }catch(Exception error){Log.w("SpicyLyrics","LRCLIB search failed: "+error.getClass().getSimpleName());}
            }
            return candidate;
        }
        void surfaces(Context context,String spotifyId,String title,String artist){notifySurfaces(context,spotifyId,title,artist);}
    }
    static volatile Sources sources=new Sources();
    /** Removes once the per-extension lyrics misses that an earlier build kept in a file. */
    private static void removeOldMisses(Context context){
        if(oldMissesRemoved)return;
        oldMissesRemoved=true;
        File directory=new File(context.getFilesDir(),"spicy-lyrics");
        new File(directory,"plugin-misses.tsv").delete();
        new File(directory,"plugin-misses.tsv.bak").delete();
    }
    public static String summary(JSONObject data){
        int words=0,backing=0,opposing=0;JSONArray lines=data.optJSONArray("lines");if(lines!=null)for(int i=0;i<lines.length();i++){JSONObject line=lines.optJSONObject(i);if(line==null)continue;JSONArray timed=line.optJSONArray("words");words+=timed==null?0:timed.length();opposing+=line.optBoolean("opposite")?1:0;JSONArray backgrounds=line.optJSONArray("background");backing+=backgrounds==null?0:backgrounds.length();if(backgrounds!=null)for(int b=0;b<backgrounds.length();b++){JSONObject background=backgrounds.optJSONObject(b);JSONArray backgroundWords=background==null?null:background.optJSONArray("words");words+=backgroundWords==null?0:backgroundWords.length();}}
        return "mode="+data.optString("mode")+" source="+data.optString("source")+" leads="+(lines==null?0:lines.length())+" backing="+backing+" opposing="+opposing+" syllables="+words;
    }
    /**
     * Try again: lyrics looked up before now are looked up again, and a request made from now on
     * does not join a lookup that started before (it waits for a fresh one queued after it).
     * Lookups already running still finish and save what they found.
     */
    public static void retry(){forceAfter=stamp();MEMORY.evictAll();synchronized(MISSES){MISSES.clear();}}
    public static boolean needsRefresh(JSONObject data){return data!=null&&(SpicyCatalog.needsLookup(data,System.currentTimeMillis(),forceAfter)||extensionsLeftOut(data,false));}
    private static void deliver(final Callback cb, final JSONObject data, final String status, final boolean cached, final boolean incomplete) {
        if (cb != null) MAIN.post(new Runnable(){ public void run(){ cb.done(data,status,cached,incomplete); }});
    }
    private static void preview(final Callback cb, final JSONObject data) {
        final boolean incomplete=incomplete(data);
        if (cb != null) MAIN.post(new Runnable(){ public void run(){ cb.preview(data,incomplete); }});
    }
    private static JSONObject fetchSpicy(String track, String clientKey) throws Exception {
        JSONObject response = getJson("https://api.spicylyrics.org/v1/lyrics/" + track, clientKey);
        return response == null ? null : SpicyCatalog.parseResponse(response, track);
    }
    private static JSONObject spotify(Context context,String track) throws Exception {
        Lyrics lyrics=LyricsApi.spotifyForSpicy(context,track);
        if(lyrics==null)return null;
        boolean synced=lyrics.getSynced();
        JSONArray lines=new JSONArray();
        for(LyricLine line:lyrics.getLines()){
            if(line.getText().trim().isEmpty())continue;
            long start=synced?line.getTimeMs():-1;
            lines.put(new JSONObject().put("text",line.getText()).put("start",start).put("end",synced?start+5000:-1));
        }
        if(synced)for(int i=0;i+1<lines.length();i++)lines.getJSONObject(i).put("end",lines.getJSONObject(i+1).optLong("start"));
        return lines.length()==0?null:new JSONObject().put("mode",synced?"Line":"Static").put("source","Spotify").put("exactMatch",true).put("lines",lines);
    }
    private static JSONObject getJson(String address, String clientKey) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "Spowotify (https://github.com/obeliskbots/spowotify)");
        connection.setRequestProperty("Accept", "application/json");
        if (clientKey != null) connection.setRequestProperty("Authorization", "Bearer " + clientKey);
        try {
            int status = connection.getResponseCode();
            if (clientKey != null) {
                if (!SpicyCatalog.hasLyrics(status)) return null;
            } else {
                if (status == HttpURLConnection.HTTP_NOT_FOUND) return null;
                if (status != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + status);
            }
            try (InputStream input = connection.getInputStream()) {
                return SpicyCatalog.readJson(input, SpicyCatalog.MAX_LYRICS_BYTES);
            }
        } finally {
            connection.disconnect();
        }
    }
    /** The player's length of [spotifyId] when it is the playing track, or zero. */
    static long liveDuration(String spotifyId){
        if(spotifyId==null||spotifyId.isEmpty()||!spotifyId.equals(currentId()))return 0;
        try{return Math.max(0,SongPlayer.INSTANCE.getDuration());}catch(Throwable ignored){return 0;}
    }

    /**
     * Version of the timing check; raising it checks every saved file again. Version 2 no longer
     * changes the speed of lyrics found by the recording's own identifier.
     */
    static final int TIMING_CHECK_VERSION = 2;

    static boolean timingDue(JSONObject data,long now){
        if(data==null||"Static".equals(data.optString("mode"))||"Instrumental".equals(data.optString("mode")))return false;
        String source=data.optString("source");
        if(source.equals("Spotify")||source.startsWith("Local")||data.optBoolean("imported"))return false;
        JSONObject check=data.optJSONObject("timingCheck");
        if(check==null||check.optInt("version")<TIMING_CHECK_VERSION)return true;
        return !check.optBoolean("checked")&&now-check.optLong("at")>24L*60*60*1000;
    }

    /**
     * Compares [data] with the catalog's own line timing for the track and with the other
     * provider results of the last lookup, and returns a corrected copy when they agree that every
     * line is early or late (see {@link LyricsTiming#verify}). The result is recorded in
     * "timingCheck" so a saved file is checked once. A correction made by an earlier version of
     * the check is undone first, so the file is judged as the provider sent it. Returns null when
     * nothing changed.
     */
    static JSONObject checkTiming(Context context,String spotifyId,JSONObject data,long now){
        try{
            data=undoEarlierCorrection(data);
            List<LyricsTiming.Reference> references=new ArrayList<LyricsTiming.Reference>();
            boolean reachable=true;
            try{JSONObject own=sources.spotify(context,spotifyId);if(own!=null&&"Line".equals(own.optString("mode")))references.add(new LyricsTiming.Reference(own,"Spotify",true));}
            catch(Exception error){reachable=false;}
            references.addAll(LyricsProviders.references(spotifyId));
            LyricsTiming.Verdict verdict=LyricsTiming.verify(data,references,LyricsProviders.exact(data));
            JSONObject result=verdict.apply?LyricsTiming.transformed(data,verdict.fit.slope,verdict.fit.interceptMs):new JSONObject(data.toString());
            JSONObject check=new JSONObject().put("version",TIMING_CHECK_VERSION).put("at",now).put("checked",verdict.checked||reachable)
                    .put("reference",verdict.reference).put("applied",verdict.apply).put("agreeing",verdict.agreeing);
            if(verdict.fit!=null)check.put("offsetMs",verdict.fit.offsetMs).put("interceptMs",verdict.fit.interceptMs).put("slope",verdict.fit.slope).put("matched",verdict.fit.matched).put("lines",verdict.fit.lines);
            result.put("timingCheck",check);
            Log.i("SpicyLyrics","Timing check "+spotifyId+" source="+data.optString("source")+" reference="+verdict.reference+" applied="+verdict.apply+(verdict.fit==null?"":" "+verdict.fit));
            return result;
        }catch(Throwable error){Log.w("SpicyLyrics","Timing check failed: "+error.getClass().getSimpleName());return null;}
    }

    /**
     * [data] with the correction of an earlier timing check reversed, when that check was made by
     * an older version and moved the lyrics. The saved times are slope * t + intercept, so the
     * provider's times are (t - intercept) / slope. Times that the earlier check clamped at zero
     * stay at zero.
     */
    static JSONObject undoEarlierCorrection(JSONObject data){
        JSONObject check=data==null?null:data.optJSONObject("timingCheck");
        if(check==null||!check.optBoolean("applied")||check.optInt("version")>=TIMING_CHECK_VERSION)return data;
        double slope=check.optDouble("slope",1),intercept=check.optDouble("interceptMs",0);
        if(!(slope>0)||Double.isNaN(intercept))return data;
        JSONObject reverted=LyricsTiming.transformed(data,1/slope,-intercept/slope);
        reverted.remove("timingCheck");
        return reverted;
    }

    private static JSONObject lrclib(String title,String artist,String album,long duration) throws Exception {
        // Without a length the name alone matches any version of the song.
        if(duration<=0)return null;
        String clean=title.replaceAll("(?i)\\s*\\((?:feat\\.?|ft\\.?).*?\\)","").trim();
        String primary=artist.split(",| feat\\. | & ",2)[0].trim();
        JSONObject raw=null;
        for(String[] query:new String[][]{{title,artist},{clean,primary}}){
            String address="https://lrclib.net/api/get?track_name="+URLEncoder.encode(query[0],"UTF-8")+"&artist_name="+URLEncoder.encode(query[1],"UTF-8");
            if(duration>0)address+="&duration="+duration/1000;
            JSONObject found=getJson(address,null);
            if(found!=null&&found.has("id")&&LyricsMatch.sameVersion(found.optString("trackName"),title)&&LyricsMatch.sameLength(Math.round(found.optDouble("duration")*1000),duration)){raw=found;break;}
        }
        if(raw==null)return null;
        if(raw.optBoolean("instrumental")) return new JSONObject().put("mode","Instrumental").put("source","LRCLIB").put("lines",new JSONArray().put(new JSONObject().put("text","Instrumental").put("start",0).put("end",duration)));
        String synced=raw.isNull("syncedLyrics")?"":raw.optString("syncedLyrics");
        String plain=raw.isNull("plainLyrics")?"":raw.optString("plainLyrics");
        JSONObject data=TtmlLyrics.parseLrc(synced,"LRCLIB");
        return data==null?TtmlLyrics.parseLrc(plain,"LRCLIB"):data;
    }
}
