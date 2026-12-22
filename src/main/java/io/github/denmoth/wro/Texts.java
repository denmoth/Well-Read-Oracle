package io.github.denmoth.wro;

import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

import java.util.Locale;
import java.util.regex.Pattern;

final class Texts {
    private static final Pattern FORMATTING = Pattern.compile("§.|%(?:\\d+\\$)?[sdf]|\\$\\([^)]*\\)|/\\$|\\$[a-z\\d]+[./][\\d.]*|<br>|\\\\n");
    private static final Pattern MANUAL_TAGS = Pattern.compile("<link;[^;>]*;([^;>]*)[^>]*>|<[^>]{1,200}>");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\r\\u00a0]+");
    private static final Pattern MANY_LINES = Pattern.compile("\\s*\\n\\s*\\n\\s*");
    private static final Pattern MARKDOWN = Pattern.compile("([\\\\`*_{}\\[\\]<>#|~$])");
    private static final Pattern PATH = Pattern.compile("[^a-z0-9/._-]+");

    private Texts() {
    }

    static String clean(String text) {
        String plain = FORMATTING.matcher(text).replaceAll(" ").replace("_", " ");
        plain = MANUAL_TAGS.matcher(plain).replaceAll("$1 ");
        return MANY_LINES.matcher(SPACES.matcher(plain).replaceAll(" ")).replaceAll("\n\n").strip();
    }

    static String line(String text) {
        return clean(text).replaceAll("\\s+", " ");
    }

    /** For the markdown of Oracle Index, where a line starting with a brace or a bracket can be a component. */
    static String escape(String text) {
        return MARKDOWN.matcher(text).replaceAll("\\\\$1");
    }

    static String path(String text) {
        String path = PATH.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("_");
        return path.isEmpty() ? "_" : path;
    }

    static String mod(String id) {
        if (id.equals("minecraft")) {
            return "Minecraft";
        }
        return ModList.get().getModContainerById(id).map(mod -> mod.getModInfo().getDisplayName()).orElse(id);
    }

    static Item item(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? Items.AIR : BuiltInRegistries.ITEM.get(location);
    }

    static boolean isItem(String id) {
        return item(id) != Items.AIR;
    }

    static String itemName(String id) {
        Item item = item(id);
        return item == Items.AIR ? pretty(id) : line(item.getDescription().getString());
    }

    static String pretty(String id) {
        String name = id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
        name = name.substring(name.lastIndexOf('.') + 1).replace('_', ' ').replace('-', ' ').strip();
        return name.isEmpty() ? id : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    static String own(String key, Object... values) {
        return I18n.get(WellReadOracle.ID + "." + key, values);
    }
}
