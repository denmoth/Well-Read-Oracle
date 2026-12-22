package io.github.denmoth.wro;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Reads recipes of any mod by the JSON they are written in, so that no mod has to be known here. */
final class Recipes {
    private static final Set<String> RESULTS = Set.of("result", "results", "output", "outputs", "item_output", "itemOutput", "fluid_output", "main_output",
            "extra", "secondaries", "byproduct", "byproducts", "secondary", "extra_results", "item_results", "fluid_results");
    private static final Set<String> NOT_PARTS = Set.of("type", "category", "group", "pattern", "show_notification", "neoforge:conditions", "fabric:load_conditions",
            "heat_requirement", "transitional_item", "transitionalItem", "components", "render", "sound", "experience", "id");
    private static final Map<String, String> VANILLA = Map.of("crafting", "crafting_table", "crafting_shaped", "crafting_table", "crafting_shapeless", "crafting_table", "smelting", "furnace",
            "blasting", "blast_furnace", "smoking", "smoker", "campfire_cooking", "campfire", "stonecutting", "stonecutter",
            "smithing_transform", "smithing_table", "smithing_trim", "smithing_table");
    private static final String[] TYPE_NAMES = {"%s.recipe.%s", "%s.recipe.%s.title", "%s.jei.%s", "jei.%s.%s", "gui.%s.category.%s", "gui.%s.jei.%s", "gui.jei.%s.category.%s",
            "%s.jei.category.%s", "%s.category.%s", "%s.gui.jei.category.%s", "recipe_type.%s.%s", "emi.category.%s.%s", "recipe.%s.%s", "block.%s.%s", "item.%s.%s"};
    private static final int SHOWN = 12;
    private static final int USES = 60;

    enum Kind { ITEM, TAG, FLUID, FLUID_TAG }

    /** @param instead other items that do as well */
    record Part(Kind kind, String id, int count, float chance, List<String> instead) {
        Part(Kind kind, String id, int count, float chance) {
            this(kind, id, count, chance, List.of());
        }

        Part with(int newCount, float newChance) {
            return new Part(kind, id, newCount, newChance, instead);
        }
    }

    record Made(String type, List<Part> in, List<Part> out, List<Part> grid, String heat) {
    }

    /** By item id. */
    final Map<String, List<Made>> ways = new LinkedHashMap<>();
    /** By item or #tag id. */
    private final Map<String, Set<String>> uses = new HashMap<>();
    private final Map<String, String> typeNames = new HashMap<>();
    final Map<String, String> tagNames = new HashMap<>();

    Recipes(Collection<RecipeHolder<?>> recipes, RegistryAccess registries) {
        var ops = registries.createSerializationContext(JsonOps.INSTANCE);
        int unreadable = 0;
        // their order changes between launches, and with it would the texts that are read already
        for (RecipeHolder<?> holder : recipes.stream().sorted(Comparator.comparing(RecipeHolder::id)).toList()) {
            try {
                JsonElement json = Recipe.CODEC.encodeStart(ops, holder.value()).result().orElse(null);
                add(json instanceof JsonObject recipe ? read(recipe) : read(holder.value(), registries));
            } catch (RuntimeException | LinkageError e) {
                unreadable++;
            }
        }
        if (unreadable > 0) {
            WellReadOracle.LOGGER.info("{} of {} recipes can't be read", unreadable, recipes.size());
        }
        // repainting, or a block back to ingots, is not how to get a thing
        ways.forEach((item, made) -> made.sort(Comparator.comparing(way -> unpacks(way) || way.in.stream().anyMatch(part -> takes(part, item)))));
    }

