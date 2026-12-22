package io.github.denmoth.wro;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** All pages of the running game. */
final class Library {
    static final String PONDER = "wro_ponder";
    static final String BOOKS = "wro_books";
    static final String MODS = "wro_mods";
    static final String ITEMS = "wro_items";
    static final List<String> WIKIS = List.of(PONDER, BOOKS, MODS, ITEMS);

    private static final Pattern PONDER_KEY = Pattern.compile("([a-z0-9_.-]+)\\.ponder\\.(.+)\\.(header|text_(\\d+))");
    private static final Pattern ITEM_KEY = Pattern.compile("(?:item|block)\\.([a-z0-9_-]+)\\.([a-z0-9_/-]+)\\.(.+)");
    private static final Pattern BOOK_KEY = Pattern.compile(
            "(?:.*\\.)?(?:book|guide|wiki|manual|codex|lexicon|encyclopedia|documentation|patchouli|jei\\.(?:info|hint|desc\\w*)|information|tutorial)\\..+");
    private static final Pattern NOT_BOOK = Pattern.compile("fancymenu\\..*|figura\\..*|.*(?:config|command|option|advancement|keybind|\\.ponder\\.).*");
    private static final Pattern PAGE_NUMBER = Pattern.compile("(?:[._](?:p|page|text|line|desc|description|content)?_?\\d+|\\.(?:title|name|header|text|desc|description|subtitle|headline))+$");
    private static final Pattern PAGE_TITLE = Pattern.compile(".*\\.(?:title|name|header|headline)");
    private static final Pattern NO_NAME = Pattern.compile("(?:\\.(?:body|obj\\d*|info|page|entry|content))+$");
    private static final Pattern FRONT_MATTER = Pattern.compile("^---\\R(.*?)\\R---\\R?", Pattern.DOTALL);
    private static final Pattern MDX = Pattern.compile("!\\[[^\\]]*]\\([^)]*\\)|<[^>]*>|\\{[^}]*}|[#*`|>]|]\\([^)]*\\)|\\[");

    private static volatile Library current = new Library();

    private final Map<String, Map<String, Page>> wikis = new HashMap<>();
    /** Pages of wikis that other mods bring for Oracle Index. */
    private final List<Page> others = new ArrayList<>();
    private Recipes recipes;
    private Map<String, String> about = Map.of();
    private final Set<String> hidden = Settings.SPEC.isLoaded() ? Set.copyOf(Settings.HIDDEN_MODS.get()) : Set.of();

    private Library() {
        WIKIS.forEach(wiki -> wikis.put(wiki, new LinkedHashMap<>()));
    }

    static Library current() {
        return current;
    }

    static void publish(Library library) {
        current = library;
    }

    int size() {
        return wikis.values().stream().mapToInt(Map::size).sum() + others.size();
    }

    /** What explains goes first, so that it is read first. */
    List<Page> forSearch() {
        List<Page> pages = new ArrayList<>(others);
        for (String wiki : WIKIS) {
            pages.addAll(wikis.get(wiki).values());
        }
        return pages;
    }

    static Library collect(Collection<RecipeHolder<?>> recipes, RegistryAccess registries, Web.Saved web) {
        Library library = new Library();
        ResourceManager files = Minecraft.getInstance().getResourceManager();
        Map<String, String> language = Language.getInstance().getLanguageData();
        library.recipes = new Recipes(Settings.RECIPES.get() ? recipes : List.of(), registries);
        if (Settings.PONDER.get()) {
            library.ponder(language);
        }
        if (Settings.BOOKS.get()) {
            library.manuals(files);
            library.bookKeys(language);
        }
        if (Settings.MODS.get()) {
            library.mods(web);
        }
        if (Settings.ITEMS.get()) {
            library.items(language);
        }
        if (Settings.OTHER_WIKIS.get()) {
            library.otherWikis(files);
        }
        return library;
    }

    private void add(Page page) {
        // the first part of a path is the mod
        if (!hidden.contains(page.path().split("/", 2)[0])) {
            wikis.get(page.wiki()).putIfAbsent(page.path(), page);
        }
    }

    // Ponder

