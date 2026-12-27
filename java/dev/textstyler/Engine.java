package dev.textstyler;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds delimiter pairs in one pass, then renders them. Output is never re-scanned. */
public final class Engine {
    private static final int MAX_DEPTH = 6;
    private static final Pattern LINKS = Pattern.compile(
            "[A-Za-z][A-Za-z0-9+.-]*://\\S+|www\\.\\S+|[\\w.+-]+@[\\w-]+\\.[\\w.-]+");

    private static final class Pair {
        final int start, end;
        final Config.Rule rule;
        final List<Pair> children = new ArrayList<>();
        Pair(int start, Config.Rule rule, int end) { this.start = start; this.rule = rule; this.end = end; }
    }

    private static final class Job {
        String text;
        List<Config.Rule> rules;
        boolean[] blocked, link, drop;
        boolean markComplex, multiline;
    }

    static String format(String text, List<Config.Rule> rules, Config config) {
        Job job = new Job();
        job.text = text;
        job.rules = rules;
        job.markComplex = config.markComplex;
        job.multiline = config.multiline;
        job.blocked = new boolean[text.length()];
        job.link = new boolean[text.length()];
        job.drop = new boolean[text.length()];
        protectLinks(job);
        List<Pair> pairs = new ArrayList<>();
        findLiteralPairs(job, pairs);
        findPairs(job, pairs);
        StringBuilder out = new StringBuilder();
        render(job, 0, text.length(), tree(pairs), Style.NONE, 0, out);
        return out.toString();
    }

    private static void protectLinks(Job job) {
        Matcher m = LINKS.matcher(job.text);
        while (m.find()) {
            int end = m.end();
            boolean trimmed = true;
            while (trimmed) {
                trimmed = false;
                for (Config.Rule r : job.rules) {
                    if (job.text.substring(m.start(), end).endsWith(r.close)) { end -= r.close.length(); trimmed = true; break; }
                }
            }
            for (int i = m.start(); i < end; i++) job.blocked[i] = job.link[i] = true;
        }
    }

    /** Code spans come first, so that nothing inside them is treated as a delimiter. */
    private static void findLiteralPairs(Job job, List<Pair> pairs) {
        for (Config.Rule r : job.rules) {
            if (!r.literal) continue;
            for (int i = job.text.indexOf(r.open); i >= 0; i = job.text.indexOf(r.open, i + 1)) {
                if (!free(job, i, r.open) || escaped(job, i) || !canOpen(job.text, i, r.open, r)) continue;
                int line = job.text.indexOf('\n', i);
                for (int j = job.text.indexOf(r.close, i + r.open.length() + 1); j >= 0; j = job.text.indexOf(r.close, j + 1)) {
                    if (!job.multiline && line >= 0 && j > line) break;
                    if (free(job, j, r.close) && canClose(job.text, j, r.close, r)) {
                        pairs.add(new Pair(i, r, j));
                        for (int k = i; k < j + r.close.length(); k++) job.blocked[k] = true;
                        break;
                    }
                }
            }
        }
    }

