package io.github.denmoth.wro;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the authors write about their mods: Modrinth pages and GitHub wikis, kept on disk for a week. */
final class Web {
    private static final Path FILE = Engine.HOME.resolve("web.json");
    private static final int WIKI_PAGE_SIZE = 40_000;
    private static final String MODRINTH = "https://api.modrinth.com/v2/";
    private static final Pattern GITHUB_WIKI = Pattern.compile("https?://github\\.com/([\\w.-]+)/([\\w.-]+)/wiki(?:/.*)?");
    private static final Pattern WIKI_LINK = Pattern.compile("\\[\\[(?:[^\\]|]*\\|)?([^\\]|#]+)[^\\]]*]]|]\\(([^)\\s#]+)[^)]*\\)");
    private static final Pattern COMMENTS = Pattern.compile("(?s)<!--.*?-->|<(style|script)[^>]*>.*?</\\1>|```.*?```");
    private static final Pattern IMAGES = Pattern.compile("\\[?!\\[[^\\]]*]\\([^)]*\\)(?:]\\([^)]*\\))?");
    private static final Pattern TAGS = Pattern.compile("</?[a-zA-Z][^>]*>");
    private static final Pattern LINKS = Pattern.compile("\\[([^\\]]*)]\\([^)]*\\)");
    private static final Pattern DEAD_LINKS = Pattern.compile("\\[([^\\]]*)]\\((?!https)[^)]*\\)");
    private static final Pattern BRACES = Pattern.compile("([{}<$])");
    private static final Gson GSON = new Gson();

    /** @param pages of the wiki, by name */
    record Project(String body, String wiki, Map<String, String> pages) {
    }

    /** @param projects by mod id */
    record Saved(long time, String mods, Map<String, Project> projects) {
        static final Saved NONE = new Saved(0, "", Map.of());
    }

    private static Saved saved;

    private Web() {
    }

    static Saved saved() {
        if (!Settings.ONLINE.get()) {
            return Saved.NONE;
        }
        if (saved == null) {
            saved = Saved.NONE;
            try {
                if (Files.exists(FILE)) {
                    Saved read = GSON.fromJson(Files.readString(FILE), Saved.class);
                    if (read != null && read.projects != null && read.mods != null) {
                        saved = read;
                    }
                }
            } catch (IOException | RuntimeException e) {
                WellReadOracle.LOGGER.warn("Can't read {}: {}", FILE, e.toString());
            }
        }
        return saved;
    }

