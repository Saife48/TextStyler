package dev.textstyler;

import java.nio.file.Files;
import java.nio.file.Paths;

/** check <config>  |  format <config> <text> [app.package] */
public final class Cli {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("usage: check <config> | format <config> <text> [package]");
            System.exit(2);
        }
        Config config = Config.parse(new String(Files.readAllBytes(Paths.get(args[1])), "UTF-8"));
        for (String warning : config.warnings) System.out.println("warning: " + warning);
        if (args[0].equals("format") && args.length > 2) {
            String pkg = args.length > 3 ? args[3] : "";
            System.out.println(Engine.format(args[2], config.rulesFor(pkg), config));
        } else {
            System.out.print(config.describe());
            System.out.println(config.warnings.size() + " warning(s)");
        }
    }
}
