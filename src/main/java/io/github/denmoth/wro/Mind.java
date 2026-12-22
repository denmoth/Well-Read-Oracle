package io.github.denmoth.wro;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.Character.UnicodeScript;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** The model while it is needed, with the languages that are needed. */
final class Mind {
    private static final Path HOME = Engine.HOME.resolve("model");
    /** Closing waits for those who read. */
    private static final ReadWriteLock LOCK = new ReentrantReadWriteLock();
    private static final ScheduledExecutorService KEEPER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Well-Read Oracle model");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean WAKING = new AtomicBoolean();
    private static volatile Model model;
    private static Vocabulary.Need loaded;
    private static int loadedThreads;
    /** Null until a world is entered. */
    private static volatile Vocabulary.Need need;
    private static volatile boolean broken;
    private static volatile long lastUsed;

    static {
        KEEPER.scheduleWithFixedDelay(Mind::sleepIfIdle, 20, 20, TimeUnit.SECONDS);
    }

    private Mind() {
    }

    static boolean isAwake() {
        return model != null;
    }

    private static boolean isOff() {
        return broken || !Settings.MODEL.get();
    }

    /** Loads in the background if it is not here. */
    static void wake() {
        lastUsed = System.nanoTime();
        if (model == null && need != null && !isOff() && WAKING.compareAndSet(false, true)) {
            KEEPER.execute(() -> {
                try {
                    load();
                } finally {
                    WAKING.set(false);
                }
            });
        }
    }

    /** Null while the model sleeps. */
    static float[] question(String text) {
        learn(text);
        if (!LOCK.readLock().tryLock()) {
            return null;
        }
        try {
            return model == null || isOff() ? null : model.question(text);
        } catch (Exception e) {
            WellReadOracle.LOGGER.warn("The model did not get the question: {}", e.toString());
            return null;
        } finally {
            LOCK.readLock().unlock();
        }
    }

    /** Waits for the model. Null if it does not work. */
    static float[] passage(String text) {
        while (!isOff()) {
            lastUsed = System.nanoTime();
            LOCK.readLock().lock();
            try {
                if (model != null) {
                    return model.passage(text);
                }
            } catch (Exception e) {
                WellReadOracle.LOGGER.error("The model can't read, the search goes by words only", e);
                broken = true;
                return null;
            } finally {
                LOCK.readLock().unlock();
            }
            load();
        }
        return null;
    }

    private static void load() {
        LOCK.writeLock().lock();
        try {
            Vocabulary.Need now = need;
            if (isOff() || model != null && now.equals(loaded) && loadedThreads == Settings.THREADS.get()) {
                return;
            }
            close();
            long start = System.nanoTime();
            Path tokenizer = HOME.resolve(now.name() + ".json");
            Path weights = HOME.resolve(now.name() + ".onnx");
            if (!Files.exists(tokenizer) || !Files.exists(weights)) {
                int pieces = Vocabulary.cut(() -> open("tokenizer.json"), () -> open("model.onnx"), now, tokenizer, weights);
                WellReadOracle.LOGGER.info("The model is cut to {} pieces of words, {}", pieces, now);
                forgetOthers(now.name());
            }
            loadedThreads = Settings.THREADS.get();
            model = new Model(tokenizer, weights, loadedThreads);
            loaded = now;
            Engine.askAgain();
            WellReadOracle.LOGGER.info("The model is loaded in {} ms", (System.nanoTime() - start) / 1_000_000);
        } catch (Exception | LinkageError e) {
            broken = true;
            WellReadOracle.LOGGER.error("The model does not work here, the search goes by words only", e);
        } finally {
            LOCK.writeLock().unlock();
        }
    }

    private static InputStream open(String name) throws IOException {
        InputStream file = Mind.class.getResourceAsStream("/well_read_oracle/" + name);
        if (file == null) {
            throw new IOException("no " + name + " in the jar");
        }
        return file;
    }

