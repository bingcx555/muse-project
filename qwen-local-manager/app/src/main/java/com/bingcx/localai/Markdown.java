package com.bingcx.localai;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.QuoteSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.text.style.UnderlineSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small Markdown renderer for model output, following the conventions of
 * mainstream AI chat clients: headings, bold/italic, inline code, fenced
 * code blocks, lists, blockquotes, links, tables and horizontal rules.
 * &lt;think&gt; blocks are split out by {@link #splitThink} for collapsible UI.
 */
final class Markdown {

    static final class ThinkSplit {
        String think;      // null when there is no think block
        boolean thinkOpen; // think started but not closed yet (streaming)
        String answer;
    }

    static ThinkSplit splitThink(String raw) {
        ThinkSplit out = new ThinkSplit();
        String s = raw == null ? "" : raw;
        int start = s.indexOf("<think>");
        if (start < 0) {
            // Some models emit a bare closing tag after implicit thinking.
            int close = s.indexOf("</think>");
            if (close >= 0) {
                out.think = s.substring(0, close).trim();
                out.answer = s.substring(close + "</think>".length()).trim();
                return out;
            }
            out.answer = s;
            return out;
        }
        int contentStart = start + "<think>".length();
        int end = s.indexOf("</think>", contentStart);
        String before = s.substring(0, start).trim();
        if (end < 0) {
            out.think = s.substring(contentStart).trim();
            out.thinkOpen = true;
            out.answer = before;
        } else {
            out.think = s.substring(contentStart, end).trim();
            String after = s.substring(end + "</think>".length()).trim();
            out.answer = (before.isEmpty() ? after
                    : after.isEmpty() ? before : before + "\n\n" + after);
        }
        return out;
    }

    private final int codeBg;
    private final int linkColor;
    private final int quoteColor;

    Markdown(int codeBg, int linkColor, int quoteColor) {
        this.codeBg = codeBg;
        this.linkColor = linkColor;
        this.quoteColor = quoteColor;
    }

    CharSequence render(String md) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (md == null) return out;
        String[] lines = md.replace("\r\n", "\n").split("\n", -1);
        boolean inCode = false;
        boolean firstLine = true;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCode = !inCode;
                continue;
            }
            if (!firstLine) out.append('\n');
            firstLine = false;
            if (inCode) {
                int start = out.length();
                out.append(line.isEmpty() ? " " : line);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(codeBg), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(0.92f), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }
            // Table separator row |---|---|
            if (trimmed.matches("\\|?[\\s:|-]+\\|?") && trimmed.contains("-")
                    && trimmed.contains("|")) {
                out.append("────────────────");
                continue;
            }
            // Table row
            if (trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.length() > 2) {
                String[] cells = trimmed.substring(1, trimmed.length() - 1).split("\\|");
                StringBuilder row = new StringBuilder();
                for (int c = 0; c < cells.length; c++) {
                    if (c > 0) row.append("   ");
                    row.append(cells[c].trim());
                }
                appendInline(out, row.toString());
                continue;
            }
            // Horizontal rule
            if (trimmed.matches("(-{3,}|\\*{3,}|_{3,})")) {
                int start = out.length();
                out.append("────────────────");
                out.setSpan(new ForegroundColorSpan(quoteColor), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }
            // Heading
            Matcher heading = Pattern.compile("^(#{1,6})\\s+(.*)$").matcher(trimmed);
            if (heading.matches()) {
                int level = heading.group(1).length();
                int start = out.length();
                appendInline(out, heading.group(2));
                float size = level == 1 ? 1.35f : level == 2 ? 1.22f : 1.1f;
                out.setSpan(new RelativeSizeSpan(size), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }
            // Blockquote
            if (trimmed.startsWith(">")) {
                int start = out.length();
                appendInline(out, trimmed.replaceFirst("^>\\s?", ""));
                out.setSpan(new QuoteSpan(), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(quoteColor), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }
            // Unordered list
            Matcher ul = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$").matcher(line);
            if (ul.matches()) {
                int indent = Math.min(3, ul.group(1).length() / 2);
                for (int k = 0; k < indent; k++) out.append("    ");
                out.append("•  ");
                appendInline(out, ul.group(2));
                continue;
            }
            // Ordered list (keep the number)
            Matcher ol = Pattern.compile("^(\\s*)(\\d+)[.)]\\s+(.*)$").matcher(line);
            if (ol.matches()) {
                int indent = Math.min(3, ol.group(1).length() / 2);
                for (int k = 0; k < indent; k++) out.append("    ");
                out.append(ol.group(2)).append(".  ");
                appendInline(out, ol.group(3));
                continue;
            }
            appendInline(out, line);
        }
        // Trim trailing blank lines left by fences etc.
        while (out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
            out.delete(out.length() - 1, out.length());
        }
        return out;
    }

    private static final Pattern INLINE = Pattern.compile(
            "(\\*\\*|__)(.+?)\\1"                 // bold
            + "|~~(.+?)~~"                        // strikethrough
            + "|`([^`]+)`"                        // inline code
            + "|\\[([^\\]]+)\\]\\(([^)]+)\\)"     // link
            + "|(?<![\\w*])\\*([^\\*\\n]+)\\*(?![\\w*])"   // italic *
            + "|(?<![\\w_])_([^_\\n]+)_(?![\\w_])");       // italic _

    private void appendInline(SpannableStringBuilder out, String text) {
        Matcher m = INLINE.matcher(text);
        int pos = 0;
        while (m.find()) {
            if (m.start() > pos) out.append(text.substring(pos, m.start()));
            int start = out.length();
            if (m.group(2) != null) {                 // bold
                appendInline(out, m.group(2));
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(3) != null) {          // strikethrough
                appendInline(out, m.group(3));
                out.setSpan(new StrikethroughSpan(), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(4) != null) {          // inline code
                out.append(m.group(4));
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(codeBg), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(5) != null) {          // link
                out.append(m.group(5));
                out.setSpan(new URLSpan(m.group(6)), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(linkColor), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new UnderlineSpan(), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(7) != null) {          // italic *
                appendInline(out, m.group(7));
                out.setSpan(new StyleSpan(Typeface.ITALIC), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(8) != null) {          // italic _
                appendInline(out, m.group(8));
                out.setSpan(new StyleSpan(Typeface.ITALIC), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            pos = m.end();
        }
        if (pos < text.length()) out.append(text.substring(pos));
    }

    // ---------- block parsing (text vs fenced code) ----------

    static final class Block {
        final boolean code;
        final String lang;
        final String content;
        Block(boolean code, String lang, String content) {
            this.code = code; this.lang = lang; this.content = content;
        }
    }

    static java.util.List<Block> parseBlocks(String md) {
        java.util.List<Block> blocks = new java.util.ArrayList<>();
        if (md == null || md.isEmpty()) return blocks;
        String[] lines = md.replace("\r\n", "\n").split("\n", -1);
        StringBuilder cur = new StringBuilder();
        boolean inCode = false;
        String lang = "";
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    if (cur.toString().trim().length() > 0)
                        blocks.add(new Block(false, "", cur.toString().trim()));
                    cur.setLength(0);
                    lang = trimmed.substring(3).trim().split("\\s+")[0].toLowerCase();
                    inCode = true;
                } else {
                    blocks.add(new Block(true, lang, cur.toString()));
                    cur.setLength(0);
                    inCode = false;
                }
                continue;
            }
            if (cur.length() > 0) cur.append('\n');
            cur.append(line);
        }
        if (inCode) {
            blocks.add(new Block(true, lang, cur.toString()));
        } else if (cur.toString().trim().length() > 0) {
            blocks.add(new Block(false, "", cur.toString().trim()));
        }
        return blocks;
    }

    static String displayLang(String lang) {
        if (lang == null || lang.isEmpty()) return "代码";
        switch (lang) {
            case "py": return "Python";
            case "js": return "JavaScript";
            case "ts": return "TypeScript";
            case "cpp": case "c++": return "C++";
            case "cs": case "c#": return "C#";
            case "sh": case "bash": case "shell": case "zsh": return "Shell";
            case "yml": return "YAML";
            case "md": return "Markdown";
            case "kt": return "Kotlin";
            case "rs": return "Rust";
            case "golang": return "Go";
            default:
                return Character.toUpperCase(lang.charAt(0)) + lang.substring(1);
        }
    }

    // ---------- syntax highlighting ----------

    private static final java.util.Set<String> KEYWORDS = new java.util.HashSet<>(
            java.util.Arrays.asList(
            "abstract","as","async","await","boolean","break","case","catch","char",
            "class","const","continue","def","default","defer","delete","do","double",
            "else","enum","export","extends","extern","false","final","finally","float",
            "for","from","func","function","go","if","implements","import","in","int",
            "interface","internal","is","lambda","let","long","match","namespace","new",
            "none","null","object","package","pass","private","protected","public",
            "return","sealed","short","signed","static","struct","super","switch",
            "this","throw","throws","true","try","type","typedef","typeof","unsigned",
            "using","val","var","virtual","void","volatile","when","while","yield",
            "print","println","printf","len","range","self","fun","fn","mut","impl",
            "trait","where","echo","then","fi","done","local","include","require"));

    private static final Pattern TOKEN = Pattern.compile(
            "(//[^\\n]*|#[^\\n]*|/\\*[\\s\\S]*?\\*/|--[^\\n]*)"          // comment
            + "|(\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`(?:\\\\.|[^`\\\\])*`)" // string
            + "|\\b(0[xX][0-9a-fA-F_]+|\\d[\\d_]*(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)\\b" // number
            + "|(@[A-Za-z_]\\w*)"                                          // annotation
            + "|\\b([A-Za-z_]\\w*)\\b");                                   // word

    /** Generic syntax highlighting; colors follow the light/dark theme. */
    static CharSequence highlight(String code, boolean dark) {
        int cKeyword = dark ? 0xFFD0BCFF : 0xFF6750A4;
        int cString  = dark ? 0xFFA5D6A7 : 0xFF2E7D32;
        int cComment = dark ? 0xFF9E9E9E : 0xFF757575;
        int cNumber  = dark ? 0xFFFFCC80 : 0xFFE65100;
        int cType    = dark ? 0xFF82D3D8 : 0xFF00696D;
        int cAnnot   = dark ? 0xFFFFB3B3 : 0xFF9C4146;
        SpannableStringBuilder out = new SpannableStringBuilder(code == null ? "" : code);
        Matcher m = TOKEN.matcher(out);
        while (m.find()) {
            int color = 0;
            boolean italic = false;
            if (m.group(1) != null) { color = cComment; italic = true; }
            else if (m.group(2) != null) color = cString;
            else if (m.group(3) != null) color = cNumber;
            else if (m.group(4) != null) color = cAnnot;
            else if (m.group(5) != null) {
                String w = m.group(5);
                if (KEYWORDS.contains(w.toLowerCase())) color = cKeyword;
                else if (Character.isUpperCase(w.charAt(0))) color = cType;
            }
            if (color != 0) {
                out.setSpan(new ForegroundColorSpan(color), m.start(), m.end(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (italic) out.setSpan(new StyleSpan(Typeface.ITALIC), m.start(), m.end(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (color == cKeyword) out.setSpan(new StyleSpan(Typeface.BOLD),
                        m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return out;
    }
}
