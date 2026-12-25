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
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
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
 * A test tool, not part of any app. behind.py runs it on the phone with the rights of the USB shell.
 * It makes a virtual display, counts the pictures that arrive there, and touches the game on it.
 *
 *   Behind <width> <height> <dpi> <keepfocus|plain> [bridge] [Hz]
 *
 * With the name of the app's bridge the game draws straight into the app, and the app counts the pictures.
 * With a rate the virtual display runs at that rate and not at the screen's.
 *
 * Commands on standard input, one per line: swipes <every ms> <refocus 0|1>, stop, volume, notify, quit.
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
        if (!what.equals("picture")) out.flush();
    }

    /** The shell has no app of its own, so the parts of a Context that the system checks are filled in here. */
    static Context context() throws Exception {
        Looper.prepareMainLooper();
        Class<?> type = Class.forName("android.app.ActivityThread");
        Constructor<?> make = type.getDeclaredConstructor();
        make.setAccessible(true);
        Object thread = make.newInstance();
        Field current = type.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        Field system = type.getDeclaredField("mSystemThread");
        system.setAccessible(true);
        system.setBoolean(thread, true);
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

    static int flag(String name) throws Exception {
        Field f = DisplayManager.class.getDeclaredField("VIRTUAL_DISPLAY_FLAG_" + name);
        f.setAccessible(true);
        return f.getInt(null);
    }

    /** The frame number that the test game draws as 32 blocks, or -1. See frame_code.h. */
    static int number(ByteBuffer pixels, int stride, int w, int h) {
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

    /** Asks the app for its surface. The app only answers the shell. */
    static Surface surfaceOf(String bridge, Context context) throws Exception {
        Object activities = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null);
        Method get = activities.getClass().getMethod("getContentProviderExternal", String.class, int.class, IBinder.class, String.class);
        IBinder token = new Binder();
        Object provider = field(get.invoke(activities, bridge, 0, token, "midframe"), "provider");
        Method call = provider.getClass().getMethod("call", AttributionSource.class, String.class, String.class, String.class, Bundle.class);
        Bundle answer = (Bundle) call.invoke(provider, context.getAttributionSource(), bridge, "surface", null, null);
        answer.setClassLoader(Surface.class.getClassLoader());
        Surface surface = answer.getParcelable("surface", Surface.class);
        if (surface == null) throw new IllegalStateException("the app has no surface yet");
        return surface;
    }

    static Object taskManager, input;
    static Method focusTopTask, focused, inject, setDisplay;
    static int id;
    static volatile int every = 0;
    static volatile boolean refocus;

    static void touch(int action, long down, float x, float y) throws Exception {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 1f, 1f, 0, 1f, 1f, 0, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        setDisplay.invoke(e, id);
        inject.invoke(input, e, 2);  // 2: wait until the game has handled it
        e.recycle();
    }

    static void swipe(int w, int h) throws Exception {
        long down = SystemClock.uptimeMillis();
        touch(MotionEvent.ACTION_DOWN, down, w * 0.375f, h * 0.5f);
        for (int i = 1; i <= 12; i++) {
            Thread.sleep(16);
            touch(MotionEvent.ACTION_MOVE, down, w * (0.375f + 0.25f * i / 12), h * 0.5f);
        }
        touch(MotionEvent.ACTION_UP, down, w * 0.625f, h * 0.5f);
        log("swipe");
        if (refocus) {
            focusTopTask.invoke(taskManager, 0);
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
                Object task = focused.invoke(taskManager);
                String focus = "none";
                if (task != null) focus = field(task, "displayId") + "," + String.valueOf(field(task, "topActivity")).replaceAll("ComponentInfo\\{|\\}", "");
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
        taskManager = Class.forName("android.app.ActivityTaskManager").getDeclaredMethod("getService").invoke(null);
        focusTopTask = taskManager.getClass().getMethod("focusTopTask", int.class);
        focused = taskManager.getClass().getMethod("getFocusedRootTaskInfo");
        input = Class.forName("android.hardware.input.InputManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
        inject = input.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);

        Surface surface = args.length > 4 ? surfaceOf(args[4], context) : counter(w, h);

        // The same flags as scrcpy, and the one more.
        int flags = 0;
        for (String f : new String[]{"PUBLIC", "PRESENTATION", "OWN_CONTENT_ONLY", "SUPPORTS_TOUCH", "ROTATES_WITH_CONTENT", "DESTROY_CONTENT_ON_REMOVAL",
                "TRUSTED", "OWN_DISPLAY_GROUP", "ALWAYS_UNLOCKED", "TOUCH_FEEDBACK_DISABLED", "OWN_FOCUS", "DEVICE_DISPLAY_GROUP"}) flags |= flag(f);
        if (args[3].equals("keepfocus")) flags |= flag("STEAL_TOP_FOCUS_DISABLED");
        Constructor<DisplayManager> make = DisplayManager.class.getDeclaredConstructor(Context.class);
        make.setAccessible(true);
        VirtualDisplayConfig.Builder config = new VirtualDisplayConfig.Builder("midframe-test", w, h, Integer.parseInt(args[2])).setSurface(surface).setFlags(flags);
        if (args.length > 5) config.setRequestedRefreshRate(Float.parseFloat(args[5]));
        VirtualDisplay display = make.newInstance(context).createVirtualDisplay(config.build());
        id = display.getDisplay().getDisplayId();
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
                while (true) {
                    int wait = every;
                    if (wait > 0) swipe(w, h);
                    Thread.sleep(wait > 0 ? Math.max(10, wait - 220) : 50);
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
                    case "swipes": refocus = v[2].equals("1"); every = Integer.parseInt(v[1]); break;
                    case "stop": every = 0; break;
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
