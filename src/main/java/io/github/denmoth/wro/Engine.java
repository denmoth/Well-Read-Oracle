package io.github.denmoth.wro;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.fml.loading.FMLPaths;
import rearth.oracle.SemanticSearch.SearchResult;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Puts pages together, reads them with the model in the background and answers questions meanwhile. */
public final class Engine {
    private static final int SAVE_EVERY = 4000;
    static final Path HOME = FMLPaths.GAMEDIR.get().resolve(WellReadOracle.ID);

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Well-Read Oracle");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final AtomicInteger ORDER = new AtomicInteger();
    private static List<RecipeHolder<?>> recipes;
    private static RegistryAccess registries;
    private static volatile Index index;
    /** The model has just come: Oracle Index asks again when it sees the search become ready. */
    private static volatile boolean askAgain;
    private static Map<Memory.Key, short[]> memory;

    private Engine() {
    }

    /** Asked every frame while the search is open. */
    public static boolean isReady() {
        Mind.wake();
        if (askAgain) {
            askAgain = false;
            return false;
        }
        return index != null;
    }

    static void askAgain() {
        askAgain = true;
    }

    /** Whether the model is in the memory. */
    public static boolean isAwake() {
        return Mind.isAwake();
    }

    /** Pages read by the model and pages in all. */
    public static int[] progress() {
        Index now = index;
        if (now == null) {
            return new int[]{0, 0};
        }
        int read = 0;
        for (short[] direction : now.directions) {
            if (direction != null) {
                read++;
            }
        }
        return new int[]{read, now.directions.length};
    }

    static synchronized void rebuild(List<RecipeHolder<?>> newRecipes, RegistryAccess newRegistries) {
        recipes = newRecipes;
        registries = newRegistries;
        rebuild();
    }

    /** Nothing to do before the first world. */
    static synchronized void rebuild() {
        if (recipes == null) {
            return;
        }
        int order = ORDER.incrementAndGet();
        List<RecipeHolder<?>> theseRecipes = recipes;
        RegistryAccess theseRegistries = registries;
        WORKER.execute(() -> {
            if (order != ORDER.get()) {
                return;
            }
            try {
                long start = System.nanoTime();
                Mind.chooseLanguages();
                Library library = Library.collect(theseRecipes, theseRegistries, Web.saved());
                if (order != ORDER.get()) {
                    return;
                }
                WellReadOracle.LOGGER.info("{} pages collected in {} ms", library.size(), (System.nanoTime() - start) / 1_000_000);
                publish(library, order);
                if (Settings.ONLINE.get() && Settings.MODS.get() && order == ORDER.get() && Web.update()) {
                    publish(Library.collect(theseRecipes, theseRegistries, Web.saved()), order);
                }
            } catch (Throwable e) {
                WellReadOracle.LOGGER.error("Can't put the pages together", e);
            }
        });
    }

    private static void publish(Library library, int order) {
        Index next = new Index(library.forSearch());
        if (memory == null) {
            memory = Memory.load(HOME.resolve("memory.bin"));
        }
        List<Integer> unread = new ArrayList<>();
        Memory.Key[] keys = new Memory.Key[next.pieces.size()];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = Memory.Key.of(next.pieces.get(i).forModel());
            next.directions[i] = memory.get(keys[i]);
            if (next.directions[i] == null) {
                unread.add(i);
            }
        }
        Library.publish(library);
        index = next;
        read(next, unread, keys, order);
    }

    private static void read(Index next, List<Integer> unread, Memory.Key[] keys, int order) {
        if (unread.isEmpty()) {
            return;
        }
        long start = System.nanoTime();
        int done = 0;
        for (int i : unread) {
            if (order != ORDER.get()) {
                break;
            }
            // the same text can be on several pages
            short[] direction = memory.get(keys[i]);
            if (direction == null) {
                float[] exact = Mind.passage(next.pieces.get(i).forModel());
                if (exact == null) {
                    return;
                }
                direction = Model.small(exact);
                memory.put(keys[i], direction);
            }
            next.directions[i] = direction;
            if (++done % SAVE_EVERY == 0) {
                Memory.save(HOME.resolve("memory.bin"), memory);
            }
        }
        if (done > 0) {
            if (done == unread.size()) {
                // pages that are gone go from the disk too
                Map<Memory.Key, short[]> used = new HashMap<>();
                for (int i = 0; i < keys.length; i++) {
                    used.put(keys[i], next.directions[i]);
                }
                memory = used;
            }
            Memory.save(HOME.resolve("memory.bin"), memory);
        }
        WellReadOracle.LOGGER.info("{} pieces of text, {} new ones read in {} s", keys.length, done, (System.nanoTime() - start) / 1_000_000_000);
    }

    public static ArrayList<SearchResult> search(String question) {
        ArrayList<SearchResult> results = new ArrayList<>();
        Index now = index;
        if (now == null) {
            return results;
        }
        Mind.wake();
        for (Index.Hit hit : now.search(question, Mind.question(question), Settings.RESULTS.get())) {
            results.add(new SearchResult(new ArrayList<>(List.of(Texts.escape(hit.text()))), hit.score(), hit.page().title(),
                    ResourceLocation.fromNamespaceAndPath(hit.page().wiki(), hit.page().path() + ".mdx"), hit.page().icon().isEmpty() ? null : hit.page().icon()));
        }
        return results;
    }
}
