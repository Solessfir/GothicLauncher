import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Injects several fingers at once, which "adb shell input" cannot do and SELinux denies to sendevent.
 * Arguments: d ID X Y (down), m ID X Y (move), u ID (up), w MS (wait), s FILE (screenshot), in landscape screencap pixels.
 */
public final class MultiTouch {
    private static final List<float[]> fingers = new ArrayList<>();
    private static Object manager;
    private static Method inject;
    private static long downTime;

    public static void main(String[] a) throws Exception {
        Class<?> c;
        try {
            c = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException e) {
            c = Class.forName("android.hardware.input.InputManager");
        }
        manager = c.getMethod("getInstance").invoke(null);
        inject = c.getMethod("injectInputEvent", InputEvent.class, int.class);
        for (int i = 0; i < a.length; ) {
            switch (a[i++]) {
                case "d":
                    fingers.add(new float[] {Integer.parseInt(a[i++]), Float.parseFloat(a[i++]), Float.parseFloat(a[i++])});
                    if (fingers.size() == 1) downTime = SystemClock.uptimeMillis();
                    send(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, fingers.size() - 1);
                    break;
                case "m": {
                    float[] f = fingers.get(find(a[i++]));
                    f[1] = Float.parseFloat(a[i++]);
                    f[2] = Float.parseFloat(a[i++]);
                    send(MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, 0);
                    break;
                }
                case "u": {
                    int at = find(a[i++]);
                    send(MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, at);
                    fingers.remove(at);
                    break;
                }
                case "w":
                    Thread.sleep(Long.parseLong(a[i++]));
                    break;
                case "s":
                    new ProcessBuilder("screencap", "-p", a[i++]).start().waitFor();
                    break;
                default:
                    throw new IllegalArgumentException(a[i - 1]);
            }
        }
    }

    private static int find(String id) {
        for (int i = 0; i < fingers.size(); ++i)
            if ((int) fingers.get(i)[0] == Integer.parseInt(id)) return i;
        throw new IllegalArgumentException("No finger " + id);
    }

    private static void send(int single, int multi, int index) throws Exception {
        int n = fingers.size();
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] at = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; ++i) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = (int) fingers.get(i)[0];
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            at[i] = new MotionEvent.PointerCoords();
            at[i].x = fingers.get(i)[1];
            at[i].y = fingers.get(i)[2];
            at[i].pressure = 1;
            at[i].size = 1;
        }
        int action = n == 1 ? single : multi | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        MotionEvent e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, n, ids, at, 0, 0, 1, 1, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0);
        inject.invoke(manager, e, 2);
        e.recycle();
    }
}
