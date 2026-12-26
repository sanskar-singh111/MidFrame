package com.midframe.gate;

import android.content.Context;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.Parcel;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;

import com.midframe.shell.Behind;
import com.midframe.shell.Host;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs in a process of Shizuku with the rights of the USB shell. It answers only the gate app, and can only do what is listed
 * here: say who it is, make the display, start the test game on it, swipe once, and take the display away again.
 */
public class GateService extends Binder {
    static final int HELLO = FIRST_CALL_TRANSACTION, DISPLAY = HELLO + 1, GAME = HELLO + 2, SWIPE = HELLO + 3, CLOSE = HELLO + 4;
    static final int DESTROY = 16777115;  // Shizuku's own number
    static final String TESTGAME = "com.midframe.testgame";
    static final int W = 1600, H = 720, DPI = 320;

    private final long started = SystemClock.elapsedRealtime();
    private final int app;
    private final File beat;
    private Context context;
    private VirtualDisplay display;
    private int id, area;

    public GateService(Context of) {
        app = of.getApplicationInfo().uid;
        beat = new File("/sdcard/Android/data/" + of.getPackageName() + "/files/beat.csv");
        Thread t = new Thread(this::beat);
        t.setDaemon(true);
        t.start();
    }

    /** One line every 10 seconds, to see later what the phone was like in the meantime. A gap means that the phone slept. */
    private void beat() {
        while (true) {
            try (FileOutputStream f = new FileOutputStream(beat, true)) {
                String battery = run("dumpsys", "battery"), power = run("dumpsys", "power");
                boolean cable = battery.contains("AC powered: true") || battery.contains("USB powered: true");
                f.write((System.currentTimeMillis() + "," + Process.myPid() + ",server " + server() + "," + (cable ? "cable" : "battery") + ",wifi " + run("settings", "get", "global", "wifi_on").trim()
                        + "," + (power.contains("mWakefulness=Awake") ? "awake" : "asleep") + "\n").getBytes());
            } catch (Exception e) {
                // the app's folder is not there yet
            }
            SystemClock.sleep(10_000);
        }
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
        int caller = getCallingUid();
        if (code == DESTROY && (caller == app || caller == Process.myUid())) {
            close();
            System.exit(0);
        }
        if (code < HELLO || code > CLOSE) return super.onTransact(code, data, reply, flags);
        if (caller != app) throw new SecurityException("not the gate app");
        String answer;
        try {
            answer = switch (code) {
                case HELLO -> "uid " + Process.myUid() + ", process " + Process.myPid() + ", Shizuku's process " + server() + ", running for "
                        + (SystemClock.elapsedRealtime() - started) / 1000 + " s";
                case DISPLAY -> display(Surface.CREATOR.createFromParcel(data));
                case GAME -> game();
                case SWIPE -> swipe();
                default -> close();
            };
        } catch (Throwable e) {
            StringBuilder s = new StringBuilder("failed: ");
            for (Throwable t = e; t != null; t = t.getCause()) s.append(t).append("; ");
            answer = s.toString();
        }
        reply.writeString(answer);
        return true;
    }

    private String display(Surface surface) throws Exception {
        close();
        if (context == null) {
            context = Host.context();
            Host.connect();
        }
        int flags = Host.flags(true);
        display = Host.display(context, surface, W, H, DPI, flags, 0);
        id = Behind.id = display.getDisplay().getDisplayId();
        SystemClock.sleep(300);  // until the window system knows the display
        return "asked for 0x" + Integer.toHexString(flags) + ", the system says " + readBack();
    }

    /** How the system describes our display, from its own list: the flags, and what it made of them. */
    private String readBack() throws Exception {
        String all = run("dumpsys", "display");
        Matcher device = Pattern.compile("(?s)DisplayDeviceInfo\\{\"midframe-test\"([^\n]*)(.*?mFlags=)(\\d+)").matcher(all);
        if (!device.find()) return "nothing";
        List<String> found = new ArrayList<>(List.of("0x" + Integer.toHexString(Integer.parseInt(device.group(3)))));
        Matcher f = Pattern.compile("FLAG_(\\w+)").matcher(device.group(1));
        while (f.find()) found.add(f.group(1));
        return String.join(" ", found);
    }

    private String game() throws Exception {
        area = Host.area(id, 60);
        run("am", "force-stop", TESTGAME);
        String said = run("am", "start", "-W", "--display", "" + id, "--task-display-area-feature-id", "" + area, "-n", TESTGAME + "/.GameActivity");
        return "display " + id + ", place " + area + ", " + (said.contains("Status: ok") ? "started" : "failed: " + said.trim());
    }

    private String swipe() throws Exception {
        File log = new File("/sdcard/Android/data/" + TESTGAME + "/files/touches.csv");
        long before = log.exists() ? Files.readAllLines(log.toPath()).size() : 0;
        String focus = Host.focus();
        Behind.swipe(W, H, new float[]{0.375f, 0.5f, 0.625f, 0.5f, 0});
        SystemClock.sleep(200);
        String after = Host.focus();
        Host.focusFront();
        SystemClock.sleep(200);
        List<String> lines = log.exists() ? Files.readAllLines(log.toPath()) : List.of();
        String seen = lines.size() == before + 1 ? lines.get(lines.size() - 1).split(",")[1] : lines.size() - before + " touches";
        return "the game saw: " + seen + "; focus before " + focus + ", after the swipe " + after + ", at the end " + Host.focus();
    }

    private String close() {
        if (display == null) return "nothing to close";
        display.release();
        display = null;
        try { run("am", "force-stop", TESTGAME); } catch (Exception e) { return "failed: " + e; }
        return "closed";
    }

    private static String server() {
        try { return run("pidof", "shizuku_server").trim(); } catch (Exception e) { return "unknown"; }
    }

    private static String run(String... command) throws Exception {
        java.lang.Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder all = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String line; (line = in.readLine()) != null; ) all.append(line).append('\n');
        }
        p.waitFor();
        return all.toString();
    }

    /** For the app, which counts the pictures itself. */
    static int number(java.nio.ByteBuffer pixels, int stride) { return Behind.number(pixels, stride, W, H); }
}
