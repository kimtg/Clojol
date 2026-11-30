package cljl.lang;

import java.io.Reader;

/**
 * Compatibility alias extending {@link clojure.lang.LineNumberingPushbackReader}.
 */
public class LineNumberingPushbackReader extends clojure.lang.LineNumberingPushbackReader {
    public LineNumberingPushbackReader(Reader r) {
        super(r);
    }

    public LineNumberingPushbackReader(Reader r, int size) {
        super(r, size);
    }
}
