package io.github.denmoth.wro;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec.BooleanValue;
import net.neoforged.neoforge.common.ModConfigSpec.ConfigValue;
import net.neoforged.neoforge.common.ModConfigSpec.DoubleValue;
import net.neoforged.neoforge.common.ModConfigSpec.IntValue;

import java.util.List;

/** Everything here can be changed while playing. */
final class Settings {
    static final ModConfigSpec SPEC;
    static final IntValue RESULTS;
    static final DoubleValue WORDS;
    static final BooleanValue PONDER;
    static final BooleanValue ITEMS;
    static final BooleanValue RECIPES;
    static final BooleanValue BOOKS;
    static final BooleanValue MODS;
    static final BooleanValue OTHER_WIKIS;
    static final ConfigValue<List<? extends String>> HIDDEN_MODS;
    static final BooleanValue ONLINE;
    static final BooleanValue GITHUB_WIKIS;
    static final IntValue WIKI_PAGES;
    static final IntValue DAYS;
    static final BooleanValue MODEL;
    static final IntValue THREADS;
    static final IntValue SLEEP_MINUTES;
    static final BooleanValue ONLY_NEEDED;
    static final ConfigValue<List<? extends String>> EXTRA;
    static final BooleanValue REMEMBER;
    static final ConfigValue<List<? extends String>> LEARNED;

    static {
        ModConfigSpec.Builder config = new ModConfigSpec.Builder();

        config.comment("How answers are chosen").push("search");
        RESULTS = config.comment("Answers to show").defineInRange("results", 15, 3, 50);
        WORDS = config.comment("How much the words of the question matter next to its meaning. 0 is meaning only.").defineInRange("words", 0.25, 0, 1);
        config.pop();

        config.comment("What there is to look through").push("pages");
        PONDER = config.comment("Ponder scenes").define("ponder", true);
        ITEMS = config.comment("Items and blocks").define("items", true);
        RECIPES = config.comment("How to get items and what they are used for").define("recipes", true);
        BOOKS = config.comment("Manuals, bestiaries and other books of mods").define("books", true);
        MODS = config.comment("Pages about the mods themselves").define("mods", true);
        OTHER_WIKIS = config.comment("Wikis that mods bring for Oracle Index").define("other_wikis", true);
        HIDDEN_MODS = config.comment("Ids of mods without pages, for example those you play without").defineListAllowEmpty("hidden_mods", List.of(), () -> "", Settings::isText);
        config.pop();

        config.comment("Pages about mods from the internet").push("internet");
        ONLINE = config.comment("Descriptions of your mods from Modrinth. It is sent the hashes of the mod files, as launchers do, and nothing else.").define("online", true);
        GITHUB_WIKIS = config.comment("Wikis of these mods, if they are on GitHub").define("github_wikis", true);
        WIKI_PAGES = config.comment("Pages to take from one wiki at most").defineInRange("wiki_pages", 40, 1, 200);
        DAYS = config.comment("Days before asking again").defineInRange("days", 7, 1, 365);
        config.pop();

        config.comment("The part that understands questions").push("model");
        MODEL = config.comment("Without it pages are found by words only, and it takes no memory").define("enabled", true);
        THREADS = config.comment("Processor threads for reading pages. A big pack takes about five minutes the first time, then only what changed is read. More is faster and takes more FPS meanwhile.").defineInRange("threads", 1, 1, 16);
        SLEEP_MINUTES = config.comment("Minutes without questions before the model leaves the memory. It is back in a moment when you open the search. 0 keeps it always.").defineInRange("sleep_minutes", 2, 0, 600);
        config.pop();

        config.comment("The model knows about a hundred languages. Those nobody uses here only take memory.").push("languages");
        ONLY_NEEDED = config.comment("Keep English, the language of the game and those below. Off keeps all, it takes about 220 MB more.").define("only_needed", true);
        EXTRA = config.comment("Languages you ask in besides the language of the game, by their codes: uk_ua, de_de, ja_jp").defineListAllowEmpty("extra", List.of(), () -> "", Settings::isText);
        REMEMBER = config.comment("Learn a language when a question is asked in it").define("remember", true);
        LEARNED = config.comment("Writing systems learned that way, LATIN means letters like é and ß. Empty the list to forget them.").defineListAllowEmpty("learned", List.of(), () -> "", Settings::isText);
        config.pop();

        SPEC = config.build();
    }

    private Settings() {
    }

    private static boolean isText(Object value) {
        return value instanceof String;
    }
}