    private void ponder(Map<String, String> language) {
        Map<String, TreeMap<Integer, String>> scenes = new TreeMap<>();
        for (var entry : language.entrySet()) {
            Matcher key = PONDER_KEY.matcher(entry.getKey());
            // tags and buttons of Ponder itself are not scenes
            if (key.matches() && !key.group(2).startsWith("tag.") && !key.group(2).startsWith("shared.")) {
                scenes.computeIfAbsent(key.group(1) + ":" + key.group(2), id -> new TreeMap<>())
                        .put(key.group(4) == null ? 0 : Integer.parseInt(key.group(4)), Texts.line(entry.getValue()));
            }
        }
        scenes.forEach((id, lines) -> {
            String title = lines.getOrDefault(0, Texts.pretty(id));
            lines.remove(0);
            if (lines.isEmpty()) {
                return;
            }
            int colon = id.indexOf(':');
            String mod = id.substring(0, colon);
            String item = itemOfScene(mod, id.substring(colon + 1));
            String name = item.isEmpty() ? "" : Texts.itemName(item);
            add(new Page(PONDER, Texts.path(mod + "/" + id.substring(colon + 1).replace('/', '.')), title, item,
                    (name.isEmpty() ? "" : name + ". ") + String.join(" ", lines.values()), 0.05, () -> {
                StringBuilder page = new StringBuilder();
                lines.values().forEach(line -> page.append(Texts.escape(line)).append("\n\n"));
                if (!item.isEmpty()) {
                    page.append(Texts.own("ponder", Recipes.link(item).replace("($", "(../../" + ITEMS + "/"))).append("\n");
                }
                return page.toString();
            }));
        });
    }

    /** Scenes are named after their block or start with its name, mostly. */
    private static String itemOfScene(String mod, String scene) {
        for (String part : scene.split("[/.]")) {
            for (String name = part; !name.isEmpty(); name = name.substring(0, Math.max(0, name.lastIndexOf('_')))) {
                if (Texts.isItem(mod + ":" + name)) {
                    return mod + ":" + name;
                }
            }
        }
        return "";
    }

    // books

    private void manuals(ResourceManager files) {
        String code = Minecraft.getInstance().getLanguageManager().getSelected();
        // Immersive Engineering and its addons: a title, a subtitle, then text
        localized(files, "manual", ".txt", code, (id, text) -> {
            String[] lines = text.split("\\R", 3);
            book(id.getNamespace(), id.getPath().substring(id.getPath().lastIndexOf('/') + 1).replace(".txt", ""), Texts.line(lines[0]), lines[lines.length - 1]);
        });
        // Alex's Caves
        localized(files, "books", ".txt", code, (id, text) -> {
            String path = id.getPath().replaceFirst("^books/([a-z]{2,3}_[a-z]{2,3}/)?", "").replace(".txt", "");
            String name = path.replaceFirst("/chapter$", "");
            String key = "book." + id.getNamespace() + "." + name.substring(name.lastIndexOf('/') + 1);
            book(id.getNamespace(), path.replace('/', '.'), I18n.exists(key) ? I18n.get(key) : named(id.getNamespace(), name), text.replaceAll("\\{([^|}]*)\\|[^}]*}", "$1"));
        });
        bestiary(files, code);
        patchouli(files, code);
    }

    private interface Text {
        void read(ResourceLocation id, String text);
    }

    /** Files in dir/language/, in dir/en_us/ when there is no such language. */
    private static void localized(ResourceManager files, String dir, String end, String code, Text reader) {
        Map<String, ResourceLocation> best = new TreeMap<>();
        Map<ResourceLocation, Resource> found = files.listResources(dir, id -> id.getPath().endsWith(end));
        Pattern languages = Pattern.compile(dir + "/([a-z]{2,3}_[a-z]{2,3})/(.+)");
        for (ResourceLocation id : found.keySet()) {
            Matcher path = languages.matcher(id.getPath());
            if (path.matches() && (path.group(1).equals(code) || path.group(1).equals("en_us"))) {
                best.merge(id.getNamespace() + ":" + path.group(2), id, (a, b) -> a.getPath().startsWith(dir + "/" + code) ? a : b);
            }
        }
        best.values().forEach(id -> read(found.get(id), id, reader));
    }

