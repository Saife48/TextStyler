package dev.textstyler;

import android.app.Dialog;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.InputType;
import android.util.Log;
import android.view.MotionEvent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Runs inside the keyboard's process. It uses no method hooking:
 * 1. finds the InputMethodService when Android creates it,
 * 2. watches for a finger lifting off the keyboard window,
 * 3. then asks the text field whether it now ends with the trigger.
 * Typed text is never logged or stored, apart from the one in-memory undo step.
 */
public final class Agent implements Handler.Callback, Runnable {
    private static final String TAG = "TextStyler";

    private final Controller controller;
    private final boolean debug;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<InputMethodService, Boolean> attached = new WeakHashMap<>();
    private Handler.Callback previous;
    private Object activityThread;
    private Field services;

    private Agent(Config config, boolean debug) {
        this.controller = new Controller(config);
        this.debug = debug;
    }

    /** Called by the native loader on the main thread. */
    public static void start(byte[] configBytes, boolean debug) {
        try {
            Config config = Config.parse(new String(configBytes, "UTF-8"));
            if (config.enabled) new Agent(config, debug).install();
        } catch (Throwable t) {
            Log.e(TAG, "start failed", t);
        }
    }

    private void install() throws Exception {
        Class<?> type = Class.forName("android.app.ActivityThread");
        activityThread = type.getMethod("currentActivityThread").invoke(null);
        Field handlerField = type.getDeclaredField("mH");
        handlerField.setAccessible(true);
        Object lifecycle = handlerField.get(activityThread);
        services = type.getDeclaredField("mServices");
        services.setAccessible(true);
        Field callback = Handler.class.getDeclaredField("mCallback");
        callback.setAccessible(true);
        previous = (Handler.Callback) callback.get(lifecycle);
        callback.set(lifecycle, this);
        main.post(this);
    }

    /** Sees service lifecycle messages before Android handles them. */
    @Override
    public boolean handleMessage(Message message) {
        main.post(this); // look again once Android has finished this message
        return previous != null && previous.handleMessage(message);
    }

    @Override
    public void run() {
        try {
            for (Object service : ((Map<?, ?>) services.get(activityThread)).values()) {
                if (service instanceof InputMethodService && !attached.containsKey(service)) {
                    attach((InputMethodService) service);
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "service scan failed", t);
        }
    }

    private void attach(InputMethodService ims) {
        Dialog dialog = ims.getWindow();
        final Window window = dialog == null ? null : dialog.getWindow();
        if (window == null) return;
        final Watcher watcher = new Watcher(ims);
        watcher.wrap(window);
        window.getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        watcher.wrap(window); // in case the keyboard replaced the callback
                    }
                });
        attached.put(ims, Boolean.TRUE);
        Log.i(TAG, "attached to keyboard");
    }

    private final class Watcher implements Runnable, Controller.Editor {
        private final InputMethodService ims;
        private Object installed;
        private InputConnection connection;

        Watcher(InputMethodService ims) {
            this.ims = ims;
        }

        void wrap(Window window) {
            final Window.Callback target = window.getCallback();
            if (target == null || target == installed) return;
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object self, Method method, Object[] args) throws Throwable {
                    if (method.getDeclaringClass() == Object.class) {
                        if (method.getName().equals("equals")) return self == args[0];
                        if (method.getName().equals("hashCode")) return System.identityHashCode(self);
                        return "TextStylerCallback";
                    }
                    Object result;
                    try {
                        result = method.invoke(target, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                    if (method.getName().equals("dispatchTouchEvent") && args[0] instanceof MotionEvent) {
                        int action = ((MotionEvent) args[0]).getActionMasked();
                        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                            // The keyboard may commit the key a little after the finger lifts.
                            main.postDelayed(Watcher.this, 60);
                            main.postDelayed(Watcher.this, 350);
                        }
                    }
                    return result;
                }
            };
            installed = Proxy.newProxyInstance(Agent.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, handler);
            window.setCallback((Window.Callback) installed);
        }

        @Override
        public void run() {
            try {
                connection = ims.getCurrentInputConnection();
                EditorInfo info = ims.getCurrentInputEditorInfo();
                if (connection == null || info == null || isSensitive(info.inputType)) return;
                boolean changed = controller.onInput(this, String.valueOf(info.packageName),
                        info.packageName + "/" + info.fieldId);
                if (changed && debug) Log.d(TAG, "edited the text field");
            } catch (Throwable t) {
                Log.e(TAG, "formatting failed", t);
            } finally {
                connection = null;
            }
        }

        @Override
        public String textBeforeCursor(int max) {
            CharSequence text = connection.getTextBeforeCursor(max, 0);
            return text == null ? null : text.toString();
        }

        @Override
        public boolean replace(int delete, String insert) {
            CharSequence selected = connection.getSelectedText(0);
            if (selected != null && selected.length() > 0) return false;
            connection.beginBatchEdit();
            try {
                connection.finishComposingText(); // deleteSurroundingText skips composing text
                connection.deleteSurroundingText(delete, 0);
                connection.commitText(insert, 1);
            } finally {
                connection.endBatchEdit();
            }
            return true;
        }
    }

    /** Password fields and raw key-event fields are never read. */
    private static boolean isSensitive(int type) {
        if (type == InputType.TYPE_NULL) return true;
        int kind = type & InputType.TYPE_MASK_CLASS;
        int variation = type & InputType.TYPE_MASK_VARIATION;
        if (kind == InputType.TYPE_CLASS_NUMBER) return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        return kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD);
    }
}
