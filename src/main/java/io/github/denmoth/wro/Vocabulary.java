package io.github.denmoth.wro;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.lang.Character.UnicodeScript;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Four fifths of the model are pieces of words of a hundred languages, 384 bytes each. Those of languages nobody here uses are
 * never asked for, so they can go without any change in the answers. The part that thinks is the same for all languages.
 */
final class Vocabulary {
    private static final String TABLE = "embeddings.word_embeddings.weight_quantized";

    /**
     * Plain a-z always stays: names and most texts of mods are in English, and an incomplete one answers worse.
     *
     * @param scripts writing systems, Latin here means its letters besides a-z
     */
    record Need(boolean everything, Set<UnicodeScript> scripts) {
        static final Need EVERYTHING = new Need(true, Set.of());

        boolean covers(String piece) {
            return everything || scripts.containsAll(scriptsOf(piece));
        }

        /** The same for the same need, on any computer. */
        String name() {
            return everything ? "full" : Long.toHexString(Memory.Key.of(new TreeSet<>(scripts).toString()).a());
        }

        @Override
        public String toString() {
            return everything ? "all languages" : "plain Latin and " + scripts;
        }
    }

    /** What it takes to read this besides plain a-z. */
    static Set<UnicodeScript> scriptsOf(String text) {
        Set<UnicodeScript> scripts = EnumSet.noneOf(UnicodeScript.class);
        text.codePoints().filter(c -> c >= 128).mapToObj(UnicodeScript::of)
                .filter(script -> script != UnicodeScript.COMMON && script != UnicodeScript.INHERITED).forEach(scripts::add);
        return scripts;
    }

    private Vocabulary() {
    }

    interface Source {
        InputStream open() throws IOException;
    }

    /** @return how many pieces are left */
    static int cut(Source tokenizer, Source model, Need need, Path newTokenizer, Path newModel) throws IOException {
        BitSet kept = new BitSet();
        try (JsonReader in = reader(tokenizer)) {
            toVocabulary(in, null, null);
            for (int id = 0; in.hasNext(); id++) {
                in.beginArray();
                String piece = in.nextString();
                in.skipValue();
                in.endArray();
                if (piece.startsWith("<") && piece.endsWith(">") || need.covers(piece)) {
                    kept.set(id);
                }
            }
        }
        // whole or not at all, the game can be closed meanwhile
        Path halfTokenizer = newTokenizer.resolveSibling(newTokenizer.getFileName() + ".new");
        Path halfModel = newModel.resolveSibling(newModel.getFileName() + ".new");
        Files.createDirectories(newTokenizer.getParent());
        try (JsonReader in = reader(tokenizer); JsonWriter out = new JsonWriter(new BufferedWriter(Files.newBufferedWriter(halfTokenizer), 1 << 16))) {
            toVocabulary(in, out, kept);
            for (int id = 0; in.hasNext(); id++) {
                in.beginArray();
                String piece = in.nextString();
                String score = in.nextString();
                in.endArray();
                if (kept.get(id)) {
                    out.beginArray().value(piece).jsonValue(score).endArray();
                }
            }
            in.endArray();
            out.endArray();
            while (in.hasNext()) {
                copy(in, out);
            }
            out.endObject();
            in.endObject();
            while (in.hasNext()) {
                copy(in, out);
            }
            out.endObject();
        }
        byte[] whole;
        try (InputStream in = model.open()) {
            whole = in.readAllBytes();
        }
        try (OutputStream out = Files.newOutputStream(halfModel)) {
            new Onnx(whole, kept).write(out);
        }
        Files.move(halfTokenizer, newTokenizer, StandardCopyOption.REPLACE_EXISTING);
        Files.move(halfModel, newModel, StandardCopyOption.REPLACE_EXISTING);
        return kept.cardinality();
    }

    // tokenizer.json, piece by piece: as a tree it takes hundreds of megabytes

    private static JsonReader reader(Source source) throws IOException {
        Reader text = new BufferedReader(new InputStreamReader(source.open(), StandardCharsets.UTF_8), 1 << 16);
        return new JsonReader(text);
    }

