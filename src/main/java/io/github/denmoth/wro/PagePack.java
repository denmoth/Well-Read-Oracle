package io.github.denmoth.wro;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Pages written when they are opened. Only the first page of each wiki is listed, or Oracle Index would read them all at every reload. */
final class PagePack extends AbstractPackResources {
    private static final String BOOKS = "books/";

    PagePack(PackLocationInfo info) {
        super(info);
    }

    private static IoSupplier<InputStream> text(String text) {
        return text == null ? null : () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        return path.length == 1 && path[0].equals("pack.mcmeta")
                ? text("{\"pack\":{\"pack_format\":34,\"description\":\"Pages of Well-Read Oracle\"}}") : null;
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation id) {
        String path = id.getPath();
        if (type != PackType.CLIENT_RESOURCES || !id.getNamespace().equals("oracle_index") || !path.startsWith(BOOKS)) {
            return null;
        }
        int slash = path.indexOf('/', BOOKS.length());
        String wiki = slash < 0 ? "" : path.substring(BOOKS.length(), slash);
        return Library.WIKIS.contains(wiki) ? text(Library.current().file(wiki, path.substring(slash + 1))) : null;
    }

    @Override
    public void listResources(PackType type, String namespace, String path, ResourceOutput output) {
        if (type == PackType.CLIENT_RESOURCES && namespace.equals("oracle_index") && path.equals("books")) {
            for (String wiki : Library.WIKIS) {
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(namespace, BOOKS + wiki + "/index.mdx");
                output.accept(id, getResource(type, id));
            }
        }
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return type == PackType.CLIENT_RESOURCES ? Set.of("oracle_index") : Set.of();
    }

    @Override
    public void close() {
    }
}
