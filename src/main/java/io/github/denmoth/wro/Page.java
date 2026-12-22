package io.github.denmoth.wro;

import java.util.function.Supplier;

/**
 * @param path without .mdx
 * @param icon item id or empty
 * @param text what the search reads, plain
 * @param bonus pages that explain go before pages that only name
 * @param body markdown without the title, written when the page is opened
 */
record Page(String wiki, String path, String title, String icon, String text, double bonus, Supplier<String> body) {
    String file() {
        return "---\ntitle: \"" + title.replace("\\", "").replace('"', '\'') + "\"\n" + (icon.isEmpty() ? "" : "icon: " + icon + "\n") + "---\n\n" + body.get();
    }
}