    /** Stops inside of the list of pieces. Copies what is before it if there is where to. */
    private static void toVocabulary(JsonReader in, JsonWriter out, BitSet kept) throws IOException {
        in.beginObject();
        if (out != null) {
            out.beginObject();
        }
        while (in.hasNext()) {
            String name = in.nextName();
            if (name.equals("model")) {
                in.beginObject();
                if (out != null) {
                    out.name(name).beginObject();
                }
                while (in.hasNext()) {
                    String field = in.nextName();
                    if (field.equals("vocab")) {
                        in.beginArray();
                        if (out != null) {
                            out.name(field).beginArray();
                        }
                        return;
                    }
                    JsonElement value = JsonParser.parseReader(in);
                    if (out != null) {
                        out.name(field).jsonValue(value.toString());
                    }
                }
                throw new IOException("no pieces of words in the tokenizer");
            }
            JsonElement value = JsonParser.parseReader(in);
            if (out != null) {
                if (name.equals("added_tokens")) {
                    for (JsonElement token : value.getAsJsonArray()) {
                        JsonObject special = token.getAsJsonObject();
                        special.addProperty("id", kept.get(0, special.get("id").getAsInt()).cardinality());
                    }
                }
                out.name(name).jsonValue(value.toString());
            }
        }
        throw new IOException("no model in the tokenizer");
    }

    private static void copy(JsonReader in, JsonWriter out) throws IOException {
        out.name(in.nextName()).jsonValue(JsonParser.parseReader(in).toString());
    }

    /** Just enough of protobuf to take rows out of one table: a file is a graph (7) with tables (5) of sizes (1), a name (8) and bytes (9). */
    private static final class Onnx {
        private final byte[] file;
        private final BitSet rows;
        private int at;

        Onnx(byte[] file, BitSet rows) {
            this.file = file;
            this.rows = rows;
        }

        void write(OutputStream out) throws IOException {
            int[] graph = find(0, file.length, 7, null);
            int[] table = find(graph[1], graph[2], 5, TABLE);
            int[] bytes = find(table[1], table[2], 9, null);
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int width = 0;
            at = table[1];
            while (at < table[2]) {
                int from = at;
                long key = number();
                if (key >>> 3 == 1) {
                    int value = (int) number();
                    // the first size is the number of rows
                    number(head, key);
                    number(head, width == 0 ? rows.cardinality() : value);
                    width = value;
                } else {
                    skip((int) key & 7);
                    if (key >>> 3 != 9) {
                        head.write(file, from, at - from);
                    }
                }
            }
            long size = (long) rows.cardinality() * width;
            number(head, 9 << 3 | 2);
            number(head, size);
            long tableSize = head.size() + size;
            long before = table[2] - table[0];
            long after = 1 + length(tableSize) + tableSize;
            out.write(file, 0, graph[0]);
            number(out, 7 << 3 | 2);
            number(out, graph[2] - graph[1] - before + after);
            out.write(file, graph[1], table[0] - graph[1]);
            number(out, 5 << 3 | 2);
            number(out, tableSize);
            head.writeTo(out);
            for (int row = rows.nextSetBit(0); row >= 0; row = rows.nextSetBit(row + 1)) {
                out.write(file, bytes[1] + row * width, width);
            }
            out.write(file, table[2], graph[2] - table[2]);
            out.write(file, graph[2], file.length - graph[2]);
        }

        /** Where the field starts, where its contents start and end. */
        private int[] find(int from, int to, int field, String name) throws IOException {
            at = from;
            while (at < to) {
                int start = at;
                long key = number();
                if (key >>> 3 == field && (key & 7) == 2) {
                    int length = (int) number();
                    int[] found = {start, at, at + length};
                    if (name == null || name.equals(name(found[1], found[2]))) {
                        return found;
                    }
                    at = found[2];
                } else {
                    skip((int) key & 7);
                }
            }
            throw new IOException("the model is not what it was, no field " + field);
        }

        private String name(int from, int to) throws IOException {
            at = from;
            while (at < to) {
                long key = number();
                if (key == (8 << 3 | 2)) {
                    int length = (int) number();
                    return new String(file, at, length, StandardCharsets.UTF_8);
                }
                skip((int) key & 7);
            }
            return "";
        }

        private void skip(int type) throws IOException {
            switch (type) {
                case 0 -> number();
                case 1 -> at += 8;
                case 2 -> {
                    int length = (int) number();
                    at += length;
                }
                case 5 -> at += 4;
                default -> throw new IOException("the model is not what it was, field type " + type);
            }
        }

        private long number() {
            long value = 0;
            for (int shift = 0; ; shift += 7) {
                byte next = file[at++];
                value |= (long) (next & 127) << shift;
                if (next >= 0) {
                    return value;
                }
            }
        }

        private static void number(OutputStream out, long value) throws IOException {
            while (value > 127) {
                out.write((int) (value & 127 | 128));
                value >>>= 7;
            }
            out.write((int) value);
        }

        private static int length(long value) {
            int length = 1;
            while ((value >>>= 7) > 0) {
                length++;
            }
            return length;
        }
    }
}
