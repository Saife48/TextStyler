package dev.textstyler;

/** Decides what to change in the text field. It knows nothing about Android. */
final class Controller {
    interface Editor {
        String textBeforeCursor(int max);
        /** Delete characters before the cursor, then insert. False if it was not safe to edit. */
        boolean replace(int delete, String insert);
    }

    private static final int WINDOW = 4000;
    private final Config config;
    private final int probe;
    private String undoBefore, undoAfter, undoOwner;

    Controller(Config config) {
        this.config = config;
        this.probe = config.maxTriggerLength() + 1;
    }

    /** Call after the text may have changed. Returns true if it edited the field. */
    boolean onInput(Editor editor, String pkg, String owner) {
        String tail = editor.textBeforeCursor(probe);
        if (tail == null) return false;
        Config.Activation activation = config.match(tail, pkg);
        if (activation == null) return false;
        String all = editor.textBeforeCursor(WINDOW + probe);
        if (all == null || !all.endsWith(activation.typed)) return false;
        String body = all.substring(0, all.length() - activation.typed.length());

        // Trigger typed again right after formatting: put the original back.
        if (undoAfter != null && owner.equals(undoOwner) && body.endsWith(undoAfter)) {
            int same = commonPrefix(undoBefore, undoAfter);
            if (!editor.replace(undoAfter.length() - same + activation.typed.length(), undoBefore.substring(same))) return false;
            undoBefore = undoAfter = undoOwner = null;
            return true;
        }
        if (activation.rules == null) return false;

        String result = Engine.format(body, activation.rules, config);
        if (result.equals(body)) return false; // nothing matched: leave the trigger as typed
        int same = commonPrefix(body, result);
        if (!editor.replace(all.length() - same, result.substring(same))) return false;
        undoBefore = body;
        undoAfter = result;
        undoOwner = owner;
        return true;
    }

    /** Length of the shared start, never splitting a surrogate pair. */
    static int commonPrefix(String a, String b) {
        int n = 0, max = Math.min(a.length(), b.length());
        while (n < max && a.charAt(n) == b.charAt(n)) n++;
        if (n > 0 && Character.isHighSurrogate(a.charAt(n - 1))) n--;
        return n;
    }
}
