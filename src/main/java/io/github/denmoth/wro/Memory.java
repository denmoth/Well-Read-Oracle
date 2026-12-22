package io.github.denmoth.wro;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

/** What the model has read already, on disk between launches. */
final class Memory {
    private static final int FORMAT = 0x0E550003;

    record Key(long a, long b) {
        static Key of(String text) {
            try {
                ByteBuffer hash = ByteBuffer.wrap(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));
                return new Key(hash.getLong(), hash.getLong());
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private Memory() {
    }

    static Map<Key, short[]> load(Path file) {
        Map<Key, short[]> result = new HashMap<>();
        if (!Files.exists(file)) {
            return result;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 20))) {
            if (in.readInt() != FORMAT) {
                return result;
            }
            byte[] bytes = new byte[Model.SIZE * Short.BYTES];
            for (int left = in.readInt(); left > 0; left--) {
                Key key = new Key(in.readLong(), in.readLong());
                in.readFully(bytes);
                short[] direction = new short[Model.SIZE];
                ByteBuffer.wrap(bytes).asShortBuffer().get(direction);
                result.put(key, direction);
            }
        } catch (EOFException e) {
            WellReadOracle.LOGGER.warn("{} is cut short, the rest will be read again", file);
        } catch (IOException e) {
            WellReadOracle.LOGGER.warn("Can't read {}: {}", file, e.toString());
        }
        return result;
    }

    static void save(Path file, Map<Key, short[]> directions) {
        try {
            Files.createDirectories(file.getParent());
            Path next = file.resolveSibling(file.getFileName() + ".new");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(next), 1 << 20))) {
                out.writeInt(FORMAT);
                out.writeInt(directions.size());
                byte[] bytes = new byte[Model.SIZE * Short.BYTES];
                for (var entry : directions.entrySet()) {
                    out.writeLong(entry.getKey().a);
                    out.writeLong(entry.getKey().b);
                    ByteBuffer.wrap(bytes).asShortBuffer().put(entry.getValue());
                    out.write(bytes);
                }
            }
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            WellReadOracle.LOGGER.warn("Can't write {}: {}", file, e.toString());
        }
    }
}
