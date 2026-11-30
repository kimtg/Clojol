package clojure.lang;

import java.io.IOException;
import java.io.LineNumberReader;
import java.io.PushbackReader;
import java.io.Reader;

/**
 * PushbackReader tracking 1-based line and column numbers (Clojure-compatible API).
 */
public class LineNumberingPushbackReader extends PushbackReader {
    private static final int NEWLINE = '\n';
    private boolean _atLineStart = true;
    private boolean _prev = true;
    private int _columnNumber = 1;
    private int _prevColumnNumber = 1;

    public LineNumberingPushbackReader(Reader r) {
        super(new LineNumberReader(r));
        ((LineNumberReader) this.in).setLineNumber(1);
    }

    public LineNumberingPushbackReader(Reader r, int size) {
        super(new LineNumberReader(r, size));
        ((LineNumberReader) this.in).setLineNumber(1);
    }

    public int getLineNumber() {
        return ((LineNumberReader) this.in).getLineNumber();
    }

    public void setLineNumber(int line) {
        ((LineNumberReader) this.in).setLineNumber(line);
    }

    public int getColumnNumber() {
        return _columnNumber;
    }

    public boolean atLineStart() {
        return _atLineStart;
    }

    @Override
    public int read() throws IOException {
        int ret = super.read();
        _prev = _atLineStart;
        _prevColumnNumber = _columnNumber;
        if (ret == -1) {
            _atLineStart = true;
            return -1;
        }
        if (ret == NEWLINE) {
            _atLineStart = true;
            _columnNumber = 1;
        } else {
            _atLineStart = false;
            _columnNumber++;
        }
        return ret;
    }

    @Override
    public void unread(int c) throws IOException {
        if (c == -1) return;
        super.unread(c);
        _atLineStart = _prev;
        _columnNumber = _prevColumnNumber;
    }

    public String readLine() throws IOException {
        int c = read();
        if (c == -1) return null;
        StringBuilder sb = new StringBuilder();
        while (c != -1 && c != NEWLINE) {
            if (c != '\r') sb.append((char) c);
            c = read();
        }
        return sb.toString();
    }
}