    /** A server sends shaped recipes without what is needed to write them as JSON. */
    private static Made read(Recipe<?> recipe, RegistryAccess registries) {
        List<Part> slots = recipe.getIngredients().stream().map(Recipes::part).toList();
        List<Part> grid = List.of();
        if (recipe instanceof ShapedRecipe shaped && shaped.getWidth() <= 3 && shaped.getHeight() <= 3) {
            Part[] square = new Part[9];
            for (int i = 0; i < slots.size(); i++) {
                square[i / shaped.getWidth() * 3 + i % shaped.getWidth()] = slots.get(i);
            }
            grid = Arrays.asList(square);
        }
        ItemStack result = recipe.getResultItem(registries);
        return new Made(String.valueOf(BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType())), merge(slots.stream().filter(Objects::nonNull).toList()),
                result.isEmpty() ? List.of() : List.of(new Part(Kind.ITEM, id(result), result.getCount(), 1)), grid, "");
    }

    private static Part part(Ingredient ingredient) {
        List<String> items = sorted(Arrays.stream(ingredient.getItems()).map(Recipes::id).distinct().toList());
        return items.isEmpty() ? null : new Part(Kind.ITEM, items.getFirst(), 1, 1, items.subList(1, items.size()));
    }

    private static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static boolean unpacks(Made way) {
        return way.in.size() == 1 && way.out.size() == 1 && (way.in.getFirst().count == 9 || way.out.getFirst().count == 9);
    }

    private static boolean takes(Part part, String item) {
        return part.id.equals(item) || part.instead.contains(item) || part.kind == Kind.TAG && itemsOf(part.id).contains(item);
    }

    /** The best known one stands for the rest. */
    private static List<String> sorted(List<String> items) {
        return items.stream().sorted(Comparator.<String>comparingInt(item -> item.startsWith("minecraft:") ? 0 : item.startsWith("create:") ? 1 : 2).thenComparing(Comparator.naturalOrder())).toList();
    }

    private void add(Made made) {
        for (Part part : made.out) {
            if (part.kind == Kind.ITEM) {
                ways.computeIfAbsent(part.id, id -> new ArrayList<>()).add(made);
                for (Part in : made.in) {
                    if (in.kind == Kind.ITEM || in.kind == Kind.TAG) {
                        uses.computeIfAbsent(in.kind == Kind.TAG ? "#" + in.id : in.id, id -> new LinkedHashSet<>()).add(part.id);
                        in.instead.forEach(item -> uses.computeIfAbsent(item, id -> new LinkedHashSet<>()).add(part.id));
                    }
                }
            }
        }
    }

    static Made read(JsonObject json) {
        List<Part> in = new ArrayList<>();
        List<Part> out = new ArrayList<>();
        List<Part> grid = List.of();
        String unfinished = "";
        for (String key : List.of("transitional_item", "transitionalItem")) {
            if (json.get(key) instanceof JsonObject item && item.get("id") instanceof JsonPrimitive id) {
                unfinished = id.getAsString();
            }
        }
        boolean shaped = false;
        if (json.get("pattern") instanceof JsonArray pattern && json.get("key") instanceof JsonObject keys) {
            shaped = true;
            grid = shaped(pattern, keys, in);
        }
        for (var entry : json.entrySet()) {
            String key = entry.getKey();
            if (RESULTS.contains(key)) {
                collect(entry.getValue(), !key.endsWith("s"), out);
            } else if (!NOT_PARTS.contains(key) && !(shaped && key.equals("key"))) {
                collect(entry.getValue(), !key.endsWith("s") && !key.equals("sequence"), in);
            }
        }
        String half = unfinished;
        in.removeIf(part -> part.id.equals(half));
        String heat = json.get("heat_requirement") instanceof JsonPrimitive value ? value.getAsString() : "";
        return new Made(json.has("type") ? json.get("type").getAsString() : "", merge(in), merge(out), grid, heat.equals("none") ? "" : heat);
    }

    private static List<Part> shaped(JsonArray pattern, JsonObject keys, List<Part> in) {
        int width = 0;
        for (JsonElement row : pattern) {
            width = Math.max(width, row.getAsString().length());
        }
        Part[] slots = new Part[9];
        for (int y = 0; y < pattern.size(); y++) {
            String row = pattern.get(y).getAsString();
            for (int x = 0; x < row.length(); x++) {
                if (keys.get(String.valueOf(row.charAt(x))) instanceof JsonElement symbol) {
                    List<Part> part = new ArrayList<>();
                    collect(symbol, true, part);
                    if (!part.isEmpty()) {
                        in.add(part.getFirst());
                        if (x < 3 && y < 3) {
                            slots[y * 3 + x] = part.getFirst();
                        }
                    }
                }
            }
        }
        // big ones, like those of mechanical crafters, are a list
        return width > 3 || pattern.size() > 3 ? List.of() : Arrays.asList(slots);
    }

    /** @param one an array here is a choice, only its first element is taken */
    private static void collect(JsonElement json, boolean one, List<Part> parts) {
        if (json instanceof JsonArray array) {
            List<Part> found = new ArrayList<>();
            array.forEach(element -> collect(element, true, found));
            if (one && found.size() > 1) {
                Part first = found.getFirst();
                parts.add(new Part(first.kind, first.id, first.count, first.chance,
                        found.stream().skip(1).filter(part -> part.kind == Kind.ITEM).map(Part::id).toList()));
            } else {
                parts.addAll(found);
            }
        } else if (json instanceof JsonPrimitive primitive && primitive.isString()) {
            if (primitive.getAsString().contains(":") && Texts.isItem(primitive.getAsString())) {
                parts.add(new Part(Kind.ITEM, primitive.getAsString(), 1, 1));
            }
        } else if (json instanceof JsonObject object) {
            int count = number(object, "count", number(object, "amount", 1));
            float chance = object.get("chance") instanceof JsonPrimitive value && value.isNumber() ? value.getAsFloat() : 1;
            for (String key : List.of("item", "tag", "fluid", "fluid_tag", "fluidTag", "id")) {
                if (object.get(key) instanceof JsonPrimitive value && value.isString()) {
                    String id = value.getAsString();
                    boolean fluid = object.has("amount") || key.startsWith("fluid");
                    Kind kind = switch (key) {
                        case "tag" -> fluid ? Kind.FLUID_TAG : Kind.TAG;
                        case "fluid_tag", "fluidTag" -> Kind.FLUID_TAG;
                        case "fluid" -> Kind.FLUID;
                        default -> !fluid || Texts.isItem(id) ? Kind.ITEM : Kind.FLUID;
                    };
                    if (kind != Kind.ITEM || Texts.isItem(id)) {
                        parts.add(new Part(kind, id, count, chance));
                        return;
                    }
                }
            }
            int before = parts.size();
            for (var entry : object.entrySet()) {
                if (!NOT_PARTS.contains(entry.getKey()) && !RESULTS.contains(entry.getKey())) {
                    collect(entry.getValue(), !entry.getKey().endsWith("s"), parts);
                }
            }
            for (int i = before; i < parts.size(); i++) {
                Part part = parts.get(i);
                parts.set(i, part.with(object.has("count") ? part.count * count : part.count, chance == 1 ? part.chance : chance));
            }
        }
    }

    private static int number(JsonObject object, String key, int otherwise) {
        return object.get(key) instanceof JsonPrimitive value && value.isNumber() ? Math.max(1, value.getAsInt()) : otherwise;
    }

    private static List<Part> merge(List<Part> parts) {
        Map<String, Part> result = new LinkedHashMap<>();
        for (Part part : parts) {
            result.merge(part.kind + part.id + part.chance, part, (a, b) -> a.with(a.count + b.count, a.chance));
        }
        return List.copyOf(result.values());
    }

    // names

    String typeName(String type) {
        return typeNames.computeIfAbsent(type, id -> {
            int colon = id.indexOf(':');
            String mod = colon < 0 ? "minecraft" : id.substring(0, colon);
            String path = id.substring(colon + 1);
            if (mod.equals("minecraft") && VANILLA.containsKey(path)) {
                return Texts.line(I18n.get("block.minecraft." + VANILLA.get(path)));
            }
            for (String format : TYPE_NAMES) {
                String key = format.formatted(mod, path.replace('/', '.'));
                if (I18n.exists(key)) {
                    return Texts.line(I18n.get(key));
                }
            }
            return Texts.pretty(path);
        });
    }

    static List<String> itemsOf(String tag) {
        ResourceLocation id = ResourceLocation.tryParse(tag);
        List<String> items = new ArrayList<>();
        if (id != null) {
            for (Holder<net.minecraft.world.item.Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, id))) {
                holder.unwrapKey().ifPresent(key -> items.add(key.location().toString()));
            }
        }
        return sorted(items);
    }

    private String name(Part part) {
        return switch (part.kind) {
            case ITEM -> Texts.itemName(part.id);
            case TAG -> tagNames.computeIfAbsent(part.id, tag -> {
                List<String> items = itemsOf(tag);
                return items.isEmpty() ? Texts.pretty(tag) : Texts.itemName(items.getFirst());
            });
            case FLUID -> {
                ResourceLocation id = ResourceLocation.tryParse(part.id);
                yield id != null && BuiltInRegistries.FLUID.containsKey(id)
                        ? Texts.line(BuiltInRegistries.FLUID.get(id).getFluidType().getDescription().getString()) : Texts.pretty(part.id);
            }
            case FLUID_TAG -> Texts.pretty(part.id);
        };
    }

    // text for the search

    String summary(String item) {
        StringBuilder text = new StringBuilder();
        Set<String> told = new LinkedHashSet<>();
        for (Made way : ways.getOrDefault(item, List.of())) {
            Set<String> names = new LinkedHashSet<>();
            way.in.forEach(part -> names.add(name(part)));
            told.add(typeName(way.type) + ": " + String.join(", ", names));
            if (told.size() == 3) {
                break;
            }
        }
        told.forEach(way -> text.append(text.isEmpty() ? Texts.own("how") + ": " : "; ").append(way));
        return text.toString();
    }

    // pages

    static String link(String item) {
        return "[" + Texts.escape(Texts.itemName(item)) + "]($" + Library.itemPath(item) + ")";
    }

    private String show(Part part) {
        String amount = switch (part.kind) {
            case FLUID, FLUID_TAG -> part.count > 1 ? part.count + " mB " : "";
            default -> part.count > 1 ? part.count + "× " : "";
        };
        String name = Texts.escape(name(part));
        if (part.kind == Kind.ITEM) {
            name = link(part.id) + (part.instead.isEmpty() ? "" : " " + Texts.own("or_similar", part.instead.size()));
        } else if (part.kind == Kind.TAG) {
            List<String> items = itemsOf(part.id);
            if (!items.isEmpty()) {
                name = link(items.getFirst()) + (items.size() > 1 ? " " + Texts.own("or_similar", items.size() - 1) : "");
            }
        }
        return amount + name + (part.chance < 1 ? " (" + Math.round(part.chance * 100) + "%)" : "");
    }

    String page(String item) {
        StringBuilder page = new StringBuilder();
        List<Made> made = ways.getOrDefault(item, List.of());
        if (!made.isEmpty()) {
            page.append("## ").append(Texts.own("how")).append("\n\n");
            for (Made way : made.subList(0, Math.min(SHOWN, made.size()))) {
                page.append("**").append(Texts.escape(typeName(way.type))).append("**");
                if (!way.heat.isEmpty()) {
                    page.append(" (").append(Texts.own(way.heat.equals("superheated") ? "superheated" : "heated")).append(")");
                }
                page.append("\n\n");
                if (!way.grid.isEmpty()) {
                    page.append(grid(way, item)).append("\n\n");
                }
                page.append(String.join(" + ", way.in.stream().map(this::show).toList()));
                if (way.out.size() > 1 || way.out.getFirst().count > 1 || way.out.getFirst().chance < 1) {
                    page.append(" → ").append(String.join(" + ", way.out.stream().map(this::show).toList()));
                }
                page.append("\n\n");
            }
            if (made.size() > SHOWN) {
                page.append(Texts.own("more", made.size() - SHOWN)).append("\n\n");
            }
        }
        Set<String> into = new LinkedHashSet<>(uses.getOrDefault(item, Set.of()));
        Texts.item(item).builtInRegistryHolder().tags().forEach(tag -> into.addAll(uses.getOrDefault("#" + tag.location(), Set.of())));
        into.remove(item);
        if (!into.isEmpty()) {
            page.append("## ").append(Texts.own("used")).append("\n\n");
            page.append(String.join(", ", into.stream().limit(USES).map(Recipes::link).toList()));
            if (into.size() > USES) {
                page.append(". ").append(Texts.own("more", into.size() - USES));
            }
            page.append("\n\n");
        }
        return page.toString();
    }

    private static String grid(Made way, String item) {
        List<String> slots = new ArrayList<>();
        for (Part part : way.grid) {
            String id = "";
            if (part != null) {
                List<String> items = part.kind == Kind.TAG ? itemsOf(part.id) : List.of(part.id);
                id = items.isEmpty() ? "" : items.getFirst();
            }
            slots.add("'" + (id.isEmpty() ? "minecraft:air" : id) + "'");
        }
        int count = way.out.stream().filter(part -> part.id.equals(item)).mapToInt(Part::count).findFirst().orElse(1);
        return "<CraftingRecipe slots={[" + String.join(", ", slots) + "]} result=\"" + item + "\" count={" + count + "} />";
    }
}
