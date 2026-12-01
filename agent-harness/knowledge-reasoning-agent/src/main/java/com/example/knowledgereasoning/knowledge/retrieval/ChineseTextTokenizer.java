package com.example.knowledgereasoning.knowledge.retrieval;

import java.util.ArrayList;
import java.util.List;

/**
 * 中文按 bigram、ASCII 按单词切分；避免引入分词器依赖。
 *
 * <p>规则：
 * <ul>
 *   <li>连续的汉字取相邻字符 bigram；单个汉字取 unigram；</li>
 *   <li>连续的 ASCII 字母/数字转小写，长度 ≥2 才保留；</li>
 *   <li>标点、空白切断两种片段，不会产生跨标点的 bigram。</li>
 * </ul>
 */
final class ChineseTextTokenizer {

    private ChineseTextTokenizer() {}

    static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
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
        return List.copyOf(tokens);
    }

    private static boolean isHan(int codePoint) {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
    }

    private static boolean isAsciiAlphanumeric(int codePoint) {
        return (codePoint >= 'a' && codePoint <= 'z')
                || (codePoint >= 'A' && codePoint <= 'Z')
                || (codePoint >= '0' && codePoint <= '9');
    }

    private static void flushAscii(StringBuilder ascii, List<String> tokens) {
        if (ascii.length() >= 2) {
            tokens.add(ascii.toString());
        }
        ascii.setLength(0);
    }

    private static void flushCjk(List<Integer> cjk, List<String> tokens) {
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