    private static void forgetOthers(String name) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(HOME)) {
            for (Path file : files) {
                if (!file.getFileName().toString().startsWith(name + ".")) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    private static void sleepIfIdle() {
        try {
            int minutes = Settings.SLEEP_MINUTES.get();
            boolean idle = minutes > 0 && System.nanoTime() - lastUsed > TimeUnit.MINUTES.toNanos(minutes);
            if (model != null && (idle || !Settings.MODEL.get())) {
                LOCK.writeLock().lock();
                try {
                    close();
                    WellReadOracle.LOGGER.info("The model sleeps");
                } finally {
                    LOCK.writeLock().unlock();
                }
            }
        } catch (RuntimeException e) {
            WellReadOracle.LOGGER.warn("Can't put the model to sleep: {}", e.toString());
        }
    }

    private static void close() {
        if (model != null) {
            model.close();
            model = null;
        }
    }

    // languages

    /** By the language of the game, the settings and what was learned. */
    static void chooseLanguages() {
        Set<UnicodeScript> scripts = EnumSet.noneOf(UnicodeScript.class);
        if (Settings.ONLY_NEEDED.get()) {
            Set<String> codes = new HashSet<>(Settings.EXTRA.get());
            codes.add(Minecraft.getInstance().getLanguageManager().getSelected());
            codes.forEach(code -> scripts.addAll(scriptsOfLanguage(code)));
            for (String learned : Settings.LEARNED.get()) {
                try {
                    scripts.add(UnicodeScript.forName(learned));
                } catch (IllegalArgumentException e) {
                    WellReadOracle.LOGGER.warn("There is no writing system {}", learned);
                }
            }
        }
        need(scripts, !Settings.ONLY_NEEDED.get());
    }

    private static void need(Set<UnicodeScript> scripts, boolean everything) {
        // these are always written together
        if (scripts.contains(UnicodeScript.HIRAGANA) || scripts.contains(UnicodeScript.KATAKANA)) {
            scripts.addAll(Set.of(UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HAN));
        }
        need = everything ? Vocabulary.Need.EVERYTHING : new Vocabulary.Need(false, Set.copyOf(scripts));
        if (model != null) {
            KEEPER.execute(Mind::load);
        }
    }

    private static Set<UnicodeScript> scriptsOfLanguage(String code) {
        ResourceLocation id = ResourceLocation.tryParse("minecraft:lang/" + code.toLowerCase(Locale.ROOT) + ".json");
        Resource file = id == null ? null : Minecraft.getInstance().getResourceManager().getResource(id).orElse(null);
        if (file == null) {
            // English is not listed by some packs, and it needs nothing
            WellReadOracle.LOGGER.warn("The game has no language {}", code);
            return Set.of();
        }
        Map<UnicodeScript, Integer> scripts = new EnumMap<>(UnicodeScript.class);
        int all = 0;
        try (Reader in = new InputStreamReader(file.open(), StandardCharsets.UTF_8)) {
            for (JsonElement line : JsonParser.parseReader(in).getAsJsonObject().asMap().values()) {
                String text = line.getAsString();
                all += text.length();
                text.codePoints().forEach(c -> Vocabulary.scriptsOf(Character.toString(c)).forEach(script -> scripts.merge(script, 1, Integer::sum)));
            }
        } catch (IOException | RuntimeException e) {
            WellReadOracle.LOGGER.warn("Can't read the language {}: {}", code, e.toString());
        }
        // a name of a song with a foreign letter does not count
        int enough = all / 300;
        scripts.values().removeIf(count -> count <= enough);
        return scripts.keySet();
    }

    /** Someone asks in a language that was cut out: it is needed after all. */
    private static void learn(String question) {
        Vocabulary.Need now = need;
        if (now == null || isOff() || !Settings.REMEMBER.get() || now.covers(question)) {
            return;
        }
        Set<UnicodeScript> news = Vocabulary.scriptsOf(question);
        news.removeAll(now.scripts());
        WellReadOracle.LOGGER.info("Learned from a question: {}", news);
        Set<UnicodeScript> all = Vocabulary.scriptsOf(question);
        all.addAll(now.scripts());
        need(all, false);
        KEEPER.execute(() -> {
            Set<String> learned = new TreeSet<>(Settings.LEARNED.get());
            news.forEach(script -> learned.add(script.name()));
            Settings.LEARNED.set(List.copyOf(learned));
            Settings.SPEC.save();
        });
    }
}
