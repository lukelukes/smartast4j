package smartast4j.cli;

import org.jline.utils.AttributedString;
import org.jline.utils.WCWidth;

/**
 * Display-cell width measurement and truncation using JLine's {@link AttributedString} and {@link WCWidth}.
 *
 * <p>Always measures visible terminal columns rather than UTF-16 code units, properly handling ANSI escape sequences,
 * combining marks, and double-width CJK characters.
 */
public final class DisplayWidth {
    private DisplayWidth() {}

    /** Visible display-cell width of {@code text}, ignoring ANSI escape sequences. */
    public static int columns(String text) {
        if (text == null || text.isEmpty()) return 0;
        return AttributedString.fromAnsi(text).columnLength();
    }

    /** Truncates {@code text} from the end so its display-cell width does not exceed {@code maxColumns}. */
    public static String truncateEnd(String text, int maxColumns, String ellipsis) {
        if (text == null) return "";
        if (maxColumns <= 0) return "";
        if (columns(text) <= maxColumns) return text;

        String suffix = ellipsis == null ? "" : ellipsis;
        int suffixWidth = columns(suffix);
        if (suffixWidth >= maxColumns) {
            return takePrefix(suffix, maxColumns);
        }
        return takePrefix(text, maxColumns - suffixWidth) + suffix;
    }

    /**
     * Truncates {@code text} in the middle (preserving leading prefix and trailing filename/suffix) so its display-cell
     * width does not exceed {@code maxColumns}.
     */
    public static String truncateMiddle(String text, int maxColumns, String ellipsis) {
        if (text == null) return "";
        if (maxColumns <= 0) return "";
        if (columns(text) <= maxColumns) return text;

        String marker = ellipsis == null ? "" : ellipsis;
        int markerWidth = columns(marker);
        if (markerWidth >= maxColumns) {
            return takePrefix(marker, maxColumns);
        }

        int budget = maxColumns - markerWidth;
        int rightBudget = (budget + 1) / 2;
        int leftBudget = budget - rightBudget;

        String left = takePrefix(text, leftBudget);
        String right = takeSuffix(text, rightBudget);
        return left + marker + right;
    }

    /** Pads {@code text} on the right with spaces until it reaches at least {@code targetColumns} display cells. */
    public static String padRight(String text, int targetColumns) {
        String value = text == null ? "" : text;
        int width = columns(value);
        if (width >= targetColumns) return value;
        return value + " ".repeat(targetColumns - width);
    }

    private static String takePrefix(String text, int maxColumns) {
        if (maxColumns <= 0) return "";
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int w = charWidth(cp);
            if (used + w > maxColumns) break;
            out.appendCodePoint(cp);
            used += w;
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static String takeSuffix(String text, int maxColumns) {
        if (maxColumns <= 0) return "";
        int[] codePoints = text.codePoints().toArray();
        int used = 0;
        int start = codePoints.length;
        for (int i = codePoints.length - 1; i >= 0; i--) {
            int w = charWidth(codePoints[i]);
            if (used + w > maxColumns) break;
            used += w;
            start = i;
        }
        StringBuilder out = new StringBuilder();
        for (int i = start; i < codePoints.length; i++) {
            out.appendCodePoint(codePoints[i]);
        }
        return out.toString();
    }

    private static int charWidth(int codePoint) {
        int w = WCWidth.wcwidth(codePoint);
        return Math.max(0, w);
    }
}