    private static void findPairs(Job job, List<Pair> pairs) {
        String s = job.text;
        List<Pair> open = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) == '\n' && !job.multiline) { open.clear(); i++; continue; }
            if (s.charAt(i) == '\\' && !job.blocked[i]) {
                String escaped = delimiterAt(job, i + 1);
                if (escaped != null) { job.drop[i] = true; i += 1 + escaped.length(); continue; }
            }
            String d = delimiterAt(job, i);
            if (d == null) { i++; continue; }
            boolean closed = false;
            for (int k = open.size() - 1; k >= 0 && !closed; k--) {
                Pair p = open.get(k);
                if (p.rule.close.equals(d) && i > p.start + p.rule.open.length() && canClose(s, i, d, p.rule)) {
                    pairs.add(new Pair(p.start, p.rule, i));
                    while (open.size() > k) open.remove(open.size() - 1);
                    closed = true;
                }
            }
            if (!closed) {
                for (Config.Rule r : job.rules) {
                    if (!r.literal && r.open.equals(d) && canOpen(s, i, d, r)) { open.add(new Pair(i, r, -1)); break; }
                }
            }
            i += d.length();
        }
    }

    private static String delimiterAt(Job job, int i) {
        String best = null;
        for (Config.Rule r : job.rules) {
            if (r.literal) continue;
            for (String d : new String[]{r.open, r.close}) {
                if ((best == null || d.length() > best.length()) && job.text.startsWith(d, i) && free(job, i, d)) best = d;
            }
        }
        return best;
    }

    private static boolean free(Job job, int i, String d) {
        for (int k = i; k < i + d.length(); k++) if (k >= job.blocked.length || job.blocked[k]) return false;
        return true;
    }

    private static boolean escaped(Job job, int i) { return i > 0 && job.text.charAt(i - 1) == '\\'; }

    private static boolean canOpen(String s, int i, String d, Config.Rule r) {
        int after = i + d.length();
        if (after >= s.length() || Character.isWhitespace(s.charAt(after))) return false;
        return r.intraword || i == 0 || !isWord(s.codePointBefore(i));
    }

    private static boolean canClose(String s, int i, String d, Config.Rule r) {
        if (i == 0 || Character.isWhitespace(s.charAt(i - 1))) return false;
        int after = i + d.length();
        return r.intraword || after >= s.length() || !isWord(s.codePointAt(after));
    }

    private static boolean isWord(int cp) { return Character.isLetterOrDigit(cp) || Style.isMark(cp); }

    private static List<Pair> tree(List<Pair> pairs) {
        Collections.sort(pairs, new Comparator<Pair>() {
            public int compare(Pair a, Pair b) { return a.start - b.start; }
        });
        List<Pair> roots = new ArrayList<>(), stack = new ArrayList<>();
        for (Pair p : pairs) {
            while (!stack.isEmpty() && stack.get(stack.size() - 1).end < p.start) stack.remove(stack.size() - 1);
            (stack.isEmpty() ? roots : stack.get(stack.size() - 1).children).add(p);
            stack.add(p);
        }
        return roots;
    }

    private static void render(Job job, int from, int to, List<Pair> pairs, Style style, int depth, StringBuilder out) {
        int at = from;
        for (Pair p : pairs) {
            plain(job, at, p.start, style, out);
            pair(job, p, style, depth, out);
            at = p.end + p.rule.close.length();
        }
        plain(job, at, to, style, out);
    }

    private static void pair(Job job, Pair p, Style style, int depth, StringBuilder out) {
        int inner = p.start + p.rule.open.length();
        if (depth >= MAX_DEPTH) { out.append(job.text, p.start, p.end + p.rule.close.length()); return; }
        if (p.rule.wrap) {
            out.append(p.rule.outputOpen);
            render(job, inner, p.end, p.children, style, depth + 1, out);
            out.append(p.rule.outputClose);
            return;
        }
        Style combined = style.plus(p.rule.styles);
        StringBuilder without = new StringBuilder(), with = new StringBuilder();
        render(job, inner, p.end, p.children, style, depth + 1, without);
        render(job, inner, p.end, p.children, combined, depth + 1, with);
        // If nothing could be styled (Bangla, a missing superscript), keep what was typed.
        if (with.toString().equals(without.toString()) || !combined.canStyleAll(without.toString())) {
            out.append(p.rule.open).append(without).append(p.rule.close);
        } else {
            out.append(with);
        }
    }

    /** Text outside delimiters. Links are copied untouched; escape backslashes are dropped. */
    private static void plain(Job job, int from, int to, Style style, StringBuilder out) {
        int i = from;
        while (i < to) {
            boolean link = job.link[i];
            StringBuilder run = new StringBuilder();
            while (i < to && job.link[i] == link) {
                if (!job.drop[i]) run.append(job.text.charAt(i));
                i++;
            }
            out.append(link ? run.toString() : style.apply(run.toString(), job.markComplex));
        }
    }
}
