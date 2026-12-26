package com.midframe.shell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.AttributionSource;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.Icon;
import android.hardware.display.VirtualDisplay;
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
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * A test tool. focus.py runs it on the phone with the rights of the USB shell. No app has it, apart from the gate app of step 5a.
 * It makes a virtual display, counts the pictures that arrive there, and touches the game on it.
 *
 *   Behind <width> <height> <dpi> <keepfocus|plain> [bridge] [Hz, 0 for the screen's] [Hz of the game]
 *   Behind <width> <height> <dpi> of      makes no display, waits for the one that MidFrame makes with Shizuku. Only touches it and watches.
 *
 * With the name of the app's bridge the game draws straight into the app, and the app counts the pictures.
 * With a rate the virtual display runs at that rate and not at the screen's. With a rate for the game, see Host.area.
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
    static final String CHANNEL = "midframe_test";
    static final PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), false);

    static synchronized void log(String what, Object... more) {
        StringBuilder line = new StringBuilder(what).append(',').append(System.nanoTime());
        for (Object o : more) line.append(',').append(o);
        out.println(line);
        if (!what.equals("picture") && !what.equals("finger") && !what.equals("sent")) out.flush();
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
                    Host.focusFront();
                    log("refocus");
                    return true;
                }
                if (code != IBinder.FIRST_CALL_TRANSACTION) return false;
                MotionEvent e = Host.finger(data, w, h);
                int action = e.getAction(), n = e.getPointerCount();
                long at = e.getEventTime();
                if (id > 0) Host.send(e, id, 0);
                log("finger", action & 0xFF, n, SystemClock.uptimeMillis() - at);
            } catch (Exception e) {
                log("error", "finger", e, e.getCause());
            }
            return true;
        }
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
            Host.send(MotionEvent.obtain(down, at, action, n, who, where, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0), display, 0);
            Thread.sleep(8);
        }
    }

    /** Asks the app for its surface, and gives it the end for the touches. The app only answers the shell. */
    static Surface surfaceOf(String bridge, Context context, Fingers touches) throws Exception {
        Object activities = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null);
        Method get = activities.getClass().getMethod("getContentProviderExternal", String.class, int.class, IBinder.class, String.class);
        IBinder token = new Binder();
        Object provider = Host.field(get.invoke(activities, bridge, 0, token, "midframe"), "provider");
        Method call = provider.getClass().getMethod("call", AttributionSource.class, String.class, String.class, String.class, Bundle.class);
        Bundle ours = new Bundle();
        ours.putBinder("touches", touches);
        Bundle answer = (Bundle) call.invoke(provider, context.getAttributionSource(), bridge, "surface", null, ours);
        answer.setClassLoader(Surface.class.getClassLoader());
        Surface surface = answer.getParcelable("surface", Surface.class);
        if (surface == null) throw new IllegalStateException("the app has no surface yet");
        return surface;
    }

    public static volatile int id;  // the display that is touched
    static volatile int every = 0;
    static volatile boolean refocus;
    static volatile int[] front;  // width and height of the phone's own screen, if the swipes go there
    static volatile float[][] paths = {{0.375f, 0.5f, 0.625f, 0.5f, 0}};

    static void touch(int action, long down, float x, float y) throws Exception {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 1f, 1f, 0, 1f, 1f, 0, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        Host.send(e, front != null ? 0 : id, 2);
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
            Host.focusFront();
            log("refocus");
        }
    }

    /** The number of the display that MidFrame made with Shizuku. */
    static int find() throws Exception {
        Object displays = Class.forName("android.hardware.display.DisplayManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
        Method info = displays.getClass().getDeclaredMethod("getDisplayInfo", int.class), all = displays.getClass().getDeclaredMethod("getDisplayIds", boolean.class);
        while (true) {
            for (int d : (int[]) all.invoke(displays, true)) {
                Object i = info.invoke(displays, d);
                if (i != null && Host.NAME.equals(Host.field(i, "name"))) return d;
            }
            Thread.sleep(20);
        }
    }

    /** Which display and app have the focus, and the mode of the phone's own screen, whenever one of them changes. */
    static void watch() {
        String lastFocus = "", lastMode = "";
        try {
            Object displays = Class.forName("android.hardware.display.DisplayManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
            Method info = displays.getClass().getDeclaredMethod("getDisplayInfo", int.class);
            while (true) {
                String focus = Host.focus();
                if (!focus.equals(lastFocus)) log("focus", lastFocus = focus);
                Object d = info.invoke(displays, 0);
                int now = (int) Host.field(d, "modeId");
                for (Display.Mode m : (Display.Mode[]) Host.field(d, "supportedModes")) {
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

    public static void main(String[] args) throws Exception {
        int w = Integer.parseInt(args[0]), h = Integer.parseInt(args[1]);
        Context context = Host.context();
        Host.connect();

        VirtualDisplay display = null;
        if (args[3].equals("of")) {
            id = find();
            log("display", id, "of", args[2]);
        } else {
            Surface surface = args.length > 4 ? surfaceOf(args[4], context, new Fingers(w, h)) : counter(w, h);
            int flags = Host.flags(args[3].equals("keepfocus"));
            display = Host.display(context, surface, w, h, Integer.parseInt(args[2]), flags, args.length > 5 ? Float.parseFloat(args[5]) : 0);
            id = display.getDisplay().getDisplayId();
            if (args.length > 6) {
                Thread.sleep(300);  // until the window system knows the display
                try {
                    log("area", Host.area(id, Float.parseFloat(args[6])), args[6]);
                } catch (Exception e) {
                    log("error", "area", e, e.getCause());
                }
            }
            log("display", id, "0x" + Integer.toHexString(flags), Math.round(display.getDisplay().getRefreshRate()));
        }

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
        if (display != null) display.release();
        out.flush();
        System.exit(0);
    }
}