    /** True if there is something new. */
    static boolean update() {
        Map<String, Path> files = new TreeMap<>();
        for (var file : ModList.get().getModFiles()) {
            Path path = file.getFile().getFilePath();
            // mods inside of other mods have no file of their own
            if (!file.getMods().isEmpty() && path.getFileSystem() == Engine.HOME.getFileSystem() && Files.isRegularFile(path)) {
                files.put(file.getMods().getFirst().getModId(), path);
            }
        }
        String mods = Memory.Key.of(String.join("\n", files.values().stream().map(path -> path.getFileName().toString()).toList())
                + Settings.GITHUB_WIKIS.get() + Settings.WIKI_PAGES.get()).toString();
        Saved old = saved();
        if (old.mods.equals(mods) && System.currentTimeMillis() - old.time < Duration.ofDays(Settings.DAYS.get()).toMillis()) {
            return false;
        }
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()) {
            Map<String, Project> projects = modrinth(client, files);
            if (Settings.GITHUB_WIKIS.get()) {
                wikis(client, projects);
            }
            saved = new Saved(System.currentTimeMillis(), mods, projects);
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(saved));
            WellReadOracle.LOGGER.info("{} mods found on Modrinth, {} pages in their wikis", projects.size(),
                    projects.values().stream().mapToInt(project -> project.pages.size()).sum());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            WellReadOracle.LOGGER.warn("Pages about mods are not updated: {}", e.toString());
        }
        return false;
    }

    private static Map<String, Project> modrinth(HttpClient client, Map<String, Path> files) throws Exception {
        Map<String, String> mods = new HashMap<>();
        JsonArray hashes = new JsonArray();
        for (var file : files.entrySet()) {
            String hash = sha1(file.getValue());
            mods.put(hash, file.getKey());
            hashes.add(hash);
        }
        JsonObject question = new JsonObject();
        question.add("hashes", hashes);
        question.addProperty("algorithm", "sha1");
        JsonObject versions = JsonParser.parseString(send(client, HttpRequest.newBuilder(URI.create(MODRINTH + "version_files"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(question.toString())))).getAsJsonObject();
        Map<String, List<String>> byProject = new LinkedHashMap<>();
        for (var version : versions.entrySet()) {
            String mod = mods.get(version.getKey());
            if (mod != null && version.getValue() instanceof JsonObject found) {
                byProject.computeIfAbsent(found.get("project_id").getAsString(), id -> new ArrayList<>()).add(mod);
            }
        }
        Map<String, Project> projects = new TreeMap<>();
        List<String> ids = List.copyOf(byProject.keySet());
        for (int i = 0; i < ids.size(); i += 100) {
            String part = GSON.toJson(ids.subList(i, Math.min(ids.size(), i + 100)));
            String answer = send(client, HttpRequest.newBuilder(URI.create(MODRINTH + "projects?ids=" + URLEncoder.encode(part, StandardCharsets.UTF_8))));
            for (JsonElement element : JsonParser.parseString(answer).getAsJsonArray()) {
                JsonObject project = element.getAsJsonObject();
                for (String mod : byProject.getOrDefault(string(project, "id"), List.of())) {
                    projects.put(mod, new Project(string(project, "description") + "\n\n" + string(project, "body"), string(project, "wiki_url"), new TreeMap<>()));
                }
            }
        }
        return projects;
    }

    private static String string(JsonObject json, String key) {
        return json.get(key) instanceof JsonPrimitive value ? value.getAsString() : "";
    }

    private static String sha1(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Home, the side bar and what they link to. */
    private static void wikis(HttpClient client, Map<String, Project> projects) throws InterruptedException {
        for (Project project : projects.values()) {
            Matcher wiki = GITHUB_WIKI.matcher(project.wiki);
            if (!wiki.matches()) {
                continue;
            }
            String base = "https://raw.githubusercontent.com/wiki/" + wiki.group(1) + "/" + wiki.group(2) + "/";
            Pattern own = Pattern.compile("https?://github\\.com/" + Pattern.quote(wiki.group(1)) + "/" + Pattern.quote(wiki.group(2)) + "/wiki/", Pattern.CASE_INSENSITIVE);
            Deque<String> next = new ArrayDeque<>(List.of("Home", "_Sidebar"));
            Set<String> seen = new LinkedHashSet<>(next);
            for (int asked = 0; !next.isEmpty() && asked < Settings.WIKI_PAGES.get(); asked++) {
                String name = next.poll();
                String text;
                try {
                    text = send(client, HttpRequest.newBuilder(URI.create(base + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20") + ".md")));
                } catch (IOException | IllegalArgumentException e) {
                    continue;
                }
                if (!name.startsWith("_")) {
                    project.pages.put(name, text.substring(0, Math.min(text.length(), WIKI_PAGE_SIZE)));
                }
                Matcher link = WIKI_LINK.matcher(text);
                while (link.find()) {
                    String page = link.group(1) != null ? link.group(1).strip().replace(' ', '-') : own.matcher(link.group(2)).replaceFirst("");
                    page = page.replaceFirst("^\\./|^/", "").replaceFirst("\\.md$", "");
                    try {
                        page = URLDecoder.decode(page, StandardCharsets.UTF_8);
                    } catch (IllegalArgumentException e) {
                        continue;
                    }
                    if (!page.isEmpty() && !page.contains(":") && !page.contains("/") && !page.matches(".*\\.\\w{2,4}") && seen.add(page)) {
                        next.add(page);
                    }
                }
            }
        }
    }

    private static String send(HttpClient client, HttpRequest.Builder request) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(request.timeout(Duration.ofSeconds(30)).header("User-Agent", "well-read-oracle/0.1.0").build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException(response.statusCode() + " from " + response.uri().getHost());
        }
        return response.body();
    }

    // these texts come from strangers: only words, headings and https links are left

    static String markdown(String text) {
        String plain = TAGS.matcher(IMAGES.matcher(COMMENTS.matcher(text).replaceAll("\n")).replaceAll("")).replaceAll("");
        plain = DEAD_LINKS.matcher(plain.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "‹").replace("&gt;", "›")).replaceAll("$1");
        return BRACES.matcher(plain).replaceAll("\\\\$1").replaceAll("\\n\\s*\\n(\\s*\\n)+", "\n\n").strip();
    }

    static String plain(String text) {
        String words = LINKS.matcher(markdown(text)).replaceAll("$1");
        return words.replaceAll("https?://\\S+", " ").replaceAll("[#*`|>\\\\=_-]{2,}|[#*`|>\\\\]", " ").replaceAll("[ \\t]+", " ").replaceAll("\\s*\\n\\s*", "\n").strip();
    }
}
