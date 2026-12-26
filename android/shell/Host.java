package com.midframe.shell;

import android.annotation.SuppressLint;
import android.content.AttributionSource;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceControl;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * What a game behind MidFrame needs and an app may not do: a display that never takes the focus, a place on it that is held
 * at 60 Hz, touches for it, and the focus for MidFrame. Works only in a process with the rights of the USB shell.
 * Two programs use it: GameService of the "gamewindow" app, which Shizuku starts, and the test tool testgame/shell/Behind.java,
 * which a computer starts. The normal app has none of it.
 */
@SuppressLint({"BlockedPrivateApi", "PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "NewApi"})
public class Host {
    static final String SHELL = "com.android.shell";
    /** The name of the display, for the system's lists and for the test tool. */
    public static final String NAME = "midframe-test";

    private static Object taskManager, input, organizer;
    private static Method focusTopTask, focused, inject, setDisplay;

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

    /** What the touches and the focus need. */
    public static void connect() throws Exception {
        taskManager = Class.forName("android.app.ActivityTaskManager").getDeclaredMethod("getService").invoke(null);
        focusTopTask = taskManager.getClass().getMethod("focusTopTask", int.class);
        focused = taskManager.getClass().getMethod("getFocusedRootTaskInfo");
        input = Class.forName("android.hardware.input.InputManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
        inject = input.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
    }

    private static int flag(String name) throws Exception {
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
        VirtualDisplayConfig.Builder config = new VirtualDisplayConfig.Builder(NAME, w, h, dpi).setSurface(surface).setFlags(flags);
        if (hz > 0) config.setRequestedRefreshRate(hz);
        return make.newInstance(context).createVirtualDisplay(config.build());
    }

    /**
     * A place for the game on its display, held at exactly [hz]. The system allows a game fewer finished pictures in its queue at 60 Hz than
     * at 120, and it goes by the phone's screen unless the game's layers say something else. That makes the queue shorter, also
     * for games without a frame limiter. Only this display is touched, and the place goes away with this program.
     */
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
        return info.getClass().getField("featureId").getInt(info);
    }

    /**
     * Wakes the game's display. It sleeps and wakes apart from the phone's screen: the power button puts both to sleep, unlocking wakes only the
     * phone's, and the game would stay stopped.
     */
    public static void wake(int display) throws Exception {
        Object power = power();
        Class.forName("android.os.IPowerManager").getMethod("wakeUpWithDisplayId", long.class, int.class, String.class, String.class, int.class)
                .invoke(power, SystemClock.uptimeMillis(), 2 /* WAKE_REASON_APPLICATION */, "midframe", SHELL, display);
    }

    /** Keeps the game's display awake while it is held, also when nobody touches it. Goes away with this program. */
    public static PowerManager.WakeLock awake(Context context, int display) throws Exception {
        Constructor<?> make = PowerManager.class.getDeclaredConstructors()[0];
        make.setAccessible(true);
        Object[] with = new Object[make.getParameterCount()];
        for (int i = 0; i < with.length; i++) {
            Class<?> type = make.getParameterTypes()[i];
            if (type == Context.class) with[i] = context;
            else if (type == Handler.class) with[i] = new Handler(Looper.getMainLooper());
            else if (type.getName().equals("android.os.IPowerManager")) with[i] = power();
        }
        PowerManager manager = (PowerManager) make.newInstance(with);
        PowerManager.WakeLock lock = (PowerManager.WakeLock) PowerManager.class.getMethod("newWakeLock", int.class, String.class, int.class)
                .invoke(manager, PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "midframe:game", display);
        lock.setReferenceCounted(false);
        return lock;
    }

    private static Object power() throws Exception {
        Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "power");
        return Class.forName("android.os.IPowerManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    /** Gives the focus to the app on the phone's own screen. */
    public static void focusFront() throws Exception { focusTopTask.invoke(taskManager, 0); }

    /** "display,app" of the task with the focus. */
    public static String focus() throws Exception {
        Object task = focused.invoke(taskManager);
        return task == null ? "none" : field(task, "displayId") + "," + String.valueOf(field(task, "topActivity")).replaceAll("ComponentInfo\\{|\\}", "");
    }

    /** Is one of [app]'s screens on this display? */
    public static boolean has(int display, String app) throws Exception {
        for (Object task : (java.util.List<?>) taskManager.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(taskManager, display)) {
            Object base = field(task, "baseActivity");
            if (base instanceof ComponentName && ((ComponentName) base).getPackageName().equals(app)) return true;
        }
        return false;
    }

    /**
     * As long as this is on, nobody can start [app], and [tried] is told when somebody does. The launcher would take the running game off
     * its display and put it on the phone's own screen, and not every game survives that. Null switches it off. The system forgets it when this program ends.
     */
    public static void guard(String app, Runnable tried) throws Exception {
        Object activities = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null);
        Class<?> type = Class.forName("android.app.IActivityController"), stub = Class.forName("android.app.IActivityController$Stub");
        Method set = activities.getClass().getMethod("setActivityController", type, boolean.class);
        if (app == null) {
            set.invoke(activities, null, false);
            return;
        }
        int starting = code(stub, "activityStarting"), resuming = code(stub, "activityResuming"), crashed = code(stub, "appCrashed"), stuck = code(stub, "systemNotResponding");
        Binder binder = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
                int answer = code == starting || code == resuming || code == crashed ? 1 : code == stuck ? -1 : 0;  // everything as usual
                if (code == starting) {
                    data.enforceInterface("android.app.IActivityController");
                    if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data);
                    if (app.equals(data.readString())) {
                        answer = 0;
                        tried.run();
                    }
                }
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(answer);
                }
                return true;
            }
        };
        set.invoke(activities, java.lang.reflect.Proxy.newProxyInstance(Host.class.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> m.getName().equals("asBinder") ? binder : null), false);
    }

    private static int code(Class<?> stub, String name) throws Exception {
        Field f = stub.getDeclaredField("TRANSACTION_" + name);
        f.setAccessible(true);
        return f.getInt(null);
    }

    /** What "dumpsys [service] [args]" prints, without starting a program for it. */
    public static String dump(String service, String... args) throws Exception {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, service);
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        Thread writer = new Thread(() -> {
            try (ParcelFileDescriptor to = pipe[1]) {
                binder.dump(to.getFileDescriptor(), args);
            } catch (Exception e) {
                // the reader sees the end
            }
        });
        writer.start();
        try (java.io.InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** The rate of the phone's own screen, from the mode it is in. */
    public static int hz() throws Exception {
        Object displays = Class.forName("android.hardware.display.DisplayManagerGlobal").getDeclaredMethod("getInstance").invoke(null);
        Object info = displays.getClass().getDeclaredMethod("getDisplayInfo", int.class).invoke(displays, 0);
        int now = (int) field(info, "modeId");
        for (Display.Mode m : (Display.Mode[]) field(info, "supportedModes")) if (m.getModeId() == now) return Math.round(m.getRefreshRate());
        return 0;
    }

    /** Presses the back key on the game's display. */
    public static void back(int display) throws Exception {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            KeyEvent e = new KeyEvent(now, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_BACK, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
            setDisplay.invoke(e, display);
            inject.invoke(input, e, 0);
        }
    }

    /** One finger event as MidFrame's Touches.kt writes it, on a display of [w] x [h]. */
    public static MotionEvent finger(Parcel data, int w, int h) {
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
        return MotionEvent.obtain(down, at, action, n, who, where, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    /** [mode] 0: does not wait, 2: waits until the app has handled it. */
    public static void send(MotionEvent e, int display, int mode) throws Exception {
        setDisplay.invoke(e, display);
        inject.invoke(input, e, mode);
        e.recycle();
    }

    static Object field(Object o, String name) throws Exception {
        Field f = null;
        for (Class<?> c = o.getClass(); f == null; c = c.getSuperclass()) {
            try { f = c.getDeclaredField(name); } catch (NoSuchFieldException e) { if (c == Object.class) throw e; }
        }
        f.setAccessible(true);
        return f.get(o);
    }
}
