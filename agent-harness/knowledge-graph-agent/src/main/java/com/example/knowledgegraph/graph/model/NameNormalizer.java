package com.example.knowledgegraph.graph.model;

import java.util.Locale;

/** 实体名/别名的规范化：小写、去空白与常见标点，用于链接与去重。 */
public final class NameNormalizer {

    private NameNormalizer() {}

    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", "")
                .replaceAll("[，,。；;：:（）()\\[\\]【】]", "");
    }
}