    private static void read(Resource file, ResourceLocation id, Text reader) {
        try (InputStream in = file.open()) {
            reader.read(id, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            WellReadOracle.LOGGER.debug("Can't read {}: {}", id, e.toString());
        }
    }

    /** Chapters are often about a mob or an item. */
    private static String named(String mod, String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        for (String key : List.of("entity." + mod + "." + name, "item." + mod + "." + name, "block." + mod + "." + name, "biome." + mod + "." + name)) {
            if (I18n.exists(key)) {
                return Texts.line(I18n.get(key));
            }
        }
        return Texts.pretty(name);
    }

    private void book(String mod, String path, String title, String text) {
        book(mod, path, title, text, 0.03);
    }

    private void book(String mod, String path, String title, String text, double bonus) {
        // words are broken to the width of the book
        String plain = Texts.clean(text).replaceAll("(\\p{Ll})-\\s+(\\p{Ll})", "$1$2");
        if (plain.length() < 20) {
            return;
        }
        String item = itemOfScene(mod, path);
        add(new Page(BOOKS, Texts.path(mod + "/" + path), title.isBlank() ? Texts.pretty(path) : title, item, plain.replaceAll("\\s+", " "), bonus,
                () -> Texts.escape(plain).replaceAll("(?<!\\n)\\n(?!\\n)", " ")));
    }

    /** Ice and Fire: lang/bestiary/ru_ru_0/dragonegg_2.txt */
    private void bestiary(ResourceManager files, String code) {
        Pattern name = Pattern.compile("lang/bestiary/([a-z]{2,3}_[a-z]{2,3})_0/(.+?)_(\\d+)\\.txt");
        Map<ResourceLocation, Resource> found = files.listResources("lang/bestiary", id -> name.matcher(id.getPath()).matches());
        Map<String, Map<String, TreeMap<Integer, String>>> chapters = new TreeMap<>();
        found.forEach((id, file) -> {
            Matcher path = name.matcher(id.getPath());
            if (path.matches() && (path.group(1).equals(code) || path.group(1).equals("en_us"))) {
                read(file, id, (same, text) -> chapters.computeIfAbsent(id.getNamespace() + ":" + path.group(2), k -> new HashMap<>())
                        .computeIfAbsent(path.group(1), k -> new TreeMap<>()).put(Integer.parseInt(path.group(3)), text));
            }
        });
        chapters.forEach((id, languages) -> {
            String mod = id.substring(0, id.indexOf(':'));
            String chapter = id.substring(id.indexOf(':') + 1);
            String title = "bestiary." + chapter;
            // lines are broken to the width of the book
            String text = String.join("\n\n", languages.getOrDefault(code, languages.values().iterator().next()).values()).replaceAll("(?<!\\n)\\r?\\n(?!\\r?\\n)", " ");
            book(mod, "bestiary." + chapter, I18n.exists(title) ? I18n.get(title) : named(mod, chapter), text);
        });
    }

    private void patchouli(ResourceManager files, String code) {
        Pattern entry = Pattern.compile("patchouli_books/([^/]+)/([a-z]{2,3}_[a-z]{2,3})/entries/(.+)\\.json");
        Map<ResourceLocation, Resource> found = files.listResources("patchouli_books", id -> entry.matcher(id.getPath()).matches());
        Map<String, ResourceLocation> best = new TreeMap<>();
        for (ResourceLocation id : found.keySet()) {
            Matcher path = entry.matcher(id.getPath());
            if (path.matches() && (path.group(2).equals(code) || path.group(2).equals("en_us"))) {
                best.merge(id.getNamespace() + ":" + path.group(1) + "/" + path.group(3), id, (a, b) -> a.getPath().contains("/" + code + "/") ? a : b);
            }
        }
        best.forEach((name, id) -> read(found.get(id), id, (same, text) -> {
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            StringBuilder pages = new StringBuilder();
            if (json.get("pages") instanceof JsonArray array) {
                for (JsonElement page : array) {
                    JsonElement content = page instanceof JsonObject object ? object.get("text") : page;
                    if (content != null) {
                        pages.append(translated(content)).append("\n\n");
                    }
                }
            }
            book(id.getNamespace(), name.substring(name.indexOf(':') + 1).replace('/', '.'), Texts.line(translated(json.get("name"))), pages.toString());
        }));
    }

    private static String translated(JsonElement text) {
        if (text instanceof JsonPrimitive primitive) {
            return I18n.exists(primitive.getAsString()) ? I18n.get(primitive.getAsString()) : primitive.getAsString();
        }
        if (text instanceof JsonObject object && object.get("translate") instanceof JsonPrimitive key) {
            List<Object> with = new ArrayList<>();
            if (object.get("with") instanceof JsonArray array) {
                array.forEach(value -> with.add(translated(value)));
            }
            return I18n.get(key.getAsString(), with.toArray());
        }
        return "";
    }

    /** Books that live in language files: Malum, Ars Nouveau, notes in JEI and so on. */
    private void bookKeys(Map<String, String> language) {
        Map<String, StringBuilder> texts = new TreeMap<>();
        Map<String, String> titles = new HashMap<>();
        for (String key : language.keySet().stream().filter(k -> BOOK_KEY.matcher(k).matches() && !NOT_BOOK.matcher(k).matches()).sorted(Library::byNumber).toList()) {
            String text = language.get(key);
            String group = PAGE_NUMBER.matcher(key).replaceAll("");
            if (PAGE_TITLE.matcher(key).matches() || text.length() < 40) {
                titles.putIfAbsent(group, Texts.line(text));
            } else {
                texts.computeIfAbsent(group, k -> new StringBuilder()).append(text).append("\n\n");
            }
        }
        texts.forEach((group, text) -> {
            String mod = modOf(group);
            // patchouli entries are read from their files already, with their names
            if (!mod.isEmpty() && !group.startsWith("patchouli.")) {
                String title = titles.get(group);
                String item = itemOfScene(mod, group.replace(mod + ".", ""));
                book(mod, group, title != null ? title : !item.isEmpty() ? Texts.itemName(item)
                        : Texts.mod(mod) + ": " + Texts.pretty(NO_NAME.matcher(group).replaceAll("")), text.toString(), 0);
            }
        });
    }

    private static int byNumber(String a, String b) {
        int length = Integer.compare(a.length(), b.length());
        String groupA = PAGE_NUMBER.matcher(a).replaceAll("");
        String groupB = PAGE_NUMBER.matcher(b).replaceAll("");
        int group = groupA.compareTo(groupB);
        return group != 0 ? group : length != 0 ? length : a.compareTo(b);
    }

    private static String modOf(String key) {
        for (String part : key.split("\\.")) {
            if (part.length() > 2 && ModList.get().isLoaded(part)) {
                return part;
            }
        }
        return "";
    }

    // mods

    private void mods(Web.Saved web) {
        for (var mod : ModList.get().getMods()) {
            String id = mod.getModId();
            Web.Project project = web.projects().get(id);
            String own = Texts.clean(mod.getDescription());
            String body = project == null ? "" : project.body();
            String text = own.startsWith("MISSING DESCRIPTION") ? "" : own;
            if (text.length() + body.length() < 30) {
                continue;
            }
            String link = project == null || project.wiki().isEmpty() ? "" : project.wiki();
            add(new Page(MODS, Texts.path(id + (project != null && !project.pages().isEmpty() ? "/about" : "")), mod.getDisplayName(), "",
                    (text + "\n" + Web.plain(body)).strip(), 0, () -> Texts.escape(text) + "\n\n" + Web.markdown(body)
                    + (link.isEmpty() ? "" : "\n\n[" + Texts.own("wiki") + "](" + link + ")")));
            if (project != null) {
                project.pages().forEach((name, page) -> add(new Page(MODS, Texts.path(id + "/" + name), mod.getDisplayName() + ": " + name.replace('-', ' '), "",
                        Web.plain(page), 0.02, () -> Web.markdown(page))));
            }
        }
    }

    // items

    static String itemPath(String item) {
        return item.replace(':', '/');
    }

    private void items(Map<String, String> language) {
        Map<String, TreeMap<String, String>> texts = new HashMap<>();
        for (var entry : language.entrySet()) {
            Matcher key = ITEM_KEY.matcher(entry.getKey());
            if (key.matches() && entry.getValue().length() > 25 && !entry.getKey().contains(".ponder.")) {
                texts.computeIfAbsent(key.group(1) + ":" + key.group(2), id -> new TreeMap<>()).put(key.group(3), entry.getValue());
            }
        }
        Map<String, String> descriptions = new HashMap<>();
        texts.forEach((id, lines) -> {
            if (Texts.isItem(id)) {
                descriptions.put(id, String.join("\n\n", lines.values().stream().map(Texts::line).distinct().toList()));
            }
        });
        about = descriptions;
        // described ones first
        for (boolean described : new boolean[]{true, false}) {
            for (Item item : BuiltInRegistries.ITEM) {
                String id = BuiltInRegistries.ITEM.getKey(item).toString();
                String description = descriptions.getOrDefault(id, "");
                if (description.isEmpty() == described || !described && !recipes.ways.containsKey(id)) {
                    continue;
                }
                String text = (description.replace("\n\n", " ") + " " + recipes.summary(id)).strip();
                add(new Page(ITEMS, itemPath(id), Texts.itemName(id), id, text, described ? 0 : -0.05, () -> itemBody(id)));
            }
        }
    }

    private String itemBody(String id) {
        String description = about.getOrDefault(id, "");
        return (description.isEmpty() ? "" : Texts.escape(description) + "\n\n") + (recipes == null ? "" : recipes.page(id))
                + "*" + Texts.escape(Texts.mod(id.substring(0, id.indexOf(':')))) + "*\n";
    }

    // wikis of other mods, written for Oracle Index

    private void otherWikis(ResourceManager files) {
        files.listResources("books", id -> id.getNamespace().equals("oracle_index") && id.getPath().endsWith(".mdx") && !id.getPath().contains("/.translated/"))
                .forEach((id, file) -> {
                    String path = id.getPath().substring("books/".length(), id.getPath().length() - ".mdx".length());
                    int slash = path.indexOf('/');
                    String wiki = path.substring(0, Math.max(0, slash));
                    if (wiki.isEmpty() || WIKIS.contains(wiki) || hidden.contains(wiki)) {
                        return;
                    }
                    read(file, id, (same, text) -> {
                        Matcher front = FRONT_MATTER.matcher(text);
                        String matter = front.find() ? front.group(1) : "";
                        String body = matter.isEmpty() ? text : text.substring(front.end());
                        String icon = field(matter, "icon").isEmpty() ? field(matter, "id") : field(matter, "icon");
                        String title = field(matter, "title");
                        if (title.isEmpty()) {
                            title = body.lines().filter(line -> line.startsWith("# ")).findFirst().map(line -> line.substring(2))
                                    .orElse(Texts.isItem(icon) ? Texts.itemName(icon) : Texts.pretty(path));
                        }
                        String plain = MDX.matcher(body).replaceAll(" ").replaceAll("\\s+", " ").strip();
                        others.add(new Page(wiki, path.substring(slash + 1), title, icon, plain, 0.05, () -> text));
                    });
                });
    }

    private static String field(String matter, String name) {
        return matter.lines().filter(line -> line.startsWith(name + ":")).findFirst()
                .map(line -> line.substring(name.length() + 1).strip().replaceAll("^[\"']|[\"']$", "")).orElse("");
    }

    // files for Oracle Index

    /** Null if there is no such page. */
    String file(String wiki, String path) {
        if (path.equals("index.mdx")) {
            int count = wikis.get(wiki).size();
            return "---\ntitle: \"" + Texts.own("title." + wiki) + "\"\n---\n\n" + Texts.own("about." + wiki)
                    + "\n\n" + (count == 0 ? Texts.own("empty") : Texts.own("count", count)) + "\n";
        }
        if (path.endsWith("_meta.json")) {
            String dir = path.substring(0, path.length() - "_meta.json".length());
            return dir.startsWith(".") ? null : contents(wiki, dir);
        }
        if (!path.endsWith(".mdx") || path.startsWith(".")) {
            return null;
        }
        String name = path.substring(0, path.length() - ".mdx".length());
        Page page = wikis.get(wiki).get(name);
        if (page != null) {
            return page.file();
        }
        // items without a recipe are linked to as well
        String item = name.replaceFirst("/", ":");
        return wiki.equals(ITEMS) && Texts.isItem(item) ? new Page(wiki, name, Texts.itemName(item), item, "", 0, () -> itemBody(item)).file() : null;
    }

    private String contents(String wiki, String dir) {
        JsonObject json = new JsonObject();
        if (dir.isEmpty()) {
            json.addProperty("index.mdx", Texts.own("title." + wiki));
        }
        // thousands of items are for the search, the side panel would not open
        if (!wiki.equals(ITEMS)) {
            Map<String, String> entries = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Page page : wikis.get(wiki).values()) {
                if (page.path().startsWith(dir)) {
                    String rest = page.path().substring(dir.length());
                    int slash = rest.indexOf('/');
                    String shown = slash < 0 ? page.title() : Texts.mod(rest.substring(0, slash));
                    entries.put(shown + "\0" + rest.substring(0, slash < 0 ? rest.length() : slash) + (slash < 0 ? ".mdx" : ""), shown);
                }
            }
            entries.forEach((key, shown) -> json.addProperty(key.substring(key.indexOf('\0') + 1), shown));
        }
        return json.isEmpty() ? null : json.toString();
    }
}
