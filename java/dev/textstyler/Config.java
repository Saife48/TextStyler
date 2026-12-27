package dev.textstyler;

import java.util.*;

/** Parses config.ini. Pure Java, so it runs in tests as well as on the phone. */
public final class Config {
    public static final class Rule {
        String id, open = "", close = "", outputOpen = "", outputClose = "", trigger = "";
        final List<String> styles = new ArrayList<>();
        boolean enabled = true, wrap, intraword, literal, global = true;
    }

    /** What a typed trigger asks for. rules == null means "undo only". */
    static final class Activation {
        final String typed;
        final List<Rule> rules;
        Activation(String typed, List<Rule> rules) { this.typed = typed; this.rules = rules; }
    }

    private static final List<String> STYLES = Arrays.asList("bold", "italic", "bold_italic", "underline",
            "double_underline", "strikethrough", "overline", "superscript", "subscript", "monospace", "sans",
            "sans_bold", "sans_italic", "script", "bold_script", "fraktur", "double_struck", "small_caps", "circled");
    private static final List<String> RULE_KEYS = Arrays.asList("open", "close", "style", "mode", "output_open",
            "output_close", "trigger", "enabled", "intraword", "literal", "global");

    boolean enabled = true, multiline, markComplex;
    String trigger = ";;", undoTrigger = "";
    final List<String> warnings = new ArrayList<>();
    private final Map<String, Map<String, String>> base = new LinkedHashMap<>();
    private final Map<String, Map<String, Map<String, String>>> apps = new HashMap<>();
    private final Set<String> disabledApps = new HashSet<>();
    private final Map<String, List<Rule>> cache = new HashMap<>();

