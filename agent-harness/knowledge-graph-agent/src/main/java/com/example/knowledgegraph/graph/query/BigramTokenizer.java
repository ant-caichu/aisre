package com.example.knowledgegraph.graph.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 汉字 bigram + ASCII 单词，用于实体链接的弱匹配。 */
final class BigramTokenizer {

    private BigramTokenizer() {}

    static Set<String> bigrams(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        StringBuilder ascii = new StringBuilder();
        List<Integer> cjk = new ArrayList<>();

        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (isHan(codePoint)) {
                flushAscii(ascii, tokens);
                cjk.add(codePoint);
            } else if (isAsciiAlphanumeric(codePoint)) {
                flushCjk(cjk, tokens);
                ascii.appendCodePoint(Character.toLowerCase(codePoint));
            } else {
                flushAscii(ascii, tokens);
                flushCjk(cjk, tokens);
            }
        }
        flushAscii(ascii, tokens);
        flushCjk(cjk, tokens);
        return Collections.unmodifiableSet(tokens);
    }

    private static boolean isHan(int codePoint) {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
    }

    private static boolean isAsciiAlphanumeric(int codePoint) {
        return (codePoint >= 'a' && codePoint <= 'z')
                || (codePoint >= 'A' && codePoint <= 'Z')
                || (codePoint >= '0' && codePoint <= '9');
    }

    private static void flushAscii(StringBuilder ascii, Set<String> tokens) {
        if (ascii.length() >= 2) {
            tokens.add(ascii.toString());
        }
        ascii.setLength(0);
    }

    private static void flushCjk(List<Integer> cjk, Set<String> tokens) {
        if (cjk.size() == 1) {
            tokens.add(new String(Character.toChars(cjk.get(0))));
        } else {
            for (int i = 0; i + 1 < cjk.size(); i++) {
                tokens.add(
                        new String(Character.toChars(cjk.get(i)))
                                + new String(Character.toChars(cjk.get(i + 1))));
            }
        }
        cjk.clear();
    }
}
