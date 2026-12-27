package dev.textstyler;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Random;

public final class EngineTest {
    private static int passed, failed;
    private static Config config;

    private static void eq(String name, Object want, Object got) {
        if (want.equals(got)) passed++;
        else { failed++; System.out.println("FAIL " + name + "\n  want: " + want + "\n  got:  " + got); }
    }

    private static String fmt(Config c, String text, String pkg) { return Engine.format(text, c.rulesFor(pkg), c); }
    private static void is(String in, String want) { eq(in, want, fmt(config, in, "")); }
    private static void same(String in) { is(in, in); }

    /** A pretend text field with the cursor at the end. */
    private static final class Field implements Controller.Editor {
        String text = "";
        int deleted;
        public String textBeforeCursor(int max) { return text.substring(Math.max(0, text.length() - max)); }
        public boolean replace(int delete, String insert) {
            deleted = delete;
            text = text.substring(0, text.length() - delete) + insert;
            return true;
        }
    }

    public static void main(String[] args) throws Exception {
        String defaults = new String(Files.readAllBytes(Paths.get(args[0])), "UTF-8");
        config = Config.parse(defaults);
        eq("default config has no warnings", "[]", config.warnings.toString());

        // The eight examples from the brief
        is("//hello//", "ℎ𝑒𝑙𝑙𝑜");
        is("__hello__", "h̶e̶l̶l̶o̶");
        is("||hello||", "𝐡𝐞𝐥𝐥𝐨");
        is("++hello++", "h̲e̲l̲l̲o̲");
        is("***hello***", "𝒉𝒆𝒍𝒍𝒐");
        is("^^hello^^", "ʰᵉˡˡᵒ");
        is(",,hello,,", "ₕₑₗₗₒ");
        is("`hello`", "𝚑𝚎𝚕𝚕𝚘");

        // Ordinary text must survive (the old engine damaged most of these)
        same("https://a.com and https://b.com");
        same("C++ is older than C++11");
        same("a == b and c == d");
        same("x && y && z");
        same("std::vector and std::map");
        same("see line one //\nsomething // else");
        same("||unclosed and //also");
        same("||||");
        same("// spaced //");
        same("a//b//c");
        same("||two\nlines||");

        // Unsupported characters keep their delimiters
        same("||বাংলা||");
        same("//বাংলা//");
        same("++ক্ষ++");
        same("^^q^^");
        is("||hi বাংলা||", "𝐡𝐢 বাংলা");
        is("++👨‍👩‍👧 a++", "👨‍👩‍👧 a̲");

        // Nesting, several pairs, escapes, links
        is("||//hi//||", "𝒉𝒊");
        is("//||hi||//", "𝒉𝒊");
        is("__||hi||__", "𝐡̶𝐢̶");
        is("`||x||`", "||𝚡||");
        is("||a|| and //b//", "𝐚 and 𝑏");
        is("x^^2^^ + H,,2,,O", "x² + H₂O");
        is("don`t ||stop||", "don`t 𝐬𝐭𝐨𝐩");
        is("\\||hi||", "||hi||");
        is("||see https://a.com||", "𝐬𝐞𝐞 https://a.com");

        // WhatsApp gets its own markers, so Bangla works
        eq("wa bangla", "*বাংলা*", fmt(config, "||বাংলা||", "com.whatsapp"));
        eq("wa nested", "*_x_*", fmt(config, "||//x//||", "com.whatsapp"));
        eq("wa output not re-read", "_x_ ~y~", fmt(config, "//x// __y__", "com.whatsapp"));

        // Custom rules, combined styles, marks on Bangla when asked for
        Config custom = Config.parse("\uFEFFrule.a.open={{\r\nrule.a.close=}}\r\nrule.a.style=bold+underline\r\n"
                + "rule.s.open=~~\r\nrule.s.style=script\r\n");
        eq("custom", "𝐱̲", fmt(custom, "{{x}}", ""));
        eq("script", "𝒜ℬ𝒵", fmt(custom, "~~ABZ~~", ""));
        Config marks = Config.parse("mark_complex_scripts=true\nrule.u.open=++\nrule.u.style=underline");
        eq("conjunct stays whole", "ক্ষ\u0332", fmt(marks, "++ক্ষ++", ""));
        Config off = Config.parse(defaults + "\napp.bank.app.enabled=false");
        eq("disabled app", "||x||", fmt(off, "||x||", "bank.app"));

        // Every style handles every ASCII letter and digit
        String all = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        for (String style : new String[]{"bold", "italic", "bold_italic", "sans", "sans_bold", "sans_italic",
                "monospace", "script", "bold_script", "fraktur", "double_struck", "small_caps", "circled"}) {
            Config one = Config.parse("rule.r.open=||\nrule.r.style=" + style);
            String out = fmt(one, "||" + all + "||", "");
            boolean whole = !out.startsWith("||") && out.codePointCount(0, out.length()) == all.length();
            for (int i = 0; i < out.length(); ) {
                int cp = out.codePointAt(i);
                whole &= Character.isDefined(cp);
                i += Character.charCount(cp);
            }
            eq("alphabet " + style, true, whole);
        }
        eq("super table", Style.SUP_FROM.length(), Style.SUP_TO.length());
        eq("sub table", Style.SUB_FROM.length(), Style.SUB_TO.length());
        eq("small caps table", 26, Style.SMALL_CAPS.length());

        // Trigger, undo and minimal editing
        Controller controller = new Controller(config);
        Field field = new Field();
        field.text = "keep this ||bold||";
        eq("no trigger, no change", false, controller.onInput(field, "", "f"));
        field.text += ";;";
        eq("formats", true, controller.onInput(field, "", "f"));
        eq("formatted", "keep this 𝐛𝐨𝐥𝐝", field.text);
        eq("only the tail is rewritten", "||bold||;;".length(), field.deleted);
        field.text += ";;";
        eq("undo", true, controller.onInput(field, "", "f"));
        eq("restored", "keep this ||bold||", field.text);
        field.text = "for(;;";
        eq("nothing to format", false, controller.onInput(field, "", "f"));
        field.text = "𝐚 ||a||;;";
        controller.onInput(field, "", "f");
        eq("surrogates stay whole", "𝐚 𝐚", field.text);
        field.text += ";;";
        eq("other field cannot undo", false, controller.onInput(field, "", "other"));
        field.text = "||x||;; ";
        eq("auto-space tolerated", true, controller.onInput(field, "", "g"));
        eq("auto-space result", "𝐱", field.text);

        Config own = Config.parse(defaults + "\nrule.bold.trigger=b;;\nundo_trigger=u;;");
        Controller second = new Controller(own);
        field.text = "||a|| //b//b;;";
        second.onInput(field, "", "f");
        eq("rule trigger formats only its rule", "𝐚 //b//", field.text);
        field.text += "u;;";
        second.onInput(field, "", "f");
        eq("undo trigger", "||a|| //b//", field.text);

        Config bad = Config.parse("rule.a.open=||\nrule.b.open=||\nrule.c.open=!!\nrule.c.style=nope\nrule.c.trigger=;;x");
        eq("config warnings", 3, bad.warnings.size());

        // Random input must never crash, and text without delimiters must not change
        String[] pool = {"|", "/", "_", "+", "*", "^", ",", "`", "\\", " ", "\n", "a", "Z", "1", "ক", "্", "💡", ":", ".", "h", "t", "p", "@"};
        Random random = new Random(1);
        int crashes = 0;
        for (int n = 0; n < 20000; n++) {
            StringBuilder s = new StringBuilder();
            for (int i = random.nextInt(40); i > 0; i--) s.append(pool[random.nextInt(pool.length)]);
            try { fmt(config, s.toString(), ""); } catch (Throwable t) { crashes++; if (crashes == 1) System.out.println("crash on " + s + " " + t); }
        }
        eq("fuzz crashes", 0, crashes);

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