    public static Config parse(String text) {
        Config c = new Config();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        int number = 0;
        for (String raw : text.split("\n")) {
            number++;
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) { c.warnings.add("line " + number + ": no '=' sign"); continue; }
            c.set(line.substring(0, eq).trim(), line.substring(eq + 1).trim(), number);
        }
        c.validate();
        return c;
    }

    private void set(String key, String value, int number) {
        if (key.equals("enabled")) enabled = bool(value);
        else if (key.equals("trigger")) trigger = value;
        else if (key.equals("undo_trigger")) undoTrigger = value;
        else if (key.equals("multiline")) multiline = bool(value);
        else if (key.equals("mark_complex_scripts")) markComplex = bool(value);
        else if (key.equals("keyboards")) { /* read by the native loader */ }
        else if (key.startsWith("rule.")) put(base, key.substring(5), value, number);
        else if (key.startsWith("app.")) {
            String rest = key.substring(4);
            int at = rest.indexOf(".rule.");
            if (at > 0) {
                Map<String, Map<String, String>> app = apps.get(rest.substring(0, at));
                if (app == null) apps.put(rest.substring(0, at), app = new LinkedHashMap<>());
                put(app, rest.substring(at + 6), value, number);
            } else if (rest.endsWith(".enabled")) {
                if (!bool(value)) disabledApps.add(rest.substring(0, rest.length() - 8));
            } else warnings.add("line " + number + ": unknown setting " + key);
        } else warnings.add("line " + number + ": unknown setting " + key);
    }

    private void put(Map<String, Map<String, String>> target, String idAndKey, String value, int number) {
        int dot = idAndKey.lastIndexOf('.');
        String prop = idAndKey.substring(dot + 1);
        if (dot <= 0 || !RULE_KEYS.contains(prop)) { warnings.add("line " + number + ": unknown rule setting " + idAndKey); return; }
        String id = idAndKey.substring(0, dot);
        Map<String, String> rule = target.get(id);
        if (rule == null) target.put(id, rule = new HashMap<>());
        rule.put(prop, value);
    }

    private static boolean bool(String v) {
        return v.equalsIgnoreCase("true") || v.equalsIgnoreCase("yes") || v.equals("1") || v.equalsIgnoreCase("on");
    }

    private Rule build(String id, Map<String, String> p) {
        Rule r = new Rule();
        r.id = id;
        r.open = get(p, "open", "");
        r.close = get(p, "close", r.open);
        r.outputOpen = get(p, "output_open", "");
        r.outputClose = get(p, "output_close", "");
        r.trigger = get(p, "trigger", "");
        for (String s : get(p, "style", "bold").split("\\+")) r.styles.add(s.trim().toLowerCase(Locale.ROOT));
        r.enabled = bool(get(p, "enabled", "true"));
        r.wrap = get(p, "mode", "unicode").equalsIgnoreCase("wrap");
        r.intraword = bool(get(p, "intraword", "false"));
        r.literal = bool(get(p, "literal", "false"));
        r.global = bool(get(p, "global", "true"));
        return r;
    }

    private static String get(Map<String, String> p, String key, String fallback) {
        String v = p.get(key);
        return v == null ? fallback : v;
    }

    /** All usable rules for one app, with its app.<package> overrides applied. */
    List<Rule> rulesFor(String pkg) {
        List<Rule> result = cache.get(pkg);
        if (result != null) return result;
        cache.put(pkg, result = new ArrayList<>());
        if (disabledApps.contains(pkg)) return result;
        Map<String, Map<String, String>> over = apps.get(pkg);
        Set<String> ids = new LinkedHashSet<>(base.keySet());
        if (over != null) ids.addAll(over.keySet());
        for (String id : ids) {
            Map<String, String> p = new HashMap<>();
            if (base.containsKey(id)) p.putAll(base.get(id));
            if (over != null && over.containsKey(id)) p.putAll(over.get(id));
            Rule r = build(id, p);
            if (r.enabled && !r.open.isEmpty() && !r.close.isEmpty()) result.add(r);
        }
        return result;
    }

    int maxTriggerLength() {
        int max = Math.max(trigger.length(), undoTrigger.length());
        for (Rule r : rulesFor("")) max = Math.max(max, r.trigger.length());
        for (String app : apps.keySet()) for (Rule r : rulesFor(app)) max = Math.max(max, r.trigger.length());
        return max;
    }

    /** The longest trigger that the text ends with, or null. One trailing space is tolerated. */
    Activation match(String tail, String pkg) {
        Activation a = matchExact(tail, pkg);
        if (a == null && tail.endsWith(" ")) {
            a = matchExact(tail.substring(0, tail.length() - 1), pkg);
            if (a != null) a = new Activation(a.typed + " ", a.rules);
        }
        return a;
    }

    private Activation matchExact(String tail, String pkg) {
        List<Rule> rules = rulesFor(pkg);
        if (rules.isEmpty()) return null;
        String best = "";
        List<Rule> chosen = null;
        if (!trigger.isEmpty() && tail.endsWith(trigger)) {
            best = trigger;
            chosen = new ArrayList<>();
            for (Rule r : rules) if (r.global) chosen.add(r);
        }
        for (Rule r : rules) {
            if (r.trigger.length() > best.length() && tail.endsWith(r.trigger)) {
                best = r.trigger;
                chosen = Collections.singletonList(r);
            }
        }
        if (undoTrigger.length() > best.length() && tail.endsWith(undoTrigger)) return new Activation(undoTrigger, null);
        return best.isEmpty() ? null : new Activation(best, chosen);
    }

    private void validate() {
        if (trigger.isEmpty()) warnings.add("trigger is empty, so only per-rule triggers work");
        Map<String, String> seen = new HashMap<>();
        for (String id : base.keySet()) {
            Rule r = build(id, base.get(id));
            if (!r.enabled) continue;
            if (r.open.isEmpty()) warnings.add("rule " + id + ": no 'open' delimiter");
            if (r.open.length() > 8 || r.close.length() > 8) warnings.add("rule " + id + ": delimiter is very long");
            for (String s : r.styles) if (!r.wrap && !STYLES.contains(s)) warnings.add("rule " + id + ": unknown style '" + s + "'");
            String other = seen.put(r.open, id);
            if (other != null && !r.open.isEmpty()) warnings.add("rules " + other + " and " + id + " both open with " + r.open);
            int early = trigger.isEmpty() ? -1 : r.trigger.indexOf(trigger);
            if (early >= 0 && early < r.trigger.length() - trigger.length())
                warnings.add("rule " + id + ": its trigger contains the main trigger first, so it can never be typed");
        }
        if (base.isEmpty()) warnings.add("no rules defined");
    }

    String describe() {
        StringBuilder out = new StringBuilder("trigger: " + trigger + "\n");
        for (Rule r : rulesFor("")) out.append("  ").append(r.id).append("  ").append(r.open).append("text")
                .append(r.close).append("  ").append(r.styles).append(r.wrap ? " (wrap)" : "").append('\n');
        return out.toString();
    }
}
