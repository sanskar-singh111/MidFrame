package com.midframe.shell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.media.Image;
import android.media.ImageReader;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceControl;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * A test tool. behind.py runs it on the phone with the rights of the USB shell. The gate app for Shizuku, android/gate, uses
 * its parts for the display, the touches and the focus. No other app has it.
 * It makes a virtual display, counts the pictures that arrive there, and touches the game on it.
 *
 *   Behind <width> <height> <dpi> <keepfocus|plain> [bridge] [Hz, 0 for the screen's] [Hz of the game]
 *
 * With the name of the app's bridge the game draws straight into the app, and the app counts the pictures.
 * With a rate the virtual display runs at that rate and not at the screen's. With a rate for the game, see [area].
 *
 * Commands on standard input, one per line: swipes <every ms> <refocus 0|1> [path ...], stop, volume, notify,
 * front <screen width> <height>: swipes and taps go to the phone's own screen from now on, tap <x> <y>,
 * fingers <width> <height> <seconds> [direct], quit.
 * A path is x,y,x,y,hold: from and to as shares of the picture, and how long the finger rests at the end, ms.
 * Several paths take turns.
 * It ends when the input ends, so nothing is left behind if the cable is pulled.
 * Everything it sees goes to standard output as "what,time in ns,...", in the clock of the game's log.
 */
public class Behind {
    static final String SHELL = "com.android.shell", CHANNEL = "midframe_test";
    static final PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), false);

    static synchronized void log(String what, Object... more) {
        StringBuilder line = new StringBuilder(what).append(',').append(System.nanoTime());
        for (Object o : more) line.append(',').append(o);
        out.println(line);
        if (!what.equals("picture") && !what.equals("finger") && !what.equals("sent")) out.flush();
    }

    /** The shell has no app of its own, so the parts of a Context that the system checks are filled in here. */
    public static Context context() throws Exception {
        Class<?> type = Class.forName("android.app.ActivityThread");
        Object thread = type.getDeclaredMethod("currentActivityThread").invoke(null);
        if (thread == null) {  // Shizuku has made one already
            Looper.prepareMainLooper();
            Constructor<?> make = type.getDeclaredConstructor();
            make.setAccessible(true);
            thread = make.newInstance();
            Field current = type.getDeclaredField("sCurrentActivityThread");
            current.setAccessible(true);
            current.set(null, thread);
            Field system = type.getDeclaredField("mSystemThread");
            system.setAccessible(true);
            system.setBoolean(thread, true);
        }
        Context base = (Context) type.getDeclaredMethod("getSystemContext").invoke(thread);
        ApplicationInfo info = base.getPackageManager().getApplicationInfo(SHELL, 0);
        return new ContextWrapper(base) {
            @Override public String getPackageName() { return SHELL; }
            @Override public String getOpPackageName() { return SHELL; }
            @Override public AttributionSource getAttributionSource() { return new AttributionSource.Builder(2000).setPackageName(SHELL).build(); }
            @Override public ApplicationInfo getApplicationInfo() { return info; }
            @Override public Context getApplicationContext() { return this; }
            @Override public int getDeviceId() { return 0; }
        };
    }

    /**
     * A place for the game on its display, held at exactly [hz]. The system allows a game fewer finished pictures in its queue at 60 Hz than
     * at 120, and it goes by the phone's screen unless the game's layers say something else. That makes the queue shorter, also
     * for games without a frame limiter. Only this display is touched, and the place goes away with this program.
     */
    static Object organizer;
    public static int area(int display, float hz) throws Exception {
        Class<?> type = Class.forName("android.window.DisplayAreaOrganizer");
        organizer = type.getConstructor(java.util.concurrent.Executor.class).newInstance((java.util.concurrent.Executor) Runnable::run);
        // Right under the display's root: below the normal place for apps the game would take the focus again, and the screen would drop to 60 Hz.
        Object made = type.getMethod("createTaskDisplayArea", int.class, int.class, String.class).invoke(organizer, display, type.getField("FEATURE_ROOT").getInt(null), "midframe");
        Object info = made.getClass().getMethod("getDisplayAreaInfo").invoke(made);
        SurfaceControl leash = (SurfaceControl) made.getClass().getMethod("getLeash").invoke(made);
        Field exact = Surface.class.getDeclaredField("FRAME_RATE_COMPATIBILITY_EXACT"), children = SurfaceControl.class.getDeclaredField("FRAME_RATE_SELECTION_STRATEGY_OVERRIDE_CHILDREN");
        exact.setAccessible(true);
        children.setAccessible(true);
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            t.setFrameRate(leash, hz, exact.getInt(null), Surface.CHANGE_FRAME_RATE_ALWAYS);
            SurfaceControl.Transaction.class.getMethod("setFrameRateSelectionStrategy", SurfaceControl.class, int.class).invoke(t, leash, children.getInt(null));
            t.apply();
        }
        int feature = info.getClass().getField("featureId").getInt(info);
        log("area", feature, hz);
        return feature;
    }

    static int flag(String name) throws Exception {
        Field f = DisplayManager.class.getDeclaredField("VIRTUAL_DISPLAY_FLAG_" + name);
        f.setAccessible(true);
        return f.getInt(null);
    }

    /** The same flags as scrcpy, and the one more that keeps the focus where it is. */
    public static int flags(boolean keepFocus) throws Exception {
        int flags = 0;
        for (String f : new String[]{"PUBLIC", "PRESENTATION", "OWN_CONTENT_ONLY", "SUPPORTS_TOUCH", "ROTATES_WITH_CONTENT", "DESTROY_CONTENT_ON_REMOVAL",
                "TRUSTED", "OWN_DISPLAY_GROUP", "ALWAYS_UNLOCKED", "TOUCH_FEEDBACK_DISABLED", "OWN_FOCUS", "DEVICE_DISPLAY_GROUP"}) flags |= flag(f);
        return keepFocus ? flags | flag("STEAL_TOP_FOCUS_DISABLED") : flags;
    }

    /** The virtual display. [hz] 0: at the rate of the phone's screen. */
    public static VirtualDisplay display(Context context, Surface surface, int w, int h, int dpi, int flags, float hz) throws Exception {
        Constructor<DisplayManager> make = DisplayManager.class.getDeclaredConstructor(Context.class);
        make.setAccessible(true);
        VirtualDisplayConfig.Builder config = new VirtualDisplayConfig.Builder("midframe-test", w, h, dpi).setSurface(surface).setFlags(flags);
        if (hz > 0) config.setRequestedRefreshRate(hz);
        VirtualDisplay display = make.newInstance(context).createVirtualDisplay(config.build());
        id = display.getDisplay().getDisplayId();
        return display;
    }

    /** What the touches and the focus need. */
    public static void connect() throws Exception {
        taskManager = Class.forName("android.app.ActivityTaskManager").getDeclaredMethod("getService").invoke(null);
        focusTopTask = taskManager.getClass().getMethod("focusTopTask", int.class);
        focused = taskManager.getClass().getMethod("getFocusedRootTaskInfo");
        input = Class.forName("android.hardware.input.InputManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
        inject = input.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
    }

    /** Gives the focus to the app on the phone's own screen. */
    public static void focusFront() throws Exception { focusTopTask.invoke(taskManager, 0); }

    /** "display,app" of the task with the focus. */
    public static String focus() throws Exception {
        Object task = focused.invoke(taskManager);
        return task == null ? "none" : field(task, "displayId") + "," + String.valueOf(field(task, "topActivity")).replaceAll("ComponentInfo\\{|\\}", "");
    }

    /** The frame number that the test game draws as 32 blocks, or -1. See frame_code.h. */
    public static int number(ByteBuffer pixels, int stride, int w, int h) {
        int bits = 0, row = h * 955 / 1000 * stride;
        for (int i = 0; i < 32; i++) {
            int x = w / 10 + (2 * i + 1) * (w * 8 / 10) / 64;
            bits = bits << 1 | ((pixels.get(row + x * 4 + 1) & 0xFF) > 127 ? 1 : 0);
        }
        int frame = bits >>> 8 & 0xFFFFF;
        return bits == (0xA0000000 | frame << 8 | (int) ((frame * 0x9E3779B1L & 0xFFFFFFFFL) >>> 24)) ? frame : -1;
    }

    /** For games without a number: changes when any of about 2000 spots of the picture does. */
    static int sum(ByteBuffer pixels, int stride, int w, int h) {
        int s = 0;
        for (int y = h / 72; y < h; y += h / 36) for (int x = w / 112; x < w; x += w / 56) s = s * 31 + pixels.getInt(y * stride + x * 4);
        return s;
    }

    /** Without Notification.Builder, which reads a setting on this phone that the shell may not read in this way. */
    static Notification note(String text) throws Exception {
        Notification n = new Notification();
        Field channel = Notification.class.getDeclaredField("mChannelId");
        channel.setAccessible(true);
        channel.set(n, CHANNEL);
        Notification.class.getMethod("setSmallIcon", Icon.class).invoke(n, Icon.createWithResource("android", android.R.drawable.stat_notify_chat));
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "MidFrame test");
        n.extras.putCharSequence(Notification.EXTRA_TEXT, text);
        return n;
    }

    /** A surface that counts what arrives. */
    static ImageReader reader;
    static Surface counter(int w, int h) {
        HandlerThread pictures = new HandlerThread("pictures");
        pictures.start();
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 4);
        reader.setOnImageAvailableListener(r -> {
            try (Image image = r.acquireNextImage()) {
                if (image == null) return;
                Image.Plane p = image.getPlanes()[0];
                log("picture", number(p.getBuffer(), p.getRowStride(), w, h), sum(p.getBuffer(), p.getRowStride(), w, h));
            }
        }, new Handler(pictures.getLooper()));
        return reader.getSurface();
    }

    /** The app's touches, one call for each event, in order. */
    static class Fingers extends Binder {
        final int w, h;
        Fingers(int w, int h) { this.w = w; this.h = h; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                if (code == IBinder.FIRST_CALL_TRANSACTION + 1) {  // MidFrame wants to be the app in front again
                    focusFront();
                    log("refocus");
                    return true;
                }
                if (code != IBinder.FIRST_CALL_TRANSACTION) return false;
                long down = data.readLong(), at = data.readLong();
                int action = data.readInt(), n = data.readInt();
                MotionEvent.PointerProperties[] who = new MotionEvent.PointerProperties[n];
                MotionEvent.PointerCoords[] where = new MotionEvent.PointerCoords[n];
                for (int i = 0; i < n; i++) {
                    who[i] = new MotionEvent.PointerProperties();
                    who[i].id = data.readInt();
                    who[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                    where[i] = new MotionEvent.PointerCoords();
                    where[i].x = data.readFloat() * w;
                    where[i].y = data.readFloat() * h;
                    where[i].pressure = data.readFloat();
                    where[i].size = 1;
                }
                if (id > 0) send(MotionEvent.obtain(down, at, action, n, who, where, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0), id, 0);
                log("finger", action & 0xFF, n, SystemClock.uptimeMillis() - at);
            } catch (Exception e) {
                log("error", "finger", e, e.getCause());
            }
            return true;
        }
    }

    static void send(MotionEvent e, int display, int mode) throws Exception {
        setDisplay.invoke(e, display);
        inject.invoke(input, e, mode);
        e.recycle();
    }

    /** One finger or two. On the phone's own screen they go to the app in front and from there to the game, like a real hand's. */
    static void twoFingers(int w, int h, boolean second, int display) throws Exception {
        MotionEvent.PointerProperties[] who = {new MotionEvent.PointerProperties(), new MotionEvent.PointerProperties()};
        MotionEvent.PointerCoords[] where = {new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()};
        for (int i = 0; i < 2; i++) {
            who[i].id = i;
            who[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            where[i].pressure = where[i].size = 1;
        }
        long down = SystemClock.uptimeMillis();
        int last = second ? 16 : 14, ups = 0;
        for (int step = 0; step <= last; step++) {
            float s = Math.min(1f, step / 14f);
            where[0].x = w * 0.14f; where[0].y = h * (0.75f - 0.15f * s);   // a stick at the left, pushed up
            where[1].x = w * (0.55f + 0.2f * s); where[1].y = h * 0.4f;     // looks to the right
            int action = MotionEvent.ACTION_MOVE, n = second && step >= 1 && step <= 15 ? 2 : 1;
            if (step == 0) action = MotionEvent.ACTION_DOWN;
            else if (step == last) action = MotionEvent.ACTION_UP;
            else if (second && step == 1) action = MotionEvent.ACTION_POINTER_DOWN | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
            else if (second && step == 15) action = MotionEvent.ACTION_POINTER_UP | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
            long at = SystemClock.uptimeMillis();
            log("sent", at, action & 0xFF, n, where[0].x / w, where[0].y / h, n > 1 ? where[1].x / w : -1, n > 1 ? where[1].y / h : -1);
            send(MotionEvent.obtain(down, at, action, n, who, where, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0), display, 0);
            Thread.sleep(8);
        }
    }

    /** Asks the app for its surface, and gives it the end for the touches. The app only answers the shell. */
    static Surface surfaceOf(String bridge, Context context, Fingers touches) throws Exception {
        Object activities = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null);
        Method get = activities.getClass().getMethod("getContentProviderExternal", String.class, int.class, IBinder.class, String.class);
        IBinder token = new Binder();
        Object provider = field(get.invoke(activities, bridge, 0, token, "midframe"), "provider");
        Method call = provider.getClass().getMethod("call", AttributionSource.class, String.class, String.class, String.class, Bundle.class);
        Bundle ours = new Bundle();
        ours.putBinder("touches", touches);
        Bundle answer = (Bundle) call.invoke(provider, context.getAttributionSource(), bridge, "surface", null, ours);
        answer.setClassLoader(Surface.class.getClassLoader());
        Surface surface = answer.getParcelable("surface", Surface.class);
        if (surface == null) throw new IllegalStateException("the app has no surface yet");
        return surface;
    }

    static Object taskManager, input;
    static Method focusTopTask, focused, inject, setDisplay;
    static volatile int id;
    static volatile int every = 0;
    static volatile boolean refocus;
    static volatile int[] front;  // width and height of the phone's own screen, if the swipes go there
    static volatile float[][] paths = {{0.375f, 0.5f, 0.625f, 0.5f, 0}};

    static void touch(int action, long down, float x, float y) throws Exception {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 1f, 1f, 0, 1f, 1f, 0, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        setDisplay.invoke(e, front != null ? 0 : id);
        inject.invoke(input, e, 2);  // 2: wait until the game has handled it
        e.recycle();
    }

    public static void swipe(int w, int h, float[] p) throws Exception {
        long down = SystemClock.uptimeMillis();
        touch(MotionEvent.ACTION_DOWN, down, w * p[0], h * p[1]);
        for (int i = 1; i <= 12; i++) {
            Thread.sleep(16);
            touch(MotionEvent.ACTION_MOVE, down, w * (p[0] + (p[2] - p[0]) * i / 12), h * (p[1] + (p[3] - p[1]) * i / 12));
        }
        Thread.sleep((long) p[4]);
        touch(MotionEvent.ACTION_UP, down, w * p[2], h * p[3]);
        log("swipe");
        if (refocus) {
            focusFront();
            log("refocus");
        }
    }

    /** Which display and app have the focus, and the mode of the phone's own screen, whenever one of them changes. */
    static void watch() {
        String lastFocus = "", lastMode = "";
        try {
            Object displays = Class.forName("android.hardware.display.DisplayManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
            Method info = displays.getClass().getDeclaredMethod("getDisplayInfo", int.class);
            while (true) {
                String focus = focus();
                if (!focus.equals(lastFocus)) log("focus", lastFocus = focus);
                Object d = info.invoke(displays, 0);
                int now = (int) field(d, "modeId");
                for (Display.Mode m : (Display.Mode[]) field(d, "supportedModes")) {
                    if (m.getModeId() != now) continue;
                    String mode = Math.round(m.getRefreshRate()) + "";
                    if (!mode.equals(lastMode)) log("screen", lastMode = mode);
                }
                Thread.sleep(50);
            }
        } catch (Exception e) {
            log("error", "watch", e, e.getCause());
        }
    }

    static Object field(Object o, String name) throws Exception {
        Field f = null;
        for (Class<?> c = o.getClass(); f == null; c = c.getSuperclass()) {
            try { f = c.getDeclaredField(name); } catch (NoSuchFieldException e) { if (c == Object.class) throw e; }
        }
        f.setAccessible(true);
        return f.get(o);
    }

    public static void main(String[] args) throws Exception {
        int w = Integer.parseInt(args[0]), h = Integer.parseInt(args[1]);
        Context context = context();
        connect();

        Surface surface = args.length > 4 ? surfaceOf(args[4], context, new Fingers(w, h)) : counter(w, h);

        int flags = flags(args[3].equals("keepfocus"));
        VirtualDisplay display = display(context, surface, w, h, Integer.parseInt(args[2]), flags, args.length > 5 ? Float.parseFloat(args[5]) : 0);
        if (args.length > 6) {
            Thread.sleep(300);  // until the window system knows the display
            try {
                area(id, Float.parseFloat(args[6]));
            } catch (Exception e) {
                log("error", "area", e, e.getCause());
            }
        }
        log("display", id, "0x" + Integer.toHexString(flags), Math.round(display.getDisplay().getRefreshRate()));

        Constructor<?> notes = null;
        for (Constructor<?> c : NotificationManager.class.getDeclaredConstructors()) if (notes == null || c.getParameterCount() < notes.getParameterCount()) notes = c;
        notes.setAccessible(true);
        NotificationManager manager = (NotificationManager) (notes.getParameterCount() == 1 ? notes.newInstance(context) : notes.newInstance(context, new Handler(Looper.getMainLooper())));

        Thread watcher = new Thread(Behind::watch);
        watcher.setDaemon(true);
        watcher.start();
        Thread fingers = new Thread(() -> {
            try {
                for (int turn = 0; ; ) {
                    int wait = every;
                    float[] p = paths[turn % paths.length];
                    if (wait > 0) {
                        int[] f = front;
                        swipe(f != null ? f[0] : w, f != null ? f[1] : h, p);
                        turn++;
                    }
                    Thread.sleep(wait > 0 ? Math.max(10, wait - 220 - (long) p[4]) : 50);
                }
            } catch (Exception e) {
                log("error", "swipe", e, e.getCause());
            }
        });
        fingers.setDaemon(true);
        fingers.start();

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        int count = 0;
        for (String line; (line = in.readLine()) != null && !line.equals("quit"); ) {
            String[] v = line.trim().split(" ");
            try {
                switch (v[0]) {
                    case "swipes":
                        if (v.length > 3) {
                            float[][] all = new float[v.length - 3][5];
                            for (int i = 0; i < all.length; i++) for (int k = 0; k < 5; k++) all[i][k] = Float.parseFloat(v[i + 3].split(",")[k]);
                            paths = all;
                        }
                        refocus = v[2].equals("1");
                        every = Integer.parseInt(v[1]);
                        break;
                    case "stop": every = 0; break;
                    case "play": log("play"); break;  // from now on real fingers
                    case "tap": {
                        int[] f = front;
                        float x = Float.parseFloat(v[1]) * (f != null ? f[0] : w), y = Float.parseFloat(v[2]) * (f != null ? f[1] : h);
                        long down = SystemClock.uptimeMillis();
                        touch(MotionEvent.ACTION_DOWN, down, x, y);
                        Thread.sleep(80);
                        touch(MotionEvent.ACTION_UP, down, x, y);
                        log("tap");
                        break;
                    }
                    case "front": front = new int[]{Integer.parseInt(v[1]), Integer.parseInt(v[2])}; break;
                    case "fingers":  // fingers <width> <height> <seconds> [direct]: in turns one finger and two, on the phone's own screen or straight on the game's
                        long until = SystemClock.uptimeMillis() + 1000 * Long.parseLong(v[3]);
                        for (int i = 0; SystemClock.uptimeMillis() < until; i++) {
                            twoFingers(Integer.parseInt(v[1]), Integer.parseInt(v[2]), i % 2 == 1, v.length > 4 ? id : 0);
                            Thread.sleep(350);
                        }
                        break;
                    case "volume":  // the same command as in the earlier runs
                        log("volume");
                        new ProcessBuilder("input", "keyevent", "VOLUME_DOWN").start().waitFor();
                        break;
                    case "notify":
                        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "MidFrame test", NotificationManager.IMPORTANCE_HIGH));
                        log("notify");
                        manager.notify("midframe", ++count, note("Message " + count));
                        break;
                    case "clear":
                        for (int i = 1; i <= count; i++) manager.cancel("midframe", i);
                        manager.deleteNotificationChannel(CHANNEL);
                        break;
                    default:
                }
            } catch (Exception e) {
                log("error", v[0], e, e.getCause());
                for (StackTraceElement at : e.getStackTrace()) log("at", at);
            }
        }
        display.release();
        out.flush();
        System.exit(0);
    }
}
